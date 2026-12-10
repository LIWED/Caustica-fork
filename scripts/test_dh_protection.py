"""Run the actual production writeGuides body through Slang's CPU backend.

Only the eight image lvalues are redirected to captured variables. The specular
guide resolver is a stub returning the real sky default, so positive specular
albedo cannot masquerade as a physical foreground interface. This checks guide
production and flag gating, not GPU dispatch, live DH rendering or appearance.
"""
import ctypes
import hashlib
import json
import math
import os
from pathlib import Path
import random
import re
import subprocess


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "build/dh-protection-checks"
OUT.mkdir(parents=True, exist_ok=True)
SDK = Path(os.environ.get("VULKAN_SDK", r"F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0"))
SOURCE = ROOT / "shaders/world/guides.slang"
production = SOURCE.read_text(encoding="utf-8")
core = (ROOT / "shaders/world/world_core.slang").read_text(encoding="utf-8")
guide_math = (ROOT / "shaders/world/rr_guide_math.slang").read_text(encoding="utf-8")


def extract_function(text, signature):
    start = text.index(signature)
    brace = text.index("{", start)
    depth, cursor = 1, brace + 1
    while depth:
        if cursor >= len(text):
            raise AssertionError("Unbalanced production function")
        depth += (text[cursor] == "{") - (text[cursor] == "}")
        cursor += 1
    return text[start:cursor]


actual_function = extract_function(production, "public void writeGuides(")
function = actual_function
images = {
    "gNormal": "capturedNormal",
    "gAlbedo": "capturedAlbedo",
    "gDepth": "capturedDepth",
    "gMotion": "capturedMotion",
    "gSpecAlbedo": "capturedSpecAlbedo",
    "gSpecMotion": "capturedSpecMotion",
    "gPrimaryProtection": "capturedProtection",
    "gDisocclusionMask": "capturedDisocclusion",
}
substitutions = {}
for image, variable in images.items():
    function, count = re.subn(r"\b" + image + r"\s*\[\s*pix\s*\]", variable, function)
    assert count == 1, (image, "production write count changed", count)
    substitutions[image] = count
sky_constant = re.search(r"public static const float3 SKY_SPEC_ALBEDO\s*=\s*[^;]+;", core)
assert sky_constant, "Real sky specular default was not found"

harness = """
#define CAUSTICA_PSR 1
RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;
struct SpecSurface { float3 normal; float3 camRel; float3 biasNormal; float3 motionPrev; };
struct TestWorldPush {
    float4x4 curViewProj;
    float4x4 prevViewProj;
    float3 camDelta;
    uint flags;
    float4 fogFeatures;
};
static TestWorldPush worldPush;
static SpecSurface gv_spec;
static bool gv_primaryOpaqueLod=false;
static bool gv_primaryWaterLod=false;
static bool gv_primaryNativeSurface=false;
static float3 gv_normal, gv_albedo;
static float gv_rough;
static bool gv_transmittedMirrorApplied;
static bool gv_tirApplied;
static float3 gv_transmittedSpecAlbedo;
static float4 capturedNormal, capturedAlbedo, capturedSpecAlbedo;
static float2 capturedMotion, capturedSpecMotion;
static float capturedDepth;
static float4 capturedProtection;
static float capturedDisocclusion;
static uint gv_psrReason;
static const uint PSR_TIR_PREVIOUS_PATH=28u;
""" + "\n".join(extract_function(production, "public struct "+name)+";" for name in
                ("PhysicalGuideProjection","RrVirtualProjection")) + """
static PhysicalGuideProjection gv_physicalProjection;
static RrVirtualProjection gv_virtualProjection;
""" + sky_constant.group() + """
float2 resolveSpecularGuides(SpecSurface surface, float3 primaryDir,
        float2 size, float spread, out float3 albedo) {
    albedo = SKY_SPEC_ALBEDO;
    return float2(0.0, 0.0);
}
""" + extract_function(production, "public float glassDisocclusionMask(") + "\n" + (
    extract_function(guide_math, "public float2 reflectionGuideMotion(") + "\n" + function
) + """
[shader("compute")]
[numthreads(1, 1, 1)]
void dhProtectionTests(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float4 first = cases[i * 4];
    float4 ordinaryHit = cases[i * 4 + 1];
    float4 ordinaryNormal = cases[i * 4 + 2];
    float4 previousHit = cases[i * 4 + 3];
    gv_spec.normal = first.xyz;
    gv_spec.biasNormal = first.xyz;
    gv_spec.camRel = ordinaryHit.xyz;
    gv_spec.motionPrev = float3(0);
    worldPush.flags = uint(first.w);
    worldPush.curViewProj = float4x4(
            1, 0, 0, 0,
            0, 1, 0, 0,
            0, 0, 0, 0.1,
            0, 0, -1, 0);
    worldPush.prevViewProj = worldPush.curViewProj;
    worldPush.camDelta = float3(0.0, 0.0, 0.0);
    gv_physicalProjection.position = ordinaryHit.xyz;
    gv_physicalProjection.previousPosition = previousHit.xyz;
    gv_physicalProjection.reprojectEndpoint = ordinaryHit.w > 0.5;
    gv_physicalProjection.objectMotion = float3(0);
    gv_virtualProjection.sky = previousHit.w > 0.5 && previousHit.w < 1.5;
    gv_transmittedMirrorApplied = previousHit.w > 1.5 && previousHit.w < 2.5;
    gv_tirApplied = previousHit.w > 2.5;
    gv_transmittedSpecAlbedo = float3(0.25);
    gv_virtualProjection.valid = gv_virtualProjection.sky || gv_transmittedMirrorApplied || gv_tirApplied;
    gv_virtualProjection.position = ordinaryHit.xyz;
    gv_virtualProjection.previousPosition = previousHit.xyz;
    if (gv_transmittedMirrorApplied || gv_tirApplied) gv_virtualProjection.previousPosition.x += 0.5;
    if (gv_virtualProjection.valid) {
        // The physical hit, previous position and displacement must not
        // leak into the selected virtual tuple or the e-15 entry motion.
        gv_physicalProjection.position += float3(10,-3,1);
        gv_physicalProjection.previousPosition += float3(-9,2,4);
        gv_physicalProjection.objectMotion = float3(7,8,9);
    } else {
        gv_virtualProjection.position = float3(8,9,1);
        gv_virtualProjection.previousPosition = float3(1,2,3);
    }
    if (gv_virtualProjection.sky) {
        worldPush.camDelta=float3(25,-10,5);
        worldPush.prevViewProj[0][3]=100;
    }
    gv_normal = ordinaryNormal.xyz;
    gv_rough = ordinaryNormal.w;
    gv_albedo = float3(0.5, 0.5, 0.5);
    capturedNormal = capturedAlbedo = capturedSpecAlbedo = float4(-7.0);
    capturedMotion = capturedSpecMotion = float2(-7.0);
    capturedDepth = -7.0; capturedProtection = float4(-7.0);
    capturedDisocclusion = -7.0;
    worldPush.fogFeatures.w=0.0; gv_psrReason=0u;
    writeGuides(int2(i, 0), float3(0, 0, -1), float2(0, 0), float2(1920, 1080), 0.001);
    // Existing regression cases must still write zero with the experiment off.
    if (capturedDisocclusion!=0.0) capturedDepth=-999.0;
    results[i * 5] = float4(capturedProtection.w, capturedDepth, capturedSpecAlbedo.x, capturedNormal.z);
    results[i * 5 + 1] = capturedNormal;
    results[i * 5 + 2] = capturedAlbedo;
    results[i * 5 + 3] = capturedSpecAlbedo;
    results[i * 5 + 4] = float4(capturedMotion, capturedSpecMotion);
    // On the e-15 reason the current depth and surface attributes remain,
    // while the TIR path writes the foreground entry motion.
    worldPush.fogFeatures.w=4096.0;
    gv_psrReason=28u;
    writeGuides(int2(i, 0), float3(0, 0, -1), float2(0, 0), float2(1920, 1080), 0.001);
    float4 expectedMotion=gv_tirApplied ? float4(0.0) : results[i*5+4];
    bool maskOk=capturedDisocclusion==1.0
            && capturedDepth==results[i*5].y
            && all(capturedNormal==results[i*5+1])
            && all(capturedAlbedo==results[i*5+2])
            && all(capturedSpecAlbedo==results[i*5+3])
            && all(float4(capturedMotion,capturedSpecMotion)==expectedMotion);
    gv_psrReason=27u;
    writeGuides(int2(i, 0), float3(0, 0, -1), float2(0, 0), float2(1920, 1080), 0.001);
    if (!maskOk || capturedDisocclusion!=0.0) results[i*5].y=-999.0;
}
"""
SLANG, CPP, DLL = (OUT / name for name in ("actual_write_guides.slang", "actual_write_guides.cpp", "actual_write_guides.dll"))
SLANG.write_text(harness, encoding="utf-8")
subprocess.run([str(SDK / "Bin/slangc.exe"), str(SLANG), "-target", "cpp", "-o", str(CPP)], check=True)
subprocess.run([r"D:/program/mingw64/bin/g++.exe", "-std=c++17", "-O2", "-shared", "-static-libgcc", "-static-libstdc++",
                str(CPP), "-o", str(DLL)], check=True)

# Ordinary guide normals/depth may describe a transmitted destination. The first
# interface is a separate fixture input, with no copied implementation predicate.
scenarios = [
    ("sky", (0, 0, 0), (0, 0, -1e30), (0, 0, 0), False, 0),
    ("opaque", (0, 1, 0), (0, 0, -8), (0, 1, 0), False, 1),
    ("water_destination_sky", (0, 1, 0), (0, 0, -1e30), (0, 0, 0), True, 1),
    ("hand", (0, 0, 1), (0, 0, -0.4), (0, 0, 1), False, 1),
]
rng = random.Random(20261029)
for material in ("opaque", "water_destination_sky", "hand"):
    template = next(case for case in scenarios if case[0] == material)
    for i in range(64):
        normal = [rng.uniform(-1, 1) for _ in range(3)]
        length = math.sqrt(sum(value * value for value in normal))
        normal = tuple(value / length for value in normal)
        scenarios.append((f"{material}_orientation_{i}", normal, template[2], template[3], template[4], 1))
scenarios.extend([
    ("direct_glass_infinity", (0, 0, 1), (0, 0, -1), (0, 0, 0), True, 1),
    ("transmitted_mirror", (0, 0, 1), (0, 0, -8), (0, 0, 1), True, 1),
    ("single_tir", (0, 0, 1), (0, 0, -8), (0, 0, 1), True, 1),
    ("below_normal_boundary", (0.4999, 0, 0), (0, 0, -8), (0, 1, 0), False, 0),
    ("exact_normal_boundary", (0.5, 0, 0), (0, 0, -8), (0, 1, 0), False, 0),
    ("above_normal_boundary", (0.5001, 0, 0), (0, 0, -8), (0, 1, 0), False, 1),
])
flag_cases = [("enabled", 1 << 13), ("disabled", 0), ("neighbor_bit_12", 1 << 12), ("neighbor_bit_14", 1 << 14)]
records, expectations = [], []
for scenario, first, hit, ordinary, refracted, enabled_protection in scenarios:
    for flag_name, flags in flag_cases:
        records.extend([(*first, flags), (*hit, int(refracted)), (*ordinary, 0.5),
                        (*hit, 3 if scenario == "single_tir" else 2 if scenario == "transmitted_mirror" else int(scenario == "direct_glass_infinity"))])
        expectations.append((scenario, flag_name, enabled_protection if flag_name == "enabled" else -7.0))


class F4(ctypes.Structure):
    _fields_ = [(name, ctypes.c_float) for name in ("x", "y", "z", "w")]


class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]


class Globals(ctypes.Structure):
    _fields_ = [("results", ctypes.POINTER(F4)), ("nr", ctypes.c_size_t),
                ("cases", ctypes.POINTER(F4)), ("nc", ctypes.c_size_t)]


inputs = (F4 * len(records))(*(F4(*record) for record in records))
output = (F4 * (len(expectations) * 5))()
state = Globals(output, len(output), inputs, len(inputs))
dispatch = Dispatch((0, 0, 0), (len(expectations), 1, 1))
library = ctypes.CDLL(str(DLL))
entry = library.dhProtectionTests
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry(ctypes.byref(dispatch), None, ctypes.byref(state))
for i, (scenario, flag_name, expected_protection) in enumerate(expectations):
    actual = output[i * 5]
    assert actual.x == expected_protection, (scenario, flag_name, actual.x, expected_protection)
    assert actual.z > 0, (scenario, "positive specular-default fixture did not execute")
    expected_specular = 0.25 if scenario in ("transmitted_mirror", "single_tir") else 0.5
    assert output[i * 5 + 3].x == output[i * 5 + 3].y == output[i * 5 + 3].z == expected_specular
    if scenario in ("transmitted_mirror", "single_tir"):
        mv = output[i*5+4]
        assert mv.x != 0 and mv.x == mv.z and mv.y == mv.w, scenario
    assert all(math.isfinite(value) for row in output[i * 5:i * 5 + 5]
               for value in (row.x, row.y, row.z, row.w)), (scenario, "nonfinite guide output")
    if scenario in ("sky", "water_destination_sky"):
        assert 0 <= actual.y < 1e-20, (scenario, "ordinary guide depth must be sky")
        assert tuple(getattr(output[i * 5 + 1], axis) for axis in ("x", "y", "z")) == (0, 0, 0)
    if scenario == "direct_glass_infinity":
        assert actual.y == 0 and output[i*5+4].x == 0 and output[i*5+4].y == 0, scenario
assert SOURCE.read_text(encoding="utf-8") == production, "Production source changed during the test; rerun"
report = {
    "status": "passed",
    "cases": len(expectations),
    "scenarios": len(scenarios),
    "flag_variants": len(flag_cases),
    "random_seed": 20261029,
    "random_foreground_orientations": 192,
    "production_function": "shaders/world/guides.slang::writeGuides",
    "production_function_sha256": hashlib.sha256(actual_function.encode()).hexdigest(),
    "image_lvalue_substitutions": substitutions,
    "resolver_stub": "actual SKY_SPEC_ALBEDO constant; positive .5 for every case",
    "generated_artifacts": [SLANG.name, CPP.name, DLL.name, "results.json"],
    "scope": "actual production guide function and flag gating; GPU integration/game appearance unverified",
}
(OUT / "results.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
print(json.dumps(report, indent=2))
