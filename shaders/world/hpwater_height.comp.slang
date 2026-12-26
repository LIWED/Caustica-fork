// Share the exact current and previous wave heights across primary rays.
import world_common;
import world_core;
import hpwater;

[shader("compute")]
[numthreads(16, 16, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    if (any(tid.xy >= uint(HPWATER_HEIGHT_SIZE)) || worldPush.hpWaterConfigAddr == 0) return;
    HpWaterConfig cfg = hpWaterLoadConfig(worldPush.hpWaterConfigAddr);
    if (cfg.heightAddr == 0) return;
    float2 relative = float2(cfg.heightOrigin + int2(tid.xy)) * 0.5;
    float2 domain = relative + worldPush.waterAnchor.xy;
    float strength = (worldPush.flags & 16u) != 0u ? worldPush.waterTuning.x : 0.0;
    float heave = worldWaterWaveHeave(worldPush.waterWaveShape);
    float current = hpWaterVertexHeight(cfg, domain, relative, worldPush.waterParams.w, strength, false, heave);
    float previous = hpWaterVertexHeight(cfg, domain, relative, worldPush.waterAnchor.z, strength, true, heave);
    DevicePtr<float2> heights = DevicePtr<float2>(cfg.heightAddr);
    heights[tid.x + tid.y * uint(HPWATER_HEIGHT_SIZE)] = float2(current, previous);
}
