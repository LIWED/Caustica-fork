module radiance_pack;

// DXGI_FORMAT_R9G9B9E5_SHAREDEXP, implemented locally because Slang exposes no packing intrinsic.
public uint packRgb9e5(float3 value) {
    float3 v = clamp(value, 0.0, 65408.0);
    float maxChannel = max(v.x, max(v.y, v.z));
    // Bias in signed int before casting to uint: floor(log2(maxChannel)) is negative for all
    // values < 1.0, and OpConvertFToU on a negative float is UB (clamps to 0 on NVIDIA GPUs,
    // pinning exponent to 16 -> 1/256 quantization step -> neon RGBCMY blotches on dim surfaces).
    uint exponent = maxChannel < exp2(-16.0)
            ? 0u : uint(max(int(floor(log2(maxChannel))) + 16, 0));
    exponent = min(exponent, 31u);
    float scale = exp2(float(int(exponent) - 24));
    uint maxMantissa = uint(floor(maxChannel / scale + 0.5));
    if (maxMantissa == 512u && exponent < 31u) {
        exponent++;
        scale *= 2.0;
    }
    uint3 mantissa = min(uint3(floor(v / scale + 0.5)), uint3(511u, 511u, 511u));
    return mantissa.x | (mantissa.y << 9u) | (mantissa.z << 18u) | (exponent << 27u);
}

public float3 unpackRgb9e5(uint p) {
    float scale = exp2(float(int(p >> 27u) - 24));
    return float3(p & 0x1ffu, (p >> 9u) & 0x1ffu, (p >> 18u) & 0x1ffu) * scale;
}

