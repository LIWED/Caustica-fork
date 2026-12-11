"""Measure FG crops at matched endpoint and midpoint poses against independent reference renders."""
import json
import re

import numpy as np
from PIL import Image, ImageDraw
from scipy.ndimage import binary_dilation, binary_erosion, gaussian_filter
from scipy.spatial import ConvexHull

from analyze_fg_guide_probe import CROP, INVARIANTS, POSE, active_mask, pixels
from prepare_fg_midpoint_probe import ARMS, ROOT

PHASES = (44, 52, 56, 62, 72, 76, 88)
OBSERVATIONS = ARMS[:3]
HEIGHT, WIDTH, _ = CROP
PHOTO_DIR = ROOT / "run-wedge-p31b-reference/screenshots"
MOTION = {44: "hold", 52: "strafe", 56: "strafe", 62: "reverse_strafe", 72: "turn", 76: "reverse_turn", 88: "settle"}


def metadata(arm, material):
    path = ROOT / f"run-wedge-p31b-{arm}/capture/guarded-{material}-guides-images"
    rows = {row["phase"]: (row, file.with_suffix(".fg.rgba"))
            for file in path.glob("*.json") for row in (json.loads(file.read_text("utf-8")),)}
    assert set(rows) == set(range(96)), (arm, material, len(rows))
    return rows


def reference(material, phase, pose, positions, expected):
    paths = sorted(PHOTO_DIR.glob(f"ref-{material}-{phase}-{pose}-*.png"))
    assert len(paths) == 8, (material, phase, pose, len(paths))
    frames = []
    for path in paths:
        assert np.allclose(positions[path.name], expected, rtol=0.0, atol=1e-4), (path.name, positions[path.name], expected)
        with Image.open(path) as image:
            assert image.size == (960, 544)
            frames.append(np.asarray(image.convert("RGB").crop((160, 92, 800, 452)), dtype=np.float32))
    return np.mean(frames[::2], axis=0), np.mean(frames[1::2], axis=0)


def yaw(row):
    return np.arctan2(row["cur"][3], row["cur"][11])


def silhouette(camera, angle, low, high):
    points = np.array([(x, y, z) for x in (low[0], high[0]) for y in (low[1], high[1])
                       for z in (low[2], high[2])], dtype=float) - camera
    x, y, z = points.T
    side = np.cos(angle) * x - np.sin(angle) * z
    forward = np.sin(angle) * x + np.cos(angle) * z
    projected = np.unique(np.column_stack((WIDTH / 2 - 480 * 0.9301734 * side / forward,
                                            HEIGHT / 2 - 272 * 1.6414826 * y / forward)), axis=0)
    mask = Image.new("1", (WIDTH, HEIGHT))
    ImageDraw.Draw(mask).polygon([tuple(point) for point in projected[ConvexHull(projected).vertices]], fill=1)
    return np.asarray(mask, dtype=bool)


def regions(previous, current, midpoint):
    camera = np.asarray(current["camera"])
    angle = yaw(current)
    if midpoint:
        camera = (camera + previous["camera"]) * 0.5
        angle = (angle + yaw(previous)) * 0.5
    near = silhouette(camera, angle, (-27745, 281, 36566), (-27744, 282, 36567))
    board = silhouette(camera, angle, (-27749, 280, 36576), (-27741, 283, 36576))
    glass = np.zeros((HEIGHT, WIDTH), dtype=bool)
    for bx, by in [(x, y) for x in (-27746, -27744, -27742) for y in (280, 282)] + [(-27744, 281)]:
        wedge = (bx, by) in ((-27744, 280), (-27746, 282), (-27742, 282))
        margin = 0.0625 if wedge else 0
        glass |= silhouette(camera, angle, (bx + margin, by + margin, 36570.1875 if wedge else 36570),
                            (bx + 1 - margin, by + 1 - margin, 36570.1875 if wedge else 36571))
    blocker = silhouette(camera, angle, (-27744, 280, 36572), (-27743.4375, 280.5, 36572))
    optics = glass & board & ~near & ~blocker
    exposed = board & ~glass & ~near & ~blocker
    boundary = (binary_dilation(near, iterations=6) ^ binary_erosion(near, iterations=6)) & board
    return {"through_glass": binary_erosion(optics, iterations=4),
            "bare_board": binary_erosion(exposed, iterations=4), "near_edge": boundary}


def gray(rgb):
    return gaussian_filter(rgb @ np.array([0.2126, 0.7152, 0.0722]), 0.7)


def displacement(template, image, y, x, axis):
    radius = 5
    search = 5 if axis is None else 16
    margin = radius + search
    if not (margin <= x < WIDTH - margin and margin <= y < HEIGHT - margin):
        return None
    target = template[y-radius:y+radius+1, x-radius:x+radius+1]
    target = target - target.mean()
    scale = np.linalg.norm(target)
    if scale < 38:
        return None
    offsets = [(dy, dx) for dy in range(-search, search+1) for dx in range(-search, search+1)
               if axis is None or (dy, dx)[1-axis] == 0]
    area = image[y-radius-search:y+radius+search+1, x-radius-search:x+radius+search+1]
    windows = np.lib.stride_tricks.sliding_window_view(area, target.shape)
    shifted = windows[tuple(np.asarray(offsets).T + search)]
    shifted = shifted - shifted.mean(axis=(1, 2), keepdims=True)
    scores = (shifted * target).sum(axis=(1, 2)) / (scale * np.maximum(np.linalg.norm(shifted, axis=(1, 2)), 1e-6))
    best = int(scores.argmax())
    peak = offsets[best]
    if scores[best] < 0.76 or max(map(abs, peak)) >= search:
        return None
    score_by_offset = dict(zip(offsets, scores))
    runners = [value for point, value in score_by_offset.items()
               if max(abs(point[i] - peak[i]) for i in (0, 1)) > 1]
    if runners and scores[best] - max(runners) < 0.025:
        return None
    subpixel = np.array(peak, dtype=float)
    for dimension in (range(2) if axis is None else (axis,)):
        direction = np.eye(2, dtype=int)[dimension]
        lower = score_by_offset[tuple(np.asarray(peak) - direction)]
        upper = score_by_offset[tuple(np.asarray(peak) + direction)]
        curvature = lower + upper - 2 * scores[best]
        if curvature < 0:
            subpixel[dimension] += float(np.clip(0.5 * (lower - upper) / curvature, -0.5, 0.5))
    return float(np.linalg.norm(subpixel))


def measure(ref_a, ref_b, images, mask, edge):
    target = (ref_a + ref_b) * 0.5
    gray_target = gray(target)
    gray_a, gray_b = gray(ref_a), gray(ref_b)
    normals = np.gradient(gray_target)
    comparisons = np.array([gray(image) for image in images])
    errors = [[], [], []]
    attempted = 0
    select = mask if edge else binary_erosion(mask, iterations=4)
    for y in range(12, HEIGHT-12, 8):
        for x in range(12, WIDTH-12, 8):
            if not select[y, x]:
                continue
            axis = None
            if edge:
                strengths = [float(np.abs(normal[y-4:y+5, x-4:x+5]).sum()) for normal in normals]
                axis = int(np.argmax(strengths))
            reference_shift = displacement(gray_a, gray_b, y, x, axis)
            if reference_shift is None or reference_shift > 0.55:
                continue
            attempted += 1
            values = [displacement(gray_target, image, y, x, axis) for image in comparisons]
            if all(value is not None for value in values):
                for matches, value in zip(errors, values):
                    matches.append(value)
    return {"pixels": int(mask.sum()), "reference_rgb_mae": float(np.abs(ref_a-ref_b)[mask].mean()),
            "rgb_mae": {arm: float(np.abs(image-target)[mask].mean()) for arm, image in zip(OBSERVATIONS, images)},
            "stable_reference_patches": attempted, "matched_patches": len(errors[0]),
            "displacement_px": dict(zip(OBSERVATIONS, errors))}


def summarize(samples, view, moving):
    summary = {}
    for region in ("through_glass", "bare_board", "near_edge"):
        matches = [shot[view][region] for phase, shot in samples.items()
                   if (phase not in (44, 88)) == moving and region in shot[view]]
        distributions = {arm: np.array([value for row in matches for value in row["displacement_px"][arm]])
                         for arm in OBSERVATIONS}
        summary[region] = {
            "stable_reference_patches": sum(row["stable_reference_patches"] for row in matches),
            "matched_patches": len(distributions["control"]),
            "reference_rgb_mae": float(np.mean([row["reference_rgb_mae"] for row in matches])),
            "rgb_mae": {arm: float(np.mean([row["rgb_mae"][arm] for row in matches])) for arm in OBSERVATIONS},
            "median_displacement_px": {arm: float(np.median(values)) if values.size else None
                                       for arm, values in distributions.items()},
        }
    return summary


def main():
    reports = {"present": {}, "materials": {}}
    ref_log = (ROOT / "run-wedge-p31b-reference/stdout.log").read_text("utf-8", errors="replace")
    assert re.search(r"rrEnabled=false presenterActive=false fgRequested=false render=960x544 display=960x544[^\n]*\bspp=8\b", ref_log)
    assert "DLSS-FG feature created" not in ref_log and "DLSS-RR feature created" not in ref_log
    positions = {name: np.fromstring(pose, sep=" ") for name, pose in
                 re.findall(r"\[p31b-pose\] (\S+\.png) ([-+0-9.eE ]+)", ref_log)}
    assert len(positions) == 224, "Every reference screenshot needs a recorded camera pose"
    for arm in OBSERVATIONS:
        log = (ROOT / f"run-wedge-p31b-{arm}/stdout.log").read_text("utf-8", errors="replace")
        count = sum(map(int, re.findall(r"interpOk=(\d+)", log)))
        assert count > 0 and not re.search(r"DLSS-FG .+failed|RT composite failed|VK_ERROR_DEVICE_LOST", log)
        reports["present"][arm] = count
    for material in ("map", "flat"):
        data = {arm: metadata(arm, material) for arm in OBSERVATIONS}
        sheet = Image.new("RGB", (320*4, 202*len(PHASES)))
        labels = ImageDraw.Draw(sheet)
        output = {"mask_nonzero_frames": {arm: sum(active_mask(row) for row, _ in rows.values())
                                           for arm, rows in data.items()},
                  "samples": {}, "hash_mismatches": {}, "matched_hash_counts": {}}
        for first, second in (("control", "candidate"), ("control", "repeat"), ("candidate", "repeat")):
            pairs = [(row, data[second][phase][0]) for phase, (row, _) in data[first].items()]
            matched = [(a, b) for a, b in pairs
                       if a["physical"] and b["physical"] and all(a[key] == b[key] for key in POSE)]
            output["matched_hash_counts"][first + "_vs_" + second] = {
                "matched_frames": len(matched),
                **{name: sum(a["sha256"][slot] == b["sha256"][slot] for a, b in matched)
                   for slot, name in INVARIANTS.items()}}
            output["hash_mismatches"][first + "_vs_" + second] = {
                name: [phase for phase in PHASES
                       if data[first][phase][0]["sha256"][slot] != data[second][phase][0]["sha256"][slot]]
                for slot, name in INVARIANTS.items()}
        for index, phase in enumerate(PHASES):
            prior, _ = data["control"][phase - 1]
            current, _ = data["control"][phase]
            for arm in OBSERVATIONS:
                for step, anchor in ((phase-1, prior), (phase, current)):
                    row, _ = data[arm][step]
                    assert all(row[key] == anchor[key] for key in POSE), (material, arm, step)
                    assert row["physical"] and row["rrSize"] == [960, 544], (material, arm, step)
                    assert row["physicalStats"][3] == 0, (material, arm, step, "invalid physical input")
            shot = {"motion": MOTION[phase]}
            # Native screenshot coordinates are top-down while Vulkan crop rows are bottom-up.
            pairs = [pixels(data[arm][phase][1])[:, ::-1].astype(np.float32) for arm in OBSERVATIONS]
            endpoint = np.array([*current["camera"], -np.degrees(yaw(current))])
            midpoint = (endpoint + [*prior["camera"], -np.degrees(yaw(prior))]) * 0.5
            for view, kind in enumerate(("endpoint", "mid")):
                a, b = reference(material, phase, kind, positions, endpoint if view == 0 else midpoint)
                if kind == "endpoint" and phase == 44:
                    exposed_crop = pairs[0][view]
                    assert np.abs(exposed_crop-a).mean() < np.abs(exposed_crop[::-1]-a).mean(), material
                masks = regions(prior, current, view == 1)
                shot[kind] = {name: measure(a, b, [pair[view] for pair in pairs], mask, name == "near_edge")
                              for name, mask in masks.items() if mask.any()}
                if kind == "mid":
                    for column, (caption, img) in enumerate(zip(("reference", *OBSERVATIONS), [(a+b)*0.5, *[p[1] for p in pairs]])):
                        sheet.paste(Image.fromarray(img.astype(np.uint8)).resize((320, 180), Image.Resampling.LANCZOS),
                                    (column*320, 202*index+18))
                        labels.text((column*320+5, 202*index+3), f"{caption}   {phase}  {MOTION[phase]}", fill="white")
            output["samples"][phase] = shot
        sheet.save(ROOT / f"{material}-midpoints.png")
        output["summary"] = {view: {motion: summarize(output["samples"], view, motion == "moving")
                                     for motion in ("moving", "stationary")}
                             for view in ("endpoint", "mid")}
        reports["materials"][material] = output
    (ROOT / "results.json").write_text(json.dumps(reports, indent=2) + "\n", "utf-8")
    print("Verified camera endpoints and generated frames across both materials:", reports["present"])


if __name__ == "__main__":
    main()
