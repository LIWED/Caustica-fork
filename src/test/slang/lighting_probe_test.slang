import lighting_probe_math;
import radiance_pack;
RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
[shader("compute")][numthreads(1,1,1)]
void lightingProbeTests(uint3 id:SV_DispatchThreadID) {
    uint b=id.x*4u;float4 position=cases[b],control=cases[b+1u],color=cases[b+2u];
    bool enabled=lightingProbeAllowed(uint(control.x),control.y>.5,uint2(position.xy),uint2(position.zw));
    uint initial=packRgb9e5(cases[b+3u].xyz);
    uint sum=lightingProbeAccumulate(initial,color.xyz,uint(control.z));
    results[id.x*2u]=float4(unpackRgb9e5(sum),enabled?1.0:0.0);
    results[id.x*2u+1u]=float4(unpackRgb9e5(initial),float(LIGHTING_PROBE_FLAG));
}
