"""Compare physical continuations and submitted Guides across the P3.0 split."""
from collections import Counter
import json

import numpy as np

from analyze import ROOT, log_luma, packets, read, stats
from analyze_mapped import STAGES, paired_pose

ROOT = ROOT.with_name("psr-p30")
BASELINE = ROOT/"baseline/run-wedge-projection-baseline"
SPLIT = ROOT/"split/run-wedge-projection-split"
REPEAT = ROOT/"baseline/run-wedge-projection-repeat"


def bits(a):
    return a.view(np.uint16 if a.dtype.itemsize==2 else np.uint32)


def compare(trial, expects_virtual):
    groups = {}
    for arm in ("guarded-map","guarded-flat"):
        result = Counter()
        rr_rms = []
        raw_examples = []
        for stage in STAGES:
            old = packets(BASELINE,f"{arm}-{stage}")
            new = packets(trial,f"{arm}-{stage}")
            assert old and len(old)==len(new),(arm,stage)
            for a,b in zip(old,new):
                ma,ga,raw_a,rr_a = read(a)
                mb,gb,raw_b,rr_b = read(b)
                assert paired_pose(ma,mb),(arm,stage,ma["phase"])
                va,vb = bits(ga),bits(gb)
                result["frames"] += 1
                result["guide_pixels"] += ga.shape[0]*ga.shape[1]
                result["guide_changed"] += int(np.any(va[...,200:220]!=vb[...,200:220],axis=-1).sum())
                result["physical_queue_changed"] += int(np.any(va[...,220:244]!=vb[...,220:244],axis=-1).sum())
                result["primary_interface_changed"] += int(np.any(va[...,4:13]!=vb[...,4:13],axis=-1).sum())
                result["transmission_walk_changed"] += int(np.any(va[...,13:35]!=vb[...,13:35],axis=-1).sum())
                result["raw_pixels"] += raw_a.shape[0]*raw_a.shape[1]
                raw_changed = np.any(bits(raw_a)!=bits(raw_b),axis=-1)
                result["raw_changed"] += int(raw_changed.sum())
                if raw_changed.any():
                    raw_delta = abs(raw_a[raw_changed].astype(float)-raw_b[raw_changed].astype(float))
                    raw_examples.append({"stage":stage,"phase":ma["phase"],"samples":int(raw_changed.sum()),
                                         "max_channel_delta":float(raw_delta.max())})
                result["rr_pixels"] += rr_a.shape[0]*rr_a.shape[1]
                result["rr_changed"] += int(np.any(bits(rr_a)!=bits(rr_b),axis=-1).sum())
                rr_rms.append(float(np.sqrt(np.mean((log_luma(rr_a)-log_luma(rr_b))**2))))
                virtual = gb[...,244]>0
                result["virtual_applied"] += int(virtual.sum())
                result["virtual_position_distinct"] += int((virtual&np.any(
                    vb[...,245:248]!=vb[...,101:104],axis=-1)).sum())
                result["e15_mask"] += int((gb[...,215]>0).sum())
                result["wedge"] += int((gb[...,2]>0).sum())
                result["tir"] += int((gb[...,80]>0).sum())
                result["transmitted_mirror"] += int((gb[...,81]>0).sum())
        assert result["frames"]==44
        groups[arm] = {**result,"rr_log_luma_rms_by_frame":stats(rr_rms),"raw_examples":raw_examples}
    if expects_virtual:
        assert groups["guarded-flat"]["virtual_position_distinct"]>0
    for key in ("e15_mask","wedge","tir","transmitted_mirror"):
        assert groups["guarded-flat"][key]>0,key
    for arm,group in groups.items():
        for key in ("guide_changed","physical_queue_changed","primary_interface_changed",
                    "transmission_walk_changed"):
            assert group[key]==0,(arm,key,group[key])
    return groups


if __name__=="__main__":
    result = {"split":compare(SPLIT,True),"baseline_repeat":compare(REPEAT,False)}
    (ROOT/"results.json").write_text(json.dumps(result,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(result,indent=2))
