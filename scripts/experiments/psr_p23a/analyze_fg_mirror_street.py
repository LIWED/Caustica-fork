"""Compare real and interpolated street crops without treating color differences as position error."""
import argparse
import json
import re

import numpy as np
from PIL import Image, ImageDraw, ImageFilter
from scipy.ndimage import map_coordinates

from prepare_fg_mirror_street import ARMS, ROOT

WIDTH, HEIGHT = 1024, 640
PHASES = [*range(6, 21), *range(36, 51)]


def load(arm):
    profile = ROOT / f"run-wedge-mirror-street-{arm}"
    log = (profile / "stdout.log").read_text("utf-8", errors="replace")
    assert "[mirror-street] fixture present=true" in log, arm
    assert re.search(r"mirrorBlocks=15 removedGlass=[1-9]\d* remainingGlass=0 removedOtherMirror=9", log), arm
    if arm == "no-fg":
        assert "DLSS-FG feature created" not in log, arm
    else:
        assert "DLSS-FG feature created: 2560x1440" in log, arm
    assert ("variant=NEAR_ONLY_FG_MIRROR" in log) == (arm in ("candidate", "occlusion")), arm
    if arm == "occlusion":
        assert "[mirror-street] occlusion present=true" in log
    assert "maskSubmitted=true" in log, arm
    assert not re.search(r"DLSS-FG .+failed|RT composite failed|VK_ERROR_DEVICE_LOST|P3.1 FG capture failed", log), arm
    files = {int(p.name.split("-", 1)[0]): p for p in (profile / "capture").glob("*.fg.rgba")}
    assert sorted(files) == PHASES, (arm, sorted(files))
    poses = {int(phase): tuple(float(value) for value in pose.split()) for phase, pose in
             re.findall(r"\[mirror-street-pose\] (\d+) ([-+0-9.eE ]+)", log)}
    assert sorted(poses) == PHASES, (arm, sorted(poses))
    return files, poses


def pixels(path):
    return np.fromfile(path, dtype=np.uint8).reshape(2, HEIGHT, WIDTH, 4)[:, ::-1, :, :3]


def project_aperture(matrix, camera, width, height, corners):
    relative = np.asarray(corners) - np.asarray(camera)
    projected = matrix @ np.column_stack((relative, np.ones(len(relative)))).T
    assert np.all(projected[3] > 0)
    ndc = projected[:2] / projected[3]
    xs, ys = (ndc[0] * 0.5 + 0.5) * width, (0.5 - ndc[1] * 0.5) * height
    aperture = Image.new("L", (width, height))
    ImageDraw.Draw(aperture).polygon(list(zip(xs, ys)), fill=255)
    return aperture


def verify_coverage(poses, arm="candidate", root=ROOT):
    profile = root / f"run-wedge-mirror-street-{arm}"
    log = (profile / "stdout.log").read_text("utf-8", errors="replace")
    matrices = {int(phase): np.asarray(json.loads(matrix)).reshape(4, 4, order="F") for phase, matrix in
                re.findall(r"\[mirror-street-matrix\] (\d+) (\[[^\n]+\])", log)}
    assert set(matrices) == {12, 17, 42}, matrices.keys()
    result = {}
    for phase, matrix in matrices.items():
        path = profile / "capture" / f"{phase:02d}-coverage.png"
        with Image.open(path) as image:
            width, height = image.size
            changed = np.array(image) != 0
        camera = poses[phase][:3]
        aperture = project_aperture(matrix, camera, width, height,
            [(-27734, 65, 36530), (-27729, 65, 36530), (-27729, 68, 36530), (-27734, 68, 36530)])
        # Pixel-center and jitter rounding may differ by one sample.
        inside = np.asarray(aperture.filter(ImageFilter.MaxFilter(3))) != 0
        outside = int(np.count_nonzero(changed & ~inside))
        assert outside == 0, (phase, outside)
        result[phase] = {"changed": int(changed.sum()), "outside_mirror": outside}
        if arm == "occlusion":
            for kind, x in (("opaque", -27731), ("glass", -27733)):
                rect = project_aperture(matrix, camera, width, height,
                    [(x, 65, 36533), (x+1, 65, 36533), (x+1, 68, 36533), (x, 68, 36533)])
                blocker = np.asarray(rect.filter(ImageFilter.MinFilter(5))) != 0
                on_blocker = int(np.count_nonzero(changed & blocker))
                assert blocker.any() and on_blocker == 0, (phase, kind, on_blocker)
                result[phase][kind + "_pixels"] = int(blocker.sum())
                result[phase]["changed_on_" + kind] = on_blocker
    assert all(result[phase]["changed"] > 0 for phase in (12, 17))
    return result


def correlation_shift(target, area, sx, sy):
    target = target - target.mean()
    norm = np.linalg.norm(target)
    if norm < 45:
        return None
    windows = np.lib.stride_tricks.sliding_window_view(area, target.shape)
    windows = windows - windows.mean(axis=(-1, -2), keepdims=True)
    scores = (windows * target).sum(axis=(-1, -2)) / np.maximum(norm * np.linalg.norm(windows, axis=(-1, -2)), 1e-6)
    i, j = np.unravel_index(scores.argmax(), scores.shape)
    peak = scores[i, j]
    if peak < 0.88 or not (0 < i < 2 * sy and 0 < j < 2 * sx):
        return None
    other = scores.copy()
    other[i-1:i+2, j-1:j+2] = -1
    if peak - other.max() < 0.025:
        return None

    def refine(before, after):
        curve = before + after - 2 * peak
        return 0 if curve >= 0 else float(np.clip(0.5 * (before - after) / curve, -0.5, 0.5))

    return i - sy + refine(scores[i-1, j], scores[i+1, j]), j - sx + refine(scores[i, j-1], scores[i, j+1])


def matching_shift(previous, current, x, y):
    radius, sx, sy = 6, 20, 5
    target = previous[y-radius:y+radius+1, x-radius:x+radius+1]
    area = current[y-radius-sy:y+radius+sy+1, x-radius-sx:x+radius+sx+1]
    return correlation_shift(target, area, sx, sy)


def midpoint_errors(previous, current, generated, region):
    """Use only rigid local patches where both real endpoints agree after matching."""
    x0, y0, x1, y1 = region
    lo, hi = np.mgrid[-5:6, -5:6]
    offsets = np.stack((lo, hi))
    errors = {arm: [] for arm in ARMS}
    lags = {arm: [] for arm in ARMS}
    search = np.stack(np.mgrid[-11:12, -11:12])
    count = 0
    for y in range(max(30, y0 + 14), min(HEIGHT - 30, y1 - 14), 20):
        for x in range(max(30, x0 + 14), min(WIDTH - 30, x1 - 14), 20):
            shift = matching_shift(previous["physical"], current["physical"], x, y)
            if shift is None or np.linalg.norm(shift) < 1:
                continue
            start = offsets + np.array([y, x])[:, None, None]
            delta = np.asarray(shift)[:, None, None]
            endpoints = {arm: (map_coordinates(previous[arm], start, order=1),
                               map_coordinates(current[arm], start + delta, order=1)) for arm in ARMS}
            if any(np.abs(a - b).mean() > 4.0 for a, b in endpoints.values()):
                continue
            count += 1
            middle = start + delta * 0.5
            search_center = delta * 0.5 + np.array([y, x])[:, None, None]
            matches = {}
            for arm, source in generated.items():
                a, b = endpoints[arm]
                expected = (a + b) * 0.5
                value = map_coordinates(source, middle, order=1)
                errors[arm].append(float(np.abs(value - expected).mean()))
                area = map_coordinates(source, search + search_center, order=1)
                matches[arm] = correlation_shift(expected, area, 6, 6)
            if all(value is not None for value in matches.values()):
                direction = np.asarray(shift) / np.linalg.norm(shift)
                for arm, offset in matches.items():
                    lags[arm].append(-float(np.dot(offset, direction)))
    return count, errors, lags


def luminance(rgb):
    return rgb @ np.array([0.2126, 0.7152, 0.0722], dtype=np.float32)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--region", type=int, nargs=4, default=(0, 0, WIDTH, HEIGHT),
                        metavar=("LEFT", "TOP", "RIGHT", "BOTTOM"))
    parser.add_argument("--no-fg", action="store_true")
    parser.add_argument("--label", default="mirror-street", help="Prefix for the summary and image")
    parser.add_argument("--occlusion", action="store_true", help="Verify the separate occlusion fixture")
    args = parser.parse_args()
    if args.occlusion:
        _, poses = load("occlusion")
        coverage = verify_coverage(poses, "occlusion")
        (ROOT / "occlusion-results.json").write_text(json.dumps(coverage, indent=2) + "\n", "utf-8")
        print(json.dumps(coverage, indent=2))
        return
    x0, y0, x1, y1 = args.region
    assert 0 <= x0 < x1 <= WIDTH and 0 <= y0 < y1 <= HEIGHT
    assert re.fullmatch(r"[a-z0-9-]+", args.label)
    captured = {arm: load(arm) for arm in ((*ARMS, "no-fg") if args.no_fg else ARMS)}
    for arm, (_, poses) in captured.items():
        for phase, pose in poses.items():
            assert np.allclose(pose, captured["physical"][1][phase], rtol=0, atol=1e-4), (arm, phase, pose)
    frames = {arm: captured[arm][0] for arm in ARMS}
    no_fg = captured["no-fg"][0] if args.no_fg else None
    coverage = verify_coverage(captured["candidate"][1])
    measures = {}
    sample_phases = (8, 13, 18, 38, 43, 48)
    tile_w, tile_h = 430, 260
    sheet = Image.new("RGB", (tile_w * 4, tile_h * len(sample_phases)))
    draw = ImageDraw.Draw(sheet)
    draw_idx = 0
    previous = None
    midpoint = {}
    no_fg_real_differences = {}
    for phase in PHASES:
        physical, candidate, repeat = (pixels(frames[arm][phase]) for arm in ARMS)
        differences = {}
        for arm, comparison in (("candidate", candidate), ("repeat", repeat)):
            diff = np.abs(physical[:, y0:y1, x0:x1].astype(np.int16) - comparison[:, y0:y1, x0:x1])
            differences[arm] = {frame: {"mean_rgb": float(values.mean()),
                                        "pixels_over_8_pct": float(100 * (values.max(axis=2) > 8).mean())}
                                for frame, values in zip(("real", "generated"), diff)}
        measures[phase] = differences
        if no_fg:
            reference_real = pixels(no_fg[phase])[0]
            no_fg_real_differences[phase] = float(np.abs(physical[0, y0:y1, x0:x1].astype(np.int16)
                                                        - reference_real[y0:y1, x0:x1]).mean())
        current = {arm: luminance(frame[0]) for arm, frame in zip(ARMS, (physical, candidate, repeat))}
        if previous is not None and previous[0] == phase - 1:
            count, errors, lags = midpoint_errors(previous[1], current,
                {arm: luminance(frame[1]) for arm, frame in zip(ARMS, (physical, candidate, repeat))}, (x0, y0, x1, y1))
            midpoint[phase] = {"matched_patches": count, "errors": errors, "signed_lag_px": lags}
        previous = phase, current
        if phase not in sample_phases:
            continue
        pictures = (("real", physical[0]), ("FG physical MV", physical[1]), ("FG mirror candidate", candidate[1]),
                    ("FG off, real", reference_real) if no_fg else ("FG physical repeat", repeat[1]))
        for index, (label, frame) in enumerate(pictures):
            image = Image.fromarray(frame[y0:y1, x0:x1])
            image.thumbnail((tile_w, tile_h - 18), Image.Resampling.LANCZOS)
            sheet.paste(image, (index * tile_w, draw_idx * tile_h + 18))
            draw.text((index * tile_w + 4, draw_idx * tile_h + 3), f"{phase}   {label}", fill="white")
        draw_idx += 1
    summary = {arm: {frame: float(np.median([r[arm][frame]["mean_rgb"] for r in measures.values()]))
                     for frame in ("real", "generated")} for arm in ("candidate", "repeat")}
    report = {"region": [x0, y0, x1, y1], "summary_median_rgb_difference": summary, "per_phase": measures,
              "coverage": coverage}
    report["midpoint_proxy"] = midpoint
    proxy_stats = {}
    for regime, phases in (("all", PHASES), ("strafe", range(6, 21)), ("turn", range(36, 51))):
        proxy_stats[regime] = {}
        for arm in ARMS:
            values = [value for phase in phases if phase in midpoint for value in midpoint[phase]["errors"][arm]]
            lags = [value for phase in phases if phase in midpoint for value in midpoint[phase]["signed_lag_px"][arm]]
            proxy_stats[regime][arm] = {"patches": len(values), "p50": float(np.median(values)) if values else None,
                                       "p95": float(np.percentile(values, 95)) if values else None,
                                       "lag_patches": len(lags),
                                       "lag_median_px": float(np.median(lags)) if lags else None,
                                       "lag_abs_p95_px": float(np.percentile(np.abs(lags), 95)) if lags else None}
    report["midpoint_proxy_summary"] = proxy_stats
    if no_fg:
        report["no_fg_real_median_rgb_difference"] = float(np.median(list(no_fg_real_differences.values())))
        report["no_fg_real_per_phase"] = no_fg_real_differences
    sheet.save(ROOT / f"{args.label}-comparison.png")
    (ROOT / f"{args.label}-results.json").write_text(json.dumps(report, indent=2) + "\n", "utf-8")
    print(json.dumps({"changes": summary, "midpoint_proxy": proxy_stats,
                      "no_fg_real_change": report.get("no_fg_real_median_rgb_difference")}, indent=2))


if __name__ == "__main__":
    main()
