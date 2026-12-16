"""Check the fixed OSHACRA sunset sweep and sunlit facades in the opposite direction."""
import argparse
from pathlib import Path

import numpy as np

from check_horizon import read


TIMES = (6000, 9500, 10500, 11000, 11500, 11900, 12200, 12500, 12600, 12700,
         12800, 12900, 13000, 13100, 13200, 13400, 13600, 14000, 15500)


def measure(directory):
    stats = {}
    for tick in TIMES:
        rgb = read(directory, f"set{tick}")
        assert rgb.shape == (994, 1799, 3)
        y = rgb @ np.float32([0.2126, 0.7152, 0.0722])
        # The lower crop excludes the visible disc even at the horizon.
        stats[tick] = (float(y.mean()), float(y[600:].mean()))
    return stats


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", type=Path)
    args = parser.parse_args()
    samples = measure(args.profile)
    print("tick   full  lower")
    for tick, (full, lower) in samples.items():
        print(f"{tick:5} {full:5.1f} {lower:5.1f}")
    noon = samples[6000]
    for tick in TIMES:
        if 11500 <= tick <= 13000:
            assert all(value < limit for value, limit in zip(samples[tick], noon)), (tick, "brighter than noon")
    # Don't conceal a late rebound or an abrupt drop by reducing the mean.
    for tick in range(12500, 13200, 100):
        delta = samples[tick+100][0] - samples[tick][0]
        assert -22 < delta < 4, (tick, delta)
    # With the sun behind the camera there is no disc in view. A dark sky
    # can conceal blown-out walls and foliage in a full-frame average.
    for tick in (12200, 12500):
        y = read(args.profile, f"back{tick}") @ np.float32([0.2126, 0.7152, 0.0722])
        highlights = float(np.mean(y > 220))
        print(f"back{tick} above 220: {highlights:.3%}")
        assert highlights < 0.005, (tick, "excessive surface highlights")
