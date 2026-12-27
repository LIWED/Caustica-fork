"""Render full production Slang clouds with actual Java-generated noise on CPU.

The temporal mean is a quadrature diagnostic, not a simulation of RR/FG.
--legacy changes only the production view sample point to its old midpoint in a
temporary module copy; its exact diff is saved and the same band gate must fail.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import ctypes
import difflib
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--original-edges", action="store_true",
                    help="run the same survey with the previous cloud erosion")
parser.add_argument("--decks", action="store_true", help="exercise HPC4 cloud decks and clearing in the image sweeps")
parser.add_argument("--profiles", action="store_true", help="use HPC3 profiles for the image and fragment sweeps")
parser.add_argument("--legacy", action="store_true")
parser.add_argument("--grazing-only", action="store_true")
parser.add_argument("--survey-light-depth", action="store_true",
                    help="compare quality-1 low-cloud sunlight with and without a long same-layer tail")
parser.add_argument("--reference-steps", type=int, default=384, choices=(384, 768))
parser.add_argument("--frames", type=int, default=32)
parser.add_argument("--workers", type=int, default=4,
                    help="independent CPU frames; this is not a GPU timing test")
parser.add_argument("--out", type=Path)
parser.add_argument("--larger-banks", action="store_true", help="use the grouped weather and wider bodies")
parser.add_argument("--survey-fragments", action="store_true", help="low-elevation distant cloud stability")
parser.add_argument("--survey-tower", action="store_true",
                    help="check the tunnel, rebasing and bank connectivity at matched weather")
parser.add_argument("--survey-banks", action="store_true",
                    help="measure connected low clouds over the four P42 study regions")
args = parser.parse_args()
assert 1 <= args.frames <= 256
assert 1 <= args.workers <= 32
OUT = args.out or ROOT / "build/cloud-banding-regression" / ("legacy" if args.legacy else "current")
OUT = OUT.resolve()
OUT.mkdir(parents=True, exist_ok=True)
MODULES = OUT / "modules"
MODULES.mkdir(exist_ok=True)
SDK = Path(os.environ.get("VULKAN_SDK", r"F:\mygit\test\Caustica_n\Caustica-fork\.toolchain\VulkanSDK\1.4.350.0"))
JAVA = Path(os.environ.get("JAVA_HOME", r"D:\program\java25"))
GXX = os.environ.get("CLOUD_TEST_CXX", r"D:\program\mingw64\bin\g++.exe")
started = time.perf_counter()

source_digests = {}
for relative in ("src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtCloudNoise.java",
                 "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtCloudProfiles.java",
                 "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtCloudTower.java",
                 "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtCloudFluid.java",
                 "src/test/slang/cloud_banding_test.slang", "src/test/cpp/cloud_banding_runner.cpp"):
    source_digests[relative] = hashlib.sha256((ROOT / relative).read_bytes()).hexdigest()
for name in ("world_common.slang", "cloud_nubis_math.slang", "twilight.slang", "cloud_nubis.slang"):
    source = ROOT / "shaders/world" / name
    source_digests[name] = hashlib.sha256(source.read_bytes()).hexdigest()
    shutil.copy2(source, MODULES / name)
cloud_path = MODULES / "cloud_nubis.slang"
cloud = cloud_path.read_text(encoding="utf-8")
if args.legacy:
    mutated, substitutions = re.subn(
        r"float phaseInCell = volumeCloudStratumPhase\(rayPhase, i, layer\);\s*"
        r"float nearT = lerp\(a, b, 0.5 \* phaseInCell\);\s*"
        r"float farT = lerp\(a, b, 0.5 \* \(phaseInCell \+ 1.0\)\);",
        "float nearT = (a + b) * 0.5; float farT = nearT;", cloud)
    assert substitutions == 1, "the legacy probe must change exactly one production sample pair"
    (OUT / "legacy-mutation.patch").write_text("".join(difflib.unified_diff(
        cloud.splitlines(True), mutated.splitlines(True), fromfile="production", tofile="legacy-probe")), encoding="utf-8")
    cloud = mutated
# Count the paired density calls in the temporary CPU module only.
cloud = cloud.replace("public struct VolumeCloudResult {", "public struct VolumeCloudResult { float pairs = 0;")
pair_start = "float nearHeight, farHeight, nearTower, farTower;"
assert cloud.count(pair_start) == 1
cloud = cloud.replace(pair_start, "result.pairs += 1; " + pair_start)
# Appending inside the module keeps private helpers private in production.
cloud += """
public float4 probeProfiles(WorldPush push, float2 xz, float h, int layer) {
    float3 p = float3(xz.x, 0, xz.y);
    float2 column = cloudColumn(push, p, layer).bounds;
    p.y = cloudBase(push, layer) + (column.x + column.y * h) * cloudHeight(push, layer);
    float localHeight;
    float previous = cloudDensity(push, p, layer, true, localHeight, 1);
    push.cloudShadow.x += float(1u << 20u);
    float coarse = cloudDensity(push, p, layer, false);
    float fine = cloudDensity(push, p, layer, true, localHeight, 1);
    float2 shift = float2(4096, -2048);
    p.xz -= shift;
    push.camOffset.xz -= shift;
    push.cloudAnchor.xy += shift;
    return float4(previous, coarse, fine, cloudDensity(push, p, layer, true, localHeight, 1));
}

public float4 probeDeck(WorldPush push, float2 xz, float h, int layer) {
    float3 p = float3(xz.x, 0, xz.y);
    float2 col = cloudColumn(push,p,layer).bounds;
    p.y = cloudBase(push,layer) + (col.x + col.y * h) * cloudHeight(push,layer);
    float coarse = cloudDensity(push,p,layer,false);
    float fine = cloudDensity(push,p,layer,true);
    float2 shift = float2(4096,-2048);
    p.xz -= shift;
    push.camOffset.xz -= shift;
    push.cloudAnchor.xy += shift;
    return float4(coarse, fine, cloudDensity(push,p,layer,true), col.y);
}

public float4 probeTopSlope(WorldPush push, float x, float z) {
    float3 p = float3(x, 270, z);
    float2 slope = lowCloudTopSlope(push, p, 0.0);
    return float4(slope, lowCloudTopSlope(push, p, 1.0));
}

public float4 probeUpperTransmission(WorldPush push) {
    float3 dir = push.lightDir.xyz;
    float3 p = float3(100, 64, 100);
    float3 values = float3(upperLayerTransmission(push, p + 410 * dir, 0, dir),
                           upperLayerTransmission(push, p + 1150 * dir, 1, dir),
                           upperLayerTransmission(push, p + 1500 * dir, 2, dir));
    push.cloudShadow.z = 0.0;
    return float4(values, upperLayerTransmission(push, p, 0, dir));
}

public VolumeCloudResult cloudBandingReference(WorldPush push, float3 origin,
        float3 direction, int budget, float phase) {
    return integrateCloudSteps(push, origin, direction, 16384.0, 1.0, 1, budget, phase);
}

public float4 probeSchedule(WorldPush push, float2 uv, float control) {
    push.cloudShadow.x = 512+64+16+8;
    push.cloudTower.z = 1;
    push.cloudShape.x = 11685;
    float3 p = float3(3065.5+1280*(uv.x-.5),cloudBase(push,0)+185,512.5+1280*(uv.y-.5));
    if (push.frameIndex == 0u) {
        float d = uv.x;
        float bias = cloudSoftnessBias(uint((control+1)*1024));
        return float4(cloudEdgeDensity(d,bias),cloudEdgeDensity(d,0),cloudEdgeDensity(0,bias),cloudEdgeDensity(1,bias));
    }
    push.weather.x = control;
    int index;
    float2 blend;
    float4 local = towerSpace(push,p,index,blend);
    if (push.frameIndex == 1u) {
        float a = cloudDensity(push,p,0,true);
        float b = cloudDensity(push,p,0,false);
        float2 offset = float2(4096,-2048);
        push.camOffset.xz -= offset;
        push.cloudAnchor.xy += offset;
        p.xz -= offset;
        return float4(a,b,cloudDensity(push,p,0,true),towerClearance(push,p));
    }
    if (push.frameIndex == 2u) {
        push.camOffset.x = 3328.0 + 13000.0*uv.x;
        p.xz = float2(3065.5,512.5);
        local = towerSpace(push,p,index,blend);
        return float4(blend,towerClearance(push,p),float(index));
    }
    p.x = 1664 + (uv.x-.5)*16;
    float tower = cloudDensity(push,p,0,true);
    push.cloudTower.z = 0;
    return float4(tower,cloudDensity(push,p,0,true),0,0);
}

public float4 probeSkip(WorldPush push, float2 uv, float altitude) {
    push.cloudTower.z = 1;
    push.cloudTuning.x = 1;
    uint mode = push.frameIndex % 3u;
    push.cloudShadow.x = float((mode == 0u ? 8u : 24u) + (push.frameIndex / 3u)*64u);
    if (mode == 1u) push.cloudShadow.x += float(1u << 20u);
    // Exercise the full boundary path on the translated, scaled instances.
    if (mode == 2u) push.cloudShadow.x += float((1u << 18u) | (1u << 19u));
    float3 eye = float3(420, cloudBase(push,0) + altitude, 0);
    float3 dir = normalize(float3(-1, (uv.y-.5)*.55, (uv.x-.5)*.9));
    if (mode == 2u) {
        // Cell (+1,0) swaps X and Z. Exercise the scaled tower and its rim.
        eye = float3(3065.5, cloudBase(push,0) + 408.0*(0.22/3.5) + altitude*.78, 512.5 + 420*.785);
        dir = dir.zyx;
    }
    float phase = volumeCloudRayPhase(uint2(uv*1024),0,0);
    VolumeCloudResult a = integrateCloudSteps(push, eye, dir, 900, 1, 1, 64, phase);
    push.cloudShadow.x += 32;
    VolumeCloudResult b = integrateCloudSteps(push, eye, dir, 900, 1, 1, 64, phase);
    return float4(abs(a.transmittance-b.transmittance),length(a.radiance-b.radiance),a.pairs,b.pairs);
}

public float4 probeTowerRay(WorldPush push, float altitude) {
    push.cloudTower.z = 1;
    push.cloudTuning.x = 1;
    push.cloudShadow.x += 64.0 * float(push.frameIndex);
    push.frameIndex = 0; // Use identical ray jitter for the model comparison.
    float3 eye = float3(420,cloudBase(push,0)+altitude,0);
    float3 dir = float3(-1,0,0);
    float t = integrateVolumetricCloud(push,eye,dir,840,1.0).transmittance;
    float reflection = sampleCloudEnvironment(push,eye,dir).transmittance;
    float expected = integrateCloudCoarse(push,eye,dir,CLOUD_FAR).transmittance;
    float shadow = shadowColumn(push,float2(0),float3(0,1,0)).x;
    return float4(t,reflection,expected,shadow);
}

public float4 probeTower(WorldPush push, float2 local, float altitude) {
    float3 p = float3(local.x, cloudBase(push, 0) + altitude, local.y);
    float original = cloudDensity(push,p,0,true);
    push.cloudTower.z = 1;
    float fine = cloudDensity(push,p,0,true);
    float coarse = cloudDensity(push,p,0,false);
    float2 offset = float2(4096,-2048);
    push.cloudAnchor.xy += offset;
    push.camOffset.xz -= offset;
    push.cloudTower.xy -= offset;
    p.xz -= offset;
    return float4(original, fine, coarse, cloudDensity(push,p,0,true));
}

public float4 probeCloudField(WorldPush push, float2 xz, int layer) {
    if (layer >= 8) {
        int deck = layer - 8;
        float3 p = float3(xz.x, 0, xz.y);
        float2 bounds = cloudColumn(push, p, deck).bounds;
        p.y = cloudBase(push, deck) + (bounds.x + bounds.y * 0.73) * cloudHeight(push, deck);
        float h;
        float coarse = cloudDensity(push, p, deck, false);
        push.cloudShadow.x = 1;
        float old = cloudDensity(push, p, deck, true, h, 1);
        push.cloudShadow.x = 9;
        float current = cloudDensity(push, p, deck, true, h, 1);
        push.cloudAnchor.xy += float2(4096, -2048);
        push.camOffset.xz -= float2(4096, -2048);
        p.xz -= float2(4096, -2048);
        return float4(coarse, old, current, cloudDensity(push, p, deck, true, h, 1));
    }
    if (layer == 7) {
        float3 p = float3(xz.x, cloudBase(push, 0) + push.camOffset.y, xz.y);
        float rho = cloudDensity(push, p, 0, true);
        if (rho < 0.05) return float4(rho, 0, 0, 0);
        float y = float(push.frameIndex) * 0.01;
        float3 dir = float3(-sqrt(1.0 - 1.333333333*y*y), y, 0.577350269*y);
        float nearT = exp(-cloudLightDepth(push, p, 0, 3, dir).x);
        // The third low-cloud probe ends at 12 * (2^3 - 1). Keep those
        // probes identical and only extend the integration beyond them.
        float2 tail = 0;
        for (int j = 0; j < 2; ++j) {
            float stride = j == 0 ? 8.0 : 4.0;
            for (float t = 84.0 + stride * 0.5; t < 1108.0; t += stride) {
                float3 v = p + dir * t;
                if (v.y > cloudBase(push, 0) + cloudHeight(push, 0)) break;
                tail[j] += cloudDensity(push, v, 0, true) * stride * cloudExtinction(push, 0);
            }
        }
        return float4(rho, nearT, nearT * exp(-tail));
    }
    if (layer == 6) {
        float3 p = float3(xz.x, 0, xz.y);
        float2 bounds = cloudColumn(push, p, 0).bounds;
        float bottom = cloudBase(push, 0);
        float height = cloudHeight(push, 0);
        p.y = bottom + height * (bounds.x - 0.075);
        float wisps = cloudDensity(push, p, 0, true);
        push.cloudShape.w = 0;
        float clear = cloudDensity(push, p, 0, true);
        p.y = bottom + height * (bounds.x + bounds.y * 0.68);
        push.cloudStyle.x = 0;
        float still = cloudDensity(push, p, 0, true);
        push.cloudStyle.x = 2;
        float sheared = cloudDensity(push, p, 0, true);
        return float4(wisps, clear, still, sheared);
    }
    if (layer == 5) return sampleLowWeather(push, xz);
    if (layer == 3 || layer == 4) {
        // Vertical survey of actual low cloud, independent of the bounding
        // envelope. Exclude empty columns when reporting the percentiles.
        float bottom = 1e5, top = -1e5, weight = 0.0;
        if (layer == 3) push.cloudAnchor.z = 0.83;
        int count = layer == 3 ? 96 : 80;
        for (int i = 0; i < count; ++i) {
            float y = cloudBase(push, 0) + (float(i) + 0.5) * cloudHeight(push, 0) / float(count);
            float density = cloudDensity(push, float3(xz.x, y, xz.y), 0, true);
            if (density < 0.15) continue;
            bottom = min(bottom, y);
            top = max(top, y);
            weight += density;
        }
        return weight > 0.0 ? float4(bottom, top, weight, 1.0) : float4(0.0);
    }
    float3 p = float3(xz.x, cloudBase(push, layer) + 0.32 * cloudHeight(push, layer), xz.y);
    float coarse = cloudDensity(push, p, layer, false);
    float fine = cloudDensity(push, p, layer, true);
    float2 offset = float2(4096.0, -2048.0);
    push.cloudAnchor.xy += offset;
    push.camOffset.xz -= offset;
    p.xz -= offset;
    float rebased = cloudDensity(push, p, layer, true);
    push.cloudAnchor.z = 0.0;
    return float4(coarse, fine, rebased, cloudDensity(push, p, layer, true));
}
"""
# Slang's C++ Sampler3D wrapper lacks Load. The adapter fetches the exact
# integer texel at its center, with no filtering, just like SPIR-V OpImageFetch.
cloud = cloud.replace("cloudTowerClearance.Load(int4(block,0))",
                      "cloudTowerClearance.SampleLevel((float3(block)+0.5)/float3(64,64,128),0)")
cloud_path.write_text(cloud, encoding="utf-8")

generated = OUT / "cloud_generated.cpp"
subprocess.run([str(SDK / "Bin/slangc.exe"), str(ROOT / "src/test/slang/cloud_banding_test.slang"),
                "-DTEST_CLOUD_DECKS=" + ("1" if args.decks else "0"),
                "-DTEST_CLOUD_PROFILES=" + ("1" if args.profiles else "0"),
                "-DTEST_CLOUD_GROUPS=" + ("1" if args.larger_banks else "0"),
                "-DTEST_CLOUD_EDGES=" + ("0" if args.original_edges else "1"),
                "-I", str(MODULES), "-target", "cpp", "-o", str(generated)], check=True)
runner = OUT / "cloud_banding_runner.cpp"
shutil.copy2(ROOT / "src/test/cpp/cloud_banding_runner.cpp", runner)
library_path = OUT / "cloud_banding.dll"
subprocess.run([GXX, "-std=c++17", "-O2", "-shared", "-static-libgcc", "-static-libstdc++",
                str(runner), "-o", str(library_path)], check=True)

# Call the production Java generator, not a Python/C++ reimplementation of noise.
exporter = OUT / "DumpCloudNoise.java"
exporter.write_text("""package dev.comfyfluffy.caustica.rt.pipeline;
public final class DumpCloudNoise {
    public static void main(String[] args) throws Exception {
        var path = java.nio.file.Path.of(args[0]);
        java.nio.file.Files.write(path, RtCloudNoise.generate());
        java.nio.file.Files.write(path.resolveSibling("cloud_profiles.rgba"), RtCloudProfiles.generate());
        java.nio.file.Files.write(path.resolveSibling("cloud_detail.rgba"), RtCloudNoise.generateDetail());
        RtCloudTower.main(new String[]{path.resolveSibling("cloud_tower.rgba").toString()});
    }
}
""", encoding="utf-8")
java_classes = OUT / "java-classes"
java_classes.mkdir(exist_ok=True)
subprocess.run([str(JAVA / "bin/javac.exe"), "-d", str(java_classes),
                str(ROOT / "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtCloudNoise.java"),
                str(ROOT / "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtCloudProfiles.java"),
                str(ROOT / "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtCloudTower.java"),
                str(ROOT / "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtCloudFluid.java"),
                str(exporter)], check=True)
noise_path = OUT / "noise.rgba"
subprocess.run([str(JAVA / "bin/java.exe"), "-cp", str(java_classes),
                "dev.comfyfluffy.caustica.rt.pipeline.DumpCloudNoise", str(noise_path)], check=True)
noise_bytes = noise_path.read_bytes() + (OUT / "cloud_detail.rgba").read_bytes()
assert len(noise_bytes) == 2 * 64 ** 3 * 4
tower_bytes = (OUT / "cloud_tower.rgba").read_bytes()
assert len(tower_bytes) == 128*128*256*4
clearance = (OUT / "cloud_clearance.r8").read_bytes()
assert len(clearance) == 64*64*128
profiles = (OUT / "cloud_profiles.rgba").read_bytes()
assert len(profiles) == 128*128*4
noise_bytes += tower_bytes + clearance + profiles
noise = (ctypes.c_ubyte * len(noise_bytes)).from_buffer_copy(noise_bytes)
library = ctypes.CDLL(str(library_path))
entry = library.runCloudImage
entry.argtypes = [ctypes.POINTER(ctypes.c_ubyte), ctypes.POINTER(ctypes.c_float),
                  ctypes.c_int, ctypes.c_int, ctypes.c_float, ctypes.c_int,
                  ctypes.c_int, ctypes.c_float, ctypes.c_float, ctypes.POINTER(ctypes.c_float), ctypes.POINTER(ctypes.c_float)]
entry.restype = None
WIDTH, HEIGHT = 256, 144


def weather_map(coverage, shift=0, rain=0, region=None, family=None):
    rgba = np.empty((512, 512, 4), dtype=np.float32)
    index = shift if region is None else region
    mode = -6 if region is None else -7
    if family is not None:
        index, mode = family, -10
    entry(noise, rgba.ctypes.data_as(ctypes.POINTER(ctypes.c_float)),
          512, 512, rain, index, mode, coverage, 0, None, None)
    assert np.isfinite(rgba).all() and np.all((rgba >= 0) & (rgba <= 1))
    assert np.max(rgba[:, :, 2] + rgba[:, :, 3]) < 1
    return rgba.astype(np.float16).astype(np.float32)


if args.survey_fragments:
    # Hold geometry and weather still and vary only the quadrature phase.
    grid = weather_map(.36)
    shadow = np.ones((256,256,4),dtype=np.float32)
    def sample_cloud(budget, frame):
        image = np.empty((32,96,4),dtype=np.float32)
        entry(noise,image.ctypes.data_as(ctypes.POINTER(ctypes.c_float)),
              96,32,70,frame,budget,.36,.36,grid.ctypes.data_as(ctypes.POINTER(ctypes.c_float)),
              shadow.ctypes.data_as(ctypes.POINTER(ctypes.c_float)))
        return image[...,3]
    ref = sample_cloud(384,0)
    mask = (ref < .95) & (ref > .15)
    samples = np.stack([sample_cloud(0,i) for i in range(12)])
    deviation = samples.std(axis=0)[mask]
    sigma95 = np.percentile(deviation,95)
    print("Thin edge rays, mean sigma, p95, missed fraction",mask.sum(),deviation.mean(),
          sigma95,(samples[:,mask]>.99).mean(),flush=True)
    assert mask.sum() > 150 and sigma95 < .23, "distant cloud flicker"
    raise SystemExit(0)

def field(w, h, mode, altitude, coverage, index, grid):
    a = np.empty((h,w,4), dtype=np.float32)
    entry(noise, a.ctypes.data_as(ctypes.POINTER(ctypes.c_float)), w, h, altitude,
          index, mode, coverage, 0, None if grid is None else grid.ctypes.data_as(ctypes.POINTER(ctypes.c_float)), None)
    assert np.isfinite(a).all()
    return a

if args.survey_tower:
    from experiments.cloud_morphology import stats

    grid = weather_map(.59)
    curves = [field(512,1,-27,soft,.59,0,grid)[0] for soft in [0,100,200]]
    assert np.array_equal(curves[1][:,0], curves[1][:,1])
    for a in curves:
        assert np.all(np.diff(a[:,0]) >= 0) and not a[:,2].any() and np.all(a[:,3] == 1)
    assert curves[0][32,0] < curves[1][32,0] < curves[2][32,0]
    for wet in [0,.25,.55,.75,1]:
        d, coarse, rebased, radius = np.moveaxis(field(64,64,-27,wet,.59,1,grid),-1,0)
        assert np.max(np.abs(d-rebased)) < .0001 and np.all(d <= coarse+1e-5)
        # Filtered UNORM alpha can be one float ULP below 1 at fully
        # replaced texels. The integration cutoff is 0.001.
        assert not np.any((radius>0) & (d>2e-7))
        boundary = field(32,32,-27,wet,.59,3,grid)
        assert np.array_equal(boundary[...,0],boundary[...,1])
    fade = field(256,1,-27,0,.59,2,grid)[0]
    assert fade[0,0] > .05 and fade[-1,0] == 0 and np.all(np.diff(fade[:,0]) <= 0)
    assert np.max(np.abs(np.diff(fade[:,0]))) < .02
    assert not fade[fade[:,0]<1,2].any()
    wet = [field(1,1,-27,w,.59,2,grid)[0,0,1] for w in np.linspace(0,1,101)]
    assert wet[0] == 0 and wet[-1] > .85 and np.max(np.diff(wet)) < .04
    print("PASS: weather schedule, rebase, far blend, seam, clearance and edge softness")
    for mode in range(5*3):
        for height in (174, 251):
            t, light, before, after = np.moveaxis(field(64,32,-26,height,.59,mode,grid), -1, 0)
            print("skip", mode, height, before.sum(), after.sum(), t.max(), light.max(), flush=True)
            assert t.max() < 1e-6 and light.max() < 1e-6 and (after <= before).all()
            if height == 174 and mode // 3 in (0, 3):
                assert after.sum() < before.sum()
    for coverage in (.15,.399):
        a = field(32,16,-26,174,coverage,1,weather_map(coverage))
        assert np.array_equal(a[...,2],a[...,3]) and not a[...,:2].any()
    for y in [72, 174, 280, 318]:
        old, fine, coarse, rebased = np.moveaxis(field(160,160,-24,y,.59,0,grid), -1,0)
        assert np.array_equal(old[:16], fine[:16]) and np.array_equal(old[:,144:],fine[:,144:])
        assert np.allclose(fine, rebased, atol=1e-5) and np.all(fine <= coarse+1e-6)
        if y == 174:
            assert not coarse[79:82,36:125].any(), "passage blocked"
            assert coarse[65:70,70:90].max() > .25
            tunnel = coarse
        if y == 280:
            assert np.sum((coarse > .3) & (tunnel == 0)) > 100, "no overhang"
    assert not field(32,32,-24,280,0,0,weather_map(0)).any()
    tunnel_ray, ceiling_ray = [field(1,1,-25,y,.59,0,grid)[0,0] for y in (174,280)]
    print("Tower direct/reflection/coarse/shadow", tunnel_ray, ceiling_ray)
    assert tunnel_ray[0] > .99 and ceiling_ray[0] < .1 and ceiling_ray[3] < .1
    assert all(abs(v[1]-v[2]) < 1e-6 for v in (tunnel_ray, ceiling_ray))
    tower = [field(1,1,-25,174,.59,m,grid)[0,0] for m in range(5)]
    print("Model passage transmittance", [float(t[0]) for t in tower])
    assert np.array_equal(tower[1], tower[3]) and tower[3][0] > .99 and tower[4][0] < .1
    assert all(abs(t[1]-t[2]) < 1e-6 for t in tower)
    print("PASS: opening, overhang, rebase, coarse bound, disabled and outside fallback")
    for coverage, family in ((.59, 0), (.83, 0), (.59, 4)):
        def measure(index):
            index += 8 if family == 4 else 0
            grid = weather_map(coverage, region=index)
            a = field(320,224,-8,0,coverage,index,grid)
            return stats(a, .15 if coverage < .7 else .30)
        with ThreadPoolExecutor(max_workers=args.workers) as pool:
            data = np.array(list(pool.map(measure,range(8))))
        print("Bank survey", coverage, "family", family, data.round(2), flush=True)
        baseline, grouped = data.reshape(2,4,-1).mean(axis=1)
        print("Means original / grouped", baseline.round(2), grouped.round(2), flush=True)
        if family == 0:
            assert grouped[1] > baseline[1] * 1.15 and abs(grouped[0] - baseline[0]) < 3
    raise SystemExit(0)

if args.survey_light_depth:
    for coverage in (.59, .83):
        grid = weather_map(coverage)
        for elevation in (10, 40, 85):
            # x/z spaced 16 blocks, 32 cell centers in the 408-block clear envelope.
            samples = np.empty((32, 128, 128, 4), dtype=np.float32)
            for i, plane in enumerate(samples):
                entry(noise, plane.ctypes.data_as(ctypes.POINTER(ctypes.c_float)),
                      128, 128, (i + .5) * 408 / 32, elevation, -21, coverage, 0,
                      grid.ctypes.data_as(ctypes.POINTER(ctypes.c_float)), None)
            assert np.isfinite(samples).all() and np.all((samples >= 0) & (samples <= 1))
            points = samples[samples[..., 0] >= .05]
            assert np.all(points[:, 2:] <= points[:, 1:2])
            lit = points[points[:, 1] > .5]
            assert len(lit) > 0
            counts = (lit[:, 2:] < .25).sum(axis=0)
            mae = np.abs(points[:, 2] - points[:, 3]).mean()
            print(f"coverage={coverage} sin={elevation/100} occupied={len(points)} lit={len(lit)} "
                  f"below25(step8,step4)={counts.tolist()} share={counts[1]/len(lit):.2%} MAE={mae:.6f}")
            light_depth = 16
            raw = np.empty((light_depth, 128, 128, 4), dtype=np.float32)
            entry(noise, raw.ctypes.data_as(ctypes.POINTER(ctypes.c_float)),
                  128, 128*light_depth, 0, elevation, -22, coverage, 0,
                  grid.ctypes.data_as(ctypes.POINTER(ctypes.c_float)), None)
            field = raw[..., 0].astype(np.float16).astype(np.float32)
            assert field.min() >= 0 and field.max() <= 6
            # Independent trilinear lookup for this interior survey. Fixed camera
            # at (100,100), no wind. Grid center snaps to (96,96).
            iy, iz, ix = np.nonzero(samples[..., 0] >= .05)
            sy = elevation / 100
            u = ((ix-64)*16 - 96 - 84*np.sqrt(1-4*sy*sy/3))/24 + 63.5
            v = ((iz-64)*16 - 96 + 84*sy/np.sqrt(3))/24 + 63.5
            w = ((iy+.5)/32 + 84*sy/408)*light_depth - .5
            assert min(u.min(), v.min()) >= 0 and max(u.max(), v.max()) < 127
            tau = np.zeros_like(w)
            for du in (0, 1):
                for dv in (0, 1):
                    for dw in (0, 1):
                        x, z, y = u.astype(int)+du, v.astype(int)+dv, w.astype(int)+dw
                        tau += (1-abs(x-u))*(1-abs(z-v))*(1-abs(y-w))*field[np.minimum(y,light_depth-1), z, x]
            t = np.clip(((w+.5)/light_depth-.93)/.07, 0, 1)
            predicted = points[:, 1]*(1+(np.exp(-tau)-1)*(1-t*t*(3-2*t)))
            baseline = np.abs(points[:, 1] - points[:, 3]).mean()
            error = np.abs(predicted - points[:, 3]).mean()
            print(f"  direct T vs 4-block reference: near MAE={baseline:.5f} volume MAE={error:.5f}")
            assert error < baseline, "same-layer light grid failed to improve on near probes"
            np.save(OUT / f"sample{round(coverage*100)}_{elevation}.npy", samples)
    raise SystemExit(0)

# Layer response must be continuous, bounded and ordered for the entire
# drying curve, even when variable coverage and live precipitation are off.
moisture = field(1001,1,-31,0,.74,0,None)[0]
assert np.all((moisture >= 0) & (moisture <= 1))
assert np.all(np.diff(moisture,axis=0) >= 0) and np.max(np.diff(moisture,axis=0)) < .003
assert np.all(np.diff(moisture[:,:3],axis=1) >= -1e-6)
assert np.all(moisture[0,:3] == 0) and np.all(moisture[-1] == 1)
assert moisture[500,0] < moisture[500,1] < moisture[500,2]
print("HPC4 half moisture", moisture[500,:3], flush=True)
for mode in (0,4):
    grids = [field(512,512,-32,wet,.74,mode,None).astype(np.float16).astype(np.float32)
             for wet in (0.,1.)]
    assert np.all(grids[1][...,0] >= grids[0][...,0]), "storm opened low deck"
    samples = []
    for layer in range(3):
        planes = np.stack([field(96,64,-33,h,.74,mode+layer+8*wet,grids[wet])
                           for wet in (0,1) for h in (.18,.50,.79)])
        coarse, fine, rebased, thickness = np.moveaxis(planes,-1,0)
        assert np.all((fine >= 0) & (fine <= coarse+1e-6) & (coarse <= 1.00001))
        assert np.allclose(fine,rebased,atol=1e-5) and np.all(thickness > 0)
        samples.append(fine)
        if mode:
            assert np.mean(abs(fine - old_decks[layer])) > .005, ("inactive deck",layer)
            assert fine[3:].mean() > fine[:3].mean(), ("no wet response",layer)
            assert not field(32,32,-33,.5,0,mode+layer+8,weather_map(0)).take([0,1],axis=2).any()
            print("HPC4 layer", layer, "clear/wet", fine[:3].mean(),fine[3:].mean(),flush=True)
    old_decks = samples
print("PASS: HPC4 decks, wet response, rebase, empty weather and coarse bound",flush=True)

weather = weather_map(.74)
survey_weather = weather_map(.83)
shifted_weather = weather_map(.74, shift=24)
# Same density query for camera/light taps, with and without the LUT.
for layer in range(3):
    data = np.stack([field(96,80,-30,h,.74,layer,weather) for h in (.09,.25,.50,.72,.88)])
    previous, coarse, fine, rebased = np.moveaxis(data, -1, 0)
    assert np.all((fine >= 0) & (fine <= coarse + 1e-6) & (coarse <= 1.00001))
    assert np.allclose(fine, rebased, atol=1e-5)
    if layer == 0:
        print("HPC3 mean density by height",previous.mean((1,2)),fine.mean((1,2)),flush=True)
        assert np.abs(fine-previous).mean() > .01 and (coarse-fine).mean() > .001
        assert .55 < fine.mean()/previous.mean() < 1.45
    else:
        assert np.array_equal(previous, fine), "profile changed a higher deck"
assert not field(96,80,-30,.48,0,0,weather_map(0)).any()
print("PASS: HPC3 rebase, coarse bound, empty weather and isolated low deck",flush=True)
# A flat coverage ramp with known x and z slopes. Full tower samples
# must drop weather normals. The last three cache cells must never wrap.
grid = np.zeros_like(weather)
z, x = np.indices(grid.shape[:2])
grid[...,2] = x / 2048.
grid[...,3] = (512-z) / 1024.
slopes = field(260, 8, -29, 90, .74, 0, grid)
assert np.allclose(slopes[:, :232, :2], [408/(24*2048), -408/(24*1024)], atol=1e-6)
assert not slopes[..., 2:].any() and not slopes[:,253:,:].any()
assert np.all(np.diff(slopes[:,238:,0], axis=1) <= 1e-6)
assert np.array_equal(weather[:, 1:], shifted_weather[:, :-1])
assert np.array_equal(weather, weather_map(.74, shift=1))
assert not weather_map(0, rain=1)[:, :, 0].any()
wet = weather_map(.74, rain=1)
assert np.all(wet[:, :, 0] >= weather[:, :, 0]) and np.all(wet[:, :, 2] <= weather[:, :, 2])
assert np.all(survey_weather[:, :, 0] >= weather[:, :, 0])
print("PASS: weather map grid shift, coverage and wet cloud bounds", flush=True)

families = [weather_map(.74, family=i) for i in range(5)]
assert np.array_equal(families[0], weather)
for i, family in enumerate(families):
    assert all(np.abs(family - other).mean() > .01 for other in families[:i])
assert families[3][:, :, 3].mean() > families[1][:, :, 3].mean() > families[4][:, :, 3].mean()
assert not weather_map(.74, family=5)[:, :, 1].any(), "tower cutoff"
assert weather_map(.74, family=6)[:, :, 2].std() < weather[:, :, 2].std() * .1
print("PASS: distinct families, tower cutoff and regional relief", flush=True)


shadows = None


def render(altitude, frame, budget, texture=None, width=WIDTH, height=HEIGHT, vertical=.40):
    values = np.empty((height, width, 4), dtype=np.float32)
    if texture is None:
        texture = survey_weather if budget == -4 else weather
    coverage = .59 if budget in (-19, -20) or (budget == -11 and frame >= 2) else .83 if budget in (-4, -8) else .74
    entry(noise, values.ctypes.data_as(ctypes.POINTER(ctypes.c_float)),
          width, height, altitude, frame, budget, coverage, vertical,
          texture.ctypes.data_as(ctypes.POINTER(ctypes.c_float)),
          None if shadows is None else shadows.ctypes.data_as(ctypes.POINTER(ctypes.c_float)))
    assert np.isfinite(values).all(), "nonfinite cloud integral"
    assert np.all((values[:, :, 3] >= 0) & (values[:, :, 3] <= 1)), "unbounded transmittance"
    assert np.all(values[:, :, :3] >= 0), "negative radiance"
    return values


def save_image(name, values):
    sky = np.array([0.35, 0.45, 0.60], dtype=np.float32)
    color = values[:, :, :3] + values[:, :, 3, None] * sky
    display = np.clip((1 - np.exp(-color)) ** (1 / 2.2), 0, 1)
    Image.fromarray((display * 255).astype(np.uint8)).save(OUT / (name + ".png"))
    np.save(OUT / (name + ".npy"), values)


if args.grazing_only:
    weather = weather_map(.59)
    shadows = np.ones((256, 256, 4), np.float32)
    for east in (0, 1):
        sequence = []
        for y in np.arange(0.008, 0.19, 0.00025):
            tile = render(64, east, -19, width=16, height=16, vertical=y)
            shadows[120:136, 120:136] = tile.astype(np.float16)
            sequence.append(render(64, east, -20, width=6, height=6, vertical=y))
        levels = np.stack(sequence)
        delta = np.abs(np.diff(levels, axis=0))
        print("east" if east else "west", "worst and p99.9 tick delta (shaft, ground, uncached shaft, ground)",
              delta.max(axis=(0,1,2)), np.percentile(delta, 99.9, axis=(0,1,2)), flush=True)
        assert delta.max() < .20 and np.percentile(delta, 99.9) < .10
    raise SystemExit(0)

# Only a bright opening with dark surroundings admits the extra source.
shadows = np.zeros((256,256,4),np.float32)
assert not render(64,0,-28,width=1,height=1).any()
shadows[121:135,121:135] = 1
opening = render(64,0,-28,width=1,height=1)[0,0]
assert opening[0] > .90 and not opening[1:].any()
shadows.fill(1)
assert not render(64,0,-28,width=1,height=1).any()
print("PASS: rain-break opening, overcast, clear, off, night and no-cache gates",flush=True)

# Three windows, each open through all decks. Follow their parallel
# solar lines upwards by 32 blocks (+7,+2 texels at this sun direction).
for value in (0., 1.):
    shadows.fill(value)
    assert not render(64,1,-34,width=256,height=256)[...,0].any()
shadows.fill(0)
# First close only the low deck. The two upper decks are transparent
# throughout, including bilinear samples straddling a window boundary.
shadows[...,1:3] = 1
columns = np.array([88,128,168])
for x in columns:
    shadows[124:133,x-4:x+5] = 1
windows = render(64,1,-34,width=256,height=256)
assert np.all(windows[128,columns,0] > .45)
shadows[124:133,124:133,1] = 0
blocked = render(64,1,-34,width=256,height=256)
assert blocked[128,128,0] == 0 and np.all(blocked[128,columns[::2],0] > .45)
assert render(64,0,-34,width=256,height=256)[128,128,0] == windows[128,128,0]
shadows = windows.astype(np.float16).astype(np.float32)
for height, xshift, zshift in ((64,0,0),(96,7,2),(128,14,4)):
    light, rebased, side, forward = np.moveaxis(render(height,0,-35,width=256,height=256),-1,0)
    assert np.max(abs(light-rebased)) < 1e-5
    row = light[128+zshift]
    assert np.all(row[columns+xshift] > .1) and np.all(row[columns[:2]+xshift+20] == 0)
    assert np.all(side > 8*forward)
assert not render(600,0,-35,width=256,height=256)[...,0].any()
print("PASS: three parallel solar columns, upper blocking, clear/opaque, rebase and ceiling",flush=True)

# Upload the production shadow integral in exactly the GPU channel format.
shadows = render(90, 0, -15, width=256, height=256).astype(np.float16).astype(np.float32)
assert np.max(abs(shadows[..., :3].prod(axis=2) - shadows[..., 3])) < .001
assert shadows[..., 3].min() < .4 and shadows[..., 3].max() > .8
shift = render(90, 8, -15, width=256, height=256).astype(np.float16)
assert np.array_equal(shadows[:, 1:], shift[:, :-1]), "shadow window slid on camera movement"
rebased = render(90, 16, -15, width=256, height=256).astype(np.float16)
assert np.max(abs(rebased - shadows)) < .001, "terrain rebase moved cloud shadow"
assert (render(90, 1, -15, width=32, height=32) == 1).all(), "below-horizon cache"
assert (render(90, 2, -15, width=32, height=32)[..., 1:3] == 1).all(), "hidden upper layers cast shadows"
ground, air, gap, above = np.moveaxis(render(90, 0, -16, width=160, height=160), -1, 0)
assert np.max(abs(ground - shadows[48:208, 48:208, 3])) < 1e-5
assert np.max(abs(ground - air)) < 1e-5 and (above == 1).all()
assert np.min(gap - air) >= -1e-5 and np.max(gap - air) > .01
assert np.allclose(render(90, 5, -16, width=160, height=160)[..., 2], air, atol=1e-6)
saved = shadows
shadows = np.ones_like(saved)
# Exercise the same quadrature with camera and environment compiler specializations.
nonempty_rays = 0
for i in range(18):
    for altitude in (95, 310, 800):
        diff = render(altitude,i,-36,width=32,height=16)
        nonempty_rays += np.count_nonzero(diff[...,3] > .01)
        assert not diff[...,:3].any(), ("grid integrals diverged",i,altitude,diff.max((0,1)))
assert nonempty_rays > 1000
print("PASS: 27648 matched grid rays, identical radiance, transmittance and motion moments",flush=True)
moving_hits = 0
for i in range(12):
    grid = field(512,512,-37,100,.74,i,None).astype(np.float16).astype(np.float32)
    diff = render(100,i,-38,grid,width=48,height=24)
    assert not diff[...,:3].any(), ("moving cloud integrals diverged",i,diff.max((0,1)))
    moving_hits += np.count_nonzero(diff[...,3] > .01)
assert moving_hits > 1000
print("PASS: 13824 dynamic rays, matching camera, weather, wind and cloud coverage",flush=True)
# A synthetic white texture has no effect in the outer analytic fallback.
# Probe the fully cached area separately, then clear real coverage at all distances.
clear = render(90, 0, -16, width=160, height=160)
assert np.allclose(clear, 1, atol=1e-6), "white cache boosted shafts"
for option in (1, 2, 3):
    assert (render(90, option, -16) == 1).all(), "empty sky, disabled shadows or clouds"
edge = render(90, 0, -16)
fallback = render(90, 4, -16)
assert np.array_equal(edge[:, [0, -1]], fallback[:, [0, -1]])
assert np.allclose(render(90, 5, -16, width=160, height=160)[..., 2], 1, atol=1e-6)
shadows[..., 1:] = .25
shadowed = render(90, 0, -17)
assert np.allclose(shadowed[..., :3], [.0625, .25, 1]) and (shadowed[..., 3] == 1).all()
bright, dim = [render(90, mode, -18, width=96, height=64) for mode in (0, 1)]
assert np.array_equal(bright[..., 3], dim[..., 3])
assert np.all(dim[..., :3] <= bright[..., :3] + 1e-6)
assert np.max(bright[..., :3] - dim[..., :3]) > .01, "upper deck failed to attenuate low cloud"
shadows = saved
print("PASS: layered shadows, snapped grid, shared air/ground projection, gap and empty sky", flush=True)

def horizon(reach, clipped=0):
    return render(88, clipped, -11, width=96, height=32, vertical=reach)[:, :, 3]


assert np.all(horizon(512) == 1) and np.all(horizon(16384, 1) == 1)
near, default, far = (horizon(reach) for reach in (5400, 10240, 16384))
assert near.mean() > default.mean() > far.mean()
assert np.mean((near > .99) & (default < .9)) > .01, "distant cloud horizon missing"
print("Horizon mean transmittance:", near.mean(), default.mean(), far.mean(), flush=True)

horizon_weather = weather_map(.59)
def island_horizon(reach, mode):
    return render(111, mode, -11, horizon_weather, width=128, height=32, vertical=reach)[..., 3]

for reach in (512, 6465, 10240, 16384):
    old, enhanced = (island_horizon(reach, mode) for mode in (2, 3))
    # The marcher stops at T <= .005. Denser rays may reach this floor
    # one interval earlier, so compare only the resolvable remainder.
    assert np.all(enhanced <= np.maximum(.005, old + 1e-5))
    assert np.all(island_horizon(reach, 4) == 1)
    if reach == 512:
        assert np.all(enhanced == 1)
    if reach == 6465:
        assert enhanced.mean() < old.mean() - .01
    print(f"Island low horizon T, {reach} blocks: {old.mean():.4f} -> {enhanced.mean():.4f}", flush=True)

immersed = render(280, 0, -13, width=96, height=48)
opaque_delta = immersed[immersed[:, :, 3] < .005, :3]
assert len(opaque_delta) > 100
print("Opaque bank far-clip change, median radiance delta:", np.median(opaque_delta), flush=True)
assert np.median(opaque_delta) < .001, "far clip moved the visible part of the cloud"

edge_error = np.abs(render(0, 0, -9) - render(0, 24, -9, shifted_weather))
assert edge_error[:, 22:-22].max() < 1e-5, "weather moved when the camera crossed a texel"
assert edge_error.max() < .03, "weather window visible at distant fallback"
print("Weather window shift, max delta including far edges:", edge_error.max())

wisps, disabled, still, sheared = np.moveaxis(render(0, 0, -12), -1, 0)
assert not disabled.any() and np.mean(wisps > .01) > .01, "fractus switch ineffective"
assert np.mean(abs(still - sheared)) > .01, "wind shear did not change upper lobes"
print("PASS: detached fractus and shear at cloud shoulders", flush=True)

if args.survey_banks:
    from experiments.cloud_morphology import stats

    def bank_stats(region):
        field = render(0, region, -8, weather_map(.83, region=region), 320, 224)
        np.save(OUT / f"region-{region}.npy", field)
        return stats(field)

    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        rows = np.array(list(pool.map(bank_stats, range(4))))
    print("Occupied %, run length, components, largest %, base and top spread:", rows.round(2))
    print("Regional means:", rows.mean(axis=0).round(2), flush=True)

for layer in (0, 1, 2):
    coarse, old, current, rebased = np.moveaxis(render(0, layer, -23), -1, 0)
    assert np.all(current <= coarse) and np.allclose(current, rebased, atol=1e-5)
    if layer == 2:
        assert np.array_equal(current, old), "cirrus should retain its ice profile"
    else:
        delta = np.abs(current - old).mean()
        ratio = current.mean() / old.mean()
        print(f"Layer {layer} rim change {delta:.6f}, mean density ratio {ratio:.4f}")
        assert delta > .001 and .85 < ratio < 1.15
for layer in (0, 1, 2):
    # Negative budgets select a density slice instead of a camera ray.
    field = render(0, 0, -1 - layer)
    coarse, fine, rebased, disabled = np.moveaxis(field, -1, 0)
    assert np.all((fine <= coarse) & (coarse <= 1)), "erosion added density"
    assert np.max(np.abs(fine - rebased)) < 1e-5, "terrain origin moved cloud contours"
    assert not disabled.any(), "clouds persisted at zero coverage"
    occupied = np.mean(fine > 0.01)
    assert 0.01 < occupied < 0.95, ("flat field", layer, occupied)
    assert np.mean(coarse - fine) > 0.001, "edge erosion has no measurable effect"
    print(f"Layer {layer} occupied {occupied:.3f}, average erosion {np.mean(coarse - fine):.4f}")

survey = render(0, 0, -4)
nonempty = survey[survey[:, :, 3] > 0]
assert 0 < len(nonempty) < WIDTH * HEIGHT
assert np.all(nonempty[:, 1] >= nonempty[:, 0])
heights = np.percentile(nonempty[:, :2], (10, 50, 90), axis=0)
print("Low cloud base/top p10, p50, p90 at 83% coverage:", heights.tolist(), flush=True)

lit, no_diffuse, no_silver, unlit = [render(90, i, -14, width=96, height=64) for i in range(4)]
for variant in (no_diffuse, no_silver, unlit):
    assert np.array_equal(lit[..., 3], variant[..., 3]), "cloud lighting changed opacity"
    assert np.all(lit[..., :3] >= variant[..., :3] - 1e-6)
    assert np.max(lit[..., :3] - variant[..., :3]) > 0.001, "inactive cloud light control"
assert not unlit[..., :3].any(), "clouds emitted light in darkness"
hp, hp_zero, moon, hp_moon = [render(90, i, -14, width=96, height=64) for i in range(6, 10)]
assert np.array_equal(hp[..., 3], lit[..., 3]), "phi_fwd changed cloud opacity"
assert np.array_equal(hp_zero, no_diffuse), "phi_fwd leaked through zero diffusion"
assert np.array_equal(hp_moon, moon), "phi_fwd changed moonlit clouds"
assert np.isfinite(hp).all() and np.all(hp[..., :3] >= hp_zero[..., :3] - 1e-6)
assert (hp[..., :3] - lit[..., :3]).max() > 0.001, "inactive HP daylight"
print("PASS: phi_fwd low clouds, unchanged opacity, zero strength and moonlight", flush=True)
boundary, boundary_zero, boundary_moon, boundary_old = [render(90,i,-14,width=96,height=64) for i in range(10,14)]
assert np.array_equal(hp[..., 3], boundary[..., 3])
assert np.array_equal(boundary_zero, no_diffuse) and np.array_equal(boundary_moon, moon)
assert np.array_equal(boundary_old, lit), "boundary flag affected original diffusion"
assert (boundary[..., :3] <= hp[..., :3] + 1e-6).all()
assert (boundary[..., :3] >= no_diffuse[..., :3] - 1e-6).all()
assert (hp[..., :3] - boundary[..., :3]).max() > .001
print("PASS: HPC2 opacity, original mode, zero, moon and bounded response", flush=True)
# Compare linear cloud radiance before exposure on fixed sun-facing rays.
old_sun, hp_sun = [render(90, i, -14, width=160, height=90) for i in (0, 6)]
trans = old_sun[..., 3]
gains = []
for region, mask in (("thick", trans < .2), ("thin", (trans >= .8) & (trans < .99))):
    assert mask.any(), region
    old_y, hp_y = [(v[mask, :3] @ [.2126, .7152, .0722]).mean() for v in (old_sun, hp_sun)]
    gains.append(hp_y / old_y)
    print(f"phi_fwd {region}: {mask.sum()} rays, linear mean {old_y:.5f} -> {hp_y:.5f}", flush=True)
assert gains[0] > max(1, gains[1]), "diffusion did not preferentially lift thick clouds"
bounded_sun = render(90, 10, -14, width=160, height=90)
mask = trans < .2
old_y, hp_y, bounded_y = [(v[mask,:3] @ [.2126,.7152,.0722]) for v in (old_sun,hp_sun,bounded_sun)]
assert old_y.mean() < bounded_y.mean() < hp_y.mean()
print(f"HPC2 thick mean {bounded_y.mean():.5f}, p90/p10",
      [round(np.percentile(v,90)/np.percentile(v,10),3) for v in (hp_y,bounded_y)], flush=True)
for mode in (4,5):
    brighter = render(90,mode,-14,width=96,height=64)
    assert np.array_equal(brighter[...,3],lit[...,3])
    assert brighter[...,:3].mean() > lit[...,:3].mean(), "sun/flash failed to light the cloud"
print("PASS: diffuse and silver response, identical opacity, zero emission without light", flush=True)

seam_delta = render(0, 0, -5)
seam_p99 = float(np.percentile(np.max(seam_delta, axis=2), 99))
print(f"Step boundary 2 cm perturbation, p99 maximum RGBA delta: {seam_p99:.6f}", flush=True)
assert seam_p99 < 0.005, "step-count transition displaced the full cloud integral"

metrics = []
for altitude in (180, 420, 640):
    reference = render(altitude, 0, args.reference_steps)
    save_image(f"reference-{altitude}-{args.reference_steps}", reference)
    accumulated = np.zeros((HEIGHT, WIDTH, 4), dtype=np.float64)
    summed_luma = np.zeros((HEIGHT, WIDTH), dtype=np.float64)
    squared_luma = np.zeros_like(summed_luma)
    checkpoints = {1, min(16, args.frames), args.frames}
    # The generated shader has no mutable global state: every call receives its
    # own GlobalParams/texture adapter/output. ctypes releases the GIL during the
    # native call. Consume frames in order so accumulation stays deterministic.
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        rendered = pool.map(lambda frame: render(altitude, frame, 0), range(args.frames))
        for frame, values in enumerate(rendered):
            accumulated += values
            luma = values[:, :, :3] @ np.array([0.2126, 0.7152, 0.0722], dtype=np.float64)
            summed_luma += luma
            squared_luma += luma * luma
            if frame + 1 not in checkpoints:
                continue
            mean = (accumulated / (frame + 1)).astype(np.float32)
            save_image(f"cloud-{altitude}-{frame + 1}frames", mean)
            error = mean[:, :, 3] - reference[:, :, 3]
            rows = error.mean(axis=1)
            variance = squared_luma / (frame + 1) - (summed_luma / (frame + 1)) ** 2
            metric = {"altitude": altitude, "frames": frame + 1,
                      "mean_temporal_sigma": float(np.sqrt(np.maximum(variance, 0)).mean()),
                      "rmseT": float(np.sqrt((error ** 2).mean())),
                      "row_second_difference": float(np.std(np.diff(rows, n=2))),
                      "row_coherence_fraction": float(np.var(rows) / (np.var(error) + 1e-12))}
            metrics.append(metric)
            print(json.dumps(metric), flush=True)

report = {"legacy_midpoint_probe": args.legacy, "source_sha256": source_digests,
          "step_boundary_p99": seam_p99,
          "low_cloud_survey": {"coverage": 0.83, "occupied": len(nonempty), "base_top_p10_p50_p90": heights.tolist()},
          "decks": args.decks, "profiles": args.profiles, "profile_sha256": hashlib.sha256(profiles).hexdigest(),
          "larger_banks": args.larger_banks, "sculpted_edges": not args.original_edges,
          "noise_sha256": hashlib.sha256(noise_path.read_bytes()).hexdigest(),
          "tower_sha256": hashlib.sha256(tower_bytes).hexdigest(),
          "detail_sha256": hashlib.sha256((OUT / "cloud_detail.rgba").read_bytes()).hexdigest(),
          "width": WIDTH, "height": HEIGHT, "coverage": 0.74,
          "view_budget": 24, "reference_budget": args.reference_steps,
          "frames": args.frames, "row_threshold": 0.01,
          "cpu_workers": args.workers,
          "temporal_model": "arithmetic quadrature mean; not RR or FG",
          "metrics": metrics, "elapsed_seconds": time.perf_counter() - started}
(OUT / "metrics.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
worst = max(metric["row_second_difference"] for metric in metrics if metric["frames"] == args.frames)
assert worst < 0.01, f"coherent horizontal cloud quadrature bands exceed 0.01: {worst:.8f}"
if args.frames >= 8:
    # A long mean can hide flicker. Also guard against a constant output that
    # suppresses temporal variance by losing the reference cloud silhouette.
    final = [m for m in metrics if m["frames"] == args.frames]
    assert max(m["mean_temporal_sigma"] for m in final) < .060, "excessive cloud radiance flicker"
    assert max(m["rmseT"] for m in final) < .035, "cloud opacity diverged from the dense reference"
print(f"PASS: full production cloud integral, actual noise and 3 camera heights; worst row curvature {worst:.8f}")
