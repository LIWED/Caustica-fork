"""Localize sampled normal divergence on the first mapped exit."""
import argparse
from collections import Counter, defaultdict
import json

import numpy as np

from analyze import ROOT, packets, read, stats
from analyze_mapped import STAGES, exit_face, paired_pose

GAME = ROOT.with_name("psr-p24b")/"run-wedge-mapped-exit"
PAGE_TEXELS = 2048  # Verified for this fixture in the runtime material-page log.


def norm(x):
    return np.linalg.norm(x,axis=-1)


def unit(x):
    return x/np.linalg.norm(x,axis=1,keepdims=True)


def direction_angle(a,b):
    return np.degrees(np.arccos(np.clip(np.sum(unit(a)*unit(b),axis=-1),-1,1)))


def finite_transmission(g):
    tagged=(g[...,112]==1)&(g[...,132]==1)
    return tagged&(g[...,27]==3)&(g[...,63]==3)&(g[...,76]==0)&(g[...,3]==1)&(g[...,67]==1)


def evaluate(game=GAME, rounded=False, bounds=False):
    output={}
    labels=("mapped-rounded","mapped-second-zero") if bounds else (
        ("mapped","mapped-packed","mapped-rounded") if rounded else ("mapped","mapped-packed"))
    for label in labels:
        counts=Counter()
        samples=defaultdict(list)
        for stage in STAGES:
            base=packets(game,labels[0]+"-"+stage)
            trial=packets(game,label+"-"+stage)
            assert len(base)==len(trial) and len(base)>0
            for path,control in zip(trial,base):
                m,g,raw,_=read(path)
                n,original,before,_=read(control)
                assert paired_pose(m,n)
                counts["frames"]+=1
                counts["raw_changed_pixels"]+=int((~np.all(raw==before,axis=-1)).sum())
                tagged=(g[...,112]==1)&(g[...,132]==1)
                counts["both_exits_tagged"]+=int(tagged.sum())
                eligible=finite_transmission(g)
                old_jumps=finite_transmission(original)&(norm(original[...,32:35]-original[...,64:67])>0.05)
                counts["baseline_jumps_reaching_pass_b"]+=int((old_jumps&eligible
                        &(norm(g[...,32:35]-g[...,64:67])<0.001)).sum())
                counts["baseline_jumps_outside_finite_cohort"]+=int((old_jumps&~eligible).sum())
                d=g[eligible].astype(float)
                counts["finite_transmissions"]+=len(d)
                distance=norm(d[:,32:35]-d[:,64:67])
                jumps=distance>0.05
                counts["terminal_jumps"]+=int(jumps.sum())
                if bounds:
                    near=(d[:,157]>=0)&(d[:,157]<0.001)
                    turning_back=np.sum(d[:,68:71]*d[:,146:149],axis=1)>0
                    counts["jumps_pass_b_t_below_001"]+=int((jumps&near).sum())
                    counts["jumps_pass_b_hits_glass_again"]+=int((jumps&near&(d[:,158]==3)).sum())
                    counts["jumps_pass_b_turns_back"]+=int((jumps&near&turning_back).sum())
                    counts["second_guide_zero_tmin_samples"]+=int((d[:,159]==0).sum())
                    samples["jump_pass_b_second_t"].extend(d[jumps,157].tolist())
                camera=np.array(m["camera"])
                close=norm(d[:,13:16]-d[:,54:57])<0.001
                same_face=exit_face(d[:,13:16],camera)==exit_face(d[:,54:57],camera)
                counts["close_same_face_jumps"]+=int((jumps&close&same_face).sum())
                for cohort,selected in (("finite",close&same_face),("jumps",jumps&close&same_face)):
                    q=d[selected]
                    a,b=q[:,112:132],q[:,132:152]
                    if len(q)==0:
                        continue
                    def tally(key,predicate):
                        counts[cohort+"_"+key]+=int(predicate.sum())
                    def values(key,items):
                        samples[cohort+"_"+key].extend(items.tolist())
                    different_uv=np.any(a[:,3:5]!=b[:,3:5],axis=-1)
                    different_lod=a[:,6]!=b[:,6]
                    different_fetch=np.any(a[:,9:11]!=b[:,9:11],axis=-1)
                    different_world=np.any(a[:,11:14]!=b[:,11:14],axis=-1)
                    different_normal=np.any(q[:,16:19]!=q[:,57:60],axis=-1)
                    tally("samples",np.ones(len(q),dtype=bool))
                    tally("equal_first_direction",np.all(q[:,22:25]==q[:,60:63],axis=-1))
                    tally("different_triangle",a[:,17]!=b[:,17])
                    tally("different_page_uv",different_uv)
                    tally("different_material_lod",different_lod)
                    tally("different_ray_cone",np.any(a[:,7:9]!=b[:,7:9],axis=-1))
                    tally("different_texel",different_fetch)
                    tally("same_uv_lod_different_texel",~different_uv&~different_lod&different_fetch)
                    tally("same_texel_different_world_normal",~different_fetch&different_world)
                    tally("same_world_normal_different_payload",~different_world&different_normal)
                    tally("raw_world_normal_matches_guide_payload",np.all(a[:,11:14]==q[:,16:19],axis=-1))
                    tally("cpu_fp16_matches_pass_b_payload",np.all(a[:,11:14].astype(np.float16).astype(float)==q[:,57:60],axis=-1))
                    values("page_uv_texels",norm(a[:,3:5]-b[:,3:5])*PAGE_TEXELS)
                    values("material_lod_delta",np.abs(a[:,6]-b[:,6]))
                    values("fetched_rg_delta",norm(a[:,9:11]-b[:,9:11]))
                    values("normal_delta_degrees",direction_angle(q[:,16:19],q[:,57:60]))
                    if rounded or bounds:
                        values("effective_normal_delta",norm(unit(q[:,152:155])-unit(q[:,57:60])))
                    values("outgoing_delta",norm(unit(q[:,29:32])-unit(q[:,68:71])))
        assert counts["frames"]==44 and counts["both_exits_tagged"]>0
        output[label]={"counts":dict(counts),"metrics":{k:stats(v) for k,v in samples.items()}}
    (game/"results.json").write_text(json.dumps(output,indent=2),"utf-8")
    return output


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    modes=parser.add_mutually_exclusive_group()
    modes.add_argument("--round",action="store_true")
    modes.add_argument("--bounds",action="store_true")
    options=parser.parse_args()
    game=GAME.with_name("run-wedge-mapped-exit-bounds" if options.bounds else "run-wedge-mapped-exit-round") if options.bounds or options.round else GAME
    print(json.dumps(evaluate(game,options.round,options.bounds),indent=2))
