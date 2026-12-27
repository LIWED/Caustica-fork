// Shared constants and material helpers for radiance and shadow any-hit stages.

import world_common;
import math;

public static const float ALPHA_CUTOFF = 0.5;        // terrain (matches the cutout block models)
public static const float ENTITY_ALPHA_CUTOFF = 0.1; // entities: only discard near-fully-transparent texels
// Faint baseline extinction added to every translucent hit regardless of its color, so perfectly clear
// glass/ice still dims a shadow ray a little instead of being fully invisible to it (real glass isn't a
// perfect transmitter either). Additive with the color-derived extinction below, not a floor/clamp — a
// tinted pane still absorbs its own color on top of this.
public static const float TRANSLUCENT_NEUTRAL_EXTINCTION = 0.15;
public static const float WATER_SHADOW_TINT = WATER_INTERFACE_SHADOW_TINT;
public static const uint WEATHER_ALPHA_FLAG = 1u << 30u;

// Progressive 8x8 blue-noise-style alpha threshold pattern, with a golden-ratio temporal rotation. This keeps
// translucent entity hits stochastic, but trades per-pixel white noise for a stable spatial distribution
// that temporal upscaling can integrate with less sparkle.
static const float ALPHA_DITHER_8X8[64] = {
    0.281250, 0.968750, 0.375000, 0.859375, 0.250000, 0.937500, 0.406250, 0.812500,
    0.593750, 0.187500, 0.734375, 0.046875, 0.578125, 0.218750, 0.703125, 0.015625,
    0.453125, 0.765625, 0.328125, 0.921875, 0.484375, 0.796875, 0.343750, 0.890625,
    0.640625, 0.093750, 0.546875, 0.156250, 0.671875, 0.078125, 0.515625, 0.125000,
    0.265625, 0.953125, 0.421875, 0.828125, 0.296875, 0.984375, 0.390625, 0.843750,
    0.562500, 0.234375, 0.687500, 0.000000, 0.609375, 0.203125, 0.718750, 0.031250,
    0.468750, 0.781250, 0.359375, 0.875000, 0.437500, 0.750000, 0.312500, 0.906250,
    0.656250, 0.062500, 0.500000, 0.140625, 0.625000, 0.109375, 0.531250, 0.171875
};

public float alphaDitherThreshold(uint2 pixel, uint frameIndex, uint salt) {
    uint2 p = (pixel + uint2(salt * 3u, salt * 5u)) & uint2(7u, 7u);
    float base = ALPHA_DITHER_8X8[int(p.y * 8u + p.x)];
    return frac(base + float((frameIndex + salt) & 255u) * 0.61803398875);
}

public float2 triangleUv(uint64_t uvAddr, uint tri, float3 bary,
                         out float2 uv0, out float2 uv1, out float2 uv2) {
    ConstPtr<float2> uvs = ConstPtr<float2>(uvAddr);
    uv0 = uvs[3u * tri + 0u];
    uv1 = uvs[3u * tri + 1u];
    uv2 = uvs[3u * tri + 2u];
    return bary.x * uv0 + bary.y * uv1 + bary.z * uv2;
}

public float2 entityTriangleUv(EntityGeom g, uint pid, float3 bary) {
    ConstPtr<uint> indices = ConstPtr<uint>(g.idxAddr);
    ConstPtr<float2> uvs = ConstPtr<float2>(g.uvAddr);
    uint i0 = indices[3u * pid + 0u];
    uint i1 = indices[3u * pid + 1u];
    uint i2 = indices[3u * pid + 2u];
    return bary.x * uvs[i0] + bary.y * uvs[i1] + bary.z * uvs[i2];
}

public bool entityAlphaAccepts(inout float4 texel, Prim epr, bool stochasticAlpha,
                               uint2 pixel, uint frameIndex, uint pid, uint instanceId, float hitT) {
    if ((epr.flags & WEATHER_ALPHA_FLAG) != 0u) {
        texel.a *= clamp(asfloat(epr.aux0), 0.0, 1.0);
    }
    if (stochasticAlpha) {
        uint salt = pid * 1664525u
                ^ (instanceId & IDX_MASK) * 1013904223u
                ^ asuint(hitT);
        return alphaDitherThreshold(pixel, frameIndex, salt) < clamp(texel.a, 0.0, 1.0);
    }
    return texel.a >= ENTITY_ALPHA_CUTOFF;
}

// Record the NEAREST water crossing (any-hit order is arbitrary) in the shadow payload's waterHitT
// lane. Visibility seeds the -1 sentinel so raygen/volume passes locate the water exit interface.
public void recordWaterCrossing(inout float waterHitT, float hitT) {
    waterHitT = waterHitT < 0.0 ? hitT : min(waterHitT, hitT);
}

public float3 shadowWaterTint(float3 linearTint) {
    return lerp(float3(1.0, 1.0, 1.0), linearTint, WATER_SHADOW_TINT);
}

// Modeled as Beer-Lambert absorption (matching the water medium in world.rgen): per-channel extinction
// from the whole-sprite average times biome tint, scaled by average alpha, plus a small neutral floor.
public float3 shadowTranslucentTransmittance(float3 avgRgb, float3 tintRgb, float avgAlpha) {
    float3 avgColor = max(avgRgb * tintRgb, float3(1.0e-3, 1.0e-3, 1.0e-3));
    float3 colorExtinction = max(-log(avgColor), float3(0.0, 0.0, 0.0));
    return exp(-colorExtinction * avgAlpha - TRANSLUCENT_NEUTRAL_EXTINCTION);
}
