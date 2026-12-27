"""Execute production native-surface sampling and payload math; no TLAS or GPU generation fixture."""
from pathlib import Path
import ctypes,json,math,os,subprocess
import numpy as np
ROOT=Path(__file__).resolve().parents[1]; OUT=ROOT/'build/native-surface-checks';OUT.mkdir(exist_ok=True)
SDK=Path(os.environ.get('VULKAN_SDK','F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0'))
if not (SDK/'Bin/slangc.exe').is_file():SDK=Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
subprocess.run([str(SDK/'Bin/slangc.exe'),str(ROOT/'src/test/slang/native_surface_test.slang'),'-I',str(ROOT/'shaders/world'),'-target','cpp','-o',str(OUT/'test.cpp')],check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(OUT/'test.cpp'),'-o',str(OUT/'test.dll')],check=True)
rng=np.random.default_rng(20261108);inputs=[];expected=[]
for i in range(1200):
 fov=rng.uniform(.7,1.8);aspect=rng.choice([1,16/9,9/16,2.4]);near=8.;far=12000.;f=1/math.tan(fov/2)
 m=np.array([[f/aspect,0,0,0],[0,f,0,0],[0,0,near/(far-near),far*near/(far-near)],[0,0,-1,0]],dtype=float);inv=np.linalg.inv(m)
 uv=rng.uniform(.15,.85,2);q=inv@np.r_[uv*2-1,.5,1];rd=q[:3]/q[3];rd/=np.linalg.norm(rd)
 ro=np.array([0.,0.,0.]);z=-float(rng.uniform(64,8000));mode=i%2
 if mode:ro=np.array([.1,.05,-.2]);rd=rd+np.array([.005,0,0]);rd/=np.linalg.norm(rd)
 t=(z-ro[2])/rd[2];clip=m@np.r_[ro+rd*t,1];target=clip[:2]/clip[3]*.5+.5
 material=[0,4,6,12,15][i%5];face=3
 bad=i%12;metaValid=0. if bad==1 else 1.;depth=(m@np.array([0,0,z,1]))[2]/(-z)
 if bad==2:depth=0.
 if bad==3:depth=float('nan')
 if bad==4:face=2
 if bad==5:face=7
 tmin=0.;tmax=10000.
 if bad==6:tmax=t*.8
 current=-1. if bad!=7 else t*.5
 firstPerson=bad==8
 valid=(metaValid>.5 and np.isfinite(depth) and depth>0 and (face==3 or (face==2 and material==12)) and t<=tmax and np.all(target>=0) and np.all(target<1))
 owns=valid and not firstPerson and (current<0 or current+max(.01,t*1e-5)>=t)
 rows=np.zeros((32,4),np.float32);rows[:4]=inv;rows[4:8]=m;rows[8]=[8,8,8,8];rows[9]=[.001,.05,8,float(firstPerson)]
 rows[10]=[*ro,tmin];rows[11]=[*rd,tmax];rows[12]=[*uv,mode,current];rows[13]=[.5,.3,.2,1];rows[14]=[face/255,material/255,metaValid,1];rows[16:]=depth
 inputs.append(rows);expected.append((valid,owns,t,material))
data=np.asarray(inputs,np.float32);output=np.zeros((len(data),6,4),np.float32)
class F4(ctypes.Structure):_fields_=[(n,ctypes.c_float) for n in ['x','y','z','w']]
class Dispatch(ctypes.Structure):_fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):_fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
state=Globals(output.ctypes.data_as(ctypes.POINTER(F4)),len(data)*6,data.ctypes.data_as(ctypes.POINTER(F4)),len(data)*32)
entry=ctypes.CDLL(str(OUT/'test.dll')).nativeSurfaceTests;entry.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
dispatch=Dispatch((0,0,0),(len(data),1,1));entry(ctypes.byref(dispatch),None,ctypes.byref(state))
assert np.isfinite(output).all()
max_error=0.;native_pixels=0
for i,(v,(valid,owns,t,material)) in enumerate(zip(output,expected)):
 assert bool(v[0,0])==valid,(i,'native validity',v[0],valid)
 assert bool(v[0,3])==owns,(i,'ownership',v[0],owns)
 assert int(v[2,3])==160,'NativeSurfaceParams layout drift'
 if valid:
  error=abs(v[0,1]-t)/max(t,1);max_error=max(max_error,float(error));assert error<.003,(i,'plane distance',v[0,1],t)
 if owns:
  native_pixels+=1;assert v[3,1]==(1 if material==12 else 0),(i,'material',v[3])
  assert v[5,0]==12345 and v[5,1]==1,(i,'payload cone/source')
report={'productionCases':len(data),'validShadedReceiversWithoutAnyLodBlas':native_pixels,'maxRelativePlaneError':max_error,'parametersBytes':160,'scope':'production Slang CPU sampling/payload code; synthetic complete native plane and zero TLAS; no real GPU/native MRT or FPS acceptance'}
(OUT/'results.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print('NATIVE_SURFACE_CPU_PASS '+json.dumps(report))
