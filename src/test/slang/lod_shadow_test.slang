import lod_shadow_math;
import lod_math;

RWStructuredBuffer<float> results;
StructuredBuffer<float4> cases;
StructuredBuffer<uint> atlas;

public struct TestReader:ILodShadowReader {
    uint offset;
    float4 owner;
    public uint word(uint index) { return atlas[offset + index]; }
    public bool nearCovered(float3 hit, float3 outward) {
        return owner.w > 0.0 && lodCoverageIndex(hit, outward, owner.xyz, int3(1, 1, 1)) == 0;
    }
};

[shader("compute")]
[numthreads(1, 1, 1)]
void lodShadowTest(uint3 id:SV_DispatchThreadID) {
    uint base = id.x * 4u;
    TestReader reader;
    reader.offset = uint(cases[base].w);
    reader.owner = cases[base + 3u];
    results[id.x] = traceLodShadowColumns(reader, cases[base].xyz, cases[base + 1u].xyz,
            cases[base + 2u].xyz, cases[base + 2u].w);
}
