"""Inspect or compare explicitly requested, accepted-frame FP16 regions before display mapping."""
from pathlib import Path
import argparse, hashlib, json
import numpy as np

p=argparse.ArgumentParser(description=__doc__)
p.add_argument('first');p.add_argument('second',nargs='?');p.add_argument('--out',required=True)
a=p.parse_args()

def load(name):
    path=Path(name);meta=json.loads(path.read_text(encoding='utf-8-sig'))
    raw=path.with_suffix('.bin').read_bytes();params=np.frombuffer(path.with_suffix('.params.bin').read_bytes(),'<f4')
    assert meta['packetVersion'] in (2,3,4) and meta['byteOrder']=='LITTLE_ENDIAN'
    assert len(raw)==meta['bytes'] and len(params)==136
    regions={}
    end=meta['baseBytes']
    for r in meta['regions']:
        x,y,w,h=r['rect'];n=r['components'];offset=r['offset'];dtype={'FLOAT16':'<f2','FLOAT32':'<f4','UNORM8':'u1','UINT32':'<u4'}[r['format']];size=w*h*n*np.dtype(dtype).itemsize
        assert offset%8==0 and offset>=end and offset+size<=len(raw)
        regions[r['name']]=np.frombuffer(raw,dtype,count=w*h*n,offset=offset).reshape(h,w,n).astype(np.uint32 if r['format']=='UINT32' else np.float32)
        if r['format']=='UNORM8':regions[r['name']]/=255
        end=offset+size
    assert end==len(raw) and {'noisy','denoised','albedo','normal','motion'}<=set(regions)
    if meta['packetVersion']>=3:assert {'opaqueDepth','opaqueMetadata','opaqueAlbedo','nativeAlbedo'}<=set(regions)
    water_source=None
    source_w,source_h=meta['source'];packets=np.frombuffer(raw,np.uint8,count=source_w*source_h*4).reshape(source_h,source_w,4)
    light_known=packets[:,:,2]==192
    light_data={'schema2Pixels':int(light_known.sum()),'legacyValidPixels':int((packets[:,:,2]==255).sum())}
    if light_known.any():
        light_data['blockHistogram']=np.bincount((packets[:,:,3]>>4)[light_known],minlength=16).tolist()
        light_data['skyHistogram']=np.bincount((packets[:,:,3]&15)[light_known],minlength=16).tolist()
    if meta['packetVersion']>=3:
        w,h=meta['source'];native_meta=np.frombuffer(raw,np.uint8,count=w*h*4).reshape(h,w,4)
        native_z=np.frombuffer(raw,'<f4',count=w*h,offset=meta['offsets'][1]).reshape(h,w)
        r=next(r for r in meta['regions'] if r['name']=='nativeAlbedo');x,y,cw,ch=r['rect']
        m=native_meta[y:y+ch,x:x+cw];z=native_z[y:y+ch,x:x+cw]
        water=(m[:,:,1]==12)&(m[:,:,2]>=128)&np.isfinite(z)&(z>0)&(z<=1)
        om=regions['opaqueMetadata'];oz=regions['opaqueDepth'][:,:,0]
        represented=(om[:,:,2]>=.5)&np.isfinite(oz)&(oz>0)&(oz<=1)
        water_source=dict(nativeWaterPixels=int(water.sum()),withOpaqueDepth=int((water&represented).sum()),withoutOpaqueDepth=int((water&~represented).sum()))
    return path,meta,params,regions,hashlib.sha256(raw).hexdigest(),water_source,light_data

def stats(regions):
    result={}
    for name,v in regions.items():
        finite=np.isfinite(v).all(axis=2);q=v[finite]
        s={'finitePixels':int(finite.sum()),'nonfinitePixels':int((~finite).sum())}
        if len(q):
            s['meanComponents']=np.mean(q.astype(np.float64),axis=0).tolist()
            if name in {'noisy','denoised','albedo','opaqueAlbedo','nativeAlbedo','nativeColor'}:
                l=q[:,:3]@np.array([.2126,.7152,.0722])
                s['luminancePercentiles']=np.percentile(l,[10,50,90,99]).tolist()
        result[name]=s
    return result

first=load(a.first)
report={'first':first[0].name,'firstSha256':first[4],
        'firstSequence':first[1]['sequence'],'firstGenerationComplete':first[1].get('generationMetadataComplete'),
        'firstMrtContract':first[1].get('nativeMrtContract','unspecified-legacy-do-not-infer-color-semantics'),
        'firstWaterSource':first[5],
        'firstNativeLightData':first[6],
        'firstRegions':stats(first[3]),
        'scope':'Noisy/RR/guides are scene-linear FP16 before display. Native RGBA8 regions retain original units, opaque depth is reverse-Z; these are not interchangeable RGB domains. Sampling/optical animation may vary; no display/FPS claim.'}
if a.second:
    second=load(a.second)
    for key in ['source','render','regions']:
        assert first[1][key]==second[1][key], 'Incompatible region geometry: '+key
    difference=np.max(np.abs(first[2][32:48]-second[2][32:48]))
    delta=max(np.max(np.abs(first[2][80:83])),np.max(np.abs(second[2][80:83])))
    assert difference<1e-6 and delta<1e-5,'Camera or projection moved; do not classify this as a static pair'
    changes={}
    for name,b in second[3].items():
        v=first[3][name];finite=np.isfinite(v).all(axis=2)&np.isfinite(b).all(axis=2)
        d=(b.astype(np.float64)-v)[finite]
        s={'finiteComparedPixels':int(finite.sum())}
        if len(d):
            s['meanAbsoluteComponents']=np.mean(np.abs(d).astype(np.float64),axis=0).tolist()
            s['meanSignedComponents']=np.mean(d.astype(np.float64),axis=0).tolist()
            if name in {'noisy','denoised','albedo','opaqueAlbedo','nativeAlbedo','nativeColor'}:s['absoluteLuminanceDeltaPercentiles']=np.percentile(np.abs(d[:,:3]@np.array([.2126,.7152,.0722])),[50,90,99]).tolist()
        changes[name]=s
    report.update(second=second[0].name,secondSha256=second[4],secondSequence=second[1]['sequence'],
                  secondGenerationComplete=second[1].get('generationMetadataComplete'),
                  secondMrtContract=second[1].get('nativeMrtContract','unspecified-legacy-do-not-infer-color-semantics'),
                  secondWaterSource=second[5],
                  secondNativeLightData=second[6],
                  currentProjectionMaxDelta=float(difference),cameraDeltaMax=float(delta),
                  secondRegions=stats(second[3]),changes=changes)
out=Path(a.out);out.parent.mkdir(parents=True,exist_ok=True)
out.write_text(json.dumps(report,indent=2),encoding='utf-8')
print(json.dumps(report,indent=2))
