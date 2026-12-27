"""Production albedo decode: water's raw biome tint must match the near water contract."""
from pathlib import Path
import ctypes,json,subprocess
import numpy as np
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'build/water-color-check';OUT.mkdir(parents=True,exist_ok=True)
sdk=Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
subprocess.run([str(sdk/'Bin/slangc.exe'),str(ROOT/'src/test/slang/water_color_contract_test.slang'),'-I',str(ROOT/'shaders/world'),'-target','cpp','-o',str(OUT/'test.cpp')],check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(OUT/'test.cpp'),'-o',str(OUT/'test.dll')],check=True)
colors=[[63/255,118/255,228/255],[.2,.4,.6],[.05,.1,.2],[0,0,0],[1,1,1],[.9,.3,.1]]
data=np.array([[*c,m] for m in [0,4,6,12,15] for c in colors],np.float32);output=np.zeros_like(data)
class F4(ctypes.Structure):_fields_=[(n,ctypes.c_float) for n in ['x','y','z','w']]
class Dispatch(ctypes.Structure):_fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):_fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
state=Globals(output.ctypes.data_as(ctypes.POINTER(F4)),len(data),data.ctypes.data_as(ctypes.POINTER(F4)),len(data));dispatch=Dispatch((0,0,0),(len(data),1,1))
fn=ctypes.CDLL(str(OUT/'test.dll')).waterColorContract;fn.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)];fn(ctypes.byref(dispatch),None,ctypes.byref(state))
expected=np.where(data[:,:3]<=.04045,data[:,:3]/12.92,((data[:,:3]+.055)/1.055)**2.4);water=data[:,3]==12;expected[water]=data[water,:3]
error=np.max(np.abs(output[:,:3]-expected),axis=1)
report=dict(cases=len(data),waterCases=int(water.sum()),maxWaterTintError=float(error[water].max()),maxOpaqueError=float(error[~water].max()),failures=int((error>1e-5).sum()),scope='Production surface decode with synthetic source biome colors; no GPU or water-clarity acceptance')
(OUT/'results.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print(json.dumps(report),flush=True)
assert np.all(error<1e-5),'Water biome tint is being gamma-decoded as an opaque texture'
print('WATER_COLOR_PASS')
