import native_surface_math;
RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
public struct WaterBoundaryReader:INativeSurfaceReader {
    public uint base;
    public NativeSurfaceTexel load(int2 pixel,bool opaque){
        NativeSurfaceTexel t;t.albedo=float4(.2,.4,.7,1);t.metadata=opaque?float4(1.0/255.0,0,1,1):cases[base+13];
        t.depth=opaque?cases[base+14].y:cases[base+14].x;return t;
    }
    public bool nearCovered(float3 point,float3 outward){return cases[base+14].z>.5;}
};
[shader("compute")][numthreads(1,1,1)]
void nativeWaterExitTests(uint3 id:SV_DispatchThreadID){
    uint b=id.x*16u;NativeSurfaceParams p;
    p.inverseDh=float4x4(cases[b],cases[b+1],cases[b+2],cases[b+3]);p.dh=float4x4(cases[b+4],cases[b+5],cases[b+6],cases[b+7]);
    p.sizes=cases[b+8];p.controls=cases[b+9];WaterBoundaryReader reader;reader.base=b;NativeSurfaceHit hit;
    bool valid=nativeScreenWaterBoundary(reader,p,cases[b+12].xy,cases[b+10].xyz,cases[b+11].xyz,cases[b+10].w,cases[b+11].w,hit);
    bool exits=valid&&dot(hit.outward,cases[b+11].xyz)>0&&nativeSurfaceOwns(cases[b+12].w,hit.distance,false);
    // Reference transport oracle: the old empty-TLAS continuation traverses10000 blocks of water.
    float distance=exits?hit.distance:10000.0;
    results[id.x*2]=float4(valid?1:0,hit.distance,exits?1:0,float(hit.material));
    results[id.x*2+1]=float4(exp(-float3(.25,.06,.02)*distance),1);
}
