"""Identify the actual triangles behind the two-pane short-hit differences."""
from collections import Counter
import json

import numpy as np

from analyze_two_pane import COLOCATED, GAME, LAYERS, NEAR_BLOCKER_Z, ROOT, STAGES, norm, packets, paired_pose, read

FACET_GAME = ROOT.with_name("psr-p25-facets")/"run-wedge-two-pane-facets"
# Positions are reconstructed from captured f32 data in camera-relative space.
VERTEX_TOL = 5e-6
PLANE_TOL = 1e-5
INSET = 0.0002
BOXES = tuple((np.array([minimum[0]+INSET,minimum[1]+INSET,near]),
               np.array([maximum[0]-INSET,maximum[1]-INSET,far]))
              for near,far,minimum,maximum in LAYERS)


def face_geometry(record, point):
    tag = tuple(int(value) for value in record[:3])
    vertices = record[4:13].reshape(3,3)
    normal = record[13:16]
    edges = vertices[1:] - vertices[0]
    geometric = np.cross(*edges)
    geometric /= norm(geometric)
    if geometric @ normal < 0:
        geometric = -geometric
    weights = np.linalg.lstsq(edges.T,point-vertices[0],rcond=None)[0]
    return tag,vertices,normal,float((point-vertices[0]) @ geometric),float(min(*weights,1-sum(weights)))


def closed_shell(face, camera, point):
    _, vertices, n, _, _ = face
    axis = np.argmax(abs(n))
    if abs(n[axis]) < 0.9999:
        return None, None
    center = vertices.mean(axis=0)+camera
    world = point+camera
    axes = np.arange(3)!=axis
    for layer,(low,high) in enumerate(BOXES):
        if abs(center[axis]-(high if n[axis]>0 else low)[axis]) > PLANE_TOL:
            continue
        # Identify the fixture plane using its triangle centroid. The hit itself may
        # fall in the strip beyond the corner of a closed box of inset planes.
        if np.any(center[axes]<low[axes]-INSET) or np.any(center[axes]>high[axes]+INSET):
            continue
        distance_inside = min((world-low)[axes].min(), (high-world)[axes].min())
        return layer,float(distance_inside)
    return None,None


def intersect_box(origin, ray, low, high, inside):
    parallel = abs(ray)<1e-12
    if np.any(parallel & ((origin<low)|(origin>high))):
        return None
    first = np.divide(low-origin,ray,out=np.zeros(3),where=~parallel)
    second = np.divide(high-origin,ray,out=np.zeros(3),where=~parallel)
    near = np.where(parallel,-np.inf,np.minimum(first,second))
    far = np.where(parallel,np.inf,np.maximum(first,second))
    first_t,last_t = near.max(),far.min()
    if last_t<first_t or last_t<=1e-9 or (inside and first_t>1e-9):
        return None
    time,axis = (last_t,far.argmin()) if inside else (first_t,near.argmax())
    if time<=1e-9:
        return None
    n = np.zeros(3)
    n[axis] = np.sign(ray[axis])*(1 if inside else -1)
    return float(time),n


def closed_continuation(old_pos, old_n, old_pane, ray, in_glass):
    """Remove the normal offset, then query the nearest continuous box boundary."""
    prior = old_pos.copy()
    axis = np.argmax(abs(old_n))
    prior[axis] = BOXES[old_pane][int(old_n[axis]>0)][axis]
    hits = []
    for pane,(low,high) in enumerate(BOXES):
        hit = intersect_box(prior,ray,low,high,in_glass and pane==old_pane)
        if hit is not None:
            hits.append((hit[0],pane,hit[1]))
    if not hits:
        return None
    time,pane,normal = min(hits,key=lambda item:item[0])
    return time,pane,normal,prior+time*ray


def inspect(previous,current,old_pos,new_pos,ray,medium,entering,camera):
    if previous[3]!=1.0 or current[3]!=1.0:
        return {"classification":"missing_facet"}

    old,new = face_geometry(previous,old_pos),face_geometry(current,new_pos)
    u,v,n,plane_error,bary = new
    old_tag,old_vertices,old_n,old_error,old_bary = old
    same_orientation = float(old_n@n)
    plane_gap = float(abs((v[0]-old_vertices[0])@old_n))
    closest = norm(old_vertices[:,None,:]-v[None,:,:])
    shared_vertices = int(np.any(closest<VERTEX_TOL,axis=1).sum())
    incident = float(ray@n)
    signed_origin = float((current[16:19]-v[0])@n)
    valid_medium = (medium==1.0) == entering
    old_pane,old_clearance = closed_shell(old,camera,old_pos)
    new_pane,new_clearance = closed_shell(new,camera,new_pos)
    reference = None
    if old_pane is not None:
        reference = closed_continuation(old_pos+camera,old_n,old_pane,ray,medium!=1.0)
    same_closed_face = (reference is not None and reference[1]==new_pane
                        and reference[2]@n>0.9999)
    if max(abs(plane_error),abs(old_error))>PLANE_TOL or min(bary,old_bary)<-PLANE_TOL:
        category = "triangle_readback_inconsistent"
    elif old_tag==u:
        category = "same_triangle"
    elif same_orientation>0.9999 and plane_gap<PLANE_TOL:
        category = "coplanar_triangle"
    elif old_pane is None or new_pane is None:
        category = "unidentified_shell"
    elif min(old_clearance,new_clearance)<-PLANE_TOL:
        category = "outside_closed_inset_edge"
    elif not valid_medium or (incident<0.0)!=entering:
        category = "wrong_medium_side"
    elif min(old_clearance,new_clearance)<PLANE_TOL and not same_closed_face:
        category = "inset_edge_tolerance"
    else:
        category = "distinct_face_consistent_medium"

    return {"classification":category,"previous":old_tag,"current":u,
            "previous_normal":old_n.tolist(),"current_normal":n.tolist(),
            "previous_hit":(old_pos+camera).tolist(),"current_hit":(new_pos+camera).tolist(),
            "ray":ray.tolist(),"ray_origin":(current[16:19]+camera).tolist(),
            "same_orientation":same_orientation,"parallel_plane_gap":plane_gap,
            "shared_vertices":shared_vertices,"incident_dot":incident,"origin_plane_side":signed_origin,
            "valid_medium":bool(valid_medium),"ior_before":float(medium),"entering":bool(entering),
            "old_pane":old_pane,"new_pane":new_pane,
            "old_edge_clearance":old_clearance,"new_edge_clearance":new_clearance,
            "same_closed_face":bool(same_closed_face),
            "closed_reference_hit_t":reference[0] if reference is not None else None,
            "closed_reference_position_error":float(norm(reference[3]-(new_pos+camera))) if same_closed_face else None,
            "old_triangle_min_barycentric":old_bary,"new_triangle_min_barycentric":bary,
            "max_triangle_plane_residual":max(abs(plane_error),abs(old_error))}


def main():
    counts,classes = Counter(),Counter()
    rows = []
    for stage in STAGES:
        arm = "two-pane-gap-"+stage
        reference,captures = packets(GAME,arm),packets(FACET_GAME,arm)
        assert reference and len(reference)==len(captures),stage
        for a,b in zip(reference,captures):
            ma,da,raw_a,_ = read(a)
            mb,db,raw_b,_ = read(b)
            assert paired_pose(ma,mb)
            counts["frames"] += 1
            counts["raw_pixel_changes"] += int(np.any(raw_a!=raw_b,axis=-1).sum())
            walk_changed = np.any(da[...,112:240]!=db[...,112:240],axis=-1).ravel()
            raw_changed = np.any(raw_a!=raw_b,axis=-1).ravel()
            counts["walk_pixel_changes"] += int(walk_changed.sum())
            camera = np.asarray(mb["camera"])
            _,_,width,height = mb["rect"]
            samples = db.reshape(height*width,-1)
            g,r = (samples[:,i:i+64].reshape(-1,4,16) for i in (112,176))
            facets = samples[:,244:344].reshape(-1,5,20)
            active = (samples[:,0]>0)&(g[:,0,0]!=0)&(r[:,0,0]!=0)
            for i in range(4):
                active &= g[:,i,0]!=0
                mismatch = active&(g[:,i,0]!=r[:,i,0])
                short = active&(r[:,i,12]>0)&(r[:,i,12]<0.001)
                blocker = short & (r[:,i,0]==1) & (abs(r[:,i,3].astype(float)+camera[2]-NEAR_BLOCKER_Z)<0.0002)
                counts["near_opaque_control"] += int(blocker.sum())
                for index in np.flatnonzero(short & np.isin(r[:,i,0],(4,20))):
                    counts["short_dielectric_walk_changes"] += int(walk_changed[index])
                    counts["short_dielectric_raw_changes"] += int(raw_changed[index])
                    event = r[index,i].astype(float)
                    prior_point = samples[index,4:7] if i==0 else r[index,i-1,1:4]
                    detail = inspect(facets[index,i].astype(float),facets[index,i+1].astype(float),
                                     prior_point.astype(float),event[1:4],event[4:7],event[10],
                                     event[0]==20,camera)
                    category = "mismatch" if mismatch[index] else "matched"
                    classes[(i+1,category,detail["classification"])] += 1
                    rows.append({**detail,"stage":stage,"phase":mb["phase"],"pixel":[int(index%width),int(index//width)],
                                 "step":i+1,"kind_relation":category,"hit_t":event[12],
                                 "guide_t_min":float(g[index,i,15])})
                active &= ~mismatch & (r[:,i,13]==3) & (norm(g[:,i,1:4]-r[:,i,1:4])<=COLOCATED)
    assert counts["frames"]==44
    assert counts["near_opaque_control"]>0 and counts["short_dielectric_walk_changes"]==0
    assert rows and all(row["classification"] not in {"missing_facet","triangle_readback_inconsistent"} for row in rows)
    legal = [row for row in rows if row["classification"]=="distinct_face_consistent_medium"]
    rim = [row for row in rows if row["classification"]=="outside_closed_inset_edge"]
    assert legal and all(row["same_closed_face"] for row in legal)
    assert rim and not any(row["same_closed_face"] for row in rim)
    assert len(legal)+len(rim)==len(rows), "Unclassified short dielectric hit"
    heuristic = {
        "legal_side_exits":len(legal),
        "outside_closed_inset_edge":len(rim),
        "outside_edge_hits_with_consistent_medium":sum(row["valid_medium"] for row in rim),
    }
    report = {"paired":dict(counts),
              "classes":{f"{step}:{kind}:{label}":count for (step,kind,label),count in sorted(classes.items())},
              "validation":heuristic,
              "samples":rows}
    (FACET_GAME/"results.json").write_text(json.dumps(report,indent=2)+"\n",encoding="utf-8")
    print(json.dumps({key:value for key,value in report.items() if key!="samples"},indent=2))


if __name__=="__main__":
    main()
