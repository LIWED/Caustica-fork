"""Compare paired 2560x1411 mirror/indoor runs described in docs/performance/stage4rb-sync.md."""
import argparse
import re
from pathlib import Path

import numpy as np
from PIL import Image

from check_water_spectrum import verify


def measure(profile, merged):
    verify(profile)
    log = (profile / "stdout.log").read_text("utf8", errors="replace")
    assert "variant=NEAR_ONLY_FG_MIRROR" in log and "psr=true" in log
    series = log.split("[fog-bench] town", 1)[1]
    if merged:
        assert "stage=direct " in series, "PSR disabled the entire B1 pass"
    rates = re.findall(r"gen=(\d+) realFps=([.\d]+) totalPresentFps=([.\d]+)", series)
    # Drop menu transitions and intervals without active frame generation.
    rates = [(float(real), float(total)) for gen, real, total in rates if int(gen) >= 5]
    assert len(rates) >= 10
    fps, present = np.median(rates, axis=0)
    print(profile.name, len(rates), "windows, median real / presented FPS", fps, present)

    names = ["indoor", "indoor2", "indoor3", "indoor4", "indoor5"]
    images = []
    for name in names:
        with Image.open(profile / "screenshots" / (name + ".png")) as image:
            assert image.size == (2560, 1411)
            images.append(np.asarray(image.convert("L"), np.float32)[120:-120, 160:-160])
    values = np.stack(images)
    delta = np.abs(np.diff(values, axis=0))
    print("mean luma, mean |delta|, p99.9, fraction > 8",
          values.mean(), delta.mean(), np.percentile(delta, 99.9), (delta > 8).mean())
    return float(fps), float(values.mean()), float(delta.mean())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    args = parser.parse_args()
    old = measure(args.before, False)
    new = measure(args.after, True)
    for label, a, b in zip(("FPS", "luma", "temporal change"), old, new):
        print(label, f"{100 * (b / a - 1):+.2f}%" if a else "no baseline")
