"""Execute production Slang volume-cloud math and independent numerical oracles."""
import ctypes
import itertools
import json
import math
import os
from pathlib import Path
import random
import subprocess

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "build" / "volume-cloud-math-tests"
OUT.mkdir(parents=True, exist_ok=True)
SDK = Path(os.environ["VULKAN_SDK"])
CPP, DLL = OUT / "cloud-math.cpp", OUT / "cloud-math.dll"
CPP.unlink(missing_ok=True)
DLL.unlink(missing_ok=True)
subprocess.run([str(SDK / "Bin/slangc.exe"),
                str(ROOT / "src/test/slang/volume_cloud_math_test.slang"),
                "-I", str(ROOT / "shaders/world"), "-target", "cpp", "-o", str(CPP)], check=True)
subprocess.run(["D:/program/mingw64/bin/g++.exe", "-std=c++17", "-O2", "-shared",
                "-static-libgcc", "-static-libstdc++", str(CPP), "-o", str(DLL)], check=True)


class Float4(ctypes.Structure):
    _fields_ = [(name, ctypes.c_float) for name in ("x", "y", "z", "w")]


class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]


class Globals(ctypes.Structure):
    _fields_ = [("data", ctypes.POINTER(Float4)), ("count", ctypes.c_size_t)]


def f32(value):
    return ctypes.c_float(value).value


def smoothstep(lo, hi, value):
    x = min(1.0, max(0.0, (value - lo) / (hi - lo)))
    return x * x * (3.0 - 2.0 * x)


def slab_oracle(y, dy, bottom, height, limit):
    cap = min(max(limit, 0.0), 16384.0)
    if height <= 0.0 or cap <= 0.0:
        return False, 0.0, 0.0
    if dy == 0.0:
        return bottom <= y <= bottom + height, 0.0, cap
    # Intersect all four half-space/time constraints, independently of traversal order.
    endpoints = sorted(((bottom - y) / dy, (bottom + height - y) / dy))
    near_t, far_t = max(endpoints[0], 0.0), min(endpoints[1], cap)
    return far_t > near_t, near_t, far_t


rng = random.Random(0xC10D)
intervals = list(itertools.product(
    (-100.0, 99.0, 100.0, 100.5, 150.0, 199.5, 200.0, 201.0, 400.0),
    (-1.0, -0.1, -0.00001, 0.0, 0.00001, 0.1, 1.0),
    (-1.0, 0.0, 1.0, 50.0, 100.0, 200.0, 16384.0, 32000.0)))
# Translate the slab and ray together to exercise rebased and negative world heights.
intervals += [(y - 512.0, dy, limit) for y, dy, limit in intervals[:]]
cases = []
for i, (y, dy, limit) in enumerate(intervals):
    bottom = 100.0 if i < len(intervals) // 2 else -412.0
    height = (0.0, -1.0, 100.0)[i % 3] if i % 13 == 0 else 100.0
    quality = i % 3
    requested = (-10.0, 0.0, 7.9, 8.0, 9.5, 16.0, 24.0, 64.0, 100.0)[i % 9]
    steps = (1, 2, 4, 8, 12, 24, 40, 64)[i % 8]
    density = (-1.0, 0.0, 0.001, 0.25, 0.5, 1.0)[i % 6]
    extinction = (-0.5, 0.0, 0.001, 0.05, 0.5)[i % 5]
    distance = (-1.0, 0.0, 1.0, 10.0, 100.0, 10000.0)[(i // 7) % 6]
    source = 2.4
    u = (0.0, 1.0, 0.5, 0.25, 0.75, rng.random())[i % 6]
    v = (0.0, 1.0, 0.5, 0.001, 0.999, rng.random())[(i // 3) % 6]
    profile_h = -0.1 + (i % 121) * 0.01
    vectors = ((y, dy, bottom, height), (limit, quality, requested, steps),
               (density, extinction, distance, source), (u, v, profile_h, 0.0))
    cases.append(tuple(tuple(map(f32, vector)) for vector in vectors))

values = (Float4 * (len(cases) * 4))()
for i, case in enumerate(cases):
    for j, vector in enumerate(case):
        values[i * 4 + j] = Float4(*vector)
globals_ = Globals(values, len(values))
dispatch = Dispatch((0, 0, 0), (len(cases), 1, 1))
entry = ctypes.CDLL(str(DLL)).volumeCloudMathTests
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry.restype = None
entry(ctypes.byref(dispatch), None, ctypes.byref(globals_))
max_beer_error = max_direction_error = 0.0
for i, (a, b, c, d) in enumerate(cases):
    interval, energy, direction, uv = values[i*4:i*4+4]
    # Independent double-precision Green kernel, including empty segments.
    field = 0.0
    depth = 0.0
    for value, scale, span, radius in zip(c, (.03, .03, .00001), (12, 24, 48), (6, 24, 60)):
        sigma = max(value, 0.0) * scale
        delta = sigma * span
        mid = depth + 0.5 * delta
        field += (.999 * sigma * delta / radius * math.exp(-.001 * depth)
                  * math.exp(-math.sqrt(.003) * mid) * -math.expm1(-.2 * mid))
        depth += delta
    assert uv.w >= 0 and abs(uv.w - field) <= 1e-10 + field * 2e-5, ("phi_fwd", i, uv.w, field)
    expected_hit, expected_near, expected_far = slab_oracle(*a, b[0])
    assert bool(interval.z) == expected_hit, ("slab classification", i, a, b[0], interval.z)
    if expected_hit:
        for actual, expected in ((interval.x, expected_near), (interval.y, expected_far)):
            assert abs(actual - expected) <= max(0.003, abs(expected) * 2e-6), ("slab bounds", i)
    expected_profile = smoothstep(0.0, 0.10, d[2]) * (1.0 - smoothstep(0.68, 1.0, d[2]))
    assert abs(interval.w - expected_profile) < 2e-6, ("height profile", i)
    tau = max(c[0], 0.0) * max(c[1], 0.0) * max(c[2], 0.0)
    expected_t = math.exp(-tau)
    expected_l = c[3] * -math.expm1(-tau)
    error = max(abs(energy.x - (1.0 - expected_t)), abs(energy.y - expected_t),
                abs(energy.z - expected_l))
    max_beer_error = max(max_beer_error, error)
    assert error < 1e-5, ("Beer-Lambert/energy versus steps", i, error)
    assert 0.0 <= energy.x <= 1.0 and 0.0 <= energy.y <= 1.0, ("bounded transmittance", i)
    cap = (12, 24, 40)[int(b[1])]
    budget = min(cap, max(8, int(b[2])))
    assert energy.w == budget, ("quality budget", i)
    low, high = (budget * 3) // 4, budget // 4
    assert low >= 6 and high >= 2 and low + high <= budget, ("two-deck total budget", i)
    phi, theta = (d[0] - 0.5) * math.tau, d[1] * math.pi
    expected_dir = (math.cos(phi) * math.sin(theta), math.cos(theta), math.sin(phi) * math.sin(theta))
    dir_error = max(abs(actual - expected) for actual, expected in
                    zip((direction.x, direction.y, direction.z), expected_dir))
    max_direction_error = max(max_direction_error, dir_error)
    assert dir_error < 2e-6 and direction.w < 2e-5 and abs(uv.z - 1.0) < 2e-6, ("sky UV/seam roundtrip", i)
    assert all(math.isfinite(value) for row in (interval, energy, direction, uv)
               for value in (row.x, row.y, row.z, row.w)), ("nonfinite output", i)
print(f"PASS: {len(cases)} production-Slang cases; phi_fwd, horizontal/inside/outside/slab clipping, "
      f"rebasing, reversed rays, profile, budget bounds and sky UV seam/roundtrip")
print(f"Uniform-medium energy error <= {max_beer_error:.8f} across 1–64 steps; "
      f"sky direction error <= {max_direction_error:.8f}")

# Hold source energy fixed and vary only orientation, height and occlusion.
heights = (0., .04, .13, .28, .53, 1.)
inputs = list(itertools.product((0., .25, 1., 4.), (-.5, 0., 1.), (0., .1, .75, 10.), heights))
output = (Float4 * len(inputs))(*(Float4(*v) for v in inputs))
boundary = ctypes.CDLL(str(DLL)).cloudBoundaryTests
boundary.argtypes = entry.argtypes
boundary.restype = None
params = Globals(output, len(output))
groups = Dispatch((0, 0, 0), (len(output), 1, 1))
boundary(ctypes.byref(groups), None, ctypes.byref(params))
for i, ((slope_x, _, _, h), row) in enumerate(zip(inputs, output)):
    assert 0 < row.w < row.x <= row.y <= 1, ("boundary lighting", i)
    assert row.z == 1, "thin edges should be unaffected"
    if slope_x > 0:
        assert row.x < row.y, "backlighting should reduce diffuse input"
    if h > 0:
        assert output[i-1].x <= row.x, "base brighter than the top"
    if h == .53:
        assert row.x > output[i-4].x, "missing base attenuation"
print(f"PASS: {len(inputs)} HPC2 slope, sun angle, local height and occlusion cases")

# Verify the actual compiler ABI used by the Java 16-byte compute push writer.
reflection = OUT / "cloud-environment.json"
subprocess.run([str(SDK / "Bin/slangc.exe"), str(ROOT / "shaders/world/cloud_environment.comp.slang"),
                "-target", "spirv", "-profile", "spirv_1_5", "-matrix-layout-column-major",
                "-DCLOUD_DESCRIPTOR_SET=0", "-reflection-json", str(reflection),
                "-o", str(OUT / "cloud-environment.spv")], check=True)
reflected = json.loads(reflection.read_text(encoding="utf-8"))
push = next(p for p in reflected["parameters"] if p["name"] == "cloudPc")["type"]
assert push["elementVarLayout"]["binding"]["size"] == 16
fields = {f["name"]: (f["binding"]["offset"], f["binding"]["size"])
          for f in push["elementType"]["fields"]}
assert fields == {"worldPushAddr": (0, 8), "frameIndex": (8, 4), "historyValid": (12, 4)}, fields
assert reflected["entryPoints"][0]["threadGroupSize"] == [8, 8, 1]
print("PASS: cloud compute push ABI 16 bytes, offsets 0/8/12; workgroup 8x8")

for stage in ("cloud_weather", "cloud_shadow", "cloud_openings", "cloud_light", "cloud_view", "cloud_resolve"):
    reflection = OUT / (stage + ".json")
    subprocess.run([str(SDK / "Bin/slangc.exe"), str(ROOT / "shaders/world" / (stage + ".comp.slang")),
                    "-target", "spirv", "-profile", "spirv_1_5", "-matrix-layout-column-major",
                    "-DCLOUD_DESCRIPTOR_SET=0", "-reflection-json", str(reflection),
                    "-o", str(OUT / (stage + ".spv"))], check=True)
    reflected = json.loads(reflection.read_text(encoding="utf-8"))
    params = {p["name"]: p for p in reflected["parameters"]}
    if stage == "cloud_light":
        push = params["lightPc"]["type"]
        size = 8
        offsets = {"worldPushAddr": 0}
        bindings = {"volumeCloudNoise": 0, "cloudWeatherMap": 8, "cloudLightOut": 13, "cloudDetailNoise": 14, "cloudTowerModel": 15}
    elif stage == "cloud_shadow":
        push = params["shadowPc"]["type"]
        size = 8
        offsets = {"worldPushAddr": 0}
        bindings = {"volumeCloudNoise": 0, "cloudWeatherMap": 8, "cloudShadowOut": 11}
    elif stage == "cloud_openings":
        push = params["openingPc"]["type"]
        size = 8
        offsets = {"worldPushAddr": 0}
        bindings = {"volumeCloudNoise": 0, "cloudWeatherMap": 8, "cloudShadowMap": 10, "openingOut": 19}
    elif stage == "cloud_weather":
        push = params["weatherPc"]["type"]
        size = 8
        offsets = {"worldPushAddr": 0}
        bindings = {"volumeCloudNoise": 0, "weatherOut": 9}
    else:
        push = params["screenPc"]["type"]
        size = 32
        offsets = {"worldPushAddr": 0, "size": 8, "previousJitter": 16, "elapsed": 24, "valid": 28}
        bindings = {"cameraCloud": 4, "cloudBlocks": 6, "cloudDistances": 7}
        bindings.update({"volumeCloudNoise": 0, "cloudWeatherMap": 8, "cloudShadowMap": 10, "cloudLightVolume": 12, "cloudDetailNoise": 14, "cloudTowerModel": 15, "cloudTowerClearance": 16}
                        if stage == "cloud_view" else {"previousCloud": 5})
    assert push["elementVarLayout"]["binding"]["size"] == size
    assert {f["name"]: f["binding"]["offset"] for f in push["elementType"]["fields"]} == offsets
    if stage in ("cloud_shadow", "cloud_light", "cloud_view"):
        bindings["cloudTypeProfiles"] = 17
    for name, index in bindings.items():
        binding = params[name]["binding"]
        assert binding.get("space", 0) == 0 and binding["index"] == index, (name, binding)
    assert reflected["entryPoints"][0]["threadGroupSize"] == [8, 8, 1]
    print("PASS:", stage, f"{size}-byte push layout, descriptor slots and 8x8 groups")
