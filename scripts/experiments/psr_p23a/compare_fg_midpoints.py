"""Compare all near-leaf pixels against settled midpoint renders, including ambiguous textures."""
import argparse
import json
from pathlib import Path
import re

import numpy as np
from PIL import Image, ImageDraw

from analyze_fg_mirror_street import pixels, verify_coverage


def capture(root, arm):
    profile = root / ("run-wedge-mirror-street-" + arm)
    log = (profile / "stdout.log").read_text("utf-8", errors="replace")
    assert "[mirror-street] fixture present=true" in log and "remainingGlass=0" in log
    assert "1485x818 -> 2560x1411" in log and "maskSubmitted=true" in log
    assert ("DLSS-FG feature created" in log) == (arm not in ("reference", "no-fg"))
    assert ("variant=NEAR_ONLY_FG_MIRROR" in log) == (arm == "candidate")
    assert not re.search(r"DLSS-FG .+failed|RT composite failed|VK_ERROR_DEVICE_LOST|P3.1 FG capture failed", log)
    poses = {int(i): np.fromstring(pose, sep=" ") for i, pose in
             re.findall(r"\[mirror-street-pose\] (\d+) ([-+0-9.eE ]+)", log)}
    files = {int(p.name.split("-")[0]): p for p in (profile / "capture").glob("*.fg.rgba")}
    assert set(files) == set(poses)
    return poses, files


def compare(baseline, updated):
    reference, still = capture(baseline, "reference")
    off, real = capture(baseline, "no-fg")
    arms = {name: capture(baseline, name) for name in ("physical", "repeat", "candidate")}
    arms["updated"] = capture(updated, "candidate")
    coverage = verify_coverage(arms["updated"][0], root=updated)
    rows = []
    examples = {}
    # Captured phase 6 is step 5. Phase 17 is step 16 before reversal.
    # Reuse the same positions for the first three frames after reversing direction.
    for i in range(7, 21):
        phase = 16 * (min(i, 35 - i) - 6) - 1
        np.testing.assert_allclose(reference[phase], (off[i-1] + off[i]) / 2, atol=1e-5, rtol=0)
        target = pixels(still[phase])[0].astype(float)
        endpoint = pixels(real[i])[0].astype(float)
        row = {"phase": i}
        images = {}
        for name, (poses, files) in arms.items():
            for j in (i - 1, i):
                np.testing.assert_allclose(poses[j], off[j], atol=1e-5, rtol=0)
            current, generated = pixels(files[i]).astype(float)
            error = np.abs(generated - target).mean(axis=2)
            edge = error[:75, 210:285]
            # Detect spurious leaf copies on blue sky that stayed stable in both real frames.
            previous = pixels(files[i-1])[0][:75, 210:285].astype(float)
            a = current[:75, 210:285]
            sky = ((a[:, :, 2] - a[:, :, 0] > 30) & (previous[:, :, 2] - previous[:, :, 0] > 30)
                   & (np.abs(a - previous).max(axis=2) < 5))
            residual = np.abs(generated[:75, 210:285] - (a + previous) / 2).mean(axis=2)
            row[name] = dict(ghost_pixels=int(np.sum(sky & (residual > 10))), edge=edge.mean(), edge_p95=np.percentile(edge, 95),
                             leaves=error[:180, :250].mean(), interior=error[8:175, 12:186].mean(),
                             real_vs_off=np.abs(current[:180, :250] - endpoint[:180, :250]).mean())
            images[name] = generated
        rows.append(row)
        examples[i] = [im[:160, 190:290].astype("uint8") for im in
                       (images["physical"], images["candidate"], images["updated"], target)]
    worst = max(rows, key=lambda r: r["candidate"]["edge"])["phase"]
    summary = {name: {k: np.mean([r[name][k] for r in rows]) for k in rows[0][name]} for name in arms}
    sheet = Image.new("RGB", (1200, 504))
    for n, (name, patch) in enumerate(zip(("Physical", "Before", "After", "Midpoint reference"), examples[worst])):
        sheet.paste(Image.fromarray(patch).resize((300, 480)), (300*n, 24))
        ImageDraw.Draw(sheet).text((300*n+6, 5), f"{name}  /  {worst}", fill="white")
    sheet.save(updated / "worst-edge.png")
    (updated / "midpoints.json").write_text(json.dumps(dict(summary=summary, frames=rows, coverage=coverage), indent=2), "utf-8")
    print(json.dumps(summary, indent=2))
    assert summary["updated"]["edge"] < summary["candidate"]["edge"]
    assert summary["updated"]["ghost_pixels"] < summary["candidate"]["ghost_pixels"]
    assert summary["updated"]["interior"] < summary["physical"]["interior"]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path)
    parser.add_argument("updated", type=Path)
    args = parser.parse_args()
    compare(args.baseline, args.updated)
