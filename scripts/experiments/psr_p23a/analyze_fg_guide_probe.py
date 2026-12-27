"""Match P3.1 GPU captures and compare candidate differences against the control repeat."""
import hashlib
import json
from pathlib import Path
import re

import numpy as np
from PIL import Image, ImageDraw

from prepare_fg_guide_probe import ROOT

CROP = (360, 640, 4)
ARMS = ("control", "candidate", "repeat")
POSE = ("camera", "terrainOrigin", "cur", "prev", "delta", "jitter", "render", "rrSize", "rrView", "rrProjection")
INVARIANTS = {0: "radiance", 9: "physical_depth", 10: "physical_motion", 11: "continuation_queue"}
GUIDES = {2: "normal", 3: "albedo", 4: "depth", 5: "motion", 6: "spec_albedo", 7: "spec_motion"}


def load(arm, material):
    directory = ROOT / f"run-wedge-p31-{arm}" / "capture" / f"guarded-{material}-guides-images"
    frames = {}
    for file in directory.glob("*.json"):
        row = json.loads(file.read_text("utf-8"))
        assert row["physicalStats"][3] == 0, (file, "nonfinite or out-of-range FG inputs")
        assert row["phase"] not in frames, (file, "duplicate camera phase")
        frames[row["phase"]] = row, file.with_suffix(".fg.rgba")
    assert len(frames) == 96, (arm, material, len(frames))
    return frames


def pixels(path):
    return np.fromfile(path, dtype=np.uint8).reshape(2, *CROP)[..., :3]


def render_contact_sheet(rows, material):
    phases = [44, 54, 58, 70, 74, 78, 90]
    sheet = Image.new("RGB", (320 * len(ARMS), 201 * len(phases)))
    labels = ImageDraw.Draw(sheet)
    for i, phase in enumerate(phases):
        for j, arm in enumerate(ARMS):
            _, path = rows[arm][phase]
            if path.is_file():
                generated = Image.fromarray(pixels(path)[1]).resize((320, 180), Image.Resampling.LANCZOS)
                sheet.paste(generated, (j * 320, i * 201 + 18))
            labels.text((j * 320 + 6, i * 201 + 2), f"{arm}, phase {phase}", fill="white")
    sheet.save(ROOT / f"{material}-generated-comparison.png")


def compare(first, second):
    report = {"matched_phases": [], "capture_misses": [], "pose_mismatches": [],
              "invariant_mismatches": {name: [] for name in INVARIANTS.values()},
              "rr_guide_differences": {name: [] for name in GUIDES.values()}, "image_differences": {}}
    for phase, (a, a_path) in sorted(first.items()):
        b, b_path = second[phase]
        if any(a[key] != b[key] for key in POSE):
            report["pose_mismatches"].append(phase)
            continue
        if not a["physical"] or not b["physical"]:
            continue
        report["matched_phases"].append(phase)
        for index, name in INVARIANTS.items():
            if a["sha256"][index] != b["sha256"][index]:
                report["invariant_mismatches"][name].append(phase)
        for index, name in GUIDES.items():
            if a["sha256"][index] != b["sha256"][index]:
                report["rr_guide_differences"][name].append(phase)
        if phase not in range(44, 95, 2):
            continue
        if not a_path.is_file() or not b_path.is_file():
            report["capture_misses"].append(phase)
            continue
        diff = np.abs(pixels(a_path).astype(np.int16) - pixels(b_path).astype(np.int16))
        report["image_differences"][phase] = {
            key: {"mean_abs": float(picture.mean()), "p95_abs": float(np.percentile(picture, 95)),
                  "pixels_over_8_pct": float(100 * (picture.max(axis=-1) > 8).mean())}
            for key, picture in zip(("real", "generated"), diff)
        }
    if not report["image_differences"]:
        raise ValueError("Generate the paired RGBA captures before regenerating the summary")
    return report


def active_mask(row):
    width, height = row["render"]
    return row["rrMask"] and row["sha256"][8] != hashlib.sha256(bytes(width * height)).hexdigest()


def main():
    result = {"present": {}, "materials": {}}
    for arm in ARMS:
        log = (ROOT / f"run-wedge-p31-{arm}" / "stdout.log").read_text("utf-8", errors="replace")
        failures = re.findall(r"DLSS-FG .+failed|RT composite failed|VK_ERROR_DEVICE_LOST|P3.1 FG capture failed", log)
        count = sum(int(value) for value in re.findall(r"interpOk=(\d+)", log))
        assert not failures and count > 0, (arm, failures, count)
        result["present"][arm] = count
    for material in ("map", "flat"):
        rows = {arm: load(arm, material) for arm in ARMS}
        report = {"control_repeat": compare(rows["control"], rows["repeat"]),
                  "control_candidate": compare(rows["control"], rows["candidate"])}
        report["mask"] = {arm: {"submitted": sum(row["rrMask"] for row, _ in frames.values()),
                                 "nonzero": sum(active_mask(row) for row, _ in frames.values())}
                          for arm, frames in rows.items()}
        render_contact_sheet(rows, material)
        result["materials"][material] = report
    (ROOT / "results.json").write_text(json.dumps(result, indent=2) + "\n", "utf-8")
    print(json.dumps({"present": result["present"],
                      "mask": {key: report["mask"] for key, report in result["materials"].items()}}, indent=2))


if __name__ == "__main__":
    main()
