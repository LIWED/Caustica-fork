"""Compile the production native projective traversal for recorded-shape controls."""

import argparse
import ctypes
import json
import math
from pathlib import Path
import subprocess

import numpy as np


def fixtures():
    cases, expected = [], []
    f = 1 / math.tan(.6)
    perspective = np.array([[f,0,0,0], [0,f,0,0], [0,0,8/11992,96000/11992], [0,0,-1,0]])
    for projection, base_origin, direction, distance, top, plane, floor in (
        (np.eye(4), [0,-.75,.8], [0,.8,-.5], 1.1, 65, .25, .05),
        (perspective, [0,-4,-12], [0,1,-1], 6, 64, (96000/11992 - 18*8/11992)/18, .05),
    ):
        for mode in range(7):
            for offset in np.linspace(-.12, .12, 17):
                origin = np.array(base_origin, dtype=float)
                origin[0] = offset if mode != 5 else 40
                uv = projection @ np.r_[origin, 1]
                value = np.zeros((13,4), np.float32)
                value[:4] = projection
                value[4:8] = np.linalg.inv(projection)
                value[8] = [*origin,.001]
                value[9] = [*direction,distance * (.75 if mode == 2 else 1.65)]
                value[10,:2] = uv[:2] / uv[3] * .5 + .5
                value[11] = [top, 0 if mode == 3 else plane, 2 if mode == 4 else 3, 12 if mode == 6 else 5]
                value[12,:2] = [floor,mode == 1]
                cases.append(value)
                expected.append((mode == 0, distance, mode))
    return np.ascontiguousarray(cases), expected


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', type=Path)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    output = root / 'build/native-optical-check'
    output.mkdir(parents=True,exist_ok=True)
    sdk = Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0/Bin/slangc.exe')
    code = output / 'optical.cpp'
    dll = output / 'optical.dll'
    module = args.baseline / 'shaders/world' if args.baseline else root / 'shaders/world'
    cmd = [str(sdk),str(root/'src/test/slang/native_optical_test.slang'),'-I',str(module),'-target','cpp','-o',str(code)]
    if not args.baseline:
        cmd += ['-DTEST_PROJECTED_OPTICAL=1']
    subprocess.run(cmd,check=True)
    subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(code),'-o',str(dll)],check=True)
    cases, expected = fixtures()
    results = np.zeros((len(cases),4),np.float32)

    class Dispatch(ctypes.Structure):
        _fields_ = [('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]

    class Globals(ctypes.Structure):
        _fields_ = [('results',ctypes.c_void_p),('n_results',ctypes.c_size_t),('cases',ctypes.c_void_p),('n_cases',ctypes.c_size_t)]

    shader = ctypes.CDLL(str(dll)).nativeOpticalTests
    shader.argtypes = [ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
    dispatch = Dispatch((0,0,0),(len(cases),1,1))
    globals_ = Globals(results.ctypes.data,len(results),cases.ctypes.data,len(cases)*13)
    shader(ctypes.byref(dispatch),None,ctypes.byref(globals_))
    failures = []
    for (want,distance,mode), sample in zip(expected,results):
        if bool(sample[0]) != want or (want and (abs(sample[1]-distance)>.001 or sample[2]!=1 or sample[3]!=5)):
            failures.append([mode,want,sample.tolist()])
    report = dict(cases=len(cases),failures=len(failures),first_failures=failures[:3])
    (output/('baseline.json' if args.baseline else 'candidate.json')).write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(report,indent=2))
    assert not failures, 'A native optical intersection was missed or an invalid one was accepted'


if __name__ == '__main__':
    main()
