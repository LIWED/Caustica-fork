"""Compare matched mixed-glass captures and the depth-only arm."""
from collections import Counter, defaultdict
import argparse
import json

import numpy as np

from analyze import ROOT, packets, read, reference_scores, stats
from compare_aligned import mismatch

ROOT = ROOT.with_name("psr-p23c")
CLASSES = {
    "parallel":(-27746,280),
    "wedge22":(-27744,280),
    "right_angle":(-27742,280),
    "wedge30":(-27746,282),
    "mirror_backed":(-27744,282),
    "near_cutoff":(-27742,282),
}
STAGES = ("hold","translate","rotate","settle")
ATTRIBUTE_LANES = [35,36,37,80,81,82,*range(83,95)]
INDEPENDENT_LANES = [35,36,80,81,82,*range(83,95)]
FIRST_HIT_LANES = list(range(13,29)) + [79]
PASS_B_LANES = list(range(54,79)) + [96,97,98,99,100]


def masks(m, g):
    entry = g[...,4:7].astype(float)+np.array(m["camera"])
    x,y,z = np.floor(entry).astype(int).transpose(2,0,1)
    return {k:(g[...,0]>0)&(z==36570)&(x==grid[0])&(y==grid[1]) for k,grid in CLASSES.items()}


def baseline_quality(m,g):
    classes = masks(m,g)
    wide = classes["wedge22"] | classes["wedge30"]
    return {"wedge_near":wide & (g[...,3]==1) & (g[...,34]+m["camera"][2]<36575),
            "wedge_far":wide & (g[...,3]==1) & (g[...,34]+m["camera"][2]>=36575),
            "wedge_sky":wide & (g[...,3]==2)}


def compare(game, base, candidate, refs):
    summary={k:Counter() for k in CLASSES}
    counts=Counter()
    depths=[]
    angle=defaultdict(list)
    quality={base:defaultdict(list),candidate:defaultdict(list)}
    for stage in STAGES:
        old_files = packets(game,base+"-"+stage)
        new_files = packets(game,candidate+"-"+stage)
        assert len(old_files)==len(new_files) and len(old_files)>0
        for a,b in zip(old_files,new_files):
            m,g,raw,rr = read(a)
            n,h,new,rr_new = read(b)
            assert all(m[k]==n[k] for k in ("phase","camera","cur","prev","jitter","delta"))
            counts["frames"]+=1
            no_raw_error=np.all(raw==new,axis=-1)
            counts["raw_difference"]+=int((~no_raw_error).sum())
            before_masks,after_masks=masks(m,g),masks(n,h)
            affected = g[...,37]!=h[...,37]
            counts["depth_changed"]+=int(affected.sum())
            independent=np.any(g[...,INDEPENDENT_LANES]!=h[...,INDEPENDENT_LANES],axis=-1)
            counts["other_guide_changed"]+=int(independent.sum())
            counts["depth_changed_outside_applied_wedge"]+=int((affected&(h[...,2]<=0)).sum())
            original_e15=(g[...,1]==28)&(g[...,82]>0)
            candidate_e15=(h[...,1]==28)&(h[...,82]>0)
            counts["e15_pixels"]+=int(original_e15.sum())
            counts["e15_mask_or_guide_changed"]+=int(((original_e15!=candidate_e15)
                    | ((original_e15|candidate_e15)&(independent|affected))).sum())
            counts["depth_override_desired"]+=int((h[...,95]>0).sum())
            depths.extend(((h[...,37]-g[...,37])[affected]).tolist())
            for k in CLASSES:
                row=summary[k]
                before,after=before_masks[k],after_masks[k]
                chosen=before&after
                row["pixels"]+=int(chosen.sum())
                row["coverage_class_changed"]+=int((before!=after).sum())
                row["first_hit_changed"]+=int((chosen & np.any(g[...,FIRST_HIT_LANES]!=h[...,FIRST_HIT_LANES],axis=-1)).sum())
                row["pass_b_changed"]+=int((chosen & np.any(g[...,PASS_B_LANES]!=h[...,PASS_B_LANES],axis=-1)).sum())
                row["guide_attributes_changed"]+=int((chosen & np.any(g[...,ATTRIBUTE_LANES]!=h[...,ATTRIBUTE_LANES],axis=-1)).sum())
                row["base_wedge"]+=int((before &(g[...,2]>0)).sum())
                row["new_wedge"]+=int((after &(h[...,2]>0)).sum())
                row["base_wedge_terminal_mismatch"]+=int((before&mismatch(g)).sum())
                row["new_wedge_terminal_mismatch"]+=int((after&mismatch(h)).sum())
                row["base_wedge_finite_transmission"]+=int((before&(g[...,2]>0)&(g[...,76]==0)&(g[...,3]==1)&(g[...,67]==1)).sum())
                row["new_wedge_finite_transmission"]+=int((after&(h[...,2]>0)&(h[...,76]==0)&(h[...,3]==1)&(h[...,67]==1)).sum())
                row["base_tir"]+=int((before &(g[...,80]>0)).sum())
                row["candidate_tir"]+=int((after &(h[...,80]>0)).sum())
                row["base_mask"]+=int((before &(g[...,82]>0)&(g[...,1]==28)).sum())
                row["candidate_mask"]+=int((after &(h[...,82]>0)&(h[...,1]==28)).sum())
                row["mirror_applied"]+=int((chosen &(g[...,81]>0)).sum())
                row["candidate_mirror"]+=int((chosen &(h[...,81]>0)).sum())
                near=chosen&(g[...,63]==3)&(g[...,78]>0)&(g[...,78]<0.001)
                row["pass_b_exit_below_primary_tmin"]+=int(near.sum())
                row["guide_sees_exit_below_primary_tmin"]+=int((near&(g[...,27]==3)&(g[...,79]>0)&(g[...,79]<0.001)).sum())
                row["candidate_sees_exit_below_primary_tmin"]+=int((near&(h[...,27]==3)&(h[...,79]>0)&(h[...,79]<0.001)).sum())
                if k in ("wedge22","wedge30"):
                    d=g[before&(g[...,63]==3)]
                    if len(d):
                        angle[k].extend(np.degrees(np.arccos(np.clip(-np.sum(
                            d[:,60:63]*d[:,57:60] / np.linalg.norm(d[:,60:63],axis=1)[:,None]
                            / np.linalg.norm(d[:,57:60],axis=1)[:,None],axis=1),-1,1))).tolist())
            anchor=0 if stage in ("hold","settle") else 1 if stage=="translate" else 2
            ref=refs[anchor]
            if m["camera"]==ref[0]["camera"] and m["cur"]==ref[0]["cur"]:
                common=baseline_quality(m,g)
                if candidate=="depth-tir":
                    common={name:mask & (g[...,2]>0) & (h[...,2]>0) for name,mask in common.items()}
                for arm,meta,guide,pixels in ((base,m,g,rr),(candidate,n,h,rr_new)):
                    for key,value in reference_scores(meta,guide,pixels,ref,common).items():
                        quality[arm][stage+"-"+key].append(value)
    assert counts["frames"]==44
    return {"totals":dict(counts),"categories":{k:dict(v) for k,v in summary.items()},
            "incidenceDegrees":{k:stats(v) for k,v in angle.items()},
            "depthDeltas":stats(depths),
            "quality":{arm:{k:{"frames":len(v),"logLumaMae":float(np.median(np.array(v)[:,0])),
                                     "detailRms":float(np.median(np.array(v)[:,1]))}
                            for k,v in q.items()} for arm,q in quality.items()}}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", nargs="?", choices=("mixed", "mixed-retry", "mixed-control"), default="mixed-retry")
    mode=parser.parse_args().mode
    game=ROOT/("run-wedge-"+mode)
    refs={}
    for anchor in (0,1,2):
        samples=[read(p) for p in packets(game,"reference-"+str(anchor))]
        assert len(samples)==24
        assert len({tuple(x[0]["camera"]) for x in samples})==1
        refs[anchor]=(samples[0][0],np.mean([x[2].astype(np.float32) for x in samples],axis=0))
    result={}
    comparisons=[("legacy-wedge","aligned-wedge"),("legacy-tir","aligned-tir")]
    if mode!="mixed-control":
        comparisons.append(("aligned-tir","depth-tir"))
    for baseline,trial in comparisons:
        result[trial]=compare(game,baseline,trial,refs)
    (game/"results.json").write_text(json.dumps(result,indent=2),"utf-8")
    print(json.dumps(result,indent=2))


if __name__=="__main__":
    main()
