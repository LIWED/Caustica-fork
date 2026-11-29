import air_density;
import air_field;

RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
RWStructuredBuffer<float4> pointResults;
StructuredBuffer<float4> pointQueries;
static uint reads;
static uint outOfBounds;

struct UniformPuffReader : IAirFieldReader {
    uint exposure;
    uint load(uint index) {
        reads++;
#ifdef LEGACY_PUFF
        if (index >= 384u) outOfBounds++;
#else
        if (index >= 3072u) outOfBounds++;
#endif
        return exposure;
    }
};

[shader("compute")]
[numthreads(1,1,1)]
void fogPuffTests(uint3 tid : SV_DispatchThreadID) {
    uint i=tid.x;
    float4 ray=cases[i*7u], direction=cases[i*7u+1u];
    AirFogMedium m = {};
    m.haze=cases[i*7u+2u];
    m.layer=cases[i*7u+3u];
#ifndef LEGACY_PUFF
    m.patchLayer=float4(m.layer.w,m.layer.y*4.0,m.layer.z,0.0);
    m.twoPointPuffs=cases[i*7u+6u].z!=0.0;
#endif
    m.wave0=cases[i*7u+4u]; m.wave1=cases[i*7u+5u];
    m.wave2=float4(-0.063/64.0,0.981/64.0,-0.114/64.0,4.7);
    m.patchAmount=cases[i*7u+6u].x;
    float whole=airMediumOpticalDepth(ray.xyz,direction.xyz,ray.w,m);
    float reverse=airMediumOpticalDepth(ray.xyz+direction.xyz*ray.w,-direction.xyz,ray.w,m);
    float split=ray.w*.37;
    float parts=airMediumOpticalDepth(ray.xyz,direction.xyz,split,m)
        +airMediumOpticalDepth(ray.xyz+direction.xyz*split,direction.xyz,ray.w-split,m);
    results[i*4u]=float4(whole,reverse,min(parts,32.0),airMediumDensity(ray.xyz,m));
    AirFogMedium off=m;
    off.patchAmount=0;
    UniformPuffReader reader;
    reader.exposure=uint(cases[i*7u+6u].y);
    reads=0u; outOfBounds=0u;
    float masked=airFieldOpticalDepth(reader,float3(-32,48,-32),int3(64,48,64),ray.xyz,direction.xyz,ray.w,m);
    results[i*4u+1u]=float4(airMediumOpticalDepth(ray.xyz,direction.xyz,ray.w,off),masked,float(reads),float(outOfBounds));
    m.layer.x=0;
    off.layer.x=0;
    float3 high=ray.xyz+float3(0,16,0);
    results[i*4u+2u]=float4(
        airMediumOpticalDepth(ray.xyz,direction.xyz,ray.w,m)-airMediumOpticalDepth(ray.xyz,direction.xyz,ray.w,off),
        airMediumDensity(ray.xyz,m)-airMediumDensity(ray.xyz,off),
        airMediumDensity(high,m)-airMediumDensity(high,off),0.0);
    float3 rebase=float3(256,-128,-512);
    AirFogMedium moved=m;
    moved.haze.z-=rebase.y; moved.layer.z-=rebase.y;
#ifndef LEGACY_PUFF
    moved.patchLayer.z-=rebase.y;
#endif
    moved.wave0.w+=dot(rebase,m.wave0.xyz);
    moved.wave1.w+=dot(rebase,m.wave1.xyz);
    moved.wave2.w+=dot(rebase,m.wave2.xyz);
    results[i*4u+3u]=float4(airMediumOpticalDepth(ray.xyz-rebase,direction.xyz,ray.w,moved),
            airMediumOpticalDepth(ray.xyz,direction.xyz,ray.w,m),0.0,0.0);
}

// Dense reference samples call the production POINT field only. Python integrates
// these with a separate fine-grid rule; it does not reproduce the field's hash or
// reuse the production optical-depth implementation under test.
[shader("compute")]
[numthreads(1,1,1)]
void fogPuffPointSamples(uint3 tid : SV_DispatchThreadID) {
    uint j=tid.x, i=uint(pointQueries[j].x);
    AirFogMedium m = {};
    m.haze=cases[i*7u+2u]; m.layer=cases[i*7u+3u];
#ifndef LEGACY_PUFF
    m.patchLayer=float4(m.layer.w,m.layer.y*4.0,m.layer.z,0.0);
#endif
    m.wave0=cases[i*7u+4u]; m.wave1=cases[i*7u+5u];
    m.wave2=float4(-0.063/64.0,0.981/64.0,-0.114/64.0,4.7);
    m.patchAmount=cases[i*7u+6u].x;
    float3 p=cases[i*7u].xyz+cases[i*7u+1u].xyz*pointQueries[j].y;
    pointResults[j]=float4(airMediumDensity(p,m),0,0,0);
}
