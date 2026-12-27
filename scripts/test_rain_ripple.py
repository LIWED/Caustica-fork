"""Compile and execute the production Slang rain impact field on the CPU."""
import ctypes
import math
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "build/rain-ripple-tests"
OUT.mkdir(parents=True, exist_ok=True)
SDK = Path(os.environ["VULKAN_SDK"])
source_path = ROOT / "shaders/world/rain_surface.slang"
baseline = OUT / "rain-surface-baseline.slang"
if "--capture-baseline" in sys.argv:
    baseline.write_text(source_path.read_text(encoding="utf-8"), encoding="utf-8")
source = (baseline if "--baseline" in sys.argv else source_path).read_text(encoding="utf-8")
test = (ROOT / "src/test/slang/rain_ripple_test.slang").read_text(encoding="utf-8")
if "--baseline" in sys.argv:
    test = test[:test.index("void rainRippleInvariants")]
    test = test[:test.rfind('[shader("compute")]')]
# math imports ray-tracing globals that the C++ backend cannot represent. The impact
# field only needs its PCG helper, extracted verbatim from the production source.
math_source = (ROOT / "shaders/world/math.slang").read_text(encoding="utf-8")
pcg = re.search(r"public uint pcg\(inout uint s\) \{.*?\n\}", math_source, re.S).group(0)
harness = OUT / "rain-ripple-test.slang"
water = (ROOT / "shaders/world/water.slang").read_text(encoding="utf-8")
# The tested surface-wave functions end before physical caustics, which refer to
# ray-tracing frame bindings. Execute their production source verbatim as well.
water = water[:water.index("// ---- Water caustics.")]
water = water.replace("import world_core;", "").replace("import rain_surface;", "")
# The current surface samples a periodic 3D texture. Bind the same atlas
# and CPU sampler as the air/water tests instead of a null GPU sampler.
adapter = (ROOT / "src/test/slang/air_volume_test.slang").read_text(encoding="utf-8")
adapter = adapter[adapter.index("RWStructuredBuffer<float4> results;"):adapter.index("// PRODUCTION_PACKETS")]
test = test.replace("RWStructuredBuffer<float4> results;", "")
packets = (ROOT / "shaders/world/water_packets.slang").read_text(encoding="utf-8")
water = water.replace("import water_packets;", packets[packets.index("float4 waterBand("):])
# Exercise the exact photon and surface gradient with the real wave texture.
# Only the BDA ripple sampler is replaced, with a known current/previous impulse.
if "--baseline" not in sys.argv:
    hp = (ROOT / "shaders/world/hpwater.slang").read_text(encoding="utf-8")
    photon = (ROOT / "shaders/world/hpwater_caustic.comp.slang").read_text(encoding="utf-8")
    assert "hpWaterSurfaceGrad(" in photon and "hpWaterCausticBand(" not in hp
    water += """
struct TestWaterState { uint waterSystem; };
static TestWaterState worldPush;
public struct HpWaterConfig { public uint64_t waveCurrAddr; public uint64_t wavePrevAddr; public float2 prevSimOrigin;
                       public float4 simOrigin; public float4 simParams;
                       public uint64_t heightAddr; public int2 heightOrigin; };
RWStructuredBuffer<float2> testHeights;
float hpWaterSampleWaveHeight(uint64_t addr, float4 origin, float2 pos, float strength) {
    return 0.008 * strength * sin(pos.x + 1.3 * pos.y + float(addr));
}
static const float HPWATER_MAX_SLOPE = .44;
float4 waterFieldSample(float3 uv) { return waveTexel(uv); }
float2 hpWaterSampleWaveGrad(uint64_t addr, float4 origin, float2 pos, float strength) {
    return addr == 1 ? float2(.02, -.01)*strength : float2(0.0);
}
"""
    water += hp[hp.index("float4 hpWaterFourierBand("):hp.index("// View-aware HPWater")]
    water += hp[hp.index("float3 hpWaterShapeCaustic("):hp.index("// Outside the photon atlas")]
    types = (ROOT / "shaders/world/hpwater_types.slang").read_text(encoding="utf-8")
    water += types[types.index("public static const int HPWATER_HEIGHT_SIZE"):types.index("public bool hpWaterActive")]
    mesh = hp[hp.index("public float hpWaterVertexHeight"):hp.index("// ---- HPWater 2-Cascade RGB")]
    # Substitute CPU storage for the buffer device address, not the intersection math.
    mesh = mesh.replace("ConstPtr<float2> heights = ConstPtr<float2>(cfg.heightAddr);", "")
    water += mesh.replace("heights[", "testHeights[")

core = (ROOT / "shaders/world/world_core.slang").read_text(encoding="utf-8")
pi = re.search(r"public static const float PI = .*?;", core).group(0)
previous_wrapper = ("float3 testedRainPreviousNormal(float3 n, float3 currentOffset, float3 oldOffset) { "
                    + ("return rainPreviousNormal(n, currentOffset, oldOffset);" if "rainPreviousNormal(" in source
                       else "return n;") + " }")
harness.write_text(source.replace("module rain_surface;", "").replace("import math;", pcg)
                   + "\n" + pi + "\n" + previous_wrapper + "\n" + adapter
                   + "\n" + (water if "--baseline" not in sys.argv else "")
                   + "\n" + test, encoding="utf-8")
cpp = OUT / "rain-ripple-test.cpp"
dll = OUT / "rain-ripple-test.dll"
subprocess.run([str(SDK / "Bin/slangc.exe"), str(harness), "-I", str(ROOT / "shaders/world"),
                "-target", "cpp", "-o", str(cpp)], check=True)
subprocess.run(["D:/program/mingw64/bin/g++.exe", "-std=c++17", "-O2", "-shared",
                "-static-libgcc", "-static-libstdc++", str(cpp), "-o", str(dll)], check=True)


class Float4(ctypes.Structure):
    _fields_ = [(name, ctypes.c_float) for name in ("x", "y", "z", "w")]


class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]


class Globals(ctypes.Structure):
    _fields_ = [("data", ctypes.POINTER(Float4)), ("count", ctypes.c_size_t),
                ("spectrum", ctypes.POINTER(ctypes.c_uint32)), ("texels", ctypes.c_size_t),
                ("height_grid", ctypes.POINTER(ctypes.c_float)), ("vertices", ctypes.c_size_t)]


count = 65536
values = (Float4 * count)()
atlas = (ROOT / "src/main/resources/caustica/rt/waves.bin").read_bytes()
texels = (ctypes.c_uint32 * (128 * 128 * 64)).from_buffer_copy(atlas)
height_grid = (ctypes.c_float * (count * 2))()
globals_ = Globals(values, count, texels, len(texels), height_grid, count)
dispatch = Dispatch((0, 0, 0), (count, 1, 1))
library = ctypes.CDLL(str(dll))
entry = library.rainRippleSamples
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry.restype = None


def check_timeline():
    timeline = library.rainImpactTimeline
    timeline.argtypes = entry.argtypes
    timeline.restype = None
    timeline(ctypes.byref(dispatch), None, ctypes.byref(globals_))
    births = [sum(v.x for v in values[b * 1024:(b + 1) * 1024]) for b in range(64)]
    active = [sum(v.y for v in values[b * 1024:(b + 1) * 1024]) for b in range(64)]
    mean = sum(births) / len(births)
    cv = math.sqrt(sum((x - mean) ** 2 for x in births) / len(births)) / mean
    print(f"Impact timeline: empty bins={sum(x == 0 for x in births)}/64; "
          f"birth CV={cv:.4f}; active range={min(active):.0f}-{max(active):.0f}")
    assert min(births) > 0, "Whole-area rain births stop between global batches"
    assert cv < 0.38, "Rain births are concentrated into synchronized waves"
    assert max(active) < min(active) * 1.25, "Active ring population pulses across the scene"


if "--timeline-only" in sys.argv:
    check_timeline()
    sys.exit(0)

def check_seams():
    probe = library.rainRippleSeamConvergence
    probe.argtypes, probe.restype = entry.argtypes, None
    probe(ctypes.byref(dispatch), None, ctypes.byref(globals_))
    peak = max(values, key=lambda v: v.x)
    print(f"Seam peak: gap={peak.x:.9f}; half={peak.y:.9f}; quarter={peak.z:.9f}; bend={peak.w:.9f}")
    print(f"Seam maxima: gap={max(v.x for v in values):.9f}; half={max(v.y for v in values):.9f}; quarter={max(v.z for v in values):.9f}; bend={max(v.w for v in values):.9f}")
    gap = max(v.x for v in values)
    # A steep continuous slope shrinks with the sample interval; a cell replacement jump
    # does not. The second difference also catches smaller jumps away from the peak slope.
    assert max(v.y for v in values) < max(gap * 0.65, 1e-7), "Cell edge jump does not shrink with the sample interval"
    assert max(v.z for v in values) < max(gap * 0.40, 1e-7), "Cell edge discontinuity persists at quarter spacing"
    assert max(v.w for v in values) < 5e-6, "A cell edge replaces rather than smoothly accumulates neighbouring impacts"


if "--seam-probe" in sys.argv:
    check_seams()
    sys.exit(0)

entry(ctypes.byref(dispatch), None, ctypes.byref(globals_))
seam = max(v.y for v in values)
peak = max(v.x for v in values)
inactive = sum(v.x == 0.0 for v in values) / count
light = sum(v.w > 1e-6 for v in values)
heavy = sum(v.x > 1e-6 for v in values)
print(f"{count} production samples: max slope={peak:.6f}; boundary delta={seam:.6f}; "
      f"inactive fraction={inactive:.3f}; light/heavy active={light}/{heavy}")
assert all(math.isfinite(a) for v in values for a in (v.x, v.y, v.z, v.w)), "nonfinite rain normal"
assert max(v.z for v in values) == 0.0, "dry/zero strength must return exactly zero"
# Dense overlapping rings can have a larger legitimate slope derivative. The shrinking-interval
# continuity check below distinguishes that from the old finite cell-boundary replacement jump.
assert inactive > 0.35, "impact rings must have compact footprints and inactive intervals"
assert peak > 0.02 and peak <= 0.08501, "small clear rain rings require bounded visible slopes"
assert light < heavy * 0.4, "rain amount must reduce impact density as well as amplitude"
print("PASS: finite bounded normals, exact dry zero, spatial continuity, compact impacts, rain density")


def run(entry_name):
    other = getattr(library, entry_name)
    other.argtypes = entry.argtypes
    other.restype = None
    other(ctypes.byref(dispatch), None, ctypes.byref(globals_))
    return values


run("rainRippleInvariants")
period_error = max(v.x for v in values)
print(f"4096m/3600s period delta={period_error:.6f}; larger-neighbour oracle error="
      f"{max(v.y for v in values):.6f}")
assert period_error < 0.004, "world/time periodic seeds changed the impact pattern"
assert max(v.y for v in values) < 1e-6, "3x3 lookup omitted a neighbouring ring"
assert max(v.z for v in values) == 0.0, "sheltered surfaces must return exactly zero"
assert max(v.w for v in values) == 0.0, "unresolved ring detail must be filtered away"


def smoothstep(a, b, x):
    q = max(0.0, min(1.0, (x - a) / (b - a)))
    return q * q * (3.0 - 2.0 * q)


def height(radius, age, footprint):
    if age <= 0 or age >= 0.72:
        return 0.0
    width = max(0.038, footprint * 0.8)
    q = (radius - age * 0.72) / width
    if abs(q) >= 1:
        return 0.0
    envelope = smoothstep(0, 0.08, age) * (1 - smoothstep(0.40, 0.72, age))
    lod = 1 - smoothstep(0.025, 0.13, footprint)
    return 0.002 * (1 - q * q) ** 3 * envelope * lod * (0.038 / width)


run("rainImpactProfile")
profile_error = 0.0
for v in values:
    # Independent finite-difference height oracle for the production normal slope.
    h = 1e-5
    expected = -(height(v.x + h, v.y, v.z) - height(v.x - h, v.y, v.z)) / (2 * h)
    profile_error = max(profile_error, abs(expected - v.w))
assert profile_error < 2e-6, "ring normal is not the derivative of its compact expanding height"
birth_peak = max(abs(v.w) for v in values if v.y < 0.02)
late_peak = max(abs(v.w) for v in values if v.y > 0.70)
assert birth_peak < 0.015 and late_peak < 0.002, "impact birth/death is discontinuous"
for age_min, age_max in ((0.14, 0.17), (0.33, 0.36)):
    near = [v for v in values if age_min < v.y < age_max and v.z == 0]
    peak_sample = max(near, key=lambda v: abs(v.w))
    assert abs(peak_sample.x - 0.72 * peak_sample.y) < 0.02, "ring does not travel outwards"
print(f"PASS: compact expanding height derivative oracle error={profile_error:.8f}, smooth birth/death")

run("fillHpWaterHeights")
run("compareHpWaterHeights")
assert all(v.x < 1e-6 and v.y < 1e-6 for v in values), "cached hit or motion mismatch"
assert count // 2 < sum(v.z for v in values) < count, "exercise both cache and fallback"
assert max(v.w for v in values) > .001, "motion test must be non-trivial"
print("PASS: 65536 cached and fallback water intersections with previous-frame motion")
run("photonSurfaceInvariants")
assert max(v.x for v in values) < 1e-6, "photon and surface wind slope mismatch"
assert max(v.y for v in values) < 1e-6, "physical wake is not added once"
assert max(v.z for v in values) < 1e-6, "flat water must preserve neutral photon energy"
assert all(1 <= v.w <= 4.501 for v in values), "unbounded photon peak"
print("PASS: shared HPWater and 0.5 photon slope, wake, flat energy and peak bounds")

run("rainWaterSurfaceInvariants")
assert max(v.x for v in values) == 0.0, "dry/sheltered wave behavior changed"
assert max(v.y for v in values) < 1e-6, "previous rain impact normal was approximated rather than evaluated"
assert max(v.z for v in values) == 0.0, "rain perturbed upright fluid faces"
assert max(v.w for v in values) > 0.02, "zero ordinary wave strength suppressed exposed rain impacts"
print("PASS: dry/sheltered wave preservation, exact previous impact phase, side faces, rain without water waves")

run("rainPuddlePreviousNormal")
assert max(v.x for v in values) < 1e-6, "puddle guide reused current ripple normal for the previous phase"
print("PASS: previous puddle normal reconstructs the unit base and evaluates the previous impact phase")

run("rainAnchorInvariants")
assert max(v.x for v in values) == 0.0, "full world anchor lost fractional hit position"
assert max(v.y for v in values) == 0.0, "puddle and water impact domains disagree at the world border"
assert max(v.z for v in values) < 0.001, "terrain origin rebase changes anchored impact seeds"
print(f"PASS: world-border puddle/water domain agreement, terrain rebase delta={max(v.z for v in values):.8f}")

if "--baseline" not in sys.argv:
    check_seams()
    check_timeline()
