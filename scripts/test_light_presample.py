"""Verify production light_common / lighting fast-path unpacking, geometry cancellation, and PresampledLight math."""
import ctypes
import math
import os
from pathlib import Path
import random
import re
import subprocess

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "build/light-presample-test"
OUT.mkdir(parents=True, exist_ok=True)
SDK = Path(os.environ["VULKAN_SDK"])

lighting_src = (ROOT / "shaders/world/lighting_ris.slang").read_text(encoding="utf-8")
extracted = []
for pattern in [
    r"float3 evalAcceptedSample\(.*?\n\}",
    r"public float3 evalSampleContrib\(.*?\n\}",
    r"float mixProposalPdf\(.*?\n\}",
    r"public uint risCandidateBudget\(.*?\n\}",
]:
    m = re.search(pattern, lighting_src, re.S)
    assert m, pattern
    extracted.append(m.group(0))
helper_defs = "\n".join(extracted)

template = (ROOT / "src/test/slang/light_presample_test.slang").read_text(encoding="utf-8")
harness = OUT / "harness.slang"
harness.write_text(template.replace("// PRODUCTION_LIGHTING_HELPERS", helper_defs), encoding="utf-8")

cpp = OUT / "harness.cpp"
dll = OUT / "harness.dll"
subprocess.run([str(SDK / "Bin/slangc.exe"), str(harness), "-I", str(ROOT / "shaders/world"),
                "-target", "cpp", "-o", str(cpp)], check=True)
subprocess.run(["D:/program/mingw64/bin/g++.exe", "-std=c++17", "-O2", "-shared",
                "-static-libgcc", "-static-libstdc++", str(cpp), "-o", str(dll)], check=True)

class Float4(ctypes.Structure):
    _fields_ = [(c, ctypes.c_float) for c in ("x", "y", "z", "w")]

class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]

class Globals(ctypes.Structure):
    _fields_ = [
        ("outFloat4", ctypes.POINTER(Float4)), ("outFloat4_count", ctypes.c_size_t),
        ("inFloat4", ctypes.POINTER(Float4)), ("inFloat4_count", ctypes.c_size_t),
        ("inUint", ctypes.POINTER(ctypes.c_uint32)), ("inUint_count", ctypes.c_size_t),
        ("outUint", ctypes.POINTER(ctypes.c_uint32)), ("outUint_count", ctypes.c_size_t),
    ]

lib = ctypes.CDLL(str(dll))
fn_unpack = lib.testUnpackAndPool
fn_unpack.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
fn_equiv = lib.testLightEquivalence
fn_equiv.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]

# 1. Exhaustive R11G11B10 f16tof32 equivalence + depth budget checks
n_unpack = 3073
out_f = (Float4 * n_unpack)()
out_u = (ctypes.c_uint32 * 16)()
in_f_dummy = (Float4 * 1)()
in_u_dummy = (ctypes.c_uint32 * 1)()
g1 = Globals(out_f, n_unpack, in_f_dummy, 1, in_u_dummy, 1, out_u, 16)
d1 = Dispatch((0, 0, 0), (n_unpack, 1, 1))
fn_unpack(ctypes.byref(d1), None, ctypes.byref(g1))

for i in range(3072):
    fast, ref = out_f[i].x, out_f[i].y
    assert math.isfinite(fast) and fast == ref, (i, fast, ref)
assert list(out_u[:11]) == [8192, 8, 4, 2, 2, 1, 0, 256, 0x80000000, 0x40000000, 63], list(out_u[:11])

# 2. Equivalence between evalSampleContrib, fast Light cross-cancellation, and PresampledLight
def float_to_half_bits(v):
    import struct
    return struct.unpack("<H", struct.pack("<e", v))[0]

def pack_half2(x, y):
    return (float_to_half_bits(y) << 16) | (float_to_half_bits(x) & 0xffff)

def pack_r11g11b10(r, g, b):
    def pu(val, mb):
        if not (val > 0.0): return 0
        m_val, exp = math.frexp(val)
        # frexp returns m in [0.5, 1), val = m * 2^exp => actual binade exp-1
        e = exp - 1
        enc = e + 15
        scale = 1 << mb
        if enc <= 0:
            return min(round(val * (2.0 ** (14 + mb))), scale - 1)
        if enc >= 31:
            return (30 << mb) | (scale - 1)
        man = round((math.ldexp(val, -e) - 1.0) * scale)
        if man == scale:
            man = 0
            enc += 1
            if enc >= 31: return (30 << mb) | (scale - 1)
        return (enc << mb) | man
    return pu(r, 6) | (pu(g, 6) << 11) | (pu(b, 5) << 22)

rng = random.Random(261130)
N = 512
in_f = (Float4 * (N * 8))()
in_u = (ctypes.c_uint32 * (N * 5))()
out_eq = (Float4 * (N * 4))()

for i in range(N):
    def rv(s=1.0): return ((rng.random() * 2.0 - 1.0) * s, (rng.random() * 2.0 - 1.0) * s, (rng.random() * 2.0 - 1.0) * s)
    pos = rv(8.0)
    ux, uy, uz = rv(0.5)
    vx, vy, vz = rv(0.5)
    le = pack_r11g11b10(rng.random() * 24.0, rng.random() * 24.0, rng.random() * 24.0)
    sec = rng.randint(0, 31) | (rng.randint(0, 31) << 10) | (rng.randint(0, 31) << 20) | ((i & 1) << 30)
    in_u[i * 5 + 0] = le
    in_u[i * 5 + 1] = pack_half2(ux, uy)
    in_u[i * 5 + 2] = pack_half2(uz, vx)
    in_u[i * 5 + 3] = pack_half2(vy, vz)
    in_u[i * 5 + 4] = sec

    rebase = rv(4.0)
    hit_pos = rv(10.0)
    nrm = rv(1.0)
    view = rv(1.0)
    if sum(x*x for x in nrm) < 0.01: nrm = (0.0, 1.0, 0.0)
    if sum(x*x for x in view) < 0.01: view = (0.0, 0.0, 1.0)
    # Include twoSided and SSS backscatter modes
    two_sided = 1.0 if (i % 5 == 0) else 0.0
    sss = 0.8 if (i % 4 == 1) else 0.0
    rough = 0.05 + 0.9 * rng.random()
    in_f[i * 8 + 0] = Float4(*pos, 0.0)
    in_f[i * 8 + 1] = Float4(*rebase, 1.0 / 500.0)
    in_f[i * 8 + 2] = Float4(*hit_pos, rng.random() * 2.0 - 1.0)
    in_f[i * 8 + 3] = Float4(*nrm, rng.random() * 2.0 - 1.0)
    in_f[i * 8 + 4] = Float4(*view, 0.0)
    in_f[i * 8 + 5] = Float4(rng.random(), rng.random(), rng.random(), rough)
    in_f[i * 8 + 6] = Float4(0.04, 0.04, 0.04, sss)
    in_f[i * 8 + 7] = Float4(two_sided, 0.75, 0.0, 0.0)

g2 = Globals(out_eq, N * 4, in_f, N * 8, in_u, N * 5, out_u, 16)
d2 = Dispatch((0, 0, 0), (N, 1, 1))
fn_equiv(ctypes.byref(d2), None, ctypes.byref(g2))

max_rel = 0.0
max_pdf_err = 0.0
for i in range(N):
    ref, fast, pool, pdf_info = out_eq[i * 4 : i * 4 + 4]
    for c in ("x", "y", "z", "w"):
        rv, fv, pv = getattr(ref, c), getattr(fast, c), getattr(pool, c)
        scale = max(1.0, abs(rv))
        max_rel = max(max_rel, abs(fv - rv) / scale, abs(pv - rv) / scale)
        assert abs(fv - rv) <= 1e-4 * scale, (i, c, rv, fv)
        assert abs(pv - rv) <= 1e-4 * scale, (i, c, rv, pv)
    max_pdf_err = max(max_pdf_err, pdf_info.x)
    assert pdf_info.x <= 1e-5, (i, pdf_info.x, pdf_info.y, pdf_info.z)

print(f"PASS: 3072 R11G11B10 exact + 512 equivalence cases (max_rel={max_rel:.2e}, max_pdf_err={max_pdf_err:.2e})")
