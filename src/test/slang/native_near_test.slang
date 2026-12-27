import native_surface_math;
import lod_math;
import lod_surface_payload;
import world_common;
RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
public struct CoveredReader:INativeSurfaceReader {
    public uint base;
    public NativeSurfaceTexel load(int2 pixel,bool opaque){
        NativeSurfaceTexel t;t.albedo=cases[base+13];t.metadata=cases[base+14];t.depth=cases[base+15].x;return t;
    }
    public bool nearCovered(float3 point,float3 outward){
        if(cases[base+35].w<.5)return false;
        int index=lodCoverageIndex(point+cases[base+35].xyz,outward,cases[base+32].xyz,int3(cases[base+33].xyz));
        if(index<0)return false;uint word=uint(index)>>5;
        if(word>=uint(cases[base+33].w))return false;
        return (uint(cases[base+34][word])&(1u<<(uint(index)&31u)))!=0;
    }
};
[shader("compute")][numthreads(1,1,1)]
void nativeNearTests(uint3 id:SV_DispatchThreadID){
    uint base=id.x*40u;NativeSurfaceParams p;
    p.inverseDh=float4x4(cases[base],cases[base+1],cases[base+2],cases[base+3]);
    p.dh=float4x4(cases[base+4],cases[base+5],cases[base+6],cases[base+7]);
    p.sizes=cases[base+8];p.controls=cases[base+9];CoveredReader reader;reader.base=base;
    NativeSurfaceHit hit;
    bool valid=cases[base+12].z>.5
        ?nativeScreenOpaque(reader,p,cases[base+12].xy,cases[base+10].xyz,cases[base+11].xyz,cases[base+10].w,cases[base+11].w,hit)
        :nativeCameraSurface(reader,p,cases[base+12].xy,cases[base+10].xyz,cases[base+11].xyz,cases[base+10].w,cases[base+11].w,hit);
    Payload payload={};payload.hitT=cases[base+12].w;payload.flags=uint(cases[base+36].x);
    payload.albedo=half3(.2h,.3h,.4h);payload.emissionSss=packHalf2(float2(17,0));
    if(valid&&nativeSurfaceOwns(payload.hitT,hit.distance,false))
        fillLodSurfacePayload(payload,hit.albedo.rgb,hit.outward,cases[base+11].xyz,hit.distance,hit.material);
    results[id.x*3]=float4(valid?1:0,hit.distance,unpackHalf2(payload.emissionSss).x,float((payload.flags&PAYLOAD_LOD)!=0));
    results[id.x*3+1]=float4(payload.albedo,float(payload.flags&PAYLOAD_MATERIAL_MASK));
    results[id.x*3+2]=float4(payload.hitT,hit.outward);
}
