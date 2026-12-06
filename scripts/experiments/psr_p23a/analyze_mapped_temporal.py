"""Estimate same-terminal history on locally coherent measured optical paths."""
import argparse
from collections import Counter, defaultdict
import json

import numpy as np
from scipy import ndimage
from scipy.spatial import cKDTree

from analyze import ROOT, log_luma, packets, read, reference_scores, stats
from analyze_mapped import STAGES, entry_sample
from analyze_mapped_reflect import GAME

PROFILE = GAME.with_name("run-wedge-mapped-exit-reflect-origin")
OUT = ROOT.with_name("psr-p24e")/"history-analysis.json"
GRID = OUT.parent/"run-wedge-mapped-exit-reflect-history"
MOTION = OUT.parent/"run-wedge-mapped-exit-reflect-motion"


def norm(v):
    return np.linalg.norm(v,axis=-1)


def cross2(a,b):
    return a[...,0]*b[...,1]-a[...,1]*b[...,0]


def finite_targets(meta, guides):
    points=guides[...,64:67].astype(float)+np.asarray(meta["camera"])
    z=points[...,2]
    near=np.abs(z-36572)<0.002
    far=np.abs(z-36576)<0.002
    valid=(entry_sample(guides)&(guides[...,63]==3)&(guides[...,76]==0)&(guides[...,3]==1)
           &(guides[...,67]==1)&(guides[...,158]==0)&(norm(guides[...,32:35]-guides[...,64:67])<0.002))
    return points, np.where(valid&near,1,np.where(valid&far,2,0))


def corners(image):
    return image[:-1,:-1],image[:-1,1:],image[1:,:-1],image[1:,1:]


class HistoryCells:
    """Bilinear maps from previous input screen cells to observed terminal points."""

    def __init__(self, meta, guides, scale=1):
        self.scale=scale
        positions, targets=finite_targets(meta,guides)
        p00,p10,p01,p11=corners(positions)
        t00,t10,t01,t11=corners(targets)
        face,face10,face01,face11=corners(guides[...,146:149])
        same_exit=(np.sum(face*face10,axis=-1)>0.999)&(np.sum(face*face01,axis=-1)>0.999)&(np.sum(face*face11,axis=-1)>0.999)
        usable=(t00!=0)&(t00==t10)&(t00==t01)&(t00==t11)&same_exit
        du=p10[...,:2]-p00[...,:2]
        dv=p01[...,:2]-p00[...,:2]
        bend=p11[...,:2]-p10[...,:2]-p01[...,:2]+p00[...,:2]
        ulen,vlen=norm(du),norm(dv)
        det=cross2(du,dv)
        # Reject near-singular cells, folds, and quadrilaterals whose fourth
        # vertex does not agree with a locally smooth mapping.
        for u,v in ((du,dv),(du,dv+bend),(du+bend,dv),(du+bend,dv+bend)):
            usable&=(det*cross2(u,v)>0)&(np.abs(cross2(u,v))>0.2*norm(u)*norm(v))
        usable&=(norm(bend)<0.25*np.minimum(ulen,vlen))&(np.maximum(ulen,vlen)<4*np.minimum(ulen,vlen))
        usable&=(np.maximum(ulen,vlen)<0.4)
        self.y,self.x=np.nonzero(usable)
        self.camera=np.asarray(meta["camera"])
        self.xy=p00[usable,:2]
        self.du=du[usable]
        self.dv=dv[usable]
        self.bend=bend[usable]
        self.centers=(p00[usable]+p01[usable]+p10[usable]+p11[usable])/4
        if len(self.centers):
            self.tree=cKDTree(self.centers)
            self.radius=max(norm(p[usable]-self.centers).max() for p in (p00,p10,p01,p11))+0.002

    def invert(self, points, current_guides, previous_guides, current_camera, entry_projection, window=6):
        size=len(points)
        positions=np.zeros((size,2))
        normals=np.zeros((size,3))
        atlas_uv=np.zeros((size,2))
        interfaces=np.zeros((size,6))
        if not len(self.centers):
            return np.zeros(size,dtype=bool),np.zeros(size,dtype=bool),positions,normals,atlas_uv,interfaces
        neighborhoods=self.tree.query_ball_point(points,self.radius)
        count=np.array([len(q) for q in neighborhoods])
        if count.sum()==0:
            return np.zeros(size,dtype=bool),np.zeros(size,dtype=bool),positions,normals,atlas_uv,interfaces
        query=np.repeat(np.arange(size),count)
        cell=np.concatenate(neighborhoods).astype(int)
        start,u,v,bend=self.xy[cell],self.du[cell],self.dv[cell],self.bend[cell]
        delta=points[query,:2]-start
        det=cross2(u,v)
        x=cross2(delta,v)/det
        y=cross2(u,delta)/det
        # Limit iterates outside the cell so a poor initial candidate cannot
        # overflow or jump to an unrelated branch.
        regular=(x>=-0.5)&(x<=1.5)&(y>=-0.5)&(y<=1.5)
        x=np.clip(x,-0.5,1.5)
        y=np.clip(y,-0.5,1.5)
        for _ in range(4):
            residual=u*x[:,None]+v*y[:,None]+bend*(x*y)[:,None]-delta
            dx,dy=u+bend*y[:,None],v+bend*x[:,None]
            det=cross2(dx,dy)
            good=np.abs(det)>1e-10
            regular&=good
            det=np.where(good,det,1.0)
            x=np.clip(x-cross2(residual,dy)/det,-0.5,1.5)
            y=np.clip(y-cross2(dx,residual)/det,-0.5,1.5)
        residual=norm(u*x[:,None]+v*y[:,None]+bend*(x*y)[:,None]-delta)
        inside=regular&(x>=-0.0005)&(x<=1.0005)&(y>=-0.0005)&(y<=1.0005)&(residual<0.0005)
        inside&=np.abs(self.centers[cell,2]-points[query,2])<0.002
        q,c,x,y=query[inside],cell[inside],x[inside],y[inside]
        px=(self.x[c]+x+0.5)/self.scale-0.5
        py=(self.y[c]+y+0.5)/self.scale-0.5
        # A remote optical branch may reach the same endpoint even when it
        # is the only one sampled in this frame. Compare the two glass
        # intersections and the projected actual entry point, independently
        # of the Guide reprojection being measured.
        cy,cx=self.y[c],self.x[c]
        xcol,ycol=x[:,None],y[:,None]
        weights=((1-xcol)*(1-ycol),xcol*(1-ycol),(1-xcol)*ycol,xcol*ycol)
        offsets=((0,0),(0,1),(1,0),(1,1))
        near_branch=entry_projection[0][q]&(norm(np.stack([px,py],axis=-1)-entry_projection[1][q])<window)
        for lo,hi,limit in ((4,7,0.06),(54,57,0.09)):
            point=sum(weight*previous_guides[cy+dy,cx+dx,lo:hi] for weight,(dy,dx) in zip(weights,offsets))
            near_branch&=norm(point+self.camera-current_guides[q,lo:hi]-current_camera)<limit
        near_branch&=np.sum(previous_guides[cy,cx,146:149]*current_guides[q,146:149],axis=-1)>0.999
        q,c,x,y,px,py=(a[near_branch] for a in (q,c,x,y,px,py))
        min_x=np.full(size,np.inf)
        min_y=np.full(size,np.inf)
        max_x=np.full(size,-np.inf)
        max_y=np.full(size,-np.inf)
        for f,ix,iy in ((np.minimum,min_x,min_y),(np.maximum,max_x,max_y)):
            f.at(ix,q,px)
            f.at(iy,q,py)
        found=np.isfinite(min_x)
        ambiguous=found&((max_x-min_x>0.15)|(max_y-min_y>0.15))
        accepted=found&~ambiguous
        # Take one deterministic inverse for each accepted target. When cells
        # overlap at a shared edge, their screen positions agree by the test.
        _,first=np.unique(q,return_index=True)
        first=first[accepted[q[first]]]
        q,c,x,y=q[first],c[first],x[first],y[first]
        cy,cx=self.y[c],self.x[c]
        positions[q]=(np.stack([cx+x,cy+y],axis=-1)+0.5)/self.scale-0.5
        for output,lanes in ((normals,slice(7,10)),(atlas_uv,slice(107,109)),
                             (interfaces[:,:3],slice(4,7)),(interfaces[:,3:],slice(54,57))):
            p00=previous_guides[cy,cx,lanes]
            p10=previous_guides[cy,cx+1,lanes]
            p01=previous_guides[cy+1,cx,lanes]
            p11=previous_guides[cy+1,cx+1,lanes]
            xcol=x[:,None]
            ycol=y[:,None]
            output[q]=(1-ycol)*((1-xcol)*p00+xcol*p10)+ycol*((1-xcol)*p01+xcol*p11)
        return accepted,ambiguous,positions,normals,atlas_uv,interfaces


def project_screen(matrix, vectors, w, size, origin, jitter):
    transform=np.array(matrix).reshape(4,4,order="F")
    clip=np.column_stack([vectors,np.full(len(vectors),w)])@transform.T
    valid=clip[:,3]>0
    xy=np.zeros((len(vectors),2))
    xy[valid]=(clip[valid,:2]/clip[valid,3:4]*0.5+0.5)*size-0.5-origin-jitter
    return valid,xy


def reference_error(meta, g, rr, ref):
    x0,y0,w,h=meta["rect"]
    rx,ry,rw,rh=meta["rrRect"]
    scale=np.asarray(meta["rrSize"])/np.asarray(meta["render"])
    yy,xx=np.indices((h,w))
    x=(xx+x0+0.5)*scale[0]-0.5
    y=(yy+y0+0.5)*scale[1]-0.5
    rm,pixels=ref
    qx,qy,qw,qh=rm["rect"]
    valid=(x>=qx)&(x<qx+qw-1)&(y>=qy)&(y<qy+qh-1)
    observed=ndimage.map_coordinates(log_luma(rr),(y-ry,x-rx),order=1,mode="nearest")
    expected=ndimage.map_coordinates(log_luma(pixels),(y-qy,x-qx),order=1,mode="nearest")
    residual=observed-expected
    detail=residual-ndimage.gaussian_filter(residual,1.5)
    return valid, detail


def reference(profile,arm,anchor):
    frames=[read(p) for p in packets(profile,f"reference-{arm}-{anchor}")]
    assert len(frames)==24
    return frames[0][0],np.mean([f[2].astype(np.float32) for f in frames],axis=0)


def evidence(profile=PROFILE,arm="reflect-origin"):
    counts=Counter()
    measures=defaultdict(list)
    previous=None
    for stage in STAGES:
        for path in packets(profile,arm+"-"+stage):
            m,g,_,_=read(path)
            old=previous
            previous=(m,g)
            if old is None:
                continue
            n,h=old
            if m["frame"]!=n["frame"]+1:
                continue
            assert m["prev"]==n["cur"]
            points,targets=finite_targets(m,g)
            active=targets!=0
            yy,xx=np.nonzero(active)
            cells=HistoryCells(n,h)
            current=g[active].astype(float)
            entry_projection=project_screen(n["cur"],current[:,4:7]+np.asarray(m["delta"]),1,
                    np.asarray(n["render"]),np.asarray(n["rect"][:2]),np.asarray(n["jitter"]))
            valid,ambiguous,history,_,_,_=cells.invert(points[active],current,h,np.asarray(m["camera"]),entry_projection)
            counts["pairs"]+=1
            counts["current_candidates"]+=len(yy)
            counts["ambiguous"]+=int(ambiguous.sum())
            counts["unresolved"]+=int((~valid&~ambiguous).sum())
            counts["locally_unique"]+=int(valid.sum())
            if not np.any(valid) or np.linalg.norm(m["delta"])>1e-5:
                continue
            yy,xx=yy[valid],xx[valid]
            history=history[valid]
            current=g[yy,xx].astype(float)
            coordinates=np.stack([xx,yy],axis=1)
            jitter=np.asarray(m["jitter"])-np.asarray(n["jitter"])
            guide=coordinates+current[:,35:37]+jitter
            good,exact=project_screen(n["cur"],current[:,10:13],0,np.asarray(n["render"]),
                                      np.asarray(n["rect"][:2]),np.asarray(n["jitter"]))
            measures["control_reference_error"].extend(norm(exact[good]-history[good]).tolist())
            measures["control_guide_error"].extend(norm(exact[good]-guide[good]).tolist())
    outcome={k:stats(v) for k,v in measures.items()}
    return {"coverage":dict(counts),
            "passes_control":outcome["control_reference_error"]["p95"]<0.15,
            "metrics":outcome}


def dense_eye(eye):
    files=packets(GRID,f"history-eye-{eye}")
    assert len(files)==32
    merged=None
    seen=Counter()
    for path in files:
        m,g,_,_=read(path)
        if merged is None:
            merged=np.zeros((g.shape[0]*4,g.shape[1]*4,g.shape[2]),dtype=np.float32)
            anchor=m
        assert m["camera"]==anchor["camera"] and m["cur"]==anchor["cur"]
        slot=m["phase"]&15
        dx,dy=slot&3,slot>>2
        assert np.allclose(m["jitter"],[(dx+0.5)/4-0.5,(dy+0.5)/4-0.5],rtol=0,atol=1e-8)
        seen[slot]+=1
        _,targets=finite_targets(m,g)
        valid=targets!=0
        merged[dy::4,dx::4][valid]=g[valid]
    assert len(seen)==16 and all(v==2 for v in seen.values())
    return anchor,merged,HistoryCells(anchor,merged,scale=4)


def dense_match(source, target, points, current):
    m=source
    n,grid,cells=target
    delta=np.asarray(m["camera"])-np.asarray(n["camera"])
    projection=project_screen(n["cur"],current[:,4:7]+delta,1,np.asarray(n["render"]),
                              np.asarray(n["rect"][:2]),np.zeros(2))
    return cells.invert(points,current,grid,np.asarray(m["camera"]),projection,window=1.6)


def measured_translation():
    eye=[dense_eye(k) for k in range(3)]
    m,g,_,rr=next(frame for path in packets(PROFILE,"reflect-origin-translate")
                  for frame in [read(path)] if frame[0]["phase"]==58)
    assert np.allclose(m["camera"],eye[2][0]["camera"],rtol=0,atol=1e-6)
    assert np.allclose(np.asarray(m["camera"])-m["delta"],eye[0][0]["camera"],rtol=0,atol=1e-6)
    assert m["prev"]==eye[0][0]["cur"]
    endpoints,target=finite_targets(m,g)
    source_mask=target!=0
    points=endpoints[source_mask]
    current=g[source_mask].astype(float)
    y,x=np.nonzero(source_mask)
    exact=np.stack([x,y],axis=-1)+np.asarray(m["jitter"])
    counts={"current_transmitted_pixels":len(points)}
    valid,ambiguous,position,normal,uv,geometry=dense_match(m,eye[2],points,current)
    static_error=norm(position[valid]-exact[valid])
    accepted=valid&(norm(position-exact)<=0.15)
    ids=np.flatnonzero(accepted)
    counts.update(same_eye_candidates=int(valid.sum()),same_eye_ambiguous=int(ambiguous.sum()),
                  same_eye_calibrated=len(ids))

    def follow(source, target, ids, rays):
        ok,_,pix,normals,tex,geom=dense_match(source,target,points[ids],rays)
        rays=rays[ok].copy()
        rays[:,4:7],rays[:,54:57]=geom[ok,:3],geom[ok,3:]
        rays[:,7:10],rays[:,107:109]=normals[ok],tex[ok]
        return ids[ok],rays,pix[ok]

    rays=current[ids].copy()
    source=m
    for i in (1,0):
        ids,rays,pix=follow(source,eye[i],ids,rays)
        source=eye[i][0]
        counts[f"tracked_eye_{i}"]=len(ids)
    backward_ids,backward_rays,history=ids.copy(),rays.copy(),pix.copy()
    for i in (1,2):
        ids,rays,pix=follow(source,eye[i],ids,rays)
        source=eye[i][0]
    closed=norm(pix-exact[ids])<=0.15
    counts.update(reverse_paths=len(ids),roundtrip_closed=int(closed.sum()))
    ids=ids[closed]
    selected=np.searchsorted(backward_ids,ids)
    history=history[selected]
    old=backward_rays[selected]
    current=current[ids]
    guide=exact[ids]+current[:,35:37]
    error=norm(guide-history)
    dot=np.sum(current[:,7:10]*old[:,7:10],axis=-1)/(norm(current[:,7:10])*norm(old[:,7:10]))
    viewport=np.asarray(m["render"])
    rect=np.asarray(m["rect"][:2])
    eye_delta=np.asarray(m["delta"])
    entry_present,entry_history=project_screen(m["prev"],current[:,4:7]+eye_delta,1,viewport,rect,np.zeros(2))
    endpoint_prev,endpoint_history=project_screen(m["prev"],current[:,64:67]+eye_delta,1,viewport,rect,np.zeros(2))
    endpoint_valid,endpoint_current=project_screen(m["cur"],current[:,64:67],1,viewport,rect,np.zeros(2))
    endpoint_ok=endpoint_prev&endpoint_valid
    endpoint_flow=exact[ids]+endpoint_history-endpoint_current
    measures={"same_eye_reference_error":stats(static_error),"closed_roundtrip_error":stats(norm(pix[closed]-exact[ids])),
              "guide_reprojection_error":stats(error),"reference_mv":stats(norm(history-exact[ids])),
              "guide_mv":stats(norm(current[:,35:37])),
              "entry_projection_error":stats(norm(entry_history[entry_present]-history[entry_present])),
              "unrefracted_endpoint_mv_error":stats(norm(endpoint_flow[endpoint_ok]-history[endpoint_ok])),
              "tracked_uv_change_texels":stats(norm(current[:,107:109]-old[:,107:109])*2048),
              "tracked_normal_change_degrees":stats(np.degrees(np.arccos(np.clip(dot,-1,1))))}
    ref=reference(PROFILE,"reflect-origin",1)
    assert m["camera"]==ref[0]["camera"] and m["cur"]==ref[0]["cur"]
    good,detail=reference_error(m,g,rr,ref)
    values=detail[y[ids],x[ids]]
    valid=good[y[ids],x[ids]]
    strata={}
    for label,band in (("under_quarter",error<0.25),("quarter_to_one",(error>=0.25)&(error<1)),("over_one",error>=1)):
        sample=values[valid&band]
        strata[label]={"count":len(sample),"detail_rms":float(np.sqrt(np.mean(sample**2))) if len(sample) else None}
    report={"coverage":counts,"metrics":measures,"rr_detail":strata}
    if OUT.with_name("entry-motion.json").is_file():
        baseline,fallback=(next(frame for path in packets(MOTION,arm+"-translate")
                           for frame in [read(path)] if frame[0]["phase"]==58)
                           for arm in ("history-legacy","history-entry"))
        for meta,_,_,_ in (baseline,fallback):
            assert all(meta[k]==m[k] for k in ("camera","jitter","cur","prev"))
        a,b=baseline[1],fallback[1]
        _,known=finite_targets(baseline[0],a)
        yy,xx=y[ids],x[ids]
        measured=(known[yy,xx]!=0)&(b[yy,xx,177]>0)&(norm(a[yy,xx,64:67]-current[:,64:67])<0.001)
        measured&=norm(b[yy,xx,64:67]-current[:,64:67])<0.001
        report["measured_motion_ab"]={arm:stats(norm(exact[ids][measured]+g[yy[measured],xx[measured],35:37]-history[measured]))
                                      for arm,g in (("legacy",a),("entry",b))}
    return report


def motion_replay():
    refs={i:reference(MOTION,"history-legacy",i) for i in range(3)}
    counts=Counter()
    scores=defaultdict(list)
    for stage in STAGES:
        original=packets(MOTION,"history-legacy-"+stage)
        trial=packets(MOTION,"history-entry-"+stage)
        assert len(original)==len(trial) and len(trial)>0
        for path,next_path in zip(original,trial):
            m,g,raw,rr=read(path)
            n,h,new,reprojected=read(next_path)
            assert all(m[k]==n[k] for k in ("phase","camera","jitter","delta","cur","prev"))
            mask=h[...,177]>0
            mv_changed=np.any(g[...,35:37]!=h[...,35:37],axis=-1)
            counts["frames"]+=1
            counts["entry_motion_samples"]+=int(mask.sum())
            counts["motion_changed"]+=int(mv_changed.sum())
            counts["motion_changed_outside_mask"]+=int((mv_changed&~mask).sum())
            counts["raw_difference"]+=int((~np.all(raw==new,axis=-1)).sum())
            lanes=[37,80,81,82,*range(83,95)]
            counts["other_guides_changed"]+=int(np.any(g[...,lanes]!=h[...,lanes],axis=-1).sum())
            anchor=0 if stage in ("hold","settle") else 1 if stage=="translate" else 2
            ref=refs[anchor]
            if m["camera"]==ref[0]["camera"] and m["cur"]==ref[0]["cur"]:
                glass=entry_sample(g)&entry_sample(h)
                regions={"glass":glass,"entry_motion":glass&mask}
                for arm,guide,rgba in (("legacy",g,rr),("entry",h,reprojected)):
                    for region,result in reference_scores(m,guide,rgba,ref,regions).items():
                        scores[arm+"-"+stage+"-"+region].append(result)
    assert counts["frames"]==44
    quality={key:{"frames":len(values),"detail_rms":float(np.median(np.array(values)[:,1])),
                  "log_luma_mae":float(np.median(np.array(values)[:,0]))} for key,values in scores.items()}
    return {"counts":dict(counts),"quality":quality}


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    modes=parser.add_mutually_exclusive_group()
    modes.add_argument("--dense",action="store_true")
    modes.add_argument("--motion",action="store_true")
    options=parser.parse_args()
    result=motion_replay() if options.motion else measured_translation() if options.dense else evidence()
    OUT.parent.mkdir(parents=True,exist_ok=True)
    report=OUT.with_name("entry-motion.json") if options.motion else OUT.with_name("dense-translation.json") if options.dense else OUT
    report.write_text(json.dumps(result,indent=2),"utf-8")
    print(json.dumps(result,indent=2))
