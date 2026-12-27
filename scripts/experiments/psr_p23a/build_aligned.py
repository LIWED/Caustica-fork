"""Compile the P2.3b candidate into a diagnostic-only copy of the P2.3a runtime."""
from pathlib import Path
import argparse
import subprocess
import zipfile

repo = Path(__file__).resolve().parents[3]
root = repo / "build/psr-p23a"
parser = argparse.ArgumentParser()
parser.add_argument("--observe", action="store_true", help="Record the actual exit normal and direction used by the candidate")
parser.add_argument("--integer-normal", action="store_true", help="Use explicit ties-to-even rounding and record the resulting normal")
parser.add_argument("--align-first-direction", action="store_true", help="Also match the first wedge ray's queued direction, leaving mask and TMin alone")
options = parser.parse_args()
if options.align_first_direction and not options.integer_normal:
    parser.error("--align-first-direction requires --integer-normal")
observe = options.observe or options.integer_normal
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
if options.integer_normal:
    # Rounding a finite unit-normal component requires FP16's 10 fraction bits.
    # Handle the subnormal interval separately, where the step is fixed at 2^-24.
    replacement = replacement.replace("""            float2 roundedXY = unpackHalf2(packHalf2(rawExitNormal.xy));
            float roundedZ = unpackHalf2(packHalf2(float2(rawExitNormal.z, 0.0))).x;
            float3 exitNormal = normalize(float3(roundedXY, roundedZ));""",
        """            float3 exitNormal = normalize(float3(roundOpticalNormal(rawExitNormal.x),
                    roundOpticalNormal(rawExitNormal.y), roundOpticalNormal(rawExitNormal.z)));""")
    helper = """public float roundOpticalNormal(float value) {
    uint bits = asuint(value);
    uint magnitude = bits & 0x7fffffffu;
    uint signBit = bits & 0x80000000u;
    if (magnitude >= 0x38800000u) {
        uint rounded = (magnitude + 0xfffu + ((magnitude >> 13u) & 1u)) & 0x7fffe000u;
        return asfloat(signBit | rounded);
    }
    float scaled = abs(value) * 16777216.0;
    uint lower = uint(scaled);
    float fraction = scaled - float(lower);
    if (fraction > 0.5 || (fraction == 0.5 && (lower & 1u) != 0u)) lower++;
    return asfloat(signBit | asuint(float(lower) * 0.000000059604644775390625));
}

"""
assert before.count(anchor) == 1
variant = "direction" if options.align_first_direction else "integer" if options.integer_normal else "observed" if observe else "aligned"
spv = root / f"world_near_psr_{variant}_primary.rgen.spv"
try:
    experiment = before.replace(anchor, replacement)
    if options.integer_normal:
        function = "public void resolveTransmissionGuide("
        assert experiment.count(function) == 1
        experiment = experiment.replace(function, helper + function)
    if options.align_first_direction:
        first = """        if (directGlass && crossing == 0u && (uint(worldPush.fogFeatures.w) & 512u) != 0u) {"""
        assert experiment.count(first) == 1
        experiment = experiment.replace(first, """        if (directGlass && crossing == 0u && (uint(worldPush.fogFeatures.w) & 1536u) != 0u) {
            direction = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(direction))));
        }
""" + first)
        # The TIR path already gets that same queued direction above.
        repeated = """            direction = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(direction))));
            traceMask = CULL_SECONDARY;"""
        assert experiment.count(repeated) == 1
        experiment = experiment.replace(repeated, "            traceMask = CULL_SECONDARY;")
    guide.write_text(experiment, "utf-8")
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
