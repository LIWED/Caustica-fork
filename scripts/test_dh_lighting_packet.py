"""Positive/negative V4 typed-packet parsing, including explicit split-path exclusion."""
from pathlib import Path
import json,subprocess,sys
import numpy as np
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'build/lighting-packet-check';OUT.mkdir(parents=True,exist_ok=True)
regions=[];end=152
for name,w,h,c,fmt in [('noisy',2,2,4,'FLOAT16'),('denoised',3,3,4,'FLOAT16'),('albedo',2,2,4,'FLOAT16'),('normal',2,2,4,'FLOAT16'),('motion',2,2,2,'FLOAT16'),('opaqueDepth',3,3,1,'FLOAT32'),('opaqueMetadata',3,3,4,'UNORM8'),('opaqueAlbedo',3,3,4,'UNORM8'),('nativeAlbedo',3,3,4,'UNORM8'),('nativeColor',3,3,4,'UNORM8'),('lightingContributions',2,2,12,'UINT32'),('lightingRayOrigins',2,2,12,'UINT32')]:
 offset=(end+7)&~7;bytes_per={'FLOAT16':2,'FLOAT32':4,'UNORM8':1,'UINT32':4}[fmt]
 regions.append(dict(name=name,rect=[0,0,w,h],components=c,offset=offset,format=fmt));end=offset+w*h*c*bytes_per
m=dict(packetVersion=4,sequence=1,nativeMrtContract='lit0-unlit1-meta2',lightingProbeSchema='queue-record-rgb9e5-v2',source=[3,3],render=[2,2],offsets=[0,36,72,88],baseBytes=152,bytes=end,byteOrder='LITTLE_ENDIAN',generationMetadataComplete=True,regions=regions)
raw=bytearray(end);raw[:36]=np.tile(np.array([1,12,192,15],np.uint8),(9,1)).tobytes();raw[36:72]=np.full(9,.5,dtype='<f4').tobytes()
for r in regions:
 dt={'FLOAT16':'<f2','FLOAT32':'<f4','UNORM8':'u1','UINT32':'<u4'}[r['format']];w,h=r['rect'][2:];c=r['components'];v=np.full((h,w,c),102 if dt=='u1' else .5,dtype=dt)
 if r['name']=='opaqueMetadata':v[:]=[1,0,192,15]
 if r['name']=='lightingContributions':
  v[:]=0;v[:,:,0]=0x004c5031;v[0,0,0]=0x004c5053
  # Exact RGB9E5 representation of(1,0,0), not a GPU lighting fixture.
  v[:,:,3]=(16<<27)|256
  v[1,1,0]|=1<<24;v[1,1,8]=np.array([.25],'<f4').view('<u4')[0]
 data=v.tobytes();raw[r['offset']:r['offset']+len(data)]=data
params=np.zeros(136,'<f4');params[32:48]=np.eye(4,dtype=np.float32).T.reshape(-1)
(OUT/'fixture.json').write_text(json.dumps(m),encoding='utf-8');(OUT/'fixture.bin').write_bytes(raw);(OUT/'fixture.params.bin').write_bytes(params.tobytes())
def run(script,out):return subprocess.run([sys.executable,str(ROOT/'scripts'/script),str(OUT/'fixture.json'),'--out',str(OUT/out)],capture_output=True,text=True)
result=run('analyze_dh_region_pair.py','typed.json');assert result.returncode==0,result.stderr
result=run('analyze_dh_lighting_probe.py','lighting.json');assert result.returncode==0,result.stderr
report=json.loads((OUT/'lighting.json').read_text());assert report['validUnsplitPixels']==3 and report['excludedSplitPixels']==1
assert report['channels']['risDirect']['meanRgb']==[1,0,0]
origins_offset = regions[-1]['offset']
origins = np.frombuffer(raw, '<u4', count=48, offset=origins_offset).reshape(2, 2, 12)
origins[0, 1, 4] = 0xC00007
origins[0, 1, 5] = np.float32(12.0).view(np.uint32)
origins[1, 0, 4] = 0xfffffffe
m['lightingProbeSchema'] = 'queue-record-rgb9e5-v3'
m['shadowProbe'] = {
    'lightDirection': [0, 1, 0, 0],
    'lightRadiance': [1, 1, 1, 0],
    'casterSelection': {'casters': [{'instanceId': 0xC00007, 'token': '38', 'variant': 2}]},
}
(OUT/'fixture.json').write_text(json.dumps(m), encoding='utf-8')
(OUT/'fixture.bin').write_bytes(raw)
result = run('analyze_dh_lighting_probe.py', 'shadow.json')
assert result.returncode == 0, result.stderr
shadow = json.loads((OUT/'shadow.json').read_text())['primaryCelestialShadow']
assert shadow['sampled'] == 3 and shadow['clear'] == 1 and shadow['untaggedOpaqueBlockers'] == 1
assert shadow['lodBlockers'] == 1 and shadow['casters'][0]['token'] == '38'
origins[1, 1, 4] = 0xfffffffd
(OUT/'fixture.bin').write_bytes(raw)
result = run('analyze_dh_lighting_probe.py', 'columns.json')
assert result.returncode == 0, result.stderr
shadow = json.loads((OUT/'columns.json').read_text())['primaryCelestialShadow']
assert shadow['columnBlockers'] == 1 and shadow['lodBlockers'] == 1 and shadow['clear'] == 0
last=regions[-2];raw[last['offset']+48:last['offset']+52]=b'\0'*4;(OUT/'fixture.bin').write_bytes(raw)
result=run('analyze_dh_lighting_probe.py','bad.json');assert result.returncode!=0 and 'Missing/stale probe records' in result.stderr
print('LIGHTING_PACKET_PASS valid/split/bad-magic typed controls; synthetic packets, no GPU capture')
