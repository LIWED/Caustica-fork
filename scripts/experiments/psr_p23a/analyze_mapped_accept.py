"""Acceptance checks for mapped optics, with a separate MV-only report."""
from collections import Counter, defaultdict
import argparse
import json

import numpy as np
from scipy import ndimage

from analyze import ROOT, log_luma, packets, read, reference_scores, stats
from analyze_mapped import STAGES, paired_pose
from analyze_mapped_exit import norm

ROOT = ROOT.with_name("psr-p24f")
LOCATIONS = {
    "weak_parallel":(-27746,280),
    "medium_wedge":(-27744,280),
    "strong_right_angle":(-27742,280),
    "strong_wedge":(-27746,282),
    "mirror_backed":(-27744,282),
    "near_cutoff":(-27742,282),
    "unmapped":(-27744,281),
}
GUIDES=[35,36,37,80,81,82,*range(83,95)]


def locations(meta,g):
    xyz=g[...,4:7].astype(float)+np.asarray(meta["camera"])
    x,y,z=np.floor(xyz).astype(int).transpose(2,0,1)
    return {name:(g[...,0]>0)&(z==36570)&(x==block[0])&(y==block[1]) for name,block in LOCATIONS.items()}


def fresnel(cosine, eta_in, eta_out, transmitted):
    sn=(eta_in/eta_out)**2*np.maximum(0,1-cosine**2)
    ct=np.sqrt(np.maximum(0,1-sn))
    def ratio(num,den):
        return np.divide(num,den,out=np.zeros_like(num),where=den!=0)
    s=ratio(eta_in*cosine-eta_out*ct,eta_in*cosine+eta_out*ct)
    p=ratio(eta_in*ct-eta_out*cosine,eta_in*ct+eta_out*cosine)
    return np.where(transmitted&(sn<1),(s*s+p*p)/2,1)


def path_stats(c,g):
    q=g[g[...,160]>0].astype(float)
    reflected=q[:,168]>0
    side=np.where(reflected,1,-1)
    c["observed_exit_paths"]+=len(q)
    c["mapped_guard_active"]+=int((q[:,161]>0).sum())
    c["wrong_exit_direction"]+=int((side*q[:,169]<=0).sum())
    c["wrong_exit_origin"]+=int((side*q[:,170]<=0).sum())
    expected_ior=np.where(reflected,q[:,163],q[:,164])
    expected_outer=np.where(reflected,q[:,165],1.0)
    c["medium_mismatch"]+=int(((q[:,171]!=expected_ior)|(q[:,172]!=expected_outer)).sum())
    expected_f=fresnel(q[:,162],q[:,163],q[:,164],q[:,174]>0)
    c["fresnel_mismatch"]+=int((np.abs(q[:,166]-expected_f)>0.001).sum())
    c["branch_probability_mismatch"]+=int(((q[:,167]<q[:,166])!=reflected).sum())
    c["roulette_weight_mismatch"]+=int((q[:,173]!=0).sum())
    c["observed_tir"]+=int((q[:,174]==0).sum())
    c["sky_hits"]+=int(((g[...,160]>0)&(g[...,67]==2)).sum())
    c["finite_hits"]+=int(((g[...,160]>0)&(g[...,67]==1)).sum())
    near=(g[...,160]>0)&(g[...,157]>=0)&(g[...,157]<0.001)
    c["short_hits"]+=int(near.sum())
    a=g[g[...,178]>0].astype(float)
    c["entry_paths"]+=len(a)
    primary_reflection=a[:,181]<=1.0001
    primary_side=np.where(primary_reflection,1,-1)
    c["wrong_entry_direction"]+=int((primary_side*a[:,179]<=0).sum())
    c["wrong_entry_origin"]+=int((primary_side*a[:,180]<=0).sum())
    weights=np.where(primary_reflection,a[:,183],1-a[:,183])
    c["split_weight_error"]+=int((np.abs(a[:,182]-weights)>0.004).sum())
    split=a[a[:,184]>0]
    second_reflection=split[:,187]<=1.0001
    second_side=np.where(second_reflection,1,-1)
    c["wrong_entry_direction"]+=int((second_side*split[:,185]<=0).sum())
    c["wrong_entry_origin"]+=int((second_side*split[:,186]<=0).sum())
    c["split_weight_error"]+=int((np.abs(split[:,182]+split[:,188]-1)>0.004).sum())
    c["split_medium_error"]+=int((second_reflection==(split[:,181]<=1.0001)).sum())


def geometry(game):
    report={}
    for old,new in (("legacy-map","guarded-map"),("legacy-flat","guarded-flat")):
        outputs={old:Counter(),new:Counter()}
        pair=Counter()
        areas={name:Counter() for name in LOCATIONS}
        angles=defaultdict(list)
        for stage in STAGES:
            prior,candidate=packets(game,old+"-"+stage),packets(game,new+"-"+stage)
            assert len(prior)==len(candidate) and prior
            for a,b in zip(prior,candidate):
                m,g,raw,_=read(a)
                n,h,changed,_=read(b)
                assert paired_pose(m,n)
                pair["frames"]+=1
                diff=~np.all(raw==changed,axis=-1)
                guides=np.any(g[...,GUIDES]!=h[...,GUIDES],axis=-1)
                pair["raw_difference"]+=int(diff.sum())
                pair["guide_difference"]+=int(guides.sum())
                e15=(g[...,1]==28)&(g[...,82]>0)
                e15_after=(h[...,1]==28)&(h[...,82]>0)
                pair["e15_samples"]+=int(e15.sum())
                pair["e15_changed"]+=int(((e15!=e15_after)|((e15|e15_after)&guides)).sum())
                near=(g[...,67]==1)&(g[...,157]>=0)&(g[...,157]<0.001)
                legitimate=near&(g[...,160]>0)&(g[...,169]*np.where(g[...,168]>0,1,-1)>0)
                legitimate&=g[...,170]*np.where(g[...,168]>0,1,-1)>0
                short_after=(h[...,67]==1)&(h[...,157]>=0)&(h[...,157]<0.001)
                pair["legitimate_mapped_near"]+=int(legitimate.sum())
                same_hit=short_after&(norm(g[...,64:67]-h[...,64:67])<0.001)
                adjusted=(h[...,193]>0)|(h[...,175]>0)
                pair["legitimate_near_same_hit"]+=int((legitimate&same_hit).sum())
                pair["unadjusted_legitimate_near"]+=int((legitimate&~adjusted).sum())
                pair["unadjusted_legitimate_near_same_hit"]+=int((legitimate&~adjusted&same_hit).sum())
                pair["flat_near_samples"]+=int(near.sum())
                pair["flat_near_changed"]+=int((near&~np.all(g[...,64:67]==h[...,64:67],axis=-1)).sum())
                path_stats(outputs[old],g)
                path_stats(outputs[new],h)
                before,after=locations(m,g),locations(n,h)
                for name in LOCATIONS:
                    loc=areas[name]
                    common=before[name]&after[name]
                    loc["pixel_frames"]+=int(common.sum())
                    loc["guide_difference"]+=int((common&guides).sum())
                    loc["raw_difference"]+=int((common&diff).sum())
                    loc["mapped_paths"]+=int((after[name]&(h[...,161]>0)).sum())
                    loc["mirror_coverage"]+=int((after[name]&(h[...,81]>0)).sum())
                    loc["wedge_coverage"]+=int((after[name]&(h[...,2]>0)).sum())
                    angles[name].extend(np.degrees(np.arccos(np.clip(h[after[name],110],-1,1))).tolist())
        assert pair["frames"]==44
        report[new]={"pair":dict(pair),"paths":{k:dict(v) for k,v in outputs.items()},
                     "areas":{k:dict(v) for k,v in areas.items()},
                     "perturbationDegrees":{k:stats(v) for k,v in angles.items()}}
    return report



def aligned_images(meta,rr,reference,shape):
    rm,image=reference
    mx,my,_,_=meta["rect"]
    rx,ry,_,_=meta["rrRect"]
    qx,qy,qw,qh=rm["rect"]
    sx,sy=np.array(meta["rrSize"])/np.array(meta["render"])
    y,x=np.indices(shape)
    x=(x+mx+0.5)*sx-0.5
    y=(y+my+0.5)*sy-0.5
    valid=(x>=qx)&(x<qx+qw-1)&(y>=qy)&(y<qy+qh-1)
    observed=ndimage.map_coordinates(log_luma(rr),(y-ry,x-rx),order=1,mode="nearest")
    expected=ndimage.map_coordinates(log_luma(image),(y-qy,x-qx),order=1,mode="nearest")
    return valid,observed,expected


def patch_displacements(observed,expected,mask):
    """Integer-pixel texture displacement. Reject weak or ambiguous patches."""
    h,w=expected.shape
    y,x=np.nonzero(mask)
    eligible=(y>=7)&(x>=7)&(y<h-7)&(x<w-7)
    y,x=y[eligible],x[eligible]
    if not len(y):
        return {}
    take=np.linspace(0,len(y)-1,min(len(y),200),dtype=int)
    y,x=y[take],x[take]
    py,px=np.indices((7,7))-3
    yy,xx=y[:,None]+py.ravel(),x[:,None]+px.ravel()
    template=expected[yy,xx]
    template-=template.mean(axis=1,keepdims=True)
    contrast=norm(template)
    trials=[]
    shifts=[]
    for dy in range(-3,4):
        for dx in range(-3,4):
            probe=observed[yy+dy,xx+dx]
            probe-=probe.mean(axis=1,keepdims=True)
            correlation=np.sum(template*probe,axis=1)/np.maximum(contrast*norm(probe),1e-9)
            trials.append(correlation)
            shifts.append((dy,dx))
    correlation=np.stack(trials,axis=1)
    order=np.argsort(correlation,axis=1)
    best=order[:,-1]
    displacement=np.asarray(shifts)[best]
    r=np.arange(len(best))
    good=(contrast>0.12)&(np.max(np.abs(displacement),axis=1)<3)&(correlation[r,best]>0.75)
    good&=(correlation[r,best]-correlation[r,order[:,-2]])>0.012
    return {int(k):float(v) for k,v in zip((y*w+x)[good],norm(displacement[good]))}


def motion(game, anchors=4):
    report={}
    for j,trajectory in enumerate(("slow","fast","occlusion")):
        refs={}
        for i in range(anchors):
            frames=[read(p) for p in packets(game,f"reference-motion-{anchors*j+i}")]
            assert len(frames)==24
            refs[i]=(frames[0][0],np.mean([f[2].astype(np.float32) for f in frames],axis=0))
        counts=Counter()
        scores=defaultdict(list)
        displacement=defaultdict(list)
        stationary=defaultdict(list)
        last={}
        for stage in STAGES:
            original,candidate=packets(game,f"{trajectory}-legacy-{stage}"),packets(game,f"{trajectory}-entry-{stage}")
            assert len(original)==len(candidate) and original
            for a,b in zip(original,candidate):
                m,g,raw,rr=read(a)
                n,h,new,trial=read(b)
                assert paired_pose(m,n)
                counts["frames"]+=1
                mask=h[...,177]>0
                changed=np.any(g[...,35:37]!=h[...,35:37],axis=-1)
                counts["mv_changed"]+=int(changed.sum())
                counts["mv_changed_outside_mask"]+=int((changed&~mask).sum())
                counts["raw_difference"]+=int((~np.all(raw==new,axis=-1)).sum())
                counts["other_guides_changed"]+=int(np.any(g[...,GUIDES[2:]]!=h[...,GUIDES[2:]],axis=-1).sum())
                midpoint=stage=="translate" and anchors==4 and m["phase"] in (53,63)
                i=3 if midpoint else 0 if stage in ("hold","settle") else 1 if stage=="translate" else 2
                label=("outbound" if m["phase"]==53 else "return") if midpoint else stage
                ref=refs[i]
                if m["camera"]!=ref[0]["camera"] or m["cur"]!=ref[0]["cur"]:
                    continue
                patches={}
                for name,meta,obs,guide in (("legacy",m,rr,g),("entry",n,trial,h)):
                    for _,value in reference_scores(meta,guide,obs,ref,{"selected":mask}).items():
                        scores[f"{name}-{label}"].append(value)
                    valid,image,expected=aligned_images(meta,obs,ref,mask.shape)
                    valid&=mask
                    if stage in ("translate","rotate"):
                        patches[name]=patch_displacements(image,expected,valid)
                    if stage=="settle" and valid.any():
                        residual=image-expected
                        row={"rms":float(np.sqrt(np.mean(residual[valid]**2)))}
                        if name in last:
                            prior,prior_mask=last[name]
                            both=valid&prior_mask
                            if both.any():
                                row["flicker"]=float(np.sqrt(np.mean((residual[both]-prior[both])**2)))
                        stationary[name].append(row)
                        last[name]=(residual,valid)
                if patches:
                    common=patches["legacy"].keys()&patches["entry"].keys()
                    for key,result in patches.items():
                        displacement[key+"-"+label].extend(result[k] for k in sorted(common))
        assert counts["frames"]==44
        if anchors==4:
            assert all(len(scores[f"{arm}-{label}"])==1 for arm in ("legacy","entry")
                       for label in ("outbound","return")), "Missing paired midpoint pose"
        report[trajectory]={"counts":dict(counts),
              "quality":{k:{"frames":len(v),"detail_rms":float(np.median(np.array(v)[:,1])),
                            "log_luma_mae":float(np.median(np.array(v)[:,0]))} for k,v in scores.items()},
              "patch_displacements":{k:stats(v) for k,v in displacement.items()},"settle":dict(stationary)}
    return report


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("mode",choices=("accept","accept-retry","accept-final","accept-motion","accept-motion-final"),default="accept",nargs="?")
    mode=parser.parse_args().mode
    game=ROOT/f"run-wedge-{mode}"
    if mode.startswith("accept-motion"):
        has_midpoint = bool(packets(game,"reference-motion-11"))
        if mode=="accept-motion-final":
            assert has_midpoint, "Missing midpoint reference captures"
        result=motion(game,4 if has_midpoint else 3)
    else:
        result=geometry(game)
    (game/"results.json").write_text(json.dumps(result,indent=2),"utf-8")
    print(json.dumps(result,indent=2))


if __name__=="__main__":
    main()
