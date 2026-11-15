import world_common;
import lod_emission_policy;
RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
[shader("compute")][numthreads(1,1,1)]
void lodEmissionPolicyTests(uint3 id:SV_DispatchThreadID) {
    float4 a=cases[id.x*2u],b=cases[id.x*2u+1u];
    bool gather=surfaceMayGatherEmission(asuint(a.x),uint(a.y),a.z,a.w>.5,b.x>.5);
    results[id.x]=float4(gather?1.0:0.0,a.z,0,0);
}
