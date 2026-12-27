"""Check 1280x720 animation fixtures and summarize block-atlas draw calls in ihou replays."""
import argparse
import json
import re
from pathlib import Path


def switches(profile, start, stop, region):
    from PIL import Image, ImageStat

    signs = []
    for tick in range(start, stop, 5):
        with Image.open(profile / "screenshots" / f"tick{tick}.png") as image:
            if image.size != (1280, 720):
                raise ValueError(f"Unexpected extent at tick {tick}")
            red, green, _ = ImageStat.Stat(image.convert("RGB").crop(region)).mean
        if abs(red - green) >= 20:
            signs.append(red > green)
    return sum(a != b for a, b in zip(signs, signs[1:]))


def summarize(profile):
    log = (profile / "test.log").read_text(encoding="utf-8", errors="replace")
    guard = (profile / "exclusive.log").read_text(encoding="utf-8")
    if "invalidated" in guard or "exit 0" not in guard or "Stopping!" not in log:
        raise ValueError(f"Incomplete or overlapping replay in {profile}")
    ticks = dict(re.findall(r"\[TICKS\] (\w+) (\d+)", log))
    phases = {}
    draws = {}
    for phase, track, active, counters in re.findall(
            r"\[ANIM\] (\w+) rt=true track=(\w+) used=\[([^\]]*)\] draws=\{([^}]*)\}", log):
        counts = dict((k, int(v)) for k, v in re.findall(r"([^ ,]+)=(\d+)", counters))
        if not counts or phase in phases:
            raise ValueError(f"Missing or duplicate animation sample in {profile} {phase}")
        draws[phase] = counts
        phases[phase] = {"tracking": track == "true", "spritesDrawn": len(counts),
                         "calls": sum(counts.values()), "active": len(active.split(", ")) if active else 0}
        if phase in ticks:
            phases[phase]["callsPerTick"] = round(sum(counts.values()) / int(ticks[phase]), 2)
    if ticks:
        if not {"base", "move", "base2"} <= phases.keys() or not phases.keys() <= ticks.keys():
            raise ValueError(f"Incomplete ihou counters in {profile}")
    else:
        if not {"mirror", "glass", "reload", "removed", "hand", "placed", "away"} <= phases.keys():
            raise ValueError(f"Incomplete animation fixture in {profile}")
        for phase, first, end in (("mirror", 115, 195), ("glass", 270, 350),
                                  ("reload", 455, 535), ("hand", 740, 785)):
            region = (1000, 528, 1150, 641) if phase == "hand" else (480, 230, 565, 355)
            changes = switches(profile, first, end, region)
            if changes < 3:
                raise ValueError(f"Too few animation changes in {profile} {phase}")
            phases[phase]["colorChanges"] = changes
        if phases["mirror"]["tracking"]:
            for phase, counts in draws.items():
                if "minecraft:block/cyan_concrete" in counts:
                    raise ValueError(f"Unused test sprite updated during {phase}")
                needed = phase in ("mirror", "glass", "reload", "placed")
                if needed != ("minecraft:block/white_concrete" in counts):
                    raise ValueError(f"Unexpected wall animation activity during {phase}")
            if "minecraft:block/orange_concrete" not in draws["hand"]:
                raise ValueError("Missing hand animation")
            if "minecraft:block/lava_still" not in draws["removed"] or phases["away"]["active"]:
                raise ValueError("Missing lava or stale terrain animation after teleport")
    return phases


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profiles", nargs="+", type=Path)
    for directory in parser.parse_args().profiles:
        print(directory.name, json.dumps(summarize(directory), ensure_ascii=False))
