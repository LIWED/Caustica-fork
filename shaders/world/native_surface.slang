module native_surface;
import world_common;
import world_core;
import math;
import native_surface_math;
import distant_terrain_math;
import lod_surface_payload;
import lod;
import lod_shadow_math;
[[vk::binding(0,3)]] Texture2D<float4> nativeAlbedo;
[[vk::binding(1,3)]] Texture2D<float4> nativeMetadata;
[[vk::binding(2,3)]] Texture2D<float> nativeDepth;
[[vk::binding(3,3)]] Texture2D<float4> nativeOpaqueAlbedo;
[[vk::binding(4,3)]] Texture2D<float4> nativeOpaqueMetadata;
[[vk::binding(5,3)]] Texture2D<float> nativeOpaqueDepth;
public struct NativeGpuReader:INativeOpticalReader {
    public bool nearCovered(float3 cameraRelativeHit,float3 outward){
        return lodNearCovered(worldPush,cameraRelativeHit+worldPush.camOffset,outward);
    }
    public NativeSurfaceTexel load(int2 pixel,bool opaque){
        NativeSurfaceTexel t;
        t.albedo=opaque?nativeOpaqueAlbedo.Load(int3(pixel,0)):nativeAlbedo.Load(int3(pixel,0));
        t.metadata=opaque?nativeOpaqueMetadata.Load(int3(pixel,0)):nativeMetadata.Load(int3(pixel,0));
        t.depth=opaque?nativeOpaqueDepth.Load(int3(pixel,0)):nativeDepth.Load(int3(pixel,0));return t;
    }
    public float opaqueDepth(int2 pixel) { return nativeOpaqueDepth.Load(int3(pixel,0)); }
    override public float4 loadMetadata(int2 pixel,bool opaque){
        return opaque?nativeOpaqueMetadata.Load(int3(pixel,0)):nativeMetadata.Load(int3(pixel,0));
    }
    override public float loadDepth(int2 pixel,bool opaque){
        return opaque?nativeOpaqueDepth.Load(int3(pixel,0)):nativeDepth.Load(int3(pixel,0));
    }
    override public float4 loadAlbedo(int2 pixel,bool opaque){
        return opaque?nativeOpaqueAlbedo.Load(int3(pixel,0)):nativeAlbedo.Load(int3(pixel,0));
    }
};
public struct LodShadowReader : ILodShadowReader {
    public uint word(uint index) { return ConstPtr<uint>(worldPush.lodShadowAddr)[index]; }
    public bool nearCovered(float3 hit, float3 outward) { return lodNearCovered(worldPush, hit, outward); }
};
bool nativeSeed(NativeSurfaceParams p,out float2 uv){
    uv=float2(-1);
    float2 target=(float2(DispatchRaysIndex().xy)+.5+worldPush.jitter)/float2(DispatchRaysDimensions().xy);
    float3 point = float3(0.0); float unused = 0.0;
    return distantUnproject(worldPush.invViewProj,target,.0001,point)&&distantProject(p.dh,point,uv,unused);
}
bool nativeTopWaterOrigin(NativeGpuReader reader, NativeSurfaceParams p, float2 uv, float3 origin) {
    if (any(uv < 0.0) || any(uv >= 1.0)) return false;
    int2 pixel = int2(uv * p.sizes.xy);
    float4 material = nativeMetadata.Load(int3(pixel,0));
    if (!(material.z >= .5) || uint(round(material.x * 255.0)) != 1u
            || uint(round(material.y * 255.0)) != 12u) return false;
    float depth = nativeDepth.Load(int3(pixel,0));
    float3 water = float3(0.0);
    return depth > 0.0 && depth <= 1.0
            && distantUnproject(p.inverseDh, (float2(pixel) + .5) / p.sizes.xy, depth, water)
            && abs(origin.y - water.y) <= .03
            && !reader.nearCovered(origin, float3(0.0,1.0,0.0));
}
public bool nativeSurfaceCandidate(float3 ro,float3 rd,float tmin,float tmax,bool opaqueContinuation,out NativeSurfaceHit hit){
    hit={};
#ifdef CAUSTICA_NEAR_ONLY
    return false;
#else
    if(worldPush.nativeSurfaceAddr==0)return false;
    NativeSurfaceParams p=ConstPtr<NativeSurfaceParams>(worldPush.nativeSurfaceAddr)[0];float2 uv;
    if(!nativeSeed(p,uv))return false;
    NativeGpuReader reader;bool valid;
    float3 relative=ro-worldPush.camOffset;
    tmax=nativeSurfaceRayLimit(p,relative,tmax);
    if(opaqueContinuation) {
        valid=nativeScreenOpaque(reader,p,uv,relative,rd,tmin,tmax,hit);
        if (!valid && nativeTopWaterOrigin(reader, p, uv, relative))
            valid=nativeProjectedOpaque(reader, p, relative, rd, tmin, tmax, hit);
    }
    else valid=nativeCameraSurface(reader,p,uv,relative,rd,tmin,tmax,hit);
    return valid;
#endif
}
public void applyNativeSurfaceHit(NativeSurfaceHit hit,float3 rd){
    if(!nativeSurfaceOwns(payload.hitT,hit.distance,(payload.flags&PAYLOAD_FIRST_PERSON)!=0))return;
    fillNativeSurfacePayload(payload,lodSurfaceAlbedo(hit.albedo.rgb,hit.material),hit.outward,rd,hit.distance,hit.material,hit.lightLevels);
}
public bool traceNativeColumnReflection(float3 ro, float3 rd, float tmin, float tmax) {
#ifdef CAUSTICA_NEAR_ONLY
    return false;
#else
    if (payload.hitT >= 0.0 || rd.y <= 1e-5 || worldPush.nativeSurfaceAddr == 0 || worldPush.lodShadowAddr == 0) {
        return false;
    }
    LodShadowReader columns;
    if (columns.word(3u) == 0u) return false;
    NativeSurfaceParams p = ConstPtr<NativeSurfaceParams>(worldPush.nativeSurfaceAddr)[0];
    NativeGpuReader reader;
    float2 uv;
    if (!nativeSeed(p, uv) || !nativeTopWaterOrigin(reader, p, uv, ro - worldPush.camOffset)) return false;

    LodColumnHit hit = {};
    if (!traceLodReflectionColumns(columns, worldPush.lodShadowOrigin.xyz, ro, rd, tmax, hit)
            || hit.distance < tmin) return false;
    uint colour = hit.surface & 0xffffu;
    uint material = (hit.surface >> 16u) & 15u;
    uint light = (hit.surface >> 20u) & 255u;
    float3 rgb = float3((colour >> 11u) & 31u, (colour >> 5u) & 63u, colour & 31u)
            / float3(31.0, 63.0, 31.0);
    fillNativeSurfacePayload(payload, lodSurfaceAlbedo(rgb, material), hit.outward, rd, hit.distance, material, light);
    return true;
#endif
}
public bool nativeWaterBoundaryCandidate(float3 ro,float3 rd,float tmin,float tmax,out NativeSurfaceHit hit){
    hit={};
#ifdef CAUSTICA_NEAR_ONLY
    return false;
#else
    if(worldPush.nativeSurfaceAddr==0)return false;
    NativeSurfaceParams p=ConstPtr<NativeSurfaceParams>(worldPush.nativeSurfaceAddr)[0];float2 uv;
    if(!nativeSeed(p,uv))return false;
    NativeGpuReader reader;
    // Honor the actual ray range; a light ray must not pick a water plane beyond its light.
    return nativeScreenWaterBoundary(reader,p,uv,ro-worldPush.camOffset,rd,tmin,tmax,hit);
#endif
}
