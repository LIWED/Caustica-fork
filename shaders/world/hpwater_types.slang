// Pure-BDA data layout and packing helpers for HPWater (zero descriptor bindings).
// Imported by standalone BDA compute passes (hpwater_wave, hpwater_caustic_filter, hpwater_caustic_mip)
// as well as the main hpwater optics module.
module hpwater_types;

import world_common;
import math;

public static const uint  HPWATER_WAVE_RES          = 256u;
public static const uint  HPWATER_CASCADE_RES       = 1024u;
public static const uint  HPWATER_ATLAS_WIDTH       = 2048u;
public static const uint  HPWATER_ATLAS_HEIGHT      = 1024u;
public static const float HPWATER_CAUSTIC_SCALE     = 4096.0;
public static const float HPWATER_INV_CAUSTIC_SCALE = 1.0 / 4096.0;
public static const float HPWATER_MAX_DEPTH_AUX     = 48.0;
public static const float HPWATER_MAX_SLOPE         = 0.44;
public static const float HPWATER_REFRACT_MAX_SLOPE = 0.24;

// Flat uint2 (packed half4) mipmap element offsets inside causticMipAddr (~22.28 MiB total).
public static const uint HPWATER_MIP0_OFFSET = 0u;
public static const uint HPWATER_MIP1_OFFSET = 2097152u;
public static const uint HPWATER_MIP2_OFFSET = 2621440u;
public static const uint HPWATER_MIP3_OFFSET = 2752512u;

public static const uint HPWATER_FLAG_ACTIVE            = 1u;
public static const uint HPWATER_FLAG_CAUSTICS          = 2u;
public static const uint HPWATER_FLAG_PHYSICAL_RGB      = 4u;
public static const uint HPWATER_FLAG_RAIN_ACTIVE       = 8u;
public static const uint HPWATER_FLAG_CAUSTICS_FALLBACK = 16u;

public struct HpWaterEmitter {
    public float4 posRadiusIntensity; // xy = texel coords in [0..255], z = radius (texels), w = signed height impulse
};

// 240-byte BDA header uploaded once per frame by RtHpWater.
public struct HpWaterConfig {
    public uint64_t waveCurrAddr;       // float[256*256] current wave height (blocks)
    public uint64_t wavePrevAddr;       // float[256*256] previous render-frame wave height (blocks)
    public float2   prevSimOrigin;      // rebased XZ of wavePrevAddr texel (0,0) for exact motion vectors
    public uint64_t obstacleAddr;       // uint[256*256] packed half2(waterY, shoreDistBlocks) (waterY <= -1e4 => dry/obstacle)
    public uint64_t causticAccumRAddr;  // uint[2048*1024] fixed-point R photon accumulation
    public uint64_t causticAccumGAddr;  // uint[2048*1024] fixed-point G photon accumulation
    public uint64_t causticAccumBAddr;  // uint[2048*1024] fixed-point B photon accumulation
    public uint64_t causticMipAddr;     // uint2[2785280] packed half4(r, g, b, depth) across mips 0..3
    public uint64_t causticAuxAddr;     // uint[2048*1024] packed (snorm8 gradX, snorm8 gradZ, unorm16 depth)
    public uint64_t emitterAddr;        // HpWaterEmitter[32] interactive wave emitters

    // simOrigin: xy = rebased XZ of wave texel (0,0), z = texelSize (0.25), w = invBoxSize (1/64)
    public float4   simOrigin;
    // simParams: x = rippleStrength (0..2), y = causticStrength (0..2), z = dispersionStrength (0..2), w = foamStrength (0..2)
    public float4   simParams;
    // meta: x = flags, y = waveRes (256), z = cascadeRes (1024), w = frameIndex
    public uint4    meta;
    // sunRight: xyz = unit sun-space right axis, w = cascade 0 half-extent (m)
    public float4   sunRight;
    // sunUp:    xyz = unit sun-space up axis,    w = cascade 1 half-extent (m)
    public float4   sunUp;
    // sunDir:   xyz = unit TO-SUN direction,     w = ray start elevation (m)
    public float4   sunDir;
    // cascade0Center: xyz = texel-snapped rebased anchor for cascade 0, w = scatterDensity
    public float4   cascade0Center;
    // cascade1Center: xyz = texel-snapped rebased anchor for cascade 1, w = causticFadeDepth (blocks, 12..96)
    public float4   cascade1Center;
    public uint64_t heightAddr;   // float2 per vertex: current and previous heights
    public int2 heightOrigin;    // terrain-relative half-block coordinates
    // visibilityAddr: DevicePtr<uint> per-frame sunlit caustic receiver count.
    public uint64_t visibilityAddr;
    public uint64_t _padVis;
};

public static const int HPWATER_HEIGHT_SIZE = 256;

public int hpWaterHeightIndex(int2 vertex, int2 origin) {
    int2 p = vertex - origin;
    if (any(p < 0) || any(p >= HPWATER_HEIGHT_SIZE - 1)) return -1;
    return p.x + p.y * HPWATER_HEIGHT_SIZE;
}

public bool hpWaterActive(uint64_t configAddr) {
    return configAddr != 0;
}

public HpWaterConfig hpWaterLoadConfig(uint64_t configAddr) {
    return ConstPtr<HpWaterConfig>(configAddr)[0];
}

public static const uint HPWATER_VIS_COUNT_CAP = 256u;

// Count sunlit optically visible underwater caustic receiver pixels (capped at HPWATER_VIS_COUNT_CAP)
// so RtHpWater dispatches 2-cascade photon caustics only when caustics are actually visible on screen.
// Zero writes on dry/shaded frames; at most 256 atomics on wet frames, then L1-cached read-only.
public void hpWaterMarkCausticVisible(uint64_t configAddr) {
    if (configAddr == 0) return;
    uint64_t visAddr = ConstPtr<HpWaterConfig>(configAddr)[0].visibilityAddr;
    if (visAddr != 0) {
        DevicePtr<uint> counter = DevicePtr<uint>(visAddr);
        if (counter[0] < HPWATER_VIS_COUNT_CAP) {
            InterlockedAdd(counter[0], 1u);
        }
    }
}

public uint hpWaterPackAux(float2 grad, float depthMeters) {
    int gx = int(round(clamp(grad.x * 2.0, -1.0, 1.0) * 127.0));
    int gz = int(round(clamp(grad.y * 2.0, -1.0, 1.0) * 127.0));
    uint d = uint(round(clamp(depthMeters / HPWATER_MAX_DEPTH_AUX, 0.0, 1.0) * 65535.0));
    return (uint(gx) & 0xFFu) | ((uint(gz) & 0xFFu) << 8u) | (d << 16u);
}

public float hpWaterUnpackAuxDepth(uint packed) {
    return float(packed >> 16u) * (HPWATER_MAX_DEPTH_AUX / 65535.0);
}

public float2 hpWaterUnpackAuxGrad(uint packed) {
    int gx = int(packed << 24u) >> 24;
    int gz = int(packed << 16u) >> 24;
    return float2(float(gx), float(gz)) * (0.5 / 127.0);
}

public uint2 hpWaterPackHalf4(float4 v) {
    float4 c = clamp(v, float4(0.0), float4(65504.0));
    return uint2(packHalf2(c.xy), packHalf2(c.zw));
}

public float4 hpWaterUnpackHalf4(uint2 p) {
    return float4(unpackHalf2(p.x), unpackHalf2(p.y));
}

public uint hpWaterMipOffset(uint mip) {
    if (mip == 0u) return HPWATER_MIP0_OFFSET;
    if (mip == 1u) return HPWATER_MIP1_OFFSET;
    if (mip == 2u) return HPWATER_MIP2_OFFSET;
    return HPWATER_MIP3_OFFSET;
}
