"""Prepare P3.1 control and candidate profiles from a verified P3.0b FG replay."""
import argparse
from pathlib import Path
import shutil
import subprocess
from zipfile import ZipFile, ZIP_DEFLATED

REPO = Path(__file__).resolve().parents[3]
SOURCE = REPO / "build/psr-p30/split-images-fixed-sync-physical"
PROFILE = SOURCE / "run-wedge-projection-split-images-fixed-sync-physical-fg-verified"
ROOT = REPO / "build/psr-p31"
JAVA = Path("D:/program/java25/bin")
PACKAGE = "wedge-probe-accept.jar"
PLAY_BASE = SOURCE.parent / "run-wedge-play-first-interface"


def replace_once(source, before, after):
    if source.count(before) != 1:
        raise ValueError(f"Expected one occurrence of {before!r}")
    return source.replace(before, after, 1)


def build():
    ROOT.mkdir(exist_ok=True)
    classes = ROOT / "classes"
    classes.mkdir(exist_ok=True)
    sources = ROOT / "src"
    sources.mkdir(exist_ok=True)
    status = (REPO / "src/main/java/dev/comfyfluffy/caustica/rt/RtOpticalGuideStatus.java").read_text("utf-8")
    status = replace_once(status, "    private static volatile Frame lastFrame;", """    private static volatile Frame lastFrame;
    private static final boolean ALLOW_OPTICAL_GUIDES_DURING_FG = Boolean.getBoolean("wedge.fgOpticalGuides");""")
    status = replace_once(status, "if (fg) return State.FRAME_GENERATION;",
                          "if (fg && !ALLOW_OPTICAL_GUIDES_DURING_FG) return State.FRAME_GENERATION;")
    (sources / "RtOpticalGuideStatus.java").write_text(status, "utf-8")

    composite = (SOURCE / "RtComposite.java").read_text("utf-8")
    jitter = """            fgGuideJitterX = RtFgCamera.clipJitter(jitterX, renderW);
            fgGuideJitterY = RtFgCamera.clipJitter(jitterY, renderH);
"""
    composite = replace_once(composite, jitter, "")
    sample = "            int sampleFrame = replayPhase < 0 ? (int)frameCounter : replayPhase;"
    composite = replace_once(composite, sample, jitter + sample)
    composite = replace_once(composite, "        enc.execute(cmd);\n        return out;", """        enc.execute(cmd);
        if (index == 1 && !hdrBackbuffer) {
            FgGuideCapture.record(ctx, enc, backbufferImage, out, frameCounter);
        }
        return out;""")
    (sources / "RtComposite.java").write_text(composite, "utf-8")
    fixture = Path(__file__).with_name("FgGuideCapture.java")
    args = (SOURCE / "javac.args").read_text("utf-8").splitlines()
    classpath = args[args.index('"-classpath"') + 1].strip('"')
    compiler = ["-proc:none", "-encoding", "UTF-8", "-classpath",
                (PROFILE / "mods" / PACKAGE).as_posix() + ";" + classpath, "-d", classes.as_posix(),
                (sources / "RtComposite.java").as_posix(), (sources / "RtOpticalGuideStatus.java").as_posix(),
                fixture.as_posix()]
    compiler_path = ROOT / "javac.args"
    compiler_path.write_text("\n".join(f'"{arg}"' for arg in compiler) + "\n", "utf-8")
    subprocess.run([str(JAVA / "javac.exe"), "@" + str(compiler_path)], check=True)
    patched = {path.relative_to(classes).as_posix(): path for path in classes.rglob("*.class")}
    with ZipFile(PROFILE / "mods" / PACKAGE) as base, ZipFile(ROOT / PACKAGE, "w", ZIP_DEFLATED) as out:
        for item in base.infolist():
            if item.filename not in patched:
                out.writestr(item, base.read(item))
        for name, path in patched.items():
            out.write(path, name)
    with ZipFile(ROOT / PACKAGE) as jar:
        assert jar.testzip() is None


def copy_profile(template, game):
    game.mkdir()
    (game / "temp").mkdir()
    (game / "mods").mkdir()
    for directory in ("config", "resourcepacks", "saves"):
        shutil.copytree(template / directory, game / directory,
                        ignore=shutil.ignore_patterns("session.lock", "DistantHorizons.sqlite*"))
    for name in ("fabric-api-0.161.0+26.3.jar", "p23a-driver.jar"):
        shutil.copy2(template / "mods" / name, game / "mods" / name)
    shutil.copy2(template / "options.txt", game)
    return (template / "client.args").read_text("utf-8").replace(template.as_posix(), game.as_posix())


def prepare(arm):
    game = ROOT / f"run-wedge-p31-{arm}"
    args = copy_profile(PROFILE, game)
    shutil.copy2(ROOT / PACKAGE, game / "mods" / PACKAGE)
    if arm == "candidate":
        args = replace_once(args, '"-classpath"', '"-Dwedge.fgOpticalGuides=true"\n"-classpath"')
    (game / "client.args").write_text(args, "utf-8")
    print(game, flush=True)


def prepare_play():
    game = ROOT / "run-wedge-p31-play"
    args = copy_profile(PLAY_BASE, game)
    assert '"-Dwedge.interactive=true"' in args
    (game / "client.args").write_text(args, "utf-8")
    game_jar = game / "mods/caustica-p31-local-play.jar"
    with ZipFile(PLAY_BASE / "mods/caustica-p30b-local-play.jar") as base, \
            ZipFile(ROOT / PACKAGE) as probe, ZipFile(game_jar, "w", ZIP_DEFLATED) as out:
        for item in base.infolist():
            source = probe if item.filename.startswith("dev/comfyfluffy/caustica/rt/RtOpticalGuideStatus") else base
            out.writestr(item, source.read(item.filename))
    with ZipFile(game_jar) as jar:
        assert jar.testzip() is None
    prepare_play_driver(game, game_jar)
    for arm, jvm in (("Control", ""), ("Candidate", '"-Dwedge.fgOpticalGuides=true" ')):
        (game / f"Launch-{arm}.cmd").write_text(
            f'@echo off\nsetlocal\npushd "%~dp0"\n"{JAVA / "java.exe"}" {jvm}@"%~dp0client.args"\n'
            'if errorlevel 1 pause\npopd\n', "ascii")
    print(game, flush=True)


def prepare_play_driver(game, game_jar):
    driver_source = ROOT / "src/Replay.java"
    replay = Path(__file__).with_name("Replay.java").read_text("utf-8")
    replay = replace_once(replay, "Rt.Fg.ENABLED.set(false);", "Rt.Fg.ENABLED.set(INTERACTIVE);")
    driver_source.write_text(replay, "utf-8")
    args = (PROFILE / "javac.args").read_text("utf-8").splitlines()
    classpath = args[args.index('"-classpath"') + 1].strip('"')
    classes = ROOT / "play-driver-classes"
    compiler_path = ROOT / "play-driver.args"
    compiler = ("-proc:none", "-encoding", "UTF-8", "-classpath", game_jar.as_posix() + ";" + classpath,
                "-d", classes.as_posix(), driver_source.as_posix())
    compiler_path.write_text("\n".join(f'"{arg}"' for arg in compiler) + "\n", "utf-8")
    subprocess.run([str(JAVA / "javac.exe"), "@" + str(compiler_path)], check=True)
    driver = game / "mods/p23a-driver.jar"
    staged = driver.with_suffix(".stage")
    patched = {path.relative_to(classes).as_posix(): path for path in classes.rglob("*.class")}
    with ZipFile(driver) as base, ZipFile(staged, "w", ZIP_DEFLATED) as out:
        for item in base.infolist():
            if item.filename not in patched:
                out.writestr(item, base.read(item))
        for name, path in patched.items():
            out.write(path, name)
    staged.replace(driver)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("arms", nargs="+", choices=("control", "candidate", "repeat", "play"))
    selected = parser.parse_args().arms
    build()
    for name in selected:
        if name == "play":
            prepare_play()
        else:
            prepare(name)
