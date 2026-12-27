import native_surface_math;
import lod_surface_payload;
import world_common;
RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
public struct FixtureReader:INativeSurfaceReader {
    public uint base;
    public bool nearCovered(float3 point,float3 outward){return false;}
    public NativeSurfaceTexel load(int2 pixel,bool opaque){
        NativeSurfaceTexel t;t.albedo=cases[base+13];t.metadata=cases[base+14];
        uint index=uint(pixel.y)*8u+uint(pixel.x);t.depth=cases[base+16+index/4][index%4];return t;
    }
};
[shader("compute")][numthreads(1,1,1)]
void nativeSurfaceTests(uint3 id:SV_DispatchThreadID){
    uint base=id.x*32u;NativeSurfaceParams p;
    p.inverseDh=float4x4(cases[base],cases[base+1],cases[base+2],cases[base+3]);
    p.dh=float4x4(cases[base+4],cases[base+5],cases[base+6],cases[base+7]);
    p.sizes=cases[base+8];p.controls=cases[base+9];FixtureReader reader;reader.base=base;
    NativeSurfaceHit hit;bool valid;
    if(cases[base+12].z>.5)valid=nativeScreenOpaque(reader,p,cases[base+12].xy,cases[base+10].xyz,cases[base+11].xyz,cases[base+10].w,cases[base+11].w,hit);
    else valid=nativeCameraSurface(reader,p,cases[base+12].xy,cases[base+10].xyz,cases[base+11].xyz,cases[base+10].w,cases[base+11].w,hit);
    bool owns=valid&&nativeSurfaceOwns(cases[base+12].w,hit.distance,p.controls.w>.5);
    results[id.x*6]=float4(valid?1:0,hit.distance,float(hit.material),owns?1:0);
    results[id.x*6+1]=hit.albedo;results[id.x*6+2]=float4(hit.outward,sizeof(NativeSurfaceParams));
    Payload payload={};payload.rayCone=12345;
    if(owns)fillLodSurfacePayload(payload,float3(.2,.3,.4),hit.outward,cases[base+11].xyz,hit.distance,hit.material);
    results[id.x*6+3]=float4(payload.hitT,float(payload.flags&PAYLOAD_MATERIAL_MASK),unpackHalf2(payload.roughMetal));
    results[id.x*6+4]=float4(unpackHalf2(payload.iorTransmission),unpackHalf2(payload.emissionSss));
    results[id.x*6+5]=float4(float(payload.rayCone),float((payload.flags&PAYLOAD_LOD)!=0),0,0);
}
