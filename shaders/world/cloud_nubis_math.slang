// Original bounded cloud math, also compiled by the CPU contract harness.
module cloud_nubis_math;

public bool volumeCloudInterval(float y, float dy, float bottom, float height,
                                float limit, out float nearT, out float farT) {
    nearT = 0.0;
    farT = max(0.0, min(limit, 16384.0));
    if (height <= 0.0 || farT <= 0.0) return false;
    if (abs(dy) < 1.0e-6) return y >= bottom && y <= bottom + height;
    float a = (bottom - y) / dy;
    float b = (bottom + height - y) / dy;
    nearT = max(0.0, min(a, b));
    farT = min(farT, max(a, b));
    return farT > nearT;
}

// Independent Slang implementation of the HanPi Volume Cloud diffusion model
// by AshenOneArt. https://github.com/AshenOneArt/HPVolumeCloud
// tau is the optical depth before the segment, delta its extinction depth.
// With water albedo 0.999, absorption to the entry and diffusion to the
// midpoint combine into one exponent. The kernel has units of 1/block^2.
public float cloudPhiStep(float tau, float delta, float sigma, float radius) {
    float midpoint = tau + 0.5 * delta;
    float survival = exp(-0.001 * tau - sqrt(0.003) * midpoint);
    float isotropic = 1.0 - exp(-0.2 * midpoint);
    return (0.999 * delta * sigma / radius) * survival * isotropic;
}

// Apply only to the diffuse daylight source. The wrapped cosine admits
// lateral diffusion on the dark side. Local optical thickness protects
// tenuous edges and keeps the base of a thin bank from becoming a dark line.
public float cloudBoundaryWeight(float2 slope, float3 sun, float height, float tau, float farSun) {
    float3 normal = normalize(float3(-slope.x, 1.0, -slope.y));
    float facing = saturate((dot(normal, sun) + 0.35) / 1.35);
    float incident = lerp(0.57, 1.0, facing) * lerp(0.82, 1.0, saturate(farSun));
    float base = 1.0 - smoothstep(0.015, 0.53, height);
    float interior = smoothstep(0.12, 1.16, tau);
    return lerp(1.0, incident * (1.0 - 0.38 * base), interior);
}

// Relative response to retained moisture, not the live precipitation flag.
// Use one clock for all decks so stopping rain, pausing and reopening the
// sky never reseed the field. Higher decks hold their weather contribution.
public float3 cloudDeckMoisture(float rain, float storm) {
    float wet = saturate(rain + 0.45 * storm);
    return float3(smoothstep(0.25, 1.00, wet), smoothstep(0.12, 0.88, wet),
                  smoothstep(0.00, 0.64, wet));
}

// Bits 10..17 encode 0..200 percent plus one. Unset keeps the original profile.
public float cloudSoftnessBias(uint features) {
    uint encoded = (features >> 10u) & 255u;
    return encoded == 0u ? 0.0 : clamp((float(encoded)-101.0)*0.01,-1.0,1.0);
}

// A monotone transform preserves zero density and the coarse upper bound.
// Sharpen thin transitions without turning faint cloud into an opaque shell.
public float cloudEdgeDensity(float density, float bias) {
    if (bias == 0.0 || density <= 0.0 || density >= 1.0) return density;
    float shaped = bias < 0.0 ? smoothstep(0.085,0.71,density)
                              : sqrt(density) * (0.78 + 0.22*density);
    return lerp(density, shaped, abs(bias) * (bias < 0 ? 0.94 : 0.74));
}

public float volumeCloudProfile(float h) {
    return smoothstep(0.0, 0.10, h) * (1.0 - smoothstep(0.68, 1.0, h));
}

// Conservative, disjoint envelopes only bound the march. The actual cloud bases
// and tops vary inside them, so widening these bounds does not create flat decks.
public float2 volumeCloudLayerBounds(float referenceHeight, int layer, float rain, float thunder) {
    rain = saturate(rain);
    thunder = saturate(thunder);
    float bottom = referenceHeight - 72.0 - rain * 24.0;
    float height = 408.0 + rain * 96.0 + thunder * 80.0;
    float middle = bottom + height + 28.0;
    float middleHeight = 160.0 + rain * 32.0;
    if (layer == 0) return float2(bottom, height);
    if (layer == 1) return float2(middle, middleHeight);
    return float2(middle + middleHeight + 60.0, 112.0);
}

// Reuse channels of the height-independent weather tap: no additional density
// lookup is needed for an uneven cloud base, billowing top and varying depth.
public float2 volumeCloudColumn(float4 shape, int layer, float rain = 0.0) {
    shape = saturate(shape);
    float bottom;
    float depth;
    if (layer == 0) {
        // Low weather inputs: band weight, regional lift, gap variation, convection.
        bottom = 0.03 + (0.445 - 0.12 * saturate(rain)) * smoothstep(0.24, 0.77, shape.g)
                      + 0.018 * shape.b;
        depth = (0.17 + 0.26 * smoothstep(0.25, 0.73, shape.r) + 0.53 * shape.a) * (0.98 - bottom);
    } else if (layer == 1) {
        bottom = 0.04 + 0.39 * smoothstep(0.18, 0.82, shape.g);
        depth = (0.32 + 0.56 * shape.b) * (1.0 - bottom - 0.04);
    } else {
        bottom = 0.03 + 0.31 * shape.g;
        depth = (0.56 + 0.39 * shape.r) * (1.0 - bottom - 0.03);
    }
    return float2(bottom, depth);
}

// Distribute a single budget, including the eight-segment reflection fallback.
public int cloudLayerSteps(int budget, int layers, int layer) {
    int middle = layers >= 2 ? budget / 4 : 0;
    int high = layers >= 3 ? max(1, budget / 8) : 0;
    return layer == 0 ? budget - middle - high : (layer == 1 ? middle : high);
}

// A single scalar suffices to reproject any mixture of the three winds.
public float cloudWindCoordinate(int layer) {
    return layer == 0 ? 1.0 : (layer == 1 ? 0.0 : -0.88);
}

public float2 cloudWind(float coordinate) {
    return lerp(float2(-0.53, -0.77), float2(0.72, -0.42), coordinate);
}

public int volumeCloudBudget(int quality, float requested) {
    return clamp(int(requested), 8, quality == 0 ? 12 : (quality == 1 ? 24 : 40));
}

// Independent spatial scramble plus a low-discrepancy time rotation. The cloud
// integral must not share fixed horizontal sample heights between nearby pixels.
// No external blue-noise texture or shader-pack implementation is used.
public float volumeCloudRayPhase(uint2 pixel, uint frame, uint salt) {
    uint h = pixel.x * 0x68bc21ebu ^ pixel.y * 0x02e5be93u ^ salt;
    h = (h ^ (h >> 16u)) * 0x7feb352du;
    h = (h ^ (h >> 15u)) * 0x846ca68bu;
    h ^= h >> 16u;
    float spatial = float(h >> 8u) * (1.0 / 16777216.0);
    return frac(spatial + float(frame & 4095u) * 0.61803398875);
}

public float volumeCloudStratumPhase(float rayPhase, int step, int layer) {
    return frac(rayPhase + float(step) * 0.38196601125 + float(layer) * 0.41421356237);
}

// A distance integral, not optical depth divided by sample count: increasing the
// quality must not systematically darken a uniform medium.
public float volumeCloudOpacity(float density, float extinction, float distance) {
    return 1.0 - exp(-max(density, 0.0) * max(extinction, 0.0) * max(distance, 0.0));
}

public float2 volumeCloudUv(float3 direction) {
    return float2(atan2(direction.z, direction.x) * (0.5 / 3.14159265359) + 0.5,
                  acos(clamp(direction.y, -1.0, 1.0)) / 3.14159265359);
}

public float3 volumeCloudDirection(float2 uv) {
    float phi = (uv.x - 0.5) * (2.0 * 3.14159265359);
    float theta = uv.y * 3.14159265359;
    return float3(cos(phi) * sin(theta), cos(theta), sin(phi) * sin(theta));
}
