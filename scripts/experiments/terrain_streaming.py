"""Summarize a terrain replay recorded with -Dcaustica.rt.frameStats=true."""
import argparse
import csv
import json
from pathlib import Path


def read_rows(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        return list(csv.DictReader(stream))


def summarize(profile):
    frames = read_rows(profile / "rt-frame-stats" / "frame.csv")
    result = {"profile": profile.name}
    route = profile / "route.csv"
    if route.exists():
        # End-of-render samples. Discard the stationary lead-in and tail of the Novigrad flight.
        moving = [r for r in read_rows(route) if 41 <= int(r["phase"]) <= 360]
        if [int(r["phase"]) for r in moving] != list(range(41, 361)):
            raise ValueError(f"Incomplete movement interval in {profile}")
        by_frame = {int(r["frame"]): r for r in frames}
        frames = [by_frame[int(r["frame"])] for r in moving]
        times = sorted(int(r["ns"]) / 1e6 for r in moving)
        result["fps"] = round(len(times) * 1000 / sum(times), 2)
        for pct in (50, 95, 99, 100):
            result[f"p{pct}Ms"] = round(times[(len(times) - 1) * pct // 100], 3)
    result["frames"] = len(frames)
    for field in ("sectionsSnapshotted", "terrainAirSkipped", "terrainBuildsCompleted",
                  "terrainTasksCancelled", "terrainUploadBytes"):
        result[field] = sum(int(row[field]) for row in frames)
    for field in ("terrainUploadPeakPassBytes", "terrainUploadsPending"):
        result[field] = max(int(row[field]) for row in frames)
    result["snapshotDispatchMs"] = round(sum(float(row["terrain.snapshotDispatchMs"]) for row in frames), 3)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profiles", nargs="+", type=Path)
    for directory in parser.parse_args().profiles:
        print(json.dumps(summarize(directory), ensure_ascii=False))
