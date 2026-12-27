"""Prepare bounded FG captures using the real street map and user resource packs."""
import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess
from zipfile import ZipFile, ZIP_DEFLATED

from prepare_fg_guide_probe import JAVA, PROFILE, REPO, SOURCE, replace_once

ROOT = REPO / "build/psr-p31-fg-mirror-candidate"
GAME = Path("E:/Minecraft/.minecraft/versions/26.3-caustica-gpt")
RUNTIME = REPO / "build/libs/caustica-0.5+mc26.3.p31-fg-mirror.jar"
ARMS = ("physical", "candidate", "repeat")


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
    composite = replace_once(composite, "if (guideInputs.fgMirrorMotionAllowed() && RtFramePresenter.INSTANCE.isActive()) {",
                             "if (!MirrorStreetCapture.PHYSICAL_CONTROL && guideInputs.fgMirrorMotionAllowed()\n"
                             "                    && RtFramePresenter.INSTANCE.isActive()) {")
    composite = replace_once(composite, "        enc.execute(cmd);\n        return out;", """        enc.execute(cmd);
        if (index == 1 && !hdrBackbuffer) MirrorStreetCapture.record(ctx, enc, backbufferImage, out.image,
                out.width, out.height, frameCounter, camX, camY, camZ, mvCurProjView,
                firstInterface.motion(), fgMirrorMotionFrame, firstInterface.depth());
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
                        frameCounter, camX, camY, camZ, mvCurProjView, null, null, null);
            }
        }""")
    capture = (files / "FgGuideCapture.java").read_text("utf-8").replace("FgGuideCapture", "MirrorStreetCapture")
    capture = replace_once(capture, "    private static final int WIDTH = 640;\n    private static final int HEIGHT = 360;", """    static final boolean PHYSICAL_CONTROL = Boolean.getBoolean("wedge.mirrorStreetPhysical");
    static final boolean NO_FG = Boolean.getBoolean("wedge.mirrorStreetNoFg");
    private static final int WIDTH = e8probe.MirrorStreetReplay.FAST ? 2560 : 1024;
    private static final int HEIGHT = e8probe.MirrorStreetReplay.FAST ? 1411 : 640;""")
    a = capture.index("        String arm = RtTirAudit.arm();")
    b = capture.index("        if (generated.width < WIDTH", a)
    capture = capture[:a] + """        int phase = e8probe.MirrorStreetReplay.phase();
        if (!capturePhase()) return;
        double yaw = -Math.toDegrees(Math.atan2(viewProjection.m03(), viewProjection.m23()));
        CausticaMod.LOGGER.info("[mirror-street-pose] {} {} {} {} {}", phase, camX, camY, camZ, yaw);
""" + capture[b:]
    capture = capture.replace("    static void record(", """    static boolean capturePhase() {
        int phase = e8probe.MirrorStreetReplay.phase();
        if (Boolean.getBoolean("wedge.mirrorStreetReference")) return phase >= 0 && phase % 16 == 15;
        if (e8probe.MirrorStreetReplay.FAST) return phase >= 1 && phase <= 50;
        return (phase >= 6 && phase <= 20) || (phase >= 36 && phase <= 50);
    }

    static void record(""")
    capture = capture.replace("long realImage, RtImage generated, long frame", """long realImage, long generatedImage,
            int width, int height, long frame, double camX, double camY, double camZ, org.joml.Matrix4fc viewProjection,
            RtImage physicalMotion, RtImage mirrorMotion, RtImage fgDepth""")
    capture = capture.replace("generated.width", "width").replace("generated.height", "height").replace("generated.image", "generatedImage")
    capture = replace_once(capture, "        var buffer = ctx.createBuffer(2L * COLOR_BYTES,", """        boolean showCoverage = mirrorMotion != null && (e8probe.MirrorStreetReplay.FAST || phase == 12 || phase == 17 || phase == 42);
        if (showCoverage || e8probe.MirrorStreetReplay.FAST) CausticaMod.LOGGER.info("[mirror-street-matrix] {} {}", phase,
                java.util.Arrays.toString(viewProjection.get(new float[16])));
        int renderW = showCoverage ? mirrorMotion.width : 0;
        int renderH = showCoverage ? mirrorMotion.height : 0;
        long motionBytes = (long)renderW * renderH * 4;
        boolean saveInputs = showCoverage && e8probe.MirrorStreetReplay.FAST;
        var buffer = ctx.createBuffer(2L * COLOR_BYTES + (saveInputs ? 3L : 2L) * motionBytes,""")
    capture = replace_once(capture, "copy(cmd, stack, generatedImage, buffer.handle, COLOR_BYTES, x, y);", """copy(cmd, stack, generatedImage, buffer.handle, COLOR_BYTES, x, y);
            if (showCoverage) {
                copy(cmd, stack, physicalMotion.image, buffer.handle, 2L * COLOR_BYTES, 0, 0, renderW, renderH);
                copy(cmd, stack, mirrorMotion.image, buffer.handle, 2L * COLOR_BYTES + motionBytes, 0, 0, renderW, renderH);
                if (saveInputs) copy(cmd, stack, fgDepth.image, buffer.handle,
                        2L * COLOR_BYTES + 2L * motionBytes, 0, 0, renderW, renderH);
            }""")
    capture = replace_once(capture, "                byte[] bytes = new byte[2 * COLOR_BYTES];", """                if (showCoverage) {
                    var data = MemoryUtil.memByteBuffer(buffer.mapped, Math.toIntExact(buffer.size));
                    var mask = new java.awt.image.BufferedImage(renderW, renderH, java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
                    int second = Math.toIntExact(2L * COLOR_BYTES + motionBytes);
                    for (int row = 0; row < renderH; row++) {
                        for (int col = 0; col < renderW; col++) {
                            int offset = 4 * (row * renderW + col);
                            boolean changed = data.getInt(2 * COLOR_BYTES + offset) != data.getInt(second + offset);
                            mask.getRaster().setSample(col, renderH - 1 - row, 0, changed ? 255 : 0);
                        }
                    }
                    Files.createDirectories(directory);
                    if (saveInputs) {
                        // Two tightly packed planes in Vulkan row order: RG16F motion then R32F depth.
                        byte[] inputs = new byte[Math.toIntExact(2L * motionBytes)];
                        data.position(second).get(inputs);
                        Files.write(directory.resolve(String.format("%02d-inputs.bin", phase)), inputs,
                                StandardOpenOption.CREATE_NEW);
                    }
                    javax.imageio.ImageIO.write(mask, "PNG", directory.resolve(String.format("%02d-coverage.png", phase)).toFile());
                }
                byte[] bytes = new byte[2 * COLOR_BYTES];""")
    capture = replace_once(capture, """    private static void copy(VkCommandBuffer cmd, MemoryStack stack, long image, long buffer, long offset, int x, int y) {
        var region""", """    private static void copy(VkCommandBuffer cmd, MemoryStack stack, long image, long buffer, long offset, int x, int y) {
        copy(cmd, stack, image, buffer, offset, x, y, WIDTH, HEIGHT);
    }

    private static void copy(VkCommandBuffer cmd, MemoryStack stack, long image, long buffer, long offset,
            int x, int y, int width, int height) {
        var region""")
    capture = replace_once(capture, "imageExtent().set(WIDTH, HEIGHT, 1)", "imageExtent().set(width, height, 1)")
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


def replay_classpath(args):
    """Keep the replay harness, but use the game, Loader and Mixin from the play instance."""
    metadata = json.loads((GAME / (GAME.name + ".json")).read_text("utf-8"))
    versions = {item["name"].split(":")[1]: item["name"].split(":")[2]
                for item in metadata["libraries"] if item["name"].startswith("net.fabricmc:")}
    game_jar = GAME / (GAME.name + ".jar")
    libraries = GAME.parent.parent / "libraries"
    if not game_jar.is_file():
        raise FileNotFoundError(game_jar)
    args, count = re.subn(r'(?i)(?:[A-Z]:/[^";\n]+/versions/)(26\.3[^/;"]*)/\1\.jar', game_jar.as_posix(), args)
    if count != 1:
        raise ValueError(f"Expected one Minecraft JAR in replay classpath, got {count}")
    for name in ("fabric-loader", "sponge-mixin"):
        version = versions[name]
        jar = libraries / "net/fabricmc" / name / version / f"{name}-{version}.jar"
        if not jar.is_file():
            raise FileNotFoundError(jar)
        args, count = re.subn(rf'(?i)[A-Z]:/[^";\n]+/net/fabricmc/{name}/[^/;"]+/{name}-[^/;"]+\.jar',
                              jar.as_posix(), args)
        if count != 1:
            raise ValueError(f"Expected one {name} JAR in replay classpath, got {count}")
    return args


def prepare(arm, settings_source, windowed=False, fast=False):
    profile = ROOT / f"run-wedge-mirror-street-{arm}"
    profile.mkdir()
    for d in ("mods", "config", "temp", "resourcepacks", "saves/world"):
        (profile / d).mkdir(parents=True, exist_ok=True)
    for name in ("caustica-mirror-street.jar", "street-driver.jar"):
        shutil.copy2(ROOT / name, profile / "mods")
    api, = (GAME / "mods").glob("fabric-api-*+26.3.jar")
    shutil.copy2(api, profile / "mods")
    shutil.copy2(settings_source / "config/caustica.toml", profile / "config")
    opts = (settings_source / "options.txt").read_text("utf-8")
    packs = json.loads(re.search(r"(?m)^resourcePacks:(.*)$", opts)[1])
    for pack in packs:
        if pack.startswith("file/"):
            shutil.copy2(settings_source / "resourcepacks" / pack[5:], profile / "resourcepacks")
    options = {"fullscreen": "false" if windowed else "true", "hideGui": "true", "pauseOnLostFocus": "false"}
    if fast:
        options["chatVisibility"] = "2"
    for option, value in options.items():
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
    if windowed:
        args = replace_once(args, '"--height"\n"1440"', '"--height"\n"1411"')
    if fast:
        args = replace_once(args, '"-classpath"', '"-Dwedge.mirrorStreetFast=true"\n"-classpath"')
    if arm in ("physical", "repeat"):
        args = replace_once(args, '"-classpath"', '"-Dwedge.mirrorStreetPhysical=true"\n"-classpath"')
    elif arm in ("no-fg", "reference"):
        args = replace_once(args, '"-classpath"', '"-Dwedge.mirrorStreetNoFg=true"\n"-classpath"')
        if arm == "reference":
            args = replace_once(args, '"-classpath"', '"-Dwedge.mirrorStreetReference=true"\n"-classpath"')
    elif arm == "occlusion":
        args = replace_once(args, '"-classpath"', '"-Dwedge.mirrorStreetOcclusion=true"\n"-classpath"')
    (profile / "client.args").write_text(replay_classpath(args), "utf-8")
    print(profile, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("arms", choices=(*ARMS, "no-fg", "reference", "occlusion"), nargs="+")
    parser.add_argument("--settings-from", type=Path, default=GAME,
                        help="Profile to copy settings and resource packs from")
    parser.add_argument("--fast", action="store_true", help="15x7 mirror, 4x and 6x strafes, full 2560x1411 readback")
    parser.add_argument("--windowed", action="store_true", help="Use the 2560x1411 street window")
    parser.add_argument("--root", type=Path)
    parser.add_argument("--runtime", type=Path)
    args = parser.parse_args()
    if args.fast:
        if "occlusion" in args.arms:
            parser.error("Fast replay needs a clear mirror")
        ROOT = REPO / "build/fg-fast"
        RUNTIME = REPO / "build/libs/caustica-0.5+mc26.3.p31-fg-stable.jar"
    ROOT, RUNTIME = (args.root or ROOT).resolve(), (args.runtime or RUNTIME).resolve()
    build_probe()
    for name in args.arms:
        prepare(name, args.settings_from, args.windowed or args.fast, args.fast)
