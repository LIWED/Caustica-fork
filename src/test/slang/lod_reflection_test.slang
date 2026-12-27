import lod_shadow_math;
import lod_math;

RWStructuredBuffer<uint> results;
StructuredBuffer<float4> cases;
StructuredBuffer<uint> atlas;

public struct TestReader : ILodShadowReader {
    uint offset;
    float4 owner;

    public uint word(uint index) { return atlas[offset + index]; }
    public bool nearCovered(float3 hit, float3 outward) {
        return owner.w > 0.0 && lodCoverageIndex(hit, outward, owner.xyz, int3(1, 1, 1)) == 0;
    }
};

[shader("compute")]
[numthreads(1, 1, 1)]
void lodReflectionTest(uint3 id : SV_DispatchThreadID) {
    uint base = id.x * 4u;
    TestReader reader;
    reader.offset = uint(cases[base].w);
    reader.owner = cases[base + 3u];
    LodColumnHit hit;
    bool valid = traceLodReflectionColumns(reader, cases[base].xyz, cases[base + 1u].xyz,
            cases[base + 2u].xyz, cases[base + 2u].w, hit);
    uint i = id.x * 5u;
    results[i] = asuint(valid ? hit.distance : -1.0);
    results[i + 1u] = asuint(valid ? hit.outward.x : 0.0);
    results[i + 2u] = asuint(valid ? hit.outward.y : 0.0);
    results[i + 3u] = asuint(valid ? hit.outward.z : 0.0);
    results[i + 4u] = valid ? hit.surface : 0u;
}
