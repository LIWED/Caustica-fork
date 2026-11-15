module native_surface;
import world_common;
import world_core;
import math;
import native_surface_math;
import distant_terrain_math;
import lod_surface_payload;
import lod;
[[vk::binding(0,3)]] Texture2D<float4> nativeAlbedo;
[[vk::binding(1,3)]] Texture2D<float4> nativeMetadata;
[[vk::binding(2,3)]] Texture2D<float> nativeDepth;
[[vk::binding(3,3)]] Texture2D<float4> nativeOpaqueAlbedo;
[[vk::binding(4,3)]] Texture2D<float4> nativeOpaqueMetadata;
[[vk::binding(5,3)]] Texture2D<float> nativeOpaqueDepth;
public struct NativeGpuReader:INativeSurfaceReader {
    public bool nearCovered(float3 cameraRelativeHit,float3 outward){
        return lodNearCovered(worldPush,cameraRelativeHit+worldPush.camOffset,outward);
    }
    public NativeSurfaceTexel load(int2 pixel,bool opaque){
        NativeSurfaceTexel t;
        t.albedo=opaque?nativeOpaqueAlbedo.Load(int3(pixel,0)):nativeAlbedo.Load(int3(pixel,0));
        t.metadata=opaque?nativeOpaqueMetadata.Load(int3(pixel,0)):nativeMetadata.Load(int3(pixel,0));
        t.depth=opaque?nativeOpaqueDepth.Load(int3(pixel,0)):nativeDepth.Load(int3(pixel,0));return t;
    }
};
bool nativeSeed(NativeSurfaceParams p,out float2 uv){
    uv=float2(-1);
    float2 target=(float2(DispatchRaysIndex().xy)+.5+worldPush.jitter)/float2(DispatchRaysDimensions().xy);
    float3 point;float unused;
    return distantUnproject(worldPush.invViewProj,target,.0001,point)&&distantProject(p.dh,point,uv,unused);
}
public bool nativeSurfaceCandidate(float3 ro,float3 rd,float tmin,float tmax,bool opaqueContinuation,out NativeSurfaceHit hit){
    hit={};if(worldPush.nativeSurfaceAddr==0)return false;
    NativeSurfaceParams p=ConstPtr<NativeSurfaceParams>(worldPush.nativeSurfaceAddr)[0];float2 uv;
    if(!nativeSeed(p,uv))return false;
    NativeGpuReader reader;bool valid;
    float3 relative=ro-worldPush.camOffset;
    tmax=nativeSurfaceRayLimit(p,relative,tmax);
    if(opaqueContinuation)valid=nativeScreenOpaque(reader,p,uv,relative,rd,tmin,tmax,hit);
    else valid=nativeCameraSurface(reader,p,uv,relative,rd,tmin,tmax,hit);
    return valid;
}
public void applyNativeSurfaceHit(NativeSurfaceHit hit,float3 rd){
    if(!nativeSurfaceOwns(payload.hitT,hit.distance,(payload.flags&PAYLOAD_FIRST_PERSON)!=0))return;
    fillNativeSurfacePayload(payload,lodSurfaceAlbedo(hit.albedo.rgb,hit.material),hit.outward,rd,hit.distance,hit.material,hit.lightLevels);
}
public bool nativeWaterBoundaryCandidate(float3 ro,float3 rd,float tmin,float tmax,out NativeSurfaceHit hit){
    hit={};if(worldPush.nativeSurfaceAddr==0)return false;
    NativeSurfaceParams p=ConstPtr<NativeSurfaceParams>(worldPush.nativeSurfaceAddr)[0];float2 uv;
    if(!nativeSeed(p,uv))return false;
    NativeGpuReader reader;
    // Honor the actual ray range; a light ray must not pick a water plane beyond its light.
    return nativeScreenWaterBoundary(reader,p,uv,ro-worldPush.camOffset,rd,tmin,tmax,hit);
}
