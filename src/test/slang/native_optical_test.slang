import native_surface_math;

RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;

#ifdef TEST_PROJECTED_OPTICAL
public struct OpticalTestReader : INativeOpticalReader {
#else
public struct OpticalTestReader : INativeSurfaceReader {
#endif
    public uint base;
    public NativeSurfaceTexel load(int2 pixel, bool opaque) {
        float4 bank = cases[base + 11u];
        bool shore = pixel.y >= int(bank.x);
        NativeSurfaceTexel texel;
        texel.albedo = float4(.25, .5, .75, 1);
        texel.metadata = shore ? float4(bank.z / 255.0, bank.w / 255.0, 1, 0) : float4(1.0 / 255.0, 0, 1, 0);
        texel.depth = shore ? bank.y : cases[base + 12u].x;
        return texel;
    }
#ifdef TEST_PROJECTED_OPTICAL
    public float opaqueDepth(int2 pixel) { return load(pixel, true).depth; }
#endif
    public bool nearCovered(float3 point, float3 outward) { return cases[base + 12u].y > .5; }
};

[shader("compute")]
[numthreads(1,1,1)]
void nativeOpticalTests(uint3 id : SV_DispatchThreadID) {
    uint base = id.x * 13u;
    NativeSurfaceParams p;
    p.dh = float4x4(cases[base], cases[base+1], cases[base+2], cases[base+3]);
    p.inverseDh = float4x4(cases[base+4], cases[base+5], cases[base+6], cases[base+7]);
    p.sizes = float4(128);
    p.controls = float4(.001, .05, 10000, 0);
    OpticalTestReader reader;
    reader.base = base;
    float4 from = cases[base+8];
    float4 ray = cases[base+9];
    float2 cameraPixel = cases[base+10].xy;
    NativeSurfaceHit hit;
    bool valid = nativeScreenOpaque(reader, p, cameraPixel, from.xyz, ray.xyz, from.w, ray.w, hit);
#ifdef TEST_PROJECTED_OPTICAL
    if (!valid) valid = nativeProjectedOpaque(reader, p, from.xyz, ray.xyz, from.w, ray.w, hit);
#endif
    results[id.x] = float4(valid ? 1 : 0, hit.distance, hit.outward.z, float(hit.material));
}
