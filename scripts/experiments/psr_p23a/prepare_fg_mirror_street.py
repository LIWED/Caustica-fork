"""Prepare bounded FG captures using the real street map and user resource packs."""
import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess
from zipfile import ZipFile, ZIP_DEFLATED

from prepare_fg_guide_probe import JAVA, PROFILE, REPO, SOURCE, replace_once

ROOT = REPO / "build/psr-p31-single-existing-mirror"
GAME = Path("E:/Minecraft/.minecraft/versions/26.3-Fabric 0.19.5")
RUNTIME = GAME / "mods/caustica-0.5+mc26.3.p31-fg-rr-sizefix.jar"
ARMS = ("physical", "optical", "repeat")


def build_probe():
    ROOT.mkdir(exist_ok=True)
    files = Path(__file__).resolve().parent
    composite = (REPO / "src/main/java/dev/comfyfluffy/caustica/rt/RtComposite.java").read_text("utf-8")
    composite = replace_once(composite, "            // Snapshot the exact guides' sampling displacement,", """            int replayPhase = e8probe.MirrorStreetReplay.phase();
            if (rrPath && replayPhase >= 0) {
                jitterX = (float)(((replayPhase * 17) % 31) + 0.5) / 31.0f - 0.5f;
                jitterY = (float)(((replayPhase * 11) % 29) + 0.5) / 29.0f - 0.5f;
            }
            // Snapshot the exact guides' sampling displacement,""")
    composite = replace_once(composite, "                    (int) frameCounter,\n                    mvPushMatrix,",
                             "                    replayPhase < 0 ? (int) frameCounter : replayPhase,\n                    mvPushMatrix,")
    composite = replace_once(composite, "        boolean ok = RtDlssFg.INSTANCE.evaluate(cmd.address(),", """        RtImage motion = MirrorStreetCapture.USE_OPTICAL_MOTION ? gMotion : firstInterface.motion();
        boolean ok = RtDlssFg.INSTANCE.evaluate(cmd.address(),""")
    composite = replace_once(composite, "firstInterface.motion().view, firstInterface.motion().image, VK10.VK_FORMAT_R16G16_SFLOAT,",
                             "motion.view, motion.image, VK10.VK_FORMAT_R16G16_SFLOAT,")
    composite = replace_once(composite, "        enc.execute(cmd);\n        return out;", """        enc.execute(cmd);
        if (index == 1 && !hdrBackbuffer) MirrorStreetCapture.record(ctx, enc, backbufferImage, out.image,
                out.width, out.height, frameCounter, camX, camY, camZ, mvCurProjView);
        return out;""")
    composite = replace_once(composite, "    public void captureFgHudless(RenderTarget main) {", """    public void captureFgHudless(RenderTarget main) {
        if (MirrorStreetCapture.NO_FG && frameCaptured && main != null && main.getColorTexture() != null
                && MirrorStreetCapture.capturePhase()) {
            RtContext ctx = RtContext.currentOrNull();
            if (ctx != null) {
                long image = vkImage(main.getColorTexture());
                var enc = (VulkanCommandEncoder) ((CommandEncoderAccessor) RenderSystem.getDevice()
                        .createCommandEncoder()).caustica$getBackend();
                MirrorStreetCapture.record(ctx, enc, image, image, main.width, main.height,
                        frameCounter, camX, camY, camZ, mvCurProjView);
            }
        }""")
    capture = (files / "FgGuideCapture.java").read_text("utf-8").replace("FgGuideCapture", "MirrorStreetCapture")
    capture = replace_once(capture, "    private static final int WIDTH = 640;\n    private static final int HEIGHT = 360;", """    static final boolean USE_OPTICAL_MOTION = Boolean.getBoolean("wedge.mirrorStreetOpticalMotion");
    static final boolean NO_FG = Boolean.getBoolean("wedge.mirrorStreetNoFg");
    private static final int WIDTH = 1024;
    private static final int HEIGHT = 640;""")
    a = capture.index("        String arm = RtTirAudit.arm();")
    b = capture.index("        if (generated.width < WIDTH", a)
    capture = capture[:a] + """        int phase = e8probe.MirrorStreetReplay.phase();
        if (!capturePhase()) return;
        double yaw = -Math.toDegrees(Math.atan2(viewProjection.m03(), viewProjection.m23()));
        CausticaMod.LOGGER.info("[mirror-street-pose] {} {} {} {} {}", phase, camX, camY, camZ, yaw);
""" + capture[b:]
    capture = capture.replace("    static void record(", """    static boolean capturePhase() {
        int phase = e8probe.MirrorStreetReplay.phase();
        return (phase >= 6 && phase <= 20) || (phase >= 36 && phase <= 50);
    }

    static void record(""")
    capture = capture.replace("long realImage, RtImage generated, long frame", """long realImage, long generatedImage,
            int width, int height, long frame, double camX, double camY, double camZ, org.joml.Matrix4fc viewProjection""")
    capture = capture.replace("generated.width", "width").replace("generated.height", "height").replace("generated.image", "generatedImage")
    capture = capture.replace("import dev.comfyfluffy.caustica.rt.accel.RtImage;\n", "")
    capture = capture.replace('.resolve("capture").resolve(arm)', '.resolve("capture")')
    capture = capture.replace('String.format("%07d.fg.rgba", frame)', 'String.format("%02d-%07d.fg.rgba", phase, frame)')
    capture = capture.replace('RtTirAudit.hostBarrier(cmd, stack);', """var after = VkMemoryBarrier.calloc(1, stack);
            after.get(0).sType$Default().srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_HOST_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, after, null, null);""")
    hook = (files / "CameraHook.java").read_text("utf-8").replace("Replay", "MirrorStreetReplay")
    generated = {"RtComposite.java": composite, "MirrorStreetCapture.java": capture, "CameraHook.java": hook}
    for name, text in generated.items():
        (ROOT / name).write_text(text, "utf-8")
    args = (PROFILE / "javac.args").read_text("utf-8").splitlines()
    classpath = args[args.index('"-classpath"') + 1].strip('"')
    classes = ROOT / "classes"
    command = ["-proc:none", "-encoding", "UTF-8", "-classpath", RUNTIME.as_posix() + ";" + classpath,
               "-d", classes.as_posix(), (files / "MirrorStreetReplay.java").as_posix(),
               *((ROOT / name).as_posix() for name in generated)]
    compiler = ROOT / "javac.args"
    compiler.write_text("\n".join(f'"{value}"' for value in command) + "\n", "utf-8")
    subprocess.run([str(JAVA / "javac.exe"), "@" + str(compiler)], check=True)
    paths = {path.relative_to(classes).as_posix(): path for path in classes.rglob("*.class")}
    with ZipFile(RUNTIME) as original, ZipFile(ROOT / "caustica-mirror-street.jar", "w", ZIP_DEFLATED) as jar:
        for item in original.infolist():
            if item.filename not in paths:
                jar.writestr(item, original.read(item))
        for name, path in paths.items():
            if not name.startswith("e8probe/"):
                jar.write(path, name)
    with ZipFile(ROOT / "street-driver.jar", "w", ZIP_DEFLATED) as jar:
        jar.writestr("fabric.mod.json", json.dumps({"schemaVersion": 1, "id": "p31_mirror_street", "version": "1",
            "environment": "client", "entrypoints": {"client": ["e8probe.MirrorStreetReplay"]},
            "mixins": ["street.mixins.json"]}))
        jar.writestr("street.mixins.json", json.dumps({"required": True, "minVersion": "0.8",
            "package": "e8probe.mixin", "compatibilityLevel": "JAVA_21", "client": ["CameraHook"],
            "injectors": {"defaultRequire": 1}}))
        for name, path in paths.items():
            if name.startswith("e8probe/"):
                jar.write(path, name)


def prepare(arm):
    profile = ROOT / f"run-wedge-mirror-street-{arm}"
    profile.mkdir()
    for d in ("mods", "config", "temp", "resourcepacks", "saves/world"):
        (profile / d).mkdir(parents=True, exist_ok=True)
    for name in ("caustica-mirror-street.jar", "street-driver.jar"):
        shutil.copy2(ROOT / name, profile / "mods")
    shutil.copy2(GAME / "mods/fabric-api-0.161.0+26.3.jar", profile / "mods")
    shutil.copy2(GAME / "config/caustica.toml", profile / "config")
    opts = (GAME / "options.txt").read_text("utf-8")
    packs = json.loads(re.search(r"(?m)^resourcePacks:(.*)$", opts)[1])
    for pack in packs:
        if pack.startswith("file/"):
            shutil.copy2(GAME / "resourcepacks" / pack[5:], profile / "resourcepacks")
    for option, value in {"fullscreen": "true", "hideGui": "true", "pauseOnLostFocus": "false"}.items():
        opts, count = re.subn(rf"(?m)^{option}:.*$", f"{option}:{value}", opts)
        if count == 0:
            opts += f"\n{option}:{value}\n"
    (profile / "options.txt").write_text(opts, "utf-8")
    original = GAME / "saves/OSHACRA ISLAND"
    world = profile / "saves/world"
    shutil.copy2(original / "level.dat", world)
    for dirname in ("data", "datapacks"):
        shutil.copytree(original / dirname, world / dirname, ignore=shutil.ignore_patterns("DistantHorizons.sqlite*"))
    for dirname in ("region", "entities", "poi"):
        relative = Path("dimensions/minecraft/overworld") / dirname
        (world / relative).mkdir(parents=True)
        for x in (-56, -55, -54):
            for z in (70, 71, 72):
                name = f"r.{x}.{z}.mca"
                source = original / relative / name
                if source.is_file():
                    shutil.copy2(source, world / relative / name)
    args = (PROFILE / "client.args").read_text("utf-8").replace(PROFILE.as_posix(), profile.as_posix())
    args = re.sub(r'(?m)^"-Dwedge[^\"]*"\n', "", args)
    args = replace_once(args, '"--width"\n"960"\n"--height"\n"544"', '"--width"\n"2560"\n"--height"\n"1440"')
    if arm == "optical":
        args = replace_once(args, '"-classpath"', '"-Dwedge.mirrorStreetOpticalMotion=true"\n"-classpath"')
    elif arm == "no-fg":
        args = replace_once(args, '"-classpath"', '"-Dwedge.mirrorStreetNoFg=true"\n"-classpath"')
    (profile / "client.args").write_text(args, "utf-8")
    print(profile, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("arms", choices=(*ARMS, "no-fg"), nargs="+")
    selected = parser.parse_args().arms
    build_probe()
    for name in selected:
        prepare(name)
