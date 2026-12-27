// P2.1a+: iterative dominant-lobe guide probe for interleaved mirrors and glass behind a mirror chain.
// Handles Mirror -> [Mirror | Glass Reflection | Parallel Slab | Single-Bounce TIR | Terminal Wedge]* -> Opaque/Sky.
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
    PsrSlabStack slabs = emptyPsrSlabStack();
    uint psrOpts = uint(worldPush.fogFeatures.w);
    bool usedTransmission = false;
    bool usedReflection = false;
    bool firstStep = true;

    [loop] for (uint step = 0u; step < 8u; step++) {
        if (!all(isfinite(chain.weight)) || any(chain.weight < 0.0)) return PSR_INVALID_GEOMETRY;
        if (payload.hitT >= 0.0 && (payload.flags & PAYLOAD_FIRST_PERSON) != 0u) return PSR_GLASS_ENTRY;

        // Intermediate delta mirror encountered after a glass transmission or grazing reflection.
        if (!firstStep && payload.hitT > 0.0 && psrActualPrimaryReason(false, true, 1u) == PSR_APPLIED) {
            if (remaining == 0u || chain.count >= psrMirrorLimit()) return PSR_GLASS_BUDGET;
            float3 hit = ro + rd * payload.hitT;
            PsrActualMirror mirror = captureActualMirror(hit, rd);
            appendPsrMirror(chain, mirror);
            if (chain.count > psrMirrorLimit()) return PSR_INVALID_GEOMETRY;
            rd = reflect(rd, mirror.normal);
            ro = hit + mirror.normal * SURF_BIAS;
            coneWidth = max(coneWidth + coneSpread * payload.hitT, RAY_CONE_MIN_WIDTH);
            traceGuide(CULL_SECONDARY, ro, 0.0, rd, 10000.0, coneWidth, coneSpread);
            remaining--;
            continue;
        }

        // Dielectric glass entry: grazing reflection, parallel slab, single-bounce TIR, or terminal wedge.
        if (firstStep || (payload.hitT > 0.0 && payloadMaterial() == MATERIAL_DIELECTRIC
                && payloadDielectricEntering())) {
            firstStep = false;
            if (remaining == 0u) return PSR_GLASS_BUDGET;
            if (payload.hitT <= 0.0 || !payloadDielectricEntering()
                    || (payload.flags & PAYLOAD_FIRST_PERSON) != 0u
                    || !all(isfinite(float3(payload.normal)))
                    || dot(float3(payload.normal), float3(payload.normal)) <= 0.25
                    || any(abs(float3(payload.motionPrev)) > 0.0001)) return PSR_GLASS_ENTRY;
            float ior = payloadIor();
            float transmission = payloadTransmission();
            if (!isfinite(ior) || ior < 1.0 || ior > 3.0 || !isfinite(transmission)
                    || !all(isfinite(float3(payload.albedo)))) return PSR_INVALID_GEOMETRY;
            float3 entry = ro + rd * payload.hitT;
            float3 n = normalize(float3(payload.normal));
            float cosI = dot(-rd, n);
            if (cosI <= 0.0) return PSR_GLASS_ENTRY;
            float F = fresnelDielectric(cosI, 1.0, ior);
            uint mode = psrGlassDominantMode(F);
            coneWidth = max(coneWidth + coneSpread * payload.hitT, RAY_CONE_MIN_WIDTH);
            bool reflectGlass = (mode == 2u);
            bool embeddedTerminal = false;

            if (mode == 1u) {
                if (remaining < 2u) return PSR_GLASS_BUDGET;
                float3 inside = refract(rd, n, 1.0 / ior);
                if (dot(inside, inside) <= 0.25) return PSR_GLASS_NORMAL;
                inside = normalize(inside);
                float3 extinction = volumeExtinction(float3(payload.albedo), transmission);
                float3 entryLocal = entry - worldPush.camOffset;
                float3 insideOrigin = offsetSurfaceOrigin(entry, n, inside, INSET_TRANSMIT_BIAS);
                float insideCone = coneWidth;
                float insideLen = 0.0;
                PsrMirrorChain tirChain = emptyPsrChain();
                bool handledInside = false;

                // Unified register-only inside-glass traversal: handles 0..4 orthogonal internal TIRs,
                // embedded opaque contact (culled glass-floor/wall face), parallel slab, and terminal wedge.
                [loop] for (uint tirBounce = 0u; tirBounce <= 4u; ++tirBounce) {
                    traceGuide(CULL_SECONDARY, insideOrigin, 0.0, inside, 10000.0, insideCone, coneSpread);
                    if (payload.hitT <= 0.0) return PSR_GLASS_EXIT;
                    insideLen += payload.hitT;
                    insideCone = max(insideCone + coneSpread * payload.hitT, RAY_CONE_MIN_WIDTH);

                    // Case A: Embedded opaque hit directly inside glass (vanilla culled the touching glass face).
                    if (payloadMaterial() == MATERIAL_OPAQUE) {
                        if ((payload.flags & PAYLOAD_FIRST_PERSON) != 0u) return PSR_GLASS_ENTRY;
                        uint endReason = psrActualEndpointReason(true, isDeltaAlpha(payloadRoughness()),
                                payloadEmission(), payloadSss(), float3(payload.normal));
                        if (!actualPsrApplied(endReason)) return endReason;
                        float3 hitLocal = (insideOrigin + inside * payload.hitT) - worldPush.camOffset;
                        float3 unfoldedLocal = mul(tirChain.linear, hitLocal) + tirChain.offset;
                        float embeddedDepth = dot(unfoldedLocal - entryLocal, -n);
                        if (!isfinite(embeddedDepth) || embeddedDepth <= 0.0001
                                || embeddedDepth > PSR_MAX_GLASS_THICKNESS) return PSR_GLASS_EXIT;
                        float3 filter = (1.0 - F) * exp(-extinction * insideLen);
                        float transLum = dot(filter, float3(0.2126, 0.7152, 0.0722));
                        if (!all(isfinite(filter))) return PSR_GLASS_ABSORPTION;
                        if (transLum < F) {
                            if (transLum <= 0.01 && F < 0.08) return PSR_GLASS_ABSORPTION;
                            reflectGlass = true;
                            handledInside = true;
                            break;
                        }
                        float3 vAxis = normalize(mul(chain.linear, -n));
                        float3 vCurEntry = mul(chain.linear, entryLocal) + chain.offset;
                        float3 vPrevEntry = mul(chain.linear, entryLocal) + chain.previousOffset;
                        if (!pushPsrSlab(slabs, vCurEntry, vPrevEntry, vAxis, embeddedDepth, ior))
                            return PSR_GLASS_PROJECTION;
                        composePsrChain(chain, tirChain);
                        chain.weight *= filter;
                        usedTransmission = true;
                        ro = insideOrigin;
                        rd = inside;
                        embeddedTerminal = true;
                        handledInside = true;
                        break;
                    }

                    if (payloadMaterial() != MATERIAL_DIELECTRIC || payloadDielectricEntering()
                            || (payload.flags & (PAYLOAD_FIRST_PERSON | PAYLOAD_DIELECTRIC_OUTSIDE_WATER)) != 0u
                            || any(abs(float3(payload.motionPrev)) > 0.0001)
                            || !all(isfinite(float3(payload.normal)))
                            || dot(float3(payload.normal), float3(payload.normal)) <= 0.25
                            || abs(payloadIor() - ior) > 0.002) return PSR_GLASS_EXIT;

                    float3 exitN = normalize(float3(payload.normal));
                    float3 exitPos = insideOrigin + inside * payload.hitT;
                    float3 dir = refract(inside, exitN, ior);

                    // Internal TIR bounce: unfold TIR plane into tirChain in registers (0 local arrays).
                    if (dot(dir, dir) <= 0.25) {
                        if ((psrOpts & 512u) == 0u) return PSR_GLASS_NORMAL;
                        if (tirBounce >= 4u || remaining < tirBounce + 3u) return PSR_GLASS_BUDGET;
                        appendPsrTirPlane(tirChain, exitPos - worldPush.camOffset, exitN);
                        if (tirChain.count > psrMirrorLimit()) return PSR_INVALID_GEOMETRY;
                        inside = normalize(reflect(inside, exitN));
                        insideOrigin = offsetSurfaceOrigin(exitPos, exitN, inside, SURF_BIAS);
                        continue;
                    }

                    // Case B: Non-parallel (90-degree wedge) exit without TIR (low-IOR dielectrics/ice).
                    if (tirBounce == 0u && dot(exitN, n) < 0.9999) {
                        if ((psrOpts & 1024u) == 0u) return PSR_GLASS_NORMAL;
                        float Fexit = fresnelDielectric(clamp(dot(-inside, exitN), 0.0, 1.0), ior, 1.0);
                        if (psrGlassDominantMode(Fexit) != 1u) return PSR_GLASS_MIXED;
                        float3 outgoing = normalize(dir);
                        float3 filter = (1.0 - F) * (1.0 - Fexit) * exp(-extinction * insideLen);
                        float transLum = dot(filter, float3(0.2126, 0.7152, 0.0722));
                        if (!all(isfinite(filter))) return PSR_GLASS_ABSORPTION;
                        if (transLum < F) {
                            if (transLum <= 0.01 && F < 0.08) return PSR_GLASS_ABSORPTION;
                            reflectGlass = true;
                            handledInside = true;
                            break;
                        }
                        float3 origin = offsetSurfaceOrigin(exitPos, exitN, outgoing, INSET_TRANSMIT_BIAS);
                        traceGuide(CULL_SECONDARY, origin, 0.0, outgoing, 10000.0, insideCone, coneSpread);
                        float3 curEye, prevEye;
                        if (!glassProjectionEye(worldPush.curViewProj, curEye)
                                || !glassProjectionEye(worldPush.prevViewProj, prevEye)) return PSR_GLASS_PROJECTION;
                        prevEye -= worldPush.camDelta;
                        float3 exitLocal = exitPos - worldPush.camOffset;
                        float3 vP0Cur = mul(chain.linear, entryLocal) + chain.offset;
                        float3 vP0Prev = mul(chain.linear, entryLocal) + chain.previousOffset;
                        float3 vN0 = normalize(mul(chain.linear, n));
                        float3 vP1Cur = mul(chain.linear, exitLocal) + chain.offset;
                        float3 vP1Prev = mul(chain.linear, exitLocal) + chain.previousOffset;
                        float3 vN1 = normalize(mul(chain.linear, exitN));
                        float3 vIncoming = normalize(mul(chain.linear, rd));
                        float3 vOutgoing = normalize(mul(chain.linear, outgoing));
                        float3 vRayOrigin = mul(chain.linear, ro - worldPush.camOffset) + chain.offset;
                        float3 shiftedEye = vRayOrigin - vIncoming * dot(vRayOrigin - curEye, vIncoming);
                        float3 shiftedPrevEye = prevEye + (shiftedEye - curEye);
                        WedgePath curPath, prevPath;
                        if (!wedgeForward(shiftedEye, vIncoming, vP0Cur, vN0, vP1Cur, vN1, ior, curPath)
                                || length(curPath.entry - vP0Cur) > 0.005 || length(curPath.exit - vP1Cur) > 0.005)
                            return PSR_GLASS_PROJECTION;
                        float3 w = chain.weight * filter;
                        float3 prevIncoming;
                        PsrVirtualGeometry geom = {};
                        if (payload.hitT < 0.0) {
                            if (dot(curPath.outgoing, vOutgoing) < 0.999999
                                    || !wedgeSkyInverse(shiftedPrevEye, vOutgoing, vP0Prev, vN0, vP1Prev, vN1,
                                            ior, prevIncoming, prevPath)) return PSR_GLASS_PROJECTION;
                            geom.position = vIncoming;
                            geom.previousPosition = prevIncoming;
                            geom.normal = float3(0);
                            return writeVirtualPsrGuides(pix, size, geom, true, 1.0,
                                    w * SKY_DIFF_ALBEDO, w * SKY_SPEC_ALBEDO, PSR_APPLIED_GLASS_TRANSMISSION);
                        }
                        if ((payload.flags & PAYLOAD_FIRST_PERSON) != 0u) return PSR_GLASS_ENTRY;
                        uint reason = psrActualEndpointReason(payloadMaterial() == MATERIAL_OPAQUE,
                                isDeltaAlpha(payloadRoughness()), payloadEmission(), payloadSss(), float3(payload.normal));
                        if (!actualPsrApplied(reason)) return reason;
                        float3 hit = origin - worldPush.camOffset + outgoing * payload.hitT;
                        PsrVirtualGeometry vEnd = unfoldPsrChain(chain, hit, float3(payload.motionPrev), float3(payload.normal));
                        float3 delta = vEnd.position - curPath.exit;
                        if (dot(delta, curPath.outgoing) <= 0.0 || length(normalize(delta) - curPath.outgoing) > 0.002)
                            return PSR_GLASS_PROJECTION;
                        if (!wedgeInverse(shiftedPrevEye, vEnd.previousPosition, vIncoming, vP0Prev, vN0, vP1Prev, vN1,
                                ior, prevIncoming, prevPath)) return PSR_GLASS_PROJECTION;
                        float d0 = length(curPath.entry - shiftedEye) + length(curPath.exit - curPath.entry) / ior + length(delta);
                        float d1 = length(prevPath.entry - shiftedPrevEye) + length(prevPath.exit - prevPath.entry) / ior
                                + length(vEnd.previousPosition - prevPath.exit);
                        geom.position = curEye + vIncoming * d0;
                        geom.previousPosition = prevEye + prevIncoming * d1;
                        geom.normal = vEnd.normal;
                        float rough = clamp(payloadRoughness(), 0.0, 1.0);
                        float3 diffuse = w * float3(payload.albedo) * (1.0 - clamp(payloadMetalness(), 0.0, 1.0));
                        float3 specular = w * rrSpecularAlbedo(payload.f0, rough,
                                dot(normalize(float3(payload.normal)), -outgoing));
                        return writeVirtualPsrGuides(pix, size, geom, false, rough, diffuse, specular,
                                PSR_APPLIED_GLASS_TRANSMISSION);
                    }

                    // Case C: Parallel exit (0 TIR) or unfolded 1..4-bounce orthogonal TIR exit.
                    if (dot(mul(tirChain.linear, exitN), n) <= 0.9999) return PSR_GLASS_NORMAL;
                    float3 outgoing = normalize(dir);
                    if (dot(mul(tirChain.linear, outgoing), rd) <= 0.9999) return PSR_GLASS_NORMAL;
                    float3 unfoldedExit = mul(tirChain.linear, exitPos - worldPush.camOffset) + tirChain.offset;
                    float thickness = dot(unfoldedExit - entryLocal, -n);
                    if (!isfinite(thickness) || thickness <= 0.0001 || thickness > PSR_MAX_GLASS_THICKNESS)
                        return PSR_GLASS_EXIT;
                    float Fexit = fresnelDielectric(clamp(dot(-inside, exitN), 0.0, 1.0), ior, 1.0);
                    if (psrGlassDominantMode(Fexit) != 1u) {
                        reflectGlass = true;
                        handledInside = true;
                        break;
                    }
                    float3 filter = (1.0 - F) * (1.0 - Fexit) * exp(-extinction * insideLen);
                    float transLum = dot(filter, float3(0.2126, 0.7152, 0.0722));
                    if (!all(isfinite(filter))) return PSR_GLASS_ABSORPTION;
                    if (transLum < F) {
                        if (transLum <= 0.01 && F < 0.08) return PSR_GLASS_ABSORPTION;
                        reflectGlass = true;
                        handledInside = true;
                        break;
                    }
                    float3 vAxis = normalize(mul(chain.linear, -n));
                    float3 vCurEntry = mul(chain.linear, entryLocal) + chain.offset;
                    float3 vPrevEntry = mul(chain.linear, entryLocal) + chain.previousOffset;
                    if (!pushPsrSlab(slabs, vCurEntry, vPrevEntry, vAxis, thickness, ior))
                        return PSR_GLASS_PROJECTION;
                    composePsrChain(chain, tirChain);
                    chain.weight *= filter;
                    usedTransmission = true;
                    coneWidth = insideCone;
                    rd = outgoing;
                    ro = offsetSurfaceOrigin(exitPos, exitN, rd, INSET_TRANSMIT_BIAS);
                    traceGuide(CULL_SECONDARY, ro, 0.0, rd, 10000.0, coneWidth, coneSpread);
                    remaining -= (2u + tirBounce);
                    handledInside = true;
                    break;
                }
                if (!handledInside) return PSR_GLASS_EXIT;
                if (!reflectGlass && !embeddedTerminal) continue;
            }

            if (reflectGlass) {
                if (chain.count >= psrMirrorLimit()) return PSR_GLASS_BUDGET;
                PsrActualMirror glass;
                glass.position = entry - worldPush.camOffset;
                glass.normal = n;
                glass.motion = float3(payload.motionPrev);
                glass.weight = float3(F);
                appendPsrMirror(chain, glass);
                if (chain.count > psrMirrorLimit()) return PSR_INVALID_GEOMETRY;
                usedReflection = true;
                rd = reflect(rd, n);
                ro = offsetSurfaceOrigin(entry, n, rd, SURF_BIAS);
                traceGuide(CULL_SECONDARY, ro, 0.0, rd, 10000.0, coneWidth, coneSpread);
                remaining--;
                continue;
            }
            if (!embeddedTerminal) return PSR_GLASS_MIXED;
        }

        // Terminal hit (sky or opaque surface).
        uint applied = usedTransmission ? PSR_APPLIED_GLASS_TRANSMISSION : PSR_APPLIED_GLASS_REFLECTION;
        if (slabs.count == 0u && usedReflection) {
            uint reason = writeActualPsrGuides(pix, size, chain, ro, rd);
            return actualPsrApplied(reason) ? PSR_APPLIED_GLASS_REFLECTION : reason;
        }
        if (payload.hitT < 0.0) {
            float3 skyDir = normalize(mul(chain.linear, normalize(rd)));
            PsrVirtualGeometry geom;
            geom.position = skyDir;
            geom.previousPosition = skyDir;
            geom.normal = float3(0);
            return writeVirtualPsrGuides(pix, size, geom, true, 1.0,
                    chain.weight * SKY_DIFF_ALBEDO, chain.weight * SKY_SPEC_ALBEDO, applied);
        }
        uint reason = psrActualEndpointReason(payloadMaterial() == MATERIAL_OPAQUE,
                isDeltaAlpha(payloadRoughness()), payloadEmission(), payloadSss(), float3(payload.normal));
        if (!actualPsrApplied(reason)) return reason;
        float3 curEye, prevEye;
        if (!glassProjectionEye(worldPush.curViewProj, curEye)
                || !glassProjectionEye(worldPush.prevViewProj, prevEye)) return PSR_GLASS_PROJECTION;
        float3 hit = (ro - worldPush.camOffset) + rd * payload.hitT;
        PsrVirtualGeometry geom = unfoldPsrChain(chain, hit, float3(payload.motionPrev), float3(payload.normal));
        if (!applyPsrSlabStack(slabs, curEye, prevEye - worldPush.camDelta, geom))
            return PSR_GLASS_PROJECTION;
        float rough = clamp(payloadRoughness(), 0.0, 1.0);
        float3 diffuse = chain.weight * float3(payload.albedo) * (1.0 - clamp(payloadMetalness(), 0.0, 1.0));
        float3 specular = chain.weight * rrSpecularAlbedo(payload.f0, rough,
                dot(normalize(float3(payload.normal)), -rd));
        return writeVirtualPsrGuides(pix, size, geom, false, rough, diffuse, specular, applied);
    }
    return PSR_GLASS_BUDGET;
}
