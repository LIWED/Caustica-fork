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
core = (ROOT / "shaders/world/world_core.slang").read_text(encoding="utf-8")
pi = re.search(r"public static const float PI = .*?;", core).group(0)
previous_wrapper = ("float3 testedRainPreviousNormal(float3 n, float3 currentOffset, float3 oldOffset) { "
                    + ("return rainPreviousNormal(n, currentOffset, oldOffset);" if "rainPreviousNormal(" in source
                       else "return n;") + " }")
harness.write_text(source.replace("module rain_surface;", "").replace("import math;", pcg)
                   + "\n" + pi + "\n" + previous_wrapper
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
    _fields_ = [("data", ctypes.POINTER(Float4)), ("count", ctypes.c_size_t)]


count = 65536
values = (Float4 * count)()
globals_ = Globals(values, count)
dispatch = Dispatch((0, 0, 0), (count, 1, 1))
library = ctypes.CDLL(str(dll))
entry = library.rainRippleSamples
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry.restype = None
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
assert seam < 0.0001, "crossing a world cell boundary replaces rather than accumulates impacts"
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
    q = (radius - age * 0.55) / width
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
    assert abs(peak_sample.x - 0.55 * peak_sample.y) < 0.02, "ring does not travel outwards"
print(f"PASS: compact expanding height derivative oracle error={profile_error:.8f}, smooth birth/death")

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
