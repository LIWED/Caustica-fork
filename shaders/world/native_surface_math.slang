module native_surface_math;
import distant_terrain_math;
import lod_math;
import native_lighting_math;

public struct NativeSurfaceParams { public float4x4 inverseDh;public float4x4 dh;public float4 sizes;public float4 controls; };
public struct NativeSurfaceTexel {public float4 albedo;public float4 metadata;public float depth;};
public struct NativeSurfaceHit {public float4 albedo;public float3 outward;public uint material;public float distance;public uint lightLevels;};
public interface INativeSurfaceReader {
    NativeSurfaceTexel load(int2 pixel,bool opaque);
    bool nearCovered(float3 cameraRelativeHit,float3 outward);
};
public bool nativeSurfaceOwns(float currentDistance,float nativeDistance,bool firstPerson){
    return !firstPerson&&(currentDistance<0||currentDistance+max(.01,nativeDistance*1e-5)>=nativeDistance);
}
public float nativeSurfaceRayLimit(NativeSurfaceParams p,float3 cameraRelativeOrigin,float previousLimit){
    return max(previousLimit,p.controls.z+length(cameraRelativeOrigin));
}

public bool nativeSurfacePlane(NativeSurfaceParams p,NativeSurfaceTexel texel,int2 pixel,float3 ro,float3 rd,float tmin,float tmax,out NativeSurfaceHit hit,out float2 uv) {
    hit={};uv=float2(-1);
    if(texel.metadata.z<.5||!all(isfinite(texel.albedo))||!all(isfinite(texel.metadata))||!(texel.depth>0)||texel.depth>1||!isfinite(texel.depth))return false;
    uint face=uint(round(texel.metadata.x*255)),material=uint(round(texel.metadata.y*255));
    if(face>5||material>15||material==14)return false;
    float3 point;if(!distantUnproject(p.inverseDh,(float2(pixel)+.5)/p.sizes.xy,texel.depth,point))return false;
    float3 normal=lodFaceNormal(face);float denom=dot(normal,rd);
    if(abs(denom)<1e-6||(material!=12&&denom>0))return false;
    float distance=dot(normal,point-ro)/denom;
    if(!isfinite(distance)||distance<tmin||distance>tmax)return false;
    float unused;if(!distantProject(p.dh,ro+rd*distance,uv,unused))return false;
    hit.albedo=texel.albedo;hit.outward=normal;hit.material=material;hit.distance=distance;hit.lightLevels=nativeMetadataLight(texel.metadata);return true;
}

// Native raster validity defines the represented area; correct onto its actual face plane instead of
// treating pixel-center depth as an arbitrary ray hit. Unknown/edge candidates never overwrite near.
public bool nativeCameraSurface<T:INativeSurfaceReader>(T reader,NativeSurfaceParams p,float2 sourceUv,float3 ro,float3 rd,float tmin,float tmax,out NativeSurfaceHit result) {
    result={};if(any(sourceUv<0)||any(sourceUv>=1)||any(p.sizes.xy<1))return false;
    int2 center=int2(sourceUv*p.sizes.xy);bool found=false;float nearest=tmax;
    [unroll] for(int y=-1;y<=1;y++)[unroll] for(int x=-1;x<=1;x++) {
        int2 pixel=center+int2(x,y);if(any(pixel<0)||any(pixel>=int2(p.sizes.xy)))continue;
        NativeSurfaceHit candidate;float2 uv;
        if(!nativeSurfacePlane(p,reader.load(pixel,false),pixel,ro,rd,tmin,nearest,candidate,uv))continue;
        if(any(abs(uv*p.sizes.xy-(float2(pixel)+.5))>.5+p.controls.x))continue;
        // A ready near section owns its partial models and empty space too. Comparing only
        // distances lets a coarse native box sit in front of a pot/stair or fill its opening.
        if(reader.nearCovered(ro+rd*candidate.distance,candidate.outward))continue;
        result=candidate;nearest=candidate.distance;found=true;
    }
    return found;
}

// Screen-visible opaque query for camera interface continuations only. Every accepted point is
// reprojected into the texel whose real plane was intersected; no original-pixel depth substitution.
public bool nativeScreenOpaque<T:INativeSurfaceReader>(T reader,NativeSurfaceParams p,float2 initialUv,float3 ro,float3 rd,float tmin,float tmax,out NativeSurfaceHit result) {
    result={};float2 uv=initialUv;
    [loop] for(int i=0;i<8;i++) {
        if(any(uv<0)||any(uv>=1))return false;
        int2 pixel=int2(uv*p.sizes.xy);NativeSurfaceHit hit;float2 nextUv;
        if(!nativeSurfacePlane(p,reader.load(pixel,true),pixel,ro,rd,tmin,tmax,hit,nextUv))return false;
        if(all(abs(nextUv*p.sizes.xy-(float2(pixel)+.5))<=.5+p.controls.x)){
            if(reader.nearCovered(ro+rd*hit.distance,hit.outward))return false;
            result=hit;return true;
        }
        uv=nextUv;
    }
    return false;
}

// A later water-medium ray may cross a represented first-layer water face. Intersect the actual
// face plane, then verify the projected texel and near ownership; never extrapolate offscreen.
public bool nativeScreenWaterBoundary<T:INativeSurfaceReader>(T reader,NativeSurfaceParams p,float2 initialUv,float3 ro,float3 rd,float tmin,float tmax,out NativeSurfaceHit result) {
    result={};float2 uv=initialUv;
    [loop] for(int i=0;i<8;i++) {
        if(any(uv<0)||any(uv>=1))return false;
        int2 pixel=int2(uv*p.sizes.xy);NativeSurfaceTexel texel=reader.load(pixel,false);
        if(!all(isfinite(texel.metadata))||uint(round(texel.metadata.y*255.0))!=12u)return false;
        NativeSurfaceHit hit;float2 nextUv;
        if(!nativeSurfacePlane(p,texel,pixel,ro,rd,tmin,tmax,hit,nextUv))return false;
        if(all(abs(nextUv*p.sizes.xy-(float2(pixel)+.5))<=.5+p.controls.x)) {
            if(reader.nearCovered(ro+rd*hit.distance,hit.outward))return false;
            result=hit;return true;
        }
        uv=nextUv;
    }
    return false;
}
