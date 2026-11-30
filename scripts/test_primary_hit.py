"""Verify PackedPrimaryHit 48-byte layout and lossless Payload pack/unpack round-trip."""
import ctypes
import os
from pathlib import Path
import random
import re
import struct
import subprocess

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "build/primary-hit-test"
OUT.mkdir(parents=True, exist_ok=True)
SDK = Path(os.environ.get("VULKAN_SDK", r"F:\mygit\test\Caustica_n\Caustica-fork\.toolchain\VulkanSDK\1.4.350.0"))

slangc = SDK / "Bin/slangc.exe"
spirv_val = SDK / "Bin/spirv-val.exe"
spirv_dis = SDK / "Bin/spirv-dis.exe"

# 1. Verify PackedPrimaryHit std430 SPIR-V ABI (48 bytes = 3 x uint4)
abi_src = OUT / "abi_probe.slang"
abi_spv = OUT / "abi_probe.spv"
abi_src.write_text(
    "import world_common;\n"
    "[[vk::binding(0, 0)]] StructuredBuffer<PackedPrimaryHit, Std430DataLayout> hits;\n"
    "[[vk::binding(1, 0)]] RWStructuredBuffer<uint> sink;\n"
    '[shader("compute")][numthreads(1,1,1)]\n'
    "void main(uint3 id : SV_DispatchThreadID) { sink[0] = hits[id.x].meta.y; }\n",
    encoding="utf-8",
)
subprocess.run([str(slangc), str(abi_src), "-I", str(ROOT / "shaders/world"),
                "-target", "spirv", "-profile", "spirv_1_5", "-O3",
                "-entry", "main", "-stage", "compute", "-o", str(abi_spv)], check=True)
subprocess.run([str(spirv_val), "--target-env", "vulkan1.2", str(abi_spv)], check=True)
asm = subprocess.check_output([str(spirv_dis), "--no-color", str(abi_spv)], text=True)
assert re.search(r"OpDecorate %_runtimearr_PackedPrimaryHit\w* ArrayStride 48\b", asm), "PackedPrimaryHit stride != 48"
assert re.search(r"OpMemberDecorate %PackedPrimaryHit\w* 0 Offset 0\b", asm)
assert re.search(r"OpMemberDecorate %PackedPrimaryHit\w* 1 Offset 16\b", asm)
assert re.search(r"OpMemberDecorate %PackedPrimaryHit\w* 2 Offset 32\b", asm)

# 2. Extract production packPrimaryHit / unpackPrimaryHit from segment.slang and verify 1024 round-trips
seg_src = (ROOT / "shaders/world/segment.slang").read_text(encoding="utf-8")
helpers = []
for pattern in (
    r"public PackedPrimaryHit packPrimaryHit\(.*?\n\}",
    r"public Payload unpackPrimaryHit\(.*?\n\}",
):
    m = re.search(pattern, seg_src, re.S)
    assert m, pattern
    helpers.append(m.group(0))

template = (ROOT / "src/test/slang/primary_hit_test.slang").read_text(encoding="utf-8")
harness = OUT / "harness.slang"
harness.write_text(template.replace("// PRODUCTION_PRIMARY_HIT_HELPERS", "\n".join(helpers)), encoding="utf-8")

cpp = OUT / "harness.cpp"
dll = OUT / "harness.dll"
subprocess.run([str(slangc), str(harness), "-I", str(ROOT / "shaders/world"),
                "-target", "cpp", "-o", str(cpp)], check=True)
subprocess.run(["D:/program/mingw64/bin/g++.exe", "-std=c++17", "-O2", "-shared",
                "-static-libgcc", "-static-libstdc++", str(cpp), "-o", str(dll)], check=True)

class Float4(ctypes.Structure):
    _fields_ = [(c, ctypes.c_float) for c in ("x", "y", "z", "w")]

class Uint4(ctypes.Structure):
    _fields_ = [(c, ctypes.c_uint32) for c in ("x", "y", "z", "w")]

class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]

class Globals(ctypes.Structure):
    _fields_ = [
        ("outFloat4", ctypes.POINTER(Float4)), ("outFloat4_count", ctypes.c_size_t),
        ("inFloat4", ctypes.POINTER(Float4)), ("inFloat4_count", ctypes.c_size_t),
        ("inUint4", ctypes.POINTER(Uint4)), ("inUint4_count", ctypes.c_size_t),
        ("outUint4", ctypes.POINTER(Uint4)), ("outUint4_count", ctypes.c_size_t),
    ]

N = 1024
in_f = (Float4 * (N * 4))()
in_u = (Uint4 * N)()
out_f = (Float4 * (N * 8))()
out_u = (Uint4 * N)()

rng = random.Random(20261130)
expected_hit_t_bits = []
for i in range(N):
    hit_t = [0.0, 0.001, 1.5, 9999.75, 16.125][i % 5] if i < 20 else rng.uniform(0.0, 9500.0)
    hit_bits = struct.unpack("<I", struct.pack("<f", hit_t))[0]
    flags = rng.getrandbits(32)
    rough_metal = rng.getrandbits(32)
    emission_sss = rng.getrandbits(32)
    in_u[i] = Uint4(hit_bits, flags, rough_metal, emission_sss)
    expected_hit_t_bits.append((hit_bits, flags, rough_metal, emission_sss))

    for k in range(4):
        scale = 64.0 if k == 0 else (1.0 if k == 1 else (4.0 if k == 2 else 8.0))
        in_f[i * 4 + k] = Float4(
            rng.uniform(-scale if k in (1, 3) else 0.0, scale),
            rng.uniform(-scale if k in (1, 3) else 0.0, scale),
            rng.uniform(-scale if k in (1, 3) else 0.0, scale),
            0.0,
        )

lib = ctypes.CDLL(str(dll))
fn = lib.testPrimaryHitRoundTrip
fn.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
g = Globals(out_f, N * 8, in_f, N * 4, in_u, N, out_u, N)
d = Dispatch((0, 0, 0), (N, 1, 1))
fn(ctypes.byref(d), None, ctypes.byref(g))

for i in range(N):
    eb, ef, erm, ees = expected_hit_t_bits[i]
    u = out_u[i]
    assert (u.x, u.y, u.z, u.w) == (eb, ef, erm, ees), (i, u, expected_hit_t_bits[i])
    base = i * 8
    assert out_f[base + 1].w == 0.0 and out_f[base + 3].w == 0.0
    for lane in range(4):
        s = out_f[base + lane * 2]
        t = out_f[base + lane * 2 + 1]
        assert (s.x, s.y, s.z) == (t.x, t.y, t.z), (i, lane, (s.x, s.y, s.z), (t.x, t.y, t.z))

print(f"PASS test_primary_hit: {N} bit-exact PackedPrimaryHit (48B std430) round-trips")
