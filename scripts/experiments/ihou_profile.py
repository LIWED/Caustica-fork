"""Summarize isolated ihou replays with frame timestamps and Caustica GPU timing windows."""
import argparse
import csv
import json
import re
from pathlib import Path
from statistics import mean, median


def rows(path):
    with path.open(encoding="utf-8-sig", newline="") as source:
        return list(csv.DictReader(source))


def timings(log):
    for line in log.splitlines():
        if "[RT GPU raw] stage=" in line and "cpuBeginFirstNs=" in line:
            yield dict(re.findall(r"(\w+)=([^\s,]+)", line))


def present_windows(log):
    phases = {}
    current = None
    for line in log.splitlines():
        marker = re.search(r"\[IHOU\] (\w+) \d+", line)
        if marker:
            current = marker[1]
        if current and "[FG present-rate]" in line:
            values = dict(re.findall(r"(\w+)=([0-9.]+)", line))
            if int(values["interpOk"]) > 0:
                phases.setdefault(current, []).append(values)
    return phases


def summarize(profile):
    frames = {int(row["frame"]): row for row in rows(profile / "rt-frame-stats/frame.csv")}
    trace = rows(profile / "trace.csv")
    log = (profile / "test.log").read_text(encoding="utf-8", errors="replace")
    gpu = list(timings(log))
    present = present_windows(log)
    for phase in dict.fromkeys(row["phase"] for row in trace):
        segment = [row for row in trace if row["phase"] == phase]
        if [int(row["age"]) for row in segment] != list(range(160)):
            raise ValueError(f"Incomplete or duplicate phase {phase}")
        # Skip mode changes and screenshot readback. Include all eight fill operations for dirty counts.
        samples = segment[32:154]
        intervals = sorted(int(s["ns"]) / 1e6 for s in samples)
        cpu = [frames[int(s["frame"]) - 1] for s in samples]
        whole = [frames[int(s["frame"]) - 1] for s in segment]
        start, stop = int(samples[0]["now"]), int(samples[-1]["now"])
        # Never split a GPU aggregate across phases or add nested cloud stages to their parent.
        windows = [w for w in gpu if start <= int(w["cpuBeginFirstNs"]) <= int(w["cpuBeginLastNs"]) <= stop]
        result = {"profile": profile.name, "phase": phase, "fps": round(1000 / mean(intervals), 2),
                  "frameP95Ms": round(intervals[(len(intervals) - 1) * 95 // 100], 2)}
        if phase in present:
            result["presentWindows"] = len(present[phase])
            for field in ("realFps", "totalPresentFps", "avgRealPresentMs", "avgInterpolateMs"):
                result[field] = round(median(float(w[field]) for w in present[phase]), 3)
        for field in ("entity.captureMs", "entity.blockEntitiesMs", "entitiesCaptured",
                      "blockEntitiesCaptured", "blockEntitiesScanned", "blockEntitiesSorted"):
            if field in cpu[0]:
                result[field] = round(median(float(row[field]) for row in cpu), 3)
        for field in ("terrain.dirtyDrainMs", "terrainDirtySignals", "terrainDirtyKeys",
                      "terrainDirtyProcessed", "terrainDirtyRetries", "sectionsSnapshotted",
                      "terrain.snapshotDispatchMs", "sectionCopies", "rainColumnsScanned", "rainColumnsReused",
                      "terrainTasksCancelled", "terrainBuildsCompleted"):
            if field in whole[0]:
                result[field] = round(sum(float(row[field]) for row in whole), 3)
        for stage in ("composite", "primary", "direct", "indirect", "rr"):
            values = [float(w["gpuMeanMs"]) for w in windows if w["stage"] == stage]
            if values:
                result[stage + "Ms"] = round(median(values), 3)
                result[stage + "Windows"] = len(values)
        yield result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profiles", nargs="+", type=Path)
    for directory in parser.parse_args().profiles:
        for summary in summarize(directory):
            print(json.dumps(summary, ensure_ascii=False))
