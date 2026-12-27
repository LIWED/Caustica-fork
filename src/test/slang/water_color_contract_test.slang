import lod_surface_payload;
RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
[shader("compute")][numthreads(1,1,1)]
void waterColorContract(uint3 id:SV_DispatchThreadID) {
    float4 source=cases[id.x];results[id.x]=float4(lodSurfaceAlbedo(source.xyz,uint(source.w)),1);
}
