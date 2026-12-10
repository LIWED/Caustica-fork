"""Compare full RTX Ray Reconstruction inputs and output across replays."""
from collections import Counter
import argparse
import json

import numpy as np

from analyze import ROOT, packets
from analyze_mapped import paired_pose


ROOT = ROOT.with_name("psr-p30")
INPUTS = (
    ("normal", "<u2", 4), ("albedo", "<u2", 4), ("depth", "<u4", 1),
    ("motion", "<u2", 2), ("specular_albedo", "<u2", 4),
    ("specular_motion", "<u2", 2), ("mask", "u1", 1),
)


def read(path):
    meta = json.loads(path.read_text("utf-8"))
    assert meta["guideBytes"] == 0
    w, h = meta["render"]
    rw, rh = meta["rrSize"]
    assert meta["rect"] == [0,0,w,h] and meta["rrRect"] == [0,0,rw,rh]
    data = path.with_suffix(".bin").read_bytes()
    offset = 0
    images = {}
    for name, dtype, channels in (("noisy","<u2",4), ("rr","<u2",4), *INPUTS):
        width, height = (rw,rh) if name=="rr" else (w,h)
        image = np.frombuffer(data,dtype,count=width*height*channels,offset=offset)
        images[name] = image.reshape(height,width,channels)
        offset += image.nbytes
    assert offset == len(data)
    return meta, images


def compare(fixed, reset, repeat=False, before_rr=False):
    report = {}
    suffix = "-images-fixed" if fixed else "-images"
    if before_rr:
        suffix += "-before"
    baseline_game = ROOT/("baseline"+suffix)/("run-wedge-projection-baseline"+suffix+("-reset" if reset else ""))
    side = "baseline" if repeat else "split"
    mode = side+suffix+("-repeat" if repeat else "")+("-reset" if reset else "")
    trial_game = ROOT/(side+suffix)/("run-wedge-projection-"+mode)
    for arm in ("guarded-map", "guarded-flat"):
        captures = [packets(game,arm+"-images") for game in (baseline_game,trial_game)]
        assert len(captures[0])==len(captures[1])==96, [len(group) for group in captures]
        counts = Counter()
        phases = {}
        matched_inputs = Counter()
        for first, second in zip(*captures):
            meta, baseline = read(first)
            current_meta, current = read(second)
            assert paired_pose(meta,current_meta), meta["phase"]
            if reset:
                assert all(meta[key]==current_meta[key] for key in ("rrView","rrProjection")), meta["phase"]
            frame_changes = {}
            for name, image in baseline.items():
                diff = np.any(image!=current[name],axis=-1)
                count = int(diff.sum())
                frame_changes[name] = count
                counts[name] += count
                if count:
                    phases.setdefault(name,{})[meta["phase"]] = count
            if not any(count for name,count in frame_changes.items() if name!="rr"):
                matched_inputs["frames"] += 1
                matched_inputs["rr_changed"] += frame_changes["rr"]
                matched_inputs["rr_equal_frames"] += int(frame_changes["rr"]==0)
        report[arm] = {"changes":dict(counts),"phases":phases,"matched_inputs":dict(matched_inputs)}
    output = "before-rr-images-results.json" if before_rr else "reset-repeat-images-results.json" if repeat else "reset-images-results.json" if reset else "fixed-images-results.json" if fixed else "images-results.json"
    (ROOT/output).write_text(
        json.dumps(report,indent=2)+"\n",encoding="utf-8")
    for arm, result in report.items():
        print(arm, result["changes"])
        print("first change by image", {key:next(iter(value)) for key,value in result["phases"].items()})
        print("frames with identical input images",result["matched_inputs"])


if __name__=="__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--fixed-time",action="store_true")
    parser.add_argument("--reset",action="store_true")
    parser.add_argument("--baseline-repeat",action="store_true")
    parser.add_argument("--before-rr",action="store_true")
    args=parser.parse_args()
    if args.baseline_repeat and not args.reset:
        parser.error("--baseline-repeat requires --reset")
    compare(args.fixed_time or args.reset or args.before_rr,args.reset or args.before_rr,
            args.baseline_repeat,args.before_rr)
