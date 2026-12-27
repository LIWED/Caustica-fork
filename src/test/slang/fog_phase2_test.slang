import air_density;
import air_field;
import sunset_halo;

RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
StructuredBuffer<uint> fieldWords;
RWStructuredBuffer<float4> pointResults;
StructuredBuffer<float4> pointQueries;
static uint fieldReads;
static uint fieldOutOfBounds;

struct TestFieldReader : IAirFieldReader {
    uint load(uint index) {
        fieldReads++;
        uint count, stride;
        fieldWords.GetDimensions(count, stride);
        if (index >= count) { fieldOutOfBounds++; return 0u; }
        return fieldWords[index];
    }
};

AirFogMedium testMedium(uint i) {
    AirFogMedium m;
    m.haze=cases[i*7u+2u];
    m.layer=cases[i*7u+3u];
    m.patchLayer=float4(m.layer.w,m.layer.y*4.0,m.layer.z,0.0);
    m.wave0=cases[i*7u+4u]; m.wave1=cases[i*7u+5u]; m.wave2=cases[i*7u+6u];
    m.patchAmount=cases[i*7u+1u].w;
    m.twoPointPuffs=false;
    return m;
}

[shader("compute")]
[numthreads(1,1,1)]
void fogPointSamples(uint3 tid : SV_DispatchThreadID) {
    uint j=tid.x, i=uint(pointQueries[j].x);
    float3 p=cases[i*7u].xyz+cases[i*7u+1u].xyz*pointQueries[j].y;
    TestFieldReader reader;
    fieldOutOfBounds = 0;
    fieldReads = 0;
    float exposure = airExposureAt(reader,float3(-32,-16,-32),int3(64,48,64),p);
    pointResults[j]=float4(airMediumDensity(p,testMedium(i)),exposure,float(fieldOutOfBounds),float(fieldReads));
}

[shader("compute")]
[numthreads(1,1,1)]
void fogPatchSamples(uint3 tid : SV_DispatchThreadID) {
    uint i=tid.x;
    float4 ray=cases[i*7u], direction=cases[i*7u+1u];
    AirFogMedium m=testMedium(i);
    float a=airMediumOpticalDepth(ray.xyz,direction.xyz,ray.w,m);
    // The unused legacy cosine-modulation helper only defines nonnegative
    // density for strength<=1. New independent puff paths above still test 2.
    float band=airPatchedBandOpticalDepth(ray.xyz,direction.xyz,ray.w,m.layer,min(m.patchAmount,1.0),m.wave0,m.wave1,m.wave2);
    float reverse=airMediumOpticalDepth(ray.xyz+direction.xyz*ray.w,-direction.xyz,ray.w,m);
    float split=ray.w*.37;
    float parts=airMediumOpticalDepth(ray.xyz,direction.xyz,split,m)
            +airMediumOpticalDepth(ray.xyz+direction.xyz*split,direction.xyz,ray.w-split,m);
    results[i*2u]=float4(a,band,reverse,min(parts,32.0));
    m.patchAmount=0;
    results[i*2u+1u]=float4(airMediumOpticalDepth(ray.xyz,direction.xyz,ray.w,m),
            airProfileOpticalDepth(ray.xyz,direction.xyz,ray.w,m.haze,m.layer),0,0);
}

[shader("compute")]
[numthreads(1,1,1)]
void fogFieldSamples(uint3 tid : SV_DispatchThreadID) {
    uint i=tid.x;
    float4 ray=cases[i*7u], direction=cases[i*7u+1u];
    AirFogMedium m=testMedium(i);
    TestFieldReader reader;
    fieldReads=0u;
    fieldOutOfBounds=0u;
    float a=airFieldOpticalDepth(reader,float3(-32,-16,-32),int3(64,48,64),ray.xyz,direction.xyz,ray.w,m);
    uint reads=fieldReads;
    float reverse=airFieldOpticalDepth(reader,float3(-32,-16,-32),int3(64,48,64),
            ray.xyz+direction.xyz*ray.w,-direction.xyz,ray.w,m);
    float split=ray.w*.37;
    float parts=airFieldOpticalDepth(reader,float3(-32,-16,-32),int3(64,48,64),ray.xyz,direction.xyz,split,m)
            +airFieldOpticalDepth(reader,float3(-32,-16,-32),int3(64,48,64),
                    ray.xyz+direction.xyz*split,direction.xyz,ray.w-split,m);
    results[i*2u]=float4(a,airMediumOpticalDepth(ray.xyz,direction.xyz,ray.w,m),float(reads),reverse);
    results[i*2u+1u]=float4(min(parts,32.0),float(fieldOutOfBounds),0,0);
}

[shader("compute")]
[numthreads(1,1,1)]
void fogFieldBreakpointSamples(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float4 ray = cases[i * 7u], direction = cases[i * 7u + 1u];
    AirFogMedium m = testMedium(i);
    TestFieldReader reader;
    float shaftDist = min(ray.w, 96.0);
    float4 breakpoints = float4(0.0625, 0.25, 0.5625, 1.0) * shaftDist;
    fieldReads = 0u;
    float4 bpDepths;
    float totalBp = airFieldOpticalDepthBreakpoints(reader, float3(-32, -16, -32), int3(64, 48, 64),
            ray.xyz, direction.xyz, ray.w, m, breakpoints, bpDepths);
    uint bpReads = fieldReads;

    fieldReads = 0u;
    float totalSingle = airFieldOpticalDepth(reader, float3(-32, -16, -32), int3(64, 48, 64),
            ray.xyz, direction.xyz, ray.w, m);
    uint maxDeltaTransmittance = 0u;
    float maxTransErr = abs(exp(-totalBp) - exp(-totalSingle));
    for (uint k = 0u; k < 4u; ++k) {
        float ref = airFieldOpticalDepth(reader, float3(-32, -16, -32), int3(64, 48, 64),
                ray.xyz, direction.xyz, breakpoints[k], m);
        maxTransErr = max(maxTransErr, abs(exp(-bpDepths[k]) - exp(-ref)));
    }
    uint separateReads = fieldReads;

    // Also verify shaft-distance-bounded pass (maxDist == breakpoints.w).
    float4 shaftOnlyDepths;
    float shaftOnlyTotal = airFieldOpticalDepthBreakpoints(reader, float3(-32, -16, -32), int3(64, 48, 64),
            ray.xyz, direction.xyz, shaftDist, m, breakpoints, shaftOnlyDepths);
    maxTransErr = max(maxTransErr, abs(exp(-shaftOnlyTotal) - exp(-shaftOnlyDepths.w)));
    for (uint k = 0u; k < 4u; ++k) {
        float ref = airFieldOpticalDepth(reader, float3(-32, -16, -32), int3(64, 48, 64),
                ray.xyz, direction.xyz, breakpoints[k], m);
        maxTransErr = max(maxTransErr, abs(exp(-shaftOnlyDepths[k]) - exp(-ref)));
    }

    results[i * 2u] = bpDepths;
    results[i * 2u + 1u] = float4(maxTransErr, abs(totalBp - totalSingle), float(bpReads), float(separateReads));
}

[shader("compute")]
[numthreads(1,1,1)]
void sunsetSamples(uint3 tid : SV_DispatchThreadID) {
    uint i=tid.x, mode=i%8u;
    float3 sun=float3(-0.995,0.05,0), view=float3(-0.998,0.06,0);
    float strength=float(i/8u)*.02;
    if(mode==1u) { sun.x=-sun.x; view.x=-view.x; }
    if(mode==2u) sun=float3(0,1,0);
    if(mode==3u) sun=float3(0,-1,0);
    if(mode==4u) view.x=-view.x;
    if(mode==5u) view=float3(0,1,0);
    if(mode==6u) strength=0;
    if(mode==7u) sun=float3(0,.05,0);
    float3 col=sunsetHaloTint(float3(.4,.5,.6),view,sun,strength);
    results[i*2u]=float4(col,dot(col,float3(.2126,.7152,.0722)));
}
