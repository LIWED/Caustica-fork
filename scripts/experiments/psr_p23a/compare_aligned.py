"""Compare diagnostic captures from the original and normal-aligned replays."""
import argparse
import json
from collections import Counter
import numpy as np

from analyze import ROOT, NEAR_Z, packets, read, snell, unit


def mismatch(guides):
    transmitted = ((guides[...,2] > 0) & (guides[...,27] == 3) & (guides[...,63] == 3)
                   & (guides[...,76] == 0) & (guides[...,3] == 1) & (guides[...,67] == 1))
    distance = np.linalg.norm(guides[...,32:35] - guides[...,64:67], axis=-1)
    return transmitted & (distance > 0.05)


def inferred_exit_error(row):
    """Estimate the normal from the traced endpoint and the known refraction."""
    row = row.astype(float)
    pass_b_normal = unit(row[57:60])
    # The two samples share the first trace. Approximating the offset normal by
    # Pass B moves the reconstructed origin by less than the error being tested.
    outgoing = unit(row[32:35] - row[13:16] + pass_b_normal * 0.0001)
    inferred_normal = unit(outgoing - row[75] * unit(row[60:63]))
    return float(np.linalg.norm(inferred_normal - pass_b_normal))


def observed_exit(row, meta):
    row = row.astype(float)
    guide_n, pass_b_n = unit(row[16:19]), unit(row[57:60])
    guide_d, pass_b_d = unit(row[29:32]), unit(row[68:71])
    inside = unit(row[22:25])
    predicted = snell(inside, guide_n, row[28])
    cam = np.asarray(meta["camera"])
    near_edge = -27744 + 9/16
    def edge(hit, normal, direction):
        origin = hit + cam - normal * 0.0001
        return float(origin[0] + direction[0] * (NEAR_Z-origin[2])/direction[2] - near_edge)
    return {
        "guide_normal":guide_n.tolist(), "pass_b_normal":pass_b_n.tolist(),
        "normal_difference":float(np.linalg.norm(guide_n-pass_b_n)),
        "direction_difference":float(np.linalg.norm(guide_d-pass_b_d)),
        "first_direction_equal":bool(np.array_equal(row[22:25],row[60:63])),
        "first_direction_difference":float(np.linalg.norm(row[22:25]-row[60:63])),
        "first_hit_difference":float(np.linalg.norm(row[13:16]-row[54:57])),
        "first_guide_tmin":float(row[25]),
        "first_masks":[int(row[26]),int(row[77])],
        "read_vs_recomputed_direction":None if predicted is None else float(np.linalg.norm(guide_d-unit(predicted))),
        "near_edge_delta_guide":edge(row[13:16],guide_n,guide_d),
        "near_edge_delta_pass_b":edge(row[54:57],pass_b_n,pass_b_d),
        "terminal_world_z":[float(row[i]+cam[2]) for i in (34,66)],
    }


def compare(mode="aligned"):
    base = ROOT/"run-wedge-prism"
    candidate = ROOT/f"run-wedge-{mode}"
    output = {}
    for label in ("direct","wedge","wedge-tir"):
        counts = Counter()
        shared_cases = []
        measured_cases = []
        for stage in ("hold","translate","rotate","settle"):
            old = packets(base,f"{label}-{stage}")
            new = packets(candidate,f"{label}-{stage}")
            assert len(old) == len(new)
            for old_path,new_path in zip(old,new):
                om, og, oraw, _ = read(old_path)
                nm, ng, nraw, _ = read(new_path)
                assert all(om[key] == nm[key] for key in ("phase","camera","cur","prev","jitter","delta"))
                raw_match = np.all(oraw == nraw, axis=-1)
                prior, now = mismatch(og), mismatch(ng)
                counts["frames"] += 1
                counts["raw_unequal_pixels"] += int((~raw_match).sum())
                counts["raw_compared_pixels"] += raw_match.size
                counts["old_mismatch"] += int(prior.sum())
                counts["new_mismatch"] += int(now.sum())
                counts["old_mismatch_fixed"] += int((prior & ~now).sum())
                counts["old_mismatch_raw_equal"] += int((prior & raw_match).sum())
                counts["persistent_mismatch_raw_equal"] += int((prior & now & raw_match).sum())
                counts["old_guide_success"] += int((og[...,2] > 0).sum())
                counts["new_guide_success"] += int((ng[...,2] > 0).sum())
                counts["old_sample_fallback"] += int((prior & (ng[...,2] == 0)).sum())
                supported = prior & (ng[...,2] > 0) & (ng[...,3] == 1) & (ng[...,67] == 1)
                distance = np.linalg.norm(ng[...,32:35]-ng[...,64:67],axis=-1)
                counts["old_sample_reaches_pass_b"] += int((supported & (distance < 0.001)).sum())
                if label == "wedge-tir":
                    for y,x in zip(*np.nonzero(prior & now & raw_match)):
                        shared_cases.append({"phase":om["phase"], "pixel":[int(x),int(y)],
                                             "baseline_normal_error":inferred_exit_error(og[y,x]),
                                             "candidate_normal_error":inferred_exit_error(ng[y,x])})
                if mode in ("observed","integer","direction") and label != "direct":
                    for y,x in zip(*np.nonzero(raw_match & supported)):
                        measured_cases.append(dict(phase=om["phase"], pixel=[int(x),int(y)],
                                                   remains_mismatched=bool(now[y,x]), **observed_exit(ng[y,x],nm)))
        assert counts["frames"] == 44
        output[label] = dict(counts, inferred_shared_cases=shared_cases)
        if mode in ("observed","integer","direction") and label != "direct":
            output[label]["measured_original_pixels"] = measured_cases
    return output


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", nargs="?", choices=("aligned","observed","integer","direction"), default="aligned")
    mode = parser.parse_args().mode
    report = compare(mode)
    (ROOT/f"{mode}-comparison.json").write_text(json.dumps(report,indent=2),"utf-8")
    print(json.dumps(report,indent=2))
