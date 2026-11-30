#!/usr/bin/env python3
"""Prepare the pinned speech runtime/model for an offline-capable Eta APK.
Run by Gradle inside the Android build container. Never writes to source directories.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import urllib.request
import zipfile


def sha256(path):
    result = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            result.update(block)
    return result.hexdigest()


def prepare(manifest_path, cache, output, offline=False):
    manifest = json.loads(manifest_path.read_text())
    cache.mkdir(parents=True, exist_ok=True)
    archive = cache / manifest["archive"]
    if not archive.is_file():
        if offline:
            raise RuntimeError("Offline build needs the pinned TTS archive in " + str(archive) +
                               "; run an online build once to populate the cache.")
        partial = archive.with_suffix(".download")
        try:
            with urllib.request.urlopen(manifest["url"], timeout=120) as source, partial.open("wb") as target:
                shutil.copyfileobj(source, target, 1024 * 1024)
            if sha256(partial) != manifest["sha256"]:
                raise RuntimeError("TTS archive SHA-256 mismatch")
            os.replace(partial, archive)
        finally:
            partial.unlink(missing_ok=True)
    if sha256(archive) != manifest["sha256"]:
        raise RuntimeError("Cached TTS archive SHA-256 mismatch: " + str(archive))
    output.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(archive) as bundle:
        for source, relative in manifest["entries"].items():
            destination = (output / relative).resolve()
            if not destination.is_relative_to(output.resolve()):
                raise RuntimeError("Unsafe TTS output path")
            destination.parent.mkdir(parents=True, exist_ok=True)
            partial = destination.with_suffix(destination.suffix + ".prepare")
            with bundle.open(source) as data, partial.open("wb") as target:
                shutil.copyfileobj(data, target, 1024 * 1024)
            os.replace(partial, destination)
    (output / "model-version.txt").write_text(manifest["version"] + "\n" + manifest["sha256"] + "\n")
    print("Prepared bundled offline TTS: " + manifest["version"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--cache", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    prepare(args.manifest, args.cache, args.output, args.offline)
