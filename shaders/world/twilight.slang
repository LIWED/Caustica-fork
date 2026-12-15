// Directional twilight for the atmosphere and suspended droplets. The sun,
// rather than the active NEE light, locates the glow after moon takeover.
module twilight;

public float2 twilightWeights(float3 sun, float rain, float duskStrength) {
    float clear = 1.0 - saturate(rain);
    float sunrise = smoothstep(0.0, 0.9, sun.x) * smoothstep(-0.07, 0.045, sun.y)
            * (1.0 - smoothstep(0.11, 0.35, sun.y));
    float sunset = smoothstep(0.0, 0.9, -sun.x) * smoothstep(-0.30, -0.035, sun.y)
            * (1.0 - smoothstep(0.01, 0.21, sun.y));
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
        // A narrow red line runs along the horizon. Its upper and lower
        // envelopes widen independently toward the setting azimuth.
        float lateral = angular / max(width * width, 0.04);
        float wings = exp2(-2.8 * lateral);
        float crown = exp2(-9.0 * lateral);
        float thickness = 0.008 + 0.085 * crown + 0.043 * wings;
        float h = height / (thickness * (height > 0.0 ? 1.0 : 0.63));
        float veil = wings * exp2(-h * h);
        float core = exp2(-28.0 * lateral - 420.0 * height * height);
        glow += weights.y * (0.30 + 0.70 * window)
                * (float3(0.079, 0.0045, 0.00014) * veil
                + float3(0.185, 0.023, 0.00028) * core);
    }
    return glow;
}

public float3 twilightSkyScale(float sunset) {
    // Blend in stops: a linear interpolation from a tiny minimum produced
    // a second bright flash just as the warm band faded.
    return exp2(float3(-4.75, -4.80, -4.15) * saturate(sunset));
}


// Desaturate the broad atmospheric component separately from the small
// orange rim, so increasing afterglow intensity never turns the sky pink.
public float3 duskAmbient(float3 color, float dusk) {
    float grey = dot(color, float3(0.2126, 0.7152, 0.0722));
    return lerp(color, float3(grey), 0.82 * saturate(dusk)) * twilightSkyScale(dusk);
}
