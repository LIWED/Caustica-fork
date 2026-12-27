"""Production native-light decode/payload ABI; source light bytes do not add radiance."""
from pathlib import Path
import ctypes,json,subprocess
import numpy as np
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'build/native-lighting-check';OUT.mkdir(parents=True,exist_ok=True)
sdk=Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
subprocess.run([str(sdk/'Bin/slangc.exe'),str(ROOT/'src/test/slang/native_lighting_test.slang'),'-I',str(ROOT/'shaders/world'),'-target','cpp','-o',str(OUT/'test.cpp')],check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(OUT/'test.cpp'),'-o',str(OUT/'test.dll')],check=True)
inputs=[];expected=[]
for sky in range(16):
 for block in range(16):
  for native in (False,True):
   for tag in (0,192,255):
    raw=sky|(block<<4)
    rows=np.zeros((3,4),np.float32);rows[0]=[1/255,0,tag/255,raw/255];rows[1,0]=native
    inputs.append(rows);expected.append((raw if tag==192 else 0,native))
data=np.asarray(inputs,np.float32);output=np.zeros((len(data),3,4),np.float32)
class F4(ctypes.Structure):_fields_=[(n,ctypes.c_float) for n in ['x','y','z','w']]
class Dispatch(ctypes.Structure):_fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):_fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
state=Globals(output.ctypes.data_as(ctypes.POINTER(F4)),len(data)*3,data.ctypes.data_as(ctypes.POINTER(F4)),len(data)*3);d=Dispatch((0,0,0),(len(data),1,1))
fn=ctypes.CDLL(str(OUT/'test.dll')).nativeLightingTests;fn.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)];fn(ctypes.byref(d),None,ctypes.byref(state))
for v,e in zip(output,expected):
 raw,native=e
 assert int(v[0,0])==raw and int(v[0,1])==(raw&15) and int(v[0,2])==(raw>>4),'Native light nibble order'
 assert int(v[0,3])==48,'Payload ABI changed'
 assert v[2,0]==5 and int(v[2,1])==raw and v[2,2]==1,'Native emission/light byte packing'
 assert abs(v[1,3]-(0 if native else .7))<1e-6,'Authored near SSS changed'
report=dict(cases=len(data),scope='Actual production light-byte decode,48-byte payload and native/near SSS controls. The rejected cached block-light radiance term has been removed; no lighting/fps claim.')
(OUT/'results.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print(json.dumps(report),flush=True);print('NATIVE_LIGHTING_PASS')
