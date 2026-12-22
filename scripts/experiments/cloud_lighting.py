"""P44 cloud source study. Run test_cloud_banding.py --out build/p44verify first.
Produces linear CPU comparisons under build/cloud-lighting only. No game changes.
"""
from concurrent.futures import ThreadPoolExecutor
import ctypes as ct
from hashlib import sha256
import os
from pathlib import Path
import subprocess

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "build/cloud-lighting"
OUT.mkdir(exist_ok=True)
SDK = Path(os.environ.get("VULKAN_SDK", ROOT.parent / "Caustica-fork/.toolchain/VulkanSDK/1.4.350.0"))
CXX = os.environ.get("CLOUD_TEST_CXX", "D:/program/mingw64/bin/g++.exe")
noise = (ROOT / "build/p44verify/noise.rgba").read_bytes()
assert sha256(noise).hexdigest() == "ed7955538bdd4a17235a103c29d40cb4620540f5121bcf7707a134b8d0dea643"


def snapshot(path):
    return subprocess.check_output(["git", "show", "528b407:" + path], cwd=ROOT).decode("utf8")


# Independent bounded response to the existing total and near optical depths.
# No extra density queries. Not the HPVolumeCloud Green function.
extra = """
            if (push.cloudTuning.z > 0.0 && layer == 0) {
                float buildup = 1.0 - exp(-1.65 * depth.x);
                float escape = rcp(1.0 + 0.26 * depth.x + 0.42 * depth.y);
                float exposed = lerp(0.51, 1.0, smoothstep(0.02, 0.50, h));
                float diffuse = 0.065 * buildup * escape * exposed * smoothstep(0.0, 0.19, density);
                if (push.cloudTuning.z == 3.0) {
                    float lowSun = 1.0 - smoothstep(0.03, 0.22, push.lightDir.y);
                    float lit = exp(-depth.x * 1.6);
                    diffuse *= (0.28 + 1.2 * lit) * (1.0 - 0.54 * lowSun);
                    direct *= 1.0 + lit * (1.9 + 3.8 * lowSun);
                    ambient *= 0.76 + 0.24 * localSun;
                    float3 tint = lerp(float3(1.0), float3(1.32, 0.91, 0.32), lowSun);
                    direct = (direct + push.lightRadiance.xyz * diffuse) * tint;
                } else {
                    direct += push.lightRadiance.xyz * diffuse;
                }
            }
"""
marker = "            result.radiance += result.transmittance * opacity * (ambient + direct);"
for module in ("world_common", "cloud_nubis", "cloud_nubis_math", "sky_atmosphere", "twilight", "sunset_halo"):
    source = snapshot("shaders/world/" + module + ".slang")
    if module == "cloud_nubis":
        assert source.count(marker) == 1
        source = source.replace(marker, extra + marker)
    (OUT / (module + ".slang")).write_text(source, encoding="utf8")
(OUT / "runner.cpp").write_text(snapshot("src/test/cpp/cloud_banding_runner.cpp"), encoding="utf8")
subprocess.run([SDK / "Bin/slangc.exe", Path(__file__).with_suffix(".slang").resolve(),
                "-I", OUT, "-target", "cpp", "-o", "cloud_generated.cpp"], cwd=OUT, check=True)
subprocess.run([CXX, "-std=c++17", "-O2", "-shared", "-static-libgcc", "-static-libstdc++",
                "runner.cpp", "-o", "study.dll"], cwd=OUT, check=True)
lib = ct.CDLL(str(OUT / "study.dll"))
entry = lib.runCloudImage
entry.argtypes = [ct.c_char_p, ct.c_void_p, ct.c_int, ct.c_int, ct.c_float, ct.c_int,
                  ct.c_int, ct.c_float, ct.c_float, ct.c_void_p]
entry.restype = None


def render(mode, elevation, frame, weather=None):
    width, height = (512, 512) if mode < 0 else (384, 168)
    rgba = np.empty((height, width, 4), dtype=np.float32)
    entry(noise, rgba.ctypes.data, width, height, 88, frame, mode, 0.59, elevation,
          weather.ctypes.data if weather is not None else None)
    assert np.isfinite(rgba).all() and rgba.min() >= -1e-6 and rgba[..., 3].max() <= 1
    return rgba


weather = render(-1, 0, 0).astype(np.float16).astype(np.float32)
rows = []
with ThreadPoolExecutor(5) as pool:
    # Negative input marks an eastern azimuth, still above the horizon.
    for y, exposure in [(0.8660254, 1.9), (-0.085, 1.45), (0.115, 6.0), (0.015, 14.0)]:
        frames = list(pool.map(lambda pair: render(*pair, weather),
                               [(mode, y, f) for mode in range(4) for f in range(8)]))
        frames = np.asarray(frames).reshape(4, 8, 168, 384, 4)
        assert np.all(frames[..., 3] == frames[0, ..., 3])
        images = np.mean(frames, axis=1)
        thick = images[0, ..., 3] < 0.1
        empty = images[0, ..., 3] == 1.0
        assert thick.any() and empty.any()
        assert np.array_equal(images[0][empty], images[1][empty])
        values = images[:, thick, :3]
        print("sunY", abs(y), "east" if y < 0 else "west", "thick", thick.sum(), "empty", empty.sum(),
              "p90/p10", np.divide(*np.percentile(values @ [0.2126, 0.7152, 0.0722], [90, 10], axis=1)),
              "median linear Y", np.median(values @ [0.2126, 0.7152, 0.0722], axis=1),
              "median R/B", np.median(values[..., 0] / np.maximum(values[..., 2], 1e-7), axis=1),
              flush=True)
        linear = np.concatenate(images[..., :3], axis=1) * exposure
        rows.append(np.clip(linear / (1.0 + linear), 0, 1) ** (1/2.2))
pixels = np.round(np.concatenate(rows, axis=0) * 255).astype(np.uint8)
Image.fromarray(pixels).save(OUT / "study.png")
