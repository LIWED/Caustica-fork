"""Read GPU timing windows without summing parent and child measurements.

Run this after a steady camera pass with caustica.rt.gpuStageTimings=true.
The optional time markers delimit the measured part of a controlled replay.
"""
import argparse
from collections import defaultdict
from pathlib import Path
import re

DEFAULT = Path(r"E:\Minecraft\.minecraft\versions\26.3-caustica-gpt\logs\latest.log")
PARENTS = ("cloudEnvironment", "cloudView")
CHILDREN = ("cloudWeather", "cloudLight", "cloudShadow", "cloudOpenings",
            "cloudSky", "cloudMarch", "cloudResolve")
STAGES = PARENTS + CHILDREN + ("primary", "direct", "indirect", "rr")
ROW = re.compile(r"\[RT GPU raw\] stage=(\w+) .*?samples=(\d+) gpuMeanMs=([\d.]+) "
                 r".*?cpuBeginFirstNs=(\d+) cpuBeginLastNs=(\d+)")


def measure(log):
    starts = {k: int(t) for k, t in re.findall(r"\[h7-start\] (\w+) (\d+)", log)}
    spans = [(k, starts[k], int(t), float(fps)) for k, t, fps in
             re.findall(r"\[h7-end\] (\w+) (\d+) ([\d.]+)", log) if k in starts]
    if not starts:
        spans = [("all", 0, float("inf"), None)]
    rows = [(k, int(n), float(ms), int(a), int(b)) for k, n, ms, a, b in ROW.findall(log)
            if k in STAGES and int(n) > 0]
    if not rows:
        raise ValueError("No GPU stage windows found. Check gpuStageTimings and the selected log.")
    for scene, start, end, fps in spans:
        weight = defaultdict(int)
        total = defaultdict(float)
        for key, count, ms, left, right in rows:
            if start <= left <= right <= end:
                total[key] += count * ms
                weight[key] += count
        times = {key: total[key] / count for key, count in weight.items()}
        if all(key in times for key in PARENTS):
            times["cloudTotal"] = sum(times[key] for key in PARENTS)
        yield scene, fps, times, dict(weight)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path, nargs="?", default=DEFAULT)
    args = parser.parse_args()
    log = args.log.read_text(encoding="utf-8", errors="replace")
    fields = ("cloudTotal",) + STAGES
    print("scene\tfps\t" + "\t".join(fields))
    for name, fps, times, counts in measure(log):
        print("\t".join([name, "-" if fps is None else f"{fps:.2f}"] +
                        [f"{times[k]:.3f}" if k in times else "-" for k in fields]))
    print("GPU times in ms. A dash means no matching timing window or the pass did not run.")
    print("cloudTotal includes only cloudEnvironment + cloudView. RT stages also shade other effects.")
