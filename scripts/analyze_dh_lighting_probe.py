"""Inspect explicit V4 path-contribution records; split paths are marked and excluded."""
from pathlib import Path
import argparse,hashlib,json
import numpy as np
p=argparse.ArgumentParser();p.add_argument('capture');p.add_argument('--out',required=True);a=p.parse_args()
path=Path(a.capture);m=json.loads(path.read_text(encoding='utf-8-sig'));raw=path.with_suffix('.bin').read_bytes()
schema = m['lightingProbeSchema']
assert m['packetVersion'] == 4 and schema in (
    'second-record-rgb9e5-v1', 'queue-record-rgb9e5-v2', 'queue-record-rgb9e5-v3'
) and len(raw) == m['bytes']
def region(name):
 r=next(r for r in m['regions'] if r['name']==name);x,y,w,h=r['rect'];dtype={'UINT32':'<u4','FLOAT16':'<f2'}[r['format']]
 return r,np.frombuffer(raw,dtype,count=w*h*r['components'],offset=r['offset']).reshape(h,w,r['components'])
r,words=region('lightingContributions');nr,noisy=region('noisy');assert r['rect']==nr['rect'] and r['components']==12
magic=words[:,:,0];valid=(magic&0x00ffffff)==0x004c5031;split=(magic&0x00ffffff)==0x004c5053
assert (valid|split).all(),'Missing/stale probe records: reject the capture'
assert not ((magic&0x80000000)!=0)[valid].any(),'Nonfinite contribution observed'
def rgb9(v):
 scale=np.exp2((v>>27).astype(np.int32)-24)
 return np.stack((v&511,(v>>9)&511,(v>>18)&511),axis=-1)*scale[:,:,None]
luma=np.array([.2126,.7152,.0722]);rgb=noisy[:,:,:3].astype(np.float64);bright=(rgb@luma)>np.percentile((rgb@luma)[valid],90) if valid.any() else valid
red=valid&bright&(rgb[:,:,0]>2*np.maximum(rgb[:,:,1],rgb[:,:,2]))
channels={};total=np.zeros_like(rgb)
for lane,name in [(2,'celestialDirect'),(3,'risDirect'),(4,'surfaceEmission'),(5,'escapedSky'),(6,'airCloudScatter'),(7,'waterScatter')]:
 v=rgb9(words[:,:,lane]);total+=v
 channels[name]=dict(meanRgb=v[valid].mean(axis=0).tolist() if valid.any() else [],redSubsetMeanRgb=v[red].mean(axis=0).tolist() if red.any() else [])
positions=np.ascontiguousarray(words[:,:,9:12]).view('<f4');active=valid&(words[:,:,8].view('<f4')>0)
source_kind=((magic>>24)&3);source={}
origins=None
if schema in ('queue-record-rgb9e5-v2', 'queue-record-rgb9e5-v3'):
 orr,origins=region('lightingRayOrigins');assert orr['rect']==r['rect']
for kind,name in [(1,'ris'),(2,'emission')]:
 selected=active&(source_kind==kind)
 source[name]=dict(pixels=int(selected.sum()),redPixels=int((selected&red).sum()),positionMedian=np.median(positions[selected],axis=0).tolist() if selected.any() else [])
 if origins is not None:
  flags=words[:,:,1];coarse=(flags&(1<<27)!=0)&(flags&(1<<28)==0);native=flags&(1<<28)!=0
  source[name]['coarseLodPixels']=int((selected&coarse).sum());source[name]['nativeSurfacePixels']=int((selected&native).sum())
  source[name]['redCoarseLodPixels']=int((selected&red&coarse).sum());source[name]['redNearPixels']=int((selected&red&~(coarse|native)).sum())
  source[name]['bounceHistogram']={str(k):int(v) for k,v in zip(*np.unique(origins[:,:,3][selected],return_counts=True))}
report=dict(capture=path.name,sha256=hashlib.sha256(raw).hexdigest(),sequence=m['sequence'],validUnsplitPixels=int(valid.sum()),excludedSplitPixels=int(split.sum()),redDiagnosticSubsetPixels=int(red.sum()),channels=channels,strongestLocalSources=source,unaccountedPrefixMeanRgb=(rgb-total)[valid].mean(axis=0).tolist() if valid.any() else [],scope='RGB9E5 sums normalized by SPP. Red subset is a diagnostic color threshold, not proof that every red pixel is wrong. Source points are rebased RT coordinates. Split dielectric paths are excluded; raw noisy output includes the separately consumed Pass A prefix.')
if schema == 'queue-record-rgb9e5-v3':
    blocker_ids = origins[..., 4]
    sampled = valid & (blocker_ids != 0xffffffff)
    lod = sampled & (blocker_ids != 0) & (blocker_ids < 0xfffffffd)
    distances = origins[..., 5].view('<f4')
    assert np.all(np.isfinite(distances[lod]) & (distances[lod] > 0))
    context = m['shadowProbe']
    selection = context.get('casterSelection') or {}
    casters = {caster['instanceId']: caster for caster in selection.get('casters', [])}
    ids, counts = np.unique(blocker_ids[lod], return_counts=True)
    assert all(int(instance_id) in casters for instance_id in ids), 'LOD blocker missing from the captured TLAS roster'
    blockers = [dict(casters[int(instance_id)], pixels=int(count)) for instance_id, count in zip(ids, counts)]
    report['primaryCelestialShadow'] = {
        'sampled': int(sampled.sum()),
        'clear': int((sampled & (blocker_ids == 0)).sum()),
        'untaggedOpaqueBlockers': int((sampled & (blocker_ids == 0xfffffffe)).sum()),
        'columnBlockers': int((sampled & (blocker_ids == 0xfffffffd)).sum()),
        'lodBlockers': int(lod.sum()),
        'lightDirection': context['lightDirection'],
        'lightRadiance': context['lightRadiance'],
        'casters': sorted(blockers, key=lambda caster: caster['pixels'], reverse=True),
    }
out=Path(a.out);out.parent.mkdir(parents=True,exist_ok=True);out.write_text(json.dumps(report,indent=2),encoding='utf-8')
np.savez_compressed(out.with_suffix('.npz'),words=words,noisy=rgb,valid=valid,red=red,positions=positions,origins=origins if origins is not None else np.empty((0,)))
print(json.dumps(report,indent=2))
