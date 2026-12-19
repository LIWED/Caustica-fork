"""Bake an original periodic gravity-wave field. Requires numpy."""
from pathlib import Path

import numpy as np


def generate():
    # Plane waves on a torus, with a directional wind sea and weaker cross sea.
    k = np.fft.fftfreq(128) * 128
    x, z = np.meshgrid(k, k)
    radius = np.hypot(x, z)
    wind = x / np.maximum(radius, 1)
    power = np.exp(-0.5 * (np.log(np.maximum(radius, 1) / 8.5) / 0.46)**2)
    power *= 0.09 + np.maximum(wind, 0)**3 + 0.18 * np.maximum(-wind, 0)**4
    power[(radius < 3) | (radius > 29)] = 0
    rng = np.random.default_rng(370018)
    modes = np.sqrt(power) * np.exp(2j * np.pi * rng.random(x.shape))
    # Integer harmonics close the 64-frame time loop. Jitter the rounding
    # per mode so adjacent radii don't pulse in lockstep.
    harmonics = np.floor(4 * np.sqrt(radius / 3) + rng.random(x.shape))
    # Each texel stores two slopes, elevation, and horizontal compression.
    axis = np.stack([1j*x, 1j*z, np.ones_like(x)/(2*np.pi), radius])
    frames = []
    for i in range(64):
        spectrum = modes * np.exp(-2j * np.pi * harmonics * i / 64)
        frames.append(np.fft.ifft2(spectrum * axis).real.transpose(1, 2, 0))
    field = np.stack(frames)
    field /= np.sqrt(np.mean(field[..., 0]**2 + field[..., 1]**2))
    # Normalization is shared with water_spectrum.slang.
    gain = np.array([4.0, 4.0, 0.10, 4.0])
    assert np.mean(np.abs(field) > gain) < 0.001
    return np.clip(np.rint(field * (127 / gain)) + 128, 0, 255).astype(np.uint8)


if __name__ == "__main__":
    dest = Path(__file__).resolve().parents[1] / "src/main/resources/caustica/rt/waves.bin"
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_bytes(generate().tobytes())
