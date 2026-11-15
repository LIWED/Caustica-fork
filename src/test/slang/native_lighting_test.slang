import native_lighting_math;
import lod_surface_payload;
import world_common;
RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
[shader("compute")][numthreads(1,1,1)]
void nativeLightingTests(uint3 id:SV_DispatchThreadID){
    uint b=id.x*3u;float4 metadata=cases[b];uint light=nativeMetadataLight(metadata);
    bool nativeSurface=cases[b+1].x>.5;
    results[id.x*3]=float4(float(light),float(nativeSkyLevel(light)),float(nativeBlockLevel(light)),sizeof(Payload));
    results[id.x*3+1]=float4(0,0,0,nativeAuthoredSss(nativeSurface,.7));
    Payload p={};fillNativeSurfacePayload(p,float3(.2,.3,.4),float3(0,1,0),float3(0,-1,0),100,15u,light);
    results[id.x*3+2]=float4(unpackHalf2(p.emissionSss),float((p.flags&PAYLOAD_NATIVE_SURFACE)!=0),0);
}
