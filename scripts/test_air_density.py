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
world = (ROOT / 'shaders/world/world_common.slang').read_text(encoding='utf-8')
path_source = (ROOT / 'shaders/world/world.rgen.slang').read_text(encoding='utf-8')
survival = re.search(r'float waterDiffuseSurvival\(.*?\n\}', path_source, re.S).group(0)
volume_test = volume_test.replace('// PRODUCTION_WATER_SURVIVAL', survival)
surface_light = re.search(r'public float3 surfaceSunlight\(.*?\n\}', world, re.S).group(0)
volume_test = volume_test.replace('// PRODUCTION_SURFACE_LIGHT', surface_light.replace('public ', '', 1).replace('WorldPush ', 'AirTestWorld '))
surface = (ROOT / 'shaders/world/water.slang').read_text(encoding='utf-8')
reflect_normal = re.search(r'public float3 waterReflectionNormal\(.*?\n\}', surface, re.S).group(0)
packets = (ROOT / 'shaders/world/water_packets.slang').read_text(encoding='utf-8')
packets = packets[packets.index('float4 waterBand('):]
surface = surface[surface.index('public static const float WATER_WAVE_STRENGTH'):
                  surface.index('public float2 waterRefractionGrad(')]
water_source = (ROOT / 'shaders/world/water_volume.slang').read_text(encoding='utf-8')
water_source = water_source[water_source.index('public static const float WATER_VOLUME_MAX_DISTANCE'):]
medium = (ROOT / 'shaders/world/medium.slang').read_text(encoding='utf-8')
water_source = re.search(r'public float waterTyndallPhase\(.*?\n\}', medium, re.S).group(0) + '\n' + water_source
harness = OUT / 'air-volume-test.slang'
harness.write_text(volume_test.replace('// PRODUCTION_MATH', math_functions)
                   .replace('// PRODUCTION_PACKETS', packets)
                   .replace('// PRODUCTION_WATER_SURFACE', surface + '\n' + reflect_normal)
                   .replace('// PRODUCTION_WATER_VOLUME', water_source)
                   .replace('// PRODUCTION_AIR_VOLUME', volume_source), encoding='utf-8')
cpp = OUT / 'air-volume-test.cpp'
dll = OUT / 'air-volume-test.dll'
subprocess.run([str(SDK / 'Bin/slangc.exe'), str(harness), '-I', str(ROOT / 'shaders/world'),
                '-target', 'cpp', '-o', str(cpp)], check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe', '-std=c++17', '-O2', '-shared',
                '-static-libgcc', '-static-libstdc++', str(cpp), '-o', str(dll)], check=True)


class VolumeGlobals(ctypes.Structure):
    _fields_ = [('results', ctypes.POINTER(Float4)), ('result_count', ctypes.c_size_t),
                ('spectrum', ctypes.POINTER(ctypes.c_uint32)), ('texels', ctypes.c_size_t)]


gate_count = 33
gate_values = (Float4 * (2 * gate_count))()
gate_globals = VolumeGlobals(gate_values, len(gate_values))
gate_dispatch = Dispatch((0, 0, 0), (gate_count, 1, 1))
volume_library = ctypes.CDLL(str(dll))
gates = volume_library.airVolumeGates
gates.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(VolumeGlobals)]
gates.restype = None
gates(ctypes.byref(gate_dispatch), None, ctypes.byref(gate_globals))
for i in range(16):
    color, state = gate_values[i * 2:i * 2 + 2]
    assert all(math.isfinite(getattr(v, c)) for v in [color, state] for c in ['x', 'y', 'z', 'w'])
    assert 0 <= state.x <= 4, ('shadow ray budget', i, state.x)
    assert 0 <= color.w <= 1, ('transmittance bound', i)
    if i in [0, 4, 5, 8, 9, 15]:
        assert color.x == color.y == color.z == state.x == 0 and color.w == 1, ('identity gate', i)
    elif i in [1, 10, 11]:
        assert color.x > 0 and color.w < 1 and state.x == 0, ('ambient only', i)
    elif i == 14:
        assert color.x > 0 and color.w < 1 and state.x == 2, 'Outdoor fog survives a clear indoor prefix'
    else:
        assert color.x > 0 and state.x == 4, ('four shadow rays', i)
for i, budget in enumerate((1, 2, 4), 16):
    value, state = gate_values[2*i:2*i+2]
    assert state.x == budget and value.x == value.y == value.z > 0, ("neutral noon shaft budget", i)
    near(value.x, gate_values[32].x, "constant lighting invariant", i)
    gap, gap_state = gate_values[2*(i+3):2*(i+4)]
    assert gap_state.x <= budget and 0 <= gap.x <= value.x + 1e-5
assert gate_values[42].x > 0 and gate_values[43].x == 2, "sunlight survives camera cloud shadow"
assert gate_values[44].x == gate_values[45].x == 0, "zero strength skips rays"
near(gate_values[46].x, gate_values[46].z, "no golden tint on moonlight", 23)
assert gate_values[48].x > 0, "zero contrast ignores clouds"
for i in (25, 26):
    assert gate_values[2*i].x == gate_values[2*i+1].x == 0 and gate_values[2*i].w == 1
assert gate_values[54].x > gate_values[54].y > gate_values[54].z, "warm low sun"
near(gate_values[56].x, gate_values[56].z, "zero low sun tint", 28)
warm, plain = gate_values[62], gate_values[64]
assert warm.x > 2 * warm.y and warm.y > 2 * warm.z, "amber sunset shafts after neutral surface fill"
near(plain.x / plain.z, 1.28/0.76, "western shaft warmth disabled", 32)
for component in "xyzw":
    near(getattr(gate_values[58], component), getattr(gate_values[60], component), "untinted ambient", 30)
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
print(f'Production air integrator: {gate_count} gate/budget + 4 single-pass cases passed; maximum 4 scene visibility calls')

# The moving bank varies in altitude and thickness. A phase wrap must not
# change the field when terrain is rebased, including the half-frequency axis.
bank_values = (Float4 * 768)()
bank_globals = VolumeGlobals(bank_values, 512)
bank_dispatch = Dispatch((0, 0, 0), (256, 1, 1))
banks = volume_library.airLayerProfiles
banks.argtypes = gates.argtypes
banks.restype = None
banks(ctypes.byref(bank_dispatch), None, ctypes.byref(bank_globals))
for i in range(256):
    bank, wrapped = bank_values[2*i:2*i+2]
    boundary = bank_values[512+i]
    assert boundary.x > 0 and boundary.y == 0, "retain smooth haze outside the render distance"
    assert boundary.z == boundary.x and 0 <= boundary.w <= bank.w + 1e-5
    assert 0 <= bank.x <= .063 and bank.y > 0 and bank.w >= 0 and wrapped.w == 0
    for component in "xyz":
        near(getattr(bank, component), getattr(wrapped, component), "bank wrap", i)
assert max(v.z for v in bank_values[:512]) - min(v.z for v in bank_values[:512]) > 5
assert max(v.y for v in bank_values[:512]) > 2 * min(v.y for v in bank_values[:512])
assert max(v.w for v in bank_values[:512:2]) > .1
print("256 drifting bank profiles passed")

sky = (Float4 * 16)()
sky_globals = VolumeGlobals(sky, len(sky))
sky_dispatch = Dispatch((0, 0, 0), (8, 1, 1))
twilight = volume_library.twilightProfiles
twilight.argtypes = gates.argtypes
twilight.restype = None
twilight(ctypes.byref(sky_dispatch), None, ctypes.byref(sky_globals))
assert sky[0].x > sky[0].y > sky[0].z > 0 and sky[0].x > sky[2].x > sky[1].x
assert sky[3].x > 3 * sky[3].y > sky[3].z and sky[3].x > sky[4].x
assert 0 < sky[11].x < sky[11].w and sky[11].x > 3 * sky[11].y > sky[11].z, "tapered red sunset wing"
near(sky[8].x, sky[8].w, 'sunset width must not affect sunrise', 0)
for i in (5, 6, 7):
    assert sky[i].x == sky[i].y == sky[i].z == 0 and sky[i].w == 1
print("Twilight direction, cloud attenuation, noon and midnight gates passed")

water = (Float4 * 16)()
water_globals = VolumeGlobals(water, 16)
water_cases = volume_library.waterVolumeGates
water_cases.argtypes = gates.argtypes
water_cases.restype = None
water_cases(ctypes.byref(sky_dispatch), None, ctypes.byref(water_globals))
for i, rays in enumerate((6, 12, 24, 0, 0, 0, 6, 0)):
    color, incident = water[2*i:2*i+2]
    assert color.w == rays, ("water ray count", i, color.w)
    near(incident.w, 1 - math.exp(-0.13 * i), "submerged guide weight", i)
    assert 0 <= color.x <= color.y <= color.z and math.isfinite(color.z), ("water spectrum", i)
    for channel, rate in zip("xyz", (0.25, 0.06, 0.02)):
        near(getattr(incident, channel), math.exp(-rate * max(i-1, 0)), "incident attenuation", i)
assert water[6].z == water[14].z == 0
assert 0 < water[8].z == water[10].z < water[12].z < water[0].z
print("Water illumination, absorption and 6/12/24 visibility budgets passed")

dusk = (Float4 * 601)()
dusk_globals = VolumeGlobals(dusk, len(dusk))
dusk_dispatch = Dispatch((0, 0, 0), (len(dusk), 1, 1))
sweep = volume_library.duskSequence
sweep.argtypes = gates.argtypes
sweep.restype = None
sweep(ctypes.byref(dusk_dispatch), None, ctypes.byref(dusk_globals))
assert dusk[0].x == dusk[-1].x == 0
# The old isolated strip required <5% at 10 degrees. The new sky carries
# a softer, visibly coloured shoulder while retaining the horizon maximum.
assert dusk[300].x > dusk[300].y > 0.005
assert 0.07 < dusk[300].z / dusk[300].y < 0.8
for prev, cur in zip(dusk, dusk[1:]):
    # Use relative exposure for the new HDR gold peak. This interval
    # spans roughly four ticks; the finer sweep below checks every tick.
    assert abs(math.log2((cur.x + .01)/(prev.x + .01))) < .16
    assert abs(math.log2(cur.w/prev.w)) < .05
print("601 solar elevations, tapered wings and sky exposure continuity passed")

shape = volume_library.sunsetShape
shape.argtypes = gates.argtypes
shape.restype = None
single = Dispatch((0, 0, 0), (1, 1, 1))
shape(ctypes.byref(single), None, ctypes.byref(dusk_globals))
profile = dusk[0]
near(profile.x, profile.y, 'round sunset aureole', 0)
assert 0.3 < profile.x < 0.7 and profile.z > 0.03 and 0.15 < profile.w / profile.z < 1
print("Round aureole and layered horizon passed")

compass = volume_library.twilightCompass
compass.argtypes = gates.argtypes
compass.restype = None
count = 2001
sky_curve = (Float4 * (count*6))()
sky_buffer = VolumeGlobals(sky_curve, len(sky_curve))
compass(ctypes.byref(Dispatch((0,0,0),(count,1,1))), None, ctypes.byref(sky_buffer))
def sample(y, view):
    return sky_curve[round((.25-y)*4000)*6+view]

for view in range(4):
    gold, red = sample(.05,view), sample(-.043,view)
    assert gold.x > gold.y > gold.z and red.x > 0.0001
    assert gold.y / gold.x > 3 * red.y / red.x
    assert sample(-.21,view).x == 0
assert sample(-.09,0).x > sample(-.09,1).x > sample(-.09,2).x == 0
assert sample(-.09,1).x == sample(-.09,3).x
assert sample(-.15,0).x > 0 and sample(-.15,1).x == 0
assert sample(-.04,4).x > 0.001
for view in range(6):
    rgb = [(p.x,p.y,p.z) for p in sky_curve[view::6]]
    assert all(math.isfinite(c) and c >= 0 for row in rgb for c in row)
    jump = max(abs(math.log2((.004+x)/(.004+y))) for a,b in zip(rgb,rgb[1:]) for x,y in zip(a,b))
    assert jump < .12, (view, jump)
print("2001 elevations: compass sunset colour, azimuthal retreat, atmosphere continuity passed")

surface_sweep = volume_library.surfaceSweep
surface_sweep.argtypes = gates.argtypes
surface_sweep.restype = None
surface_sweep(ctypes.byref(Dispatch((0,0,0),(1001,1,1))), None, ctypes.byref(sky_buffer))
assert sky_curve[0].x == sky_curve[0].y == 1
assert sky_curve[480].x < .17 and sky_curve[480].y == 1  # y=0.12
assert sky_curve[550].x < .05 and sky_curve[600].x < .005
assert all(sky_curve[i].x >= sky_curve[i+1].x for i in range(648))
assert sky_curve[700].x == sky_curve[700].y == 1  # moon
assert all(v.z == 0 and abs(v.w - 3*v.y) < 1e-5 for v in sky_curve[:1001])
print("West-facing attenuation, noon, east and moon, direct light 0/100/300% passed")

patch_count = 64 * 64
glints = (Float4 * (2 * patch_count))()
glint_globals = VolumeGlobals(glints, len(glints))
glint_dispatch = Dispatch((0, 0, 0), (patch_count, 1, 1))
glint = volume_library.waterGlintProfiles
glint.argtypes = gates.argtypes
glint.restype = None
glint(ctypes.byref(glint_dispatch), None, ctypes.byref(glint_globals))
patches = glints[::2]
for sample, controls in zip(patches, glints[1::2]):
    assert all(0 <= getattr(sample, c) <= 1 for c in "xyzw")
    assert controls.x == controls.y == controls.w == 0, "flat, below horizon or facing away"
    near(controls.z, sample.x, "water anchor wrap", 0)
assert max(s.x for s in patches) > 0.8
assert sum(s.x for s in patches) > 2 * sum(s.y for s in patches), "tilted wave shifts the glint lobe"
assert max(s.z for s in patches) < 0.15, "filter unresolved capillary waves"
assert sum(abs(s.w - s.x) for s in patches) > 0.01 * patch_count, "live wave phase"
print("4096 water glint samples passed for normal, time, anchor, footprint and flat water")

survive = volume_library.waterDiffuseProfiles
survive.argtypes, survive.restype = gates.argtypes, None
survive(ctypes.byref(glint_dispatch), None, ctypes.byref(glint_globals))
for i, sample in enumerate(glints[:patch_count]):
    assert sample.x == 1 and .5 <= sample.y <= 1 and .25 <= sample.z <= sample.y
    assert abs(sample.w - 1.0) < 1e-6
    if i: assert glints[i-1].y <= sample.y and glints[i-1].z <= sample.z
assert glints[0].y == .5 and glints[0].z == .25 and glints[patch_count-1].z == 1
print("4096 water continuation samples: full fallback, bounded monotone PDF and inverse weights passed")
waves = volume_library.waterPacketProfiles
atlas = (ROOT / 'src/main/resources/caustica/rt/waves.bin').read_bytes()
texels = (ctypes.c_uint32 * (128 * 128 * 64)).from_buffer_copy(atlas)
glint_globals.spectrum, glint_globals.texels = texels, len(texels)
waves.argtypes = gates.argtypes
waves.restype = None
waves(ctypes.byref(glint_dispatch), None, ctypes.byref(glint_globals))
base_rms, surface_rms, far_rms = [
    math.sqrt(sum(getattr(p, field)**2 for p in glints[::2]) / patch_count) for field in "xyz"]
assert 1.5 * base_rms < surface_rms < 0.11 and far_rms < 0.85 * surface_rms
for sample, errors in zip(glints[::2], glints[1::2]):
    assert sample.y <= 0.35001 and sample.w == 0, "bounded and flat normals"
    assert errors.x < 0.0001 and errors.y < 0.0025, "current and previous shading/guide normals"
    assert errors.z < 0.0001 and errors.w < 0.0001, "phase reset and anchored packet field"
print(f"Water slopes RMS: original {base_rms:.4f}, packets {surface_rms:.4f}, distant {far_rms:.4f}")
legacy = volume_library.water05Profiles
legacy.argtypes, legacy.restype = gates.argtypes, None
legacy(ctypes.byref(glint_dispatch), None, ctypes.byref(glint_globals))
for sample, controls in zip(glints[::2], glints[1::2]):
    assert max(sample.x, sample.y, sample.z, sample.w) < 1e-6, "v0.5 gradient / temporal phase"
    assert controls.x < 1e-6 and controls.y < 1e-6 and controls.z == 0, "independent of mesh settings"
assert max(s.w for s in glints[1::2]) > .001, "v0.5 waves must move"
print("4096 v0.5 analytic profiles passed: 12 waves, motion rewind, pause, density and zero amplitude")
mesh = volume_library.waterMeshProfiles
mesh.argtypes, mesh.restype = gates.argtypes, None
mesh(ctypes.byref(glint_dispatch), None, ctypes.byref(glint_globals))
depths = glints[:patch_count]
assert min(s.x for s in depths) < -0.05 and max(s.x for s in depths) > 0.05
assert all(abs(s.y) < 0.0001 and abs(s.z) < 0.0001 and s.w == 0 for s in depths)
motion = glints[patch_count:]
assert all(abs(s.x) < 0.0001 and s.y > 0 and s.z > 0 for s in motion)
assert max(abs(s.w) for s in motion) > 0.001
print("4096 displaced mesh intersections, vertical motion, grazing reflection and zero waves passed")
