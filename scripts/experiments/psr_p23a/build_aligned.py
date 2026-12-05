"""Compile the P2.3b candidate into a diagnostic-only copy of the P2.3a runtime."""
from pathlib import Path
import argparse
import subprocess
import zipfile

repo = Path(__file__).resolve().parents[3]
root = repo / "build/psr-p23a"
parser = argparse.ArgumentParser()
parser.add_argument("--observe", action="store_true", help="Record the actual exit normal and direction used by the candidate")
observe = parser.parse_args().observe
sdk = repo.parent / "Caustica-fork/.toolchain/VulkanSDK/1.4.350.0/Bin"
guide = root / "shaders/world/guides.slang"
before = guide.read_text("utf-8")
anchor = """            wedgeClosed=true;
            wedgeExit=interfacePos-worldPush.camOffset; wedgeNormal=geometricNormal;"""
replacement = """            // Explicit payload precision for this continuation only.
            float3 rawExitNormal = float3(payload.normal);
            float2 roundedXY = unpackHalf2(packHalf2(rawExitNormal.xy));
            float roundedZ = unpackHalf2(packHalf2(float2(rawExitNormal.z, 0.0))).x;
            float3 exitNormal = normalize(float3(roundedXY, roundedZ));
            float3 exitDirection = refract(direction, exitNormal, medium.current.ior / etaT);
            if (dot(exitDirection,exitDirection)>0.25
                    && psrGlassMode(fresnelDielectric(clamp(dot(-direction,exitNormal),0.0,1.0),slabIor,1.0))==1u) {
                wedgeClosed=true;
                wedgeExit=interfacePos-worldPush.camOffset;
                wedgeNormal=exitNormal;
                geometricNormal=exitNormal;
                previousRefractionNormal=exitNormal;
                nextDirection=exitDirection;
            }"""
if observe:
    replacement = replacement.replace("                nextDirection=exitDirection;", """                nextDirection=exitDirection;
                if (inspect) {
                    auditVec(inspectData, 16u, exitNormal);
                    auditVec(inspectData, 29u, normalize(exitDirection));
                }""")
assert before.count(anchor) == 1
variant = "observed" if observe else "aligned"
spv = root / f"world_near_psr_{variant}_primary.rgen.spv"
try:
    guide.write_text(before.replace(anchor, replacement), "utf-8")
    subprocess.run([str(sdk/"slangc.exe"),str(guide.with_name("world_primary.rgen.slang")),
                    "-target","spirv","-profile","spirv_1_5","-matrix-layout-column-major",
                    "-warnings-as-errors","all","-warnings-disable","41012","-DCAUSTICA_NEAR_ONLY=1",
                    "-DCAUSTICA_PSR=1","-g","-o",str(spv)],check=True)
finally:
    guide.write_text(before,"utf-8")
subprocess.run([str(sdk/"spirv-val.exe"),"--target-env","vulkan1.2",str(spv)],check=True)
shader = "caustica/rt/world_near_psr_primary.rgen.spv"
with zipfile.ZipFile(root/"wedge-probe.jar") as base, zipfile.ZipFile(root/f"wedge-probe-{variant}.jar","w") as test:
    assert shader in base.namelist()
    for item in base.infolist():
        test.writestr(item, spv.read_bytes() if item.filename == shader else base.read(item.filename))
print("Wedge isolated candidate compiled and validated")
