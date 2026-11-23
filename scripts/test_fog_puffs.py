"""Production point-density references for independent, irregular fog integrals.

The nonlinear field uses bounded quadrature: its declared absolute transmittance
error budget is 0.003. Smooth analytic/off paths retain their strict optical-depth
checks. --legacy must fail the independence contract.
"""
import argparse
import ctypes
import json
import math
import os
from pathlib import Path
import random
import shutil
import subprocess
import numpy as np

ROOT=Path(__file__).resolve().parent.parent
parser=argparse.ArgumentParser(description=__doc__)
modes=parser.add_mutually_exclusive_group()
modes.add_argument('--legacy',action='store_true')
modes.add_argument('--two-point',action='store_true')
args=parser.parse_args()
suffix='-legacy' if args.legacy else '-two-point' if args.two_point else ''
OUT=ROOT/'build'/('fog-puffs'+suffix)
OUT.mkdir(parents=True,exist_ok=True)
SDK=Path(os.environ['VULKAN_SDK'])
modules=OUT/'modules';modules.mkdir(exist_ok=True)
for name in ['air_density.slang','air_field.slang']:
    if args.legacy:
        data=subprocess.check_output(['git','show','f65115c:shaders/world/'+name],cwd=str(ROOT))
        (modules/name).write_bytes(data)
    else:shutil.copy2(ROOT/'shaders/world'/name,modules/name)
cpp=OUT/'test.cpp';dll=OUT/'test.dll'
command=[str(SDK/'Bin/slangc.exe'),str(ROOT/'src/test/slang/fog_puff_test.slang'),
         '-I',str(modules),'-I',str(ROOT/'shaders/world'),'-target','cpp','-o',str(cpp)]
if args.legacy:command.append('-DLEGACY_PUFF=1')
subprocess.run(command,check=True)
subprocess.run([r'D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared',
                '-static-libgcc','-static-libstdc++',str(cpp),'-o',str(dll)],check=True)

class Float4(ctypes.Structure):
    _fields_=[(n,ctypes.c_float) for n in ('x','y','z','w')]
class Dispatch(ctypes.Structure):
    _fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):
    _fields_=[('results',ctypes.POINTER(Float4)),('result_count',ctypes.c_size_t),
              ('cases',ctypes.POINTER(Float4)),('case_count',ctypes.c_size_t),
              ('point_results',ctypes.POINTER(Float4)),('point_result_count',ctypes.c_size_t),
              ('point_queries',ctypes.POINTER(Float4)),('point_query_count',ctypes.c_size_t)]

samples=[]
def case(origin,direction,distance,low=.002,amount=.61,exposure=15,phase=0.0):
    k=1/64
    w0=(.819*k,.155*k,.553*k,phase+.4)
    w1=(-.571*k,.117*k,.812*k,phase+2.1)
    samples.append([(*origin,distance),(*direction,0),(.002,.004,64,0),
                    (low,.0625,64,.012),w0,w1,(amount,exposure,float(args.two_point),0)])

case((0,64,0),(1,0,0),24,low=0)
case((0,64,0),(1,0,0),24,low=0,phase=math.pi)
for y in [48,56,64,72,80]:
    for dy in [-1,0,1,1e-8]:
        for mask in [0,7,15]:
            case((-20,y,0),(math.sqrt(max(0,1-dy*dy)),dy,0),64,exposure=mask)
rng=random.Random(281028)
for _ in range(192):
    rd=np.array([rng.uniform(-1,1) for _ in range(3)]);rd/=np.linalg.norm(rd)
    case((rng.uniform(-36,36),rng.uniform(48,84),rng.uniform(-36,36)),rd,rng.uniform(.01,128),
         low=rng.choice([0,.002]),amount=rng.choice([0,.61,1,2]),
         exposure=rng.choice([0,7,15]),phase=rng.random()*6)
grid_start=len(samples)
for x in range(32):
    for z in range(32):case((x*16,64,z*16),(1,0,0),0,low=0)

inputs=(Float4*(len(samples)*7))(*(Float4(*v) for s in samples for v in s))
outputs=(Float4*(len(samples)*4))()
library=ctypes.CDLL(str(dll))
state=Globals(outputs,len(outputs),inputs,len(inputs),None,0,None,0)
def run(name,count):
    entry=getattr(library,name)
    entry.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
    dispatch=Dispatch((0,0,0),(count,1,1));entry(ctypes.byref(dispatch),None,ctypes.byref(state))
run('fogPuffTests',len(samples))
patches=np.array([outputs[i*4+2].y for i in range(grid_start,len(samples))])
upper=np.array([outputs[i*4+2].z for i in range(grid_start,len(samples))])
assert patches.max()>.003,'flowing fog disappears when the smooth low layer is disabled'
assert patches.std()>.001 and np.percentile(patches,10)<patches.max()*.03,'patches remain a uniform blanket'
assert upper.max()<patches.max()*.05,'flowing patches use the same broad height profile as smooth fog'

def vectors(i):
    return np.array([[getattr(v,n) for n in ('x','y','z','w')] for v in inputs[i*7:i*7+7]])
def smooth_density(c,t):
    ro,rd,haze,layer,*_=c;p=ro[:3,None]+rd[:3,None]*np.asarray(t)
    return haze[0]*np.exp(np.clip(-haze[1]*(p[1]-haze[2]),-12,12))+layer[0]*np.exp(-layer[1]*abs(p[1]-layer[2]))

# Independent composite Gauss quadrature: production POINT evaluation supplies
# density, not its optical-depth implementation or a Python noise/hash mirror.
nodes,weights=np.polynomial.legendre.leggauss(8)
queries=[];segments=[]
for i in range(grid_start):
    c=vectors(i);ro,rd,*_=c;d=ro[3]
    if d<=0:continue
    cuts={0.,d}
    if abs(rd[1])>1e-12:
        t=(64-ro[1])/rd[1]
        if 0<t<d:cuts.add(t)
    for j,(lo,hi) in enumerate([(-32,32),(48,96),(-32,32)]):
        if abs(rd[j])>1e-12:
            for edge in [lo,hi]:
                t=(edge-ro[j])/rd[j]
                if 0<t<d:cuts.add(t)
    cuts=sorted(cuts)
    for a,b in zip(cuts,cuts[1:]):
        bins=max(1,int(math.ceil((b-a)/.5)));width=(b-a)/bins
        times=(a+(np.arange(bins)[:,None]+.5)*width+nodes[None,:]*width*.5).ravel()
        ws=np.tile(weights*width*.5,bins)
        start=len(queries);queries.extend((i,float(t),0,0) for t in times)
        p=ro[:3]+rd[:3]*((a+b)*.5)
        mask=c[-1,1]/15 if -32<=p[0]<32 and 48<=p[1]<96 and -32<=p[2]<32 else 1
        segments.append((i,start,len(queries),ws,mask,float(np.dot(ws,smooth_density(c,times)))))
point_queries=(Float4*len(queries))(*(Float4(*q) for q in queries))
point_results=(Float4*len(queries))()
state.point_queries=point_queries;state.point_query_count=len(queries)
state.point_results=point_results;state.point_result_count=len(queries)
run('fogPuffPointSamples',len(queries))
point_values=np.ctypeslib.as_array(point_results)['x'].astype(np.float64)
reference=np.zeros((len(samples),3))
for i,a,b,ws,mask,smooth in segments:
    integral=float(np.dot(ws,point_values[a:b]));reference[i]+=(integral,integral*mask,smooth)
reference=np.minimum(reference,32)
max_error=0.;max_tau_error=0.
def t_error(a,b):return abs(math.exp(-a)-math.exp(-b))
for i in range(len(samples)):
    c=vectors(i);a,b,puff,rebase=outputs[i*4:i*4+4]
    errors=[t_error(a.x,reference[i,0]),t_error(a.y,a.x),t_error(a.z,a.x),
            t_error(b.y,reference[i,1]),t_error(rebase.x,rebase.y)]
    max_error=max(max_error,*errors)
    max_tau_error=max(max_tau_error,abs(a.x-reference[i,0]),abs(b.y-reference[i,1]))
    assert max(errors)<=.003,(i,errors)
    assert abs(b.x-reference[i,2])<max(4e-5,reference[i,2]*8e-4),(i,'smooth analytic/off path')
    assert b.z<=512 and b.w==0,(i,'exposure traversal bounds')
    assert all(math.isfinite(getattr(v,n)) for v in (a,b,puff,rebase) for n in ('x','y','z','w'))
if args.two_point:
    two_point_depths=[outputs[i*4].x for i in range(grid_start)]
    for i in range(len(samples)):
        inputs[i*7+6].z=0.0
    run('fogPuffTests',len(samples))
    assert any(abs(value-outputs[i*4].x)>1e-6 for i,value in enumerate(two_point_depths)), \
        'The two-point rule must change the puff integral on at least one nonuniform path'
report={'cases':len(samples),'reference_point_queries':len(queries),
        'max_transmittance_error':max_error,'transmittance_budget':.003,
        'max_optical_depth_error':max_tau_error,'low_layer_off_patch_density':float(patches.max()),
        'patch_density_std':float(patches.std()),'upper_layer_ratio':float(upper.max()/patches.max()),
        'legacy':args.legacy,'two_point':args.two_point,
        'meanings':'actual nonlinear point field with independent fine quadrature'}
(OUT/'checks.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
print('PASS:',json.dumps(report))
