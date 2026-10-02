"""Execute the production rain silhouette on CPU; geometry tests run in JUnit."""
import ctypes
import math
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "build" / "rain-streak-tests"
OUT.mkdir(parents=True, exist_ok=True)
SDK = Path(os.environ["VULKAN_SDK"])
cpp, dll = OUT / "rain-test.cpp", OUT / "rain-test.dll"
subprocess.run([str(SDK / "Bin/slangc.exe"), str(ROOT / "src/test/slang/rain_streak_test.slang"),
                "-I", str(ROOT / "shaders/world"), "-target", "cpp", "-o", str(cpp)], check=True)
subprocess.run(["D:/program/mingw64/bin/g++.exe", "-std=c++17", "-O2", "-shared",
                "-static-libgcc", "-static-libstdc++", str(cpp), "-o", str(dll)], check=True)


class Float4(ctypes.Structure):
    _fields_ = [(name, ctypes.c_float) for name in ("x", "y", "z", "w")]


class Dispatch(ctypes.Structure):
    _fields_ = [("start", ctypes.c_uint32 * 3), ("end", ctypes.c_uint32 * 3)]


class Globals(ctypes.Structure):
    _fields_ = [("results", ctypes.POINTER(Float4)), ("count", ctypes.c_size_t)]


count = 2048 * 512
values = (Float4 * count)()
library = ctypes.CDLL(str(dll))
entry = library.rainStreakTests
entry.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
entry.restype = None
dispatch = Dispatch((0, 0, 0), (count, 1, 1))
globals_ = Globals(values, count)
entry(ctypes.byref(dispatch), None, ctypes.byref(globals_))
assert all(math.isfinite(a) and 0 <= a <= 1 for v in values for a in (v.x, v.y, v.z, v.w))
wrap_error = max(abs(v.x - v.y) for v in values)
repeat_error = max(abs(v.x - v.w) for v in values)
changed = sum(abs(v.x - v.z) > 0.01 for v in values)
coverage = sum(v.x * 0.92 >= 0.1 for v in values) / count
max_width = 0
for row in range(512):
    run = 0
    for v in values[row * 2048:(row + 1) * 2048]:
        run = run + 1 if v.x * 0.92 >= 0.1 else 0
        max_width = max(max_width, run)
width_metres = max_width / 2048 * 0.011
print(f"{count} production samples: mask coverage={coverage:.4%}; "
      f"maximum core width={width_metres:.5f} m; V-wrap error={wrap_error:.8f}; "
      f"repeat error={repeat_error:.8f}; different-column samples={changed}")
assert wrap_error < 1e-6 and repeat_error == 0, "Stable UV phase must not change the silhouette"
assert 0.35 < coverage < 0.75, "Each already narrow ribbon must retain a visible, soft silhouette"
assert 0.003 <= width_metres <= 0.010, "Broader support must not stretch individual streaks"
assert changed == 0, "Drop arrangement varies in 3D geometry; the silhouette must retain stable UVs"
