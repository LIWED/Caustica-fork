// Directional twilight for the atmosphere and suspended droplets. The sun,
// rather than the active NEE light, locates the glow after moon takeover.
module twilight;

public float2 twilightWeights(float3 sun, float rain, float duskStrength) {
    float clear = 1.0 - saturate(rain);
    float sunrise = smoothstep(0.0, 0.9, sun.x) * smoothstep(-0.07, 0.045, sun.y)
            * (1.0 - smoothstep(0.11, 0.35, sun.y));
    float sunset = smoothstep(0.0, 0.9, -sun.x) * smoothstep(-0.255, -0.057, sun.y)
            * (1.0 - smoothstep(0.018, 0.245, sun.y));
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

// Height above the horizon controls extinction, while azimuth controls
// how long the high atmosphere remains lit after the sun has gone down.
// The east enters shadow before the flanks and the solar meridian.
public float sunsetFacing(float3 rd, float3 sun) {
    float az = dot(rd.xz, sun.xz) * rsqrt(max(1e-6, dot(rd.xz,rd.xz)*dot(sun.xz,sun.xz)));
    return saturate(0.5 + 0.5 * az);
}

public float3 sunsetLightColor(float elevation) {
    float gold = smoothstep(-0.008, 0.056, elevation);
    float red = 1.0 - smoothstep(-0.064, 0.012, elevation);
    float3 fire = lerp(float3(1, 0.24, 0.025), float3(1, 0.017, 0.0005), red);
    return lerp(fire, float3(1, 0.60, 0.095), gold);
}

public float3 sunsetScatter(float3 rd, float3 sun, float width) {
    float f = sunsetFacing(rd, sun);
    float side = f*f;
    float facing = side * side;
    float y = sun.y;
    float late = 1.0 - smoothstep(-0.10, 0.04, y);
    float remaining = smoothstep(-0.075 - 0.125 * f, 0.028 - 0.090 * f, y);
    float column = exp2(-5.0 * (1.0 - f) / max(0.22, width));
    float warm = smoothstep(-0.032, 0.060, y);
    float height = rd.y;
    float crest = 0.012 + 0.026 * column + 0.021 * warm;
    float z = (height - crest) / (0.063 + 0.066 * column + 0.023 * warm);
    float belt = exp2(-z*z);
    float horizon = exp2(-height*height * 255.0);
    float high = height - 0.17;
    float air = exp2(-high*high * 12.0);
    float3 ember = float3(1.0, 0.012, 0.0005);
    float3 light = sunsetLightColor(y);
    float3 rim = lerp(ember, light, 0.19 + 0.42 * warm);
    float3 sky = lerp(float3(0.34, 0.041, 0.042), float3(0.70, 0.31, 0.15), warm);
    float3 horizonLight = rim * horizon * (0.20 + 0.19 * side);
    // The longer path at the very horizon loses green first. Above
    // the horizon a thinner amber layer stays lit for a little longer.
    float shoulder = smoothstep(0.0, 0.13, height);
    float3 bandColor = lerp(light, sunsetLightColor(y + 0.043), shoulder * 0.62);
    float3 band = bandColor * belt * (0.25 + 0.82 * column);
    float3 upper = sky * air * (0.52 + 0.48 * facing) * (0.30 + 0.70 * shoulder);
    float halo = sunsetAureole(rd, sun, width);
    float3 core = lerp(light, float3(1.0, 0.70, 0.15), warm);
    float brightness = 0.023 + 0.74 * warm;
    float corona = exp2(-19.0 * max(0.0, 1.0 - dot(rd, sun)));
    return remaining * (brightness * (horizonLight + band + upper)
        + core * halo * (0.017 * (1.0 - late) + 4.7 * warm * warm) + core * corona * (0.74 * warm * warm));
}

public float3 twilightInscatter(float3 rd, float3 sun, float2 weights, float transmission, float width) {
    float separation = max(0.0, 1.0 - dot(rd, sun));
    float window = 0.08 + 0.92 * sqrt(saturate(transmission));
    float3 glow = float3(0.0);
    if (weights.x > 0.0) {
        float halo = exp2(-22.0 * separation);
        float core = halo * halo * halo * halo;
        float horizon = exp2(-72.0 * rd.y * rd.y - 5.0 * separation);
        glow += weights.x * window * (float3(1.0, 0.43, 0.045) * (1.1 * horizon + 5.0 * halo)
                + float3(1.0, 0.72, 0.23) * (48.0 * core));
    }
    if (weights.y > 0.0)
        glow += weights.y * (0.22 + 0.78 * window) * sunsetScatter(rd, sun, width);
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
