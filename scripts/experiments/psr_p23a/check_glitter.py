"""Check the clear-water day/night replay, excluding the reflected disc."""
import argparse
from pathlib import Path

import numpy as np

from check_horizon import read


def ripple_metrics(rgb):
    """RMS and concentration of wave detail outside the sun path on the fixed slant view."""
    y = rgb[400:720, 64:576] @ np.float32([0.2126, 0.7152, 0.0722])
    h, w = y.shape
    window = np.hanning(h)[:, None] * np.hanning(w)[None, :]
    radius2 = np.fft.fftfreq(h)[:, None]**2 + np.fft.fftfreq(w)[None, :]**2
    power = abs(np.fft.fft2((y - y.mean()) * window))**2
    power *= (radius2 > 1/60**2) & (radius2 < 1/5**2)
    rms = np.sqrt(power.sum() / window.size / (window**2).sum())
    dominant = np.sort(power.ravel())[-10:].sum() / max(power.sum(), 1e-9)
    return round(float(rms), 2), round(100 * float(dominant), 2)


def grid_peak(rgb):
    """Largest nonlocal correlation of the high-pass highlight mask in the water crop."""
    y = rgb[266:778, 644:1156] @ np.float32([0.2126, 0.7152, 0.0722])
    spectrum = np.fft.fft2(np.maximum(y - 150, 0))
    freq = np.fft.fftfreq(512)
    r2 = freq[:, None]**2 + freq[None, :]**2
    # Remove the slowly varying sun lobe before comparing translated copies.
    filtered = spectrum * (1 - np.exp(-500 * r2))
    correlation = np.fft.ifft2(abs(filtered)**2).real
    shift2 = r2 * 512**2
    ring = (shift2 >= 14**2) & (shift2 < 65**2)
    return correlation[ring].max() / max(1e-6, correlation[0, 0])


def measure(profile):
    log = (profile / "stdout.log").read_text("utf8", errors="replace")
    assert "Stopping!" in log and "RT composite failed" not in log and "VK_ERROR_DEVICE_LOST" not in log
    assert "1043x577 -> 1799x994" in log
    y, x = np.ogrid[:994, :1799]
    r2 = (x - 900)**2 + (y - 522)**2
    ring = (r2 > 70**2) & (r2 < 280**2)

    def luma(name):
        return read(profile, name)[ring] @ np.float32([0.2126, 0.7152, 0.0722])

    day = {name: int((luma(name) > 180).sum()) for name in
           ("flat", "flatOff", "zero", "off", "low", "noon", "noonB", "high")}
    night = {name: int((luma(name) > 65).sum()) for name in ("moon", "moonB", "moonOff")}
    sequence = [luma(f"noon-{k}" if k != 71 else "noon") for k in range(57, 74, 2)]
    short = np.mean([np.mean(np.abs(a - b)) for a, b in zip(sequence, sequence[1:])])
    long = np.mean(np.abs(sequence[0] - sequence[-1]))
    print("pixels", int(ring.sum()), "day", day, "night", night)
    print("mean absolute luma change over 2 and 16 frames", short, long)
    peaks = {name: round(float(grid_peak(read(profile, name))), 3)
             for name in ("noon", "noonB", "shore", "slant", "slantB")}
    print("repeating highlight peaks", peaks)
    print("wave detail RMS and top ten frequency share (%)",
          {name: ripple_metrics(read(profile, name)) for name in ("slant", "slantB", "angle")})
    assert max(day["flat"], day["zero"]) <= day["flatOff"] + 50, "glints on flat water"
    assert min(day["noon"], day["noonB"]) > day["off"] + 500, "missing daylight glints"
    assert min(night["moon"], night["moonB"]) > night["moonOff"] + 100, "missing moon glints"
    assert 0 < short < long, "check temporal coherence"
    assert max(peaks.values()) < 0.2, "regular glint lattice"
    for name in ("high", "highB", "highC", "highD"):
        assert (luma(name) > 180).sum() > 300, (name, "missing glints at high wave amplitude")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", type=Path)
    measure(parser.parse_args().profile)
