"""Analyze P0-1 sweep JSON and P0-2 binary HDR + Guide captures.

Usage:
    python scripts/analyze_p0_results.py <scene_tag> [out_dir]
"""
import json
import math
import re
import sys
from pathlib import Path
import numpy as np

CAP_DIR = Path(r"E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5\logs\p02-captures")


def parse_p01(scene: str):
    p = CAP_DIR / f"p01_{scene}_results.json"
    if not p.exists():
        print(f"No P0-1 results at {p}")
        return
    data = json.loads(p.read_text(encoding="utf-8"))
    print(f"================ P0-1: {scene} ================")
    for item in data:
        stages = {}
        for g in item["gpu"]:
            m = re.search(r"stage=(\w+).*?gpuMeanMs=([\d.]+)", g)
            if m:
                stages[m.group(1)] = float(m.group(2))
        st = item["stats"][-1] if item["stats"] else ""
        idx = st.find("[RT PATH STATS]")
        if idx >= 0:
            st = st[idx:]
        ind = stages.get("indirect", float("nan"))
        pri = stages.get("primary", float("nan"))
        rr = stages.get("rr", float("nan"))
        print(f"\n[{item['case']}]  primary={pri:.2f}ms  indirect={ind:.2f}ms  rr={rr:.2f}ms")
        print(" ", st)


def load_buffer(buf_dir: Path, name: str, meta: dict) -> np.ndarray:
    raw = (buf_dir / f"{name}.bin").read_bytes()
    w, h, fmt = meta["w"], meta["h"], meta["format"]
    if fmt == "RGBA16F":
        return np.frombuffer(raw, dtype=np.float16).astype(np.float32).reshape(h, w, 4)
    if fmt == "R32F":
        return np.frombuffer(raw, dtype=np.float32).reshape(h, w)
    if fmt == "RG16F":
        return np.frombuffer(raw, dtype=np.float16).astype(np.float32).reshape(h, w, 2)
    raise ValueError(fmt)


def tonemap_srgb(rgb: np.ndarray, ev: float) -> np.ndarray:
    x = np.maximum(rgb * (2.0 ** ev), 0.0)
    # Simple ACES-like filmic curve for visual inspection
    mapped = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14)
    mapped = np.clip(mapped, 0.0, 1.0)
    srgb = np.where(mapped <= 0.0031308, mapped * 12.92, 1.055 * (mapped ** (1.0 / 2.4)) - 0.055)
    return np.clip(srgb * 255.0 + 0.5, 0, 255).astype(np.uint8)


def chroma_stats(rgb: np.ndarray):
    rgb = np.nan_to_num(rgb, nan=0.0, posinf=0.0, neginf=0.0)
    lum = 0.2126 * rgb[..., 0] + 0.7152 * rgb[..., 1] + 0.0722 * rgb[..., 2]
    # Chromatic spread (max - min) / (lum + eps) & raw RGB channel spread in dark regions
    c_spread = np.max(rgb, axis=-1) - np.min(rgb, axis=-1)
    # Local 4x4 block variance of color difference (R-G, B-G) to detect low-frequency rainbow marbling
    h, w, _ = rgb.shape
    h4, w4 = (h // 8) * 8, (w // 8) * 8
    blk = rgb[:h4, :w4].reshape(h4 // 8, 8, w4 // 8, 8, 3).mean(axis=(1, 3))
    rg = blk[..., 0] - blk[..., 1]
    bg = blk[..., 2] - blk[..., 1]
    # Spatial std of chroma across 8x8 blocks (captures rainbow blotches)
    blk_lum = 0.2126 * blk[..., 0] + 0.7152 * blk[..., 1] + 0.0722 * blk[..., 2]
    # Relative chroma ratio in dark-but-nonzero blocks
    valid = blk_lum > 1e-5
    rel_chroma = np.sqrt(rg[valid] ** 2 + bg[valid] ** 2) / (blk_lum[valid] + 1e-6) if np.any(valid) else np.array([0.0])
    # Pixel-level color variance & negative pixels
    neg_frac = float(np.mean(np.any(rgb < -1e-6, axis=-1)))
    zero_frac = float(np.mean(lum <= 1e-6))
    return {
        "lum_mean": float(lum.mean()),
        "lum_p50": float(np.percentile(lum, 50)),
        "lum_p95": float(np.percentile(lum, 95)),
        "lum_p99": float(np.percentile(lum, 99)),
        "lum_max": float(lum.max()),
        "zero_frac": zero_frac,
        "neg_frac": neg_frac,
        "c_spread_mean": float(c_spread.mean()),
        "blk8_rg_std": float(np.std(rg)),
        "blk8_bg_std": float(np.std(bg)),
        "blk8_rel_chroma_p50": float(np.percentile(rel_chroma, 50)),
        "blk8_rel_chroma_p95": float(np.percentile(rel_chroma, 95)),
    }


def analyze_p02(scene: str, out_dir, prefix: str = "p02"):
    p = CAP_DIR / f"{prefix}_{scene}_results.json"
    if not p.exists():
        print(f"No {prefix} results at {p}")
        return
    data = json.loads(p.read_text(encoding="utf-8"))
    print(f"\n================ {prefix.upper()}: {scene} ================")
    try:
        from PIL import Image
        has_pil = True
    except ImportError:
        has_pil = False

    if out_dir:
        out_dir.mkdir(parents=True, exist_ok=True)

    ref_pre = None
    for item in data:
        tag = item["tag"]
        cdir = CAP_DIR / tag
        sfile = cdir / "summary.json"
        if not sfile.exists():
            print(f"\n[{tag}] MISSING summary.json! capture log={item.get('capture')}")
            continue
        summary = json.loads(sfile.read_text(encoding="utf-8"))
        bmeta = summary["buffers"]
        pre = load_buffer(cdir, "pre_rr", bmeta["pre_rr"])[..., :3]
        post = load_buffer(cdir, "post_rr", bmeta["post_rr"])[..., :3]
        exp = load_buffer(cdir, "exposure", bmeta["exposure"])
        g_alb = load_buffer(cdir, "g_albedo", bmeta["g_albedo"])[..., :3]
        g_nrm = load_buffer(cdir, "g_normal", bmeta["g_normal"])
        g_dep = load_buffer(cdir, "g_depth", bmeta["g_depth"])
        g_mot = load_buffer(cdir, "g_motion", bmeta["g_motion"])
        g_spc = load_buffer(cdir, "g_spec_albedo", bmeta["g_spec_albedo"])[..., :3]

        if "spp16_ref" in tag:
            ref_pre = pre

        ps = chroma_stats(pre)
        qs = chroma_stats(post)
        print(f"\n[{tag}] rrOn={summary['rrOn']} sharcOn={summary['sharcOn']} spp={summary['spp']} exp={float(exp.flat[0]):.4f}")
        print(f"  PRE-RR  ({bmeta['pre_rr']['w']}x{bmeta['pre_rr']['h']}): "
              f"lum mean={ps['lum_mean']:.5f} p50={ps['lum_p50']:.5f} p95={ps['lum_p95']:.5f} p99={ps['lum_p99']:.5f} max={ps['lum_max']:.3f} "
              f"zero={ps['zero_frac']*100:.1f}% neg={ps['neg_frac']*100:.2f}% "
              f"blk8_rg_std={ps['blk8_rg_std']:.5f} blk8_bg_std={ps['blk8_bg_std']:.5f} relChroma(p50/p95)={ps['blk8_rel_chroma_p50']:.3f}/{ps['blk8_rel_chroma_p95']:.3f}")
        print(f"  POST-RR ({bmeta['post_rr']['w']}x{bmeta['post_rr']['h']}): "
              f"lum mean={qs['lum_mean']:.5f} p50={qs['lum_p50']:.5f} p95={qs['lum_p95']:.5f} p99={qs['lum_p99']:.5f} max={qs['lum_max']:.3f} "
              f"zero={qs['zero_frac']*100:.1f}% neg={qs['neg_frac']*100:.2f}% "
              f"blk8_rg_std={qs['blk8_rg_std']:.5f} blk8_bg_std={qs['blk8_bg_std']:.5f} relChroma(p50/p95)={qs['blk8_rel_chroma_p50']:.3f}/{qs['blk8_rel_chroma_p95']:.3f}")
        print(f"  GUIDES: albedo_mean={g_alb.mean():.3f} rough_mean={g_nrm[...,3].mean():.3f} rough_p50={np.percentile(g_nrm[...,3],50):.3f} "
              f"rough<0.35={np.mean(g_nrm[...,3]<0.35)*100:.1f}% depth_p50={np.percentile(g_dep,50):.2f} "
              f"mv_max={np.abs(g_mot).max():.4f} specAlb_mean={g_spc.mean():.4f}")

        if has_pil and out_dir:
            # Choose an inspection EV so dark walls are clearly visible (EV +4.0 and EV +6.0)
            for ev in (3.0, 5.5):
                Image.fromarray(tonemap_srgb(pre, ev)).save(out_dir / f"{tag}_pre_ev{ev:.1f}.png")
                Image.fromarray(tonemap_srgb(post, ev)).save(out_dir / f"{tag}_post_ev{ev:.1f}.png")
            if "rr_on_sharc_on" in tag:
                Image.fromarray(np.clip(g_alb * 255, 0, 255).astype(np.uint8)).save(out_dir / f"{scene}_guide_albedo.png")
                n_vis = np.clip((g_nrm[..., :3] * 0.5 + 0.5) * 255, 0, 255).astype(np.uint8)
                Image.fromarray(n_vis).save(out_dir / f"{scene}_guide_normal.png")
                r_vis = np.clip(g_nrm[..., 3] * 255, 0, 255).astype(np.uint8)
                Image.fromarray(r_vis).save(out_dir / f"{scene}_guide_roughness.png")

    if ref_pre is not None:
        print(f"\n--- Error vs spp16 reference ({ref_pre.shape[1]}x{ref_pre.shape[0]}) ---")
        ref_lum = 0.2126 * ref_pre[..., 0] + 0.7152 * ref_pre[..., 1] + 0.0722 * ref_pre[..., 2]
        for item in data:
            tag = item["tag"]
            cdir = CAP_DIR / tag
            sfile = cdir / "summary.json"
            if not sfile.exists():
                continue
            summary = json.loads(sfile.read_text(encoding="utf-8"))
            pre = load_buffer(cdir, "pre_rr", summary["buffers"]["pre_rr"])[..., :3]
            if pre.shape == ref_pre.shape:
                diff = pre - ref_pre
                rmse = float(np.sqrt(np.mean(diff ** 2)))
                bias = float(np.mean(diff))
                print(f"  {tag:45s} pre_rr RMSE={rmse:.5f} bias={bias:+.5f}")


if __name__ == "__main__":
    scene = sys.argv[1]
    out_dir = Path(sys.argv[2]) if len(sys.argv) > 2 else None
    parse_p01(scene)
    analyze_p02(scene, out_dir, "p02")
    analyze_p02(scene, out_dir, "p02_motion")
