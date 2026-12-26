"""Reproduce P42's offline low-cloud survey. No runtime shaders or JARs are written.

Run scripts/test_cloud_banding.py --out build/finalband42 first for the Java noise.
Uses git snapshot 935243e, NumPy, SciPy, Vulkan SDK Slang and MinGW on Windows.
"""
from concurrent.futures import ThreadPoolExecutor
import ctypes
import hashlib
import os
from pathlib import Path
import subprocess

import numpy as np
from scipy import ndimage

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "build/cloud-morphology"
CENTRES = [(-27807, 36594), (0, 0), (17280, -9536), (-4312, 7304)]
STEP = 12


def snapshot(path):
    return subprocess.check_output(["git", "show", "935243e:" + path], cwd=ROOT).decode("utf8")


# Clear weather at 83% only. This is a test of spatial organisation, not a
# drop-in replacement for the animation, controls or multi-layer integration.
REGION = """
    if (layer == 0) {
        float2 uv = float2(dot(world,float2(0.82,-0.57)),dot(world,float2(0.57,0.82)));
        float4 lift = volumeCloudNoise.SampleLevel(float3(uv.x/8280.0,0.713,uv.y/6320.0),0.0);
        float2 bend = uv + (lift.ba - 0.5) * float2(1710.0,1390.0);
        float4 band = volumeCloudNoise.SampleLevel(float3(bend.x/5220.0,0.355,bend.y/2360.0),0.0);
        float4 gap = volumeCloudNoise.SampleLevel(float3(bend.x/1640.0,0.124,bend.y/1220.0),0.0);
        float front = 0.68*band.r + 0.32*gap.r;
        float weight = smoothstep(0.25,0.73,front);
        col.coverage = saturate(0.398 + (front - 0.50)*1.94);
        float buoyancy = smoothstep(0.39,0.78,0.58*gap.r + 0.42*band.g);
        float base = 0.03 + 0.445*smoothstep(0.24,0.77,lift.r) + 0.018*gap.r;
        float depth = (0.17 + 0.26*weight + 0.53*buoyancy)*(0.98-base);
        col.bounds = float2(base,depth);
        col.xz = q + (band.ba-0.5)*0.14;
        return col;
    }
"""

SURVEY = """
public float4 survey(WorldPush push, float2 xz) {
    float bottom = 1e5, top = -1e5, weight = 0.0;
    for (int i=0; i<80; ++i) {
        float y = cloudBase(push,0) + (float(i)+0.5)*cloudHeight(push,0)/80.0;
        float d = cloudDensity(push,float3(xz.x,y,xz.y),0,true);
        if (d < 0.15) continue;
        bottom = min(bottom,y);
        top = max(top,y);
        weight += d;
    }
    float2 bounds = cloudColumnBounds(push,float3(xz.x,0,xz.y),0);
    return float4(bottom,top,weight*5.1,bounds.x);
}
"""


def compile_variant(mode):
    folder = OUT / mode
    folder.mkdir(exist_ok=True, parents=True)
    for name in ("world_common", "cloud_nubis_math"):
        (folder / (name + ".slang")).write_text(snapshot("shaders/world/" + name + ".slang"), "utf8")
    src = snapshot("shaders/world/cloud_nubis.slang")
    if mode == "scale":
        assert src.count("/ 1230.0") == 1
        src = src.replace("/ 1230.0", "/ 2460.0")
    if mode == "tuned":
        k = src.index("    float4 weather =")
        src = src[:k] + REGION + src[k:]
        k = src.index("    float threshold = 0.76")
        src = src[:k] + "    body = lerp(body,0.56,0.46*(1.0-smoothstep(0.40,0.85,localHeight)));\n" + src[k:]
    (folder / "cloud_nubis.slang").write_text(src + SURVEY, "utf8")
    shader = snapshot("src/test/slang/cloud_banding_test.slang").split("    if (dimensions.w == -5.0)")[0]
    coords = ", ".join(f"float2({x},{z})" for x,z in CENTRES)
    shader += f"""
    float2 regions[4] = {{ {coords} }};
    float2 xz = regions[push.frameIndex] + (float2(tid.xy)-dimensions.xy*0.5)*{STEP}.0;
    results[tid.y * uint(dimensions.x) + tid.x] = survey(push, xz);
}}
"""
    (folder / "survey.slang").write_text(shader, "utf8")
    (folder / "runner.cpp").write_text(snapshot("src/test/cpp/cloud_banding_runner.cpp"), "utf8")
    slang = Path(os.environ["VULKAN_SDK"]) / "Bin/slangc.exe"
    subprocess.run([slang, "survey.slang", "-target", "cpp", "-o", "cloud_generated.cpp"], cwd=folder, check=True)
    subprocess.run([os.environ.get("CLOUD_TEST_CXX", "D:/program/mingw64/bin/g++.exe"),
                    "-std=c++17", "-O2", "-shared", "-static-libgcc", "-static-libstdc++",
                    "runner.cpp", "-o", "survey.dll"], cwd=folder, check=True)
    entry = ctypes.CDLL(str(folder / "survey.dll")).runCloudImage
    entry.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_int, ctypes.c_int, ctypes.c_float,
                      ctypes.c_int, ctypes.c_int, ctypes.c_float, ctypes.c_float]
    entry.restype = None
    return entry


def widths(mask):
    transitions = np.diff(np.pad(mask.astype("int8"), ((0, 0), (1, 1))), axis=1)
    return (np.where(transitions < 0)[1] - np.where(transitions > 0)[1]) * STEP


def stats(field, fraction=0.30):
    base, top, weight, _ = field.transpose(2, 0, 1)
    core = weight >= np.quantile(weight, 1 - fraction)
    assert abs(core.mean() - fraction) < 0.001
    blobs, _ = ndimage.label(core)
    areas = np.bincount(blobs.ravel())[1:]
    spans = np.concatenate((widths(core), widths(core.T)))
    def spread(height):
        return np.diff(np.percentile(height[core], [10, 90]))[0]
    return [100 * (weight > 0).mean(), spans.mean(), (areas >= 12).sum(),
            100 * areas.max() / areas.sum(), spread(base), spread(top)]


def main():
    data = (ROOT / "build/finalband42/noise.rgba").read_bytes()
    assert hashlib.sha256(data).hexdigest() == "ed7955538bdd4a17235a103c29d40cb4620540f5121bcf7707a134b8d0dea643"
    noise = ctypes.create_string_buffer(data)
    print("mode, region, occupied%, run, components>=12, largest%, baseSpread, topSpread")
    for mode in ("p42", "scale", "tuned"):
        run = compile_variant(mode)

        def sample(index):
            values = np.empty((224, 320, 4), dtype=np.float32)
            run(noise, values.ctypes.data, 320, 224, 0, index, 0, 0.83, 0.4)
            assert np.isfinite(values).all()
            np.save(OUT / mode / f"map{index}.npy", values)
            return stats(values)

        with ThreadPoolExecutor(max_workers=3) as pool:
            rows = np.array(list(pool.map(sample, range(len(CENTRES)))))
        for i, row in enumerate(rows):
            print(mode, i, row.round(3))
        print(mode, "mean", rows.mean(axis=0).round(3), flush=True)


if __name__ == "__main__":
    main()
