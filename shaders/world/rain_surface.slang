// Rain puddles are world-anchored material changes, not extra geometry. Terrain primitives are
// marked as rain-exposed by the CPU mesher; closest-hit must not issue additional sky ray queries.
module rain_surface;

import world_common;
import math;

float rainHash(int2 cell) {
    uint seed = asuint(cell.x) * 1664525u ^ asuint(cell.y) * 1013904223u;
    return float(pcg(seed) >> 8u) * (1.0 / 16777216.0);
}

float rainNoise(float2 p) {
    int2 cell = int2(floor(p));
    float2 f = frac(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = lerp(rainHash(cell), rainHash(cell + int2(1, 0)), f.x);
    float b = lerp(rainHash(cell + int2(0, 1)), rainHash(cell + int2(1, 1)), f.x);
    return lerp(a, b, f.y);
}

public float rainPuddle(float3 hitPos, float3 geometricNormal, float wetness, float rain, float2 worldAnchor) {
    if ((wetness <= 0.001 && rain <= 0.02) || geometricNormal.y < 0.85) return 0.0;
    float wet = saturate(wetness);
    float2 worldXZ = hitPos.xz + worldAnchor;
    float noise = rainNoise(worldXZ * 0.42);
    // Preserve the small puddles visible as soon as rain starts; the persistent wetness
    // then spreads those patches and eventually covers all exposed ground.
    float initial = saturate(rain) * smoothstep(0.58, 0.70, noise);
    // Puddles spread from local depressions to the whole exposed surface as rain continues.
    float threshold = lerp(0.70, 0.18, wet);
    float patch = smoothstep(threshold - 0.07, threshold + 0.07, noise);
    return max(initial, lerp(wet * patch, wet, smoothstep(0.85, 1.0, wet)));
}

static const float RAIN_IMPACT_CELL_SIZE = 0.64;
static const float RAIN_IMPACT_PERIOD = 1.0;
static const float RAIN_IMPACT_LIFETIME = 0.72;
static const float RAIN_IMPACT_SPEED = 0.72;
static const float RAIN_IMPACT_WIDTH = 0.038;
static const float RAIN_IMPACT_MAX_SLOPE = 0.085;

float rainImpactHash(int2 cell, int eventIndex, uint lane) {
    // Match the water anchor's 4096m period without wrapping the local centres.
    // Neighbour cells therefore remain continuous across the period boundary.
    cell = (cell % 6400 + 6400) % 6400; // 4096m / 0.64m
    eventIndex = (eventIndex % 3600 + 3600) % 3600; // the pushed seconds wrap at one hour
    uint seed = asuint(cell.x) * 1664525u ^ asuint(cell.y) * 1013904223u
            ^ asuint(eventIndex) * 2246822519u ^ lane * 3266489917u;
    return float(pcg(seed) >> 8u) * (1.0 / 16777216.0);
}

public float2 rainImpactDomain(float2 rebasedXZ, float2 worldAnchor) {
    // Reduce the integer terrain anchor before adding fractional hit coordinates.
    // Full-world float addition would erase small rings near the world border.
    return rebasedXZ + (worldAnchor - floor(worldAnchor * (1.0 / 4096.0)) * 4096.0);
}

float2 rainImpactCenter(int2 cell, int eventIndex) {
    return (float2(cell) + float2(rainImpactHash(cell, eventIndex, 1u),
            rainImpactHash(cell, eventIndex, 2u))) * RAIN_IMPACT_CELL_SIZE;
}

float rainImpactStart(int2 cell, int eventIndex) {
    return float(eventIndex) * RAIN_IMPACT_PERIOD
            + rainImpactHash(cell, eventIndex, 3u) * RAIN_IMPACT_PERIOD;
}

// Derivative of an original compact radial height bump (1-q*q)^3. Its two slopes
// form one clear ring; both slopes are zero at its edges. A short birth ramp and
// slower death ramp keep each outward-moving impact continuous in time.
float rainImpactSlope(float radius, float age, float footprint) {
    if (age <= 0.0 || age >= RAIN_IMPACT_LIFETIME) return 0.0;
    float lod = 1.0 - smoothstep(0.025, 0.13, max(footprint, 0.0));
    if (lod <= 0.0) return 0.0;
    float width = max(RAIN_IMPACT_WIDTH, max(footprint, 0.0) * 0.8);
    float q = (radius - age * RAIN_IMPACT_SPEED) / width;
    if (abs(q) >= 1.0) return 0.0;
    float life = smoothstep(0.0, 0.08, age)
            * (1.0 - smoothstep(0.40, RAIN_IMPACT_LIFETIME, age));
    float band = 1.0 - q * q;
    return 6.0 * q * band * band * (0.0020 / width)
            * life * lod * (RAIN_IMPACT_WIDTH / width);
}

float2 rainImpactOffset(float2 worldXZ, int2 cell, int eventIndex,
                      float time, float rain, float footprint) {
    float age = time - rainImpactStart(cell, eventIndex);
    if (age <= 0.0 || age >= RAIN_IMPACT_LIFETIME) return float2(0.0);
    // Weather changes affect the probability/amplitude, never the event phase or
    // world centre. Soft probability edges avoid instant normal jumps in light rain.
    float probability = rainImpactHash(cell, eventIndex, 4u);
    float active = smoothstep(probability - 0.06, probability + 0.06, rain);
    if (active <= 0.0) return float2(0.0);
    float2 delta = worldXZ - rainImpactCenter(cell, eventIndex);
    float radius = length(delta);
    return delta / max(radius, 0.001)
            * (rainImpactSlope(radius, age, footprint) * active);
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public float3 rainRipple(float2 worldXZ, float time, float rain,
                        float coverage = 1.0, float footprint = 0.0) {
    rain = saturate(rain);
    coverage = saturate(coverage);
    if (rain <= 0.0 || coverage <= 0.0 || footprint >= 0.13) return float3(0.0);
    // Keep centre/age arithmetic in the same bounded coordinates for the full
    // terrain anchor and the water anchor. Hash wrapping also covers neighbours
    // just outside this canonical range, preserving the field at either edge.
    worldXZ -= floor((worldXZ + 2048.0) * (1.0 / 4096.0)) * 4096.0;
    time -= floor(time * (1.0 / 3600.0)) * 3600.0;
    int2 cell = int2(floor(worldXZ / RAIN_IMPACT_CELL_SIZE));
    int eventIndex = int(floor(time / RAIN_IMPACT_PERIOD));
    float2 horizontal = float2(0.0);
    // Every ring fits inside its own cell plus its eight neighbours. Check both
    // epochs because a late impact can remain alive across the next epoch boundary.
    for (int z = -1; z <= 1; z++) {
        for (int x = -1; x <= 1; x++) {
            int2 neighbor = cell + int2(x, z);
            horizontal += rainImpactOffset(worldXZ, neighbor, eventIndex,
                    time, rain, footprint);
            horizontal += rainImpactOffset(worldXZ, neighbor, eventIndex - 1,
                    time, rain, footprint);
        }
    }
    horizontal *= sqrt(rain) * coverage;
    float slope = length(horizontal);
    if (slope > RAIN_IMPACT_MAX_SLOPE) horizontal *= RAIN_IMPACT_MAX_SLOPE / slope;
    return float3(horizontal.x, 0.0, horizontal.y);
}

// Closest-hit carries the perturbed unit normal. Recover its unit base by solving
// |scale*n-offset|=1, then apply the previous impact field for reflection history.
// A single exposure byte suffices; no additional normal lane is needed in Payload.
public float3 rainPreviousNormal(float3 currentNormal, float3 currentOffset, float3 previousOffset) {
    float3 n = normalize(currentNormal);
    float projected = dot(n, currentOffset);
    float scale = projected + sqrt(max(0.0, projected * projected
            + 1.0 - dot(currentOffset, currentOffset)));
    return normalize(scale * n - currentOffset + previousOffset);
}

// Narrow, broken rivulets slide down exposed upright faces while rain is falling. The positive
// time term moves a fixed phase toward lower world Y; retained wetness alone does not animate them.
public float rainRunoff(float3 hitPos, float3 geometricNormal, float2 worldAnchor,
                        float time, float rain) {
    if (rain <= 0.02 || geometricNormal.y > 0.6) return 0.0;
    float2 worldXZ = hitPos.xz + worldAnchor;
    float across = abs(geometricNormal.x) > abs(geometricNormal.z) ? worldXZ.y : worldXZ.x;
    float drift = rainNoise(float2(across * 0.72, hitPos.y * 0.18)) * 0.13;
    float lane = pow(saturate(0.5 + 0.5 * sin((across + drift) * 31.0)), 18.0);
    float drops = smoothstep(0.36, 0.78,
            rainNoise(float2(across * 1.7, hitPos.y * 0.95 + time * 1.35)));
    return saturate(rain) * lane * drops;
}
