"""Check application-side FG waits in an isolated ihou 2x replay (requires JDK jfr)."""
import argparse
import json
from pathlib import Path
from statistics import median
import subprocess

from ihou_profile import present_windows, rows


def check(directory, limit_ms):
    log = (directory / "test.log").read_text(encoding="utf-8", errors="replace")
    trace = rows(directory / "trace.csv")
    windows = present_windows(log)
    data = subprocess.check_output([
        "jfr", "print", "--json", "--events", "dev.comfyfluffy.caustica.PresentStep",
        str(directory / "present.jfr"),
    ])
    events = [e["values"] for e in json.loads(data)["recording"]["events"]]
    errors = []
    if "[IHOU] done" not in log or not windows:
        errors.append("missing completed FG replay")
    for phase in dict.fromkeys(row["phase"] for row in trace):
        if phase == "off":
            continue
        stamps = [int(row["now"]) for row in trace if row["phase"] == phase]
        # Omit switch transients and the screenshot near the end of each phase.
        if len(stamps) < 32 or len(windows.get(phase, ())) < 2:
            errors.append(f"{phase} missing steady samples")
            continue
        region = [e for e in events if stamps[12] < e["startNs"] < stamps[-4]]
        presents = sorted((e["startNs"], e["step"], e["result"]) for e in region
                          if e["step"] in ("PRESENT_REAL", "PRESENT_GENERATED"))
        if (len(presents) < 20 or any(p[2] != 0 for p in presents)
                or any(a[1] == b[1] for a, b in zip(presents, presents[1:]))):
            errors.append(f"{phase} missing, failed or misordered 2x presents")
        samples = windows[phase][1:]
        result = {"profile": directory.name, "phase": phase, "presents": len(presents)}
        for field in ("realFps", "totalPresentFps", "actualHoldMs", "interpOk", "interpFallbackDuplicate"):
            result[field] = round(median(float(s[field]) for s in samples), 3)
        if phase != "unp" and not any(int(s["pacedGroups"]) for s in samples):
            errors.append(f"{phase} no paced groups")
        for step in ("PRESENT_GENERATED", "PRESENT_REAL", "SUBMIT", "REFLEX_SLEEP", "FRAME"):
            values = sorted((e["endNs"] - e["startNs"]) / 1e6 for e in region if e["step"] == step)
            if values:
                result[step] = [round(median(values), 3), round(values[int(.95 * (len(values) - 1))], 3)]
        if "PRESENT_REAL" not in result or result["PRESENT_REAL"][0] > limit_ms:
            errors.append(f"{phase} real present median missing or above {limit_ms} ms")
        print(json.dumps(result))
    return errors


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profiles", nargs="+", type=Path)
    parser.add_argument("--limit-ms", type=float, default=8)
    args = parser.parse_args()
    failures = [f"{p.name} {error}" for p in args.profiles for error in check(p, args.limit_ms)]
    if failures:
        raise SystemExit("\n".join(failures))
