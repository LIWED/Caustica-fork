"""Compare matched moving-camera sequences on Novigrad's covered bridge.

Input directories contain <mode>-<frame>.png and <reference>-<frame>.png.
Use the same route for both and disable checkerboard diffuse GI in the reference.
The camera looks along the bridge at yaw 105.726, pitch 0.852, vertical FOV
68.2 degrees (62 with flying multiplier). Frame 100 is near the user's screenshot.
"""
import argparse
from pathlib import Path

import numpy as np
from PIL import Image


def wall_cells(path, frame):
    # Cell centres on the four stepped stone brick faces, away from mortar.
    col, row, i, j = np.mgrid[0:16, 0:20, -2:3, -2:3]
    x = 1015 + col // 4
    z = 1212.75 - col * 0.5 + i * 0.056
    y = 78.25 + row * 0.5 + j * 0.056
    t = np.clip((frame - 100) * 0.21, -5, 10.75)
    dx = 1040.68749 - t * 0.96257 - x
    dz = 1215.59915 - t * 0.271 - z
    dy = 81.97584 - y
    a, b = np.deg2rad([15.72587, 0.85209])
    forward = dx * np.cos(a) + dz * np.sin(a)
    with Image.open(path) as image:
        width, height = image.size
        scale = (height / 2 / np.tan(np.deg2rad(34.1))) / (forward * np.cos(b) + dy * np.sin(b))
        u = width / 2 + scale * (dz * np.cos(a) - dx * np.sin(a))
        v = height / 2 + scale * (dy * np.cos(b) - forward * np.sin(b))
        luma = np.asarray(image.convert("L"), dtype=float)
    return luma[v.astype(int), u.astype(int)].mean(axis=(2, 3))


def sequence(folder, mode):
    frames = range(76, 155, 3)
    return np.stack([wall_cells(folder / f"{mode}-{n}.png", n) for n in frames])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("mode")
    parser.add_argument("reference")
    args = parser.parse_args()
    test = sequence(args.folder, args.mode)
    ref = sequence(args.folder, args.reference)
    # Remove exposure drift and broad shading changes. Exclude occluding beams.
    delta = test - ref
    cells = np.lib.stride_tricks.sliding_window_view(delta, (3, 3), axis=(1, 2))
    dips = np.median(cells, axis=(-1, -2)) - delta[:, 1:-1, 1:-1]
    dips[:, 11:, 14:] = 0
    worst = np.unravel_index(dips.argmax(), dips.shape)
    print(f"peak localized deficit {dips.max():.1f}/255, frame {76+3*worst[0]}, "
          f"cell {worst[1]+1},{worst[2]+1}, samples over 12 = {(dips > 12).sum()}")
    if dips.max() > 12:
        raise SystemExit("FAIL: localized wall darkening")


if __name__ == "__main__":
    main()
