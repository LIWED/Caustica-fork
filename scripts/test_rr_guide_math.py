"""Compile and execute the actual reflection-guide Slang math on the CPU."""
import ctypes
import os
from pathlib import Path
import shutil
import subprocess

root = Path(__file__).resolve().parents[1]
sdk = os.environ.get("VULKAN_SDK")
slangc = str(Path(sdk) / "Bin" / "slangc.exe") if sdk else shutil.which("slangc")
cxx = shutil.which("g++")
if not slangc or not cxx:
    raise SystemExit("VULKAN_SDK/slangc and g++ are required")
out = root / "build" / "rr-guide-tests"
out.mkdir(parents=True, exist_ok=True)
cpp = out / "rr-guide.cpp"
lib = out / ("rr-guide.dll" if os.name == "nt" else "rr-guide.so")
cpp.unlink(missing_ok=True)
lib.unlink(missing_ok=True)
subprocess.run([slangc, str(root / "src/test/slang/rr_guide_math_test.slang"),
                "-I", str(root / "shaders/world"), "-target", "cpp", "-o", str(cpp)], check=True)
flags = ["-static-libgcc", "-static-libstdc++"] if os.name == "nt" else ["-fPIC"]
subprocess.run([cxx, "-std=c++17", "-O2", "-shared", *flags, str(cpp), "-o", str(lib)], check=True)

class Float2(ctypes.Structure):
    _fields_ = [("x", ctypes.c_float), ("y", ctypes.c_float)]

class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]

class Globals(ctypes.Structure):
    _fields_ = [("data", ctypes.POINTER(Float2)), ("count", ctypes.c_size_t)]

# Independently calculated from x/z, y/z and previous-minus-current pixel scale.
cases = [
    ("static mirror", (0, 0)),
    ("camera translation", (500 / 6, 0)),
    ("reflected object displacement", (-50, 0)),
    ("moving mirror", (500 * (1 / 5 - 1 / 6), 0)),
    ("static sky", (0, 0)),
    ("sky translation invariant", (0, 0)),
    ("camera rotation", (-100, 80)),
    ("behind camera", (0, 0)),
    ("RG16F overflow", (0, 0)),
    ("previous water normal", (500, 0)),
    ("PSR virtual depth and reflected normal", (6, -1)),
    ("PSR previous virtual position", (0.4, 5)),
    ("PSR pure metal vs mixed metal", (1, 0)),
    ("PSR rough mirror and nonopaque rejection", (0, 0)),
    ("PSR emissive and first person rejection", (0, 0)),
    ("PSR non-delta endpoint accepted vs delta chain", (1, 6)),
    ("PSR emissive and nonopaque endpoint reasons", (7, 5)),
    ("PSR projection valid vs behind camera", (1, 0)),
    ("PSR overflow and underwater rejection", (0, 0)),
    ("PSR SSS and invalid normal reasons", (7, 8)),
    ("PSR applied color green", (0, 1)),
    ("PSR invalid projection color red", (1, 0)),
    ("first interface reversed-Z with subpixel jitter", (0.02, 0)),
    ("first interface camera and object displacement", (40, -20)),
    ("first interface sky translation and zero depth", (0, 0)),
    ("first interface sky rotation", (100, 0)),
    ("first interface preserves depth with invalid history", (1, 0)),
    ("first interface rejects invalid current projection", (0, 0)),
    ("first interface rejects unrepresentable FG motion", (1, 0)),
]
values = (Float2 * len(cases))(*[Float2(float("nan"), float("nan")) for _ in cases])
globals_ = Globals(values, len(cases))
entry = ctypes.CDLL(str(lib)).rrGuideTests
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry.restype = None
entry(ctypes.byref(Dispatch((0, 0, 0), (len(cases), 1, 1))), None, ctypes.byref(globals_))
for (name, expected), actual in zip(cases, values):
    assert abs(actual.x - expected[0]) < 0.001 and abs(actual.y - expected[1]) < 0.001, (name, actual.x, actual.y, expected)
    print(f"{name}: ({actual.x:.5f}, {actual.y:.5f})")
guides = (root / "shaders/world/guides.slang").read_text(encoding="utf-8")
assert "traceCameraContinuationGuide(CULL_SECONDARY,\n            probeOrigin," in guides
assert "traceGuide(CULL_SECONDARY, probeOrigin, 0.0, specDir, 10000.0," in guides
assert "dbg = glassRejectColor(gv_psrReason);" in guides
assert "(probeOrigin - worldPush.camOffset) + specDir * payload.hitT" in guides
assert "return reflectionHitMotion(worldPush.curViewProj, worldPush.prevViewProj," in guides
assert "return reflectionSkyMotion(worldPush.curViewProj, worldPush.prevViewProj," in guides
assert "unfoldMirrorGuide(" not in guides[guides.index("public float2 resolveSpecularGuides("):guides.index("public void setTransmissionGuide(")]
assert "appendPsrTirPlane(tirChain,tirLocal,tirNormal);" in guides
assert "unfoldPsrChain(tirChain,hit,float3(payload.motionPrev),float3(payload.normal))" in guides
actual = (root / "shaders/world/psr_actual.slang").read_text(encoding="utf-8")
assert "isDeltaAlpha(payloadRoughness()), payloadEmission(), payloadSss()," in actual
assert "rayDirection * payload.hitT" in actual
assert "gNormal[pix] = float4(geometry.normal, rough);" in actual
assert "gMotion[pix] = mv;" in actual and "gSpecMotion[pix] = mv;" in actual
assert actual.index("!psrProjectionValid(") < actual.index("gDepth[pix] = cur.z / cur.w;")
assert "if (payload.hitT < 0.0) return writeActualPsrSky(pix, size, chain, rayDirection);" in actual
assert "gDepth[pix] = 0.0;" in actual
indirect = (root / "shaders/world/world.rgen.slang").read_text(encoding="utf-8")
assert "int startBounce = int(packed.pathFlags & 15u);" in indirect
assert "&& startBounce == 0;" in indirect
assert "if (psrPrefix) pathState |= LOOP_PSR_PREFIX;" in indirect
assert "bool capturePsr = psrPrefix && sampleIndex == 0u;" in indirect
assert "psrContinue = psrContinue && ps == 1.0;" in indirect
assert "if (!psrContinue) pathState &= ~LOOP_PSR_PREFIX;" in indirect
assert indirect.index("deferSpecRr = deferSpecRr || psrContinue;") < indirect.index("if (bounce >= rrStart && !deferSpecRr)")
assert "int2 psrPix = int2(startPix);" in indirect
assert "writeActualPsrGuides(psrPix, psrSize, psrChain, ro, rd)" in indirect
assert "writeFgMirrorMotion(psrPix, int2(psrSize), fgReflectionMotion)" in indirect
direct = (root / "shaders/world/world_direct.comp.slang").read_text(encoding="utf-8")
assert direct.index("bool mirrorEarly = isDeltaAlpha(clamp(rmEarly.x, 0.0, 1.0)) && clamp(rmEarly.y, 0.0, 1.0) >= 1.0;") < direct.index("primaryHits[pixelIndex] = packBounce1Handoff")
assert indirect.index("writeActualPsrGuides(") < indirect.index("float segmentDistance =")
primary = (root / "shaders/world/world_primary.rgen.slang").read_text(encoding="utf-8")
assert "psrMirrorEligible(material == MATERIAL_OPAQUE, exactSpecular," in primary
assert "gv_psrProbeOrigin = hitPos + n * SURF_BIAS;" in primary
composite = (root / "src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java").read_text(encoding="utf-8")
assert "if (mirrorPsr != mirrorPsrLastFrame || psrOptions != psrOptionsLastFrame)" in composite
assert "psrOptionsLastFrame = psrOptions;" in composite
# RtOpticalGuideStatusTest covers the bit layout and eligibility matrix.
assert "flags |= guidePlan.flags();" in composite
assert "int psrOptions = guidePlan.options();" in composite
assert "guidePlan.mask() ? gDisocclusionMask : null" in composite
assert "uint(bounce) < psrMirrorLimit()" in indirect
assert "bool curIsAir = traceMediumIsAir(curWater, unpackHalf2(mediumIors).x, curExtBits);" in indirect
assert "&& payloadMaterial() == MATERIAL_DIELECTRIC && curIsAir" in indirect
assert indirect.index("Payload original = payload;") < indirect.index("reason = resolvePsrGlass(") < indirect.index("payload = original;")
assert "(uint(worldPush.fogFeatures.w) & 64u)!=0u" in primary
assert "directGlassGeometryEx(worldPush.curViewProj,worldPush.prevViewProj,worldPush.camDelta," in guides
assert "setVirtualTransmissionGuide(geometry.position,geometry.previousPosition," in guides
assert "float opticalW=sky ? 0.0 : 1.0;" in guides
closest = (root / "shaders/world/world.rchit.slang").read_text(encoding="utf-8")
glass_hit = closest[closest.index("if (materialHeader.model == MATERIAL_DIELECTRIC) {"):]
assert glass_hit.index("float3 glassGeometricNormal = n;") < glass_hit.index("n = glassSurface.normal;")
assert "float3 opticalNormal = flatGlassOptics ? glassGeometricNormal : n;" in glass_hit
assert "payload.normal = half3(opticalNormal);" in glass_hit
assert "PSR_GLASS_NORMAL" in guides and "PSR_GLASS_PROJECTION" in guides
assert "&& psrActualPrimaryReason(false,true,1u)==PSR_APPLIED)" in guides
assert guides.index("Payload original=payload;") < guides.index("uint reason=resolveTransmittedMirrorGuide(") < guides.index("payload=original;")
assert "gSpecMotion[pix] = (gv_transmittedMirrorApplied || gv_tirApplied) ? motion : specMotion;" in guides
assert "worldPush.maxBounces-(crossing+1u)" in guides
assert guides.index("Payload savedTirPayload=payload;") < guides.index("uint reason=resolveSingleTirGuide(") < guides.index("payload=savedTirPayload;")
assert "length(prevEye-curEye)>0.00001 && !validateTirPrevious" in guides
assert "length(current.bounce-tirLocal)>0.02" in guides
assert "PSR_TIR_PREVIOUS_VISIBILITY=33u" in guides
assert "wedgeInverse(prevEye,endpoint,incoming" in guides
assert "validateWedgePrevious(prevEye,prevIncoming,previous," in guides
assert guides.count("payload=savedWedgePayload;")==2
assert "worldPipeline.setExtraStorageImage(7, gDisocclusionMask.view);" in composite
assert "gDisocclusionMask[pix] = glassDisocclusionMask(uint(worldPush.fogFeatures.w),gv_psrReason);" in guides
assert '[[vk::binding(11, 0)]] [format("r8")]' in (root / "shaders/world/world_core.slang").read_text(encoding="utf-8")
pipeline = (root / "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtPipeline.java").read_text(encoding="utf-8")
assert "SKY_ATLAS_BINDING = 10;" in pipeline and "DISOCCLUSION_BINDING = 11;" in pipeline
assert "slot == GUIDE_COUNT - 1 ? DISOCCLUSION_BINDING" in pipeline
ngx = (root / "native/ngx_shim/ngx_shim.cpp").read_text(encoding="utf-8")
assert "eval.pInDisocclusionMask = &disocclusionMask;" in ngx and "eval.pInSpecularHitDistance = nullptr;" in ngx
assert 'lookup.find("ngxshim_dlssd_disocclusion_mask_v1").isPresent()' in (root / "src/main/java/dev/comfyfluffy/caustica/ngx/NgxLibrary.java").read_text(encoding="utf-8")
assert guides.count("if (glassEdgePhysicalFallback(uint(worldPush.fogFeatures.w),reason)) return;")==3
assert "debugView == 8 || debugView == 9" in composite
display = (root / "shaders/display/display.comp").read_text(encoding="utf-8")
display_pipeline = (root / "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtDisplayPipeline.java").read_text(encoding="utf-8")
assert "private static final int PUSH_BYTES = 72;" in display_pipeline
assert "PUSH_BLOOM_MIX = 64;" in display_pipeline and "PUSH_BLOOM_BICUBIC = 68;" in display_pipeline
assert "private static final int PUSH_RAW_DIAGNOSTIC = 60;" in display_pipeline
assert display.index("if (pc.rawDiagnostic != 0)") < display.index("float exposure = max(imageLoad(exposureImage")
print(f"{len(cases)} production Slang reflection cases and integration checks passed")
