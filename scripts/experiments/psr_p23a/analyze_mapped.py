"""Separate physical mapped-glass changes, bias, and RR history effects."""
from collections import defaultdict
import json
import re

import numpy as np

from analyze import ROOT, packets, read, reference_scores, stats

GAME = ROOT.with_name("psr-p24")/"run-wedge-mapped"
STAGES = ("hold","translate","rotate","settle")


def entry_sample(g):
    return (g[...,0]>0) & (g[...,110]>0) & (np.linalg.norm(g[...,104:107],axis=-1)>0.5)


def paired_pose(a,b):
    return all(a[key]==b[key] for key in ("phase","camera","cur","prev","jitter","delta"))


def exit_face(points, camera):
    local = points + camera - np.array([-27744,280,36570])
    return np.argmin(np.abs(np.concatenate([local,local-1],axis=1)),axis=1)


def refract_batch(direction, normal, ratio):
    normal = normal / np.linalg.norm(normal,axis=1,keepdims=True)
    cosines = -np.sum(direction*normal,axis=1)
    radicand = 1-ratio**2*(1-cosines**2)
    outgoing = ratio[:,None]*direction+(ratio*cosines-np.sqrt(np.maximum(radicand,0)))[:,None]*normal
    return outgoing/np.linalg.norm(outgoing,axis=1,keepdims=True),radicand>0


def history_matches(current, previous, masks, atlas):
    m,g = current
    n,h = previous
    if m["frame"]!=n["frame"]+1:
        return None
    valid, old_valid = masks
    y,x=np.indices(g.shape[:2])
    j=np.array(m["jitter"])-n["jitter"]
    px=np.rint(x+g[...,35]+j[0])
    py=np.rint(y+g[...,36]+j[1])
    indexable=np.isfinite(px)&np.isfinite(py)&(px>=0)&(py>=0)&(px<h.shape[1])&(py<h.shape[0])
    past_x=np.clip(np.where(indexable,px,0).astype(int),0,h.shape[1]-1)
    past_y=np.clip(np.where(indexable,py,0).astype(int),0,h.shape[0]-1)
    chosen=valid&indexable&old_valid[past_y,past_x]
    old=h[past_y,past_x]
    # Restrict the observation to rays reaching the same static entry face.
    chosen&=np.sum(g[...,104:107]*old[...,104:107],axis=-1)>0.999
    # A reprojected surface pixel need not correspond to the same terminal.
    # Count how often the guide points at a different sampled normal.
    g,h=g[chosen].astype(float),old[chosen].astype(float)
    uv=np.linalg.norm((g[:,107:109]-h[:,107:109])*atlas,axis=-1)
    dot=np.sum(g[:,7:10]*h[:,7:10],axis=-1)/(
        np.linalg.norm(g[:,7:10],axis=-1)*np.linalg.norm(h[:,7:10],axis=-1))
    optical_angle=np.degrees(np.arccos(np.clip(dot,-1,1)))
    return uv,optical_angle


def references(game):
    refs={}
    for mode in ("flat","mapped"):
        for anchor in range(3):
            frames=[read(p) for p in packets(game,f"reference-{mode}-{anchor}")]
            assert len(frames)==24 and len({tuple(r[0]["camera"]) for r in frames})==1
            refs[mode,anchor]=(frames[0][0],np.mean([r[2].astype(np.float32) for r in frames],axis=0))
    return refs


def metrics(game=GAME):
    refs=references(game)
    log=(game/"stdout.log").read_text("utf-8")
    sizes=re.findall(r"Created: (\d+)x(\d+)x\d+ minecraft:textures/atlas/blocks.png-atlas",log)
    assert sizes, "Missing block atlas size"
    atlas=np.array(sizes[-1],dtype=float)
    arms=("flat","mapped","mapped-reset")
    result={}
    for arm in arms:
        summary=defaultdict(list)
        quality=defaultdict(list)
        pairs=same_raw_pixels=raw_pixels=physically_changed=0
        tir_exits=finite_transmissions=0
        terminal_jumps=close_face_jumps=0
        for stage in STAGES:
            previous=None
            candidates=packets(game,f"{arm}-{stage}")
            control=packets(game,"mapped-"+stage)
            assert len(candidates)==len(control)
            for path,other in zip(candidates,control):
                m,g,raw,rr=read(path)
                n,h,mapped_raw,_=read(other)
                assert paired_pose(m,n)
                same=np.all(raw==mapped_raw,axis=-1)
                pairs+=1
                same_raw_pixels+=int(same.sum())
                raw_pixels+=same.size
                sampled=entry_sample(g)
                common=sampled&entry_sample(h)
                physically_changed+=int((common&~same).sum())
                chosen=g[sampled].astype(float)
                real_n=chosen[:,104:107]
                a_bias=chosen[:,19:22]-chosen[:,4:7]
                b_bias=chosen[:,71:74]-chosen[:,4:7]
                for label,bias in (("guide",a_bias),("passB",b_bias)):
                    traced=np.linalg.norm(bias,axis=-1)<0.002
                    normal_bias=np.sum(bias[traced]*real_n[traced],axis=1)
                    tangent=bias[traced]-normal_bias[:,None]*real_n[traced]
                    summary[f"{label}NormalClearance"].extend((-normal_bias).tolist())
                    summary[f"{label}TangentOffset"].extend(np.linalg.norm(tangent,axis=-1).tolist())
                summary["opticalVsGeometricEntryAngle"].extend(np.degrees(np.arccos(np.clip(
                    np.sum(chosen[:,7:10]*real_n,axis=1),-1,1))).tolist())
                summary["exitHitDistance"].extend(np.linalg.norm(chosen[:,13:16]-chosen[:,54:57],axis=1).tolist())
                only_finite=(chosen[:,76]==0)&(chosen[:,3]==1)&(chosen[:,67]==1)&(chosen[:,63]==3)
                finite_transmissions+=int(only_finite.sum())
                tir_exits+=int(((chosen[:,76]==2)&(chosen[:,63]==3)).sum())
                finite=chosen[only_finite]
                terminal_distance=np.linalg.norm(finite[:,32:35]-finite[:,64:67],axis=1)
                summary["finiteConcordance"].extend(terminal_distance.tolist())
                jump=terminal_distance>0.05
                terminal_jumps+=int(jump.sum())
                close=np.linalg.norm(finite[:,13:16]-finite[:,54:57],axis=1)<0.001
                camera=np.array(m["camera"])
                same_face=exit_face(finite[:,13:16],camera)==exit_face(finite[:,54:57],camera)
                witnesses=finite[jump&close&same_face]
                close_face_jumps+=len(witnesses)
                if len(witnesses):
                    hypothetical, transmits=refract_batch(witnesses[:,22:25],witnesses[:,57:60],witnesses[:,75])
                    guide=witnesses[:,29:32]
                    guide/=np.linalg.norm(guide,axis=1,keepdims=True)
                    b=witnesses[:,68:71]
                    summary["jumpOutgoingError"].extend(np.linalg.norm(guide-b,axis=1).tolist())
                    summary["jumpErrorWithPassBExitNormal"].extend(np.linalg.norm(hypothetical[transmits]-b[transmits],axis=1).tolist())
                hist=history_matches((m,g),previous,(sampled,entry_sample(previous[1])),atlas) if previous is not None else None
                previous=(m,g)
                if hist is not None:
                    summary[f"{stage}HistoryAtlasTexels"].extend(hist[0].tolist())
                    summary[f"{stage}HistoryNormalAngle"].extend(hist[1].tolist())
                anchor=0 if stage in ("hold","settle") else 1 if stage=="translate" else 2
                ref=refs["flat" if arm=="flat" else "mapped",anchor]
                if m["camera"]==ref[0]["camera"] and m["cur"]==ref[0]["cur"]:
                    for key,value in reference_scores(m,g,rr,ref,{"glass":sampled}).items():
                        quality[stage+"-"+key].append(value)
        assert pairs==44 and len(summary["guideNormalClearance"])>100
        result[arm]={"frames":pairs,"shareRawWithMapped":same_raw_pixels/raw_pixels,
                     "sameEntryPixelsWithChangedRadiance":physically_changed,
                     "passBTirExits":tir_exits,"matchedFinitePaths":finite_transmissions,"blockAtlas":atlas.tolist(),
                     "finiteTerminalJumps":terminal_jumps,"jumpsOnSameCloseExitFace":close_face_jumps,
                     "geometry":{k:stats(v) for k,v in summary.items()},
                     "quality":{k:{"frames":len(v),"logLumaMae":float(np.median(np.array(v)[:,0])),
                                   "detailRms":float(np.median(np.array(v)[:,1]))} for k,v in quality.items()}}
    (game/"results.json").write_text(json.dumps(result,indent=2),"utf-8")
    return result


if __name__=="__main__":
    print(json.dumps(metrics(),indent=2))
