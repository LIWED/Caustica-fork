"""CPU regression of actual Pass B PSR writes, with mocked GPU bindings.

The production guide and reflectance functions are compiled with image writes
redirected to captured values and counters in the optical solvers. Hit payloads
are mocked.
"""
import ctypes
import os
from pathlib import Path
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
WORLD = ROOT / "shaders/world"
OUT = ROOT / "build/psr-actual-tests"
OUT.mkdir(parents=True, exist_ok=True)


def function(source, signature):
    start = source.index(signature)
    end = source.index("{", start) + 1
    depth = 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]


actual = (WORLD / "psr_actual.slang").read_text(encoding="utf-8")
actual = re.sub(r"^import (?!rr_guide_math;).+;\n", "", actual, flags=re.M)
slab = function(actual, "public bool psrGlassSlabShiftEx(")
actual = actual.replace(slab, slab.replace("{", "{\n    slabCalls++;", 1))
glass = re.sub(r"^import .+;\n", "", (WORLD / "psr_glass.slang").read_text(encoding="utf-8"), flags=re.M)
guides = (WORLD / "guides.slang").read_text(encoding="utf-8")
common = (WORLD / "world_common.slang").read_text(encoding="utf-8")
direct = "\n".join(function(guides, "public bool " + name + "(") for name in
                   ("directGlassGeometryEx", "directGlassGeometry",
                    "directGlassExitValidEx", "directGlassExitValid"))
direct += "\n" + function(guides, "public struct TransmittedMirrorGuide") + ";\n"
direct += function(guides, "public uint resolveTransmittedMirrorGuide(")
direct += "\n" + "\n".join(re.search(r"public static const uint " + name + r"\s*=\s*[^;]+;", guides).group()
                          for name in ("PSR_TIR_UNRESOLVED", "PSR_TIR_NONPARALLEL",
                                       "PSR_TIR_CURRENT_PATH", "PSR_TIR_PREVIOUS_PATH",
                                       "PSR_TIR_CURRENT_SOLVE", "PSR_TIR_PREVIOUS_SOLVE",
                                       "PSR_TIR_CLIP", "PSR_WEDGE_PREVIOUS_SOLVE",
                                       "PSR_TIR_PREVIOUS_VISIBILITY"))
direct += "\n" + function(guides, "public struct TirPlanePath") + ";\n"
plane = function(guides, "public bool tirPlanePath(")
direct += "\n" + plane.replace("{", "{\n    planeCalls++;", 1)
direct += "\n" + "\n".join(re.search(r"public static const uint " + name + r"\s*=\s*[^;]+;", guides).group()
                          for name in ("PSR_WEDGE_SOLVE", "PSR_WEDGE_VISIBILITY"))
direct += "\n".join(function(guides, "public bool " + name + "(") for name in
                   ("wedgeInterfaceMatch", "validateWedgePrevious"))
direct += "\n" + function(guides, "public uint resolveWedgeGeometry(")
direct += "\n" + function(guides, "public bool validateTirPrevious(")
direct += "\n" + function(guides, "public uint resolveSingleTirGuide(")
direct += "\n" + function(guides, "public bool glassEdgePhysicalFallback(")
direct += "\n" + function(guides, "public float glassDisocclusionMask(")
direct += "\n" + function(guides, "public bool keepCurrentTirGuide(")
fg_mirror = (WORLD / "fg_mirror_motion.slang").read_text(encoding="utf-8")
direct += "\n" + function(fg_mirror, "public uint fgMirrorPlaneKey(")
fg_coverage = "\n".join(function(fg_mirror, signature) for signature in
                        ("public bool fgMirrorPlaneAt(", "public bool fgGlassPlaneAt(",
                         "public bool fgGlassBehindMirrorAt(", "public bool fgGlassBehindMirrorInterior(",
                         "public void writeFgGlassMotionWithDepth(",
                         "public void writeFgMirrorMotionWithDepth(", "public void writeFgMirrorMotion("))
# Substitute only the GPU resource access. Keep the production bounds and footprint decisions.
fg_coverage = fg_coverage.replace("ConstPtr<PackedPrimaryHit> hits, ", "")
fg_coverage = fg_coverage.replace("    ConstPtr<PackedPrimaryHit> hits = ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr);\n", "")
fg_coverage = fg_coverage.replace("fgMirrorPlaneAt(hits, ", "fgMirrorPlaneAt(")
fg_coverage = fg_coverage.replace("fgGlassPlaneAt(hits, ", "fgGlassPlaneAt(")
fg_coverage = fg_coverage.replace("fgGlassBehindMirrorAt(hits, ", "fgGlassBehindMirrorAt(")
fg_coverage = fg_coverage.replace("    PackedPrimaryHit h = hits[pixel.y * size.x + pixel.x];\n    return h.surf1.w == glassPlane && h.surf1.y == behindMirrorPlane;",
                                  "    return testGlassPlaneKeys[pixel.y * size.x + pixel.x] == glassPlane && testBehindMirrorKeys[pixel.y * size.x + pixel.x] == behindMirrorPlane;")
fg_coverage = fg_coverage.replace("hits[pixel.y * size.x + pixel.x].surf1.z", "testMirrorPlaneKeys[pixel.y * size.x + pixel.x]")
fg_coverage = fg_coverage.replace("hits[pixel.y * size.x + pixel.x].surf1.w", "testGlassPlaneKeys[pixel.y * size.x + pixel.x]")
fg_coverage = fg_coverage.replace("gFirstInterfaceMotion[pixel]", "testPhysicalMotion").replace("gFgMotion[pixel]", "testFgMotion")
fg_coverage = fg_coverage.replace("gFirstInterfaceDepth[pixel]", "testFgDepth").replace("gDepth[pixel]", "testDepth")
direct += "\nstatic float testFgDepth, testDepth;\nstatic uint testMirrorPlaneKeys[256];\nstatic uint testGlassPlaneKeys[256];\nstatic uint testBehindMirrorKeys[256];\nstatic float2 testPhysicalMotion;\nstatic float2 testFgMotion;\n" + fg_coverage
direct += "\n" + "\n".join(function(common, signature) for signature in (
    "public float2 octEncode(", "public float3 octDecode(",
    "public uint packUnorm16x2(", "public float2 unpackUnorm16x2("))
images = ("gDepth", "gNormal", "gMotion", "gAlbedo", "gSpecAlbedo", "gSpecMotion", "outImage")
for name in images:
    actual = actual.replace(name + "[pix]", name)
core = (WORLD / "world_core.slang").read_text(encoding="utf-8")
math = (WORLD / "math.slang").read_text(encoding="utf-8")
delta = re.search(r"public static const float MIRROR_ALPHA_MAX\s*=\s*[^;]+;", core).group()
sky_constants = "\n".join(re.search(r"public static const float3 " + name + r"\s*=\s*[^;]+;", core).group()
                         for name in ("SKY_DIFF_ALBEDO", "SKY_SPEC_ALBEDO"))
stub = """
struct TestPayload { float hitT; float3 normal; float3 motionPrev; float3 albedo; float3 f0; uint flags; };
struct TestPush { float3 camOffset; float3 camDelta; float4x4 curViewProj; float4x4 prevViewProj; float4 fogFeatures; uint64_t primaryHitAddr; };
struct TestPc { uint debugView; };
static TestPayload payload;
static TestPush worldPush;
static TestPc pc = {};
static uint material;
static float metal, roughness, emission, sss;
static const uint MATERIAL_OPAQUE = 0u;
static const uint MATERIAL_DIELECTRIC = 1u;
static const uint MATERIAL_WATER = 2u;
static const uint PAYLOAD_FIRST_PERSON = 1u << 25u;
static const uint PAYLOAD_DIELECTRIC_OUTSIDE_WATER = 1u << 16u;
static const uint CULL_SECONDARY = 1u;
static const uint CULL_PRIMARY = 2u;
static const float RAY_TMIN = 0.001;
static const float RAY_CONE_MIN_WIDTH = 1e-5;
static const float INSET_TRANSMIT_BIAS = 1e-4;
static const float SURF_BIAS = 0.005;
static const float VOLUME_TINT_REFERENCE_DISTANCE = 1.0;
static uint mockScenario, mockProbeCount;
static uint slabCalls, planeCalls;
static bool mockEntering;
static float mockIor, mockTransmission;
static float3 mockP0,mockN0,mockP1,mockN1,mockEndpoint;
static float3 mockBounce,mockBounceNormal;
static float gDepth;
static float4 gNormal, gAlbedo, gSpecAlbedo;
static float4 outImage = float4(0.0);
static float2 gMotion, gSpecMotion;
uint payloadMaterial(){return material;}
float payloadMetalness(){return metal;}
float payloadRoughness(){return roughness;}
float payloadEmission(){return emission;}
float payloadSss(){return sss;}
bool payloadDielectricEntering(){return mockEntering;}
float payloadIor(){return mockIor;}
float payloadTransmission(){return mockTransmission;}

// Emulate only hit payloads (not Vulkan traversal) for the production probe.
void traceGuide(uint mask,float3 ro,float tmin,float3 rd,float tmax,float width,float spread) {
    mockProbeCount++;
    payload.motionPrev=float3(0); payload.flags=0;
    if (mockScenario>=70) {
        if (mockScenario==70) {
            // Mirror->Glass 2-bounce orthogonal corner TIR:
            // Probe 1: TOP TIR plane (mockBounce, (0,-1,0))
            // Probe 2: LEFT TIR plane (mockP0, (1,0,0))
            // Probe 3: Parallel back exit plane (mockP1, (0,0,1))
            // Probe 4: Opaque grass endpoint
            if (mockProbeCount==1) {
                payload.hitT=dot(mockBounce+worldPush.camOffset-ro,mockBounceNormal)/dot(rd,mockBounceNormal);
                payload.normal=mockBounceNormal; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.52;
            } else if (mockProbeCount==2) {
                payload.hitT=dot(mockP0+worldPush.camOffset-ro,mockN0)/dot(rd,mockN0);
                payload.normal=mockN0; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.52;
            } else if (mockProbeCount==3) {
                payload.hitT=dot(mockP1+worldPush.camOffset-ro,mockN1)/dot(rd,mockN1);
                payload.normal=mockN1; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.52;
            } else {
                payload.hitT=3.0; payload.normal=-rd;
                payload.albedo=float3(0.4,0.7,0.2); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==71) {
            // Direct Glass 2-bounce corner TIR inside resolveSingleTirGuide (already past TIR #1):
            // Probe 1: 2nd TIR plane (mockP0, mockN0)
            // Probe 2: Parallel exit plane (mockP1, mockN1)
            // Probe 3: Opaque grass endpoint
            if (mockProbeCount==1) {
                payload.hitT=dot(mockP0+worldPush.camOffset-ro,mockN0)/dot(rd,mockN0);
                payload.normal=mockN0; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.52;
            } else if (mockProbeCount==2) {
                payload.hitT=dot(mockP1+worldPush.camOffset-ro,mockN1)/dot(rd,mockN1);
                payload.normal=mockN1; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.52;
            } else {
                payload.hitT=2.5; payload.normal=-rd;
                payload.albedo=float3(0.4,0.7,0.2); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==72 || mockScenario==73) {
            // Grazing mirror->glass (76 deg, F~0.28):
            // 72: clear glass -> Probe 1 exit (z=2), Probe 2 opaque wall -> Transmission PSR
            // 73: tinted glass (transLum < F) -> Probe 1 exit (z=2), Probe 2 reflected wall -> Reflection PSR
            if (mockProbeCount==1) {
                payload.hitT=dot(mockP1+worldPush.camOffset-ro,mockN1)/dot(rd,mockN1);
                payload.normal=mockN1; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.52;
            } else {
                payload.hitT=3.0; payload.normal=-rd;
                payload.albedo=float3(0.5,0.4,0.3); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==74) {
            // Mirror->Glass embedded opaque floor directly inside glass (culled exit face, 0 TIR)
            payload.hitT=0.6; payload.normal=float3(0,0,1);
            payload.albedo=float3(0.5,0.5,0.5); payload.f0=float3(0.04);
            material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            return;
        }
        if (mockScenario==75) {
            // Mirror->Glass embedded opaque floor after 1 internal TIR
            if (mockProbeCount==1) {
                payload.hitT=dot(mockBounce+worldPush.camOffset-ro,mockBounceNormal)/dot(rd,mockBounceNormal);
                payload.normal=mockBounceNormal; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.52;
            } else {
                payload.hitT=0.5; payload.normal=float3(0,1,0);
                payload.albedo=float3(0.5,0.5,0.5); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==76) {
            // Long glass wall (thickness = 8.0 > 4.0)
            if (mockProbeCount==1) {
                payload.hitT=8.0; payload.normal=float3(0,0,1);
                material=MATERIAL_DIELECTRIC; mockEntering=false; mockIor=1.52;
            } else {
                payload.hitT=2.0; payload.normal=float3(0,0,1);
                payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
    }
    if (mockScenario>=60) {
        // 60: Mirror -> Glass TIR (finite), 61: Mirror -> Glass TIR (sky)
        // 62: Mirror -> Glass Wedge (finite)
        // 63: Glass1 -> Mirror -> Glass2 Parallel Slab (finite)
        // 64: Glass1 -> Mirror -> Glass2 TIR (finite)
        if (mockScenario==65) {
            // Mirror1 -> Glass1 -> Mirror2 -> Glass2 -> Opaque (resolvePsrGlass)
            // Probe 1: inside Glass1 -> exit Glass1 (normal (0,0,1), dist 1)
            // Probe 2: behind Glass1 -> Mirror2 (normal (0,0,1), dist 2, metal=1, rough=0)
            // Probe 3: reflected from Mirror2 (+Z) -> Glass2 entry (normal (0,0,-1), dist 1)
            // Probe 4: inside Glass2 -> exit Glass2 (normal (0,0,-1), dist 1)
            // Probe 5: behind Glass2 -> Opaque wall (normal (0,0,-1), dist 2)
            if (mockProbeCount==1) {
                payload.hitT=1.0; payload.normal=float3(0,0,1);
                material=MATERIAL_DIELECTRIC; mockEntering=false; mockIor=1.5;
            } else if (mockProbeCount==2) {
                payload.hitT=2.0; payload.normal=float3(0,0,1);
                payload.f0=float3(0.8); payload.albedo=float3(0.8);
                material=MATERIAL_OPAQUE; metal=1; roughness=0; emission=0; sss=0;
            } else if (mockProbeCount==3) {
                payload.hitT=1.0; payload.normal=float3(0,0,-1);
                payload.albedo=float3(1.0); material=MATERIAL_DIELECTRIC;
                mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            } else if (mockProbeCount==4) {
                payload.hitT=1.0; payload.normal=float3(0,0,-1);
                material=MATERIAL_DIELECTRIC; mockEntering=false; mockIor=1.5;
            } else {
                payload.hitT=2.0; payload.normal=float3(0,0,-1);
                payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==66) {
            // Glass1 -> Glass2 -> Glass3 -> Opaque (allowStartGlass=true)
            // Initial hit is Glass2 entry (z=4, normal (0,0,-1)).
            // Probe 1: Glass2 exit (dist 1)
            // Probe 2: Glass3 entry (dist 1)
            // Probe 3: Glass3 exit (dist 1)
            // Probe 4: Opaque wall (dist 2)
            if (mockProbeCount==1 || mockProbeCount==3) {
                payload.hitT=1.0; payload.normal=float3(0,0,-1);
                material=MATERIAL_DIELECTRIC; mockEntering=false; mockIor=1.5;
            } else if (mockProbeCount==2) {
                payload.hitT=1.0; payload.normal=float3(0,0,-1);
                payload.albedo=float3(1.0); material=MATERIAL_DIELECTRIC;
                mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            } else {
                payload.hitT=2.0; payload.normal=float3(0,0,-1);
                payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==67) {
            // Glass1 -> Glass2 -> Mirror1 -> Glass3 -> Opaque (allowStartGlass=true)
            // Initial hit is Glass2 entry (z=4, normal (0,0,-1)).
            // Probe 1: Glass2 exit (dist 1) -> z=5
            // Probe 2: Mirror1 (dist 2, normal (0,0,-1)) -> z=7
            // Probe 3: reflected (-Z) -> Glass3 entry (dist 1, normal (0,0,1)) -> z=6
            // Probe 4: Glass3 exit (dist 1, normal (0,0,1)) -> z=5
            // Probe 5: Opaque wall (dist 2, normal (0,0,1)) -> z=3
            if (mockProbeCount==1) {
                payload.hitT=1.0; payload.normal=float3(0,0,-1);
                material=MATERIAL_DIELECTRIC; mockEntering=false; mockIor=1.5;
            } else if (mockProbeCount==2) {
                payload.hitT=2.0; payload.normal=float3(0,0,-1);
                payload.f0=float3(0.8); payload.albedo=float3(0.8);
                material=MATERIAL_OPAQUE; metal=1; roughness=0; emission=0; sss=0;
            } else if (mockProbeCount==3) {
                payload.hitT=1.0; payload.normal=float3(0,0,1);
                payload.albedo=float3(1.0); material=MATERIAL_DIELECTRIC;
                mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            } else if (mockProbeCount==4) {
                payload.hitT=1.0; payload.normal=float3(0,0,1);
                material=MATERIAL_DIELECTRIC; mockEntering=false; mockIor=1.5;
            } else {
                payload.hitT=2.0; payload.normal=float3(0,0,1);
                payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==60 || mockScenario==61) {
            if (mockProbeCount==1) {
                // Inside glass hit TIR side plane (mockBounce, mockBounceNormal)
                payload.hitT=dot(mockBounce+worldPush.camOffset-ro,mockBounceNormal)/dot(rd,mockBounceNormal);
                payload.normal=mockBounceNormal; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.5;
            } else if (mockProbeCount==2) {
                // After TIR reflection, hit real exit plane (mockP1, mockN1)
                payload.hitT=dot(mockP1+worldPush.camOffset-ro,mockN1)/dot(rd,mockN1);
                payload.normal=mockN1; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.5;
            } else {
                payload.hitT=mockScenario==61 ? -1.0 : 2.0;
                payload.normal=-rd;
                payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==62) {
            if (mockProbeCount==1) {
                payload.hitT=dot(mockP1+worldPush.camOffset-ro,mockN1)/dot(rd,mockN1);
                payload.normal=mockN1; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.5;
            } else {
                payload.hitT=2.0; payload.normal=-rd;
                payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==63) {
            // Probe 1: reflected from mirror -> hits Glass2 entry (facing +Z, at z=camOffset.z+2)
            // Probe 2: inside Glass2 -> exits Glass2 back (at z=camOffset.z+1)
            // Probe 3: behind Glass2 -> hits opaque wall 2m behind
            if (mockProbeCount==1) {
                payload.hitT=2.0; payload.normal=float3(0,0,1);
                payload.albedo=float3(1.0); material=MATERIAL_DIELECTRIC;
                mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            } else if (mockProbeCount==2) {
                payload.hitT=1.0; payload.normal=float3(0,0,1);
                material=MATERIAL_DIELECTRIC; mockEntering=false; mockIor=1.5;
            } else {
                payload.hitT=2.0; payload.normal=float3(0,0,1);
                payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
        if (mockScenario==64) {
            // Probe 1: reflected from mirror -> hits Glass2 entry (mockP0, mockN0)
            // Probe 2: inside Glass2 -> hits TIR side (mockBounce, mockBounceNormal)
            // Probe 3: after TIR -> hits exit face (mockP1, mockN1)
            // Probe 4: behind Glass2 -> opaque wall 2m away
            if (mockProbeCount==1) {
                payload.hitT=dot(mockP0+worldPush.camOffset-ro,mockN0)/dot(rd,mockN0);
                payload.normal=mockN0; payload.albedo=float3(1.0);
                material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            } else if (mockProbeCount==2) {
                payload.hitT=dot(mockBounce+worldPush.camOffset-ro,mockBounceNormal)/dot(rd,mockBounceNormal);
                payload.normal=mockBounceNormal; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.5;
            } else if (mockProbeCount==3) {
                payload.hitT=dot(mockP1+worldPush.camOffset-ro,mockN1)/dot(rd,mockN1);
                payload.normal=mockN1; material=MATERIAL_DIELECTRIC;
                mockEntering=false; mockIor=1.5;
            } else {
                payload.hitT=2.0; payload.normal=-rd;
                payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
                material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            }
            return;
        }
    }
    if (mockScenario>=50) {
        if (mockProbeCount==1) {
            payload.hitT=(worldPush.camOffset.z+4.0-ro.z)/rd.z;
            payload.normal=mockN1; material=MATERIAL_DIELECTRIC;
            mockEntering=false; mockIor=1.5;
        } else if (mockProbeCount==2) {
            payload.hitT=2.0; payload.normal=float3(0,0,-1);
            payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
            material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
            mockEndpoint=ro-worldPush.camOffset+rd*payload.hitT;
            if (mockScenario==52) payload.motionPrev=float3(0.1,0,0);
            if (mockScenario==53) payload.motionPrev=float3(0.00005,0,0);
            if (mockScenario==54) payload.hitT=-1.0;
        } else {
            // Re-intersect the fixed physical planes, not the current hit points.
            float3 p=mockProbeCount==3 ? mockP0 : mockProbeCount==4 ? mockBounce :
                    mockProbeCount==5 ? mockP1 : mockEndpoint;
            float3 n=mockProbeCount==3 ? mockN0 : mockProbeCount==4 ? mockBounceNormal :
                    mockProbeCount==5 ? mockN1 : float3(0,0,-1);
            payload.hitT=dot(p+worldPush.camOffset-ro,n)/dot(rd,n);
            payload.normal=n; material=mockProbeCount<=5 ? MATERIAL_DIELECTRIC : MATERIAL_OPAQUE;
            mockEntering=mockProbeCount==3; mockIor=1.5;
            if (mockScenario==51 && mockProbeCount==4) payload.hitT=-1.0;
        }
        return;
    }
    if (mockScenario>=40 || mockScenario==39) {
        float3 p=mockProbeCount==1 ? mockP0 : mockProbeCount==2 ? mockBounce :
                mockProbeCount==3 ? mockP1 : mockEndpoint;
        float3 n=mockProbeCount==1 ? mockN0 : mockProbeCount==2 ? mockBounceNormal :
                mockProbeCount==3 ? mockN1 : float3(0,0,-1);
        payload.hitT=dot(p+worldPush.camOffset-ro,n)/dot(rd,n);
        payload.normal=n;
        material=mockProbeCount<=3 ? MATERIAL_DIELECTRIC : MATERIAL_OPAQUE;
        mockEntering=mockProbeCount==1; mockIor=1.5;
        if (mockScenario>=41 && mockScenario<=44 && mockProbeCount==mockScenario-40) payload.hitT*=0.5;
        if (mockScenario==45 && mockProbeCount==4) payload.hitT=-1;
        if (mockScenario==46 && mockProbeCount==2) payload.motionPrev=float3(0.1,0,0);
        if (mockScenario==39 && mockProbeCount==2
                && (mask!=CULL_PRIMARY || tmin!=RAY_TMIN)) payload.hitT=-1.0;
        if (mockScenario>=47 && mockProbeCount==2) {
            float3 inside=normalize(refract(normalize(mockP0),mockN0,1.0/mockIor));
            float3 queued=octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(inside))));
            if (payload.hitT<tmin || payload.hitT>tmax || mask!=CULL_SECONDARY
                    || length(rd-queued)>0.000005
                    || length(ro-(mockP0+worldPush.camOffset-mockN0*INSET_TRANSMIT_BIAS))>0.000005)
                payload.hitT=-1.0;
            if (mockScenario==48) material=MATERIAL_OPAQUE;
            if (mockScenario==49) mockEntering=true;
        }
        return;
    }
    if (mockScenario>=30) {
        float3 p=mockProbeCount==1 ? mockP0 : mockProbeCount==2 ? mockP1 : mockEndpoint;
        float3 n=mockProbeCount==1 ? mockN0 : mockProbeCount==2 ? mockN1 : float3(0,0,-1);
        payload.hitT=dot(p+worldPush.camOffset-ro,n)/dot(rd,n);
        payload.normal=n;
        material=mockProbeCount<=2 ? MATERIAL_DIELECTRIC : MATERIAL_OPAQUE;
        mockEntering=mockProbeCount==1; mockIor=1.5;
        if ((mockScenario==31 && mockProbeCount==1)
                || (mockScenario==32 && mockProbeCount==2)
                || (mockScenario==33 && mockProbeCount==3)) payload.hitT*=0.5;
        if (mockScenario==34 && mockProbeCount==3) payload.hitT=-1;
        return;
    }
    if (mockScenario>=20) {
        if (mockProbeCount==1) {
            payload.hitT=(worldPush.camOffset.z+4.0-ro.z)/rd.z;
            payload.normal=mockScenario==22 ? float3(1,0,0) : float3(0,0,-1);
            material=MATERIAL_DIELECTRIC;
            mockEntering=mockScenario==23;
            mockIor=1.5;
        } else {
            payload.hitT=mockScenario==21 ? -1.0 : 2.0;
            payload.normal=float3(0,0,-1);
            payload.albedo=float3(0.5,0.25,0.1);
            payload.f0=float3(0.04);
            material=mockScenario==26 ? MATERIAL_DIELECTRIC : MATERIAL_OPAQUE;
            metal=0; roughness=0.5; emission=0; sss=0;
        }
        return;
    }
    if (mockScenario>=10) {
        payload.hitT=1.0; payload.normal=-rd;
        payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
        material=MATERIAL_OPAQUE; metal=0; roughness=0.5; emission=0; sss=0;
        if (mockScenario==11) payload.hitT=-1.0;
        if (mockScenario==12) material=MATERIAL_DIELECTRIC;
        if ((mockScenario==13 || mockScenario==14) && mockProbeCount==1) {
            metal=1; roughness=0; payload.f0=float3(0.8);
        }
        if (mockScenario==15) payload.motionPrev=float3(0.5,0,0);
        if (mockScenario==16) payload.flags=PAYLOAD_FIRST_PERSON;
        return;
    }
    if(mockProbeCount==1 && mockScenario!=7) {
        payload.hitT=0.9999;
        material=MATERIAL_DIELECTRIC;
        mockEntering=mockScenario==2;
        payload.normal=mockScenario==1 ? float3(1,0,0) : float3(0,0,1);
        if(mockScenario==3) payload.hitT=-1;
        if(mockScenario==8) mockIor=1.7;
    } else {
        payload.hitT=mockScenario==4 ? -1.0 : 1.9999;
        payload.normal=float3(0,0,1);
        payload.albedo=float3(0.5,0.25,0.1);
        payload.f0=float3(0.04);
        material=MATERIAL_OPAQUE;
        roughness=mockScenario==5 ? 0.0 : 0.5;
        metal=0; emission=0; sss=0;
    }
}
"""
tests = """
RWStructuredBuffer<float2> data;
bool untouched() {
    return gDepth == -7 && all(gNormal == float4(-7)) && all(gAlbedo == float4(-7))
        && all(gSpecAlbedo == float4(-7)) && all(gMotion == float2(-7))
        && all(gSpecMotion == float2(-7));
}
[shader("compute")]
[numthreads(1,1,1)]
void psrActualTests(uint3 id : SV_DispatchThreadID) {
    float4x4 vp = float4x4(1,0,0,0, 0,1,0,0, 0,0,0,1, 0,0,1,0);
    worldPush.curViewProj=vp; worldPush.prevViewProj=vp;
    worldPush.camOffset=float3(100,0,20); worldPush.camDelta=float3(0);
    worldPush.fogFeatures=float4(0,0,0,4);
    material=MATERIAL_OPAQUE; metal=1; roughness=0; emission=0; sss=0;
    payload.hitT=4; payload.normal=float3(0,0,-1); payload.motionPrev=float3(0);
    payload.albedo=float3(0.8); payload.f0=float3(0.8);
    PsrActualMirror mirror=captureActualMirror(float3(100,0,24),float3(0,0,1));
    uint primary=psrActualPrimaryReason(false,true,4);
    if(id.x==9) { data[id.x]=float2(primary, mirror.weight.x); return; }
    if(id.x==10) { roughness=0.1; data[id.x]=float2(psrActualPrimaryReason(false,true,4),psrActualPrimaryReason(true,true,4)); return; }
    if(id.x==11) { data[id.x]=float2(psrActualPrimaryReason(true,true,4),psrActualPrimaryReason(false,true,0)); return; }
    metal=0; roughness=0.5;
    payload.hitT=1.995; payload.normal=float3(0,0,1);
    payload.albedo=float3(0.5,0.25,0.1); payload.f0=float3(0.04);
    gDepth=-7; gNormal=float4(-7); gAlbedo=float4(-7); gSpecAlbedo=float4(-7);
    gMotion=float2(-7); gSpecMotion=float2(-7);
    if(id.x==1) { worldPush.camDelta=float3(1,0,0); payload.motionPrev=float3(0.6,0,0); }
    if(id.x==2) { metal=1; roughness=0.1; }
    if(id.x==3) payload.hitT=-1;
    if(id.x==4) material=8;
    if(id.x==5) roughness=0;
    if(id.x==6) emission=1;
    if(id.x==7 || id.x==12 || id.x==13 || id.x==14 || id.x==15 || id.x==16) sss=0.5;
    if(id.x==8) worldPush.camDelta=float3(0,0,-20);
    if(id.x==12) emission=1;
    if(id.x==13) material=8;
    if(id.x==14) roughness=0;
    if(id.x==15) { worldPush.camDelta=float3(1,0,0); payload.motionPrev=float3(0.6,0,0); }
    if(id.x==16) sss=-0.1;
    if(id.x==17) { data[id.x]=float2(float(actualPsrApplied(PSR_APPLIED_THIN_SSS)),float(actualPsrApplied(PSR_ENDPOINT_EMISSION_SSS))); return; }
    if(id.x==18) { pc.debugView=8; data[id.x]=float2(actualPsrDebugColor(int2(0),PSR_APPLIED_THIN_SSS).x,actualPsrDebugColor(int2(0),PSR_ENDPOINT_EMISSION_SSS).x); return; }
    if(id.x==19) { pc.debugView=9; data[id.x]=actualPsrDebugColor(int2(0),PSR_APPLIED_THIN_SSS).xy; return; }
    // Exercise the production miss dispatch, not only the direction math.
    if(id.x>=20 && id.x<=25) payload.hitT=-1;
    if(id.x==20) {
        worldPush.camDelta=float3(10000,500,-800);
        worldPush.prevViewProj=float4x4(1,0,0,100, 0,1,0,-30, 0,0,0,1, 0,0,1,900);
        mirror.motion=float3(200,30,10);
        mirror.position+=float3(50,20,30);
    }
    if(id.x==21) worldPush.prevViewProj=float4x4(1,0,0.2,0, 0,1,-0.1,0, 0,0,0,1, 0,0,1,0);
    if(id.x==22) worldPush.prevViewProj=float4x4(1,0,0,0, 0,1,0,0, 0,0,0,1, 0,0,-1,0);
    if(id.x==23) worldPush.prevViewProj=float4x4(1,0,0.2,0, 0,1,0,0, 0,0,0,1, 0,0,0.000001,0);
    if(id.x==24) mirror.normal=float3(0);
    if(id.x==25) payload.albedo=float3(1000,200,300);
    if(id.x==26) { pc.debugView=8; data[id.x]=float2(actualPsrDebugColor(int2(0),PSR_APPLIED_SKY).x,float(actualPsrApplied(PSR_APPLIED_SKY))); return; }
    if(id.x==27) { pc.debugView=9; data[id.x]=actualPsrDebugColor(int2(0),PSR_APPLIED_SKY).xy; return; }
    PsrMirrorChain chain=emptyPsrChain();
    appendPsrMirror(chain,mirror);
    if(id.x>=205) {
        // 205: Mirror -> Glass single-bounce TIR (finite)
        // 206: Mirror -> Glass single-bounce TIR (sky)
        // 207: Mirror -> Glass 90-degree wedge (finite)
        // 208: Glass1 -> Mirror -> Glass2 parallel slab (finite)
        // 209: Glass1 -> Mirror -> Glass2 single-bounce TIR (finite)
        worldPush.fogFeatures.w = 4u | 32u | 256u | 512u | 1024u;
        if(id.x==205 || id.x==206) {
            // Camera at (0,0,0) looks along vDir=normalize(0.5,0,1) at mirror z=4 (normal (0,0,-1)).
            // Mirror reflects ray to rd=normalize(0.5,0,-1) starting at mirror hit (2,0,4).
            // Glass block entry at z=3 (normal (0,0,1)), TIR off side x=3 (normal (-1,0,0)), exit at z=2 (normal (0,0,1)).
            float3 rdRefl=normalize(float3(0.5,0,-1));
            float3 mHit=float3(2,0,4);
            float3 entryLocal=mHit+rdRefl*(1.0/(-rdRefl.z)); // z=3
            float3 inside=normalize(refract(rdRefl,float3(0,0,1),1.0/1.5));
            mockBounce=entryLocal+inside*0.5;
            mockBounceNormal=float3(-1,0,0);
            mockP1=float3(0,0,2); mockN1=float3(0,0,1);
            mockScenario=id.x==205 ? 60 : 61; mockProbeCount=0;
            payload.hitT=length(entryLocal-mHit); payload.normal=float3(0,0,1);
            payload.albedo=float3(1.0); payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            uint r=resolvePsrGlass(int2(0),float2(1000,800),chain,mHit+worldPush.camOffset,
                    rdRefl,0.01,0.001,4u);
            bool ok=mockProbeCount==3 && all(abs(gMotion)<1e-4)
                    && (id.x==206 ? (gDepth==0.0 && gAlbedo.x>0.1) : (gDepth>0.0 && gDepth<1.0 && gAlbedo.x>0.1));
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==207) {
            // Mirror at z=4 reflects camera ray vDir=normalize(0.2,0.1,1) to rdRefl=normalize(0.2,0.1,-1).
            float3 vDir=normalize(float3(0.2,0.1,1));
            float3 mHit=vDir*(4.0/vDir.z);
            float3 rdRefl=normalize(float3(0.2,0.1,-1));
            float3 entryLocal=mHit+rdRefl*(1.0/(-rdRefl.z)); // z=3
            float3 n0=float3(0,0,1);
            float3 n1=normalize(float3(0.3,0,1));
            float3 inside=normalize(refract(rdRefl,n0,1.0/1.5));
            mockP1=entryLocal+inside*0.8; mockN1=n1;
            mockScenario=62; mockProbeCount=0;
            payload.hitT=length(entryLocal-mHit); payload.normal=n0;
            payload.albedo=float3(1.0); payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            uint r=resolvePsrGlass(int2(0),float2(1000,800),chain,mHit+worldPush.camOffset,
                    rdRefl,0.01,0.001,4u);
            bool ok=mockProbeCount==2 && gDepth>0.0 && gDepth<1.0 && gAlbedo.x>0.1 && all(abs(gMotion)<0.02);
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==208) {
            // Glass1 parallel slab at z=3..4 (axis (0,0,1), thick 1, ior 1.5),
            // Mirror at z=6 (normal (0,0,-1)), Glass2 parallel slab at z=4..3 (normal (0,0,1)), opaque wall 2m behind.
            mockScenario=63; mockProbeCount=0;
            payload.hitT=1.0; payload.normal=float3(0,0,-1); payload.motionPrev=float3(0);
            payload.flags=0; payload.f0=float3(0.8); material=MATERIAL_OPAQUE;
            metal=1; roughness=0; emission=0; sss=0;
            TransmittedMirrorGuide res;
            uint r=resolveTransmittedMirrorGuide(float3(0,0,3),float3(0,0,1),1.0,1.5,
                    float3(0.5),float3(100,0,25),float3(0,0,1),0.01,0.001,5u,float2(1000,800),res);
            // Total unfolded z: 6 (mirror) + 2 (to glass2) + 1 (glass2) + 2 (to wall) = 11.005, minus 2*(1/3) = 10.338
            bool ok=mockProbeCount==3 && !res.sky && res.diffuse.x>0.1
                    && abs(res.geometry.position.z - (11.005 - 2.0/3.0)) < 0.02;
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==210) {
            // Mirror1 (z=4) -> Glass1 (z=3..2) -> Mirror2 (z=0) -> Glass2 (z=1..2) -> Opaque (z=4)
            mockScenario=65; mockProbeCount=0;
            payload.hitT=1.0; payload.normal=float3(0,0,1);
            payload.albedo=float3(1.0); payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            uint r=resolvePsrGlass(int2(0),float2(1000,800),chain,float3(100,0,24),
                    float3(0,0,-1),0.01,0.001,8u);
            // Total unfolded z: 4 + 1 + 1 + 2 + 1 + 1 + 2 = 12 (approx), minus 2*(1/3) = 11.333 -> depth ~ 1/11.333
            bool ok=mockProbeCount==5 && gDepth>0.07 && gDepth<0.10 && gAlbedo.x>0.1 && all(abs(gMotion)<1e-4);
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==211) {
            // Glass1 (z=2..3) -> Glass2 (z=4..5) -> Glass3 (z=6..7) -> Opaque (z=9)
            mockScenario=66; mockProbeCount=0;
            payload.hitT=1.0; payload.normal=float3(0,0,-1);
            payload.albedo=float3(1.0); payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            TransmittedMirrorGuide res;
            uint r=resolveTransmittedMirrorGuide(float3(0,0,2),float3(0,0,1),1.0,1.5,
                    float3(0.5),float3(100,0,23),float3(0,0,1),0.01,0.001,8u,float2(1000,800),res,true);
            // Total z = 9, minus 3*(1/3) = 8.0!
            bool ok=mockProbeCount==4 && !res.sky && res.diffuse.x>0.1
                    && abs(res.geometry.position.z - 8.0) < 0.02;
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==212) {
            // Glass1 (z=2..3) -> Glass2 (z=4..5) -> Mirror1 (z=7) -> Glass3 (z=6..5) -> Opaque (z=3)
            mockScenario=67; mockProbeCount=0;
            payload.hitT=1.0; payload.normal=float3(0,0,-1);
            payload.albedo=float3(1.0); payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.5; mockTransmission=1.0;
            TransmittedMirrorGuide res;
            uint r=resolveTransmittedMirrorGuide(float3(0,0,2),float3(0,0,1),1.0,1.5,
                    float3(0.5),float3(100,0,23),float3(0,0,1),0.01,0.001,8u,float2(1000,800),res,true);
            // Unfolded z = 7 + 1 + 1 + 2 = 11.005, minus 3*(1/3) = 10.005!
            bool ok=mockProbeCount==5 && !res.sky && res.diffuse.x>0.1
                    && abs(res.geometry.position.z - 10.005) < 0.02;
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x>=213 && id.x<=217) {
            for (int i=0; i<256; i++) testGlassPlaneKeys[i]=9u;
            int2 pixel = int2(8,8);
            float vDepth = id.x==217 ? -0.5 : 0.125;
            float2 vMotion = float2(7,1);
            testPhysicalMotion = float2(3,1);
            testFgMotion = testPhysicalMotion;
            testFgDepth = 0.5;
            worldPush.primaryHitAddr = 1u;
            if (id.x==214) testGlassPlaneKeys[8*16+9]=11u; // adjacent 90-degree crease or silhouette
            if (id.x==215) testGlassPlaneKeys[8*16+10]=0u; // 2 px away -> interior stays virtual
            if (id.x==216) pixel = int2(0,8); // continuous glass cut by viewport edge
            writeFgGlassMotionWithDepth(pixel, int2(16), vDepth, vMotion);
            bool expectVirtual = id.x==213 || id.x==215 || id.x==216;
            float expectedDepth = expectVirtual ? 0.125 : 0.5;
            data[id.x] = testFgDepth == expectedDepth ? testFgMotion : float2(-7);
            return;
        }
        if(id.x==218) {
            // Wedge visibility failure (e.g. leaf gap in previous frame) still returns a finite,
            // projection-valid virtual geometry suitable for DLSS-FG motion/depth continuity.
            float3 incoming=normalize(float3(0.2,0.1,1)), n0=float3(0,0,-1);
            float3 n1=normalize(float3(0.3,0,-1));
            float3 p0=incoming*(3.0/incoming.z);
            float3 inside=refract(incoming,n0,1.0/1.5);
            float3 p1=p0+inside;
            float3 outgoing=normalize(refract(inside,n1,1.5));
            float3 endpoint=p1+outgoing*5.0;
            worldPush.camDelta=float3(-0.4,-0.2,0);
            mockP0=p0; mockN0=n0; mockP1=p1; mockN1=n1; mockEndpoint=endpoint;
            mockProbeCount=0; mockScenario=33; // previous terminal mismatch (leaf gap / disocclusion)
            PsrVirtualGeometry geom;
            uint reason=resolveWedgeGeometry(p0,n0,p1,n1,1.5,incoming,endpoint,float3(0,0,-1),
                    false,float3(0),float2(1000,800),0.01,0.001,geom);
            float4 c=mul(worldPush.curViewProj,float4(geom.position,1.0));
            float4 p=mul(worldPush.prevViewProj,float4(geom.previousPosition+worldPush.camDelta,1.0));
            float2 mv=(p.xy/p.w-c.xy/c.w)*0.5*float2(1000,800);
            bool ok=reason==PSR_WEDGE_VISIBILITY && c.w>0.0 && p.w>0.0
                    && isfinite(c.z/c.w) && c.z/c.w>0.0 && c.z/c.w<1.0
                    && all(isfinite(mv)) && length(mv)>1.0 && length(mv)<200.0;
            data[id.x]=float2(reason,float(ok)); return;
        }
        if(id.x==209) {
            // Glass1 parallel slab at z=2..3, ray angled (0.4,0,1) hits Mirror at z=6,
            // reflects into Glass2 at z=4.5 with single-bounce TIR off x-side, exits at z=3.5, hits wall 2m away.
            float3 rd0=normalize(float3(0.4,0,1));
            float3 mHit=float3(2.4,0,6.0);
            float3 rdRefl=normalize(float3(0.4,0,-1));
            mockP0=mHit+rdRefl*(1.5/(-rdRefl.z)); mockN0=float3(0,0,1);
            float3 inside2=normalize(refract(rdRefl,mockN0,1.0/1.5));
            mockBounce=mockP0+inside2*0.5; mockBounceNormal=float3(-1,0,0);
            mockP1=float3(0,0,3.5); mockN1=float3(0,0,1);
            mockScenario=64; mockProbeCount=0;
            payload.hitT=1.0; payload.normal=float3(0,0,-1); payload.motionPrev=float3(0);
            payload.flags=0; payload.f0=float3(0.8); material=MATERIAL_OPAQUE;
            metal=1; roughness=0; emission=0; sss=0;
            TransmittedMirrorGuide res;
            uint r=resolveTransmittedMirrorGuide(float3(0.8,0,2),float3(0,0,1),1.0,1.5,
                    float3(0.5),(mHit-rd0*1.0)+worldPush.camOffset,rd0,0.01,0.001,6u,float2(1000,800),res);
            bool ok=mockProbeCount==4 && !res.sky && res.diffuse.x>0.1
                    && res.geometry.position.z>8.0 && res.geometry.position.z<14.0;
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==219) {
            // Mirror->Glass 2-bounce orthogonal corner TIR (TOP -Y + LEFT +X) -> back exit -> grass.
            float3 rdRefl=normalize(float3(-0.35,0.35,-1.0));
            float3 mHit=float3(0,0,4);
            float3 entryLocal=mHit+rdRefl*(1.0/(-rdRefl.z)); // z=3
            float3 inside1=normalize(refract(rdRefl,float3(0,0,1),1.0/1.52));
            mockBounce=entryLocal+inside1*0.35; mockBounceNormal=float3(0,-1,0); // TOP TIR
            float3 inside2=normalize(reflect(inside1,mockBounceNormal));
            mockP0=mockBounce+inside2*0.35; mockN0=float3(1,0,0); // LEFT TIR
            mockP1=float3(0,0,2); mockN1=float3(0,0,1); // back parallel exit
            mockScenario=70; mockProbeCount=0;
            payload.hitT=length(entryLocal-mHit); payload.normal=float3(0,0,1);
            payload.albedo=float3(0.95); payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.52; mockTransmission=1.0;
            uint r=resolvePsrGlass(int2(0),float2(1000,800),chain,mHit+worldPush.camOffset,
                    rdRefl,0.01,0.001,6u);
            bool ok=mockProbeCount==4 && gDepth>0.0 && gDepth<1.0 && gAlbedo.y>0.1 && all(abs(gMotion)<1e-4);
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==220) {
            // Direct Glass 2-bounce corner TIR via resolveSingleTirGuide(..., maxTirBounces=4u).
            float3 incoming=normalize(float3(-0.35,0.35,1.0));
            float3 entryLocal=incoming*(3.0/incoming.z);
            float3 inside1=normalize(refract(incoming,float3(0,0,-1),1.0/1.52));
            float3 tir1=entryLocal+inside1*0.35;
            float3 tir1N=float3(0,-1,0);
            float3 inside2=normalize(reflect(inside1,tir1N));
            mockP0=tir1+inside2*0.35; mockN0=float3(1,0,0);
            mockP1=float3(0,0,4); mockN1=float3(0,0,-1);
            mockScenario=71; mockProbeCount=0;
            float entryF=fresnelDielectric(dot(incoming,float3(0,0,1)),1.0,1.52);
            TransmittedMirrorGuide res;
            uint r=resolveSingleTirGuide(entryLocal+worldPush.camOffset,float3(0,0,-1),
                    tir1+worldPush.camOffset,tir1N,inside1,incoming,1.52,float3(0),float3(0.95),
                    entryF,0.01,0.001,6u,float2(1000,800),res,4u);
            bool ok=mockProbeCount==3 && !res.sky && res.diffuse.y>0.1
                    && length(normalize(res.geometry.position)-incoming)<0.002;
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==221 || id.x==222) {
            // Grazing mirror->glass at 76 deg (F~0.278, previously rejected by F>0.25 dead zone).
            // 221: clear glass (albedo 0.95 -> transLum > F) => PSR_APPLIED_GLASS_TRANSMISSION.
            // 222: tinted glass (albedo 0.25 -> transLum < F) => seamless PSR_APPLIED_GLASS_REFLECTION fallback.
            float ang=76.0*(3.14159265/180.0);
            float3 rdRefl=normalize(float3(sin(ang),0.0,-cos(ang)));
            float3 mHit=float3(0,0,4);
            float3 entryLocal=mHit+rdRefl*(1.0/(-rdRefl.z)); // z=3
            mockP1=float3(0,0,2); mockN1=float3(0,0,1);
            mockScenario=id.x==221 ? 72 : 73; mockProbeCount=0;
            payload.hitT=length(entryLocal-mHit); payload.normal=float3(0,0,1);
            payload.albedo=id.x==221 ? float3(0.95) : float3(0.25);
            payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.52; mockTransmission=1.0;
            uint r=resolvePsrGlass(int2(0),float2(1000,800),chain,mHit+worldPush.camOffset,
                    rdRefl,0.01,0.001,5u);
            bool ok=mockProbeCount==2 && gDepth>0.0 && gDepth<1.0 && gAlbedo.x>0.02;
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==223) {
            // Mirror->Glass embedded opaque floor directly inside glass (culled bottom/back face, 0 TIR).
            // Mirror z=4, Glass entry z=3, opaque floor at z=2.4 (depth=0.6 inside glass).
            // Unfolded z = 4 + 1 + 0.6 = 5.6; single-interface Snell shift = 0.6*(1 - 1/1.52) = 0.2053
            // => apparent z = 5.3947 => depth ~ 1/5.3947 = 0.18537!
            mockScenario=74; mockProbeCount=0;
            payload.hitT=1.0; payload.normal=float3(0,0,1);
            payload.albedo=float3(0.9); payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.52; mockTransmission=1.0;
            uint r=resolvePsrGlass(int2(0),float2(1000,800),chain,float3(100,0,24),
                    float3(0,0,-1),0.01,0.001,4u);
            float expectedZ = 5.0 + 0.6 / 1.52;
            bool ok=mockProbeCount==1 && abs(gDepth - 1.0/expectedZ) < 1e-3 && gAlbedo.x>0.1;
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==224) {
            // Mirror->Glass embedded opaque floor after 1 internal TIR bounce.
            float3 rdRefl=normalize(float3(0.4,0,-1));
            float3 mHit=float3(0,0,4);
            float3 entryLocal=mHit+rdRefl*(1.0/(-rdRefl.z)); // z=3
            float3 inside=normalize(refract(rdRefl,float3(0,0,1),1.0/1.52));
            mockBounce=entryLocal+inside*0.4; mockBounceNormal=float3(-1,0,0);
            mockScenario=75; mockProbeCount=0;
            payload.hitT=length(entryLocal-mHit); payload.normal=float3(0,0,1);
            payload.albedo=float3(0.9); payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.52; mockTransmission=1.0;
            uint r=resolvePsrGlass(int2(0),float2(1000,800),chain,mHit+worldPush.camOffset,
                    rdRefl,0.01,0.001,5u);
            bool ok=mockProbeCount==2 && gDepth>0.0 && gDepth<1.0 && gAlbedo.x>0.1;
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==225) {
            // Direct Glass embedded opaque floor via directGlassGeometryEx(..., allowEmbedded=true).
            // Eye (0,0,0), entry z=3, embedded opaque point at (0,0,3.6) -> thickness = 0.6.
            // Exact apparent z = 3 + 0.6/1.52 = 3.39474; with camDelta=(1,0,0), previous z shifts closer!
            PsrVirtualGeometry geom;
            bool ok=directGlassGeometryEx(vp,vp,float3(1,0,0),float3(0,0,3),float3(0,0,3.6),
                    float3(0),float3(0,0,1),0.6,1.52,float3(0,0,-1),float2(1000,800),
                    PSR_MAX_GLASS_THICKNESS,true,geom);
            bool match=ok && abs(geom.position.z - (3.0 + 0.6/1.52)) < 1e-4
                    && geom.previousPosition.z < geom.position.z;
            data[id.x]=float2(float(ok),float(match)); return;
        }
        if(id.x==226) {
            // Long glass wall (thickness = 8.0 > 4.0) inside Mirror->Glass chain.
            mockScenario=76; mockProbeCount=0;
            payload.hitT=1.0; payload.normal=float3(0,0,1);
            payload.albedo=float3(0.98); payload.motionPrev=float3(0); payload.flags=0;
            material=MATERIAL_DIELECTRIC; mockEntering=true; mockIor=1.52; mockTransmission=1.0;
            uint r=resolvePsrGlass(int2(0),float2(1000,800),chain,float3(100,0,24),
                    float3(0,0,-1),0.01,0.001,4u);
            // Unfolded z = 4 + 1 + 8 + 2 = 15, shift = 8*(1 - 1/1.52) = 2.7368 => apparent z = 12.2632
            float expectedZ = 7.0 + 8.0 / 1.52;
            bool ok=mockProbeCount==2 && abs(gDepth - 1.0/expectedZ) < 1e-3 && gAlbedo.x>0.1;
            data[id.x]=float2(r,float(ok)); return;
        }
        if(id.x==227 || id.x==228) {
            for (int i=0; i<256; i++) { testGlassPlaneKeys[i]=9u; testBehindMirrorKeys[i]=17u; }
            worldPush.primaryHitAddr = 1u;
            if (id.x==228) testBehindMirrorKeys[8*16+10]=0u; // narrow 2-px iron slat/groove breaks flat interior
            bool interior = fgGlassBehindMirrorInterior(int2(8,8), int2(16), 9u, 17u);
            data[id.x]=float2(float(interior), 1.0); return;
        }
        if(id.x==229) {
            // TIR hitting non-opaque water/glass still populates finite virtual geometry for FG.
            float3 incoming=normalize(float3(0.5,0,1));
            float3 axis=float3(0,0,1), side=float3(-1,0,0);
            float3 inside=refract(incoming,-axis,1.0/1.5);
            float3 entry=float3(1.5,0,3);
            float3 tir=entry+inside*0.6;
            mockScenario=26; mockProbeCount=0; // probe 2 hits MATERIAL_DIELECTRIC
            float entryF=fresnelDielectric(dot(incoming,axis),1.0,1.5);
            TransmittedMirrorGuide res;
            uint r=resolveSingleTirGuide(entry+worldPush.camOffset,-axis,tir+worldPush.camOffset,
                    side,inside,incoming,1.5,float3(0),float3(1),entryF,
                    0.01,0.001,4u,float2(1000,800),res,4u);
            bool ok=r==PSR_ENDPOINT_NONOPAQUE && !res.sky
                    && length(res.geometry.position)>1.0
                    && length(normalize(res.geometry.position)-incoming)<0.005;
            data[id.x]=float2(r,float(ok)); return;
        }
    }
    if(id.x>=189) {
        for (int i=0; i<256; i++) testMirrorPlaneKeys[i]=5u;
        int2 pixel = int2(8,8);
        float2 reflected = float2(7,1);
        testPhysicalMotion = float2(3,1);
        testFgMotion = testPhysicalMotion;
        testFgDepth = 0.5;
        testDepth = id.x==199 ? 0.0 : id.x==200 ? -1.0 : 0.125;
        if (id.x==198) testMirrorPlaneKeys[10*16+8]=0u;
        worldPush.primaryHitAddr = id.x==197 ? 0u : 1u;
        if (id.x==190) testMirrorPlaneKeys[8*16+8]=0u; // non-mirror receiver
        if (id.x==191) testMirrorPlaneKeys[8*16+9]=0u; // adjacent foreground
        if (id.x==192) {
            // Close-range mirror: physical motion explodes (220 px) while reflected image moves gently (7 px).
            testPhysicalMotion = float2(220,1);
            testFgMotion = testPhysicalMotion;
        }
        if (id.x==193) testMirrorPlaneKeys[8*16+6]=0u; // near occluder within the 2-px border
        if (id.x==194) pixel = int2(0,8);
        if (id.x==195) reflected = float2(80,1); // excessive reflected motion
        if (id.x==196) reflected = float2(3.05,1); // negligible offset
        if (id.x==201) reflected = float2(50,1); // fast strafe through a plane covering the viewport
        if (id.x==202) reflected = testPhysicalMotion; // zero relative motion must keep virtual depth
        if (id.x==203) {
            pixel = int2(0,8);
            testMirrorPlaneKeys[8*16+2] = 0u; // visible blocker within 2-px border at viewport edge
        }
        if (id.x==204) {
            // Distant occluder 7 px away must not collapse close-range mirror interior back to physical motion.
            testPhysicalMotion = float2(140,1);
            testFgMotion = testPhysicalMotion;
            reflected = float2(12,1);
            testMirrorPlaneKeys[8*16+1] = 0u;
        }
        writeFgMirrorMotion(pixel,int2(16),reflected);
        bool virtualDepth = id.x==189 || id.x==192 || id.x==194 || id.x==196 || id.x==201 || id.x==202 || id.x==204;
        float expectedDepth = virtualDepth ? 0.125 : id.x==199 ? 0.0 : 0.5;
        data[id.x]=testFgDepth == expectedDepth ? testFgMotion : float2(-7);
        return;
    }
    if(id.x>=186) {
        float3 n = float3(0,0,1);
        uint plane = fgMirrorPlaneKey(float3(1,2,-3), n, float3(0));
        if(id.x==186) {
            uint neighbor = fgMirrorPlaneKey(float3(4,7,-3.00001), n, float3(0));
            data[id.x]=float2(float(plane!=0), float(plane==neighbor));
        } else if(id.x==187) {
            uint distant = fgMirrorPlaneKey(float3(1,2,-2), n, float3(0));
            uint back = fgMirrorPlaneKey(float3(1,2,-3), -n, float3(0));
            data[id.x]=float2(float(plane!=distant), float(plane!=back));
        } else {
            uint moving = fgMirrorPlaneKey(float3(1,2,-3), n, float3(0.001,0,0));
            uint tilted = fgMirrorPlaneKey(float3(1,2,-3), normalize(float3(0.1,0,1)), float3(0));
            data[id.x]=float2(float(moving==0), float(tilted==0));
        }
        return;
    }
    if(id.x>=181) {
        uint options=id.x==182 ? 512u : id.x==183 ? 6656u : 4608u;
        uint reason=id.x==185 ? PSR_TIR_PREVIOUS_VISIBILITY : PSR_TIR_PREVIOUS_PATH;
        data[id.x]=float2(float(keepCurrentTirGuide(options,reason,id.x==184)),
                glassDisocclusionMask(options,reason));
        return;
    }
    if(id.x>=175) {
        float3 incoming=normalize(float3(0.5,0,1)),axis=float3(0,0,1),side=float3(-1,0,0);
        float3 entry=float3(1.5,0,3);
        float3 inside=refract(incoming,-axis,1.0/1.5),bounce=entry+inside*0.6;
        mockP0=entry; mockN0=-axis; mockBounce=bounce; mockBounceNormal=side;
        mockP1=float3(0,0,4); mockN1=-axis;
        mockScenario=id.x==177 ? 53 : id.x==180 ? 54 : 50;
        mockProbeCount=slabCalls=planeCalls=0;
        if(id.x==176) {
            float c=cos(0.12),s=sin(0.12);
            worldPush.prevViewProj=float4x4(c,0,s,0, 0,1,0,0, 0,0,0,1, -s,0,c,0);
        }
        if(id.x==178) worldPush.camDelta=float3(0.000005,0,0);
        if(id.x==179) worldPush.camDelta=float3(0.02,0,0);
        TransmittedMirrorGuide result;
        uint reason=resolveSingleTirGuide(entry+worldPush.camOffset,-axis,bounce+worldPush.camOffset,
                side,inside,incoming,1.5,float3(0),float3(1),
                fresnelDielectric(dot(incoming,axis),1.0,1.5),0.01,0.001,4u,float2(1000,800),result);
        bool expectedPositions=id.x==178 || ((id.x<177 || id.x==180)
                ? all(result.geometry.position==result.geometry.previousPosition)
                : any(result.geometry.position!=result.geometry.previousPosition));
        bool expectedSky=result.sky==(id.x==180);
        float2 mv=reflectionGuideMotion(worldPush.curViewProj,worldPush.prevViewProj,
                float4(result.geometry.position,1),
                float4(result.geometry.previousPosition+worldPush.camDelta,1),float2(1000,800));
        bool expectedMotion=(id.x!=176 || abs(mv.x)>1.0) && (id.x!=178 || abs(mv.x)>0.0001);
        data[id.x]=float2(float(reason)*float(expectedPositions && expectedSky && expectedMotion),
                100.0*slabCalls+10.0*planeCalls+mockProbeCount);
        return;
    }
    if(id.x>=171) {
        float3 incoming=normalize(float3(0.5,0,1)),axis=float3(0,0,1),side=float3(-1,0,0);
        float3 entry=float3(1.5,0,3);
        float3 inside=refract(incoming,-axis,1.0/1.5);
        TirPlanePath path;
        float sideDistance=id.x==174 ? 0.6 : 0.0006;
        bool valid=tirPlanePath(float3(0),incoming,entry,axis,entry+inside*sideDistance,side,1.0,1.5,path);
        mockP0=path.entry; mockN0=-axis; mockBounce=path.bounce; mockBounceNormal=side;
        mockP1=path.exit; mockN1=-axis;
        mockEndpoint=path.exit+reflect(incoming,side)*2;
        mockScenario=id.x==174 ? 39 : 47+id.x-171; mockProbeCount=0;
        bool ok=valid && validateTirPrevious(float3(0),incoming,path,-axis,side,-axis,1.5,
                mockEndpoint,false,0.01,0.001);
        data[id.x]=float2(float(ok),float(mockProbeCount)); return;
    }
    if(id.x>=167) {
        float3 incoming=normalize(float3(0.5,0,1)),axis=float3(0,0,1),side=float3(-1,0,0);
        float3 entry=float3(1.5,0,3);
        float3 inside=refract(incoming,-axis,1.0/1.5),bounce=entry+inside*0.6;
        mockP0=entry; mockN0=-axis; mockBounce=bounce; mockBounceNormal=side;
        mockP1=float3(0,0,4); mockN1=-axis;
        worldPush.camDelta=id.x==170 ? float3(0) : float3(0.02,0,0);
        mockScenario=id.x==170 ? 50 : 50+id.x-167; mockProbeCount=0;
        TransmittedMirrorGuide result;
        uint reason=resolveSingleTirGuide(entry+worldPush.camOffset,-axis,bounce+worldPush.camOffset,
                side,inside,incoming,1.5,float3(0),float3(1),
                fresnelDielectric(dot(incoming,axis),1.0,1.5),0.01,0.001,4u,float2(1000,800),result);
        data[id.x]=float2(reason,float(untouched())*float(mockProbeCount)); return;
    }
    if(id.x>=160) {
        float3 incoming=normalize(float3(0.5,0,1)),axis=float3(0,0,1),side=float3(-1,0,0);
        float3 entry=float3(1.5,0,3);
        float3 inside=refract(incoming,-axis,1.0/1.5),bounce=entry+inside*0.6;
        TirPlanePath path;
        bool valid=tirPlanePath(float3(0),incoming,entry,axis,bounce,side,1.0,1.5,path);
        mockP0=path.entry; mockN0=-axis; mockBounce=path.bounce; mockBounceNormal=side;
        mockP1=path.exit; mockN1=-axis;
        mockEndpoint=path.exit+reflect(incoming,side)*2;
        mockScenario=40+id.x-160; mockProbeCount=0;
        bool ok=valid && validateTirPrevious(float3(0),incoming,path,-axis,side,-axis,1.5,
                mockEndpoint,id.x==165,0.01,0.001);
        data[id.x]=float2(float(ok),float(mockProbeCount)); return;
    }
    if(id.x>=126) {
        uint reason=id.x-126;
        data[id.x]=float2(glassDisocclusionMask(4096u|512u,reason),
                glassDisocclusionMask(2048u|512u,reason)); return;
    }
    if(id.x>=117) {
        if(id.x<123) {
            uint reason=id.x==117 ? PSR_TIR_PREVIOUS_PATH :
                        id.x==118 ? PSR_TIR_CURRENT_PATH :
                        id.x==119 ? PSR_TIR_PREVIOUS_SOLVE :
                        id.x==120 ? PSR_WEDGE_VISIBILITY :
                        id.x==121 ? PSR_WEDGE_PREVIOUS_SOLVE : PSR_TIR_CLIP;
            data[id.x]=float2(float(glassEdgePhysicalFallback(2048u,reason)),
                    float(glassEdgePhysicalFallback(1536u,reason))); return;
        }
        float3 incoming=normalize(float3(0.5,0,1));
        float3 axis=float3(0,0,1),side=float3(-1,0,0);
        float3 inside=refract(incoming,-axis,1.0/1.5);
        float3 entry=float3(1.5,0,3),tir=entry+inside*0.6;
        mockScenario=20; mockProbeCount=0;
        if(id.x==123) worldPush.curViewProj=float4x4(1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1);
        if(id.x==124) worldPush.prevViewProj=float4x4(1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1);
        if(id.x==125) worldPush.prevViewProj=float4x4(1,0,0,0,0,1,0,0,0,0,0,1,0,0,-1,0);
        TransmittedMirrorGuide result;
        uint reason=resolveSingleTirGuide(entry+worldPush.camOffset,-axis,tir+worldPush.camOffset,
                side,inside,incoming,1.5,float3(0),float3(1),
                fresnelDielectric(dot(incoming,axis),1.0,1.5),0.01,0.001,4u,float2(1000,800),result);
        data[id.x]=float2(reason,float(untouched())); return;
    }
    if(id.x>=103) {
        if(id.x>=114) {
            // An actual 90-degree corner can transmit at lower IOR, whereas
            // the same geometry with conventional glass enters TIR.
            float3 seed=normalize(float3(0.85,0,0.527));
            float3 n0=float3(0,0,-1),n1=float3(-1,0,0);
            float ior=id.x==115 ? 1.5 : 1.1;
            float3 p0=seed*(3/seed.z);
            float3 inside=refract(seed,n0,1.0/ior);
            float3 p1=p0+inside;
            WedgePath path;
            bool ok=wedgeForward(float3(0),seed,p0,n0,p1,n1,ior,path);
            if(id.x==114 || id.x==115) {
                data[id.x]=float2(float(ok),float(ok && length(path.exit-p1)<0.0001)); return;
            }
            float3 endpoint=p1+path.outgoing*3;
            float3 recovered;
            bool solved=ok && wedgeInverse(float3(0.04,0.02,0),endpoint,seed,p0,n0,p1,n1,
                    ior,recovered,path);
            data[id.x]=float2(float(solved),
                    float(solved && length(normalize(endpoint-path.exit)-path.outgoing)<0.0001)); return;
        }
        float3 incoming=normalize(float3(0.2,0.1,1)), n0=float3(0,0,-1);
        float3 n1=normalize(float3(0.3,0,-1));
        float3 p0=incoming*(3/incoming.z);
        float3 inside=refract(incoming,n0,1.0/1.5);
        float3 p1=p0+inside;
        float3 outgoing=normalize(refract(inside,n1,1.5));
        float3 endpoint=p1+outgoing*5;
        WedgePath path;
        if(id.x==103 || id.x==104 || id.x==105) {
            float3 dir;
            bool ok=id.x==103 ? wedgeForward(float3(0),incoming,p0,n0,p1,n1,1.5,path)
                : id.x==104 ? wedgeInverse(float3(0.4,0.2,0),endpoint,incoming,p0,n0,p1,n1,1.5,dir,path)
                : wedgeSkyInverse(float3(0.4,0.2,0),outgoing,p0,n0,p1,n1,1.5,dir,path);
            float err=id.x==103 ? length(path.exit-p1) :
                id.x==104 ? length(normalize(endpoint-path.exit)-path.outgoing) : length(dir-incoming);
            data[id.x]=float2(float(ok),float(err<0.0001)); return;
        }
        if(id.x==106 || id.x==107) {
            bool ok=wedgeForward(float3(0),incoming,p0,n0,p1,
                    id.x==106 ? float3(-1,0,0) : -n1,1.5,path);
            data[id.x]=float2(float(ok),0); return;
        }
        mockP0=p0; mockP1=p1; mockN0=n0; mockN1=n1; mockEndpoint=endpoint;
        mockProbeCount=0; mockScenario=30;
        if(id.x>=110 && id.x<=113) mockScenario=id.x-79;
        if(id.x!=108) worldPush.camDelta=float3(-0.4,-0.2,0);
        bool sky=id.x==113;
        PsrVirtualGeometry geom;
        uint reason=resolveWedgeGeometry(p0,n0,p1,n1,1.5,incoming,endpoint,
                float3(0,0,-1),sky,outgoing,float2(1000,800),0.01,0.001,geom);
        bool ok=untouched();
        if(id.x==108) ok=ok && mockProbeCount==0 && length(geom.position-geom.previousPosition)<0.0001;
        if(id.x==109) ok=ok && mockProbeCount==3
            && length(normalize(geom.position)-incoming)<0.0001
            && length(geom.position-geom.previousPosition)>0.001;
        if(id.x==110 || id.x==111 || id.x==112) ok=ok && mockProbeCount==id.x-109;
        if(id.x==113) ok=ok && mockProbeCount==3
            && length(geom.position-geom.previousPosition)<0.0001;
        data[id.x]=float2(reason,float(ok)); return;
    }
    if(id.x>=92) {
        float3 incoming=normalize(float3(0.5,0,1));
        float3 axis=float3(0,0,1), side=float3(-1,0,0);
        float3 inside=refract(incoming,-axis,1.0/1.5);
        float3 entry=float3(1.5,0,3);
        float3 tir=entry+inside*0.6;
        if(id.x==92 || id.x==93 || id.x==94) {
            TirPlanePath path;
            bool ok=tirPlanePath(id.x==93 ? float3(-2,0,0) : float3(0),
                    incoming,entry,axis,tir,id.x==94 ? -axis : side,1.0,1.5,path);
            data[id.x]=float2(float(ok),0); return;
        }
        mockScenario=id.x-75; mockProbeCount=0;
        if(id.x==102) mockScenario=20;
        if(id.x==100) worldPush.camDelta=float3(2,0,0);
        float entryF=fresnelDielectric(dot(incoming,axis),1.0,1.5);
        TransmittedMirrorGuide result;
        uint reason=resolveSingleTirGuide(entry+worldPush.camOffset,-axis,tir+worldPush.camOffset,
                side,inside,incoming,1.5,float3(0),id.x==99 ? float3(0.001) : float3(1),entryF,
                0.01,0.001,id.x==102 ? 1u : 4u,float2(1000,800),result);
        bool ok=untouched();
        if(id.x==95) ok=ok && mockProbeCount==2 && !result.sky
                && abs(result.geometry.position.x/result.geometry.position.z-0.5)<0.001
                && abs(result.diffuse.x-0.5*(1-entryF)*(1-entryF))<0.001;
        if(id.x==96) ok=ok && result.sky && mockProbeCount==2
                && length(result.geometry.position-incoming)<0.001;
        if(id.x==97 || id.x==98 || id.x==99) ok=ok && mockProbeCount==1;
        if(id.x==102) ok=ok && mockProbeCount==0;
        data[id.x]=float2(reason,float(ok)); return;
    }
    if(id.x>=85) {
        mockScenario=id.x-75; mockProbeCount=0;
        worldPush.fogFeatures.w=4;
        payload.hitT=1; payload.normal=float3(0,0,-1); payload.motionPrev=float3(0);
        payload.flags=0; payload.f0=float3(0.8); material=MATERIAL_OPAQUE;
        metal=1; roughness=0; emission=0; sss=0;
        TransmittedMirrorGuide result;
        uint reason=resolveTransmittedMirrorGuide(float3(0,0,3),float3(0,0,1),1,1.5,
            float3(0.5),float3(100,0,25),float3(0,0,1),0.01,0.001,
            id.x==88 ? 1u : 4u,float2(1000,800),result);
        bool ok=untouched();
        if(id.x==85) ok=ok && mockProbeCount==1 && !result.sky
            && abs(result.geometry.position.z-(7.005-1.0/3.0))<1e-4
            && all(abs(result.geometry.normal-float3(0,0,-1))<1e-5)
            && abs(result.diffuse.x-0.2)<1e-5;
        if(id.x==86) ok=ok && result.sky && mockProbeCount==1
            && all(abs(result.geometry.position-float3(0,0,1))<1e-5)
            && abs(result.diffuse.x-0.2)<1e-5;
        if(id.x==87 || id.x==88 || id.x==91) ok=ok && mockProbeCount==1;
        if(id.x==89) ok=ok && mockProbeCount==2 && abs(result.diffuse.x-0.16)<1e-5;
        if(id.x==90) ok=ok && abs(result.geometry.previousPosition.x+0.5)<1e-5;
        data[id.x]=float2(reason,float(ok)); return;
    }
    if(id.x>=82) {
        if(id.x==82) {
            worldPush.fogFeatures.w=36; mockScenario=0; mockProbeCount=0; mockEntering=true;
            mockIor=1.5; mockTransmission=1.0;
            payload.hitT=1; payload.albedo=float3(0.001); payload.normal=float3(0,0,1);
            payload.motionPrev=float3(0); payload.flags=0; material=MATERIAL_DIELECTRIC;
            uint result=resolvePsrGlass(int2(0),float2(1000,800),chain,float3(100,0,24),
                float3(0,0,-1),0.01,0.001,3u);
            data[id.x]=float2(result,float(untouched() && mockProbeCount==1)); return;
        }
        if(id.x==83) {
            pc.debugView=9;
            data[id.x]=actualPsrDebugColor(int2(0),PSR_GLASS_NORMAL).xy; return;
        }
        if(id.x==84) {
            pc.debugView=8;
            data[id.x]=float2(actualPsrDebugColor(int2(0),PSR_GLASS_ABSORPTION).x,
                    float(actualPsrApplied(PSR_GLASS_NORMAL))); return;
        }
    }
    if(id.x>=67) {
        float4x4 cur=float4x4(1,0,0,0, 0,1,0,0, 0,0,0,1, 0,0,1,0);
        float4x4 prev=cur;
        float3 eye;
        if(id.x==67 || id.x==68) {
            cur=float4x4(2,0,0,-0.4, 0,3,0,0.9, 0,0,0,1, 0,0,1,-0.5);
            if(id.x==68) cur=float4x4(1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1);
            bool valid=glassProjectionEye(cur,eye);
            data[id.x]=float2(float(valid),float(length(eye-float3(0.2,-0.3,0.5))<1e-5)); return;
        }
        if(id.x>=75) {
            float3 n=float3(0,0,-1),motion=float3(0);
            float ior=1.5,thickness=1.0;
            if(id.x==76) n=float3(1,0,0);
            if(id.x==77) motion=float3(0.01,0,0);
            if(id.x==78) ior=1.7;
            if(id.x==79) thickness=5.0;
            bool valid=directGlassExitValid(id.x!=81,id.x==80,n,motion,float3(0,0,-1),1.5,ior,thickness);
            data[id.x]=float2(float(valid),0); return;
        }
        float3 camDelta=float3(0),motion=float3(0),endpoint=float3(0,0,8);
        if(id.x==70) { endpoint.x=7+1/sqrt(3.5); }
        if(id.x==71) camDelta=float3(1,0,0);
        if(id.x==72) { endpoint.x=1; motion.x=1; }
        if(id.x==73) camDelta=float3(0,0,-20);
        if(id.x==74) cur=float4x4(1,0,0,-0.2, 0,1,0,0, 0,0,0,1, 0,0,1,0);
        PsrVirtualGeometry geom;
        bool valid=directGlassGeometry(cur,prev,camDelta,float3(0,0,3),endpoint,motion,
                float3(0,0,1),1,1.5,float3(0,0,-1),float2(1000,800),geom);
        if(id.x==69 || id.x==70) { data[id.x]=float2(float(valid),geom.position.z); return; }
        if(id.x==71) { data[id.x]=float2(float(valid),float(geom.previousPosition.z<geom.position.z)); return; }
        if(id.x==72) { data[id.x]=float2(float(valid),geom.previousPosition.x); return; }
        if(id.x==73) { data[id.x]=float2(float(valid),0); return; }
        if(id.x==74) { data[id.x]=float2(float(valid),float(geom.position.z<geom.previousPosition.z)); return; }
    }
    if(id.x>=47) {
        if(id.x==47) { worldPush.fogFeatures.w=36; data[id.x]=float2(float(psrGlassEnabled()),psrMirrorLimit()); return; }
        if(id.x==48) { data[id.x]=float2(psrGlassMode(0.04),psrGlassMode(0.9)); return; }
        if(id.x==49) { data[id.x]=float2(psrGlassMode(0.5),psrGlassMode(-1)); return; }
        if(id.x==50 || id.x==51 || id.x==52 || id.x==53 || id.x==54) {
            float shift;
            float3 endPoint=float3(0,0,8);
            float thickness=1.0,ior=1.5;
            if(id.x==51) endPoint.x=7.0+1.0/sqrt(3.5); // tan(i)=1
            if(id.x==52) ior=1.0;
            if(id.x==53) thickness=5.0;
            if(id.x==54) endPoint.z=3.5; // still inside the slab
            bool valid=psrGlassSlabShift(float3(0),float3(0,0,3),endPoint,float3(0,0,1),thickness,ior,shift);
            data[id.x]=float2(float(valid),shift); return;
        }
        if(id.x==55) { pc.debugView=8; data[id.x]=float2(actualPsrDebugColor(int2(0),PSR_APPLIED_GLASS_TRANSMISSION).x,actualPsrDebugColor(int2(0),PSR_APPLIED_GLASS_REFLECTION).x); return; }
        if(id.x==56) { pc.debugView=9; data[id.x]=actualPsrDebugColor(int2(0),PSR_APPLIED_GLASS_TRANSMISSION).xy; return; }
        if(id.x==57) { pc.debugView=9; data[id.x]=actualPsrDebugColor(int2(0),PSR_APPLIED_GLASS_REFLECTION).xy; return; }
        worldPush.fogFeatures.w=36;
        mockScenario=id.x-58; mockProbeCount=0; mockEntering=true;
        mockIor=1.5; mockTransmission=1.0;
        payload.hitT=1.0; payload.albedo=float3(1);
        payload.normal=mockScenario==7 ? normalize(float3(1,0,0.01)) : float3(0,0,1);
        payload.motionPrev=float3(0); payload.flags=0; material=MATERIAL_DIELECTRIC;
        uint result=resolvePsrGlass(int2(0),float2(1000,800),chain,float3(100,0,24),float3(0,0,-1),
                0.01,0.001,mockScenario==6 ? 1u : 3u);
        if(mockScenario==0) {
            bool ok=abs(gDepth-1.0/(8.0-1.0/3.0))<1e-4 && abs(gAlbedo.x-0.8*0.96*0.96*0.5)<1e-4
                && all(gMotion==float2(0)) && mockProbeCount==2;
            data[id.x]=float2(result,float(ok)); return;
        }
        if(mockScenario==4) { data[id.x]=float2(result,float(gDepth==0 && mockProbeCount==2)); return; }
        if(mockScenario==7) { data[id.x]=float2(result,float(mockProbeCount==1)); return; }
        data[id.x]=float2(result,float(untouched())); return;
    }
    if(id.x==36 || id.x==37 || id.x==38 || id.x==39 || id.x==40) {
        worldPush.fogFeatures.w=20;
        emission=id.x==36 ? 1000.0 : 2.0;
        if(id.x==37) material=8;
        if(id.x==38) roughness=0;
        if(id.x==39) worldPush.camDelta=float3(0,0,-20);
        if(id.x==40) { pc.debugView=9; data[id.x]=actualPsrDebugColor(int2(0),PSR_APPLIED_EMISSIVE).xy; return; }
        uint emitterReason=writeActualPsrGuides(int2(0),float2(1000,800),chain,float3(100,0,23.995),float3(0,0,-1));
        if(id.x==36) {
            bool ok=abs(gDepth-1.0/6.0)<1e-5 && abs(gAlbedo.x-0.4)<1e-5
                && abs(gAlbedo.y-0.2)<1e-5 && all(gMotion==float2(0)) && all(isfinite(gSpecAlbedo));
            data[id.x]=float2(emitterReason,float(ok)); return;
        }
        data[id.x]=float2(emitterReason,float(untouched())); return;
    }
    if(id.x==41) { worldPush.fogFeatures.w=1; data[id.x]=float2(psrMirrorLimit(),float(psrEmissiveEnabled())); return; }
    if(id.x==42) { worldPush.fogFeatures.w=24; data[id.x]=float2(psrMirrorLimit(),float(psrEmissiveEnabled())); return; }
    if(id.x==43) { worldPush.fogFeatures.w=15; data[id.x]=float2(psrMirrorLimit(),float(psrEmissiveEnabled())); return; }
    if(id.x==44) { worldPush.fogFeatures.w=0; data[id.x]=float2(psrMirrorLimit(),float(psrEmissiveEnabled())); return; }
    if(id.x==45) { worldPush.fogFeatures.w=8; for(uint k=1;k<8;k++) appendPsrMirror(chain,mirror);
        data[id.x]=float2(chain.count,chain.weight.x); return; }
    if(id.x==46) { worldPush.fogFeatures.w=1; appendPsrMirror(chain,mirror);
        uint limitReason=writeActualPsrGuides(int2(0),float2(1000,800),chain,float3(100,0,23.995),float3(0,0,-1));
        data[id.x]=float2(limitReason,float(untouched())); return; }
    if(id.x>=28) {
        PsrActualMirror second=mirror;
        second.position=float3(0,0,1);
        second.normal=float3(0,0,1);
        second.weight=float3(0.5);
        second.motion=float3(0);
        if(id.x==29) {
            second.position=float3(2,0,2);
            second.normal=normalize(float3(1,0,1));
            second.motion=float3(0.2,0.1,0.3);
            mirror.motion=float3(0,0,0.1);
            chain=emptyPsrChain(); appendPsrMirror(chain,mirror);
        }
        appendPsrMirror(chain,second);
        if(id.x==29) {
            float3 hit=float3(1,2,3), motion=float3(0.4,0,0.1), normal=normalize(float3(0,1,1));
            PsrVirtualGeometry g=unfoldPsrChain(chain,hit,motion,normal);
            float3 expected=mirrorGuidePoint(mirrorGuidePoint(hit,second.position,second.normal),mirror.position,mirror.normal);
            float3 expectedPrev=mirrorGuidePoint(mirrorGuidePoint(hit-motion,second.position-second.motion,second.normal),mirror.position-mirror.motion,mirror.normal);
            float3 expectedNormal=reflect(reflect(normal,second.normal),mirror.normal);
            data[id.x]=float2(float(length(g.position-expected)<1e-5 && length(g.previousPosition-expectedPrev)<1e-5),
                    float(length(g.normal-expectedNormal)<1e-5)); return;
        }
        if(id.x==30 || id.x==31 || id.x==32) {
            appendPsrMirror(chain,mirror); appendPsrMirror(chain,second);
        }
        if(id.x==32) appendPsrMirror(chain,mirror);
        if(id.x==33) { pc.debugView=9; data[id.x]=actualPsrDebugColor(int2(0),PSR_APPLIED_CHAIN).xy; return; }
        if(id.x==34) { pc.debugView=8; data[id.x]=float2(actualPsrDebugColor(int2(0),PSR_APPLIED_CHAIN).x,float(actualPsrApplied(PSR_APPLIED_CHAIN))); return; }
        payload.hitT=2; payload.normal=float3(0,0,-1);
        if(id.x==31) payload.hitT=-1;
        if(id.x==35) roughness=0;
        uint chainReason=writeActualPsrGuides(int2(0),float2(1000,800),chain,float3(100,0,21),float3(0,0,1));
        if(id.x==28 || id.x==30) {
            float depth=id.x==28 ? 1.0/9.0 : 1.0/15.0;
            float weight=id.x==28 ? 0.4 : 0.16;
            bool ok=abs(gDepth-depth)<1e-5 && abs(gNormal.z+1)<1e-5
                && abs(gAlbedo.x-weight*0.5)<1e-5 && all(gMotion==float2(0));
            data[id.x]=float2(chainReason,float(ok)); return;
        }
        if(id.x==31) {
            bool ok=gDepth==0 && all(gNormal==float4(0,0,0,1))
                && all(abs(gAlbedo.xyz-float3(0.08))<1e-5) && all(gMotion==float2(0));
            data[id.x]=float2(chainReason,float(ok)); return;
        }
        data[id.x]=float2(chainReason,float(untouched())); return;
    }
    uint reason=writeActualPsrGuides(int2(0),float2(1000,800),chain,
        float3(100,0,23.995),float3(0,0,-1));
    if(id.x==3 || id.x==20 || id.x==25) {
        bool ok=gDepth==0 && all(gNormal==float4(0,0,0,1))
            && all(abs(gAlbedo.xyz-float3(0.4))<1e-5)
            && all(abs(gSpecAlbedo.xyz-float3(0.4))<1e-5)
            && all(gMotion==float2(0)) && all(gSpecMotion==gMotion);
        data[id.x]=float2(reason,float(ok)); return;
    }
    if(id.x==21) { data[id.x]=all(fgReflectionMotion == gMotion) ? gMotion : float2(-7); return; }
    if(id.x==0 || id.x==7) {
        bool ok=abs(gDepth-1.0/6.0)<1e-5 && abs(gNormal.z+1)<1e-5
            && gNormal.w==0.5 && abs(gAlbedo.x-0.4)<1e-5
            && abs(gAlbedo.y-0.2)<1e-5 && all(gMotion==float2(0))
            && all(gSpecMotion==gMotion) && all(isfinite(gSpecAlbedo));
        data[id.x]=float2(reason,float(ok)); return;
    }
    if(id.x==1 || id.x==15) { data[id.x]=float2(reason,gMotion.x); return; }
    if(id.x==2) { data[id.x]=float2(reason,float(all(gAlbedo.xyz==float3(0)) && gNormal.w==0.1)); return; }
    data[id.x]=float2(reason,float(untouched()));
}
"""
source = OUT / "actual_cpu.slang"
source.write_text(stub + delta + "\n" + sky_constants + "\n" + function(core, "public bool isDeltaAlpha(") + "\n"
                  + function(math, "public float3 fresnelSchlick(") + "\n"
                  + function(math, "public float3 rrSpecularAlbedo(") + "\n"
                  + function(math, "public float fresnelDielectric(") + "\n"
                  + function((WORLD / "medium.slang").read_text(encoding="utf-8"), "public float3 volumeExtinction(") + "\n"
                  + function((WORLD / "trace.slang").read_text(encoding="utf-8"), "public float3 offsetSurfaceOrigin(") + "\n"
                  + actual + "\n" + glass + "\n" + direct + "\n" + tests, encoding="utf-8")
sdk = os.environ.get("VULKAN_SDK")
slang = str(Path(sdk) / "Bin/slangc.exe") if sdk else shutil.which("slangc")
cpp = OUT / "actual_cpu.cpp"
lib = OUT / ("actual_cpu.dll" if os.name == "nt" else "actual_cpu.so")
lib.unlink(missing_ok=True)
subprocess.run([slang, str(source), "-DCAUSTICA_FG_MIRROR=1", "-I", str(WORLD), "-target", "cpp", "-o", str(cpp)], check=True)
flags = ["-static-libgcc", "-static-libstdc++"] if os.name == "nt" else ["-fPIC"]
subprocess.run([shutil.which("g++"), "-std=c++17", "-O2", "-shared", *flags,
                str(cpp), "-o", str(lib)], check=True)


class Float2(ctypes.Structure):
    _fields_ = [("x", ctypes.c_float), ("y", ctypes.c_float)]


class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]


class Globals(ctypes.Structure):
    _fields_ = [("data", ctypes.POINTER(Float2)), ("count", ctypes.c_size_t)]


cases = [
    ("all six guides match actual endpoint", (1, 1)),
    ("actual endpoint motion", (1, 500 * 0.4 / 6)),
    ("glossy metal endpoint", (1, 1)),
    ("sky writes six infinity guides", (11, 1)),
    ("nonopaque fallback untouched", (5, 1)),
    ("delta chain fallback untouched", (6, 1)),
    ("emission fallback untouched", (7, 1)),
    ("thin SSS writes same six geometric/material guides", (10, 1)),
    ("invalid projection fallback untouched", (8, 1)),
    ("primary Fresnel reflectance", (1, 0.8)),
    ("rough primary rejected", (2, 2)),
    ("first-person and bounce-limit rejection", (3, 3)),
    ("emissive SSS terminal still falls back", (7, 1)),
    ("transparent SSS terminal still falls back", (5, 1)),
    ("delta SSS terminal still falls back", (6, 1)),
    ("thin SSS endpoint motion", (10, 500 * 0.4 / 6)),
    ("invalid SSS fallback untouched", (8, 1)),
    ("thin SSS success classification", (1, 0)),
    ("thin SSS coverage white", (1, 0)),
    ("thin SSS reason lime", (0.55, 1)),
    ("sky ignores camera and mirror translation", (11, 1)),
    ("sky rotation reprojection", (100, -40)),
    ("sky behind previous camera leaves fallback untouched", (8, 1)),
    ("sky motion overflow leaves fallback untouched", (8, 1)),
    ("invalid sky mirror normal leaves fallback untouched", (8, 1)),
    ("sky guides independent of HDR radiance", (11, 1)),
    ("sky success coverage white", (1, 1)),
    ("sky success reason light blue", (0.35, 0.65)),
    ("two parallel mirrors depth normal and Fresnel product", (12, 1)),
    ("nonparallel composition order and moving planes", (1, 1)),
    ("four mirrors depth and Fresnel product", (12, 1)),
    ("four mirror sky direction and Fresnel product", (11, 1)),
    ("chain exceeds limit leaves fallback untouched", (8, 1)),
    ("multi mirror reason violet", (0.65, 0.25)),
    ("multi mirror coverage white", (1, 1)),
    ("unresolved delta terminal leaves fallback untouched", (6, 1)),
    ("HDR emitter uses bounded material albedo", (13, 1)),
    ("transparent emitter still falls back", (5, 1)),
    ("delta emitter still falls back", (6, 1)),
    ("invalid emitter projection fallback untouched", (8, 1)),
    ("emissive endpoint gold debug color", (1, 0.65)),
    ("single mirror control", (1, 0)),
    ("eight mirrors and emissive control", (8, 1)),
    ("clamped chain control", (8, 0)),
    ("zero control defaults to single", (1, 0)),
    ("eight reflection weight product", (8, 0.8**8)),
    ("single mirror limit rejects extra mirror", (8, 1)),
    ("glass option and unchanged mirror limit", (1, 4)),
    ("dominant transmission and reflection", (1, 2)),
    ("ambiguous and invalid Fresnel fall back", (0, 0)),
    ("normal incidence apparent depth", (1, 1-1/1.5)),
    ("oblique Snell apparent depth", (1, 1-1/(3.5**0.5))),
    ("unit IOR does not shift", (1, 0)),
    ("over-thick slab rejected", (0, 0)),
    ("endpoint inside slab rejected", (0, 0)),
    ("both glass modes show white coverage", (1, 1)),
    ("transmission diagnostic teal", (0.15, 0.85)),
    ("reflection diagnostic pink", (0.9, 0.55)),
    ("parallel slab production probe writes depth and throughput", (14, 1)),
    ("nonparallel exit falls back without writes", (20, 1)),
    ("nested interface falls back without writes", (19, 1)),
    ("missing exit falls back without writes", (19, 1)),
    ("parallel slab sky guide", (14, 1)),
    ("unresolved delta endpoint falls back", (6, 1)),
    ("insufficient bounce budget falls back", (17, 1)),
    ("dominant glass reflection uses one probe", (15, 1)),
    ("different exit IOR falls back", (19, 1)),
    ("recover translated perspective eye", (1, 1)),
    ("orthographic eye rejected", (0, 0)),
    ("direct normal-incidence apparent position", (1, 8-1/3)),
    ("direct oblique apparent position", (1, 7+1/(3.5**0.5))),
    ("direct camera translation recomputes previous shift", (1, 1)),
    ("direct endpoint motion included exactly once", (1, 0)),
    ("direct previous eye behind endpoint rejected", (0, 0)),
    ("direct view bobbing changes apparent shift", (1, 1)),
    ("static parallel exit accepted", (1, 0)),
    ("nonparallel exit rejected", (0, 0)),
    ("moving exit rejected", (0, 0)),
    ("mismatching IOR rejected", (0, 0)),
    ("excess thickness rejected", (0, 0)),
    ("nested entrance rejected", (0, 0)),
    ("water exit rejected", (0, 0)),
    ("strong absorption has distinct rejection and no writes", (21, 1)),
    ("normal mismatch diagnostic red", (1, 0.08)),
    ("new rejection codes remain failed coverage", (0, 0)),
    ("transmitted mirror unfolds before slab apparent depth", (1, 1)),
    ("transmitted mirror sky direction and throughput", (11, 1)),
    ("transmitted mirror transparent terminal rejected", (5, 1)),
    ("transmitted mirror exhausted budget rejected", (17, 1)),
    ("transmitted two mirrors accumulate Fresnel", (1, 1)),
    ("transmitted moving terminal previous position", (1, 1)),
    ("transmitted first-person terminal rejected", (16, 1)),
    ("single TIR plane sequence valid", (1, 0)),
    ("previous camera ray misses TIR plane", (0, 0)),
    ("non-TIR surface rejected", (0, 0)),
    ("single TIR finite terminal projected and weighted", (1, 1)),
    ("single TIR sky direction unfolded", (1, 1)),
    ("single TIR nonparallel exit rejected", (24, 1)),
    ("single TIR nested interface rejected", (19, 1)),
    ("single TIR low transmission rejected", (21, 1)),
    ("single TIR changed previous plane sequence rejected", (28, 1)),
    ("single TIR transparent terminal rejected", (5, 1)),
    ("single TIR insufficient budget no probe", (17, 1)),
    ("nonparallel forward path reproduces exit", (1, 1)),
    ("nonparallel inverse tracks same endpoint after translation", (1, 1)),
    ("nonparallel sky inverse recovers incident direction", (1, 1)),
    ("nonparallel critical angle rejected", (0, 0)),
    ("nonparallel reversed exit rejected", (0, 0)),
    ("nonparallel stationary camera zero motion no probes", (1, 1)),
    ("nonparallel translated eye validates three intersections", (1, 1)),
    ("nonparallel previous entry mismatch rejected", (26, 1)),
    ("nonparallel previous exit mismatch rejected", (26, 1)),
    ("nonparallel previous endpoint mismatch rejected", (26, 1)),
    ("nonparallel sky previous path verified", (1, 1)),
    ("right angle low IOR transmits", (1, 1)),
    ("right angle conventional IOR falls back", (0, 0)),
    ("right angle low IOR previous endpoint inverse", (1, 1)),
    ("previous TIR topology fallback opt-in only", (1, 0)),
    ("current TIR topology does not select fallback", (0, 0)),
    ("previous TIR solve fallback opt-in only", (1, 0)),
    ("wedge previous visibility fallback opt-in only", (1, 0)),
    ("wedge previous solve fallback opt-in only", (1, 0)),
    ("clip failure does not select fallback", (0, 0)),
    ("TIR invalid current eye distinct reason", (29, 1)),
    ("TIR invalid previous eye distinct reason", (30, 1)),
    ("TIR invalid projection distinct reason", (31, 1)),
]
cases.extend((f"disocclusion mask reason {reason}: on/off", (int(reason == 28), 0))
             for reason in range(34))
cases.extend([
    ("TIR finite previous path all interfaces and endpoint", (1,4)),
    ("TIR previous entry mismatch", (0,1)),
    ("TIR previous reflection mismatch", (0,2)),
    ("TIR previous exit mismatch", (0,3)),
    ("TIR previous terminal mismatch", (0,4)),
    ("TIR previous sky miss verified", (1,4)),
    ("TIR previous moving reflector rejected", (0,2)),
    ("TIR resolver translated static path accepted", (1,6)),
    ("TIR resolver finite face miss rejected", (33,4)),
    ("TIR resolver moving terminal rejected", (33,2)),
    ("TIR resolver stationary path no extra probes", (1,2)),
    ("TIR previous near side matches biased secondary ray", (1,4)),
    ("TIR previous near side occluder still rejects", (0,2)),
    ("TIR previous near entry re-hit still rejects", (0,2)),
    ("TIR previous far side keeps original probe bounds and mask", (1,4)),
    ("TIR stationary finite endpoint uses one slab solve and one plane path", (1,112)),
    ("TIR pure rotation reuses geometry and still projects motion", (1,112)),
    ("TIR sub-threshold endpoint motion uses separate optical solves", (1,222)),
    ("TIR sub-threshold eye translation uses separate optical solves", (1,222)),
    ("TIR eye translation checks both paths and previous visibility", (1,226)),
    ("TIR stationary sky reuses the plane path", (1,12)),
    ("finite current TIR guide retained with disocclusion", (1,1)),
    ("TIR history failure without mask keeps original fallback", (0,0)),
    ("explicit physical edge fallback retains priority", (0,1)),
    ("TIR sky keeps original fallback", (0,1)),
    ("TIR visibility failure keeps original fallback", (0,0)),
    ("FG static planar mirror has a stable neighboring key", (1,1)),
    ("FG plane key separates depth and facing", (1,1)),
    ("FG rejects moving and tilted mirrors", (1,1)),
    ("FG accepts a valid single-plane interior", (7,1)),
    ("FG keeps physical motion on a non-mirror receiver", (3,1)),
    ("FG keeps physical motion by adjacent foreground", (3,1)),
    ("FG keeps virtual motion at close range despite large physical parallax", (7,1)),
    ("FG rejects foreground within the 2-px border", (3,1)),
    ("FG keeps a continuous mirror at the viewport border", (7,1)),
    ("FG retains physical motion for an excessive reflected motion", (3,1)),
    ("FG keeps paired guides for negligible parallax", (3.05,1)),
    ("FG retains physical motion with no primary cache", (3,1)),
    ("FG retains physical guides on a narrow strip", (3,1)),
    ("FG switches motion and reversed-Z sky depth together", (7,1)),
    ("FG rejects invalid virtual depth before either write", (3,1)),
    ("FG accepts a fast strafe on a continuous plane", (50,1)),
    ("FG retains virtual depth at rest", (3,1)),
    ("FG rejects foreground beside a clipped viewport edge", (3,1)),
    ("FG keeps close-range mirror interior despite distant border occluder", (12,1)),
    ("Mirror->Glass single-bounce TIR finite endpoint", (14,1)),
    ("Mirror->Glass single-bounce TIR sky", (14,1)),
    ("Mirror->Glass 90-degree wedge finite endpoint", (14,1)),
    ("Glass1->Mirror->Glass2 parallel slab finite endpoint", (14,1)),
    ("Glass1->Mirror->Glass2 single-bounce TIR finite endpoint", (14,1)),
    ("Mirror1->Glass1->Mirror2->Glass2 interleaved chain", (14,1)),
    ("Glass1->Glass2->Glass3 three-slab direct transmission", (14,1)),
    ("Glass1->Glass2->Mirror1->Glass3 multi-glass mirror chain", (14,1)),
    ("FG glass interior writes paired virtual depth and motion", (7,1)),
    ("FG glass keeps physical guides on 1-px silhouette or crease", (3,1)),
    ("FG glass stays virtual 2 px from border for narrow strips", (7,1)),
    ("FG glass stays continuous at viewport border", (7,1)),
    ("FG glass rejects invalid virtual depth without partial writes", (3,1)),
    ("FG wedge visibility miss still provides valid virtual geometry", (26,1)),
    ("Mirror->Glass 2-bounce orthogonal corner TIR", (14,1)),
    ("Direct Glass 2-bounce orthogonal corner TIR", (1,1)),
    ("Mirror->Glass grazing 76 deg clear transmission", (14,1)),
    ("Mirror->Glass grazing 76 deg tinted reflection fallback", (15,1)),
    ("Mirror->Glass embedded opaque floor (0 TIR)", (14,1)),
    ("Mirror->Glass embedded opaque floor (1 TIR)", (14,1)),
    ("Direct Glass embedded opaque floor exact Snell shift", (1,1)),
    ("Mirror->Glass long glass wall thickness 8 blocks", (14,1)),
    ("FG behind-glass flat mirror interior accepted", (1,1)),
    ("FG behind-glass narrow iron slat rejected to solid surface", (0,1)),
    ("TIR non-opaque water/glass endpoint retains FG virtual geometry", (5,1)),
])
values = (Float2 * len(cases))(*[Float2(float("nan"), float("nan")) for _ in cases])
globals_ = Globals(values, len(cases))
entry = ctypes.CDLL(str(lib)).psrActualTests
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry.restype = None
entry(ctypes.byref(Dispatch((0, 0, 0), (len(cases), 1, 1))), None, ctypes.byref(globals_))
for (name, expected), value in zip(cases, values):
    assert abs(value.x - expected[0]) < 0.001 and abs(value.y - expected[1]) < 0.001, (name, value.x, value.y, expected)
    print(f"{name}: passed")
print(f"{len(cases)} actual production PSR write/fallback checks passed")
