// Directional twilight for the atmosphere and suspended droplets. The sun,
// rather than the active NEE light, locates the glow after moon takeover.
module twilight;

public float2 twilightWeights(float3 sun, float rain, float duskStrength) {
    float clear = 1.0 - saturate(rain);
    float sunrise = smoothstep(0.0, 0.9, sun.x) * smoothstep(-0.07, 0.045, sun.y)
            * (1.0 - smoothstep(0.11, 0.35, sun.y));
    float sunset = smoothstep(0.0, 0.9, -sun.x) * smoothstep(-0.18, -0.055, sun.y)
            * (1.0 - smoothstep(-0.018, 0.16, sun.y));
    return float2(sunrise, sunset * duskStrength) * clear;
}

// Approximate a lit horizon under the cloud deck, plus a narrow aureole at
// sunrise. Emission is angular and attenuated by the existing cloud trace.
public float3 twilightInscatter(float3 rd, float3 sun, float2 weights, float transmission, float width) {
    float separation = max(0.0, 1.0 - dot(rd, sun));
    float height = rd.y;
    float window = 0.08 + 0.92 * sqrt(saturate(transmission));
    float3 glow = float3(0.0);
    if (weights.x > 0.0) {
        float halo = exp2(-22.0 * separation);
        float core = halo * halo * halo * halo;
        float horizon = exp2(-72.0 * height * height - 5.0 * separation);
        glow += weights.x * window * (float3(1.0, 0.43, 0.045) * (1.1 * horizon + 5.0 * halo)
                + float3(1.0, 0.72, 0.23) * (48.0 * core));
    }
    if (weights.y > 0.0) {
        // Measure the dusk falloff around the sun's azimuth on the horizon,
        // even once the actual solar disc has dipped below it.
        float angular = max(0.0, 1.0 - dot(rd.xz, sun.xz) * rsqrt(max(dot(sun.xz, sun.xz), 1e-5)));
        float invWidth2 = rcp(max(width * width, 0.04));
        float horizon = exp2(-128.0 * height * height * invWidth2);
        float rim = exp2((-255.0 * height * height - 36.0 * angular) * invWidth2);
        glow += weights.y * (0.42 + 0.58 * window)
                * (float3(0.016, 0.0022, 0.00006) * horizon * exp2(-8.0 * angular * invWidth2)
                + float3(0.165, 0.028, 0.00018) * rim);
    }
    return glow;
}

public float3 twilightSkyScale(float sunset) {
    return lerp(float3(1.0), float3(0.012, 0.017, 0.025), saturate(sunset));
}


// Desaturate the broad atmospheric component separately from the small
// orange rim, so increasing afterglow intensity never turns the sky pink.
public float3 duskAmbient(float3 color, float dusk) {
    float grey = dot(color, float3(0.2126, 0.7152, 0.0722));
    return lerp(color, float3(grey), 0.82 * saturate(dusk)) * twilightSkyScale(dusk);
}
