"""Execute production native camera/continuation samplers against near-section ownership."""
from pathlib import Path
import ctypes,json,math,subprocess
import numpy as np
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'build/native-near-checks';OUT.mkdir(parents=True,exist_ok=True)
sdk=Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
subprocess.run([str(sdk/'Bin/slangc.exe'),str(ROOT/'src/test/slang/native_near_test.slang'),'-I',str(ROOT/'shaders/world'),'-target','cpp','-o',str(OUT/'test.cpp')],check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(OUT/'test.cpp'),'-o',str(OUT/'test.dll')],check=True)
normals=np.array([[0,-1,0],[0,1,0],[0,0,-1],[0,0,1],[-1,0,0],[1,0,0]],float)
inputs=[];expected=[]
for face,n in enumerate(normals):
    forward=-n;up=np.array([0.,0.,1.]) if abs(n[1])>.9 else np.array([0.,1.,0.])
    right=np.cross(forward,up);right/=np.linalg.norm(right);vup=np.cross(right,forward)
    view=np.eye(4);view[:3,:3]=[right,vup,-forward]
    f=1/math.tan(.6);projection=np.array([[f/1.3,0,0,0],[0,f,0,0],[0,0,8/(12000-8),12000*8/(12000-8)],[0,0,-1,0]],float)
    m=projection@view;inverse=np.linalg.inv(m)
    for material in [0,4,6,12,15]:
      for mode in range(10):
       for jitter in [-.4,-.12,.12,.4]:
        for continuation in [False,True]:
          uv=np.array([.5+jitter/8,.5-jitter/8]);q=inverse@np.r_[uv*2-1,.1,1];rd=q[:3]/q[3];rd/=np.linalg.norm(rd)
          ro=rd*.05;distance=16. if mode in [8,9] else 100.
          t=np.dot(n,-n*distance-ro)/np.dot(n,rd);point=ro+rd*t
          offset=np.array([1056.5,-320.75,1519.]) if mode%2 else np.zeros(3)
          inward=point+offset-n*.02;cell=np.array([4,1,3]) if mode in [5,6] else np.array([1,0,1])
          origin=np.floor(inward/16)*16-cell*16;dims=np.array([5,2,4]);index=int(cell[0]+cell[2]*5+cell[1]*20)
          words=np.zeros(2,np.uint32);present=mode!=0;word_count=1 if mode==6 else 2
          if mode not in [3,4,7]:words[index//32]=np.uint32(1<<(index%32))
          if mode==2:words[:]=0;other=index+20;words[other//32]=np.uint32(1<<(other%32))
          if mode==4:word_count=0
          if mode==7:origin=point+offset+64
          if mode==9:origin=np.floor((point+offset+n*.02)/16)*16;dims=np.array([1,1,1]);words[:]=0;words[0]=1
          actual_cell=np.floor((inward-origin)/16).astype(int)
          inside=bool(np.all(actual_cell>=0) and np.all(actual_cell<dims))
          actual_index=int(actual_cell[0]+actual_cell[2]*dims[0]+actual_cell[1]*dims[0]*dims[2]) if inside else -1
          covered=present and inside and actual_index//32<word_count and bool(int(words[actual_index//32])&(1<<(actual_index%32)))
          rows=np.zeros((40,4),np.float32);rows[:4]=inverse;rows[4:8]=m;rows[8]=[8,8,8,8];rows[9]=[.001,.05,12000,0]
          rows[10]=[*ro,0];rows[11]=[*rd,12000];rows[12]=[*uv,float(continuation),t+.4 if mode!=8 else -1]
          rows[13]=[.7,.5,.2,1];rows[14]=[face/255,material/255,1,1]
          clip=m@np.r_[point,1];rows[15,0]=clip[2]/clip[3]
          rows[32,:3]=origin;rows[33]=[*dims,word_count];rows[34,:2]=words.astype(np.float32);rows[35]=[*offset,float(present)];rows[36,0]=1 if material==12 else 0
          inputs.append(rows);expected.append((not covered,material,mode,face,continuation,rows[12,3]))
data=np.asarray(inputs,np.float32);output=np.zeros((len(data),3,4),np.float32)
class F4(ctypes.Structure):_fields_=[(n,ctypes.c_float) for n in ['x','y','z','w']]
class Dispatch(ctypes.Structure):_fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):_fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
state=Globals(output.ctypes.data_as(ctypes.POINTER(F4)),len(data)*3,data.ctypes.data_as(ctypes.POINTER(F4)),len(data)*40)
fn=ctypes.CDLL(str(OUT/'test.dll')).nativeNearTests;fn.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
dispatch=Dispatch((0,0,0),(len(data),1,1));fn(ctypes.byref(dispatch),None,ctypes.byref(state))
failures=[]
for i,(v,e) in enumerate(zip(output,expected)):
    valid,material,mode,face,continuation,previous=e
    if bool(v[0,0])!=valid:failures.append(dict(case=i,mode=mode,face=face,continuation=continuation,expectedNative=valid,actualNative=bool(v[0,0])))
    if not valid and (v[0,2]!=17 or v[0,3]!=0 or abs(v[2,0]-previous)>.001):
        failures.append(dict(case=i,nearPayloadOverwritten=True,emission=float(v[0,2])))
assert np.isfinite(output).all()
report=dict(productionCases=len(data),coveredCases=sum(not x[0] for x in expected),failures=len(failures),examples=failures[:8],
            scope='Production Slang camera/opaque-continuation sampler plus near coverage index and payload merge; synthetic bitsets, jittered partial near surfaces and emission controls; GPU acceptance required')
(OUT/'results.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print(json.dumps(report),flush=True)
assert not failures,'Native coarse surface displaced near-owned geometry/material/emission'
print('NATIVE_NEAR_PASS')
