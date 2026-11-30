import world_common;

// PRODUCTION_PRIMARY_HIT_HELPERS

RWStructuredBuffer<float4> outFloat4;
StructuredBuffer<float4> inFloat4;
StructuredBuffer<uint4> inUint4;
RWStructuredBuffer<uint4> outUint4;

[shader("compute")]
[numthreads(1, 1, 1)]
void testPrimaryHitRoundTrip(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    uint fBase = i * 4u;
    uint4 u = inUint4[i];
    float4 a = inFloat4[fBase + 0u];
    float4 n = inFloat4[fBase + 1u];
    float4 f0 = inFloat4[fBase + 2u];
    float4 mv = inFloat4[fBase + 3u];

    Payload src = {};
    src.albedo = half3(a.xyz);
    src.normal = half3(n.xyz);
    src.hitT = asfloat(u.x);
    src.motionPrev = half3(mv.xyz);
    src.f0 = half3(f0.xyz);
    src.flags = u.y;
    src.roughMetal = u.z;
    src.emissionSss = u.w;
    src.iorTransmission = 0x12345678u;
    src.rayCone = 0x87654321u;

    PackedPrimaryHit packed = packPrimaryHit(src);
    Payload dst = unpackPrimaryHit(packed);

    outUint4[i] = uint4(asuint(dst.hitT), dst.flags, dst.roughMetal, dst.emissionSss);
    uint outFBase = i * 8u;
    outFloat4[outFBase + 0u] = float4(float3(src.albedo), 0.0);
    outFloat4[outFBase + 1u] = float4(float3(dst.albedo), float(dst.iorTransmission));
    outFloat4[outFBase + 2u] = float4(float3(src.normal), 0.0);
    outFloat4[outFBase + 3u] = float4(float3(dst.normal), float(dst.rayCone));
    outFloat4[outFBase + 4u] = float4(float3(src.f0), 0.0);
    outFloat4[outFBase + 5u] = float4(float3(dst.f0), 0.0);
    outFloat4[outFBase + 6u] = float4(float3(src.motionPrev), 0.0);
    outFloat4[outFBase + 7u] = float4(float3(dst.motionPrev), 0.0);
}
