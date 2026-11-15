"""Exercise plane ownership through the complete production Slang texture dispatch."""
from pathlib import Path
import contextlib,ctypes,io,json,os,runpy,sys
import numpy as np
ROOT=Path(__file__).resolve().parents[1]
os.environ['VULKAN_SDK']=r'F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0'
saved=sys.argv;sys.argv=[str(ROOT/'scripts/test_distant_terrain_runtime.py')]
try:
 with contextlib.redirect_stdout(io.StringIO()):base=runpy.run_path(sys.argv[0],run_name='__main__')
finally:sys.argv=saved
fn=ctypes.CDLL(str(base['OUT']/'runtime.dll')).runDistantTerrainInterfaceCpu
ptr=ctypes.POINTER(ctypes.c_float);fn.argtypes=[ptr]*8+[ctypes.c_int]*6;fn.restype=ctypes.c_int
reports=[]
for w,h,rw,rh,dw,dh in [(17,11,9,6,13,9),(40,22,23,13,40,22),(21,35,21,35,19,31)]:
 rt=base['projection'](.05,10000,w/h);native=base['projection'](7.5,9216,w/h);inverse=np.linalg.inv(native)
 for name,axis,plane,point_plane,flip in [('horizontal_front',1,-10,-5,False),('horizontal_same',1,-10,-10,False),('horizontal_behind',1,-10,-20,False),('horizontal_flip',1,-10,-5,True),('vertical_front',0,-10,-5,False),('vertical_same',0,-10,-10,False),('front_facing_front',2,-100,-50,False)]:
  uniform=np.zeros(136,dtype=np.float32)
  for off,m in zip([0,16,32,48,64],[native,inverse,rt,np.linalg.inv(rt),rt]):uniform[off:off+16]=m.T.reshape(-1)
  uniform[84:88]=[w,h,rw,rh];uniform[88:92]=[0,0,21/np.pi,1.5]
  hdr=np.full((h,w,4),.2,dtype=np.float32);hdr[:,:,3]=1;out=np.zeros_like(hdr)
  depth=np.full((rh,rw),base['project'](rt,[0,0,-200])[1],np.float32);motion=np.zeros((rh,rw,2),np.float32)
  protection=np.zeros((rh,rw,4),np.float32);protection[:,:,axis]=-1 if flip else 1;protection[:,:,3]=-plane if flip else plane
  colors=np.full((dh,dw,4),[.5,.25,.75,1],np.float32);z=np.zeros((dh,dw),np.float32)
  valid=np.zeros((dh,dw),bool)
  for y in range(dh):
   for x in range(dw):
    q=inverse@np.array([(x+.5)/dw*2-1,(y+.5)/dh*2-1,.01,1]);ray=q[:3]/q[3]
    if abs(ray[axis])<1e-12:continue
    t=point_plane/ray[axis]
    if t<=0:continue
    point=ray*t;z[y,x]=base['project'](native,point)[1];valid[y,x]=0<z[y,x]<=1
  errors=fn(*(a.ctypes.data_as(ptr) for a in [uniform,out,hdr,depth,motion,protection,colors,z]),w,h,rw,rh,dw,dh)
  assert errors==0,(name,'texture OOB',errors)
  expected=hdr[:,:,:3].copy();accepted=0
  for y in range(h):
   for x in range(w):
    sx=min(int((x+.5)/w*dw),dw-1);sy=min(int((y+.5)/h*dh),dh-1)
    # Corresponding plane sides, independent of adjacent source and guide rays.
    if valid[sy,sx] and point_plane>plane+.05:
     expected[y,x]=base['linear'](colors[sy,sx,:3]);accepted+=1
  error=float(np.max(np.abs(out[:,:,:3]-expected)))
  assert error<3e-5,(name,'full-compute color',error)
  assert np.max(np.abs(motion))==0,(name,'static motion')
  reports.append(dict(case=name,display=[w,h],render=[rw,rh],source=[dw,dh],nativeAccepted=accepted,textureOob=errors,maxColorError=error))
OUT=ROOT/'build/dh-interface-runtime-checks';OUT.mkdir(exist_ok=True)
(OUT/'results.json').write_text(json.dumps(dict(cases=reports,scope='Complete production Slang CPU texture integration over synthetic planes; real in-game acceptance remains required'),indent=2),encoding='utf-8')
print('INTERFACE_RUNTIME_PASS cases='+str(len(reports)))
