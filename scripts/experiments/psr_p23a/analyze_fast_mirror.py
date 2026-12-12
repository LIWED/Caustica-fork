"""Rank errors across the full mirror, without tracking a single screen-space patch."""
import argparse
import json
from pathlib import Path
import re

import numpy as np
from PIL import Image, ImageDraw

from analyze_fg_mirror_street import project_aperture

W, H = 2560, 1411
CORNERS = [(-27739, 63, 36530), (-27724, 63, 36530), (-27724, 70, 36530), (-27739, 70, 36530)]


class Replay:
    def __init__(self, root, arm):
        profile = root / ("run-wedge-mirror-street-" + arm)
        log = (profile / "stdout.log").read_text("utf8", errors="replace")
        assert "fast 15x7 blocked=0" in log and "fixture present=true" in log
        assert "mirrorBlocks=105" in log and "remainingGlass=0" in log
        assert "1485x818 -> 2560x1411" in log and "maskSubmitted=true" in log
        assert ("DLSS-FG feature created" in log) == (arm in ("candidate", "physical"))
        assert ("variant=NEAR_ONLY_FG_MIRROR" in log) == (arm == "candidate")
        assert not re.search(r"DLSS-FG .+failed|RT composite failed|VK_ERROR_DEVICE_LOST|P3.1 FG capture failed", log)
        self.poses = {int(i): np.fromstring(s, sep=" ") for i, s in
                      re.findall(r"\[mirror-street-pose\] (\d+) ([-+0-9.eE ]+)", log)}
        self.folder = profile / "capture"
        paths = list(self.folder.glob("*.fg.rgba"))
        self.paths = {int(p.name.split("-")[0]): p for p in paths}
        phases = range(15, 352, 16) if arm == "reference" else range(1, 51)
        assert len(paths) == len(phases) and set(self.paths) == set(self.poses) == set(phases)
        matrices = {int(i): np.array(json.loads(s)).reshape(4, 4, order="F") for i, s in
                    re.findall(r"\[mirror-street-matrix\] (\d+) (\[[^\n]+\])", log)}
        for i in phases:
            aperture = project_aperture(matrices[i], self.poses[i][:3], W, H, CORNERS)
            assert aperture.getextrema() == (255, 255), (arm, i, "mirror does not fill frame")

    def frame(self, i, generated=False):
        return np.memmap(self.paths[i], "uint8", "r", shape=(2, H, W, 4))[int(generated), ::-1, :, :3]


def error_map(image, target):
    return np.abs(image.astype(np.int16) - target).sum(axis=2, dtype=np.int16)


def tiles(error):
    # Overlapping windows. Explicitly include the bottom and right edges.
    x = np.unique(np.r_[0:W-63:32, W-64])
    y = np.unique(np.r_[0:H-63:32, H-64])
    integral = np.pad(error, ((1, 0), (1, 0))).cumsum(0).cumsum(1)
    strips = integral[y+64] - integral[y]
    means = (strips[:, x+64] - strips[:, x]) / (64 * 64 * 3)
    j, k = np.unravel_index(means.argmax(), means.shape)
    return dict(mean=error.mean()/3, p95=np.percentile(means, 95), worst=means[j, k],
                x=int(x[k]), y=int(y[j]))


def compare(root):
    fg, physical, off, ref = [Replay(root, a) for a in ("candidate", "physical", "no-fg", "reference")]
    rows = []
    for i in range(2, 51):
        for arm in (physical, off):
            for j in (i-1, i):
                np.testing.assert_allclose(fg.poses[j], arm.poses[j], rtol=0, atol=1e-5)
        mid = (fg.poses[i-1] + fg.poses[i])/2
        phase = min(ref.poses, key=lambda k: abs(ref.poses[k][0] - mid[0]))
        np.testing.assert_allclose(ref.poses[phase], mid, rtol=0, atol=1e-5)
        speed = round(abs(fg.poses[i][0] - fg.poses[i-1][0]), 2)
        assert speed == (0.22 if i <= 25 else 0.33 if 31 <= i <= 46 else 0)
        target = ref.frame(phase)
        with Image.open(fg.folder / f"{i:02d}-coverage.png") as mask:
            coverage = np.mean(np.asarray(mask) != 0)
        event = ("start" if i in (2, 31) else "reverse" if i in (14, 39)
                 else "stop" if i in (26, 47) else "hold" if speed == 0 else "steady")
        rows.append(dict(phase=i, event=event, speed=speed, reference=phase, coverage=coverage,
                         candidate=tiles(error_map(fg.frame(i, True), target)),
                         physical=tiles(error_map(physical.frame(i, True), target)),
                         real_vs_off=error_map(fg.frame(i), off.frame(i)).mean()/3))
    (root / "fast-results.json").write_text(json.dumps(rows, indent=2), "utf8")
    sheet = Image.new("RGB", (4*288, 6*320))
    draw = ImageDraw.Draw(sheet)
    groups = [(0.22, "steady"), (0.33, "steady"), (None, "start"), (None, "reverse"),
              (0, "stop"), (0, "hold")]
    for n, (speed, event) in enumerate(groups):
        group = [r for r in rows if r["event"] == event and (speed is None or r["speed"] == speed)]
        worst = max(group, key=lambda r: r["candidate"]["worst"])
        i, patch = worst["phase"], worst["candidate"]
        print(event, speed, len(group), "mean coverage", np.mean([r["coverage"] for r in group]),
              "mean tile P95 (candidate, physical)", [np.mean([r[a]["p95"] for r in group])
                                                        for a in ("candidate", "physical")], "worst frame", i, patch)
        x = min(W-192, max(0, patch["x"]-64))
        y = min(H-192, max(0, patch["y"]-64))
        for col, (name, frame) in enumerate((("Real before", off.frame(i-1)), ("Generated", fg.frame(i, True)),
                                             ("Settled midpoint", ref.frame(worst["reference"])),
                                             ("Real after", off.frame(i)))):
            image = Image.fromarray(frame[y:y+192, x:x+192]).resize((288, 288))
            sheet.paste(image, (col*288, n*320+32))
            draw.text((col*288+5, n*320+9), f"{name} {event} {worst['speed']:.2f} #{i} ({x},{y})", fill="white")
    sheet.save(root / "fast-worst.png")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    compare(parser.parse_args().root)
