"""Prepare P3.1b fixed-size A/B replays and independent high-sample reference views."""
import argparse
from pathlib import Path
import re
import shutil
import subprocess
from zipfile import ZipFile, ZIP_DEFLATED

from prepare_fg_guide_probe import JAVA, PACKAGE, PROFILE, REPO, ROOT as P31_ROOT, copy_profile, replace_once

ROOT = REPO / "build/psr-p31b"
ARMS = ("control", "candidate", "repeat", "reference")


def build_driver():
    ROOT.mkdir(exist_ok=True)
    classes = ROOT / "driver-classes"
    classes.mkdir(exist_ok=True)
    driver = Path(__file__).with_name("Replay.java").read_text("utf-8")
    driver = replace_once(driver, "REFERENCE = 32, TOTAL = MAP_HISTORY ?", """REFERENCE = 32,
            TOTAL = FgMidpointReplay.REFERENCE ? WARMUP + FgMidpointReplay.REFERENCE_FRAMES
            : MAP_HISTORY ?""")
    driver = replace_once(driver, "Rt.Composite.SPP.set(1);",
                          "Rt.Composite.SPP.set(FgMidpointReplay.REFERENCE ? FgMidpointReplay.REFERENCE_SPP : 1);")
    driver = replace_once(driver, "Rt.DlssRr.ENABLED.set(true);", "Rt.DlssRr.ENABLED.set(!FgMidpointReplay.REFERENCE);")
    driver = replace_once(driver, '"setblock -27744 280 36572 gray_concrete",',
                          '"setblock -27744 280 36572 gray_concrete",\n'
                          '                        "setblock -27745 281 36566 smooth_stone",')
    driver = replace_once(driver, "        if (n >= TOTAL) return;", """        if (n >= TOTAL) return;
        if (FgMidpointReplay.REFERENCE) {
            int sample = n - WARMUP;
            if (sample == 0 || sample == FgMidpointReplay.REFERENCE_FRAMES / 2) {
                Rt.DlssRr.FLAT_GLASS_OPTICS.set(FgMidpointReplay.flatReference(sample));
            }
            FgMidpointReplay.referencePose(p, sample);
            return;
        }""")
    driver, count = re.subn(r"(?ms)^            if \(PROJECTION_PHYSICAL\) \{.*?^            }\n", """            if (PROJECTION_PHYSICAL_FG && local == 0) Rt.Fg.ENABLED.set(group % 3 == 1);
""", driver)
    assert count == 1
    driver = replace_once(driver, '            if (PROJECTION_IMAGES) arm = prefix + "images";', """            if (PROJECTION_IMAGES) {
                var replayPose = FgMidpointReplay.pose(local);
                x = replayPose.x();
                yaw = replayPose.yaw();
                arm = prefix + "images";
            }""")
    driver = replace_once(driver, "    public static void afterRender() {", """    public static void afterRender() {
        if (FgMidpointReplay.REFERENCE) {
            if (ready) FgMidpointReplay.captureReference(frame - WARMUP);
            return;
        }""")
    java_source = ROOT / "Replay.java"
    java_source.write_text(driver, "utf-8")
    base_args = (PROFILE / "javac.args").read_text("utf-8").splitlines()
    classpath = base_args[base_args.index('"-classpath"') + 1].strip('"')
    args = ("-proc:none", "-encoding", "UTF-8", "-classpath", classpath,
            "-d", classes.as_posix(), java_source.as_posix(),
            Path(__file__).with_name("FgMidpointReplay.java").as_posix())
    compiler_args = ROOT / "javac.args"
    compiler_args.write_text("\n".join(f'"{value}"' for value in args) + "\n", "utf-8")
    subprocess.run([str(JAVA / "javac.exe"), "@" + str(compiler_args)], check=True)

    driver_jar = ROOT / "p23a-driver.jar"
    entries = {path.relative_to(classes).as_posix(): path for path in classes.rglob("*.class")}
    with ZipFile(PROFILE / "mods/p23a-driver.jar") as original, ZipFile(driver_jar, "w", ZIP_DEFLATED) as jar:
        for item in original.infolist():
            if item.filename not in entries:
                jar.writestr(item, original.read(item))
        for name, file in entries.items():
            jar.write(file, name)
    with ZipFile(driver_jar) as jar:
        assert jar.testzip() is None


def prepare(arm):
    game = ROOT / f"run-wedge-p31b-{arm}"
    args = copy_profile(PROFILE, game)
    shutil.copy2(P31_ROOT / PACKAGE, game / "mods" / PACKAGE)
    shutil.copy2(ROOT / "p23a-driver.jar", game / "mods")
    flags = {"candidate": '-Dwedge.fgOpticalGuides=true', "reference": '-Dwedge.fgMidpointReference=true'}
    if arm in flags:
        args = replace_once(args, '"-classpath"', f'"{flags[arm]}"\n"-classpath"')
    (game / "client.args").write_text(args, "utf-8")
    print(game, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("arms", nargs="+", choices=ARMS)
    selected = parser.parse_args().arms
    build_driver()
    for name in selected:
        prepare(name)
