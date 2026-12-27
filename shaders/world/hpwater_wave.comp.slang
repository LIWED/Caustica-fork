// Real-time 2D Wave Equation simulation compute shader (adapted from AshenOneArt/HPWater
// FluidDynamics/HPWaterWaveEquation.compute). Runs on a 256x256 player-centric world-locked grid
// (0.25 blocks/texel = 64x64 blocks) with Neumann reflections off shorelines, bridge piers,
// fences, and stone walls, plus HPWater's outer 10% quadratic sponge absorbing boundary.
import world_common;
import hpwater_types;

struct HpWaterWavePush {
    uint64_t prevAddr;
    uint64_t currAddr;
    uint64_t nextAddr;
    uint64_t obstacleAddr;
    uint64_t emitterAddr;
    int      shiftX;
    int      shiftZ;
    uint     emitterCount;
    float    c2dt2;        // (c * dt / dx)^2, strictly < 0.5 for 2D CFL stability
    float    damping;      // per-step energy damping (e.g. 0.012)
    uint     clearAll;     // 1 => zero output (on teleport / world switch / init)
    int      prevShiftX;   // separate shift for prevBuf so substep 2 stays world-locked
    int      prevShiftZ;
};

[[vk::push_constant]] HpWaterWavePush pc;

bool isFluidCell(float waterY) {
    return waterY > -1.0e4;
}

bool isObstacleNeighbor(float centerWaterY, float neighborWaterY) {
    return !isFluidCell(neighborWaterY) || abs(neighborWaterY - centerWaterY) > 0.75;
}

float readShifted(ConstPtr<float> buf, int2 coord, int2 shift, int dim) {
    int2 src = coord + shift;
    if (src.x < 0 || src.x >= dim || src.y < 0 || src.y >= dim) return 0.0;
    float v = buf[uint(src.y) * uint(dim) + uint(src.x)];
    return isfinite(v) ? clamp(v, -0.18, 0.18) : 0.0;
}

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    const int dim = int(HPWATER_WAVE_RES);
    if (int(tid.x) >= dim || int(tid.y) >= dim) return;

    uint idx = tid.y * HPWATER_WAVE_RES + tid.x;
    DevicePtr<float> nextBuf = DevicePtr<float>(pc.nextAddr);
    if (pc.clearAll != 0u || pc.currAddr == 0 || pc.prevAddr == 0 || pc.obstacleAddr == 0) {
        nextBuf[idx] = 0.0;
        return;
    }

    ConstPtr<uint> obstacleBuf = ConstPtr<uint>(pc.obstacleAddr);
    float centerWaterY = unpackHalf2(obstacleBuf[idx]).x;
    if (!isFluidCell(centerWaterY)) {
        nextBuf[idx] = 0.0;
        return;
    }

    ConstPtr<float> currBuf = ConstPtr<float>(pc.currAddr);
    ConstPtr<float> prevBuf = ConstPtr<float>(pc.prevAddr);
    int2 coord = int2(tid.xy);
    int2 shift = int2(pc.shiftX, pc.shiftZ);
    int2 prevShift = int2(pc.prevShiftX, pc.prevShiftZ);

    int2 srcCurr = coord + shift;
    int2 srcPrev = coord + prevShift;
    bool currIn = srcCurr.x >= 0 && srcCurr.x < dim && srcCurr.y >= 0 && srcCurr.y < dim;
    bool prevIn = srcPrev.x >= 0 && srcPrev.x < dim && srcPrev.y >= 0 && srcPrev.y < dim;

    float uCurr = currIn ? readShifted(currBuf, coord, shift, dim) : 0.0;
    // Newly revealed border cells start at zero velocity (uPrev == uCurr) so supersonic horizontal
    // flight can never inject a velocity shockwave at the shifting box perimeter.
    float uPrev = (currIn && prevIn) ? readShifted(prevBuf, coord, prevShift, dim) : uCurr;

    float uLeft  = (coord.x > 0)       ? readShifted(currBuf, coord + int2(-1,  0), shift, dim) : uCurr;
    float uRight = (coord.x < dim - 1) ? readShifted(currBuf, coord + int2( 1,  0), shift, dim) : uCurr;
    float uDown  = (coord.y > 0)       ? readShifted(currBuf, coord + int2( 0, -1), shift, dim) : uCurr;
    float uUp    = (coord.y < dim - 1) ? readShifted(currBuf, coord + int2( 0,  1), shift, dim) : uCurr;

    bool obsLeft  = (coord.x <= 0)       || isObstacleNeighbor(centerWaterY, unpackHalf2(obstacleBuf[idx - 1u]).x);
    bool obsRight = (coord.x >= dim - 1) || isObstacleNeighbor(centerWaterY, unpackHalf2(obstacleBuf[idx + 1u]).x);
    bool obsDown  = (coord.y <= 0)       || isObstacleNeighbor(centerWaterY, unpackHalf2(obstacleBuf[idx - HPWATER_WAVE_RES]).x);
    bool obsUp    = (coord.y >= dim - 1) || isObstacleNeighbor(centerWaterY, unpackHalf2(obstacleBuf[idx + HPWATER_WAVE_RES]).x);

    // Neumann reflecting boundary (du/dn = 0): waves bounce physically off shores, piers, and walls.
    if (obsLeft)  uLeft  = uCurr;
    if (obsRight) uRight = uCurr;
    if (obsDown)  uDown  = uCurr;
    if (obsUp)    uUp    = uCurr;

    float laplacian = (uLeft + uRight + uUp + uDown) - 4.0 * uCurr;

    // HPWater outer 10% quadratic sponge layer absorbs outgoing waves before the simulation box border.
    float thickness = float(dim) * 0.1;
    float distX = float(min(coord.x, dim - 1 - coord.x));
    float distY = float(min(coord.y, dim - 1 - coord.y));
    float edgeX = 1.0 - smoothstep(0.0, thickness, distX);
    float edgeY = 1.0 - smoothstep(0.0, thickness, distY);
    float edgeFactor = 1.0 - (1.0 - edgeX) * (1.0 - edgeY);
    float absorption = saturate(1.0 - edgeFactor * edgeFactor);

    float energyRetention = (1.0 - pc.damping) * absorption;
    float inertia = (uCurr - uPrev) * energyRetention;
    float uNext = uCurr + inertia + pc.c2dt2 * laplacian;

    // Interactive Gaussian wave emitters (player wakes/splashes, swimming mobs, boats, items, raindrops).
    if (pc.emitterCount > 0u && pc.emitterAddr != 0) {
        ConstPtr<HpWaterEmitter> emitters = ConstPtr<HpWaterEmitter>(pc.emitterAddr);
        float2 p = float2(coord) + 0.5;
        uint count = min(pc.emitterCount, 32u);
        [loop]
        for (uint i = 0u; i < count; ++i) {
            float4 em = emitters[i].posRadiusIntensity;
            float radius = em.z;
            if (radius <= 0.0 || abs(em.w) < 1e-4) continue;
            float2 d = p - em.xy;
            float r2 = dot(d, d);
            if (r2 < radius * radius) {
                float sigma = max(radius * 0.4, 0.35);
                float g = exp(-r2 / (2.0 * sigma * sigma));
                float impulse = clamp(g * em.w, -0.06, 0.06);
                uNext += impulse * absorption;
            }
        }
    }

    nextBuf[idx] = isfinite(uNext) ? clamp(uNext, -0.18, 0.18) : 0.0;
}
