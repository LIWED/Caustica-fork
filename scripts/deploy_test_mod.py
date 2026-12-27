"""Deploy a verified 26.3 Caustica test JAR; keep all older JARs disabled."""
import argparse
from datetime import datetime
import hashlib
import json
import shutil
import tempfile
import zipfile
from pathlib import Path

DEFAULT_MODS = Path(r"E:\Minecraft\.minecraft\versions\26.3-caustica-gpt\mods")


def digest(path):
    sha = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            sha.update(chunk)
    return sha.hexdigest()


def metadata(path):
    with zipfile.ZipFile(path) as jar:
        return json.loads(jar.read("fabric.mod.json"))


def disabled_name(path):
    candidate = path.with_name(path.name + ".disabled")
    if candidate.exists():
        stamp = datetime.now().strftime("%Y%m%d-%H%M%S-%f")
        candidate = path.with_name(f"{path.stem}-{stamp}.jar.disabled")
        if candidate.exists():
            raise FileExistsError(candidate)
    return candidate


def active_caustica(mods):
    active = []
    # Identify Caustica by Fabric ID, not merely by filename.
    for path in sorted(mods.glob("*.jar")):
        try:
            if metadata(path).get("id") == "caustica":
                active.append(path)
        except (KeyError, zipfile.BadZipFile, UnicodeError, json.JSONDecodeError):
            if path.name.lower().startswith("caustica"):
                raise ValueError(f"Cannot verify existing Caustica JAR: {path}")
    return active


def deploy(source, mods, dry_run=False):
    source, mods = source.resolve(strict=True), mods.resolve(strict=True)
    if not mods.is_dir() or source.suffix.lower() != ".jar":
        raise ValueError("Expected a JAR and an existing mods directory")
    info = metadata(source)
    if info.get("id") != "caustica" or info.get("depends", {}).get("minecraft") != "26.3":
        raise ValueError("Source must be a Caustica Minecraft 26.3 mod")
    with zipfile.ZipFile(source) as jar:
        if jar.testzip() is not None:
            raise ValueError("Corrupt source JAR")
    checksum = digest(source)
    target = mods / source.name
    active = active_caustica(mods)
    if target.exists() and target not in active:
        raise ValueError(f"Refusing to replace unrelated file: {target}")
    same = target.exists() and digest(target) == checksum
    old = [p for p in active if p != target or not same]
    for path in old:
        print(f"Disable: {path.name}")
    print(f"{'Already installed' if same else 'Install'}: {target}")
    if dry_run:
        return

    # Stage and verify before disabling anything; restore old JARs if installation fails.
    renamed = []
    stage = None
    installed = False
    try:
        if not same:
            with tempfile.NamedTemporaryFile(dir=mods, suffix=".deploying", delete=False) as tmp:
                stage = Path(tmp.name)
            shutil.copy2(source, stage)
            if digest(stage) != checksum:
                raise IOError("Staged JAR hash mismatch")
        for path in old:
            backup = disabled_name(path)
            path.rename(backup)
            renamed.append((path, backup))
        if stage is not None:
            stage.rename(target)
            installed = True
        if digest(target) != checksum or active_caustica(mods) != [target]:
            raise IOError("Installed JAR verification failed")
    except Exception:
        if installed:
            target.unlink()
        for path, backup in reversed(renamed):
            backup.rename(path)
        raise
    finally:
        if stage is not None:
            stage.unlink(missing_ok=True)
    print(f"Verified active JAR: {target.name} SHA-256 {checksum}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("--mods", type=Path, default=DEFAULT_MODS)
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()
    deploy(args.jar, args.mods, args.dry_run)
