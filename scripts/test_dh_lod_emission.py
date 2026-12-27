"""Production raygen emission gate: actual recorded ray flags plus MIS/source controls."""
from pathlib import Path
import argparse,ctypes,json,subprocess
import numpy as np
p=argparse.ArgumentParser();p.add_argument('--capture');a=p.parse_args()
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'build/lod-emission-check';OUT.mkdir(parents=True,exist_ok=True)
sdk=Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
subprocess.run([str(sdk/'Bin/slangc.exe'),str(ROOT/'src/test/slang/lod_emission_policy_test.slang'),'-I',str(ROOT/'shaders/world'),'-target','cpp','-o',str(OUT/'test.cpp')],check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(OUT/'test.cpp'),'-o',str(OUT/'test.dll')],check=True)
inputs=[];expected=[];kinds=[]
def add(flags,bounce,emission,sampled,celestial,kind):
 rows=np.zeros((2,4),np.float32);rows[0]=[0,bounce,emission,sampled];rows[0].view('<u4')[0]=flags;rows[1,0]=celestial;inputs.append(rows)
 trusted=bounce==0 or not(flags&(1<<27)) or bool(flags&(1<<28))
 expected.append(bool(emission>0 and (not sampled or celestial) and trusted));kinds.append(kind)
for flags in [0,1<<27,(1<<27)|(1<<28),1<<28]:
 for bounce in range(9):
  for emission in [0,5,36]:
   for sampled in [0,1]:
    for celestial in [0,1]:add(flags,bounce,emission,sampled,celestial,'control')
if a.capture:
 capture=Path(a.capture);m=json.loads(capture.read_text(encoding='utf-8-sig'));raw=capture.with_suffix('.bin').read_bytes()
 assert m['lightingProbeSchema']=='queue-record-rgb9e5-v2'
 def region(name):
  r=next(v for v in m['regions'] if v['name']==name);x,y,w,h=r['rect'];return np.frombuffer(raw,'<u4',count=w*h*r['components'],offset=r['offset']).reshape(h,w,r['components'])
 words=region('lightingContributions');origins=region('lightingRayOrigins');valid=(words[:,:,0]&0x00ffffff)==0x004c5031
 emissive=valid&(((words[:,:,0]>>24)&3)==2)&(words[:,:,8].view('<f4')>0)
 events=zip(words[:,:,1][emissive],origins[:,:,3][emissive]);capture_name=capture.name
else:
 fixture=json.loads((ROOT/'src/test/resources/fixtures/dh-secondary-emission-5018.json').read_text(encoding='utf-8'))
 assert fixture['schema']=='recorded-emission-eligibility-v1'
 events=[(e['flags'],e['bounce']) for e in fixture['events'] for _ in range(e['count'])];capture_name=fixture['capture']
for flags,bounce in events:
 # The capture already passed its original MIS decision. Replay source eligibility,
 # retaining that prior eligibility; this does not reconstruct the entire GPU path.
 add(int(flags),int(bounce),5,0,1,'recorded')
data=np.asarray(inputs,np.float32);output=np.zeros((len(data),4),np.float32)
class F4(ctypes.Structure):_fields_=[(n,ctypes.c_float) for n in ['x','y','z','w']]
class Dispatch(ctypes.Structure):_fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):_fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
state=Globals(output.ctypes.data_as(ctypes.POINTER(F4)),len(data),data.ctypes.data_as(ctypes.POINTER(F4)),len(data)*2)
entry=ctypes.CDLL(str(OUT/'test.dll')).lodEmissionPolicyTests;entry.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
entry(ctypes.byref(Dispatch((0,0,0),(len(data),1,1))),None,ctypes.byref(state));actual=output[:,0]>.5;bad=actual!=expected
recorded=np.array(kinds)=='recorded';rejected=recorded&~np.array(expected)
report=dict(capture=capture_name,cases=len(data),recordedEmissionEvents=int(recorded.sum()),untrustedRecordedSecondaryEvents=int(rejected.sum()),incorrectDecisions=int(bad.sum()),incorrectRecordedDecisions=int((bad&recorded).sum()),retainedRecordedTrustedEvents=int((recorded&~rejected&actual).sum()),scope='Actual production emission predicate with recorded hit flags/bounce indices and synthetic MIS controls. Eligibility only; no replay of the full TLAS, no image/FPS acceptance.')
(OUT/'results.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print(json.dumps(report),flush=True)
assert not bad.any(),'Unverified coarse secondary emission is accepted, or a trusted/MIS control changed'
print('LOD_EMISSION_POLICY_PASS')
