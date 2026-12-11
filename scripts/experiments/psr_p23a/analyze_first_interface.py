"""Audit the optional first-interface images against the ordinary RR submission."""
import argparse
import json
import hashlib
from pathlib import Path
import re
import struct

from analyze_projection_sync import POSE, compare

ROOT = Path(__file__).resolve().parents[3]/"build/psr-p30/split-images-fixed-sync-physical"
ARTIFACTS = ROOT.parent.parent/"psr-p30b"
INPUTS = ("radiance","rr","normal","albedo","depth","motion","specAlbedo","specMotion",
          "mask","firstDepth","firstMotion","queue")


def load(game, cohort, mode, fg):
    source = game/"capture"/f"guarded-{cohort}-{mode}-images"
    rows = [json.loads(file.read_text("utf-8")) for file in sorted(source.glob("*.json"))]
    assert len(rows)==96,(source,len(rows))
    frames = {row["phase"]:row for row in rows}
    assert set(frames)==set(range(96)),source
    assert all(len(row["sha256"])==len(INPUTS) for row in rows),source
    observed = sorted(row["phase"] for row in rows if row["physical"])
    if fg and mode=="guides":
        # The presenter can become available after the option has changed.
        assert observed and observed==list(range(observed[0],96)),(source,observed)
    else:
        assert observed==(list(range(96)) if mode=="guides" else []),(source,observed)
    assert all(row["physicalStats"][3]==0 for row in rows),source
    assert len({tuple(row["render"]) for row in rows})>1,source
    assert len({tuple(row["rrSize"]) for row in rows})>1,source
    return frames


def compare_rr(a,b):
    masks = {}
    for p in a:
        if any(a[p][key]!=b[p][key] for key in POSE):
            continue
        changes = [name for i,name in enumerate(INPUTS) if name not in ("rr","firstDepth","firstMotion")
                   and a[p]["sha256"][i]!=b[p]["sha256"][i]]
        changes.extend(key for key in ("rrReset","rrMask") if a[p][key]!=b[p][key])
        if changes:
            masks[p] = changes
    # The first-interface images are excluded from the ordinary RR tuple.
    # A submitted reset starts a new comparable history segment.
    def rr_rows(frames):
        return {phase:{**row,"sha256":row["sha256"][:9]+row["sha256"][11:]+
                       [row["rrReset"],row["rrMask"]]} for phase,row in frames.items()}
    anchors = {phase for phase,row in a.items() if row["rrReset"] and b[phase]["rrReset"]}
    result = compare(rr_rows(a),rr_rows(b),anchors)
    result["different_rr_inputs_or_queue"] = masks
    return result


def main(game, fg):
    report = {}
    for cohort in ("map","flat"):
        plain, guides, repeat = (load(game,cohort,mode,fg) for mode in ("plain","guides","repeat"))
        metrics = [sum(row["physicalStats"][i] for row in guides.values()) for i in range(4)]
        results = {"write_enabled":compare_rr(plain,guides),"same_version_repeat":compare_rr(plain,repeat),
                   "write_enabled_vs_repeat":compare_rr(repeat,guides),
                   "first_interface":{"zero_depth":metrics[0],"nonzero_motion":metrics[1],
                                      "depth_different_from_rr":metrics[2],"invalid":metrics[3],
                                      "written_frames":sum(row["physical"] for row in guides.values())},
                   "render_sizes":sorted({tuple(row["render"]) for row in guides.values()}),
                   "display_sizes":sorted({tuple(row["rrSize"]) for row in guides.values()})}
        assert metrics[0]>0 and metrics[1]>0 and metrics[2]>0 and metrics[3]==0,(cohort,metrics)
        if len(guides[0]["physicalStats"])>=6:
            static = [row for row in guides.values() if row["cur"]==row["prev"] and not any(row["delta"])]
            assert static and all(row["physicalStats"][4]==0 for row in static),(cohort,"stationary motion")
            maximum = max(row["physicalStats"][5] for row in static)
            results["stationary_max_motion_px"] = struct.unpack("<e",struct.pack("<H",maximum))[0]
            results["stationary_frames"] = len(static)
        results["nonzero_rr_mask_frames"] = sum(
            row["rrMask"] and row["sha256"][8]!=hashlib.sha256(bytes(row["render"][0]*row["render"][1])).hexdigest()
            for row in guides.values())
        for label in ("write_enabled","same_version_repeat","write_enabled_vs_repeat"):
            result = results[label]
            print(cohort,label,
                  "matching inputs",result["matched_input_frames"],
                  "RR input or queue mismatches",len(result["different_rr_inputs_or_queue"]),
                  "matching history",result["matched_history_prefix_frames"],
                  "RR output mismatches",result["matched_history_prefix_rr_mismatches"])
            if not fg:
                assert not result["different_rr_inputs_or_queue"],(cohort,label,result)
                assert result["matched_history_prefix_frames"]==96,(cohort,label,result)
        if not fg:
            # Accept an exact replay of either disabled control. A repeat can
            # vary even when every ordinary RR input and parameter is stable.
            matching_controls = [name for name,label in (("plain","write_enabled"),("repeat","write_enabled_vs_repeat"))
                                 if results[label]["matched_history_prefix_rr_mismatches"]==0]
            assert matching_controls,(cohort,results)
            results["matching_disabled_rr_controls"] = matching_controls
        print(cohort,"first-interface",results["first_interface"],"sizes",
              results["render_sizes"],results["display_sizes"])
        report[cohort] = results
    if fg:
        log=(game/"stdout.log").read_text("utf-8",errors="replace")
        failures = re.findall(r"DLSS-FG .+failed|RT composite failed|VK_ERROR_DEVICE_LOST",log)
        successes = [int(value) for value in re.findall(r"interpOk=(\d+)",log)]
        feature_sizes = sorted(set(re.findall(r"DLSS-FG feature created: (\d+x\d+ \(render \d+x\d+)",log)))
        assert not failures and sum(successes)>0 and len(feature_sizes)>=3,(failures,successes,feature_sizes)
        report["present"] = {"successful_evaluations_in_reported_windows":sum(successes),
                             "feature_sizes":feature_sizes}
        print("FG present",report["present"])
    (ARTIFACTS/("first-interface-fg-results.json" if fg else "first-interface-results.json")).write_text(
        json.dumps(report,indent=2)+"\n",encoding="utf-8")


if __name__=="__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--fg",action="store_true")
    parser.add_argument("--verified",action="store_true")
    args = parser.parse_args()
    name = "run-wedge-projection-split-images-fixed-sync-physical"
    name += ("-fg" if args.fg else "") + ("-verified" if args.verified else "")
    main(ROOT/name,args.fg)
