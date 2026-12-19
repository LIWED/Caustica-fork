"""Live P0-1 + P0-2 indoor ablation & HDR/Guide capture runner.

Usage (while Minecraft is running and camera is stationary in a test room):
    python scripts/run_p0_indoor_sweep.py p01 <scene_tag>   # P0-1 performance + per-bounce telemetry sweep
    python scripts/run_p0_indoor_sweep.py p02 <scene_tag>   # P0-2 fixed-exposure pre/post-RR HDR + guide captures
    python scripts/run_p0_indoor_sweep.py analyze <scene_tag>  # Parse latest.log + summarize P0-2 binary dumps
"""
import json
import os
import re
import sys
import time
from pathlib import Path

GAME_DIR = Path(r"E:\Minecraft\.minecraft\versions\26.3-Fabric 0.19.5")
CFG_PATH = GAME_DIR / "config" / "caustica-p0.properties"
LOG_PATH = GAME_DIR / "logs" / "latest.log"
CAP_DIR = GAME_DIR / "logs" / "p02-captures"

P01_CASES = [
    ("baseline_sharc_on_b8",   {"maxBounces": 8, "risCandidates": 8, "radianceCache": "true",  "pathStats": "true"}),
    ("sharc_off_b8",           {"maxBounces": 8, "risCandidates": 8, "radianceCache": "false", "pathStats": "true"}),
    ("sharc_smooth_b8",        {"maxBounces": 8, "risCandidates": 8, "radianceCache": "true",  "sharcIncludeSmooth": "true", "pathStats": "true"}),
    ("no_ris_sharc_off_b8",    {"maxBounces": 8, "risCandidates": 0, "radianceCache": "false", "pathStats": "true"}),
    ("no_solar_sharc_off_b8",  {"maxBounces": 8, "risCandidates": 8, "radianceCache": "false", "disableSolarNee": "true", "pathStats": "true"}),
    ("no_aircloud_b8",         {"maxBounces": 8, "risCandidates": 8, "radianceCache": "false", "disableIndirectAirCloud": "true", "pathStats": "true"}),
    ("bounces_1_sharc_off",    {"maxBounces": 1, "risCandidates": 8, "radianceCache": "false", "pathStats": "true"}),
    ("bounces_2_sharc_off",    {"maxBounces": 2, "risCandidates": 8, "radianceCache": "false", "pathStats": "true"}),
    ("bounces_4_sharc_off",    {"maxBounces": 4, "risCandidates": 8, "radianceCache": "false", "pathStats": "true"}),
    ("bounces_6_sharc_off",    {"maxBounces": 6, "risCandidates": 8, "radianceCache": "false", "pathStats": "true"}),
    ("bounces_8_sharc_off_2",  {"maxBounces": 8, "risCandidates": 8, "radianceCache": "false", "pathStats": "true"}),
]

P02_CASES = [
    ("rr_on_sharc_on_mis_on_spp1",   {"dlssRr": "true",  "radianceCache": "true",  "disableEmitterMis": "false", "spp": 1, "exposureMode": "manual", "manualEv": "1.5", "pathStats": "true"}),
    ("rr_on_sharc_off_mis_on_spp1",  {"dlssRr": "true",  "radianceCache": "false", "disableEmitterMis": "false", "spp": 1, "exposureMode": "manual", "manualEv": "1.5", "pathStats": "true"}),
    ("rr_on_sharc_off_mis_off_spp1", {"dlssRr": "true",  "radianceCache": "false", "disableEmitterMis": "true",  "spp": 1, "exposureMode": "manual", "manualEv": "1.5", "pathStats": "true"}),
    ("rr_off_sharc_off_spp1",        {"dlssRr": "false", "radianceCache": "false", "disableEmitterMis": "false", "spp": 1, "exposureMode": "manual", "manualEv": "1.5", "pathStats": "true"}),
    ("rr_off_sharc_off_spp16_ref",   {"dlssRr": "false", "radianceCache": "false", "disableEmitterMis": "false", "spp": 16, "exposureMode": "manual", "manualEv": "1.5", "pathStats": "true"}),
]

P02_MOTION_CASES = [
    ("motion_rr_on_sharc_off_autoexp",    {"dlssRr": "true",  "radianceCache": "false", "disableEmitterMis": "false", "spp": 1, "pathStats": "true"}),
    ("motion_rr_on_sharc_on_autoexp",     {"dlssRr": "true",  "radianceCache": "true",  "disableEmitterMis": "false", "spp": 1, "pathStats": "true"}),
    ("motion_rr_on_sharc_smooth_autoexp", {"dlssRr": "true",  "radianceCache": "true",  "sharcIncludeSmooth": "true", "disableEmitterMis": "false", "spp": 1, "pathStats": "true"}),
    ("motion_rr_on_sharc_off_fixev",      {"dlssRr": "true",  "radianceCache": "false", "disableEmitterMis": "false", "spp": 1, "exposureMode": "manual", "manualEv": "2.5", "pathStats": "true"}),
    ("motion_rr_off_sharc_off_fixev",     {"dlssRr": "false", "radianceCache": "false", "disableEmitterMis": "false", "spp": 1, "exposureMode": "manual", "manualEv": "2.5", "pathStats": "true"}),
]

P1B_AB_CASES = [
    ("p1b_visrr_on",   {"maxBounces": 8, "risCandidates": 8, "radianceCache": "true",  "disableVisRr": "false", "pathStats": "true"}),
    ("p1a_visrr_off",  {"maxBounces": 8, "risCandidates": 8, "radianceCache": "true",  "disableVisRr": "true",  "pathStats": "true"}),
    ("p0_sharc_off",   {"maxBounces": 8, "risCandidates": 8, "radianceCache": "false", "disableVisRr": "true",  "pathStats": "true"}),
]


def write_props(props: dict):
    lines = [f"{k}={v}" for k, v in props.items()]
    CFG_PATH.parent.mkdir(parents=True, exist_ok=True)
    CFG_PATH.write_text("\n".join(lines) + "\n", encoding="utf-8")


def clear_props():
    if CFG_PATH.exists():
        CFG_PATH.unlink()


def tail_log_since(offset: int):
    if not LOG_PATH.exists():
        return "", offset
    with LOG_PATH.open("rb") as f:
        f.seek(0, os.SEEK_END)
        end = f.tell()
        if end < offset:
            offset = 0
        f.seek(offset)
        data = f.read(end - offset)
    return data.decode("utf-8", errors="replace"), end


def run_sweep(mode: str, scene: str, dwell_s: float = 5.5):
    if mode == "p01":
        cases = P01_CASES
    elif mode == "p02":
        cases = P02_CASES
    elif mode == "p02_motion":
        cases = P02_MOTION_CASES
    elif mode == "p1b_ab":
        cases = P1B_AB_CASES
    else:
        raise ValueError(f"Unknown mode: {mode}")
    _, log_pos = tail_log_since(LOG_PATH.stat().st_size if LOG_PATH.exists() else 0)
    results = []
    try:
        for name, base_props in cases:
            tag = f"{scene}_{name}"
            props = dict(base_props)
            if mode in ("p02", "p02_motion"):
                settle = 1.5 if mode == "p02_motion" else 3.0
                wait_cap = 1.5 if mode == "p02_motion" else 3.0
                write_props(props)
                print(f"[{tag}] settling {settle:.1f}s...", flush=True)
                time.sleep(settle)
                props["captureTag"] = tag
                write_props(props)
                print(f"[{tag}] capturing HDR+Guides (wait {wait_cap:.1f}s)...", flush=True)
                time.sleep(wait_cap)
            else:
                write_props(props)
                print(f"[{tag}] measuring {dwell_s:.1f}s...", flush=True)
                time.sleep(dwell_s)
            chunk, log_pos = tail_log_since(log_pos)
            gpu_lines = [l.strip() for l in chunk.splitlines() if "[RT GPU raw]" in l]
            stat_lines = [l.strip() for l in chunk.splitlines() if "[RT PATH STATS]" in l]
            cap_lines = [l.strip() for l in chunk.splitlines() if "[RT P0 CAPTURE]" in l]
            results.append({"case": name, "tag": tag, "gpu": gpu_lines[-8:], "stats": stat_lines[-2:], "capture": cap_lines[-1:]})
            for sl in stat_lines[-1:]:
                print("  ", sl[-180:])
            for gl in gpu_lines:
                if "stage=indirect" in gl or "stage=primary" in gl or "stage=composite" in gl:
                    m_st = re.search(r"stage=(\w+).*?gpuMeanMs=([\d.]+)", gl)
                    if m_st:
                        print(f"   GPU {m_st.group(1):10s}: {m_st.group(2)} ms")
    finally:
        clear_props()
        print("Cleared caustica-p0.properties (normal settings restored).")

    out_json = CAP_DIR / f"{mode}_{scene}_results.json"
    out_json.parent.mkdir(parents=True, exist_ok=True)
    out_json.write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"Saved sweep results -> {out_json}")


if __name__ == "__main__":
    if len(sys.argv) < 3:
        print(__doc__)
        sys.exit(1)
    run_sweep(sys.argv[1].lower(), sys.argv[2])
