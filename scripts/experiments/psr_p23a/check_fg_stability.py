"""Check continuity of the FG inputs and generated images on the 15x7 street mirror."""
import argparse
import json
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

from analyze_fast_mirror import Replay, error_map, tiles


def inputs(fg, phase):
    raw = np.memmap(fg.folder / f"{phase:02d}-inputs.bin", dtype="<u4", mode="r", shape=(2, 818, 1485))
    mv = raw[0].view("<f2").reshape(818, 1485, 2)[::-1]
    depth = raw[1].view("<f4")[::-1]
    assert np.isfinite(mv).all() and np.isfinite(depth).all() and depth.min() >= 0 and depth.max() <= 1
    # Render-resolution footprint of the original frame 32 failure at (32,672).
    flower = np.s_[390:427, 19:56]
    return dict(depth=float(np.median(depth)), flower_depth=float(np.median(depth[flower])),
                flower_dx=float(np.median(mv[flower][:, :, 0])))


def evaluate(root, controls):
    fg = Replay(root, "candidate")
    off, ref = controls
    rows = []
    for i in range(1, 51):
        np.testing.assert_allclose(fg.poses[i], off.poses[i], rtol=0, atol=1e-5)
        row = dict(phase=i, **inputs(fg, i))
        if i > 1:
            mid = (fg.poses[i-1] + fg.poses[i])/2
            key = min(ref.poses, key=lambda k: abs(ref.poses[k][0] - mid[0]))
            np.testing.assert_allclose(ref.poses[key], mid, rtol=0, atol=1e-5)
            error = error_map(fg.frame(i, True), ref.frame(key))
            row.update(**tiles(error), flower_error=error[672:736, 32:96].mean()/3, reference=key)
            if np.array_equal(fg.poses[i], fg.poses[i-1]):
                # The scene can vary between runs. Check the same-run endpoints at rest as well.
                frame = fg.frame(i, True)
                row["held_endpoint_error"] = max(error_map(frame, fg.frame(j)).mean()/3 for j in (i-1, i))
        rows.append(row)

    groups = {"start": (2, 31), "reverse": (14, 39), "stop": (26, 47),
              "4x": [i for i in range(3, 26) if i != 14],
              "6x": [i for i in range(32, 47) if i != 39],
              "hold": (27, 28, 29, 30, 48, 49, 50)}
    stats = {name: float(np.mean([rows[i-1]["p95"] for i in phases])) for name, phases in groups.items()}
    stats["held_endpoint_error"] = max(r["held_endpoint_error"] for r in rows if "held_endpoint_error" in r)
    stats["flower32"] = rows[31]["flower_error"]
    stats["depth_jump"] = max(abs(rows[i-1]["depth"] - rows[i-2]["depth"]) for i in (2, 26, 31, 47))
    (root / "input-stability.json").write_text(json.dumps(dict(stats=stats, frames=rows), indent=2), "utf8")
    print(root, stats, flush=True)
    return fg, rows, stats


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("controls", type=Path, help="Fast no-fg and reference profiles")
    parser.add_argument("before", type=Path, help="Fast fg-pair candidate with input capture")
    parser.add_argument("after", type=Path, help="Fast updated candidate with input capture")
    args = parser.parse_args()
    controls = [Replay(args.controls, arm) for arm in ("no-fg", "reference")]
    old, _, baseline = evaluate(args.before, controls)
    new, rows, result = evaluate(args.after, controls)
    sheet = Image.new("RGB", (960, 544))
    for n, i in enumerate((31, 32)):
        for j, (label, image) in enumerate((("Before", old.frame(i, True)), ("After", new.frame(i, True)),
                                            ("Midpoint", controls[1].frame(rows[i-1]["reference"])))):
            sheet.paste(Image.fromarray(image[560:800, :320]), (320*j, 272*n+32))
            ImageDraw.Draw(sheet).text((320*j+8, 272*n+8), f"{label} / {i}", fill="white")
    sheet.save(args.after / "input-stability.png")
    for metric in ("start", "4x", "6x", "reverse", "flower32", "depth_jump"):
        assert result[metric] < baseline[metric], metric


if __name__ == "__main__":
    main()
