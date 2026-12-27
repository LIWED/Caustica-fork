"""Production probe gating and quantized contribution accumulation, without a client or GPU."""
from pathlib import Path
import ctypes,json,subprocess
import numpy as np
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'build/lighting-probe-check';OUT.mkdir(parents=True,exist_ok=True)
sdk=Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
subprocess.run([str(sdk/'Bin/slangc.exe'),str(ROOT/'src/test/slang/lighting_probe_test.slang'),'-I',str(ROOT/'shaders/world'),'-target','cpp','-o',str(OUT/'test.cpp')],check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(OUT/'test.cpp'),'-o',str(OUT/'test.dll')],check=True)
rng=np.random.default_rng(20261110);data=[];expected=[]
for i in range(2048):
 size=rng.integers(1,3000,2);pixel=rng.integers(0,size);flag=16384 if i%3 else 0;unsplit=i%4!=0;spp=int(rng.integers(1,17))
 initial=rng.uniform(0,2,3)*10**rng.uniform(-5,3);color=rng.uniform(0,2,3)*10**rng.uniform(-5,3)
 rows=np.zeros((4,4),np.float32);rows[0]=[*pixel,*size];rows[1]=[flag,unsplit,spp,0];rows[2,:3]=color;rows[3,:3]=initial;data.append(rows)
 region=np.minimum(size,[192,128]);origin=(size-region)//2
 expected.append((bool(flag and unsplit and np.all(pixel>=origin) and np.all(pixel<origin+region)),color/spp))
data=np.asarray(data,np.float32);output=np.zeros((len(data),2,4),np.float32)
class F4(ctypes.Structure):_fields_=[(n,ctypes.c_float) for n in ['x','y','z','w']]
class Dispatch(ctypes.Structure):_fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):_fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
state=Globals(output.ctypes.data_as(ctypes.POINTER(F4)),len(data)*2,data.ctypes.data_as(ctypes.POINTER(F4)),len(data)*4)
entry=ctypes.CDLL(str(OUT/'test.dll')).lightingProbeTests;entry.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
entry(ctypes.byref(Dispatch((0,0,0),(len(data),1,1))),None,ctypes.byref(state));assert np.isfinite(output).all()
max_error=0
for v,(enabled,increment) in zip(output,expected):
 assert bool(v[0,3])==enabled
 assert v[1,3]==16384
 target=v[1,:3]+increment;error=float(np.max(np.abs(v[0,:3]-target))/max(np.max(target),1e-9));max_error=max(max_error,error)
 assert error<.003
report=dict(cases=len(data),maxRelativeAccumulationError=max_error,scope='Actual Slang probe-region/no-split gate and RGB9E5 contribution arithmetic; Vulkan barriers and live queue ownership still require runtime validation')
(OUT/'results.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print('LIGHTING_PROBE_CPU_PASS '+json.dumps(report))
