// The near renderer and distant resolve share a world-space air column.
// Dry air, humid ground air and drifting banks have distinct height profiles.
module air_layers;
import air_density;
import air_noise;
import air_field;

public struct AirLayers {
    public float4 haze;
    public float4 ground;
    public float4 wave0;
    public float4 wave1;
    public float4 wave2;
    public float bankStrength;
    public float2 eyeXZ;
    public float radius;
};

// The two horizontal wind coordinates are invariant under terrain rebasing.
// Keep the scales periodic under the CPU's 512-cell phase wrap.
public float3 bankProfile(AirLayers layers, float3 p) {
    float3 q = float3(dot(p, layers.wave0.xyz) + layers.wave0.w,
                      dot(p, layers.wave1.xyz) + layers.wave1.w,
                      dot(p, layers.wave2.xyz) + layers.wave2.w);
    float body = fogValueNoise(float3(q.x, 0.5 * q.y, q.z));
    float detail = fogValueNoise(q * float3(2.0, 4.0, 2.0) + float3(2.0, 0.5, -1.0) * body);
    float coverage = smoothstep(0.30, 0.71, body + 0.38 * (detail - 0.5));
    float thickness = rcp(max(layers.ground.y, 0.001));
    float center = layers.ground.z + thickness * (0.10 + 0.75 * (body - 0.5) + 0.20 * (detail - 0.5));
    float width = thickness * lerp(0.11, 0.43, coverage);
    return float3(layers.bankStrength * coverage, rcp(width), center);
}

// x = high haze optical depth, y = droplet optical depth. Integrating height
// within each stratum keeps thin banks visible when looking down from above.
public float2 layerDepth(AirLayers layers, float3 ro, float3 rd, float span) {
    float4 h = layers.haze;
    float4 g = layers.ground;
    float haze = heightOpticalDepth(ro, rd, span, h.x, h.y, h.z);
    float mist = airBandOpticalDepth(ro, rd, span, g.x, g.y, g.z);
    if (layers.bankStrength > 0.0) {
        float a = ro.y - g.z, b = a + rd.y * span;
        float nearest = a * b <= 0.0 ? 0.0 : min(abs(a), abs(b));
        if (nearest * g.y < 5.0) {
            float f = abs(b - a) > 1e-5 ? saturate(-a / (b - a)) : 0.5;
            float probe = lerp(0.5, f, smoothstep(0.2, 1.0, abs(b - a) * g.y));
            float3 point = ro + rd * (span * probe);
            // Bound only the local moving banks. Haze may continue over the
            // horizon, and a vertical flight must not push the banks away.
            float range = max(layers.radius, 1.0);
            float fade = 1.0 - smoothstep(range * 0.65, range * 0.96, length(point.xz - layers.eyeXZ));
            if (fade > 0.0) {
                float3 bank = bankProfile(layers, point);
                mist += fade * airBandOpticalDepth(ro, rd, span, bank.x, bank.y, bank.z);
            }
        }
    }
    return float2(haze, mist);
}

public float2 airLayerSpan<T : IAirFieldReader>(T reader, float3 origin, int3 dims, AirLayers layers,
        float3 ro, float3 rd, float span, uint taps) {
    if (!(span > 0.0)) return float2(0.0);
    if (dims.x == 0 && layers.bankStrength <= 0.0) return layerDepth(layers, ro, rd, span);
    float2 depth = float2(0.0);
    float width = span / float(taps);
    [loop] for (uint j = 0; j < taps; ++j) {
        float3 start = ro + rd * (float(j) * width);
        float exposure = 1.0;
        if (dims.x > 0) exposure = airExposureAt(reader, origin, dims, start + rd * (0.5 * width));
        if (exposure > 0.0) depth += exposure * layerDepth(layers, start, rd, width);
    }
    return depth;
}

// Sky light supplies the ambient colour. Water droplets scatter the spectrum
// more evenly than high haze. Neither receives the directional warmth control.
public float3 airSkyScatter(float3 sky, float2 depth) {
    float total = depth.x + depth.y;
    float mist = depth.y / max(total, 1e-7);
    float grey = dot(sky, float3(0.2126, 0.7152, 0.0722));
    float3 mistColor = lerp(sky, float3(grey), 0.74) * 0.78;
    return lerp(sky, mistColor, mist) * (1.0 - exp(-total));
}
