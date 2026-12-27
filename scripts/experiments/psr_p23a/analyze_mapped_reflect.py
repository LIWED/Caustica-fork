"""Compare selected reflection repair, offset, and per-mode RR references."""
import argparse
from collections import Counter, defaultdict
import json

import numpy as np

from analyze import ROOT, packets, read, reference_scores, stats
from analyze_mapped import STAGES, entry_sample, paired_pose

GAME = ROOT.with_name("psr-p24d")/"run-wedge-mapped-exit-reflect"
ARMS = ("reflect-reference","reflect-direction","reflect-bias")
GUIDES = [35,36,37,80,81,82,*range(83,95)]


def reference_frames(game, arms):
    refs={}
    for arm in arms:
        for anchor in range(3):
            samples=[read(p) for p in packets(game,f"reference-{arm}-{anchor}")]
            assert len(samples)==24
            assert len({tuple(p[0]["camera"]) for p in samples})==1
            refs[arm,anchor]=(samples[0][0],np.mean([p[2].astype(np.float32) for p in samples],axis=0))
    return refs


def evaluate(game=GAME, origin=False):
    arms=("reflect-direction","reflect-origin") if origin else ARMS
    refs=reference_frames(game,arms)
    result={}
    for arm in arms:
        counts=Counter()
        measures=defaultdict(list)
        quality=defaultdict(list)
        for stage in STAGES:
            trials=packets(game,arm+"-"+stage)
            controls=packets(game,arms[0]+"-"+stage)
            assert len(trials)==len(controls) and len(trials)>0
            for path,control in zip(trials,controls):
                m,g,noisy,rr=read(path)
                n,a,before,_=read(control)
                assert paired_pose(m,n)
                counts["frames"]+=1
                tested=(g[...,160]==1)&(a[...,160]==1)
                reflected=tested&(g[...,164]==0)
                wrong=reflected&(g[...,165]<=0)
                repaired=reflected&(g[...,169]==1)
                prior_wrong=tested&(a[...,164]==0)&((a[...,166]<=0) if origin else (a[...,168]==1))
                valid_prior=tested&~prior_wrong
                short=reflected&(g[...,157]>=0)&(g[...,157]<0.001)&(g[...,158]==3)
                old_short=tested&(a[...,164]==0)&(a[...,157]>=0)&(a[...,157]<0.001)&(a[...,158]==3)
                counts["tested_exits"]+=int(tested.sum())
                counts["selected_reflections"]+=int(reflected.sum())
                counts["wrong_reflection_directions"]+=int(wrong.sum())
                counts["wrong_reflection_origins"]+=int((reflected&(g[...,166]<=0)).sum())
                counts["repaired_reflections"]+=int(repaired.sum())
                counts["repaired_wrong_origins"]+=int((repaired&(g[...,166]<=0)).sum())
                counts["selective_origin_repairs"]+=int((reflected&(g[...,176]==1)).sum())
                counts["short_second_glass_hits"]+=int(short.sum())
                counts["repaired_short_second_glass_hits"]+=int((short&repaired).sum())
                counts["original_valid_short_hits_preserved"]+=int((old_short&valid_prior&short
                       &np.all(g[...,64:67]==a[...,64:67],axis=-1)).sum())
                counts["valid_direction_or_second_hit_changed"]+=int((valid_prior&np.any(
                       g[...,64:71]!=a[...,64:71],axis=-1)).sum())
                counts["selected_branch_or_fresnel_changed"]+=int((tested&((g[...,164]!=a[...,164])
                       |(g[...,167]!=a[...,167]))).sum())
                counts["direction_changed"]+=int((tested&np.any(g[...,68:71]!=a[...,68:71],axis=-1)).sum())
                counts["zero_guide_second_tmin"]+=int(((g[...,3]>0)&(g[...,159]==0)).sum())
                counts["guides_changed"]+=int(np.any(g[...,GUIDES]!=a[...,GUIDES],axis=-1).sum())
                counts["raw_pixels_changed"]+=int((~np.all(noisy==before,axis=-1)).sum())
                measures["repaired_origin_clearance"].extend(g[repaired,166].tolist())
                measures["repaired_adjacent_glass_distance"].extend(g[short&repaired,157].tolist())
                anchor=0 if stage in ("hold","settle") else 1 if stage=="translate" else 2
                ref=refs[arm,anchor]
                if m["camera"]==ref[0]["camera"] and m["cur"]==ref[0]["cur"]:
                    glass=entry_sample(g)&entry_sample(a)
                    groups={"glass":glass,"wrong_reflection_region":glass&prior_wrong}
                    for region,score in reference_scores(m,g,rr,ref,groups).items():
                        quality[stage+"-"+region].append(score)
        assert counts["frames"]==44 and counts["tested_exits"]>100
        result[arm]={"counts":dict(counts),
                     "metrics":{k:stats(v) for k,v in measures.items()},
                     "quality":{k:{"frames":len(v),"logLumaMae":float(np.median(np.array(v)[:,0])),
                                   "detailRms":float(np.median(np.array(v)[:,1]))} for k,v in quality.items()}}
    result["reference_motion_endpoints"]={}
    for arm in arms[1:]:
        result["reference_motion_endpoints"][arm]={str(i):float(np.mean(np.abs(refs[arm,i][1]-refs[arms[0],i][1])))
                                                   for i in range(3)}
    (game/"results.json").write_text(json.dumps(result,indent=2),"utf-8")
    return result


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--origin",action="store_true")
    origin=parser.parse_args().origin
    game=GAME.with_name("run-wedge-mapped-exit-reflect-origin") if origin else GAME
    print(json.dumps(evaluate(game,origin),indent=2))
