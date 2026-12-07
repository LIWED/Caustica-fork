"""Compare matched BVH walks and the independent two-pane optical reference."""
from collections import Counter, defaultdict
import json
from pathlib import Path
import sys

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent.parent/"psr_p23a"))
from analyze import ROOT, packets, project, project_motion, read, stats
from analyze_mapped import STAGES, paired_pose
from two_parallel import Pane, transmit

GAME = ROOT.with_name("psr-p25")/"run-wedge-two-pane-final"
LAYERS = ((36570.0002,36570.9998,(-27746,279),(-27741,284)),
          (36573.0002,36573.9998,(-27745,279),(-27741,284)))
INTERFACE = np.array([4,20,4])  # Exit 1, enter 2, exit 2 after Pass A's first entry.
OUTCOME = (None,"fresnel","tir",None,"budget","roulette")
COLOCATED = 0.003
NEAR_BLOCKER_Z = 36571.0005


def norm(v):
    return np.linalg.norm(v, axis=-1)


def optical_shape(walk, camera):
    zi = walk[..., :3,3] + camera[2]
    planes = np.array([LAYERS[0][1],LAYERS[1][0],LAYERS[1][1]])
    aligned = np.all(np.abs(zi - planes)<0.001,axis=-1)
    normals = np.all(walk[..., :3,9]<-0.9999,axis=-1)
    return aligned & normals & np.all(walk[..., :3,0]==INTERFACE,axis=-1)


def classify(g,b, primary_plane, camera, counts, values):
    gcode, bcode = g[...,0],b[...,0]
    active = (gcode[:,0]!=0)&(bcode[:,0]!=0)
    counts["both_started"] += int(active.sum())
    g_double = primary_plane & optical_shape(g,camera)
    b_double = primary_plane & optical_shape(b,camera) & np.all(b[:,:3,13]==3,axis=1)
    for label, double, walk in (("guide",g_double,g),("pass_b",b_double,b)):
        full = double & np.isin(walk[:,3,0],(-1,1))
        counts[f"{label}_double"] += int(full.sum())
        counts[f"{label}_double_sky"] += int((full&(walk[:,3,0]==-1)).sum())
        counts[f"{label}_double_finite"] += int((full&(walk[:,3,0]==1)).sum())
        counts[f"{label}_terminal_wrong_medium"] += int((full&(walk[:,3,10]!=1.0)).sum())
        counts[f"{label}_interface_wrong_medium"] += int((double & ~(
            (walk[:,0,10]>1.0)&(walk[:,1,10]==1.0)&(walk[:,2,10]==walk[:,0,10])
            & np.all(walk[:,:3,11]==1.0,axis=1)
        )).sum())
        one = (walk[:,0,0]==4)&np.isin(walk[:,1,0],(-1,1))
        counts[f"{label}_one_pane"] += int(one.sum())

    for i in range(4):
        active &= gcode[:,i]!=0
        mismatch = active & (gcode[:,i]!=bcode[:,i])
        counts[f"step{i+1}_kind_mismatch"] += int(mismatch.sum())
        clipped = mismatch & (b[:,i,12]>0)&(b[:,i,12]<g[:,i,15])
        counts[f"step{i+1}_mismatch_below_guide_min"] += int(clipped.sum())
        values[f"step{i+1}_mismatch_below_guide_min_hitT"].extend(b[clipped,i,12].tolist())
        same = active & ~mismatch
        distance = norm(g[:,i,1:4]-b[:,i,1:4])
        positive = same & (gcode[:,i]>0)
        off = positive&(distance>COLOCATED)
        counts[f"step{i+1}_separated_hit"] += int(off.sum())
        values[f"step{i+1}_hit_error"].extend(distance[positive].tolist())
        if i == 1:
            world_z = b[:,i,3]+camera[2]
            blocker = active & (bcode[:,i]==1) & (np.abs(world_z-NEAR_BLOCKER_Z)<0.0002)
            near = blocker & (b[:,i,12]>0)&(b[:,i,12]<0.001)
            omitted = near & (mismatch|off)
            counts["pass_b_near_blocker"] += int(near.sum())
            counts["matched_near_blocker"] += int((near & ~omitted).sum())
            counts["guide_skips_near_blocker"] += int(omitted.sum())
            counts["guide_reaches_second_pane_after_skip"] += int((omitted&(gcode[:,i]==20)).sum())
            values["near_blocker_hitT"].extend(b[near,i,12].tolist())
            ordinary_blocker = active & (bcode[:,i]==1) & (np.abs(world_z-36572)<0.0002)
            counts["pass_b_gap_blocker"] += int(ordinary_blocker.sum())
            counts["matched_gap_blocker"] += int((ordinary_blocker&same&~off).sum())
            short_dielectric = active&(bcode[:,i]==4)&(b[:,i,12]>0)&(b[:,i,12]<0.001)
            counts["pass_b_short_dielectric_exit"] += int(short_dielectric.sum())
            counts["matched_short_dielectric_exit"] += int((short_dielectric&same&~off).sum())
        active = same & ~off
        if i==3:
            sky = active&(gcode[:,i]==-1)&g_double&b_double
            finite = active&(gcode[:,i]==1)&g_double&b_double
            counts["matched_two_pane_sky"] += int(sky.sum())
            counts["matched_two_pane_finite"] += int(finite.sum())
            values["matched_sky_direction_error"].extend(distance[sky].tolist())
            return sky,finite
        for code in (1,2,4,5):
            counts[OUTCOME[code]] += int((active & (b[:,i,13]==code)).sum())
        active &= b[:,i,13]==3


def panes(ior_first, ior_second):
    return tuple(Pane(nearest,farthest,ior,minimum,maximum)
                 for (nearest,farthest,minimum,maximum),ior in zip(LAYERS,(ior_first,ior_second)))


def blocked(passages):
    # The disposable gray model has only one north face.
    a,b = map(np.asarray,passages[1:3])
    for block in ((-27745,281,36572),(-27743,282,NEAR_BLOCKER_Z)):
        x,y,z = block
        hit = a+(b-a)*((z-a[2])/(b[2]-a[2]))
        if x<=hit[0]<=x+9/16 and y<=hit[1]<=y+1/2:
            return True
    return False


def compare_reference(meta, data, g, sky, finite, counts, values):
    camera = np.asarray(meta["camera"])
    previous_eye = camera-np.asarray(meta["delta"])
    for label, indices in (("sky",np.flatnonzero(sky)),("finite",np.flatnonzero(finite))):
        if not len(indices):
            continue
        indices = indices[np.linspace(0,len(indices)-1,min(96,len(indices)),dtype=int)]
        for i in indices:
            sample, path = data[i],g[i]
            if label=="finite" and abs(path[3,3]+camera[2]-36578)>0.001:
                continue
            slabs = panes(float(path[0,10]),float(path[2,10]))
            target = {"sky":path[3,4:7]} if label=="sky" else {"endpoint":path[3,1:4]+camera}
            current,previous = (transmit(eye,slabs,**target) for eye in (camera,previous_eye))
            if current is None or previous is None:
                counts[f"{label}_inverse_crosses_edge"] += 1
                continue
            if blocked(current[1]) or blocked(previous[1]):
                counts[f"{label}_inverse_occluded"] += 1
                continue
            direction = sample[10:13].astype(float)
            values[f"{label}_inverse_direction_error"].append(float(norm(direction-current[0])))
            hit_points = np.vstack((sample[4:7],path[:3,1:4])) + camera
            values[f"{label}_inverse_interface_error"].append(float(norm(hit_points-current[1]).max()))
            truth = project_motion(meta,current[0],previous[0])
            if truth is not None:
                values[f"{label}_ordinary_mv_error"].append(float(norm(sample[35:37]-truth)))
            if label=="finite":
                viewport = np.asarray(meta["render"])*0.5
                physical = project(meta["cur"],path[3,1:4],1)
                optical = project(meta["cur"],current[0],0)
                if physical is not None and optical is not None:
                    values["finite_endpoint_screen_offset"].append(float(norm((physical[:2]-optical[:2])*viewport)))
                # Isolate the simple paraxial depth proxy used for a single
                # plane pair. The independent finite inverse remains the reference.
                if truth is not None and optical is not None and norm(meta["delta"])>1e-5:
                    depth = path[3,3]-sum((pane.exit-pane.entry)*(1-1/pane.ior) for pane in slabs)
                    virtual = np.asarray(current[0])*depth/current[0][2]
                    proxy = project(meta["prev"],virtual+np.asarray(meta["delta"]),1)
                    if proxy is not None:
                        approximate = (proxy[:2]-optical[:2])*viewport
                        values["finite_translate_baseline_mv_error"].append(float(norm(sample[35:37]-truth)))
                        values["finite_translate_reduced_depth_mv_error"].append(float(norm(approximate-truth)))


def analyze():
    labels = ("two-pane-base","two-pane-packed","two-pane-gap")
    totals = {label:Counter() for label in labels}
    distributions = {label:defaultdict(list) for label in labels}
    matched_pairs = Counter()
    for stage in STAGES:
        arms = [packets(GAME,f"{label}-{stage}") for label in labels]
        assert all(len(arm)==len(arms[0]) and arm for arm in arms), stage
        for paths in zip(*arms):
            frames = [read(path) for path in paths]
            matched_pairs["frames"] += 1
            for label,test in zip(labels[1:],frames[1:]):
                assert paired_pose(frames[0][0],test[0])
                matched_pairs[f"{label}_raw_pixel_difference"] += int(
                    np.any(frames[0][2]!=test[2],axis=-1).sum())
            for label,(m,values,_,_) in zip(labels,frames):
                d = values[values[...,0]>0].astype(float)
                g,b = (d[:,start:start+64].reshape(-1,4,16) for start in (112,176))
                counts, metrics = totals[label],distributions[label]
                counts["direct_entry_pixels"] += len(d)
                camera = np.asarray(m["camera"])
                primary_plane = (d[:,9]<-0.9999)&(np.abs(d[:,6]+camera[2]-LAYERS[0][0])<0.001)
                sky,finite = classify(g,b,primary_plane,camera,counts,metrics)
                counts["applied_two_pane_psr"] += int(((sky|finite)&(d[:,240]>0)).sum())
                counts["two_pane_uses_transmission_mv"] += int(((sky|finite)&(d[:,242]>0)).sum())
                if stage in ("translate","rotate"):
                    compare_reference(m,d,g,sky,finite,counts,metrics)
    assert matched_pairs["frames"]==44
    assert not any(value for key,value in matched_pairs.items() if key.endswith("_raw_pixel_difference"))
    base,packed,gap = (totals[label] for label in labels)
    assert 0<base["guide_skips_near_blocker"]==packed["guide_skips_near_blocker"]
    assert gap["matched_near_blocker"]==packed["pass_b_near_blocker"]
    assert gap["guide_skips_near_blocker"]==0
    assert all(c["pass_b_double"]>0 and c["pass_b_terminal_wrong_medium"]==0 for c in totals.values())
    report = {"paired":dict(matched_pairs),
              **{label:{"counts":dict(totals[label]),
                        "distributions":{key:stats(v) for key,v in distributions[label].items()}}
                 for label in labels}}
    print(json.dumps(report,indent=2))
    (GAME/"results.json").write_text(json.dumps(report,indent=2)+"\n",encoding="utf-8")


if __name__=="__main__":
    analyze()
