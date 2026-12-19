// Shared stateless Light record unpacking and alias selection. Imported by both compute light
// presampling (no ray-tracing bindings) and Pass B direct lighting.
module light_common;

import world_common;

public static const uint GLOBAL_LIGHT_POOL_SIZE = 8192u;
public static const uint GLOBAL_LIGHT_POOL_MASK = GLOBAL_LIGHT_POOL_SIZE - 1u;
public static const uint CELL_LIGHT_POOL_SHIFT = 8u;
public static const uint CELL_LIGHT_POOL_SIZE = 1u << CELL_LIGHT_POOL_SHIFT;
public static const uint CELL_LIGHT_POOL_MASK = CELL_LIGHT_POOL_SIZE - 1u;
public static const uint CELL_LIGHT_POOL_QUAD_MASK = (CELL_LIGHT_POOL_SIZE >> 2u) - 1u;
public static const uint LIGHT_CELL_POOLED_BIT = 0x80000000u;
public static const uint LIGHT_CELL_SINGLE_BIT = 0x40000000u;
public static const uint LIGHT_CELL_VALUE_MASK = 0x3fffffffu;

public uint presampleHash(uint x) {
    uint state = x * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

public float presampleFloat01(inout uint state) {
    state = state * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return float(((word >> 22u) ^ word) >> 8u) * (1.0 / 16777216.0);
}

public uint selectGlobalLightIndex(uint64_t lightAliasAddr, uint lightCount, float u01) {
    float aliasSample = u01 * float(lightCount);
    uint column = min(uint(aliasSample), lightCount - 1u);
    if (lightAliasAddr != 0) {
        uint2 a = ConstPtr<uint2>(lightAliasAddr)[column];
        bool self = aliasSample - float(column) < asfloat(a.y);
        return self ? column : a.x;
    }
    return column;
}

public uint selectGridSpanSection(uint64_t lightGridSpanAddr, uint packedSpan, float u01,
                                   out uint lightCount) {
    uint spanOffset = packedSpan & 0x00ffffffu;
    uint spanCount = packedSpan >> 24u;
    float aliasSample = u01 * float(spanCount);
    uint column = min(uint(aliasSample), spanCount - 1u);
    uint4 span = ConstPtr<uint4>(lightGridSpanAddr)[spanOffset + column];
    bool self = aliasSample - float(column) < asfloat(span.w);
    lightCount = self ? (span.z & 0xffffu) : (span.z >> 16u);
    return self ? span.x : span.y;
}

public uint selectSectionLightIndex(uint64_t lightLocalAliasAddr, uint firstLight,
                                     uint lightCount, float u01) {
    float aliasSample = u01 * float(lightCount);
    uint column = min(uint(aliasSample), lightCount - 1u);
    uint2 alias = ConstPtr<uint2>(lightLocalAliasAddr)[firstLight + column];
    bool self = aliasSample - float(column) < asfloat(alias.y);
    return firstLight + (self ? column : alias.x);
}

public float unpackUnsignedFloat(uint bits, uint mantissaBits) {
    if (mantissaBits <= 10u) {
        uint shift = 10u - mantissaBits;
        uint mask = (1u << (mantissaBits + 5u)) - 1u;
        return f16tof32(min((bits & mask) << shift, 0x7bffu));
    }
    uint mantissaMask = (1u << mantissaBits) - 1u;
    uint mantissa = bits & mantissaMask;
    uint exponent = (bits >> mantissaBits) & 31u;
    if (exponent == 0u) {
        return float(mantissa) * exp2(float(1 - 15 - int(mantissaBits)));
    }
    return (1.0 + float(mantissa) / float(1u << mantissaBits))
            * exp2(float(int(exponent) - 15));
}

public float3 lightRadianceBits(uint packed) {
    return float3(
            f16tof32(min((packed & 0x7ffu) << 4u, 0x7bffu)),
            f16tof32(min(((packed >> 11u) & 0x7ffu) << 4u, 0x7bffu)),
            f16tof32(min((packed >> 22u) << 5u, 0x7bffu)));
}

public float3 lightRadiance(Light light) {
    return lightRadianceBits(light.le);
}

public int3 unpackSectionCoord(uint packed) {
    return int3(int(packed & 0x3ffu), int((packed >> 10u) & 0x3ffu),
            int((packed >> 20u) & 0x3ffu));
}

public int3 lightSectionCoord(Light light) {
    return unpackSectionCoord(light.section);
}

// The half axes share three lanes two-at-a-time; see Light in world_common.
public float3 unpackHalfAxisU(uint halfUxy, uint halfUzVx) {
    return float3(unpackHalf2(halfUxy), unpackHalf2(halfUzVx).x);
}

public float3 unpackHalfAxisV(uint halfUzVx, uint halfVyz) {
    return float3(unpackHalf2(halfUzVx).y, unpackHalf2(halfVyz));
}

public void unpackLightAxes(uint halfUxy, uint halfUzVx, uint halfVyz,
                            out float3 halfU, out float3 halfV) {
    float2 uxy = unpackHalf2(halfUxy);
    float2 uzvx = unpackHalf2(halfUzVx);
    float2 vyz = unpackHalf2(halfVyz);
    halfU = float3(uxy.x, uxy.y, uzvx.x);
    halfV = float3(uzvx.y, vyz.x, vyz.y);
}

public float3 lightHalfU(Light light) {
    return unpackHalfAxisU(light.halfUxy, light.halfUzVx);
}

public float3 lightHalfV(Light light) {
    return unpackHalfAxisV(light.halfUzVx, light.halfVyz);
}

// Signed cross product (U x V) flipped according to bit 30 of Light.section.
public float3 lightSignedCrossUV(float3 halfU, float3 halfV, uint sectionFlags) {
    float3 crossUV = cross(halfU, halfV);
    return (sectionFlags & 0x40000000u) != 0u ? -crossUV : crossUV;
}

public float3 lightCrossUV(Light light) {
    return cross(lightHalfU(light), lightHalfV(light));
}

public float lightArea(Light light) {
    return 4.0 * length(lightCrossUV(light));
}

public float3 lightGeometricNormal(Light light) {
    float3 crossUV = lightSignedCrossUV(lightHalfU(light), lightHalfV(light), light.section);
    float lenUV = length(crossUV);
    return lenUV > 0.0 ? crossUV / lenUV : float3(0.0, 1.0, 0.0);
}

public float lightPower(float3 le, float area) {
    float lum = dot(le, float3(0.2126, 0.7152, 0.0722));
    return max(0.0, area * lum);
}
