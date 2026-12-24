// Per-cascade isolated 2x2 mipmap builder for HPWater's depth/scattering caustic blur pyramid
// (Mips 1..3 inside causticMipAddr). Keeps Cascade 0 and Cascade 1 strictly separated.
import world_common;
import hpwater_types;

struct HpWaterMipPush {
    uint64_t configAddr;
    uint     srcMip;
    uint     reserved;
};

[[vk::push_constant]] HpWaterMipPush pc;

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    if (pc.configAddr == 0 || pc.srcMip >= 3u) return;
    HpWaterConfig cfg = hpWaterLoadConfig(pc.configAddr);
    if (cfg.causticMipAddr == 0) return;

    uint dstMip = pc.srcMip + 1u;
    uint dstW = HPWATER_ATLAS_WIDTH >> dstMip;
    uint dstH = HPWATER_ATLAS_HEIGHT >> dstMip;
    if (tid.x >= dstW || tid.y >= dstH) return;

    uint srcW = HPWATER_ATLAS_WIDTH >> pc.srcMip;
    uint srcH = HPWATER_ATLAS_HEIGHT >> pc.srcMip;
    uint srcBase = hpWaterMipOffset(pc.srcMip);
    uint dstBase = hpWaterMipOffset(dstMip);

    uint sx = tid.x * 2u;
    uint sy = tid.y * 2u;
    // Clamp within each cascade's half of srcW so Cascade 0 and Cascade 1 never mix.
    uint halfSrcW = srcW >> 1u;
    uint cascadeStart = (sx >= halfSrcW) ? halfSrcW : 0u;
    uint cascadeEnd = cascadeStart + halfSrcW - 1u;
    uint sx1 = min(sx + 1u, cascadeEnd);
    uint sy1 = min(sy + 1u, srcH - 1u);

    DevicePtr<uint2> mipBuf = DevicePtr<uint2>(cfg.causticMipAddr);
    float4 c00 = hpWaterUnpackHalf4(mipBuf[srcBase + sy  * srcW + sx]);
    float4 c10 = hpWaterUnpackHalf4(mipBuf[srcBase + sy  * srcW + sx1]);
    float4 c01 = hpWaterUnpackHalf4(mipBuf[srcBase + sy1 * srcW + sx]);
    float4 c11 = hpWaterUnpackHalf4(mipBuf[srcBase + sy1 * srcW + sx1]);

    float4 avg = (c00 + c10 + c01 + c11) * 0.25;
    mipBuf[dstBase + tid.y * dstW + tid.x] = hpWaterPackHalf4(avg);
}
