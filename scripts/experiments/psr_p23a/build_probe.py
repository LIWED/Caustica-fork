"""Build an isolated diagnostic overlay from the P2.2 sources and verified runtime."""
from pathlib import Path
import argparse
import shutil
import subprocess
import sys
import zipfile

repo = Path(__file__).resolve().parents[3]
workspace = repo.parent
source = workspace / "Caustica-26.3/build"
parser = argparse.ArgumentParser()
variants = parser.add_mutually_exclusive_group()
variants.add_argument("--mixed", action="store_true")
variants.add_argument("--mapped", action="store_true")
variants.add_argument("--mapped-exit", action="store_true")
variants.add_argument("--mapped-hemi", action="store_true")
variants.add_argument("--mapped-reflect", action="store_true")
variants.add_argument("--mapped-history", action="store_true")
variants.add_argument("--mapped-motion", action="store_true")
variants.add_argument("--accept", action="store_true")
variants.add_argument("--two-pane", action="store_true")
variants.add_argument("--two-pane-facets", action="store_true")
variants.add_argument("--two-pane-guide", action="store_true")
parser.add_argument("--projection", choices=("baseline","split"))
parser.add_argument("--projection-images", action="store_true")
parser.add_argument("--projection-fixed-time", action="store_true")
parser.add_argument("--projection-before-rr", action="store_true")
parser.add_argument("--projection-sync", action="store_true")
parser.add_argument("--projection-feature", action="store_true")
parser.add_argument("--projection-physical", action="store_true")
options = parser.parse_args()
if options.projection and not options.accept:
    parser.error("--projection requires --accept")
if options.projection_images and not options.projection:
    parser.error("--projection-images requires --projection")
if options.projection_fixed_time and not options.projection_images:
    parser.error("--projection-fixed-time requires --projection-images")
if options.projection_before_rr and not options.projection_fixed_time:
    parser.error("--projection-before-rr requires --projection-fixed-time")
if options.projection_sync and (not options.projection_fixed_time or options.projection_before_rr):
    parser.error("--projection-sync requires --projection-fixed-time and selects readback timing per arm")
if options.projection_feature and not options.projection_sync:
    parser.error("--projection-feature requires --projection-sync")
if options.projection_physical and (not options.projection_sync or options.projection!="split"):
    parser.error("--projection-physical requires --projection split and --projection-sync")
two_pane = options.two_pane or options.two_pane_facets or options.two_pane_guide
mapped_history = options.mapped_history or options.mapped_motion
mapped_reflect = options.mapped_reflect or mapped_history
mapped_hemi = options.mapped_hemi or mapped_reflect
mapped_exit = options.mapped_exit or mapped_hemi or options.accept
mapped = options.mapped or mapped_exit
extended = options.mixed or mapped or two_pane
lanes = 256 if options.projection else 344 if options.two_pane_facets else 248 if options.two_pane_guide else 244 if two_pane else 200 if options.accept else 184 if mapped_hemi else 160 if mapped_exit else 112
runroot = repo / ("build/psr-p25b" if options.two_pane_guide else "build/psr-p25-facets" if options.two_pane_facets else "build/psr-p25" if two_pane else "build/psr-p24f" if options.accept else "build/psr-p24e" if mapped_history else "build/psr-p24d" if mapped_reflect else "build/psr-p24c" if mapped_hemi else "build/psr-p24b" if mapped_exit else "build/psr-p24" if mapped else "build/psr-p23c" if options.mixed else "build/psr-p23a")
if options.projection:
    runroot = repo / "build/psr-p30" / (options.projection + ("-images" if options.projection_images else ""))
if options.projection_fixed_time:
    runroot = runroot.with_name(runroot.name+"-fixed")
if options.projection_before_rr:
    runroot = runroot.with_name(runroot.name+"-before")
if options.projection_sync:
    runroot = runroot.with_name(runroot.name+"-sync")
if options.projection_feature:
    runroot = runroot.with_name(runroot.name+"-feature")
if options.projection_physical:
    runroot = runroot.with_name(runroot.name+"-physical")
runroot.mkdir(parents=True, exist_ok=True)
sys.path.insert(0, str(source / "dh-first-appearance"))
from run_matrix import JAVA, NEW, arg_file, fabric_api, version_files

template = source / "psr-e22-mixed-albedo"
sdk = workspace / "Caustica-fork/.toolchain/VulkanSDK/1.4.350.0/Bin"
base = repo / "build/p2.2-verify/run/mods/guide-status-smoke-runtime.jar"
shaders = runroot / "shaders"
shutil.copytree(repo / "shaders", shaders, dirs_exist_ok=True)
world = shaders / "world"
if options.projection=="baseline":
    for name in ("guides.slang","world_primary.rgen.slang"):
        (world/name).write_bytes(subprocess.check_output(
            ["git","show",f"178be68:shaders/world/{name}"],cwd=repo))
if not (options.accept or two_pane):
    for name in ("world_common.slang","segment.slang","trace.slang","guides.slang",
                 "world_primary.rgen.slang","world.rgen.slang","world.rchit.slang"):
        legacy = subprocess.check_output(["git", "show", f"91d4841:shaders/world/{name}"], cwd=repo)
        (world/name).write_bytes(legacy)
if not extended:
    # Keep the earlier prism and alignment replays on their original guide.
    legacy = subprocess.check_output(["git", "show", "9c7d2c1:shaders/world/guides.slang"], cwd=repo)
    (world/"guides.slang").write_bytes(legacy)
split_projection = "struct PhysicalGuideProjection" in (world/"guides.slang").read_text("utf-8")


def replace(text, old, new):
    if text.count(old) != 1:
        raise ValueError(f"Expected one occurrence of {old!r}, found {text.count(old)}")
    return text.replace(old, new)


def edit(path, replacements, source_path=None):
    text = (source_path or path).read_text("utf-8")
    for old, new in replacements:
        text = replace(text, old, new)
    path.write_text(text, "utf-8")


# 80 floats per pixel after both existing 48-byte path record arrays.
with (world / "world_core.slang").open("a", encoding="utf-8") as file:
    file.write("""
public bool wedgeAuditPixel(uint2 pix, uint2 size) {
    uint2 area = min(size, uint2(184, 132));
    uint2 start = (size - area) / 2u;
    return (worldPush.flags & (1u << 24u)) != 0u
        && all(pix >= start) && all(pix < start + area);
}

public DevicePtr<float> wedgeAudit(uint2 pix, uint2 size) {
    uint2 area = min(size, uint2(184, 132));
    uint2 local = pix - (size - area) / 2u;
    return DevicePtr<float>(pc.pathQueueAddr + uint64_t(size.x * size.y) * 96u)
        + (local.y * area.x + local.x) * 80u;
}

public void auditVec(DevicePtr<float> data, uint lane, float3 v) {
    data[lane] = v.x; data[lane + 1u] = v.y; data[lane + 2u] = v.z;
}
""")

guide_header = """    uint2 wpix = DispatchRaysIndex().xy, wsize = DispatchRaysDimensions().xy;
    bool inspect = wedgeAuditPixel(wpix, wsize);
    DevicePtr<float> inspectData = inspect ? wedgeAudit(wpix, wsize) : DevicePtr<float>(0);
"""
trace_anchor = """        traceCameraContinuationGuide(traceMask, ro, traceMin, direction, 10000.0,
                rayConeWidth, rayConeSpread);"""
edit(world / "guides.slang", [
    ("    bool previousOpticalValid =", guide_header + """    if (inspect) inspectData[0] = directGlass ? 1.0 : 0.0;
    bool previousOpticalValid ="""),
    (trace_anchor, trace_anchor + """
        if (inspect && directGlass) {
            if (crossing == 0u) {
                auditVec(inspectData, 13u, ro + direction * max(payload.hitT, 0.0) - worldPush.camOffset);
                auditVec(inspectData, 16u, float3(payload.normal));
                auditVec(inspectData, 19u, ro - worldPush.camOffset);
                auditVec(inspectData, 22u, direction);
                inspectData[25] = traceMin;
                inspectData[26] = float(traceMask);
                inspectData[27] = payload.hitT < 0.0 ? -1.0 : float(payloadMaterial()) +
                        (payloadDielectricEntering() ? 16.0 : 0.0);
                inspectData[28] = medium.current.ior;
                inspectData[79] = payload.hitT;
            } else if (crossing == 1u) {
                inspectData[3] = payload.hitT < 0.0 ? 2.0 : 1.0;
                auditVec(inspectData, 32u, payload.hitT < 0.0 ? direction
                        : ro + direction * payload.hitT - worldPush.camOffset);
            }
        }"""),
    ("""        float3 nextDirection = refract(direction, refractionNormal, medium.current.ior / etaT);""",
     """        float3 nextDirection = refract(direction, refractionNormal, medium.current.ior / etaT);
        if (inspect && directGlass && crossing == 0u) {
            auditVec(inspectData, 29u, nextDirection);
        }"""),
    ("""    if (length(prevEye-eye)>0.00001 && !validateWedgePrevious""",
     guide_header + """    if (inspect) {
        auditVec(inspectData, 38u, prevIncoming);
        inspectData[41] = 1.0;
        auditVec(inspectData, 42u, previous.entry);
        auditVec(inspectData, 45u, previous.exit);
        auditVec(inspectData, 48u, geometry.position);
        auditVec(inspectData, 51u, geometry.previousPosition);
    }
    if (length(prevEye-eye)>0.00001 && !validateWedgePrevious"""),
])

edit(world / "world_primary.rgen.slang", [
    ("    seed = pcg(seed);", """    bool inspect = wedgeAuditPixel(dispatchIndex, dimensions);
    DevicePtr<float> data = inspect ? wedgeAudit(dispatchIndex, dimensions) : DevicePtr<float>(0);
    if (inspect) {
        for (uint i = 0u; i < 80u; ++i) data[i] = 0.0;
    }
    seed = pcg(seed);"""),
    ("    writeGuides(pix, dir, jndc, size, rayConeSpread);",
     """    writeGuides(pix, dir, jndc, size, rayConeSpread);
    if (inspect && data[0] != 0.0) {
        data[1] = float(gv_psrReason); data[2] = gv_wedgeApplied ? 1.0 : 0.0;
        auditVec(data, 4u, gv_spec.camRel);
        auditVec(data, 7u, gv_spec.biasNormal);
        auditVec(data, 10u, dir);
        float2 mv = gMotion[pix];
        data[35] = mv.x; data[36] = mv.y; data[37] = gDepth[pix];
    }"""),
])

edit(world / "world.rgen.slang", [
    ("    int indirectDepth = 0;", """    uint2 auditSize = DispatchRaysDimensions().xy;
    bool inspect = seg.bounce == 1 && sampleIndex == max(worldPush.spp, 1u)
        && wedgeAuditPixel(pix, auditSize);
    DevicePtr<float> data = inspect ? wedgeAudit(pix, auditSize) : DevicePtr<float>(0);
    if (inspect) inspect = data[0] > 0.0;
    int indirectDepth = 0;"""),
    ("        if (bounce == 0) firstPerson = (payload.flags & PAYLOAD_FIRST_PERSON) != 0u;",
     """        if (bounce == 0) firstPerson = (payload.flags & PAYLOAD_FIRST_PERSON) != 0u;
        if (inspect && bounce == 1) {
            auditVec(data, 54u, ro + rd * max(payload.hitT, 0.0) - worldPush.camOffset);
            auditVec(data, 57u, float3(payload.normal));
            auditVec(data, 60u, rd);
            data[63] = payload.hitT < 0.0 ? -1.0 : float(payloadMaterial()) +
                (payloadDielectricEntering() ? 16.0 : 0.0);
            data[67] = 0.0;
            auditVec(data, 71u, ro - worldPush.camOffset);
            data[75] = medium.current.ior;
            data[77] = float(secondaryMask);
            data[78] = payload.hitT;
        }
        if (inspect && bounce == 2) {
            auditVec(data, 64u, payload.hitT < 0.0 ? rd : ro + rd * payload.hitT - worldPush.camOffset);
            data[67] = payload.hitT < 0.0 ? 2.0 : 1.0;
            auditVec(data, 68u, rd);
        }"""),
    ("            bool chooseReflection = rndf(seed) < F;", """            bool chooseReflection = rndf(seed) < F;
            if (inspect && bounce == 1) {
                data[74] = F;
                data[76] = dot(transmittedDir, transmittedDir) <= 0.0 ? 2.0 : chooseReflection ? 1.0 : 0.0;
            }"""),
])

if extended:
    for name in ("world_core.slang", "world_primary.rgen.slang"):
        path = world/name
        path.write_text(path.read_text("utf-8").replace("184, 132", "248, 132")
                        .replace("* 80u;", f"* {lanes}u;").replace("i < 80u", f"i < {lanes}u"), "utf-8")
    edit(world/"world_core.slang", [
        ("(worldPush.flags & (1u << 24u)) != 0u", "(uint(worldPush.fogFeatures.w) & (1u << 18u)) != 0u"),
    ])
    guide = world/"guides.slang"
    gate = "bool alignWedge = directGlass && crossing == 0u"
    guide.write_text("public static float experimentalWedgeDepth = -1.0;\n" + guide.read_text("utf-8"), "utf-8")
    edit(guide, [
        (gate, "bool alignWedge = (uint(worldPush.fogFeatures.w) & (1u << 16u)) != 0u && directGlass && crossing == 0u"),
        ("                    if (alignWedge) direction = queued;",
         """                    if (alignWedge) {
                        direction = queued;
                        if (inspect) {
                            auditVec(inspectData, 13u, ro + queued * payload.hitT - worldPush.camOffset);
                            auditVec(inspectData, 22u, queued);
                        }
                    }"""),
        ("                    nextDirection=outgoing;", """                    nextDirection=outgoing;
                    if (inspect) {
                        auditVec(inspectData, 16u, rounded);
                        auditVec(inspectData, 29u, normalize(outgoing));
                    }"""),
        ("""            n0,n1,ior,endpoint,sky,coneWidth,coneSpread)) return PSR_WEDGE_VISIBILITY;
    return PSR_APPLIED;""", """            n0,n1,ior,endpoint,sky,coneWidth,coneSpread)) return PSR_WEDGE_VISIBILITY;
    if (!sky && (uint(worldPush.fogFeatures.w) & (1u << 17u)) != 0u) {
        float3 tangent = normalize(cross(float3(0,1,0),incoming));
        float3 left, right;
        WedgePath scratch;
        if (wedgeInverse(eye-tangent*0.005,endpoint,incoming,p0,n0,p1,n1,ior,left,scratch)
                && wedgeInverse(eye+tangent*0.005,endpoint,incoming,p0,n0,p1,n1,ior,right,scratch)) {
            float slope = dot(left-right,tangent) * 100.0;
            float proxy = length(geometry.position-eye);
            if (isfinite(slope) && slope > 0.0 && slope*proxy > 0.5 && slope*proxy < 2.0) {
                float4 clip = mul(worldPush.curViewProj,float4(eye+incoming/slope,1.0));
                if (clip.w>0.0 && all(isfinite(clip))) experimentalWedgeDepth = clip.z/clip.w;
            }
        }
    }
    return PSR_APPLIED;"""),
    ])
    edit(world/"world_primary.rgen.slang", [
        ("    writeGuides(pix, dir, jndc, size, rayConeSpread);", """    writeGuides(pix, dir, jndc, size, rayConeSpread);
    if (gv_wedgeApplied && experimentalWedgeDepth > 0.0) gDepth[pix]=experimentalWedgeDepth;
    if (inspect && data[0] != 0.0) {
        data[80] = gv_tirApplied ? 1.0 : 0.0;
        data[81] = gv_transmittedMirrorApplied ? 1.0 : 0.0;
        data[82] = gDisocclusionMask[pix];
        float2 smv = gSpecMotion[pix];
        data[83] = smv.x; data[84] = smv.y;
        auditVec(data, 85u, gSpecAlbedo[pix].xyz);
        auditVec(data, 88u, gNormal[pix].xyz);
        data[91] = gNormal[pix].w;
        auditVec(data, 92u, gAlbedo[pix].xyz);
        data[95] = experimentalWedgeDepth;
        auditVec(data, 101u, gv_hitCamRel);
    }""".replace("gv_hitCamRel",
        "(gv_virtualProjection.valid ? gv_virtualProjection.position : gv_physicalProjection.position)"
        if split_projection else "gv_hitCamRel")),
    ])
    edit(world/"world.rgen.slang", [
        ("        if (inspect && bounce == 2) {", """        if (inspect && bounce == 3) {
            auditVec(data, 96u, payload.hitT < 0.0 ? rd : ro + rd * payload.hitT - worldPush.camOffset);
            data[99] = payload.hitT < 0.0 ? -1.0 : float(payloadMaterial());
            data[100] = payload.hitT;
        }
        if (inspect && bounce == 2) {"""),
    ])

if mapped:
    edit(world/"world.rchit.slang", [
        ("        payload.normal = half3(opticalNormal);", """        payload.normal = half3(opticalNormal);
        // Keep this diagnostic in the isolated build. Only the primary entry
        // ray originates on the camera's near plane in this fixed fixture.
        uint2 size = DispatchRaysDimensions().xy;
        uint2 pixel = DispatchRaysIndex().xy;
        uint2 area = min(size,uint2(248,132));
        uint2 start = (size-area)/2u;
        float3 fromEye = WorldRayOrigin()-worldPush.camOffset;
        if ((uint(worldPush.fogFeatures.w)&(1u<<18u))!=0u && entering
                && dot(fromEye,fromEye)<0.04 && all(pixel>=start) && all(pixel<start+area)) {
            uint2 local = pixel-start;
            DevicePtr<float> data = DevicePtr<float>(pc.pathQueueAddr+uint64_t(size.x*size.y)*96u)
                    +(local.y*area.x+local.x)*112u;
            data[104]=glassGeometricNormal.x; data[105]=glassGeometricNormal.y; data[106]=glassGeometricNormal.z;
            data[107]=uv.x; data[108]=uv.y; data[109]=blockLod;
            data[110]=dot(glassGeometricNormal, n);
            data[111]=float(materialHeader.features & MATERIAL_FEATURE_NORMAL);
        }""".replace("*112u", f"*{lanes}u")),
    ])

if mapped_exit:
    # These bits only tag the input payload in the diagnostic shaders. The
    # existing closest-hit packing replaces them before returning the hit.
    edit(world/"trace.slang", [
        ("public Payload makeRadiancePayload(uint flags, uint rayCone) {",
         "public static uint mappedExitTag = 0u;\n\npublic Payload makeRadiancePayload(uint flags, uint rayCone) {"),
        ("    p.flags = flags;", "    p.flags = flags | mappedExitTag;"),
    ])
    edit(world/"guides.slang", [
        (trace_anchor, """        if (directGlass && crossing == 0u && (uint(worldPush.fogFeatures.w)&(1u<<16u))!=0u) {
            direction = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(direction))));
        }
        if (directGlass && crossing == 1u && (uint(worldPush.fogFeatures.w)&(1u<<19u))!=0u) traceMin = 0.0;
        mappedExitTag = inspect && directGlass && crossing == 0u ? 0x40000000u : 0u;
""" + trace_anchor + "\n        mappedExitTag = 0u;"),
        ("                inspectData[3] = payload.hitT < 0.0 ? 2.0 : 1.0;", """                inspectData[3] = payload.hitT < 0.0 ? 2.0 : 1.0;
                inspectData[155]=payload.hitT;
                inspectData[156]=payload.hitT<0.0 ? -1.0 : float(payloadMaterial());
                inspectData[159]=traceMin;"""),
        ("        float3 geometricNormal = normalize(payload.normal);", """        float3 geometricNormal = normalize(payload.normal);
        if (directGlass && crossing == 0u && !isWater && !entering) {
            float3 raw = float3(payload.normal);
            if ((uint(worldPush.fogFeatures.w)&(1u<<17u))!=0u) {
                geometricNormal = normalize(float3(roundWedgeNormalComponent(raw.x),
                        roundWedgeNormalComponent(raw.y), roundWedgeNormalComponent(raw.z)));
            }
            if (inspect) auditVec(inspectData,152u,geometricNormal);
        }"""),
    ])
    edit(world/"world.rgen.slang", [
        ("    for (int bounce = seg.bounce; bounce <= maxBounces; bounce++) {",
         """    for (int bounce = seg.bounce; bounce <= maxBounces; bounce++) {
        mappedExitTag = inspect && bounce == 1 ? 0x80000000u : 0u;"""),
        ("        if (opticalRecord != PATH_NO_NEXT && bounce == seg.bounce) {",
         """        mappedExitTag = 0u;
        if (opticalRecord != PATH_NO_NEXT && bounce == seg.bounce) {"""),
        ("        if (inspect && bounce == 2) {", """        if (inspect && bounce == 2) {
            data[157]=payload.hitT;
            data[158]=payload.hitT<0.0 ? -1.0 : float(payloadMaterial());"""),
    ])
    edit(world/"world.rchit.slang", [
        ("Surface evaluateMaterial(MaterialHeader header,", """static float2 mappedPageUv;
static float mappedLod;
static float2 mappedTexel;

Surface evaluateMaterial(MaterialHeader header,"""),
        ("        float4 normalAo = samplePageNormalAo(page, pageUv, materialLod);",
         """        float4 normalAo = samplePageNormalAo(page, pageUv, materialLod);
        mappedPageUv = pageUv;
        mappedLod = materialLod;
        mappedTexel = normalAo.xy;"""),
        ("        payload.hitT = RayTCurrent();\n        payload.motionPrev = half3(0.0h, 0.0h, 0.0h);\n        payload.f0 = half3(glassSurface.f0);",
         """        uint exitTag = payload.flags & 0xc0000000u;
        if (exitTag != 0u && !entering && (materialHeader.features&MATERIAL_FEATURE_NORMAL)!=0u
                && (uint(worldPush.fogFeatures.w)&(1u<<18u))!=0u
                && all(pixel>=start) && all(pixel<start+area)) {
            uint2 local = pixel-start;
            DevicePtr<float> data = DevicePtr<float>(pc.pathQueueAddr+uint64_t(size.x*size.y)*96u)
                    +(local.y*area.x+local.x)*160u;
            uint lane = exitTag == 0x40000000u ? 112u : 132u;
            data[lane]=1.0;
            data[lane+1]=uv.x; data[lane+2]=uv.y;
            data[lane+3]=mappedPageUv.x; data[lane+4]=mappedPageUv.y;
            data[lane+5]=blockLod; data[lane+6]=mappedLod;
            float2 cone=unpackHalf2(rayCone);
            data[lane+7]=cone.x; data[lane+8]=cone.y;
            data[lane+9]=mappedTexel.x; data[lane+10]=mappedTexel.y;
            data[lane+11]=n.x; data[lane+12]=n.y; data[lane+13]=n.z;
            data[lane+14]=glassGeometricNormal.x; data[lane+15]=glassGeometricNormal.y; data[lane+16]=glassGeometricNormal.z;
            data[lane+17]=float(pid);
            data[lane+18]=dot(n,vdir);
            data[lane+19]=dot(glassGeometricNormal,vdir);
        }
        payload.hitT = RayTCurrent();
        payload.motionPrev = half3(0.0h, 0.0h, 0.0h);
        payload.f0 = half3(glassSurface.f0);""".replace("*160u", f"*{lanes}u")),
    ])

if mapped_hemi:
    from mapped_hemi_probe import instrument
    instrument(world, edit, mapped_reflect)
if mapped_reflect:
    # This diagnostic bit selects origin correction here, not the earlier TMin probe.
    edit(world/"guides.slang", [("        if (directGlass && crossing == 1u && (uint(worldPush.fogFeatures.w)&(1u<<19u))!=0u) traceMin = 0.0;\n", "")])
if options.mapped_motion:
    edit(world/"world.rgen.slang", [
        ("                bool useFaceBias = corrected && (uint(worldPush.fogFeatures.w)&(1u<<23u))!=0u;",
         "                bool useFaceBias = false;"),
    ])

if options.accept:
    from mapped_accept_probe import instrument
    instrument(world, edit)
    edit(world/"guides.slang", [
        ("public static float experimentalWedgeDepth = -1.0;",
         "public static float experimentalWedgeDepth = -1.0;\npublic static bool mappedFiniteHistory = false;"),
        ("        if (material == MATERIAL_OPAQUE || material == MATERIAL_PARTICLE) {", """        if (material == MATERIAL_OPAQUE || material == MATERIAL_PARTICLE) {
            mappedFiniteHistory = directGlass && crossing == 1u && material == MATERIAL_OPAQUE
                    && mediumIsAir(medium.current);"""),
    ])
    edit(world/"world_primary.rgen.slang", [
        ("    writeGuides(pix, dir, jndc, size, rayConeSpread);", """    writeGuides(pix, dir, jndc, size, rayConeSpread);
    if (mappedFiniteHistory && (uint(worldPush.fogFeatures.w)&(1u<<23u))!=0u) {
        float3 entry = gv_spec.camRel;
        gMotion[pix] = reflectionGuideMotion(worldPush.curViewProj,worldPush.prevViewProj,
                float4(entry,1.0),float4(entry+worldPush.camDelta-gv_spec.motionPrev,1.0),size);
        if (inspect) data[177]=1.0;
    }"""),
    ])

if two_pane:
    from two_pane_probe import instrument
    instrument(world, edit, split_projection)
    if options.two_pane_facets:
        from two_pane_facets_probe import instrument_facets
        instrument_facets(world, edit)
    if options.two_pane_guide:
        from two_pane_guide_probe import instrument_guide
        instrument_guide(world, edit)
if options.projection:
    from projection_probe import instrument_projection
    instrument_projection(world,edit,split_projection)

shader_files = {}
for name, stage, ser in (
    ("world_near_psr_primary", "world_primary.rgen.slang", False),
    ("world_near_psr", "world.rgen.slang", False),
    ("world_near_psr_ser", "world.rgen.slang", True),
):
    out = runroot / (name + ".rgen.spv")
    args = ["-DCAUSTICA_NEAR_ONLY=1", "-DCAUSTICA_PSR=1"]
    if ser:
        args += ["-DCAUSTICA_ENABLE_EXT_SER", "-capability", "spvShaderInvocationReorderEXT"]
    subprocess.run([str(sdk / "slangc.exe"), str(world / stage), "-target", "spirv", "-profile", "spirv_1_5",
                    "-matrix-layout-column-major", "-warnings-as-errors", "all", "-warnings-disable", "41012",
                    *args, "-g", "-o", str(out)], check=True)
    subprocess.run([str(sdk / "spirv-val.exe"), "--target-env", "vulkan1.2", str(out)], check=True)
    shader_files["caustica/rt/" + out.name] = out.read_bytes()

stages = ["world.rchit"] if mapped or two_pane else []
if options.two_pane_facets or options.two_pane_guide:
    stages += ["world.rahit", "world.rmiss", "shadow.rmiss", "world_guide.rmiss"]
for stage in stages:
    out = runroot/(stage+".spv")
    subprocess.run([str(sdk/"slangc.exe"), str(world/(stage+".slang")), "-target", "spirv",
                    "-profile", "spirv_1_5", "-matrix-layout-column-major", "-warnings-as-errors", "all",
                    "-warnings-disable", "41012", "-g", "-o", str(out)], check=True)
    subprocess.run([str(sdk/"spirv-val.exe"), "--target-env", "vulkan1.2", str(out)], check=True)
    shader_files["caustica/rt/" + out.name] = out.read_bytes()

rtcomposite = "src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java"
edit(runroot / "RtComposite.java", [
    ("    private int psrOptionsLastFrame;", "    private int psrOptionsLastFrame;\n    private RtTirAudit.Frame wedgeAuditFrame;"),
    ("        continuationQueue = ctx.createBuffer(continuationBytes,",
     "        continuationBytes += RtTirAudit.storageBytes(renderW, renderH);\n        continuationQueue = ctx.createBuffer(continuationBytes,"),
    ("            boolean psrRequested = guideInputs.psrVariant();", "            boolean psrRequested = true;"),
    ("        boolean psrRequested = guideInputs.psrVariant();\n        var maskSupport", "        boolean psrRequested = true;\n        var maskSupport"),
    ("            int flags = 0;","""            int flags = 0;
            String auditArm = RtTirAudit.arm();""" + ("" if extended else "\n            if (auditArm != null) flags |= 1 << 24;")),
    ("            WorldPushData framePush = new WorldPushData(",
     """            int replayPhase = RtTirAudit.ownerMode();
            if (replayPhase >= 0 && (rrPath || auditArm != null)) {
                jitterX = (float)(((replayPhase * 17) % 31) + 0.5) / 31.0f - 0.5f;
                jitterY = (float)(((replayPhase * 11) % 29) + 0.5) / 29.0f - 0.5f;
            }
            int sampleFrame = replayPhase < 0 ? (int)frameCounter : replayPhase;
            WorldPushData framePush = new WorldPushData("""),
    ("                            (float) (camZ - terrain.blockZ)),\n                    (int) frameCounter,",
     "                            (float) (camZ - terrain.blockZ)),\n                    sampleFrame,"),
    ("                    (int) frameCounter, debugView).write(pushConstants);",
     "                    sampleFrame, debugView).write(pushConstants);"),
    ("            hdrWrittenThisFrame = displayHasHdr;", """            hdrWrittenThisFrame = displayHasHdr;
            if (auditArm != null) {
                wedgeAuditFrame = RtTirAudit.record(ctx, cmd, stack, continuationQueue, output, rrOutput, displayImage,
                        auditArm, frameCounter, jitterX, jitterY, mvCamDeltaX, mvCamDeltaY, mvCamDeltaZ,
                        terrain.blockX, terrain.blockY, terrain.blockZ, camX, camY, camZ,
                        mvCurProjView, mvPushMatrix, sampleFrame);
            }"""),
    ("        encoder.execute(cmd); // deferred into the frame's submission — correct for per-frame work",
     """        encoder.execute(cmd); // deferred into the frame's submission — correct for per-frame work
        if (wedgeAuditFrame != null) {
            RtTirAudit.submitted(ctx, graphicsUse, wedgeAuditFrame);
            wedgeAuditFrame = null;
        }"""),
], repo / rtcomposite)
# Warmup and actual trace select the same diagnostic PSR variant; flags still come from P2.2.
r = runroot / "RtComposite.java"
r.write_text(r.read_text("utf-8").replace("guideInputs.psrVariant());", "true);"), "utf-8")
if extended:
    mode_mask = "((3 << 16) | (31 << 19))" if mapped_reflect else "((3 << 16) | (3 << 20))" if mapped_hemi else "((3 << 16) | (1 << 19))" if mapped_exit else "(3 << 16)"
    if options.two_pane_guide:
        mode_mask = "(3 << 19)"
    edit(r, [("int replayPhase = RtTirAudit.ownerMode();",
              "int replayPhase = RtTirAudit.ownerMode();\n"
              "            int diagnostics = auditArm == null ? 0 : 1 << 18;\n"
              f"            if (replayPhase >= 0) {{ diagnostics |= replayPhase & {mode_mask}; replayPhase &= 65535; }}"),
             ("? 1.0f : 0.0f, psrOptions),", "? 1.0f : 0.0f, psrOptions | diagnostics),")])
if options.mapped_history:
    edit(r, [("            int sampleFrame = replayPhase < 0 ? (int)frameCounter : replayPhase;",
              """            if (replayPhase >= 256) {
                int grid = replayPhase & 15;
                jitterX = ((grid & 3) + 0.5f) / 4.0f - 0.5f;
                jitterY = ((grid >> 2) + 0.5f) / 4.0f - 0.5f;
            }
            int sampleFrame = replayPhase < 0 ? (int)frameCounter : replayPhase;""")])
edit(runroot / "RtTirAudit.java", [
    ("WIDTH=320, HEIGHT=320, RECORD=128", f"WIDTH=248, HEIGHT=132, RECORD={lanes*4}" if extended else "WIDTH=184, HEIGHT=132, RECORD=320"),
    ("volatile int ownerMode;", "volatile int ownerMode = -1;"),
    ("int w=noisy.width,h=noisy.height,cw=Math.min(w,WIDTH),ch=Math.min(h,HEIGHT);",
     "boolean reference=arm.startsWith(\"reference-\");\n        int w=noisy.width,h=noisy.height,cw=Math.min(w,reference?"
     + ("460" if extended else "340") + ":WIDTH),ch=Math.min(h,reference?250:HEIGHT);"),
    ("long guideBytes=pixels*RECORD;", "long guideBytes=reference ? 0 : pixels*RECORD;"),
    ("        vkCmdCopyBuffer(cmd,queue.handle,buffer.handle,values);",
     "        if (!reference) vkCmdCopyBuffer(cmd,queue.handle,buffer.handle,values);"),
    ("int bx,int by,int bz,double camX,double camY,double camZ)",
     "int bx,int by,int bz,double camX,double camY,double camZ,\n            org.joml.Matrix4fc cur, org.joml.Matrix4fc prev, int phase)"),
    ('+camY+","+camZ+"]}";',
     '+camY+","+camZ+"],\\"phase\\":"+phase+",\\"cur\\":"+java.util.Arrays.toString(cur.get(new float[16]))\n'
     '                +",\\"prev\\":"+java.util.Arrays.toString(prev.get(new float[16]))+"}";'),
], template/"RtTirAudit.java")
if options.projection_images:
    from projection_probe import instrument_images
    instrument_images(runroot,edit,options.projection_before_rr,options.projection_sync,options.projection_feature)
if options.projection_physical:
    from projection_probe import instrument_physical_summary
    instrument_physical_summary(runroot,edit)
extra_java_sources = [repo/"src/main/java/dev/comfyfluffy/caustica/rt"/name
                      for name in ("RtContext.java","pipeline/RtPipeline.java")]
if options.projection_fixed_time:
    fixed_clock = runroot/"RtDlssRr.java"
    clock_edits = [
        ("            float frameMs = lastFrameNanos == 0 ? 16.6f\n"
         "                    : Math.clamp((now - lastFrameNanos) / 1_000_000.0f, 0.1f, 200.0f);",
         "            float frameMs = 16.6f;"),
    ]
    if options.projection_sync:
        clock_edits.extend([
            ("    private boolean resetHistory;", """    private boolean resetHistory;
    public boolean auditLastReset;
    public boolean auditLastMaskSubmitted;
    public long auditEvaluationCount;"""),
            ("            return Evaluation.completed(maskSubmitted);",
             """            auditLastReset=resetThisFrame;
            auditLastMaskSubmitted=maskSubmitted;
            auditEvaluationCount++;
            return Evaluation.completed(maskSubmitted);"""),
        ])
    if options.projection_feature:
        clock_edits.extend([
            ("    public long auditEvaluationCount;", """    public long auditEvaluationCount;
    public boolean auditRecreateOnReset;
    public boolean auditWaitOnReset;
    public boolean auditWaited;
    public boolean auditLastEvaluationFresh;
    private long auditGeneration;
    private long auditEvaluatedGeneration;"""),
            ("                    || isNull(feature)) {",
             "                    || isNull(feature) || (auditRecreateOnReset && resetHistory)) {"),
            ("            ensureInitialized(device);\n            int quality = quality();",
             """            ensureInitialized(device);
            auditWaited = auditWaitOnReset && resetHistory && !isNull(feature);
            if (auditWaited) waitForFeatureIdle(device);
            int quality = quality();"""),
            ("""            RtContext ctx = RtContext.currentOrNull();
            if (ctx != null && ctx.device() == device) {
                ctx.waitIdle();
            } else {
                VK10.vkDeviceWaitIdle(device.vkDevice());
            }
        }
        releaseFeatureAfterIdle();
    }""", """            waitForFeatureIdle(device);
        }
        releaseFeatureAfterIdle();
    }

    private static void waitForFeatureIdle(VulkanDevice device) {
        RtContext ctx = RtContext.currentOrNull();
        if (ctx != null && ctx.device() == device) {
            ctx.waitIdle();
        } else {
            VK10.vkDeviceWaitIdle(device.vkDevice());
        }
    }"""),
            ("                resetHistory = true; // a fresh feature has no temporal history",
             """                auditGeneration++;
                resetHistory = true; // a fresh feature has no temporal history"""),
            ("            auditEvaluationCount++;",
             """            auditLastEvaluationFresh = auditGeneration != auditEvaluatedGeneration;
            auditEvaluatedGeneration = auditGeneration;
            auditEvaluationCount++;"""),
        ])
    edit(fixed_clock,clock_edits,repo/"src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtDlssRr.java")
    extra_java_sources.append(fixed_clock)
_, libs = version_files(NEW)
with zipfile.ZipFile(fabric_api(NEW)) as api:
    renderer = next(name for name in api.namelist() if "/fabric-renderer-api-v1-" in name and name.endswith(".jar"))
    api_jar = runroot/Path(renderer).name
    api_jar.write_bytes(api.read(renderer))
classes = runroot/"rt-classes"
classes.mkdir(exist_ok=True)
jargs = runroot/"javac.args"
arg_file(jargs, ["-proc:none", "-encoding", "UTF-8", "-classpath",
                ";".join(p.as_posix() for p in [*libs, base]), "-d", classes,
                runroot/"RtComposite.java", runroot/"RtTirAudit.java", *extra_java_sources])
subprocess.run([str(JAVA/"javac.exe"), "@"+str(jargs)], check=True)
patch = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob("*.class")}
patch.update(shader_files)
package = ("wedge-probe-two-pane-guide.jar" if options.two_pane_guide else "wedge-probe-two-pane-facets.jar" if options.two_pane_facets else "wedge-probe-two-pane.jar" if two_pane else "wedge-probe-accept.jar" if options.accept else "wedge-probe-mapped-motion.jar" if options.mapped_motion else "wedge-probe-mapped-reflect.jar" if mapped_reflect else "wedge-probe-mapped-hemi.jar" if mapped_hemi else "wedge-probe-mapped-exit.jar" if mapped_exit
           else "wedge-probe-mapped.jar" if mapped else "wedge-probe-mixed.jar" if options.mixed else "wedge-probe.jar")
with zipfile.ZipFile(base) as old, zipfile.ZipFile(runroot/package, "w", zipfile.ZIP_DEFLATED) as new:
    for entry in old.infolist():
        new.writestr(entry, patch.pop(entry.filename, None) or old.read(entry.filename))
    for name, content in patch.items():
        new.writestr(name, content)
print("Verified isolated wedge overlay:", runroot, flush=True)
