// Only the external scene queries are substituted. integrateAirVolume is inserted verbatim below.
import air_density;
import air_layers;
import twilight;
import sky_atmosphere;
import water_glint;
import air_field;

static const uint WATER_SYSTEM_V05 = 2u;
struct AirTestWorld {
    uint waterSystem;
    uint flags;
    uint frameIndex;
    float4 cloudTuning;
    float4 airVolume;
    float4 airLayer;
    float4 weatherColor;
    float4 daylight;
    float4 lightingScale;
    float4 cloudClimate;
    float4 weather;
    float4 sunDir;
    float3 camOffset;
    float4 skyTuning;
    float4 shaftTuning;
    float4 airTuning;
    float4 lightDir;
    float4 lightRadiance;
    float4 waterTuning;
    float4 waterScatter;
    float4 fogWave0;
    float4 fogWave1;
    float4 fogWave2;
    float4 fogFeatures;
    uint64_t fogExposureAddr;
    uint64_t hpWaterConfigAddr;
    float4 fogExposureOrigin;
    int4 fogExposureDims;
};
static AirTestWorld worldPush;
// PRODUCTION_SURFACE_LIGHT

[shader("compute")]
[numthreads(1,1,1)]
void surfaceSweep(uint3 tid : SV_DispatchThreadID) {
    AirTestWorld world = {};
    world.lightRadiance = float4(1);
    world.lightingScale = float4(1);
    float y = 0.6 - 0.001 * float(tid.x);
    world.sunDir = float4(-sqrt(1.0 - y*y), y, 0, 0);
    float west = surfaceSunlight(world).x;
    world.sunDir.x *= -1;
    float east = surfaceSunlight(world).x;
    world.lightingScale.y = 0;
    float off = surfaceSunlight(world).x;
    world.lightingScale.y = 3;
    results[tid.x] = float4(west, east, off, surfaceSunlight(world).x);
}
static uint airTestVisibilityCalls;
static float airTestCloudShade;
static const float PI = 3.14159265358979323846;

struct VisibilityResult { float3 transmittance; float waterHitT; };
VisibilityResult visibility(float3 origin, float3 direction, float distance) {
    airTestVisibilityCalls++;
    VisibilityResult result;
    result.transmittance = float3(1.0);
    result.waterHitT = -1.0;
    return result;
}
float cloudSunTransmittance(AirTestWorld world, float3 origin, float3 direction) {
    // Synthetic gap begins 24 blocks from the camera. Sampling only at the camera gives zero.
    return airTestCloudShade < 0.0 ? (origin.x >= 24.0 ? 1.0 : 0.0) : airTestCloudShade;
}

static const float WATER_IOR = 1.333;
bool hpWaterActive(uint64_t addr) { return addr != 0; }
float3 hpWaterScatterPhase(float cosTheta, float phaseG) { return float3(1.0); }
static float waterTestDistance;
VisibilityResult visibility(float3 origin, float3 dir, float distance, bool waterReceiver) {
    VisibilityResult v = visibility(origin, dir, distance);
    v.waterHitT = waterTestDistance;
    return v;
}

// PRODUCTION_MATH
RWStructuredBuffer<float4> results;
StructuredBuffer<uint> spectrum;
float4 waveCpuTexel(int3 p) {
    uint index = (p.x & 127) + ((p.y & 127) << 7) + ((p.z & 63) << 14);
    uint v = spectrum[index];
    return float4(v & 255, (v>>8)&255, (v>>16)&255, v>>24) / 255.0;
}
float4 waveTexel(float3 uv) {
    float3 q = frac(uv) * float3(128,128,64) - 0.5;
    int3 p = int3(floor(q));
    float3 f = frac(q);
    float4 value = 0;
    for(int i=0; i<8; i++){
        int3 corner=int3(i&1,(i>>1)&1,i>>2);
        float3 weight=lerp(1.0-f,f,float3(corner));
        value += waveCpuTexel(p+corner)*weight.x*weight.y*weight.z;
    }
    return value;
}
// PRODUCTION_PACKETS
// PRODUCTION_WATER_SURFACE
// PRODUCTION_WATER_VOLUME
// PRODUCTION_AIR_VOLUME
// PRODUCTION_WATER_SURVIVAL
[shader("compute")]
[numthreads(1,1,1)]
void waterDiffuseProfiles(uint3 tid : SV_DispatchThreadID) {
    float3 throughput = float3(.01, float(tid.x) / 4095.0, .02);
    float full = waterDiffuseSurvival(0u, throughput);
    float balanced = waterDiffuseSurvival(1u, throughput);
    float fast = waterDiffuseSurvival(2u, throughput);
    results[tid.x] = float4(full, balanced, fast, fast * (1.0 / fast));
}


[shader("compute")]
[numthreads(1,1,1)]
void waterMeshProfiles(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(i%64, i/64)*0.5;
    float3 d = normalize(float3(0.75,-0.35,0.4));
    float motion;
    float depth = waterMeshOffset(p,d,10,13,1,12.97,motion);
    float2 point = p + depth*d.xz;
    float2 q = floor(2*point)*0.5;
    float2 uv = frac(2*point);
    float h00=waterVertexHeight(q,13,1), h11=waterVertexHeight(q+0.5,13,1);
    float h10=waterVertexHeight(q+float2(0.5,0),13,1), h01=waterVertexHeight(q+float2(0,0.5),13,1);
    float height = uv.x+uv.y<1 ? h00*(1-uv.x-uv.y)+uv.x*h10+uv.y*h01 :
        h11*(uv.x+uv.y-1)+(1-uv.x)*h01+(1-uv.y)*h10;
    results[i] = float4(depth,depth*d.y-height,
        waterMeshOffset(p,float3(0,-1,0),10,13,1)+waterVertexHeight(p,13,1),
        waterMeshOffset(p,d,10,13,0));
    float prevHeight = -waterMeshOffset(point,float3(0,-1,0),10,12.97,1);
    float3 grazing = normalize(float3(1,-0.025,0));
    float3 face = float3(0,1,0);
    float3 slope = normalize(float3(waterPacketSlope(p,13,0.02).x,1,0));
    float3 air = waterReflectionNormal(grazing,face,slope);
    float3 submerged = waterReflectionNormal(-grazing,-face,-slope);
    results[4096+i] = float4(depth*d.y-motion-prevHeight,reflect(grazing,air).y,
                             -reflect(-grazing,submerged).y,motion);
}

[shader("compute")]
[numthreads(1,1,1)]
void waterPacketProfiles(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(i % 64, i / 64) * 0.375;
    float t = 12.75;
    float2 base = waterWaveGrad(p, t, 0.02);
    float2 surface = waterSurfaceGrad(p, t, 0.02, 1.0);
    results[2*i] = float4(length(base * WATER_SURFACE_GAIN), length(surface),
        length(waterSurfaceGrad(p,t,0.65,1.0)), length(waterSurfaceGrad(p,t,0.02,0.0)));
    float2 now, prev;
    waterSurfaceGradTemporal(p,t,t-0.016,0.02,1.0,now,prev);
    float2 stalledNow, stalledPrev;
    waterSurfaceGradTemporal(p,t,t-0.2,0.02,1.0,stalledNow,stalledPrev);
    results[2*i+1] = float4(length(now - surface), length(prev - waterSurfaceGrad(p,t-0.016,0.02,1.0)),
        length(stalledPrev - waterSurfaceGrad(p,t-0.2,0.02,1.0)),
        length(waterPacketSlope(p+float2(4096,-4096),t,0.02)-waterPacketSlope(p,t,0.02)));
}

// The v0.5 surface integrates all twelve analytic waves, irrespective of
// mesh density, and rewinds up to 50 ms with the time derivative.
[shader("compute")]
[numthreads(1,1,1)]
void water05Profiles(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(i % 64, i / 64) * .375;
    float t = 12.75;
    float fp = float(i%17) * .03;
    float strength = float(i%21) * .1;
    float gain = strength * 1.50;
    float2 raw, derivative;
    waterWaveSpectrum<1>(p,t,fp,12,raw,derivative);
    float2 expected = waterBoundRoleGrad(raw,gain,.35);
    float2 expectedPrev = waterBoundRoleGrad(raw - (t-(t-.016))*.8*derivative,gain,.35);
    float2 current, previous, slowCurrent, slowPrevious;
    waterSurfaceGradTemporal(p,t,t-.016,fp,strength,current,previous,true,2.0);
    waterSurfaceGradTemporal(p,t,t-.2,fp,strength,slowCurrent,slowPrevious,true,0.0);
    results[2*i] = float4(length(current-expected),length(previous-expectedPrev),
            length(slowCurrent-expected),length(slowPrevious-waterSurfaceGrad(p,t-.2,fp,strength,true)));
    results[2*i+1] = float4(length(waterSurfaceGrad(p,t,fp,strength,true,0.0)-expected),
            length(waterSurfaceGrad(p,t,fp,strength,true,2.0)-expected),
            length(waterSurfaceGrad(p,t,fp,0.0,true)),length(previous-current));
}

// Sample the same patch with fixed light and camera. Vary the resolved
// wave normal independently of position so a detached overlay fails.
[shader("compute")]
[numthreads(1,1,1)]
void waterGlintProfiles(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 p = float2(i % 64, i / 64) / 16.0;
    float3 n = float3(0,1,0);
    float3 tilted = normalize(float3(0.08, 1, -0.04));
    float3 v = float3(0,0.8,-0.6);
    float3 l = float3(0,0.8,0.6);
    float t = 8.5;
    results[i*2] = float4(
        waterGlintResponse(n,v,l,p,t,1,0.018,0.01),
        waterGlintResponse(tilted,v,l,p,t,1,0.018,0.01),
        waterGlintResponse(n,v,l,p,t,1,0.25,0.01),
        waterGlintResponse(n,v,l,p,t+0.02,1,0.018,0.01));
    results[i*2+1] = float4(
        waterGlintResponse(n,v,l,p,t,0,0.018,0.01),
        waterGlintResponse(n,v,-l,p,t,1,0.018,0.01),
        waterGlintResponse(n,v,l,p + float2(4096,-4096),t,1,0.018,0.01),
        waterGlintResponse(n,v,v,p,t,1,0.018,0.01));
}

[shader("compute")]
[numthreads(1, 1, 1)]
void airVolumeGates(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    worldPush.flags = 192u;
    worldPush.fogFeatures = float4(0.0);
    worldPush.fogExposureAddr = 0;
    worldPush.camOffset = float3(0);
    worldPush.skyTuning = float4(192,1,1,1);
    worldPush.frameIndex = 100u;
    worldPush.sunDir = float4(0,1,0,1);
    worldPush.shaftTuning = float4(1.65,0.86,0.62,96);
    worldPush.airTuning = float4(2,1.6,0.72,0);
    worldPush.cloudTuning = float4(2, 24, 1, 0);
    worldPush.airVolume = float4(0.004, 0.004, 64, 512);
    worldPush.airLayer = float4(0.004, 0.0625, 64, 0);
    worldPush.weatherColor = float4(0.5, 0.6, 0.7, 0);
    worldPush.weather = float4(0.0);
    worldPush.lightDir = float4(0, 1, 0, 0);
    worldPush.lightRadiance = float4(21, 21, 21, 0);
    worldPush.waterTuning = float4(0, 0, 0, 1);
    airTestVisibilityCalls = 0u;
    airTestCloudShade = 1.0;
    float distance = 100.0;
    bool sampleShafts = true;
    if (i == 0u) worldPush.flags = 0u;
    if (i == 1u) worldPush.flags = 64u;
    if (i == 2u) worldPush.flags = 128u;
    if (i == 4u) { worldPush.flags = 128u; sampleShafts = false; }
    if (i == 5u) { worldPush.airVolume.x = 0.0; worldPush.airLayer.x = 0.0; }
    if (i == 6u) worldPush.airVolume.x = 0.0;
    if (i == 7u) worldPush.airLayer.x = 0.0;
    if (i == 8u) distance = -1.0;
    if (i == 9u) worldPush.airVolume.w = 0.0;
    if (i == 10u) worldPush.lightRadiance = float4(0.0);
    if (i == 11u) airTestCloudShade = 0.0;
    if (i == 12u) distance = 10000.0;
    if (i == 13u) distance = 512.0;
    if (i >= 16u) {
        worldPush.airTuning.x = float((i - 16u) % 3u);
        worldPush.flags = 128u;
        if (i >= 19u && i < 22u) airTestCloudShade = -1.0;
        if (i == 27u || i == 28u) {
            worldPush.sunDir = float4(1,0.10,0,1);
            if (i == 28u) worldPush.shaftTuning.y = 0.0;
        }
        if (i == 29u || i == 30u) {
            worldPush.flags = 64u;
            worldPush.sunDir = float4(1,0.10,0,1);
            worldPush.shaftTuning.y = i == 29u ? 0.0 : 1.0;
        }
        if (i == 22u) worldPush.shaftTuning.x = 0.0;
        if (i == 23u) worldPush.sunDir.w = 0.0;
        if (i >= 31u) {
            worldPush.sunDir = float4(-0.998,0.067,0,0.95);
            worldPush.lightDir = float4(-0.998,0.067,0,0);
            worldPush.lightRadiance = float4(1.28,0.96,0.76,0) * 7.0;
            worldPush.shaftTuning.y = i == 31u ? 0.65 : 0.0;
        }
        if (i == 24u) { worldPush.airTuning.y = 0.0; airTestCloudShade = 0.0; }
        if (i == 25u || i == 26u) {
            worldPush.flags = 192u;
            worldPush.fogExposureAddr = 1;
            worldPush.fogExposureOrigin = float4(-32, 0, -32, 0);
            worldPush.fogExposureDims = int4(64, 128, 64, 0);
            distance = 20.0;
        }
    }
    if (i == 14u || i == 15u) {
        worldPush.fogExposureAddr = 1; // CPU scene stub returns a uniform clear local field.
        worldPush.fogExposureOrigin = float4(-32, 0, -32, 0);
        worldPush.fogExposureDims = int4(64, 128, 64, 0);
        if (i == 15u) distance = 20.0;
    }
    AirVolumeResult value = integrateAirVolume(float3(0, 64, 0), float3(1, 0, 0),
            distance, sampleShafts, 7u);
    results[2u * i] = float4(value.radiance, value.transmittance.x);
    results[2u * i + 1u] = float4(float(airTestVisibilityCalls), value.transmittance);
}

[shader("compute")]
[numthreads(1, 1, 1)]
void airVolumeSinglePassVariants(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    worldPush.flags = 192u;
    worldPush.fogWave0 = float4(0.02, 0.003, 0.01, 0.4);
    worldPush.fogWave1 = float4(-0.015, 0.002, 0.02, 2.1);
    worldPush.fogWave2 = float4(-0.002, 0.02, -0.003, 4.7);
    worldPush.fogFeatures = float4(0.85, 0, 0, 0);
    worldPush.fogExposureAddr = 0;
    worldPush.camOffset = float3(0);
    worldPush.skyTuning = float4(192,1,1,1);
    worldPush.frameIndex = 100u;
    worldPush.sunDir = float4(0,1,0,1);
    worldPush.shaftTuning = float4(1.65,0.86,0.62,96);
    worldPush.airTuning = float4(2,1.6,0.72,0);
    worldPush.cloudTuning = float4(2, 24, 1, 0);
    worldPush.airVolume = float4(0.004, 0.004, 64, 512);
    worldPush.airLayer = float4(0.004, 0.0625, 64, 0.006);
    worldPush.weatherColor = float4(0.5, 0.6, 0.7, 0);
    worldPush.weather = float4(0.0);
    worldPush.lightDir = float4(0, 1, 0, 0);
    worldPush.lightRadiance = float4(21, 21, 21, 0);
    worldPush.waterTuning = float4(0, 0, 0, 1);
    airTestVisibilityCalls = 0u;
    airTestCloudShade = 1.0;
    if (i == 0u) worldPush.flags = 64u;
    if (i == 1u) worldPush.flags = 128u;
    if (i == 2u) worldPush.flags = 192u;
    if (i == 3u) airTestCloudShade = 0.0;
    AirVolumeResult value = integrateAirVolume(float3(0, 64, 0), float3(0.8, 0.1, 0.59),
            250.0, true, 13u, false);
    results[2u * i] = float4(value.radiance, value.transmittance.x);
    results[2u * i + 1u] = float4(float(airTestVisibilityCalls), value.transmittance);
}

[shader("compute")]
[numthreads(1, 1, 1)]
void airLayerProfiles(uint3 tid : SV_DispatchThreadID) {
    AirLayers layers;
    layers.haze = float4(0.001, 0.012, 64, 512);
    layers.ground = float4(0, 0.0625, 64, 0);
    layers.wave0 = float4(0.02, 0.0, 0.01, 0.4);
    layers.wave1 = float4(-0.002, 0.02, 0.002, 2.1);
    layers.wave2 = float4(-0.01, 0, 0.02, 4.7);
    layers.eyeXZ = float2(0.0);
    layers.radius = 1024.0;
    layers.bankStrength = 0.062;
    float3 pos = float3(float(tid.x % 16) * 16.0, 64, float(tid.x / 16) * 16.0);
    float3 bank = bankProfile(layers, pos);
    float3 up = float3(0,1,0);
    float2 low = layerDepth(layers,pos,up,5.0);
    float2 high = layerDepth(layers,pos + 96.0 * up,up,5.0);
    layers.wave0.w += 512.0;
    layers.wave1.w -= 512.0;
    float3 wrapped = bankProfile(layers, pos);
    results[2*tid.x] = float4(bank, low.y);
    results[2*tid.x+1] = float4(wrapped, high.y);
    layers.radius = 192.0;
    layers.eyeXZ = pos.xz - float2(192.0,0);
    float2 outside = layerDepth(layers,pos,up,5.0);
    layers.eyeXZ = pos.xz - float2(154.0,0);
    float2 edge = layerDepth(layers,pos,up,5.0);
    results[512+tid.x] = float4(outside, edge);

}

[shader("compute")]
[numthreads(1,1,1)]
void twilightProfiles(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    // Measured 26.3 angles at 23500 / 13000 with the standard 30 degree tilt.
    float3 dawn = normalize(float3(0.997, 0.068, 0.039));
    float3 dusk = normalize(float3(-0.998, -0.053, -0.031));
    float3 sun = i < 3 ? dawn : i < 6 ? dusk : i == 6 ? float3(0,1,0) : float3(0,-1,0);
    float3 view = i == 1 || i == 4 ? -sun : sun;
    float2 w = twilightWeights(sun, 0.0, i == 5 ? 0.0 : 1.0);
    float3 glow = twilightInscatter(view, sun, w, i == 2 ? 0.0 : 1.0, 0.68);
    results[i] = float4(glow, twilightSkyScale(w.y).z);
    float3 side = normalize(float3(-1.0, 0.04, 0.48));
    float3 offAxis = twilightInscatter(side, sun, w, 0.6, 0.68);
    float3 wider = twilightInscatter(side, sun, w, 0.6, 1.0);
    results[8+i] = float4(offAxis, wider.x);
}

[shader("compute")]
[numthreads(1,1,1)]
void waterVolumeGates(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    worldPush.frameIndex = 123u;
    worldPush.waterScatter = float4(float(i % 3u), i == 4u ? 0.0 : 1.0, 0.42, 0);
    worldPush.waterTuning = float4(0,0,0,1);
    waterTestDistance = i == 6u ? 24.0 : 2.0;
    airTestVisibilityCalls = 0u;
    airTestCloudShade = i == 5u ? 0.0 : 1.0;
    float3 base = float3(0.25,0.06,0.02);
    float3 ext = waterEffectiveExtinction(base, true, 1.0);
    float3 light = i == 7u ? float3(0) : float3(21);
    float3 color = integrateWaterSingleScatter(float3(0), float3(0,1,0), 12, base, ext,
            exp(-ext * 12.0), light, float3(0,1,0), i == 3u ? 0.0 : 1.0);
    results[2*i] = float4(color, float(airTestVisibilityCalls));
    float visibility = waterFogGuideWeight(ext.y, float(i), 1.0);
    results[2*i+1] = float4(waterSunTransmission(base, float(i)-1.0, 1.0), visibility);
}

[shader("compute")]
[numthreads(1,1,1)]
void duskSequence(uint3 tid : SV_DispatchThreadID) {
    float elevation = 0.25 - 0.001 * float(tid.x);
    float3 sun = float3(-sqrt(1.0 - elevation * elevation), elevation, 0.0);
    float2 w = twilightWeights(sun, 0.0, 1.0);
    float3 center = twilightInscatter(float3(-1,0,0), sun, w, 1.0, 0.66);
    float3 wing = twilightInscatter(normalize(float3(-1,0,0.70)), sun, w, 1.0, 0.66);
    float3 above = twilightInscatter(normalize(float3(-1,0.18,0.70)), sun, w, 1.0, 0.66);
    results[tid.x] = float4(center.x, wing.x, above.x, twilightSkyScale(w.y).g);
}

[shader("compute")]
[numthreads(1,1,1)]
void sunsetShape(uint3 tid : SV_DispatchThreadID) {
    float3 sun = float3(-1,0,0);
    float3 horizontal = normalize(float3(-1,0,0.09));
    float3 vertical = normalize(float3(-1,0.09,0));
    float2 w = twilightWeights(sun, 0, 1);
    float3 wing = normalize(float3(-1,0.015,0.70));
    float3 edge = normalize(float3(-1,0.08,0.70));
    results[0] = float4(sunsetAureole(horizontal, sun, 0.66), sunsetAureole(vertical, sun, 0.66),
            twilightInscatter(wing, sun, w, 1, 0.66).x, twilightInscatter(edge, sun, w, 1, 0.66).x);
}

// Sweep through the entire western descent. Rows hold west, south,
// east, north, the upper sky, and the physical horizon integral.
[shader("compute")]
[numthreads(1,1,1)]
void twilightCompass(uint3 tid : SV_DispatchThreadID) {
    float elevation = 0.25 - 0.00025 * float(tid.x);
    float3 sun = float3(-sqrt(1.0 - elevation * elevation), elevation, 0.0);
    float2 w = twilightWeights(sun, 0, 1);
    float3 views[5] = {float3(-1,0,0),float3(0,0,1),float3(1,0,0),float3(0,0,-1),
                      normalize(float3(-1,0.28,0))};
    for (uint j=0; j<5; j++) {
        float3 v = views[j];
        results[tid.x*6+j] = float4(twilightInscatter(v, sun, w, 1.0, 0.66), w.y);
    }
    results[tid.x*6+5] = float4(atmosphere(views[0], sun), 0.0);
}
