"""Compare fixed OSHACRA underwater frames and a sampled sunset sweep."""
import argparse
from pathlib import Path

import numpy as np
from PIL import Image


def read(profile, name):
    with Image.open(profile / "screenshots" / (name + ".png")) as im:
        return np.asarray(im.convert("RGB"), dtype=np.float32)


def validate(profile):
    log = (profile / "stdout.log").read_text("utf8", errors="replace")
    assert "variant=NEAR_ONLY_VOLUME_FG_MIRROR" in log and "psr=true" in log
    assert "VK_ERROR_DEVICE_LOST" not in log and "RT composite failed" not in log


def water(profile):
    validate(profile)
    a, b = read(profile, "sea-a"), read(profile, "sea")
    assert a.shape == b.shape == (994, 1799, 3)
    difference = np.abs(a - b).mean(axis=2)
    return dict(changed_percent=100 * np.mean(difference > 5), p9999=np.percentile(difference, 99.99),
                brightness=float(b.mean()))


def dusk(profile):
    validate(profile)
    times = (12700, 12800, 12900, 13000, 13100, 13200, 13400, 13600, 14000)
    means = [read(profile, f"set{t}").mean(axis=(0, 1)) for t in times]
    luma = np.asarray(means) @ [0.2126, 0.7152, 0.0722]
    return dict(brightness=np.round(luma, 1).tolist(), largest_change=np.abs(np.diff(luma)).max(),
                red_blue_ratio=means[1][0] / means[1][2])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["water", "dusk"])
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    args = parser.parse_args()
    metric = water if args.mode == "water" else dusk
    before, after = metric(args.before), metric(args.after)
    print("before", before)
    print("after", after)
    if args.mode == "water":
        assert after["changed_percent"] < before["changed_percent"] * 0.5
        assert after["p9999"] < before["p9999"] * 0.5
        assert abs(after["brightness"] - before["brightness"]) < 0.15 * before["brightness"]
    else:
        assert after["largest_change"] < before["largest_change"]
        assert after["red_blue_ratio"] < before["red_blue_ratio"]
