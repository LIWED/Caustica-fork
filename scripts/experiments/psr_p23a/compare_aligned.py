"""Compare diagnostic captures from the original and normal-aligned replays."""
import json
from collections import Counter
import numpy as np

from analyze import ROOT, packets, read, unit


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


def compare():
    base = ROOT/"run-wedge-prism"
    candidate = ROOT/"run-wedge-aligned"
    output = {}
    for label in ("direct","wedge","wedge-tir"):
        counts = Counter()
        shared_cases = []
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
        assert counts["frames"] == 44
        output[label] = dict(counts, inferred_shared_cases=shared_cases)
    return output


if __name__ == "__main__":
    report = compare()
    (ROOT/"aligned-comparison.json").write_text(json.dumps(report,indent=2),"utf-8")
    print(json.dumps(report,indent=2))
