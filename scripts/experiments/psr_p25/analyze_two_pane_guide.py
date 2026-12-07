"""Compare the paired RR runs, physical paths and high-sample references."""
from collections import Counter, defaultdict
import json

import numpy as np
from scipy import ndimage

from analyze_two_pane import (COLOCATED, NEAR_BLOCKER_Z, ROOT, STAGES, blocked, norm,
                              packets, paired_pose, panes, project_motion, read, stats, transmit)
from analyze_mapped_accept import aligned_images, patch_displacements

GAME = ROOT.with_name("psr-p25b")/"run-wedge-two-pane-guide"
ARMS = ("pane-a","pane-b","pane-c")


def walks(data, offset):
    return data[...,offset:offset+64].reshape(*data.shape[:-1],4,16)


def path_checks(data, meta, mask, counts):
    guide,physical = walks(data,112),walks(data,176)
    # Exclude random reflection and roulette termination, but count deterministic
    # terminal disagreement whenever the path transmits all earlier interfaces.
    dielectric = np.isin(physical[...,:3,0],(4,20))
    full = np.all(dielectric & (physical[...,:3,13]==3),axis=-1)
    same_kind = np.all(guide[...,0]==physical[...,0],axis=-1)
    same_position = np.all(norm(guide[...,1:4]-physical[...,1:4])<=COLOCATED,axis=-1)
    counts["applied_with_transmitted_leaf"] += int((mask&full).sum())
    counts["applied_terminal_mismatch"] += int((mask&full&~(same_kind&same_position)).sum())
    counts["applied_partial_paths"] += int((mask&~full).sum())
    z = physical[...,1,3].astype(float)+meta["camera"][2]
    near = (physical[...,1,0]==1)&(abs(z-NEAR_BLOCKER_Z)<0.0002)
    near &= (physical[...,1,12]>0)&(physical[...,1,12]<0.001)&(physical[...,0,13]==3)
    counts["near_blocker"] += int(near.sum())
    counts["applied_on_near_blocker"] += int((near&mask).sum())
    short_dielectric = np.isin(physical[...,:,0],(4,20))
    short_dielectric &= (physical[...,:,12]>0)&(physical[...,:,12]<=0.001)
    continued = np.concatenate((np.ones((*full.shape,1),dtype=bool),
                    np.logical_and.accumulate(physical[...,:3,13]==3,axis=-1)),axis=-1)
    short = np.any(short_dielectric&continued,axis=-1)
    counts["short_dielectric"] += int(short.sum())
    counts["applied_on_short_dielectric"] += int((short&mask).sum())
    return near


def reproject(meta, frames, selected, results):
    g = walks(frames[0][1],112)
    camera = np.asarray(meta["camera"])
    delta = np.asarray(meta["delta"])
    y,x = np.nonzero(selected)
    if not len(y):
        return
    chosen = np.linspace(0,len(y)-1,min(len(y),96),dtype=int)
    for iy,ix in zip(y[chosen],x[chosen]):
        row = g[iy,ix]
        if row[3,0]==-1:
            target = {"sky":row[3,4:7]}
            label = "sky"
        else:
            if abs(row[3,3]+camera[2]-36578)>0.001:
                continue
            target = {"endpoint":row[3,1:4].astype(float)+camera}
            label = "finite"
        slabs = panes(float(row[0,10]),float(row[2,10]))
        current = transmit(camera,slabs,**target)
        previous = transmit(camera-delta,slabs,**target)
        if current is None or previous is None or blocked(current[1]) or blocked(previous[1]):
            continue
        expected = project_motion(meta,current[0],previous[0])
        if expected is not None:
            for arm,frame in zip(ARMS,frames):
                motion = frame[1][iy,ix,35:37]
                results[(arm,label)].append(float(norm(motion-expected)))


def score_anchor(meta, frames, reference, selection, stage, quality, shifts, settle, previous):
    intersections = defaultdict(dict)
    for arm,(_,_,_,rr) in zip(ARMS,frames):
        valid,observed,expected = aligned_images(meta,rr,reference,selection["applied"].shape)
        residual = observed-expected
        detail = residual-ndimage.gaussian_filter(residual,1.5)
        for group,sub in selection.items():
            mask = valid&sub
            if mask.sum()<10:
                continue
            quality[(arm,stage,group)].append((float(np.mean(abs(residual[mask]))),
                                              float(np.sqrt(np.mean(detail[mask]**2)))))
            if stage in ("slow","fast","rotate") and group=="finite":
                intersections[arm] = patch_displacements(observed,expected,mask)
        if stage=="settle":
            mask = valid&selection["applied"]
            if mask.any():
                values = {"rms":float(np.sqrt(np.mean(residual[mask]**2)))}
                if arm in previous:
                    prior,prior_mask = previous[arm]
                    common = mask&prior_mask
                    if common.any():
                        values["flicker"] = float(np.sqrt(np.mean((residual[common]-prior[common])**2)))
                settle[arm].append(values)
                previous[arm] = residual,mask
    if len(intersections)==len(ARMS):
        keys = set.intersection(*(set(d.keys()) for d in intersections.values()))
        for arm,result in intersections.items():
            shifts[(arm,stage)].extend(result[key] for key in sorted(keys))


def analyze():
    refs = []
    for anchor in range(4):
        ref = [read(path) for path in packets(GAME,f"reference-pane-{anchor}")]
        assert len(ref)==24
        refs.append((ref[0][0],np.mean([f[2].astype(np.float32) for f in ref],axis=0)))
    counts,change = Counter(),Counter()
    quality,shifts,errors,settle = (defaultdict(list) for _ in range(4))
    previous_settle,previous_pair = {},None
    for stage in STAGES:
        captures = [packets(GAME,f"{arm}-{stage}") for arm in ARMS]
        assert all(len(arm)==len(captures[0]) and arm for arm in captures),stage
        for names in zip(*captures):
            frames = [read(path) for path in names]
            meta,original,raw,_ = frames[0]
            candidate = frames[1][1]
            depth = frames[2][1]
            mask = candidate[...,243]==3
            counts["frames"] += 1
            counts["pixels"] += mask.size
            counts["direct_glass"] += int((candidate[...,0]>0).sum())
            counts["attempted"] += int((candidate[...,243]>0).sum())
            counts["current_passed"] += int((candidate[...,243]>=2).sum())
            counts["applied"] += int(mask.sum())
            counts["steady_applied"] += int((mask&(norm(meta["delta"])<=1e-5)).sum())
            for name,(m,g,color,_) in zip(ARMS[1:],frames[1:]):
                assert paired_pose(meta,m)
                change[name+"_raw"] += int(np.any(raw!=color,axis=-1).sum())
                change[name+"_other_guides"] += int(np.any(original[...,80:95]!=g[...,80:95],axis=-1).sum())
                change[name+"_outside_motion"] += int((~mask&np.any(original[...,35:37]!=g[...,35:37],axis=-1)).sum())
                change[name+"_outside_depth"] += int((~mask&(original[...,37]!=g[...,37])).sum())
            change["b_depth"] += int((original[...,37]!=candidate[...,37]).sum())
            change["c_depth"] += int((original[...,37]!=depth[...,37]).sum())
            change["bc_coverage"] += int((candidate[...,243]!=depth[...,243]).sum())
            change["bc_motion"] += int(np.any(candidate[...,35:37]!=depth[...,35:37],axis=-1).sum())
            near = path_checks(candidate,meta,mask,counts)
            terminal = walks(candidate,112)[...,3,:]
            finite = mask & (terminal[...,0]==1)
            sky = mask & (terminal[...,0]==-1)
            counts["finite"] += int(finite.sum())
            counts["sky"] += int(sky.sum())
            if previous_pair is not None:
                old_mask,old_terminal,old_rect = previous_pair
                switching = old_mask^mask
                counts["screen_space_switches"] += int(switching.sum())
                stable = terminal[...,0]==old_terminal[...,0]
                stable &= norm(terminal[...,1:4]-old_terminal[...,1:4])<=0.005
                counts["switches_with_stable_screen_terminal"] += int((switching&stable).sum())
                y,x = np.indices(mask.shape)
                dx,dy = np.asarray(meta["rect"][:2])-np.asarray(old_rect[:2])
                px = x+dx+candidate[...,35]
                py = y+dy+candidate[...,36]
                valid = (px>=0)&(py>=0)&(px<old_mask.shape[1])&(py<old_mask.shape[0])
                reprojected = ndimage.map_coordinates(old_mask,(py,px),order=0,mode="nearest")
                counts["reprojected_observations"] += int(valid.sum())
                counts["reprojected_switches"] += int((valid&(reprojected^mask)).sum())
            previous_pair = mask,terminal,meta["rect"]
            if stage in ("translate","rotate"):
                reproject(meta,frames,mask,errors)
            label = ("slow" if meta["phase"]<58 else "fast") if stage=="translate" else stage
            anchor = {"slow":1,"fast":2,"rotate":3}.get(label,0)
            reference = refs[anchor]
            if any(meta[key]!=reference[0][key] for key in ("camera","cur")):
                continue
            control = (candidate[...,243]==1) | (~mask & (candidate[...,0]>0))
            score_anchor(meta,frames,reference,{"applied":mask,"finite":finite,"sky":sky,
                                             "fallback":control,"near_blocker":near},
                         label,quality,shifts,settle,previous_settle)
    assert counts["frames"]==44 and counts["near_blocker"]>0
    report = {
        "counts":dict(counts),"changes":dict(change),
        "reprojection":{"/".join(key):stats(values) for key,values in errors.items()},
        "quality":{"/".join(key):{"frames":len(values),"luma_mae":float(np.median(np.array(values)[:,0])),
                                         "detail_rms":float(np.median(np.array(values)[:,1]))}
                   for key,values in quality.items()},
        "position":{"/".join(key):stats(values) for key,values in shifts.items()},
        "settle":dict(settle),
    }
    (GAME/"results.json").write_text(json.dumps(report,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(report,indent=2))
    assert counts["applied_with_transmitted_leaf"]>0
    assert counts["applied_terminal_mismatch"]==0
    assert counts["applied_on_near_blocker"]==counts["applied_on_short_dielectric"]==0
    assert all(value==0 for key,value in change.items() if key!="c_depth"),dict(change)
    assert change["c_depth"]>0
    assert all((arm+"/"+stage+"/finite") in report["quality"]
               for arm in ARMS for stage in ("hold","slow","fast","rotate","settle"))


if __name__=="__main__":
    analyze()
