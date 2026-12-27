"""Production camera-LOD math + real runtime SPIR-V/ABI, independent NumPy camera oracle.

Does not claim GPU texture, visual, temporal-reconstruction or live-DH acceptance.
"""
import ctypes,json,math,os,re,subprocess
from pathlib import Path
import numpy as np

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'build/distant-terrain-checks';OUT.mkdir(parents=True,exist_ok=True)
SDK=Path(os.environ.get('VULKAN_SDK',r'F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0'))
COMPILER=SDK/'Bin/slangc.exe'
shader=ROOT/'shaders/world/distant_terrain.comp.slang'
common=[str(COMPILER),str(shader),'-target','spirv','-profile','spirv_1_5','-matrix-layout-column-major',
 '-warnings-as-errors','all','-warnings-disable','41012','-reflection-json',str(OUT/'reflection.json'),'-o',str(OUT/'distant.spv')]
subprocess.run(common,check=True)
subprocess.run([str(SDK/'Bin/spirv-val.exe'),'--target-env','vulkan1.2',str(OUT/'distant.spv')],check=True)
reflection=json.loads((OUT/'reflection.json').read_text(encoding='utf-8'))
param=next(v for v in reflection['parameters'] if v['name']=='parameters')
fields=param['type']['elementType']['fields']
actual={v['name']:v['binding']['offset'] for v in fields}
expected={'dhViewProjection':0,'dhInverseViewProjection':64,'currentViewProjection':128,'inverseViewProjection':192,
 'previousViewProjection':256,'cameraDelta':320,'sizes':336,'sampling':352,'fogHaze':368,'fogLayer':384,
 'fogWave0':400,'fogWave1':416,'fogWave2':432,'fogColor':448,'fogOptions':464,'fogCameraOrigin':480,
 'fogExposureOrigin':496,'fogExposureDims':512,'fogExposureAddress':528}
assert actual==expected,(actual,expected)
java=(ROOT/'src/main/java/dev/comfyfluffy/caustica/rt/RtDistantTerrainPipeline.java').read_text(encoding='utf-8')
assert re.search(r'PARAM_BYTES\s*=\s*544\s*;',java)
for offset in [0,64,128,192,256]:assert re.search(r'\.get\('+str(offset)+r', data\)',java)
assert '.putLong(528, world.fogExposureAddr())' in java
assert all(v['binding']['index']==i for i,v in enumerate(reflection['parameters'][:8])), 'image/buffer bindings drifted'

cpp=OUT/'test.cpp';dll=OUT/'test.dll'
subprocess.run([str(COMPILER),str(ROOT/'src/test/slang/distant_terrain_test.slang'),'-I',str(ROOT/'shaders/world'),
 '-target','cpp','-o',str(cpp)],check=True)
subprocess.run([r'D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(cpp),'-o',str(dll)],check=True)

def projection(fov,aspect,near,far):
 f=1/math.tan(fov/2)
 return np.array([[f/aspect,0,0,0],[0,f,0,0],[0,0,near/(far-near),far*near/(far-near)],[0,0,-1,0]],dtype=float)

def project(matrix,point):
 clip=matrix@np.r_[point,1.]
 return clip[:2]/clip[3]*.5+.5,clip[2]/clip[3]

rng=np.random.default_rng(20261029);samples=[];oracles=[]
for i in range(1200):
 fov=rng.uniform(.5,1.9);aspect=rng.choice([854/480,1920/1080,1,9/16,3440/1440])
 near=rng.uniform(.02,.2);far=rng.choice([128,768,4096,65536]);dhNear=rng.uniform(2,64);dhFar=rng.uniform(4096,131072)
 rt=projection(fov,aspect,near,far)
 dh=projection(fov+rng.uniform(-.2,.2),aspect,dhNear,dhFar)
 angle=rng.uniform(-2,2);c,s=np.cos(angle),np.sin(angle)
 view=np.array([[c,0,s,0],[0,1,0,0],[-s,0,c,0],[0,0,0,1.]])
 rt=rt@view;dh=dh@view
 viewPoint=np.array([rng.uniform(-.2,.2),rng.uniform(-.2,.2),-1.])*rng.uniform(128,min(32000,dhFar*.9))
 point=(np.linalg.inv(view)@np.r_[viewPoint,1.])[:3]
 delta=rng.normal(size=3)*(.0 if i%3==0 else .1)
 old=rt.copy()
 factor=[0,.5,1,2][i%4];alpha=[0,1,.35,1][(i//4)%4];protection=1 if i%11==0 else 0
 color=rng.random(3);fogDensity=rng.uniform(0,.02);fogDistance=rng.uniform(0,512)
 data=np.vstack([[*point,1],[*delta,0],[factor,alpha,protection,0],rt,np.linalg.inv(rt),dh,np.linalg.inv(dh),old,
  [rng.choice([854,1920,3440]),rng.choice([480,1080,1440]),0,0],[*color,0],[fogDensity,fogDistance,0,0]])
 assert data.shape==(26,4)
 samples.append(data)
 uv,d=project(dh,point)
 if factor==0:rd=0;rtDistance=0
 else:_,rd=project(rt,point*factor);rtDistance=np.linalg.norm(point)*factor
 visible=(0<d<=1 and alpha>.001 and not protection)
 if rd>0:visible=visible and np.linalg.norm(point)+max(.05,rtDistance*1e-5)<rtDistance
 cuv,_=project(rt,point);puv,_=project(old,point+delta)
 motion=(puv-cuv)*data[23,:2]
 linear=np.where(color<=.04045,color/12.92,((color+.055)/1.055)**2.4)*21/math.pi
 oracles.append((uv,d,point,visible,motion,linear,np.exp(-min(fogDensity*fogDistance,32))))

data=np.asarray(samples,dtype=np.float32);output=np.zeros((len(samples),5,4),dtype=np.float32)
class F4(ctypes.Structure):_fields_=[(n,ctypes.c_float) for n in ['x','y','z','w']]
class Dispatch(ctypes.Structure):_fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):_fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
state=Globals(output.ctypes.data_as(ctypes.POINTER(F4)),len(samples)*5,data.ctypes.data_as(ctypes.POINTER(F4)),len(samples)*26)
entry=ctypes.CDLL(str(dll)).distantTerrainTests
entry.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
dispatch=Dispatch((0,0,0),(len(samples),1,1));entry(ctypes.byref(dispatch),None,ctypes.byref(state))
assert np.isfinite(output).all()
maxPosition=0;maxMotion=0
for i,(result,oracle) in enumerate(zip(output,oracles)):
 uv,depth,point,visible,motion,color,transmittance=oracle
 assert np.max(np.abs(result[0,:2]-uv))<2e-5,(i,'uv',result[0],uv)
 assert abs(result[0,2]-depth)<2e-5,(i,'depth')
 error=np.linalg.norm(result[1,:3]-point)/max(1,np.linalg.norm(point));maxPosition=max(maxPosition,error)
 assert error<.003,(i,'position',error)
 assert bool(result[2,0])==visible,(i,'occlusion',result[2],visible,samples[i][2])
 err=np.max(np.abs(result[2,1:3]-motion));maxMotion=max(maxMotion,float(err))
 assert err<.002,(i,'motion',err)
 if i%3==0:assert np.max(np.abs(result[2,1:3]))==0,(i,'static motion')
 assert np.max(np.abs(result[3,:3]-color))<2e-5,(i,'HDR conversion')
 assert abs(result[4,0]-transmittance)<2e-6,(i,'shared fog')
report={'cases':len(samples),'max_relative_position_error':float(maxPosition),'max_motion_pixel_error':maxMotion,
 'uniform_fields':actual,'uniform_allocation_bytes':544,'runtime_spirv_validation':'passed',
 'scope':'actual production math and fog profile; native textures/rendering/game appearance unverified'}
(OUT/'results.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
print('PASS: '+json.dumps(report))
