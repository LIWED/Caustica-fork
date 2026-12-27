"""Production screen-water boundary query; transport is a labeled Beer-Lambert reference oracle."""
from pathlib import Path
import ctypes,json,subprocess,math
import numpy as np
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'build/native-water-exit-check';OUT.mkdir(parents=True,exist_ok=True)
sdk=Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
subprocess.run([str(sdk/'Bin/slangc.exe'),str(ROOT/'src/test/slang/native_water_exit_test.slang'),'-I',str(ROOT/'shaders/world'),'-target','cpp','-o',str(OUT/'test.cpp')],check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(OUT/'test.cpp'),'-o',str(OUT/'test.dll')],check=True)
f=1/math.tan(.6);proj=np.array([[f,0,0,0],[0,f,0,0],[0,0,8/(12000-8),12000*8/(12000-8)],[0,0,-1,0]],float)
view=np.eye(4);view[:3,:3]=[[1,0,0],[0,0,-1],[0,1,0]];m=proj@view;inv=np.linalg.inv(m)
depth=lambda y:((m@np.array([0,y,0,1]))[2]/(m@np.array([0,y,0,1]))[3])
rng=np.random.default_rng(20261109);inputs=[];expected=[]
for mode in range(9):
 for i in range(32):
    ro=np.array([rng.uniform(-5,5),-65.,rng.uniform(-5,5)]);rd=np.array([rng.uniform(-.2,.2),1.,rng.uniform(-.2,.2)]);rd/=np.linalg.norm(rd)
    if mode in [6,8]:ro[1]=-30
    if mode==8:rd[1]=-rd[1]
    if mode==7:ro[0]=10000
    limit=10. if mode==5 else 200.;current=5. if mode==3 else -1.
    valid=mode in [0,3,8];exit_ok=mode==0;t=(-40-ro[1])/rd[1]
    rows=np.zeros((16,4),np.float32);rows[:4]=inv;rows[4:8]=m;rows[8]=[8,8,8,8];rows[9]=[.001,.05,12000,0];rows[10]=[*ro,.001];rows[11]=[*rd,limit];rows[12]=[.5,.5,0,current]
    rows[13]=[1/255,0 if mode==2 else 12/255,0 if mode==1 else 1,1];rows[14]=[depth(-40),depth(-65),mode==4,0]
    inputs.append(rows);expected.append((valid,exit_ok,t,mode))
data=np.asarray(inputs,np.float32);output=np.zeros((len(data),2,4),np.float32)
class F4(ctypes.Structure):_fields_=[(n,ctypes.c_float) for n in ['x','y','z','w']]
class Dispatch(ctypes.Structure):_fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):_fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
state=Globals(output.ctypes.data_as(ctypes.POINTER(F4)),len(data)*2,data.ctypes.data_as(ctypes.POINTER(F4)),len(data)*16);d=Dispatch((0,0,0),(len(data),1,1))
fn=ctypes.CDLL(str(OUT/'test.dll')).nativeWaterExitTests;fn.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)];fn(ctypes.byref(d),None,ctypes.byref(state))
fail=[]
for i,(v,e) in enumerate(zip(output,expected)):
 valid,exits,t,mode=e
 if bool(v[0,0])!=valid or bool(v[0,2])!=exits:fail.append(dict(case=i,mode=mode,expectedBoundary=valid,actualBoundary=bool(v[0,0]),expectedExit=exits,actualExit=bool(v[0,2])))
 if valid and v[0,0]:assert abs(v[0,1]-t)<.003
 if exits and v[0,2]:assert np.allclose(v[1,:3],np.exp(-np.array([.25,.06,.02])*t),rtol=.002,atol=1e-6)
assert np.isfinite(output).all()
report=dict(cases=len(data),failures=len(fail),examples=fail[:6],oracle='Production native boundary query, range/near/occlusion controls, with derived Beer-Lambert transport; no GPU/image claim')
(OUT/'results.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print(json.dumps(report),flush=True);assert not fail,'A represented water exit is unavailable to water-medium continuations';print('NATIVE_WATER_EXIT_PASS')
