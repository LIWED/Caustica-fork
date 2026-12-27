"""Inspect actual MRT metadata and replay production late-merge ownership (derived constant colors)."""
from pathlib import Path
import ctypes,json,os,subprocess,sys,hashlib
import numpy as np
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'build/native-surface-probe-analysis';OUT.mkdir(exist_ok=True)
p=Path(sys.argv[1]);meta=json.loads(p.read_text(encoding='utf-8-sig'));raw=p.with_suffix('.bin').read_bytes();params=p.with_suffix('.params.bin').read_bytes()
assert meta['packetVersion'] in (1,2,3) and meta['byteOrder']=='LITTLE_ENDIAN' and '32' in meta['nativeDepthFormat']
assert len(raw)==meta['bytes'] and len(params)==544
w,h=meta['source'];rw,rh=meta['render'];a,b,c,d=meta['offsets'];assert a==0 and b==w*h*4 and c==b*2 and d==c+rw*rh*4 and d+rw*rh*16==meta.get('baseBytes',len(raw))
packets=np.frombuffer(raw,np.uint8,count=w*h*4,offset=a).reshape(h,w,4)
nativeDepth=np.frombuffer(raw,'<f4',count=w*h,offset=b).reshape(h,w)
guide=np.frombuffer(raw,'<f4',count=rw*rh,offset=c).reshape(rh,rw)
protection=np.frombuffer(raw,'<f4',count=rw*rh*4,offset=d).reshape(rh,rw,4)
valid=np.isfinite(nativeDepth)&(nativeDepth>0)&(nativeDepth<=1)
trusted=(packets[:,:,2]>=128)&(packets[:,:,0]<6)&(packets[:,:,1]<16)&(packets[:,:,1]!=14)
sdk=Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
cpp=OUT/'runtime.cpp';dll=OUT/'runtime.dll'
subprocess.run([str(sdk/'Bin/slangc.exe'),str(ROOT/'shaders/world/distant_terrain.comp.slang'),'-I',str(ROOT/'shaders/world'),'-target','cpp','-matrix-layout-column-major','-o',str(cpp)],check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-fno-strict-aliasing','-shared','-static-libgcc','-static-libstdc++',str(ROOT/'src/test/cpp/distant_terrain_cpu.cpp'),'-I',str(OUT),'-o',str(dll)],check=True)
fn=ctypes.CDLL(str(dll)).runDistantTerrainSurfaceCpu;ptr=ctypes.POINTER(ctypes.c_float);fn.argtypes=[ptr]*9+[ctypes.c_int]*6;fn.restype=ctypes.c_int
uniform=np.frombuffer(params,'<f4').copy();dw,dh=map(lambda v:int(round(v)),uniform[84:86]);assert list(map(int,uniform[86:88]))==[rw,rh]
# Only analysis copies change: RGB constants expose the ownership branch; fog/its live BDA are disabled.
uniform[90]=1;uniform[118]=0;uniform.view('<u8')[66]=0
def replay(z,protect):
 out=np.zeros((dh,dw,4),np.float32);hdr=np.zeros_like(out);hdr[:,:,3]=1;motion=np.zeros((rh,rw,2),np.float32)
 color=np.ones((h,w,4),np.float32);depth=z.copy();prot=protect.copy();nd=nativeDepth.copy()
 arrays=[uniform,out,hdr,depth,motion,prot,color,nd,packets.astype(np.float32)/255]
 errors=fn(*(v.ctypes.data_as(ptr) for v in arrays),dw,dh,rw,rh,w,h);assert errors==0
 return out[:,:,0]>.5
eligible=replay(np.zeros_like(guide),np.zeros_like(protection));fallback=replay(guide,protection)
assert np.all(~fallback|eligible),'Production fallback not within projection-eligible source'
result={'capture':str(p),'sequence':meta['sequence'],'inputSha256':hashlib.sha256(raw).hexdigest(),
 'inputScope':meta.get('scope','unknown'),
 'nativeSurfaceEnabled':meta['nativeSurfaceEnabled'],'sourceSize':[w,h],'renderSize':[rw,rh],
 'nativeValidDepthPixels':int(valid.sum()),'nativeTrustedSurfacePixels':int((valid&trusted).sum()),
 'nativeDepthWithUntrustedMetadata':int((valid&~trusted).sum()),'projectionEligibleDisplayPixels':int(eligible.sum()),
 'lateLitNativeColorFallbackPixels':int(fallback.sum()),'eligibleWithoutLateLitColorFallback':int((eligible&~fallback).sum()),
 'scope':'Input packet depth/metadata and pre-merge RT guides; production compositor with derived constant RGB, alpha1 and fog disabled to isolate ownership. Includes legitimate near foreground; not a native-only visibility fraction, RGB/FPS result, or proof across other frames. Input provenance is recorded separately.'}
(OUT/(p.stem+'-analysis.json')).write_text(json.dumps(result,indent=2),encoding='utf-8');print(json.dumps(result,indent=2))
