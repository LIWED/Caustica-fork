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

// Begin attenuating diffuse skylight before the red horizon becomes visible.
// The late twilight scale already handles the sun below the horizon.
public float eveningSkyTransmission(float3 sun, float rain) {
    float lowWest = smoothstep(0.0, 0.8, -sun.x) * (1.0 - smoothstep(0.16, 0.76, sun.y));
    return 1.0 - 0.42 * lowWest * smoothstep(-0.04, 0.14, sun.y) * (1.0 - saturate(rain));
}

// Angular distance keeps the scattering lobe round. As the sun sets only
// the atmosphere above its shadow remains illuminated near the horizon.
public float sunsetAureole(float3 rd, float3 sun, float width) {
    float3 axis = normalize(float3(sun.x, max(sun.y, -0.012), sun.z));
    float radius = 0.135 * max(width, 0.2);
    return exp2(-max(0.0, 2.0 - 2.0 * dot(rd, axis)) / (radius * radius));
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
        float angular = max(0.0, 1.0 - dot(rd.xz, sun.xz)
                * rsqrt(max(dot(sun.xz, sun.xz) * dot(rd.xz, rd.xz), 1e-6)));
        float wings = exp2(-4.0 * angular / max(width * width, 0.04));
        float ridge = 0.001 + 0.019 * wings;
        float h = (height - ridge) / (0.015 + 0.025 * wings);
        float band = wings * exp2(-h * h);
        float haze = wings * wings * wings * exp2(-75.0 * height * height);
        float halo = sunsetAureole(rd, sun, width);
        float ember = smoothstep(-0.15, -0.035, sun.y);
        glow += weights.y * ((float3(0.102, 0.008, 0.00013) * band
                + float3(0.047, 0.0028, 0.00010) * haze) * (0.24 + 0.76 * window)
                + float3(0.159, 0.016, 0.00027) * halo * ember * window);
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
