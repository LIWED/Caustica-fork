"""Read P2.3a GPU records and compare the finite scene against double-precision optics."""
from collections import Counter, defaultdict
from pathlib import Path
import argparse
import json
import numpy as np
from scipy import ndimage
from scipy.optimize import least_squares

ROOT = Path(__file__).resolve().parents[3] / "build/psr-p23a"
LUMA = np.array([.2126, .7152, .0722], dtype=np.float64)
NEAR_Z, FAR_Z = 36572.0, 36576.0


def packets(game, name):
    return sorted((game/"capture"/name).glob("*.json"))


def read(path):
    m = json.loads(path.read_text("utf-8"))
    _, _, w, h = m["rect"]
    _, _, rw, rh = m["rrRect"]
    raw = path.with_suffix(".bin").read_bytes()
    g, c = m["guideBytes"], m["colorBytes"]
    guides = np.frombuffer(raw, "<f4", count=g//4).reshape(h, w, -1) if g else None
    noisy = np.frombuffer(raw, "<f2", count=c//2, offset=g).reshape(h,w,4)[...,:3]
    rr = np.frombuffer(raw, "<f2", count=m["rrBytes"]//2, offset=g+c).reshape(rh,rw,4)[...,:3]
    return m, guides, noisy, rr


def stats(samples):
    v = np.asarray(samples, dtype=np.float64)
    v = v[np.isfinite(v)]
    if not v.size:
        return {"count":0}
    return dict(count=v.size, p50=float(np.median(v)), p95=float(np.percentile(v,95)), max=float(v.max()))


def unit(v):
    return v / np.linalg.norm(v, axis=-1, keepdims=True)


def snell(d, n, eta):
    cos = -float(d @ n)
    disc = 1 - eta*eta*(1-cos*cos)
    if cos <= 0 or disc < 0:
        return None
    return eta*d + (eta*cos-np.sqrt(disc))*n


def forward(eye, direction, entry, entry_normal, exit, exit_normal, ior):
    if abs(direction @ entry_normal) < 1e-9:
        return None
    t0 = ((entry-eye) @ entry_normal) / (direction @ entry_normal)
    hit0 = eye + t0*direction
    inside = snell(direction, entry_normal, 1/ior)
    if t0 <= 0 or inside is None or abs(inside @ exit_normal) < 1e-9:
        return None
    t1 = ((exit-hit0) @ exit_normal) / (inside @ exit_normal)
    out = snell(inside, exit_normal, ior)
    if t1 <= 0 or out is None:
        return None
    return hit0, hit0 + t1*inside, unit(out)


def inverse(eye, target, entry, n0, exit, n1, ior, seed):
    """Independent SciPy least-squares reference, in slopes along the fixture's Z axis."""
    slopes = seed[:2] / seed[2]

    def residual(slope):
        ray = unit(np.array([slope[0], slope[1], 1.0]))
        path = forward(eye, ray, entry, n0, exit, n1, ior)
        if path is None:
            return np.full(3, 4.0)
        return path[2] - unit(target-path[1])

    result = least_squares(residual, slopes, xtol=1e-12, ftol=1e-12, gtol=1e-12, max_nfev=60)
    if np.linalg.norm(result.fun) > 1e-7:
        return None
    ray = unit(np.array([*result.x, 1.0]))
    return ray, forward(eye, ray, entry, n0, exit, n1, ior)


def project(matrix, v, w):
    q = np.array(matrix).reshape((4,4),order="F") @ np.array([*v,w])
    if q[3] <= 0:
        return None
    return q[:3] / q[3]


def reaches_faces(path, camera):
    # Winding is from the BVH; finite boundaries are from the authored resource pack.
    entry, exit, _ = path
    entry_world, exit_world = entry+camera, exit+camera
    return (abs(entry_world[0]+27743.5) <= 7/16 and abs(entry_world[1]-280.5) <= 7/16
            and abs(exit_world[0]+27743.5) <= 7/16 and abs(exit_world[1]-280.5) <= 7/16)


def visible_target(path, target, camera):
    _, exit, out = path
    if out[2] <= 0:
        return False
    # A one-sided near checker face can hide part of the far wall.
    exit_world, target_world = exit+camera, target+camera
    near_t = (NEAR_Z-exit_world[2])/out[2]
    near_xy = (exit_world + near_t*out)[:2]
    hits_near = near_t > 0 and -27744 <= near_xy[0] <= -27744+9/16 and 280 <= near_xy[1] <= 280.5
    return not (hits_near and target_world[2] > NEAR_Z+0.05)


def classify_history(guide, meta):
    rows = guide[(guide[...,1] == 26) & (guide[...,41] > 0)]
    counts = Counter()
    camera = np.asarray(meta["camera"])
    for row in rows:
        entry, exit = row[42:45].astype(float), row[45:48].astype(float)
        if not reaches_faces((entry,exit,None),camera):
            counts["outsideGlassFace"] += 1
            continue
        inside = snell(unit(row[38:41]),unit(row[7:10]),1/row[28])
        outgoing = None if inside is None else snell(unit(inside),unit(row[16:19]),row[28])
        if outgoing is None or outgoing[2] <= 0:
            counts["unclassified"] += 1
            continue
        position = exit + camera
        near = position + (NEAR_Z-position[2])/outgoing[2]*outgoing
        far = position + (FAR_Z-position[2])/outgoing[2]*outgoing
        near_blocked = -27744 <= near[0] <= -27744+9/16 and 280 <= near[1] <= 280.5
        far_blocked = -27749 <= far[0] <= -27741 and 280 <= far[1] <= 281
        if row[3] == 2 and (near_blocked or far_blocked):
            counts["skyOccluded"] += 1
        elif row[3] == 1 and row[34]+camera[2] > NEAR_Z+0.05 and near_blocked:
            counts["farEndpointOccluded"] += 1
        else:
            counts["unclassified"] += 1
    return counts


def terminal_mismatches(guide, meta):
    same_exit = (guide[...,2]>0)&(guide[...,27]==3)&(guide[...,63]==3)&(guide[...,76]==0)
    both_finite = same_exit&(guide[...,3]==1)&(guide[...,67]==1)
    separation = np.linalg.norm(guide[...,32:35]-guide[...,64:67],axis=-1)
    edges=[]
    camera=np.asarray(meta["camera"])
    edge_x=-27744+9/16
    for row in guide[both_finite & (separation>0.05)]:
        entry_path = unit(row[60:63].astype(float))
        position = row[54:57]+camera
        guide_normal, pass_b_normal = row[16:19], row[57:60]
        edge_delta=[]
        for raw in (guide_normal,pass_b_normal):
            n=unit(raw.astype(float))
            out=snell(entry_path,n,float(row[75]))
            if out is None or out[2] <= 0:
                edge_delta.append(None)
            else:
                origin=position-n*0.0001
                edge_delta.append(float(origin[0]+(NEAR_Z-origin[2])*out[0]/out[2]-edge_x))
        edges.append({"phase":meta["phase"],"equalFirstDirection":bool(np.all(row[22:25]==row[60:63])),
                      "normalMatchesFp16":bool(np.array_equal(guide_normal.astype(np.float16),pass_b_normal)),
                      "guideWorldZ":float(row[34]+camera[2]),"passBWorldZ":float(row[66]+camera[2]),
                      "predictedNearEdgeDeltaWithGuideAndPassBNormal":edge_delta})
    return int(both_finite.sum()), edges


def project_motion(m, incident, previous):
    cur = project(m["cur"], incident, 0)
    prev = project(m["prev"], previous, 0)
    if cur is None or prev is None:
        return None
    return (prev[:2]-cur[:2])*np.asarray(m["render"])/2


def specimen(m, row, control, result):
    camera, delta = np.array(m["camera"]), np.array(m["delta"])
    entry, n0, ray = row[4:7].astype(float), unit(row[7:10]), unit(row[10:13])
    exit, n1, target = row[13:16].astype(float), unit(row[16:19]), row[32:35].astype(float)
    ior = float(row[28])
    path = forward(np.zeros(3),ray,entry,n0,exit,n1,ior)
    reason = int(row[1])
    if path is None:
        result["deterministicClasses"][f"{reason}:current-invalid"] += 1
        return
    result["currentPlaneDistance"].append(float(np.linalg.norm(path[1]-exit)))
    if row[3] == 2:
        # The same direction at infinity has no parallax in homogeneous media.
        previous = ray
        if row[41] > 0:
            actual = project_motion(m, ray, unit(row[38:41]))
            ref = project_motion(m, ray, previous)
            if actual is not None and ref is not None:
                result["skyInversePx"].append(float(np.linalg.norm(actual-ref)))
        if row[2] > 0:
            mv = project_motion(m,ray,previous)
            if mv is not None:
                result["skyMotionPx"].append(float(np.linalg.norm(row[35:37]-mv)))
                result["matchedDirectSkyMotionPx"].append(float(np.linalg.norm(control[35:37]-mv)))
        return
    ref = inverse(-delta,target,entry,n0,exit,n1,ior,ray)
    if ref is None:
        result["deterministicClasses"][f"{reason}:inverse-no-reference"] += 1
        return
    previous, physical = ref
    faces = reaches_faces(physical,camera)
    visible = visible_target(physical,target,camera)
    result["deterministicClasses"][f"{reason}:"+("face-miss" if not faces else "occluded" if not visible else "finite-visible")] += 1
    if row[41] > 0:
        actual = project_motion(m,ray,unit(row[38:41]))
        ref_mv = project_motion(m,ray,previous)
        if actual is not None and ref_mv is not None:
            result["finiteInversePx"].append(float(np.linalg.norm(actual-ref_mv)))
    if row[2] > 0 and faces and visible:
        ref_mv = project_motion(m,ray,previous)
        if ref_mv is not None:
            result["finiteMotionPx"].append(float(np.linalg.norm(row[35:37]-ref_mv)))
            result["matchedDirectFiniteMotionPx"].append(float(np.linalg.norm(control[35:37]-ref_mv)))
        cur = project(m["cur"], row[48:51], 1)
        if cur is not None:
            result["writtenDepthDifference"].append(abs(float(cur[2])-float(row[37])))
        # Local virtual depth is directional for a wedge. Measure apparent parallax
        # along two transverse camera shifts using independent inverse solutions.
        tx = unit(np.cross([0,1,0],ray))
        for axis,label in ((tx,"horizontal"),(np.cross(ray,tx),"vertical")):
            shift = axis*0.005
            a = inverse(-shift,target,entry,n0,exit,n1,ior,ray)
            b = inverse(shift,target,entry,n0,exit,n1,ior,ray)
            if a is None or b is None:
                continue
            slope = float((a[0]-b[0])@axis) / 0.01
            if slope > 0:
                depth = 1/slope
                proxy = np.linalg.norm(row[48:51])
                result[f"proxyRelative{label.title()}"].append(float(proxy/depth-1))


def log_luma(rgb):
    return np.log1p(4*np.maximum(rgb@LUMA,0))


def reference_scores(meta, guide, rr, ref, groups=None):
    mx,my,w,h = meta["rect"]
    rx,ry,rw,rh = meta["rrRect"]
    width,height = meta["rrSize"]
    scale = np.array([width/meta["render"][0],height/meta["render"][1]])
    yy,xx = np.indices((h,w))
    x=(xx+mx+0.5)*scale[0]-0.5
    y=(yy+my+0.5)*scale[1]-0.5
    ref_meta, img = ref
    qx,qy,qw,qh=ref_meta["rect"]
    valid=(x>=qx)&(x<qx+qw-1)&(y>=qy)&(y<qy+qh-1)
    observed=ndimage.map_coordinates(log_luma(rr),(y-ry,x-rx),order=1,mode="nearest")
    oracle=ndimage.map_coordinates(log_luma(img),(y-qy,x-qx),order=1,mode="nearest")
    err=observed-oracle
    detail=err-ndimage.gaussian_filter(err,1.5)
    scores={}
    for tag,subset in (class_masks(guide,meta) if groups is None else groups).items():
        mask=valid&subset
        if mask.sum()<10:
            continue
        # Keep the log-luma detail metric separate from absolute radiance.
        scores[tag]=(float(np.mean(np.abs(err[mask]))),float(np.sqrt(np.mean(detail[mask]**2))))
    return scores


def class_masks(guide,meta):
    paths=(guide[...,0]>0)&(guide[...,27]==3)
    finite=paths&(guide[...,3]==1)
    z=guide[...,34]+meta["camera"][2]
    return {"near":finite&(np.abs(z-NEAR_Z)<0.03),
            "far":finite&(np.abs(z-FAR_Z)<0.03),
            "sky":paths&(guide[...,3]==2)}


def fixture_summary(meta,g):
    glasses=g[...,0]>0
    d=g[glasses]
    counts={"glass":int(glasses.sum()),"wedge":int((d[:,2]>0).sum())}
    counts.update({k:int(v.sum()) for k,v in class_masks(g,meta).items()})
    counts["reason"]={int(k):int(v) for k,v in Counter(d[:,1]).items()}
    paired=(d[:,27]==3)&(d[:,63]==3)
    if not np.any(paired):
        return counts
    q=d[paired]
    angles=np.degrees(np.arccos(np.clip(np.sum(unit(q[:,7:10])*unit(q[:,16:19]),axis=1),-1,1)))
    incid=np.degrees(np.arccos(np.clip(-np.sum(unit(q[:,60:63])*unit(q[:,57:60]),axis=1),-1,1)))
    counts.update(entryNormal=np.median(q[:,7:10],axis=0).tolist(),
                  exitNormal=np.median(q[:,16:19],axis=0).tolist(),
                  passBExitNormal=np.median(q[:,57:60],axis=0).tolist(),ior=float(np.median(q[:,75])),
                  separation=stats(angles),exitIncidence=stats(incid),
                  passBBranches={int(k):int(v) for k,v in Counter(q[:,76]).items()},
                  exitDistance=stats(np.linalg.norm(q[:,13:16]-q[:,54:57],axis=-1)),
                  originDistance=stats(np.linalg.norm(q[:,19:22]-q[:,71:74],axis=-1)),
                  firstRayDirection=stats(np.linalg.norm(q[:,22:25]-q[:,60:63],axis=-1)),
                  maskMin=[np.unique(q[:,26]).tolist(),np.unique(q[:,25]).tolist(),np.unique(q[:,77]).tolist()])
    b=(q[:,76]==0)&(q[:,3]==q[:,67])&(q[:,67]>0)
    finite=b&(q[:,67]==1); sky=b&(q[:,67]==2)
    counts["transmittedEndpointDistance"]=stats(np.linalg.norm(q[finite,32:35]-q[finite,64:67],axis=-1))
    counts["transmittedSkyDirectionDifference"]=stats(np.linalg.norm(q[sky,32:35]-q[sky,64:67],axis=-1))
    return counts


def sweep():
    index=1.52
    critical=float(np.degrees(np.arcsin(1/index)))
    def sample(angle):
        t=np.radians(angle)
        incident=np.array([0.,0.,1.])
        normal=np.array([-np.sin(t),0.,-np.cos(t)])
        outgoing=snell(incident,normal,index)
        c0,c1=np.cos(t),(-outgoing@normal if outgoing is not None else 0)
        s=(index*c0-c1)/(index*c0+c1) if outgoing is not None else 1
        p=(c0-index*c1)/(c0+index*c1) if outgoing is not None else 1
        return {"angle":angle,"transmits":outgoing is not None,"exitFresnel":float((s*s+p*p)/2),
                "passesNormalGate":bool(c0<.9999)}
    angles=[0.01,0.80,0.82,22.5,41.0,critical-0.001,critical+0.001,45,90]
    return {"ior":index,"critical":critical,"normalGate":float(np.degrees(np.arccos(.9999))),
            "centerRay":[sample(a) for a in angles]}


def compare(game):
    phases=("hold","translate","rotate","settle")
    controls={t:packets(game,"direct-"+t) for t in phases}
    out={"reasons":{},"coverage":{},"matching":{},"geometry":{},"quality":{},"angleSweep":sweep()}
    references={}
    for i in range(3):
        samples=[read(path) for path in packets(game,"reference-"+str(i))]
        if samples:
            assert len({tuple(q[0]["camera"]) for q in samples})==1
            references[i]=(samples[0][0],np.mean([q[2].astype(np.float32) for q in samples],axis=0))
            out.setdefault("referenceFrames",{})[i]=len(samples)
    for label in ("direct","wedge","wedge-tir"):
        counts=Counter()
        covered=Counter()
        stage_scores={}
        paired_frames=total_frames=equal_pixels=total_pixels=0
        analytical=defaultdict(list)
        analytical["deterministicClasses"]=Counter()
        historical=Counter()
        compared_terminals=0
        terminal_edges=[]
        for stage in phases:
            treatment=packets(game,label+"-"+stage)
            scores=defaultdict(list)
            assert len(treatment)==len(controls[stage]), (label,stage,len(treatment))
            for a,b in zip(controls[stage],treatment):
                original,cur=read(a),read(b)
                m,g,noisy,rr=cur
                total_frames+=1
                if all(m[k]==original[0][k] for k in ("camera","cur","prev","jitter","phase","delta")):
                    paired_frames+=1
                    equal_pixels+=int(np.all(noisy==original[2],axis=-1).sum())
                    total_pixels+=noisy.shape[0]*noisy.shape[1]
                valid=g[...,0]>0
                for key,sub in class_masks(g,m).items():
                    covered[key]+=int(sub.sum())
                    covered[key+"Applied"]+=int((sub & (g[...,2]>0)).sum())
                counts.update(g[...,1][valid].astype(int))
                if label!="direct":
                    historical.update(classify_history(g,m))
                    n,edges=terminal_mismatches(g,m)
                    compared_terminals+=n
                    terminal_edges.extend(edges)
                if label!="direct" and m["phase"] in (45,50,55,57,60,64,68,73,83):
                    flags=valid&(g[...,27]==3)&(g[...,3]>0)&(np.linalg.norm(g[...,29:32],axis=-1)>0.5)
                    subset=g[flags]
                    baseline=original[1][flags]
                    if len(subset):
                        selection=np.linspace(0,len(subset)-1,16,dtype=int)
                        for i in selection:
                            specimen(m,subset[i],baseline[i],analytical)
                        for reason in (25,26,32):
                            failures=np.flatnonzero(subset[:,1]==reason)
                            for i in failures[:8]:
                                specimen(m,subset[i],baseline[i],analytical)
                ref_id=0 if stage in ("hold","settle") else (1 if stage=="translate" else 2)
                if ref_id in references:
                    ref=references[ref_id]
                    if m["camera"]==ref[0]["camera"] and m["cur"]==ref[0]["cur"]:
                        for key,value in reference_scores(m,g,rr,ref).items():
                            scores[key].append(value)
                if m["phase"]==45:
                    out.setdefault("fixture",{})[label]=fixture_summary(m,g)
            stage_scores[stage]={k:{"frames":len(v),"absLogLuma":float(np.median(np.array(v)[:,0])),
                                   "detailRms":float(np.median(np.array(v)[:,1]))} for k,v in scores.items()}
        out["reasons"][label]={int(k):int(v) for k,v in counts.items()}
        out["coverage"][label]=dict(covered)
        out["matching"][label]={"frames":total_frames,"exact":paired_frames,
                                "identicalNoisyPixels":equal_pixels/max(1,total_pixels)}
        out["quality"][label]=stage_scores
        out["geometry"][label]={k:dict(v) if k=="deterministicClasses" else stats(v) for k,v in analytical.items()}
        out["geometry"][label].update(historyFallback=dict(historical), matchedTransmittedTerminals=compared_terminals,
                                         terminalEdgeMismatches=terminal_edges)
    return out


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("mode",choices=("preflight","replay","retry","prism","aligned","observed","integer","direction"))
    args=parser.parse_args()
    game=ROOT/("run-wedge-"+args.mode)
    if args.mode=="preflight":
        data=packets(game,"preflight")
        if not data:
            raise SystemExit("No preflight packets")
        m,g,_,_=read(data[0])
        result=fixture_summary(m,g)
    else:
        result=compare(game)
        if args.mode in ("prism","aligned","observed","integer","direction"):
            assert result["referenceFrames"]=={0:24,1:24,2:24}, "Incomplete no-RR reference"
            for arm in ("direct","wedge","wedge-tir"):
                assert result["matching"][arm]["exact"]==44, f"Incomplete phase match for {arm}"
                assert 22.4 < result["fixture"][arm]["separation"]["p50"] < 22.6, "Sloped exit not in the BVH"
                assert all(result["coverage"][arm][key]>0 for key in ("near","far","sky")), "Missing optical target"
    (game/"results.json").write_text(json.dumps(result,indent=2),"utf-8")
    print(json.dumps(result,indent=2))
