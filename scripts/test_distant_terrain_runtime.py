"""Execute the complete production LOD compute shader using real Slang CPU texture interfaces."""
import argparse,ctypes,json,math,os,subprocess
from pathlib import Path
import numpy as np
ROOT=Path(__file__).resolve().parents[1]
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--mutation',choices=['double-alpha','ignore-protection'])
args=parser.parse_args()
OUT=ROOT/'build'/('distant-terrain-runtime'+('-'+args.mutation if args.mutation else ''));OUT.mkdir(parents=True,exist_ok=True)
SDK=Path(os.environ.get('VULKAN_SDK',r'F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0'))
source=ROOT/'shaders/world/distant_terrain.comp.slang'
if args.mutation:
 text=source.read_text(encoding='utf-8');mathText=(ROOT/'shaders/world/distant_terrain_math.slang').read_text(encoding='utf-8')
 if args.mutation=='double-alpha':
  assert 'current.rgb = radiance;' in text;text=text.replace('current.rgb = radiance;','current.rgb = radiance * saturate(color.a);')
 else:
  assert 'protectedSurface > 0.5' in mathText;mathText=mathText.replace('protectedSurface > 0.5','protectedSurface > 2.0')
 source=OUT/'distant_terrain.comp.slang';source.write_text(text,encoding='utf-8')
 (OUT/'distant_terrain_math.slang').write_text(mathText,encoding='utf-8')
subprocess.run([str(SDK/'Bin/slangc.exe'),str(source),'-I',str(ROOT/'shaders/world'),'-target','cpp',
 '-matrix-layout-column-major','-o',str(OUT/'runtime.cpp')],check=True)
subprocess.run([r'D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-fno-strict-aliasing','-shared','-static-libgcc','-static-libstdc++',
 str(ROOT/'src/test/cpp/distant_terrain_cpu.cpp'),'-I',str(OUT),'-o',str(OUT/'runtime.dll')],check=True)
fn=ctypes.CDLL(str(OUT/'runtime.dll')).runDistantTerrainCpu
ptr=ctypes.POINTER(ctypes.c_float)
fn.argtypes=[ptr]*8+[ctypes.c_int]*6;fn.restype=ctypes.c_int

def projection(near,far,aspect):
 f=1/math.tan(.6)
 return np.array([[f/aspect,0,0,0],[0,f,0,0],[0,0,near/(far-near),far*near/(far-near)],[0,0,-1,0]],dtype=float)

def project(m,p):
 c=m@np.r_[p,1.];return c[:2]/c[3]*.5+.5,c[2]/c[3]

def linear(c):return np.where(c<=.04045,c/12.92,((c+.055)/1.055)**2.4)*21/math.pi

reports=[]
for width,height,rw,rh,dw,dh in [(17,11,9,6,13,9),(40,22,23,13,40,22),(21,35,21,35,19,31)]:
 rt=projection(.05,768,width/height);far=projection(16,8192,width/height)
 farDepth=project(far,[0,0,-1000])[1]
 for scenario in ['sky','near_depth','first_interface','resolved_alpha','camera_motion','fog','empty_source','white_hdr','invalid_source']:
  uniform=np.zeros(136,dtype=np.float32)
  for offset,m in zip([0,16,32,48,64],[far,np.linalg.inv(far),rt,np.linalg.inv(rt),rt]):uniform[offset:offset+16]=m.T.reshape(-1)
  uniform[84:88]=[width,height,rw,rh]
  uniform[88:92]=[0,0,21/math.pi,1.5]
  hdr=np.full((height,width,4),.2,dtype=np.float32);hdr[:,:,3]=1
  output=np.zeros_like(hdr)
  depth=np.zeros((rh,rw),dtype=np.float32);motion=np.zeros((rh,rw,2),dtype=np.float32)
  protect=np.zeros((rh,rw),dtype=np.float32)
  color=np.full((dh,dw,4),[.5,.25,.75,1],dtype=np.float32)
  distantDepth=np.full((dh,dw),farDepth,dtype=np.float32)
  if scenario=='near_depth':depth[:]=project(rt,[0,0,-10])[1]
  if scenario=='first_interface':protect[:,rw//3:rw*2//3+1]=1
  if scenario=='resolved_alpha':color[:,:,3]=.25
  if scenario=='camera_motion':uniform[80:84]=[1,0,0,0]
  if scenario=='fog':
   uniform[92:96]=[.004,0,0,512]
   uniform[112:116]=[.4,.5,.6,0]
   uniform[116:120]=[0,.55,1,0]
  if scenario=='empty_source':color[:,:,3]=0
  if scenario=='white_hdr':color[:,:,:3]=1
  if scenario=='invalid_source':distantDepth[:]=np.nan
  arrays=[uniform,output,hdr,depth,motion,protect,color,distantDepth]
  errors=fn(*(v.ctypes.data_as(ptr) for v in arrays),width,height,rw,rh,dw,dh)
  assert errors==0,(scenario,'OOB',errors)
  assert np.isfinite(output).all() and np.isfinite(depth).all() and np.isfinite(motion).all(),scenario
  expected=np.broadcast_to(linear(color[0,0,:3].astype(float)),output[:,:,:3].shape).copy()
  if scenario=='fog':expected=expected*np.exp(-.004*512)+np.array([.4,.5,.6])*(1-np.exp(-.004*512))*.55
  if scenario in ['near_depth','empty_source','invalid_source']:expected=hdr[:,:,:3]
  if scenario=='first_interface':
   x=np.clip(np.floor((np.arange(width)+.5)/width*rw).astype(int),0,rw-1)
   mask=protect[0,x]>.5;expected[:,mask]=hdr[:,mask,:3]
  error=np.max(np.abs(output[:,:,:3]-expected))
  assert error<3e-5,(scenario,width,height,'color',error,output[0],expected[0])
  if scenario!='camera_motion':assert np.max(np.abs(motion))==0,(scenario,'static motion')
  else:
   assert np.max(np.abs(motion[:,:,0]))>0 and np.max(np.abs(motion[:,:,1]))<1e-6,'moving-camera guide'
  if scenario=='white_hdr':assert output[:,:,:3].min()>1,'HDR radiance was clipped'
  if scenario not in ['near_depth']:assert depth.max()==0,'beyond-native-far guide must remain normalized'
  reports.append({'scenario':scenario,'display':[width,height],'render':[rw,rh],'source':[dw,dh],
   'max_color_error':float(error),'out_of_bounds':errors})
summary={'production_compute_cases':len(reports),'cases':reports,
 'scope':'full actual Slang CPU texture dispatch; no native Vulkan or in-game acceptance'}
(OUT/'results.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')
print('PASS: {} full production compute cases; zero texture OOB; max color error {}'.format(len(reports),max(v['max_color_error'] for v in reports)))
