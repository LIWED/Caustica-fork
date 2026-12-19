"""Execute production Slang air integrals and compare against independent double-precision quadrature."""
import ctypes
import math
import os
from pathlib import Path
import random
import re
import subprocess

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "build/air-density-tests"
OUT.mkdir(parents=True, exist_ok=True)
SDK = Path(os.environ["VULKAN_SDK"])
cpp = OUT / "air-density-test.cpp"
dll = OUT / "air-density-test.dll"
subprocess.run([str(SDK / "Bin/slangc.exe"), str(ROOT / "src/test/slang/air_density_test.slang"),
                "-I", str(ROOT / "shaders/world"), "-target", "cpp", "-o", str(cpp)], check=True)
subprocess.run(["D:/program/mingw64/bin/g++.exe", "-std=c++17", "-O2", "-shared",
                "-static-libgcc", "-static-libstdc++", str(cpp), "-o", str(dll)], check=True)


class Float4(ctypes.Structure):
    _fields_ = [(name, ctypes.c_float) for name in ("x", "y", "z", "w")]


class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]


class Globals(ctypes.Structure):
    _fields_ = [("results", ctypes.POINTER(Float4)), ("result_count", ctypes.c_size_t),
                ("cases", ctypes.POINTER(Float4)), ("case_count", ctypes.c_size_t)]


rng = random.Random(241024)
cases = []
# Explicit near-horizontal, centre-crossing, thin-layer, uniform and disabled-medium limits.
for dy in [0.0, 1e-8, -1e-8, 1e-6, -1e-6, 1.0, -1.0]:
    for height in [-192.0, 64.0, 320.0]:
        for thickness in [2.0, 16.0, 128.0]:
            cases.append(((height, dy, 512.0, 0.37), (0.0039, 0.004, 64.0, 4096.0),
                          (0.007, 1.0 / thickness, 64.0, 0.0)))
cases += [((0, 1, 512, 0.5), (0, 0.004, 64, -4096), (0.01, 0.5, 256, 0)),
          ((64, 0.2, 100, 0.5), (0, 0.004, 64, 4096), (0, 0.5, 64, 0)),
          ((64, 0.2, 100, 0.5), (0.01, 0, 64, 4096), (0.01, 0, 64, 0)),
          ((64, 0.2, 0, 0.5), (0.01, 0.004, 64, 0), (0.01, 0.5, 64, 0))]
for _ in range(1024):
    cases.append(((rng.uniform(-100, 260), rng.uniform(-1, 1), rng.uniform(0.01, 512), rng.random()),
                  (10 ** rng.uniform(-5, -1), 0.004, 64, rng.choice([-4096, 0, 4096])),
                  (10 ** rng.uniform(-5, -1), 1 / rng.uniform(2, 128), rng.uniform(-64, 320), 0)))

count = len(cases)
inputs = (Float4 * (count * 3))(*(Float4(*row) for case in cases for row in case))
values = (Float4 * (count * 3))()
globals_ = Globals(values, count * 3, inputs, count * 3)
dispatch = Dispatch((0, 0, 0), (count, 1, 1))
library = ctypes.CDLL(str(dll))
entry = library.airDensitySamples
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry.restype = None
entry(ctypes.byref(dispatch), None, ctypes.byref(globals_))


def integrate(function, distance, cuts):
    total = 0.0
    boundaries = sorted({0.0, distance} | {cut for cut in cuts if 0 < cut < distance})
    for left, right in zip(boundaries, boundaries[1:]):
        steps = 1024
        step = (right - left) / steps
        total += step / 3 * (function(left) + function(right)
                + 4 * sum(function(left + step * i) for i in range(1, steps, 2))
                + 2 * sum(function(left + step * i) for i in range(2, steps, 2)))
    return min(total, 32.0)


def near(actual, expected, label, index):
    assert math.isfinite(actual), (label, index, actual)
    assert abs(actual - expected) <= max(2e-5, 5e-4 * abs(expected)), (label, index, actual, expected)


max_error = 0.0
for i in range(count):
    ray, haze, layer = inputs[i * 3:i * 3 + 3]
    raw = values[i * 3]
    invariants = values[i * 3 + 1]
    y, dy, distance = ray.x, ray.y, ray.z
    cut = (layer.z - y) / dy if dy != 0 else -1
    far_depth = integrate(lambda t: haze.x * math.exp(-haze.y * (y + dy * t - haze.z)), distance, [])
    band_depth = integrate(lambda t: layer.x * math.exp(-layer.y * abs(y + dy * t - layer.z)), distance, [cut])
    expected = min(far_depth + band_depth, 32.0)
    near(raw.x, far_depth, "far quadrature", i)
    near(raw.y, band_depth, "band quadrature", i)
    near(raw.z, expected, "total quadrature", i)
    near(raw.w, raw.z, "reversal", i)
    near(invariants.x, raw.z, "segment additivity", i)
    near(invariants.y, raw.z, "world rebase", i)
    depths = values[i * 3 + 2]
    prior = 0.0
    for depth in [depths.x, depths.y, depths.z, depths.w]:
        assert math.isfinite(depth) and -1e-6 <= depth <= 32.0
        assert depth >= prior - 1e-5, ("negative shaft slice", i, prior, depth)
        prior = depth
    max_error = max(max_error, abs(raw.z - expected))

print("Production Slang air density: {} cases passed; max optical-depth error {:.8f}".format(count, max_error))

# Exercise the actual production integrator's gates and bounded shadow budget. Scene visibility and
# cloud lookup are deterministic stubs; the air integral, phase, random sampler and control flow are real.
math_source = (ROOT / 'shaders/world/math.slang').read_text(encoding='utf-8')
math_functions = '\n'.join(re.search(r'public (?:float|uint) ' + name + r'\(.*?\n\}',
                                    math_source, re.S).group(0) for name in ['hg', 'pcg', 'rndf'])
volume_source = (ROOT / 'shaders/world/air_volume.slang').read_text(encoding='utf-8')
volume_source = re.sub(r'^import .*?;\s*$', '', volume_source, flags=re.M)
# The CPU backend has no Vulkan device pointers. Gate tests disable the field; only substitute its
# external device read, while the field walker itself is exercised with real data by test_fog_phase2.
volume_source = volume_source.replace('ConstPtr<uint>(address)[index]', '0u')
volume_test = (ROOT / 'src/test/slang/air_volume_test.slang').read_text(encoding='utf-8')
harness = OUT / 'air-volume-test.slang'
harness.write_text(volume_test.replace('// PRODUCTION_MATH', math_functions)
                   .replace('// PRODUCTION_AIR_VOLUME', volume_source), encoding='utf-8')
cpp = OUT / 'air-volume-test.cpp'
dll = OUT / 'air-volume-test.dll'
subprocess.run([str(SDK / 'Bin/slangc.exe'), str(harness), '-I', str(ROOT / 'shaders/world'),
                '-target', 'cpp', '-o', str(cpp)], check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe', '-std=c++17', '-O2', '-shared',
                '-static-libgcc', '-static-libstdc++', str(cpp), '-o', str(dll)], check=True)


class VolumeGlobals(ctypes.Structure):
    _fields_ = [('results', ctypes.POINTER(Float4)), ('result_count', ctypes.c_size_t)]


gate_values = (Float4 * 32)()
gate_globals = VolumeGlobals(gate_values, 32)
gate_dispatch = Dispatch((0, 0, 0), (16, 1, 1))
volume_library = ctypes.CDLL(str(dll))
gates = volume_library.airVolumeGates
gates.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(VolumeGlobals)]
gates.restype = None
gates(ctypes.byref(gate_dispatch), None, ctypes.byref(gate_globals))
for i in range(16):
    color, state = gate_values[i * 2:i * 2 + 2]
    assert all(math.isfinite(getattr(v, c)) for v in [color, state] for c in ['x', 'y', 'z', 'w'])
    assert 0 <= state.x <= 1, ('shadow ray budget', i, state.x)
    assert 0 <= color.w <= 1, ('transmittance bound', i)
    if i in [0, 4, 5, 8, 9, 15]:
        assert color.x == color.y == color.z == state.x == 0 and color.w == 1, ('identity gate', i)
    elif i in [1, 10, 11]:
        assert color.x > 0 and color.w < 1 and state.x == 0, ('ambient only', i)
    elif i == 14:
        assert color.x > 0 and color.w < 1 and state.x == 1, 'Outdoor fog survives a clear indoor prefix with 1 importance-sampled ray'
    else:
        assert color.x > 0 and state.x == 1, ('one importance-sampled shadow ray', i)
ambient, shafts, both = gate_values[2], gate_values[4], gate_values[6]
assert shafts.w == 1 and ambient.w == both.w, 'Independent fog and shaft switches'
near(both.x, ambient.x + shafts.x, 'ambient/shaft sum', 0)
assert gate_values[12].w > both.w and gate_values[14].w > both.w, 'Layer disable keeps the other medium'
near(gate_values[24].w, gate_values[26].w, 'maximum distance', 0)
near(gate_values[24].x, gate_values[26].x, 'maximum shaft distance', 0)

variant_values = (Float4 * 8)()
variant_globals = VolumeGlobals(variant_values, 8)
variant_dispatch = Dispatch((0, 0, 0), (4, 1, 1))
variants = volume_library.airVolumeSinglePassVariants
variants.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(VolumeGlobals)]
variants.restype = None
variants(ctypes.byref(variant_dispatch), None, ctypes.byref(variant_globals))
v_amb, v_shf, v_both, v_cloud_blocked = [variant_values[k * 2] for k in range(4)]
assert v_shf.w == 1.0 and v_amb.w == v_both.w == v_cloud_blocked.w
near(v_both.x, v_amb.x + v_shf.x, 'patched ambient/shaft single-pass sum x', 0)
near(v_both.y, v_amb.y + v_shf.y, 'patched ambient/shaft single-pass sum y', 0)
near(v_both.z, v_amb.z + v_shf.z, 'patched ambient/shaft single-pass sum z', 0)
near(v_cloud_blocked.x, v_amb.x, 'cloud-blocked fallback keeps fog', 0)
assert variant_values[7].x == 0, 'cloud-blocked skips visibility rays'
print('Production air integrator: 16 gate/budget + 4 single-pass cases passed; maximum 1 scene visibility call')
