"""Execute the production cutout coverage math using Slang's CPU backend."""
import ctypes
import os
from pathlib import Path
import shutil
import subprocess

root = Path(__file__).resolve().parents[1]
out = root / "build/cutout-coverage-tests"
out.mkdir(parents=True, exist_ok=True)
sdk = os.environ.get("VULKAN_SDK")
slang = str(Path(sdk) / "Bin/slangc.exe") if sdk else shutil.which("slangc")
cpp = out / "coverage.cpp"
lib = out / ("coverage.dll" if os.name == "nt" else "coverage.so")
lib.unlink(missing_ok=True)
subprocess.run([slang, str(root / "src/test/slang/cutout_coverage_test.slang"),
                "-I", str(root / "shaders/world"), "-target", "cpp", "-o", str(cpp)], check=True)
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
    ("original threshold", (0, 1)),
    ("near preserves center mask", (0, 1)),
    ("half coverage independent of center at wide footprint", (0.5, 0.5)),
    ("continuous transition", (0.5, 0.5)),
    ("uniform transparent and opaque", (0, 1)),
    ("no stochastic holes in uniform mask", (0, 1)),
    ("probability comparison", (1, 0)),
    ("valid sprite inset in texels", (1, 15)),
    ("whole-atlas fallback and out-of-sprite rejection", (0, 0)),
    ("out-of-atlas and subtexel bounds rejection", (0, 0)),
    ("lower bound clamp", (0, 0)),
    ("upper bound clamp", (0, 0)),
    ("lower quadrant sample", (-2, -2)),
    ("bounded maximum footprint", (2, 2)),
    ("ray cone footprint and degenerate edge", (1.6, 0)),
    ("expected coverage frequency and binary mask", (0.25, 0.5)),
]
values = (Float2 * len(cases))(*[Float2(float("nan"), float("nan")) for _ in cases])
globals_ = Globals(values, len(cases))
entry = ctypes.CDLL(str(lib)).cutoutTests
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry.restype = None
entry(ctypes.byref(Dispatch((0, 0, 0), (len(cases), 1, 1))), None, ctypes.byref(globals_))
for (name, expected), value in zip(cases, values):
    assert abs(value.x - expected[0]) < 0.001 and abs(value.y - expected[1]) < 0.001, (name, value.x, value.y, expected)
    print(name + ": passed")

# These checks pin the experimental host gate and the untouched shadow path.
host = (root / "src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java").read_text(encoding="utf-8")
shader = (root / "shaders/world/world.rahit.slang").read_text(encoding="utf-8")
shadow_shader = (root / "shaders/world/world_shadow.rahit.slang").read_text(encoding="utf-8")
assert "&& !RtDeviceBringup.ommEnabled();" in host
assert "if (cutoutCoverage) flags |= 1 << 1;" in host
assert "if (cutoutCoverage != cutoutCoverageLastFrame)" in host
assert "bucket == BUCKET_CUTOUT && (RayFlags() & RAY_FLAG_SKIP_CLOSEST_HIT_SHADER) == 0u" in shader
assert "(push.flags & 2u) != 0u" in shader
assert "cutout_coverage" not in shadow_shader and "cutoutFootprint" not in shadow_shader
print(f"{len(cases)} cutout coverage CPU cases and host integration checks passed")
