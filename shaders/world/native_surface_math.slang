module native_surface_math;
import distant_terrain_math;
import lod_math;
import native_lighting_math;

public struct NativeSurfaceParams { public float4x4 inverseDh;public float4x4 dh;public float4 sizes;public float4 controls; };
public struct NativeSurfaceTexel {public float4 albedo;public float4 metadata;public float depth;};
public struct NativeSurfaceHit {public float4 albedo;public float3 outward;public uint material;public float distance;public uint lightLevels;};
public interface INativeSurfaceReader {
    NativeSurfaceTexel load(int2 pixel,bool opaque);
    /// Load only native surface metadata so camera queries can reject sky/invalid candidates early.
    float4 loadMetadata(int2 pixel,bool opaque) { return load(pixel,opaque).metadata; }
    /// Load only native surface depth after metadata validation passes.
    float loadDepth(int2 pixel,bool opaque) { return load(pixel,opaque).depth; }
    /// Load only native surface albedo after geometry and near-coverage checks pass.
    float4 loadAlbedo(int2 pixel,bool opaque) { return load(pixel,opaque).albedo; }
    bool nearCovered(float3 cameraRelativeHit,float3 outward);
};
public interface INativeOpticalReader : INativeSurfaceReader {
    float opaqueDepth(int2 pixel);
};
public bool nativeSurfaceOwns(float currentDistance,float nativeDistance,bool firstPerson){
    return !firstPerson&&(currentDistance<0||currentDistance+max(.01,nativeDistance*1e-5)>=nativeDistance);
}
public float nativeSurfaceRayLimit(NativeSurfaceParams p,float3 cameraRelativeOrigin,float previousLimit){
    return max(previousLimit,p.controls.z+length(cameraRelativeOrigin));
}

// Validate native metadata and ray-face orientation before reading depth or albedo.
bool nativeSurfacePlaneMeta(float4 metadata,float3 rd,out uint face,out uint material,out float3 normal,out float denom) {
    face=0u;material=0u;normal=float3(0.0);denom=0.0;
    if(metadata.z<.5||!all(isfinite(metadata)))return false;
    face=uint(round(metadata.x*255));material=uint(round(metadata.y*255));
    if(face>5||material>15||material==14)return false;
    normal=lodFaceNormal(face);denom=dot(normal,rd);
    return !(abs(denom)<1e-6||(material!=12&&denom>0));
}

public bool nativeSurfacePlane(NativeSurfaceParams p,NativeSurfaceTexel texel,int2 pixel,float3 ro,float3 rd,float tmin,float tmax,out NativeSurfaceHit hit,out float2 uv) {
    hit={};uv=float2(-1);
    if(!all(isfinite(texel.albedo)))return false;
    uint face,material;float3 normal;float denom;
    if(!nativeSurfacePlaneMeta(texel.metadata,rd,face,material,normal,denom))return false;
    if(!(texel.depth>0)||texel.depth>1||!isfinite(texel.depth))return false;
    float3 point;if(!distantUnproject(p.inverseDh,(float2(pixel)+.5)/p.sizes.xy,texel.depth,point))return false;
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
        float4 meta=reader.loadMetadata(pixel,false);
        uint face,material;float3 normal;float denom;
        if(!nativeSurfacePlaneMeta(meta,rd,face,material,normal,denom))continue;
        float depth=reader.loadDepth(pixel,false);
        if(!(depth>0)||depth>1||!isfinite(depth))continue;
        float3 point;if(!distantUnproject(p.inverseDh,(float2(pixel)+.5)/p.sizes.xy,depth,point))continue;
        float distance=dot(normal,point-ro)/denom;
        if(!isfinite(distance)||distance<tmin||distance>nearest)continue;
        float2 uv;float unused;if(!distantProject(p.dh,ro+rd*distance,uv,unused))continue;
        if(any(abs(uv*p.sizes.xy-(float2(pixel)+.5))>.5+p.controls.x))continue;
        // A ready near section owns its partial models and empty space too. Comparing only
        // distances lets a coarse native box sit in front of a pot/stair or fill its opening.
        if(reader.nearCovered(ro+rd*distance,normal))continue;
        float4 albedo=reader.loadAlbedo(pixel,false);
        if(!all(isfinite(albedo)))continue;
        result.albedo=albedo;result.outward=normal;result.material=material;
        result.distance=distance;result.lightLevels=nativeMetadataLight(meta);
        nearest=distance;found=true;
    }
    return found;
}

// Screen-visible opaque query for camera interface continuations only. Every accepted point is
// reprojected into the texel whose real plane was intersected; no original-pixel depth substitution.
public bool nativeScreenOpaque<T:INativeSurfaceReader>(T reader,NativeSurfaceParams p,float2 initialUv,float3 ro,float3 rd,float tmin,float tmax,out NativeSurfaceHit result) {
    result={};float2 uv=initialUv;
    [loop] for(int i=0;i<8;i++) {
        if(any(uv<0)||any(uv>=1))return false;
        int2 pixel=int2(uv*p.sizes.xy);NativeSurfaceHit hit = {}; float2 nextUv = float2(-1.0);
        if(!nativeSurfacePlane(p,reader.load(pixel,true),pixel,ro,rd,tmin,tmax,hit,nextUv))return false;
        if(all(abs(nextUv*p.sizes.xy-(float2(pixel)+.5))<=.5+p.controls.x)){
            if(reader.nearCovered(ro+rd*hit.distance,hit.outward))return false;
            result=hit;return true;
        }
        uv=nextUv;
    }
    return false;
}

float viewportFraction(float start, float delta) {
    if (delta > 0.0) return (1.0 - start) / delta;
    if (delta < 0.0) return -start / delta;
    return 1.0;
}

bool behindNativeOpaque<T:INativeOpticalReader>(T reader, float3 sample, float2 size) {
    int2 pixel = clamp(int2(sample.xy * size), int2(0), int2(size) - 1);
    float depth = reader.opaqueDepth(pixel);
    return depth > 0.0 && depth <= 1.0 && sample.z <= depth;
}

// A camera texel can name the seabed while the reflected ray heads towards a shelf above it.
// Search the actual ray's projected segment and use depth only to choose nearby face candidates.
public bool nativeProjectedOpaque<T:INativeOpticalReader>(T reader, NativeSurfaceParams p,
        float3 ro, float3 rd, float tmin, float tmax, out NativeSurfaceHit result) {
    result = {};
    if (!(tmax > tmin) || any(p.sizes.xy < 1.0)) return false;
    float4 clipFrom = mul(p.dh, float4(ro + rd * tmin, 1.0));
    float4 clipTo = mul(p.dh, float4(ro + rd * tmax, 1.0));
    if (!all(isfinite(clipFrom)) || !all(isfinite(clipTo)) || clipFrom.w <= 1e-5) return false;
    if (clipTo.w < 1e-5) clipTo = lerp(clipFrom, clipTo, (clipFrom.w - 1e-5) / (clipFrom.w - clipTo.w));
    if (clipTo.w <= 1e-6) return false;

    float3 start = clipFrom.xyz / clipFrom.w;
    float3 end = clipTo.xyz / clipTo.w;
    start.xy = start.xy * .5 + .5;
    end.xy = end.xy * .5 + .5;
    if (any(start.xy < 0.0) || any(start.xy >= 1.0)) return false;
    float3 delta = end - start;
    float clipFraction = min(1.0, min(viewportFraction(start.x, delta.x), viewportFraction(start.y, delta.y)));
    delta *= clipFraction;
    if (max(abs(delta.x) * p.sizes.x, abs(delta.y) * p.sizes.y) < .5) return false;

    // Reversed Z is affine along a projected line. Eight probes and six refinements bound lookup cost.
    float low = 0.0;
    float high = 0.0;
    [loop] for (int i = 1; i <= 8; ++i) {
        high = float(i) / 8.0;
        if (behindNativeOpaque(reader, start + delta * high, p.sizes.xy)) break;
        low = high;
    }
    if (low == high) return false;
    [loop] for (int i = 0; i < 6; ++i) {
        float mid = (low + high) * .5;
        if (behindNativeOpaque(reader, start + delta * mid, p.sizes.xy)) high = mid;
        else low = mid;
    }

    int2 size = int2(p.sizes.xy);
    int2 edge = clamp(int2((start + delta * high).xy * p.sizes.xy), int2(0), size - 1);
    bool found = false;
    float nearest = tmax;
    [loop] for (int y = -1; y <= 1; ++y) [loop] for (int x = -1; x <= 1; ++x) {
        int2 pixel = edge + int2(x, y);
        if (any(pixel < 0) || any(pixel >= size)) continue;
        NativeSurfaceHit hit = {};
        float2 uv = float2(-1.0);
        if (!nativeSurfacePlane(p, reader.load(pixel, true), pixel, ro, rd, tmin, nearest, hit, uv)
                || hit.material == 12u) continue;
        if (any(abs(uv * p.sizes.xy - (float2(pixel) + .5)) > .5 + p.controls.x)) continue;
        if (reader.nearCovered(ro + rd * hit.distance, hit.outward)) continue;
        result = hit;
        nearest = hit.distance;
        found = true;
    }
    return found;
}

// A later water-medium ray may cross a represented first-layer water face. Intersect the actual
// face plane, then verify the projected texel and near ownership; never extrapolate offscreen.
public bool nativeScreenWaterBoundary<T:INativeSurfaceReader>(T reader,NativeSurfaceParams p,float2 initialUv,float3 ro,float3 rd,float tmin,float tmax,out NativeSurfaceHit result) {
    result={};float2 uv=initialUv;
    [loop] for(int i=0;i<8;i++) {
        if(any(uv<0)||any(uv>=1))return false;
        int2 pixel=int2(uv*p.sizes.xy);NativeSurfaceTexel texel=reader.load(pixel,false);
        if(!all(isfinite(texel.metadata))||uint(round(texel.metadata.y*255.0))!=12u)return false;
        NativeSurfaceHit hit = {}; float2 nextUv = float2(-1.0);
        if(!nativeSurfacePlane(p,texel,pixel,ro,rd,tmin,tmax,hit,nextUv))return false;
        if(all(abs(nextUv*p.sizes.xy-(float2(pixel)+.5))<=.5+p.controls.x)) {
            if(reader.nearCovered(ro+rd*hit.distance,hit.outward))return false;
            result=hit;return true;
        }
        uv=nextUv;
    }
    return false;
}
