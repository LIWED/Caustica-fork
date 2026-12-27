"""Execute production fog patches, packed exposure traversal and sunset tint on the CPU."""
import ctypes
import json
import math
import os
from pathlib import Path
import random
import subprocess
import numpy as np

ROOT=Path(__file__).resolve().parent.parent
OUT=ROOT/'build/fog-phase2'
OUT.mkdir(parents=True,exist_ok=True)
SDK=Path(os.environ['VULKAN_SDK'])
cpp=OUT/'fog-phase2-test.cpp'
dll=OUT/'fog-phase2-test.dll'
subprocess.run([str(SDK/'Bin/slangc.exe'),str(ROOT/'src/test/slang/fog_phase2_test.slang'),
                '-I',str(ROOT/'shaders/world'),'-target','cpp','-o',str(cpp)],check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared',
                '-static-libgcc','-static-libstdc++',str(cpp),'-o',str(dll)],check=True)

class Float4(ctypes.Structure):
    _fields_=[(name,ctypes.c_float) for name in ['x','y','z','w']]
class Dispatch(ctypes.Structure):
    _fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):
    _fields_=[('results',ctypes.POINTER(Float4)),('result_count',ctypes.c_size_t),
              ('cases',ctypes.POINTER(Float4)),('case_count',ctypes.c_size_t),
              ('field',ctypes.POINTER(ctypes.c_uint32)),('field_count',ctypes.c_size_t),
              ('point_results',ctypes.POINTER(Float4)),('point_result_count',ctypes.c_size_t),
              ('point_queries',ctypes.POINTER(Float4)),('point_query_count',ctypes.c_size_t)]

fixture=(OUT/'field-fixture.bin').read_bytes()
field_values=(OUT/'field-values.bin').read_bytes()
corner_bytes=(OUT/'field-corners.bin').read_bytes()
corner_words=(ctypes.c_uint32*(len(corner_bytes)//4)).from_buffer_copy(corner_bytes)
words=(ctypes.c_uint32*(len(fixture)//4)).from_buffer_copy(fixture)
rng=random.Random(241025)
samples=[]
def add_case(origin,direction,distance,amount=.55,scale=48):
    k=1/scale
    waves=[(.819*k,.155*k,.553*k,.4),(-.571*k,.117*k,.812*k,2.1),
           (-.063*k,.981*k,-.114*k,4.7)]
    samples.append([(*origin,distance),(*direction,amount),(.0039,.004,0,0),(.007,.0625,0,.0234)]+waves)
for direction in [(1,0,0),(-1,0,0),(0,1,0),(0,-1,0),(0,0,1),(0,0,-1),
                  (.6,1e-8,.8),(.6,-1e-8,.8)]:
    for origin in [(0,2,0),(0,0,0),(-4,2,0),(20,10,20),(32,0,32),(-32,-16,-32)]:
        add_case(origin,direction,100)
for _ in range(512):
    direction=[rng.uniform(-1,1) for _ in range(3)]
    length=math.sqrt(sum(x*x for x in direction))
    direction=[x/length for x in direction]
    add_case((rng.uniform(-40,40),rng.uniform(-24,40),rng.uniform(-40,40)),direction,
             rng.uniform(.001,128),rng.choice([0,.55,1,2]),rng.uniform(16,128))
for amount in [0,.55,1,2]:
    add_case((0,-256,0),(0,1,0),512,amount,16)
add_case((0,0,0),(1,0,0),0,0)

count=max(len(samples),808)
inputs=(Float4*(len(samples)*7))(*(Float4(*v) for case in samples for v in case))
values=(Float4*(count*2))()
state=Globals(values,count*2,inputs,len(samples)*7,words,len(words),None,0,None,0)
library=ctypes.CDLL(str(dll))
def run(name,count):
    entry=getattr(library,name)
    entry.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
    entry.restype=None
    dispatch=Dispatch((0,0,0),(count,1,1))
    entry(ctypes.byref(dispatch),None,ctypes.byref(state))
def vector(value): return [value.x,value.y,value.z,value.w]
def near(a,b,label,i):
    assert math.isfinite(a) and math.isfinite(b),(label,i,a,b)
    assert abs(a-b)<=max(4e-5,abs(b)*8e-4),(label,i,a,b)

def near_transmittance(a,b,label,i):
    # Budget declared before tuning nonlinear quadrature. Analytic helpers retain near().
    assert math.isfinite(a) and math.isfinite(b),(label,i,a,b)
    assert abs(math.exp(-a)-math.exp(-b))<=.003,(label,i,a,b)
def case_at(i): return [vector(v) for v in inputs[i*7:i*7+7]]
def density(case,t,band_only=False):
    ro,rd,haze,layer,*waves=case
    p=[ro[j]+rd[j]*t for j in range(3)]
    profile=math.exp(-layer[1]*abs(p[1]-layer[2]))
    phases=[sum(w[j]*p[j] for j in range(3))+w[3] for w in waves]
    if band_only:
        # Legacy public helper remains independently checked; actual medium uses separate puffs.
        modulation=1+min(rd[3],1)*sum(weight*math.cos(phase) for weight,phase in zip([.5,.3,.2],phases))
        return layer[0]*profile*modulation
    raise AssertionError('nonlinear references must use production point samples')

def simpson(function,left,right,steps):
    if right<=left:return 0
    step=(right-left)/steps
    return step/3*(function(left)+function(right)+4*sum(function(left+i*step) for i in range(1,steps,2))
                  +2*sum(function(left+i*step) for i in range(2,steps,2)))
def quadrature(case,band_only=False):
    ro,rd,_,layer,*_=case
    cuts=[0,ro[3]]
    if rd[1]!=0:
        crossing=(layer[2]-ro[1])/rd[1]
        if 0<crossing<ro[3]:cuts.append(crossing)
    cuts=sorted(set(cuts))
    return min(sum(simpson(lambda t:density(case,t,band_only),a,b,2048) for a,b in zip(cuts,cuts[1:])),32)

def exposure(case,t):
    ro,rd,*_=case
    p=[math.floor(ro[j]+rd[j]*t-origin) for j,origin in enumerate([-32,-16,-32])]
    if any(v<0 or v>=limit for v,limit in zip(p,[64,48,64])):return 1
    word=corner_words[p[0]+p[2]*64+p[1]*4096]
    point=[ro[j]+rd[j]*t-origin for j,origin in enumerate([-32,-16,-32])]
    frac=[point[j]-p[j] for j in range(3)]
    value=0
    for corner in range(8):
        bits=[corner&1,(corner>>2)&1,(corner>>1)&1]
        weight=math.prod(frac[j] if bits[j] else 1-frac[j] for j in range(3))
        value+=((word>>(corner*4))&15)/15*weight
    return value

def legendre_nodes(n):
    nodes=[]
    for i in range((n+1)//2):
        z=math.cos(math.pi*(i+.75)/(n+.5))
        for _ in range(20):
            p,q=1.,0.
            for j in range(1,n+1):p,q=((2*j-1)*z*p-(j-1)*q)/j,p
            derivative=n*(z*p-q)/(z*z-1)
            step=p/derivative
            z-=step
            if abs(step)<1e-15:break
        weight=2/((1-z*z)*derivative*derivative)
        nodes.extend([(-z,weight),(z,weight)])
    return nodes

reference_nodes=np.asarray(legendre_nodes(8))
queries=[];reference_plans=[]
def density_plan(case_index,masked):
    case=case_at(case_index)
    ro,rd,_,layer,*_=case
    cuts={0,ro[3]}
    if masked:
        for axis,(origin,dim) in enumerate(zip([-32,-16,-32],[64,48,64])):
            if abs(rd[axis])<1e-12:continue
            for boundary in range(origin,origin+dim+1):
                t=(boundary-ro[axis])/rd[axis]
                if 0<t<ro[3]:cuts.add(t)
    if rd[1]!=0:
        t=(layer[2]-ro[1])/rd[1]
        if 0<t<ro[3]:cuts.add(t)
    cuts=sorted(cuts);all_weights=[];start=len(queries)
    for left,right in zip(cuts,cuts[1:]):
        # Open nodes avoid giving artificial mass to a disconnected boundary face.
        steps=max(1,int(math.ceil((right-left)/.5)));width=(right-left)/steps
        times=(left+(np.arange(steps)[:,None]+.5)*width+reference_nodes[None,:,0]*width*.5).ravel()
        ws=np.tile(reference_nodes[:,1]*width*.5,steps)
        if masked:ws*=np.array([exposure(case,float(t)) for t in times])
        queries.extend((case_index,float(t),0,0) for t in times)
        all_weights.extend(ws)
    reference_plans.append((start,len(queries),np.asarray(all_weights)))

for masked in [False,True]:
    for i in range(len(samples)):density_plan(i,masked)
point_queries=(Float4*len(queries))(*(Float4(*q) for q in queries))
point_results=(Float4*len(queries))()
state.point_queries=point_queries;state.point_query_count=len(queries)
state.point_results=point_results;state.point_result_count=len(queries)
run('fogPointSamples',len(queries))
for j in range(0, len(queries), 73):
    query = point_queries[j]
    result = point_results[j]
    # Match shader float32 cell selection exactly on disconnected brick faces.
    case = case_at(int(query.x))
    position = np.asarray(case[0][:3], dtype=np.float32) + np.asarray(case[1][:3], dtype=np.float32) * np.float32(query.y)
    origin = np.array([-32,-16,-32], dtype=np.float32)
    point = (position - origin).astype(np.float64) + origin
    near(result.y, exposure([point, (0,0,0)], 0), 'packed point exposure', j)
    assert result.z == 0 and result.w <= 3, ('point lookup budget', j)
print('Bounded point exposure matches Java-packed field')
point_values=np.ctypeslib.as_array(point_results)['x'].astype(np.float64)
references=[min(float(np.dot(ws,point_values[a:b])),32) for a,b,ws in reference_plans]

run('fogPatchSamples',len(samples))
patch_error=0;patch_t_error=0
for i in range(len(samples)):
    actual,other=values[i*2:i*2+2];case=case_at(i);reference=references[i]
    near_transmittance(actual.x,reference,'patch quadrature',i)
    near(actual.y,quadrature(case,True),'legacy analytic band quadrature',i)
    near_transmittance(actual.z,actual.x,'patch reversal',i)
    near_transmittance(actual.w,actual.x,'patch additivity',i)
    assert other.x==other.y,('disabled patches preserve phase one',i)
    patch_error=max(patch_error,abs(actual.x-reference))
    patch_t_error=max(patch_t_error,abs(math.exp(-actual.x)-math.exp(-reference)))
print('Production fog patches: {} cases passed; max transmittance error {:.8f}'.format(len(samples),patch_t_error))

run('fogFieldSamples',len(samples))
field_error=0;field_t_error=0
max_reads=0
for i in range(len(samples)):
    actual,other=values[i*2:i*2+2]
    reference=references[len(samples)+i]
    near_transmittance(actual.x,reference,'packed field quadrature',i)
    near_transmittance(actual.w,actual.x,'field reversal',i)
    near_transmittance(other.x,actual.x,'field additivity',i)
    assert 0<=actual.z<=512,('field read budget',i,actual.z)
    assert other.y==0,('out-of-bounds packed field read',i,other.y)
    assert math.exp(-actual.x)>=math.exp(-actual.y)-.003,('shelter cannot add fog',i)
    field_error=max(field_error,abs(actual.x-reference))
    field_t_error=max(field_t_error,abs(math.exp(-actual.x)-math.exp(-reference)))
    max_reads=max(max_reads,actual.z)
print('Java-packed field / production Slang: {} rays passed; max error {:.8f}; max {} reads'.format(len(samples),field_error,int(max_reads)))

run('fogFieldBreakpointSamples',len(samples))
bp_max_trans_err=0.0
bp_total_reads=0
separate_total_reads=0
for i in range(len(samples)):
    depths,diag=values[i*2:i*2+2]
    prior=0.0
    for d in [depths.x,depths.y,depths.z,depths.w]:
        assert math.isfinite(d) and -1e-6<=d<=32.0,('breakpoint depth bounds',i,d)
        assert d>=prior-1e-5,('breakpoint monotonic',i,prior,d)
        prior=d
    assert diag.x<=2e-4,('breakpoint transmittance equivalence',i,diag.x)
    assert diag.y<=1e-6,('full-ray exact equivalence',i,diag.y)
    assert diag.z<=diag.w or diag.w==0,('single-pass read count',i,diag.z,diag.w)
    bp_max_trans_err=max(bp_max_trans_err,diag.x)
    bp_total_reads+=int(diag.z)
    separate_total_reads+=int(diag.w)
assert bp_total_reads*3<separate_total_reads,('breakpoint traversal saves reads',bp_total_reads,separate_total_reads)
print('Single-pass field breakpoints: {} rays passed; max transmittance delta {:.8f}; reads {} vs {} separate'.format(
    len(samples),bp_max_trans_err,bp_total_reads,separate_total_reads))

run('sunsetSamples',808)
lum=.4*.2126+.5*.7152+.6*.0722
for i in range(808):
    value=values[i*2]
    near(value.w,lum,'sunset luminance',i)
    assert all(math.isfinite(x) and x>=0 for x in vector(value)),('sunset finite',i)
    if i%8!=0 or i<8:
        for a,b in zip(vector(value)[:3],[.4,.5,.6]):near(a,b,'dusk-only gate',i)
    else:assert value.x>.4 and value.z<.6,('stronger red halo',i)
print('Sunset halo: 808 strength/direction/time gate and luminance cases passed')
(OUT/'numerical-checks.json').write_text(json.dumps({'patch_cases':len(samples),'patch_max_error':patch_error,
    'patch_max_transmittance_error':patch_t_error,'transmittance_budget':.003,
    'reference_point_queries':len(queries),
    'field_max_transmittance_error':field_t_error,
    'field_cases':len(samples),'field_max_error':field_error,'field_max_reads':int(max_reads),
    'sunset_cases':808,'fixture_bytes':len(fixture)},indent=2),encoding='utf-8')
