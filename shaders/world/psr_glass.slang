// P2.1a: stable dominant-lobe guide probe for a glass hit behind a metal mirror.
// This module NEVER changes radiance traversal. Caller restores the saved payload
// after the probe, including on rejected/invalid optical paths.
import world_common;
import world_core;
import math;
import medium;
import trace;
import psr_actual;
import rr_guide_math;

public uint resolvePsrGlass(int2 pix, float2 size, PsrMirrorChain chain,
        float3 ro, float3 rd, float coneWidth, float coneSpread, uint remaining) {
    if (remaining == 0u) return PSR_GLASS_BUDGET;
    if (payload.hitT <= 0.0 || !payloadDielectricEntering()
            || (payload.flags & PAYLOAD_FIRST_PERSON) != 0u
            || !all(isfinite(float3(payload.normal))) || dot(float3(payload.normal),float3(payload.normal)) <= 0.25
            || any(abs(float3(payload.motionPrev)) > 0.0001)) return PSR_GLASS_ENTRY;
    float ior = payloadIor();
    float transmission = payloadTransmission();
    if (!isfinite(ior) || ior < 1.0 || ior > 3.0 || !isfinite(transmission)
            || !all(isfinite(float3(payload.albedo)))) return PSR_INVALID_GEOMETRY;
    float3 entry = ro + rd*payload.hitT;
    float3 n = normalize(float3(payload.normal));
    float cosI = dot(-rd,n);
    if (cosI <= 0.0) return PSR_GLASS_ENTRY;
    float F = fresnelDielectric(cosI,1.0,ior);
    uint mode = psrGlassMode(F);
    coneWidth = max(coneWidth+coneSpread*payload.hitT,RAY_CONE_MIN_WIDTH);
    if (mode == 2u) {
        if (chain.count >= psrMirrorLimit()) return PSR_GLASS_BUDGET;
        PsrActualMirror glass;
        glass.position=entry-worldPush.camOffset; glass.normal=n;
        glass.motion=float3(payload.motionPrev); glass.weight=float3(F);
        appendPsrMirror(chain,glass);
        float3 dir=reflect(rd,n);
        float3 origin=offsetSurfaceOrigin(entry,n,dir,SURF_BIAS);
        traceGuide(CULL_SECONDARY,origin,0.0,dir,10000.0,coneWidth,coneSpread);
        uint reason=writeActualPsrGuides(pix,size,chain,origin,dir);
        return actualPsrApplied(reason) ? PSR_APPLIED_GLASS_REFLECTION : reason;
    }
    if (mode != 1u) return PSR_GLASS_MIXED;
    if (remaining < 2u) return PSR_GLASS_BUDGET;
    float3 inside = refract(rd,n,1.0/ior);
    if (dot(inside,inside) <= 0.25) return PSR_GLASS_NORMAL;
    inside=normalize(inside);
    float3 extinction=volumeExtinction(float3(payload.albedo),transmission);
    float3 insideOrigin=offsetSurfaceOrigin(entry,n,inside,INSET_TRANSMIT_BIAS);
    traceGuide(CULL_SECONDARY,insideOrigin,0.0,inside,10000.0,coneWidth,coneSpread);
    // Only one static parallel slab, no nested volumes, adjacent opaque hit,
    // nonparallel exit, water, or unresolved internal reflection.
    if (payload.hitT <= 0.0 || payloadMaterial()!=MATERIAL_DIELECTRIC || payloadDielectricEntering()
            || (payload.flags & PAYLOAD_FIRST_PERSON)!=0u
            || any(abs(float3(payload.motionPrev)) > 0.0001)
            || !all(isfinite(float3(payload.normal))) || dot(float3(payload.normal),float3(payload.normal)) <= 0.25
            || abs(payloadIor()-ior)>0.002) return PSR_GLASS_EXIT;
    float3 exitN=normalize(float3(payload.normal));
    if (dot(exitN,n)<0.9999) return PSR_GLASS_NORMAL;
    float3 exitPos=insideOrigin+inside*payload.hitT;
    float thickness=dot(exitPos-entry,-n);
    if (!isfinite(thickness) || thickness<=0.0001 || thickness>4.0) return PSR_GLASS_EXIT;
    float Fexit=fresnelDielectric(clamp(dot(-inside,exitN),0.0,1.0),ior,1.0);
    float3 dir=refract(inside,exitN,ior);
    if (dot(dir,dir)<=0.25) return PSR_GLASS_NORMAL;
    if (psrGlassMode(Fexit)!=1u) return PSR_GLASS_MIXED;
    dir=normalize(dir);
    if (dot(dir,rd)<0.9999) return PSR_GLASS_NORMAL;
    float3 filter=(1.0-F)*(1.0-Fexit)*exp(-extinction*length(exitPos-entry));
    // A heavily absorbing slab may be reflection-dominated even at normal incidence.
    if (dot(filter,float3(0.2126,0.7152,0.0722)) <= 2.0*F) return PSR_GLASS_ABSORPTION;
    coneWidth=max(coneWidth+coneSpread*payload.hitT,RAY_CONE_MIN_WIDTH);
    float3 origin=offsetSurfaceOrigin(exitPos,exitN,dir,INSET_TRANSMIT_BIAS);
    traceGuide(CULL_SECONDARY,origin,0.0,dir,10000.0,coneWidth,coneSpread);
    if (payload.hitT >= 0.0) {
        float3 point=origin-worldPush.camOffset+dir*payload.hitT;
        float3 axis=normalize(mul(chain.linear,-n));
        float3 entryLocal=entry-worldPush.camOffset;
        float3 currentEntry=mul(chain.linear,entryLocal)+chain.offset;
        float3 previousEntry=mul(chain.linear,entryLocal)+chain.previousOffset;
        float3 currentPoint=mul(chain.linear,point)+chain.offset;
        float3 previousPoint=mul(chain.linear,point-float3(payload.motionPrev))+chain.previousOffset;
        float shift,previousShift;
        if (!psrGlassSlabShift(float3(0),currentEntry,currentPoint,axis,thickness,ior,shift)
                || !psrGlassSlabShift(-worldPush.camDelta,previousEntry,previousPoint,axis,thickness,ior,previousShift))
            return PSR_GLASS_PROJECTION;
        chain.offset-=axis*shift;
        chain.previousOffset-=axis*previousShift;
    }
    // For a parallel slab the outgoing direction is unchanged, so the
    // infinite-sky guide correctly ignores the finite lateral displacement.
    chain.weight*=filter;
    uint reason=writeActualPsrGuides(pix,size,chain,origin,dir);
    return actualPsrApplied(reason) ? PSR_APPLIED_GLASS_TRANSMISSION : reason;
}
