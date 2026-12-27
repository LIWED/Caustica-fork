// Execute the checked-out impact field, without a GPU or a copied math implementation.
RWStructuredBuffer<float4> results;

// Observe the actual production event births across a whole area and one complete period.
// A global empty interval makes rain rings arrive as a visible wave even with per-cell hashes.
[shader("compute")]
[numthreads(1, 1, 1)]
void rainImpactTimeline(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    int2 cell = int2(int(i % 32u) - 16, int((i / 32u) % 32u) - 16);
    uint bin = i / 1024u;
    float begin = (12.0 + float(bin) / 64.0) * RAIN_IMPACT_PERIOD;
    float end = begin + RAIN_IMPACT_PERIOD / 64.0;
    float middle = (begin + end) * 0.5;
    float birth = rainImpactStart(cell, 12);
    float currentAge = middle - birth;
    float previousAge = middle - rainImpactStart(cell, 11);
    float born = birth >= begin && birth < end ? 1.0 : 0.0;
    float alive = (currentAge > 0.0 && currentAge < RAIN_IMPACT_LIFETIME ? 1.0 : 0.0)
            + (previousAge > 0.0 && previousAge < RAIN_IMPACT_LIFETIME ? 1.0 : 0.0);
    results[i] = float4(born, alive, 0, 0);
}

[shader("compute")]
[numthreads(1, 1, 1)]
void rainRippleSeamConvergence(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(float(i % 128u) * 0.137 - 8.5,
                      float((i / 128u) % 128u) * 0.193 - 11.0);
    float t = float(i / 16384u) * 0.191 + 12.7;
    float edge = float(int(i % 21u) - 10) * ((i & 1u) == 0u ? 0.8 : RAIN_IMPACT_CELL_SIZE);
    float2 centre = float2(edge, p.y);
    float gap = length(rainRipple(centre - float2(0.000005, 0), t, 1.0)
                     - rainRipple(centre + float2(0.000005, 0), t, 1.0));
    float halfGap = length(rainRipple(centre - float2(0.0000025, 0), t, 1.0)
                         - rainRipple(centre + float2(0.0000025, 0), t, 1.0));
    float quarterGap = length(rainRipple(centre - float2(0.00000125, 0), t, 1.0)
                            - rainRipple(centre + float2(0.00000125, 0), t, 1.0));
    float halfBend = length(rainRipple(centre - float2(0.0000025, 0), t, 1.0)
                         + rainRipple(centre + float2(0.0000025, 0), t, 1.0)
                         - 2.0 * rainRipple(centre, t, 1.0));
    results[i] = float4(gap, halfGap, quarterGap, halfBend);
}

[shader("compute")]
[numthreads(1, 1, 1)]
void rainRippleSamples(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(float(i % 128u) * 0.137 - 8.5,
                      float((i / 128u) % 128u) * 0.193 - 11.0);
    float t = float(i / 16384u) * 0.191 + 12.7;
    // Both the previous and current cell scales are checked. Crossing a cell boundary must not
    // replace the entire impact field with a different cell's unrelated normal.
    float edge = float(int(i % 21u) - 10) * ((i & 1u) == 0u ? 0.8 : RAIN_IMPACT_CELL_SIZE);
    float2 edgePos = float2(edge, p.y);
    float3 a = rainRipple(edgePos - float2(0.000005, 0), t, 1.0);
    float3 b = rainRipple(edgePos + float2(0.000005, 0), t, 1.0);
    results[i] = float4(length(rainRipple(p, t, 1.0)), length(a - b),
                         length(rainRipple(p, t, 0.0)), length(rainRipple(p, t, 0.15)));
}

[shader("compute")]
[numthreads(1, 1, 1)]
void rainRippleInvariants(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(float(i % 128u) * 0.137 - 8.5,
                      float((i / 128u) % 128u) * 0.193 - 11.0);
    float t = float(i / 16384u) * 0.191 + 12.7;
    float3 current = rainRipple(p, t, 1.0);
    float3 periodic = rainRipple(p + float2(4096, -4096), t + 3600.0, 1.0);
    // An exhaustive larger neighbourhood is the oracle for the compact 3x3 walk.
    int2 cell = int2(floor(p / RAIN_IMPACT_CELL_SIZE));
    int epoch = int(floor(t / RAIN_IMPACT_PERIOD));
    float2 reference = float2(0.0);
    for (int z = -2; z <= 2; z++) {
        for (int x = -2; x <= 2; x++) {
            reference += rainImpactOffset(p, cell + int2(x, z), epoch, t, 1.0, 0.0);
            reference += rainImpactOffset(p, cell + int2(x, z), epoch - 1, t, 1.0, 0.0);
        }
    }
    float slope = length(reference);
    if (slope > RAIN_IMPACT_MAX_SLOPE) reference *= RAIN_IMPACT_MAX_SLOPE / slope;
    results[i] = float4(length(current - periodic), length(current.xz - reference),
            length(rainRipple(p, t, 1.0, 0.0, 0.0)), length(rainRipple(p, t, 1.0, 1.0, 0.13)));
}

[shader("compute")]
[numthreads(1, 1, 1)]
void rainImpactProfile(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float radius = float(i % 512u) * (0.48 / 511.0);
    float age = float((i / 512u) % 128u) * (0.94 / 127.0) - 0.1;
    float footprint = (i & 1u) == 0u ? 0.0 : 0.06;
    results[i] = float4(radius, age, footprint, rainImpactSlope(radius, age, footprint));
}

[shader("compute")]
[numthreads(1, 1, 1)]
void rainWaterSurfaceInvariants(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(float(i % 128u) * 0.137 - 8.5,
                      float((i / 128u) % 128u) * 0.193 - 11.0);
    float t = float(i / 16384u) * 0.191 + 12.7;
    float3 nGeo = float3(0, 1, 0);
    float3 dry = applyWaterWaves(nGeo, p, t, 0.0, 0.7);
    float3 dryRainCall = applyWaterWaves(nGeo, p, t, 0.0, 0.7, 0.0, 1.0);
    float3 sheltered = applyWaterWaves(nGeo, p, t, 0.0, 0.7, 1.0, 0.0);
    float2 current, previous;
    waterSurfaceGradTemporalWithRain(p, t, t - 0.037, 0.0, 0.0, 1.0, 1.0, current, previous);
    float error = length(previous - waterRainGrad(p, t - 0.037, 0.0, 1.0, 1.0))
            + length(current - waterRainGrad(p, t, 0.0, 1.0, 1.0));
    // Horizontal impact normals remain visible with the ordinary waves disabled;
    // vertical water faces and their physical/refraction field keep the dry behavior.
    float sideError = length(applyWaterWaves(float3(1, 0, 0), p, t, 0.0, 0.0, 1.0, 1.0)
            - float3(1, 0, 0));
    results[i] = float4(length(dry - dryRainCall) + length(dry - sheltered),
            error, sideError, length(applyWaterWaves(nGeo, p, t, 0.0, 0.0, 1.0, 1.0) - nGeo));
}

[shader("compute")]
[numthreads(1, 1, 1)]
void rainPuddlePreviousNormal(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(float(i % 128u) * 0.137 - 8.5,
                      float((i / 128u) % 128u) * 0.193 - 11.0);
    float t = float(i / 16384u) * 0.191 + 12.7;
    float3 base = normalize(float3(0.1, 1.0, -0.15));
    float3 offset = rainRipple(p, t, 1.0);
    float3 oldOffset = rainRipple(p, t - 0.037, 1.0);
    float3 n = normalize(base + offset);
    float3 expected = normalize(base + oldOffset);
    float3 actual = testedRainPreviousNormal(n, offset, oldOffset);
    results[i] = float4(length(expected - actual), 0, 0, 0);
}

[shader("compute")]
[numthreads(1, 1, 1)]
void rainAnchorInvariants(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(float(i % 128u) * 0.137 - 8.5,
                      float((i / 128u) % 128u) * 0.193 - 11.0);
    float2 fullAnchor = float2(29999984, -30000000);
    float2 waterAnchor = float2(880, 3200); // exact integer anchor modulo4096
    float2 cloudDomain = rainImpactDomain(p, fullAnchor);
    float2 waterDomain = p + waterAnchor;
    float2 rebase = float2(16, -32);
    float2 rebased = rainImpactDomain(p - rebase, fullAnchor + rebase);
    float currentT = 12.7;
    results[i] = float4(length(cloudDomain - waterDomain),
            length(rainRipple(cloudDomain, currentT, 1.0) - rainRipple(waterDomain, currentT, 1.0)),
            length(rainRipple(cloudDomain, currentT, 1.0) - rainRipple(rebased, currentT, 1.0)), 0);
}

[shader("compute")]
[numthreads(1,1,1)]
void photonSurfaceInvariants(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(i % 256, i / 256) * .37;
    float fp = .108 + .02 * float(i % 5);
    float t = 3.2;
    worldPush.waterSystem = (i & 1u) == 0u ? 1u : WATER_SYSTEM_V05;
    HpWaterConfig cfg = {};
    cfg.waveCurrAddr = 1;
    cfg.simParams.x = 1;
    float2 expected = worldPush.waterSystem == WATER_SYSTEM_V05
            ? waterSurfaceGrad(p,t,fp,1.0,true) : hpWaterFourierSlope(p,t,fp,1.13);
    float2 now = hpWaterSurfaceGrad(cfg,p,p,t,fp,1,0,1,false,1.13);
    float2 prev = hpWaterSurfaceGrad(cfg,p,p,t,fp,1,0,1,true,1.13);
    float3 focused = hpWaterShapeCaustic(float3(1, 1, 1+float(i%80)),1.5);
    results[i] = float4(length(prev-expected),length(now-hpWaterClampSlope(expected+float2(.02,-.01),.44)),
                        abs(focused.x-1.0), focused.z);
}

// Half-block coordinates straddle zero, the cache border and a 4096-block wrap.
HpWaterConfig heightTestConfig() {
    HpWaterConfig cfg = {};
    cfg.waveCurrAddr = 1;
    cfg.wavePrevAddr = 2;
    cfg.simParams.x = 1.2;
    cfg.heightOrigin = int2(-137, -121);
    return cfg;
}

[shader("compute")]
[numthreads(1,1,1)]
void fillHpWaterHeights(uint3 tid : SV_DispatchThreadID) {
    HpWaterConfig cfg = heightTestConfig();
    float2 p = float2(cfg.heightOrigin + int2(tid.x % 256, tid.x / 256)) * .5;
    float2 q = p + float2(4095, 0);
    testHeights[tid.x] = float2(hpWaterVertexHeight(cfg,q,p,14.5,1.03,false,1.27),
                               hpWaterVertexHeight(cfg,q,p,14.46,1.03,true,1.27));
}

[shader("compute")]
[numthreads(1,1,1)]
void compareHpWaterHeights(uint3 tid : SV_DispatchThreadID) {
    HpWaterConfig cfg = heightTestConfig();
    float2 anchor = float2(4095,0);
    float2 rel = (float2(tid.x % 256, tid.x / 256) - 128.0) * .55 + float2(.073,.285);
    float2 p = rel + anchor;
    float a = 2.39996 * float(tid.x);
    float3 ray = normalize(float3(sin(a), -.02 - float(tid.x % 37)*.04, cos(a)));
    float prevA, prevB;
    float ref = hpWaterMeshOffset(cfg,p,anchor,ray,40,14.5,1.03,14.46,prevA,1.27);
    cfg.heightAddr = 1;
    float actual = hpWaterMeshOffset(cfg,p,anchor,ray,40,14.5,1.03,14.46,prevB,1.27);
    int idx = hpWaterHeightIndex(int2(floor(2.0 * rel)), cfg.heightOrigin);
    results[tid.x] = float4(abs(actual-ref),abs(prevA-prevB),idx>=0?1.0:0.0,abs(prevA));
}
