"""Measure OSHACRA fog captures. Run with two foreground-identical screenshot folders."""
import argparse
from pathlib import Path

import numpy as np
from PIL import Image


def rgb(folder, frame):
    with Image.open(folder / (frame + ".png")) as image:
        return np.array(image.convert("RGB").resize((720, 400)), dtype=np.float32)


def glow(folder):
    r, g, b = rgb(folder, "set53").transpose(2, 0, 1)
    # Simple image-space proxy, meaningful only at a fixed pose, exposure and weather.
    red = (r > 105) & (r > 1.5*g) & (r > 1.8*b)
    orange = red & (g > 1.25*b)
    return float(red.mean()), float(orange.sum()/max(1, red.sum()))


def pool(folder):
    # Lit white concrete strip in the striped pool, avoiding its shadowed portions.
    patch = rgb(folder, "low")[206:237, 470:560]
    return np.median(patch, axis=(0, 1))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("test", choices=["sunset", "pool"])
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    args = parser.parse_args()
    if args.test == "sunset":
        old, new = glow(args.before), glow(args.after)
        print("Red area and orange fraction", old, new)
        assert 0 < new[0] < old[0] and new[1] > old[1]
    else:
        old, new = pool(args.before), pool(args.after)
        print("Lit white strip median RGB", old, new)
        assert old[1] > old[2] and new[2] >= new[1] > new[0]
        assert new[2] > 30


if __name__ == "__main__":
    main()
