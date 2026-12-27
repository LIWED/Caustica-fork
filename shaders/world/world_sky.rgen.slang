// Ultra-lean compacted sky-miss Pass B2 track.
// Dispatched via vkCmdTraceRaysIndirectKHR strictly for pure-air camera sky pixels queued by
// Pass B1. Invokes world.rmiss with cullMask=0 (zero BVH traversal, zero bounce/PSR state).
import world_common;
import world_core;
import radiance_pack;
import segment;
import trace;

[shader("raygeneration")]
void main() {
    uint2 dimensions;
    outImage.GetDimensions(dimensions.x, dimensions.y);
    uint pixelRecords = dimensions.x * dimensions.y;
    uint idx = DispatchRaysIndex().x;
    uint packedPix = ConstPtr<uint>(compactListAddr(
            worldPush.primaryHitAddr, pixelRecords, COMPACT_CMD_SKY))[idx];
    uint2 pix = unpackCompactPixel(packedPix);
    uint pixelIndex = pix.y * dimensions.x + pix.x;

    PackedPathSegment packed = ConstPtr<PackedPathSegment>(pc.pathQueueAddr)[pixelIndex];
    float3 ro = packed.ro;
    float3 rd = octDecode(unpackUnorm16x2(packed.rd));
    float3 throughput = unpackRgb9e5(packed.throughput);
    float2 cone = unpackHalf2(packed.rayCone);
    bool showCelestial = (packed.pathFlags & (1u << 8u)) != 0u;

    traceRadiance(0u, ro, 0.0, rd, 10000.0, showCelestial,
            cone.x, max(cone.y, RAY_CONE_MIN_SPREAD), false, true, packedPix, true);

    int2 ipix = int2(pix);
    outImage[ipix] = float4(outImage[ipix].xyz + throughput * float3(payload.albedo), 1.0);
}
