"""Regression checks for the 2560x1411 OSHACRA town and canopy fixture."""
import argparse
from pathlib import Path

import numpy as np

from check_horizon import read


def verify(directory):
    log = (directory / "stdout.log").read_text("utf8", errors="replace")
    assert "Stopping!" in log and "1485x818 -> 2560x1411" in log
    assert "VK_ERROR_DEVICE_LOST" not in log and "RT composite failed" not in log
    for name in ("town", "townB", "shift", "walk", "city", "returnTown"):
        rgb = read(directory, name)
        h, w, _ = rgb.shape
        assert (w, h) == (2560, 1411)
        # Exclude the sky. Measure the strong green/yellow cast on walls and trees.
        r, g, b = rgb[int(.55*h):int(.87*h), :int(.68*w)].transpose(2, 0, 1)
        yellow = ((r > 80) & (g > 80) & (b < r * .46)).mean()
        print(name, "yellow fraction", round(float(yellow), 4))
        assert yellow < .03, "town colour regression"

    for name in ("under", "underB", "underStill"):
        # Check the mirrored steps, not the directly visible seafloor.
        reflected = read(directory, name)[int(.21*h):int(.44*h), int(.11*w):int(.72*w), 1]
        edge = np.percentile(np.abs(np.diff(reflected, axis=0)), 99.5)
        print(name, "green edge p99.5", edge)
        assert edge > 20, "reflection lost contrast"

    fog = read(directory, "shadow")[int(.32*h):int(.7*h), int(.04*w):int(.96*w), 1]
    edge = np.percentile(np.abs(np.diff(fog, axis=0)), 99)
    print("canopy green edge p99", edge)
    assert edge < 12, "hard copies of canopy in scattering"
    assert np.percentile(fog, 90) - np.percentile(fog, 10) > 20, "missing shafts"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    verify(parser.parse_args().directory)
