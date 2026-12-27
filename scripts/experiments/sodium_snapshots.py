"""Validate isolated snapshot replays, including optional full rain-table audits."""
import argparse
import json
import re
from pathlib import Path

from ihou_profile import summarize


def markers(text, tag):
    phases = {}
    for phase, values in re.findall(r"\[" + tag + r"\] (\w+) (.*)", text):
        if phase in phases:
            raise ValueError(f"Duplicate {tag} record for {phase}")
        phases[phase] = {name: int(value) for name, value in re.findall(r"(\w+)=(\d+)", values)}
    return phases


def check(profile):
    guard = (profile / "exclusive.log").read_text(encoding="utf-8")
    log = (profile / "test.log").read_text(encoding="utf-8", errors="replace")
    if "invalidated" in guard or "exit 0" not in guard or "Stopping!" not in log:
        raise ValueError(f"Incomplete or overlapping replay in {profile}")
    samples = markers(log, "SNAP")
    audits = markers(log, "AUDIT")
    stages = list(summarize(profile))
    expected = ["load", "base", "move", "edits", "edits2", "base2"]
    if list(samples) != expected or [s["phase"] for s in stages] != expected[1:]:
        raise ValueError(f"Missing phases in {profile}")
    if any(not s["rain"] or not s["rt"] for s in samples.values()):
        raise ValueError(f"Inactive snapshot probe in {profile}")
    result = {"profile": profile.name}
    if audits or "-Dprobe.audit=true" in (profile / "test.args").read_text(encoding="utf-8"):
        if list(audits) != expected:
            raise ValueError(f"Incomplete audit in {profile}")
        for phase, audit in audits.items():
            if audit["wrong"] or audit["checked"] != 256 * samples[phase]["arrays"]:
                raise ValueError(f"Rain table mismatch in {profile} {phase}")
            if phase.startswith("edits") and "roof" in audit and not (audit["roof"] and audit["below"]):
                raise ValueError(f"Roof did not change height in {profile} {phase}")
        result["checked"] = sum(a["checked"] for a in audits.values())
        result["immutableTables"] = audits["base2"]["saved"]
    result["load"] = samples["load"]
    result["phases"] = []
    for stage in stages:
        s = samples[stage["phase"]]
        row = {k: stage[k] for k in ("phase", "terrain.snapshotDispatchMs", "sectionCopies",
                                     "rainColumnsScanned", "rainColumnsReused") if k in stage}
        if not audits:
            row["fps"] = stage["fps"]
        row.update(rainMs=s["rainNs"] / 1e6, rtCopies=s["rt"], sodiumCopies=s["sd"],
                   rtCopyMs=s["rtNs"] / 1e6, afterSodium=s["rtSame"], afterSodiumMs=s["rtSameNs"] / 1e6)
        result["phases"].append(row)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profiles", type=Path, nargs="+")
    for directory in parser.parse_args().profiles:
        print(json.dumps(check(directory), ensure_ascii=False))
