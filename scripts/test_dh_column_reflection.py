"""Run the production DH column intersection shader against reflection controls."""

import argparse
import ctypes
import json
from pathlib import Path
import subprocess

import numpy as np


BOTTOM = 1 << 28
SIDE = 1 << 29
ROOT = Path(__file__).resolve().parents[1]


def build_driver(slangc, cxx, output):
    output.mkdir(parents=True, exist_ok=True)
    source = output / 'reflection-test.cpp'
    dll = output / 'reflection-test.dll'
    subprocess.run([str(slangc), str(ROOT / 'src/test/slang/lod_reflection_test.slang'),
                    '-I', str(ROOT / 'shaders/world'), '-target', 'cpp', '-o', str(source)], check=True)
    subprocess.run([str(cxx), '-std=c++17', '-O2', '-shared', '-static-libgcc', '-static-libstdc++',
                    str(source), '-o', str(dll)], check=True)
    return ctypes.CDLL(str(dll)).lodReflectionTest


def run(driver, cases, atlas):
    cases = np.ascontiguousarray(cases, dtype=np.float32)
    atlas = np.ascontiguousarray(atlas, dtype=np.uint32)
    out = np.zeros((len(cases), 5), dtype=np.uint32)

    class Dispatch(ctypes.Structure):
        _fields_ = [('start', ctypes.c_uint32 * 3), ('end', ctypes.c_uint32 * 3)]

    class Globals(ctypes.Structure):
        _fields_ = [('results', ctypes.c_void_p), ('resultCount', ctypes.c_size_t),
                    ('cases', ctypes.c_void_p), ('caseCount', ctypes.c_size_t),
                    ('atlas', ctypes.c_void_p), ('atlasWords', ctypes.c_size_t)]

    dispatch = Dispatch((0, 0, 0), (len(cases), 1, 1))
    context = Globals(out.ctypes.data, out.size, cases.ctypes.data, len(cases)*4,
                      atlas.ctypes.data, atlas.size)
    driver.argtypes = [ctypes.POINTER(Dispatch), ctypes.c_void_p, ctypes.POINTER(Globals)]
    driver.restype = None
    driver(ctypes.byref(dispatch), None, ctypes.byref(context))
    return out


def test_atlas(slot0, slot1, use_palette):
    materials = np.zeros(8192, dtype=np.uint32)
    cell = 4 * 64 + 4
    materials[cell * 2:cell * 2 + 2] = [slot0, slot1]
    groups = np.zeros(64, dtype=np.uint32)
    groups[0] = (64 << 16) | 20
    spans = np.zeros(64, dtype=np.uint32)
    spans[4 * 8 + 4] = ((12 << 4 | 1) << 16) | (20 << 4 | 1)
    shadow = np.r_[[1, 1, 20, 0, 5, 0, 0, 0, 64], groups, spans]
    shadow[3] = len(shadow)
    if use_palette:
        palette = np.unique(materials)
        packed = np.searchsorted(palette, materials).reshape(-1, 16)
        packed = (packed << (2 * np.arange(16))).sum(axis=1)
        return np.r_[shadow, len(shadow) + 1, 2, packed, palette]
    return np.r_[shadow, len(shadow) + 1, 32, materials]


def controls(driver):
    lower = BOTTOM | SIDE | 0x0dd172bc
    upper = BOTTOM | SIDE | 0x0ffa77ab
    total = 0
    for use_palette in (False, True):
        cases = [
            [[0,0,0,0], [4.5,5,4.5,0], [0,1,0,32], [0,0,0,0]],
            [[0,0,0,0], [2.5,10.5,4.5,0], [1,.01,0,32], [0,0,0,0]],
            [[0,0,0,0], [4.5,5,4.5,0], [0,1,0,4], [0,0,0,0]],
            [[0,0,0,0], [4.5,5,4.5,0], [0,1,0,9], [0,0,0,1]],
            [[0,0,0,0], [4.5,18,4.5,0], [0,-1,0,32], [0,0,0,0]],
        ]
        atlas = test_atlas(upper, lower, use_palette)
        out = run(driver, cases, atlas)
        expected = [[5.02,0,-1,0], [1.52,-1,0,0], [-1,0,0,0], [-1,0,0,0], [-1,0,0,0]]
        assert np.allclose(out[:, :4].view(np.float32), expected, atol=0.0002), out
        assert out[:, 4].tolist() == [lower, lower, 0, 0, 0], out
        cases = cases[:2]
        for low, want in ((0, [0, 0]), (lower & ~BOTTOM, [0, lower & ~BOTTOM]),
                          (lower & ~SIDE, [lower & ~SIDE, 0]), (BOTTOM | SIDE, [BOTTOM | SIDE] * 2)):
            result = run(driver, cases, test_atlas(upper, low, use_palette))
            assert result[:, 4].tolist() == want, (low, result)
            total += len(cases)
        atlas[3] = 0
        assert not run(driver, cases, atlas)[:, 4].any()
        total += 7
    return total


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--slangc', type=Path, required=True)
    parser.add_argument('--cxx', type=Path, required=True)
    args = parser.parse_args()
    output = ROOT / 'build/column-reflection-check'
    report = {'controls': controls(build_driver(args.slangc, args.cxx, output)), 'failures': 0}
    (output / 'report.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
