"""Separate physical half-space correctness from close second hits."""
import json
from collections import Counter, defaultdict

import numpy as np

from analyze import ROOT, packets, read, stats
from analyze_mapped import STAGES, paired_pose
from analyze_mapped_exit import finite_transmission, norm

GAME=ROOT.with_name("psr-p24c")/"run-wedge-mapped-exit-hemi"
PRIOR=ROOT.with_name("psr-p24b")/"run-wedge-mapped-exit-bounds"


def evaluate():
    output={}
    for label in ("exit-reference","exit-bias","exit-hemi","exit-both"):
        counts=Counter()
        samples=defaultdict(list)
        for stage in STAGES:
            base=packets(GAME,"exit-reference-"+stage)
            trial=packets(GAME,label+"-"+stage)
            prior=packets(PRIOR,"mapped-rounded-"+stage)
            assert len(base)==len(trial)==len(prior) and len(base)>0
            for path,control,p24b in zip(trial,base,prior):
                m,g,raw,_=read(path)
                n,original,before,_=read(control)
                assert paired_pose(m,n)
                counts["frames"]+=1
                changed=~np.all(raw==before,axis=-1)
                counts["raw_changed_pixels"]+=int(changed.sum())
                if label=="exit-reference":
                    old,prior_guide,prior_raw,_=read(p24b)
                    assert paired_pose(m,old)
                    counts["raw_difference_to_p24b"]+=int((~np.all(raw==prior_raw,axis=-1)).sum())
                    same_prior=(g[...,132]>0)&(prior_guide[...,132]>0)
                    counts["pass_b_exit_changes_to_p24b"]+=int((same_prior&np.any(
                        g[...,54:79]!=prior_guide[...,54:79],axis=-1)).sum())
                b_exit=g[...,160]==1
                transmitted=b_exit&(g[...,164]==1)
                bad=b_exit&(g[...,162]==1)
                wrong_out=transmitted&(g[...,165]>=0)
                wrong_origin=transmitted&(g[...,166]>=0)
                close_glass=transmitted&(g[...,157]>=0)&(g[...,157]<0.001)&(g[...,158]==3)
                finite=finite_transmission(g)
                terminal=norm(g[...,32:35]-g[...,64:67])
                counts["pass_b_tested_exits"]+=int(b_exit.sum())
                counts["original_wrong_transmission_proposals"]+=int((b_exit&(g[...,161]==1)).sum())
                counts["wrong_transmission_proposals"]+=int(bad.sum())
                counts["pass_b_geometric_fallbacks"]+=int((b_exit&(g[...,163]==1)).sum())
                counts["geometric_fallbacks_becoming_tir"]+=int((b_exit&(g[...,163]==1)&(g[...,76]==2)).sum())
                counts["pass_b_selected_transmission"]+=int(transmitted.sum())
                counts["pass_b_transmission_wrong_side"]+=int(wrong_out.sum())
                counts["pass_b_transmission_origin_on_incident_side"]+=int(wrong_origin.sum())
                counts["short_second_glass_hits"]+=int(close_glass.sum())
                counts["short_glass_hits_on_valid_transmissions"]+=int((close_glass&~wrong_out).sum())
                original_legitimate=(original[...,160]==1)&(original[...,164]==1)&(original[...,165]<0)&(
                    original[...,157]>=0)&(original[...,157]<0.001)&(original[...,158]==3)
                counts["original_legitimate_short_hits_preserved"]+=int((original_legitimate&close_glass
                        &np.all(g[...,64:67]==original[...,64:67],axis=-1)).sum())
                counts["chosen_reflection_wrong_side"]+=int((b_exit&(g[...,164]==0)&(g[...,165]<=0)).sum())
                counts["finite_transmission_pairs"]+=int(finite.sum())
                counts["guide_pass_b_second_hit_jumps"]+=int((finite&(terminal>0.05)).sum())
                counts["zero_guide_second_tmin"]+=int((finite&(g[...,159]==0)).sum())
                guide=g[...,170]==1
                counts["guide_tested_exits"]+=int(guide.sum())
                counts["guide_wrong_transmission_proposals"]+=int((guide&(g[...,172]==1)).sum())
                counts["guide_geometric_fallbacks"]+=int((guide&(g[...,173]==1)).sum())
                stable=b_exit&(original[...,160]==1)&(g[...,161]==0)&(original[...,161]==0)
                counts["valid_exit_changes_in_branch"]+=int((stable&(g[...,164]!=original[...,164])).sum())
                counts["valid_exit_changes_in_fresnel"]+=int((stable&(g[...,167]!=original[...,167])).sum())
                both_through=stable&(g[...,164]==1)&(original[...,164]==1)
                counts["valid_exit_changes_in_direction"]+=int((both_through&np.any(g[...,68:71]!=original[...,68:71],axis=-1)).sum())
                samples["exit_origin_normal_clearance"].extend((-g[transmitted,166]).tolist())
                samples["short_second_glass_t"].extend(g[close_glass,157].tolist())
        assert counts["frames"]==44 and counts["pass_b_tested_exits"]>100
        output[label]={"counts":dict(counts),"metrics":{k:stats(v) for k,v in samples.items()}}
    (GAME/"results.json").write_text(json.dumps(output,indent=2),"utf-8")
    return output


if __name__=="__main__":
    print(json.dumps(evaluate(),indent=2))
