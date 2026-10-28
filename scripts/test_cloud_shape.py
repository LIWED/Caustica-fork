"""Run production Slang cloud shape math against independent geometry checks."""
import ctypes
import itertools
import math
import os
from pathlib import Path
import random
import subprocess

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "build/cloud-shape-tests"
OUT.mkdir(parents=True, exist_ok=True)
SDK = Path(os.environ["VULKAN_SDK"])
CPP, DLL = OUT / "cloud-shape.cpp", OUT / "cloud-shape.dll"
CPP.unlink(missing_ok=True)
DLL.unlink(missing_ok=True)
subprocess.run([str(SDK / "Bin/slangc.exe"), str(ROOT / "src/test/slang/cloud_shape_test.slang"),
                "-I", str(ROOT / "shaders/world"), "-target", "cpp", "-o", str(CPP)], check=True)
subprocess.run(["D:/program/mingw64/bin/g++.exe", "-std=c++17", "-O2", "-shared",
                "-static-libgcc", "-static-libstdc++", str(CPP), "-o", str(DLL)], check=True)


class Float4(ctypes.Structure):
    _fields_ = [(name, ctypes.c_float) for name in ("x", "y", "z", "w")]


class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]


class Globals(ctypes.Structure):
    _fields_ = [("data", ctypes.POINTER(Float4)), ("count", ctypes.c_size_t)]


def clamp(v):
    return min(1.0, max(0.0, v))


def smooth(lo, hi, v):
    x = clamp((v - lo) / (hi - lo))
    return x * x * (3.0 - 2.0 * x)


def column(shape, layer):
    r, g, b, _ = map(clamp, shape)
    if layer == 0:
        bottom = .035 + .235 * smooth(.1, .9, g)
        depth = (.48 + .46 * smooth(.2, .85, .65 * r + .35 * b)) * (1 - bottom - .035)
    else:
        bottom = .04 + .26 * g
        depth = (.42 + .44 * b) * (1 - bottom - .04)
    return bottom, depth


def near(actual, expected, label, tolerance=2e-4):
    assert abs(actual - expected) <= tolerance, (label, actual, expected)


rng = random.Random(0xC10D5)
cases = []
for reference, rain, thunder, r, g, b in itertools.product(
        (-384.0, 128.0, 768.0), (-1.0, 0.0, .5, 1.0, 2.0), (0.0, 1.0),
        (0.0, .5, 1.0), (0.0, .5, 1.0), (0.0, .5, 1.0)):
    h = (-.2, 0.0, .05, .10, .50, .68, .84, 1.0, 1.2)[len(cases) % 9]
    cases.append(((reference, rain, thunder, h), (r, g, b, .5)))
for _ in range(512):
    cases.append(((128.0, rng.uniform(-.5, 1.5), rng.uniform(-.5, 1.5), rng.uniform(-.2, 1.2)),
                  tuple(rng.random() for _ in range(4))))
# Representative ordinary clear-sky cloud, including a measurable solid core.
typical_index = len(cases)
cases.append(((128.0, 0.0, 0.0, .5), (.5, .5, .5, .5)))

values = (Float4 * (len(cases) * 7))()
for i, (config, shape) in enumerate(cases):
    values[i * 7] = Float4(*config)
    values[i * 7 + 1] = Float4(*shape)
globals_ = Globals(values, len(values))
dispatch = Dispatch((0, 0, 0), (len(cases), 1, 1))
entry = ctypes.CDLL(str(DLL)).cloudShapeTests
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry.restype = None
entry(ctypes.byref(dispatch), None, ctypes.byref(globals_))

bottoms = {0: [], 1: []}
tops = {0: [], 1: []}
for i, (config, shape) in enumerate(cases):
    # Oracle operates on the f32 inputs actually provided to the shader.
    config = tuple(getattr(values[i * 7], name) for name in ("x", "y", "z", "w"))
    shape = tuple(getattr(values[i * 7 + 1], name) for name in ("x", "y", "z", "w"))
    reference, rain, thunder, h = config
    rain, thunder = clamp(rain), clamp(thunder)
    low = values[i * 7 + 2]
    high = values[i * 7 + 3]
    local = values[i * 7 + 4]
    profile = values[i * 7 + 5]
    expected_bottom = reference - 72 - 24 * rain
    expected_height = 336 + 144 * rain + 96 * thunder
    near(low.x, expected_bottom, "low bottom")
    near(low.y, expected_height, "low envelope thickness")
    near(high.x, expected_bottom + expected_height + 64, "high bottom")
    near(high.y, 128 + 32 * rain, "high envelope thickness")
    assert low.y >= 336, "low cloud remains as thin as the previous 96-block envelope"
    assert high.x - (low.x + low.y) >= 63.999, "global envelopes overlap and invalidate layer order"
    for layer, bounds, actual_bottom, actual_top in ((0, low, local.x, local.y), (1, high, local.z, local.w)):
        bottom_fraction, depth_fraction = column(shape, layer)
        near(bounds.z, bottom_fraction, "column base fraction", 2e-6)
        near(bounds.w, depth_fraction, "column thickness fraction", 2e-6)
        near(actual_bottom, bounds.x + bounds.y * bottom_fraction, "local bottom")
        near(actual_top, bounds.x + bounds.y * (bottom_fraction + depth_fraction), "local top")
        assert bounds.x <= actual_bottom < actual_top < bounds.x + bounds.y, "column escapes ray intersection envelope"
        if reference == 128 and rain == 0 and thunder == 0:
            bottoms[layer].append(actual_bottom)
            tops[layer].append(actual_top)
    expected_profile = smooth(0, .10, h) * (1 - smooth(.68, 1, h))
    near(profile.x, expected_profile, "cloud height profile", 2e-6)
    assert 0 <= profile.x <= 1
    if h <= 0 or h >= 1:
        assert profile.x == 0, "density outside the local cloud column is nonzero"
    for value in (profile.y, profile.z, profile.w):
        assert abs(value) < 2e-4, "terrain rebase alters cloud geometry"
    for row in (low, high, local, profile):
        assert all(math.isfinite(getattr(row, name)) for name in ("x", "y", "z", "w"))

for layer in (0, 1):
    assert max(bottoms[layer]) - min(bottoms[layer]) > (70 if layer == 0 else 25), "cloud bases remain coplanar"
    assert max(tops[layer]) - min(tops[layer]) > (100 if layer == 0 else 35), "cloud tops remain coplanar"
substantial = values[typical_index * 7 + 6].x
assert substantial > 110, ("ordinary clear cloud substantial-density range remains thin", substantial)
print(f"PASS: {len(cases)} production-Slang shape cases; bounded variable bases/tops, weather, non-overlap and rebase invariance")
print(f"Clear low-cloud base range {max(bottoms[0])-min(bottoms[0]):.1f} blocks; "
      f"top range {max(tops[0])-min(tops[0]):.1f}; typical substantial-density height {substantial:.1f}")
