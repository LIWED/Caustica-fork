"""Compare RR output only on frames whose submitted image and camera inputs agree."""
import json
from pathlib import Path
import argparse

ROOT = Path(__file__).resolve().parents[3]/"build/psr-p30"
MODES = ("plain","barrier","before")
POSE = ("camera","cur","prev","jitter","delta","rrView","rrProjection","render","rrSize")
ANCHORS = {39,48,56,63,70,77,88}


def load(side, cohort, mode, history=False, anchored=False, audit=False):
    name = f"{side}-images-fixed-sync"
    profile = f"run-wedge-projection-{name}" + ("-anchored" if anchored else "" if history else "-reset")
    if audit:
        profile += "-audit"
    capture = ROOT/name/profile/"capture"
    entries = sorted((capture/f"guarded-{cohort}-{mode}-images").glob("*.json"))
    frames = [json.loads(path.read_text("utf-8")) for path in entries]
    assert len(frames)==96,(side,cohort,mode,len(frames))
    assert sorted(row["phase"] for row in frames)==list(range(96))
    assert all(len(row["sha256"])==9 for row in frames)
    return {row["phase"]:row for row in frames}


def compare(a,b,anchors=()):
    pose_mismatches, input_mismatches, output_mismatches = [],[],[]
    prefix_frames = prefix_mismatches = 0
    matching_history = True
    for phase in sorted(a):
        if phase in anchors:
            matching_history = True
        old,new = a[phase],b[phase]
        if any(old[key]!=new[key] for key in POSE):
            pose_mismatches.append(phase)
            matching_history = False
            continue
        source_old,destination_old,*guides_old = old["sha256"]
        source_new,destination_new,*guides_new = new["sha256"]
        if source_old!=source_new or guides_old!=guides_new:
            input_mismatches.append(phase)
            matching_history = False
        else:
            differs = destination_old!=destination_new
            if differs:
                output_mismatches.append(phase)
            if matching_history:
                prefix_frames += 1
                prefix_mismatches += int(differs)
    matched_inputs = len(a)-len(pose_mismatches)-len(input_mismatches)
    return {"frames":len(a), "pose_mismatches":pose_mismatches,
            "input_mismatches":input_mismatches, "matched_input_frames":matched_inputs,
            "identical_rr_frames":matched_inputs-len(output_mismatches),
            "rr_mismatch_on_equal_input":output_mismatches,
            "matched_history_prefix_frames":prefix_frames,
            "matched_history_prefix_rr_mismatches":prefix_mismatches}


def main(history, anchored, audit):
    report = {}
    modes = ("plain",) if anchored else MODES
    for cohort in ("map","flat"):
        runs = {side:{mode:load(side,cohort,mode,history,anchored,audit) for mode in modes}
                for side in ("baseline","split")}
        anchors = ANCHORS if anchored else ()
        if audit:
            observed = {}
            for side in ("baseline","split"):
                frames = runs[side]["plain"]
                counts = [frames[phase]["rrEvaluation"] for phase in sorted(frames)]
                assert all(b==a+1 for a,b in zip(counts,counts[1:])),(side,cohort,counts)
                observed[side] = {phase for phase,row in frames.items() if row["rrReset"]}
            print(cohort,"actual NGX reset phases",observed)
            assert observed["baseline"]==observed["split"],(cohort,observed)
            anchors = observed["baseline"]
        checks = {f"baseline/{mode} -> split/{mode}":
                   compare(runs["baseline"][mode],runs["split"][mode],anchors)
                   for mode in modes}
        for side in ("baseline","split"):
            checks.update({f"{side}/plain -> {side}/{mode}":
                           compare(runs[side]["plain"],runs[side][mode]) for mode in modes[1:]})
        for label, row in checks.items():
            print(f"{cohort:4} {label:36} RR identical {row['identical_rr_frames']:2}/{row['matched_input_frames']:2}")
            if history:
                print(f"    continuous identical history {row['matched_history_prefix_frames']:2} frames, "
                      f"RR mismatches {row['matched_history_prefix_rr_mismatches']}")
            if audit:
                matching_reset_frames = anchors - set(row["input_mismatches"]) - set(row["pose_mismatches"])
                divergent_reset_frames = matching_reset_frames & set(row["rr_mismatch_on_equal_input"])
                row["matching_input_reset_frames"] = sorted(matching_reset_frames)
                row["divergent_reset_frames"] = sorted(divergent_reset_frames)
                print(f"    RR mismatches on verified reset {len(divergent_reset_frames)}/{len(matching_reset_frames)}")
        report[cohort] = checks
        if audit:
            report[cohort]["observed_reset_phases"] = sorted(anchors)
            for side in ("baseline","split"):
                reset_every_frame = load(side,cohort,"plain")
                isolated_resets = {phase:runs[side]["plain"][phase] for phase in anchors}
                controls = compare(isolated_resets,reset_every_frame,anchors)
                report[cohort][f"{side}/isolated reset -> {side}/reset every frame"] = controls
                print(f"{cohort:4} {side:8} same build at reset, RR identical "
                      f"{controls['identical_rr_frames']}/{controls['matched_input_frames']}")
    result = ("sync-reset-audit-results.json" if audit else "sync-anchored-results.json" if anchored
              else "sync-history-results.json" if history else "sync-results.json")
    (ROOT/result).write_text(
        json.dumps(report,indent=2)+"\n",encoding="utf-8")


if __name__=="__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--history",action="store_true")
    parser.add_argument("--anchored",action="store_true")
    parser.add_argument("--reset-audit",action="store_true")
    args = parser.parse_args()
    main(args.history or args.anchored or args.reset_audit,args.anchored or args.reset_audit,args.reset_audit)
