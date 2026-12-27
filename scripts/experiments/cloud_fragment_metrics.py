"""Compare matched angular sky crops across a 54/30/85/54 degree FOV sweep.

Pass one or more replay screenshot directories. Each group contains at least
two northNormal-*.png, northZoom-*.png, northWide-*.png or northReturn-*.png
images with camera, time, wind and weather fixed. No image files are modified.
"""
from pathlib import Path
import argparse

import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter


def measure(paths, fov):
    scale = np.tan(np.radians(27)) / np.tan(np.radians(fov / 2))
    box = tuple(round(c + x * scale) for c, x in
                [(1280, -560), (705, -247), (1280, 550), (705, 5)])
    frames = []
    for path in paths:
        with Image.open(path) as image:
            if image.size != (2560, 1411):
                raise ValueError("The desert replay ROI requires 2560 x 1411 output")
            frames.append(np.asarray(image.crop(box).convert("L"), np.float32))
    stack = np.stack(frames)
    high = stack - gaussian_filter(stack, (0, 2.0, 2.0))
    return np.percentile(high.std(axis=0), [95, 99])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("screenshots", type=Path, nargs="+")
    parser.add_argument("--numbered", action="store_true",
                        help="use the initial six numbered views from the memory sweep")
    args = parser.parse_args()
    for directory in args.screenshots:
        print(directory.parent.name)
        groups = [("Normal",54), ("Zoom",30), ("Wide",85), ("Return",54), ("Crisp",54), ("Soft",54)]
        for i, (name, fov) in enumerate(groups, 1):
            pattern = f"north{i}[ON]*-*.png" if args.numbered else f"north{name}-*.png"
            files = sorted(directory.glob(pattern))
            if len(files) >= 2:
                p95, p99 = measure(files, fov)
                print(f"{name} FOV={fov} n={len(files)} HF sigma p95={p95:.3f} p99={p99:.3f}")
