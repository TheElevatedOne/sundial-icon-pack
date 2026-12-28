#!/usr/bin/env python3
"""Copy the launcher apps and icon packs of a phone to ref/phone. Only reads from the phone.

Can be stopped and started again: files that have arrived completely are skipped.
"""
import argparse
import concurrent.futures as cf
import json
import re
import subprocess
import sys
import threading
import time
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PACKS = (
    "ginlemon.iconpackstudio.exported",
    "com.jndapp.lux.iconpack",
    "one4studio.iconpack.lena",
    "app.lawnchair.lawnicons.play",
)
LAUNCHER = "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"


def adb(*args: str) -> str:
    return subprocess.run(["adb", *args], capture_output=True, text=True, check=True).stdout


def launcher_entries() -> list[str]:
    found = set()
    for line in adb("shell", LAUNCHER).splitlines():
        line = line.strip()
        if "/" in line and " " not in line:
            package, activity = line.split("/", 1)
            found.add(f"{package}/{package + activity if activity.startswith('.') else activity}")
    return sorted(found)


def remote_files(packages: list[str]) -> dict[str, list[tuple[str, int]]]:
    """Path and size of every APK that is needed, asked for in one go."""
    script = "for p in " + " ".join(packages) + (
        "; do pm path $p | sed 's/^package://' | while read f; do echo \"$p $(stat -c %s \"$f\") $f\"; done; done"
    )
    files: dict[str, list[tuple[str, int]]] = {p: [] for p in packages}
    for line in adb("shell", script).splitlines():
        package, size, path = line.strip().split(" ", 2)
        name = path.rsplit("/", 1)[-1]
        is_split = name.startswith("split_")
        # Of the splits only those with pictures for a screen density hold icons
        if not is_split or re.search(r"dpi\.apk$", name) or package in PACKS:
            files[package].append((path, int(size)))
    return files


def copy(package: str, path: str, size: int, out: Path) -> int:
    target = out / package / path.rsplit("/", 1)[-1]
    if target.exists() and target.stat().st_size == size:
        return 0
    target.parent.mkdir(parents=True, exist_ok=True)
    part = target.with_suffix(".part")
    for attempt in range(3):
        subprocess.run(["adb", "pull", path, str(part)], capture_output=True, check=False)
        if part.exists() and part.stat().st_size == size:
            part.rename(target)
            return size
        time.sleep(1 + attempt)
    raise RuntimeError(f"{package}: {path} did not arrive completely")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ROOT / "ref/phone", help="target folder (default: ref/phone)")
    parser.add_argument("--jobs", type=int, default=3, help="files copied at the same time (default: 3)")
    args = parser.parse_args()

    entries = launcher_entries()
    packages = sorted({e.split("/")[0] for e in entries} | set(PACKS))
    files = remote_files(packages)
    args.out.mkdir(parents=True, exist_ok=True)
    (args.out / "launcher.json").write_text(json.dumps(entries, indent=1) + "\n")
    empty = [p for p, f in files.items() if not f]
    if empty:
        print("no APK found for:", ", ".join(empty), file=sys.stderr)

    # The icon packs first, then small before large: most apps are there early
    todo = [(p, path, size) for p, f in files.items() for path, size in f]
    todo.sort(key=lambda t: (t[0] not in PACKS, t[2]))
    total = sum(t[2] for t in todo)
    done = 0
    lock = threading.Lock()
    failed = []
    start = time.time()
    print(f"{len(packages)} apps, {len(todo)} files, {total / 1e9:.1f} GB", flush=True)
    with cf.ThreadPoolExecutor(args.jobs) as pool:
        jobs = {pool.submit(copy, *t, args.out / "apk"): t for t in todo}
        for n, job in enumerate(cf.as_completed(jobs), 1):
            package, path, size = jobs[job]
            try:
                job.result()
                zipfile.ZipFile(args.out / "apk" / package / path.rsplit("/", 1)[-1]).infolist()
            except (RuntimeError, zipfile.BadZipFile, OSError) as error:
                failed.append(f"{package}: {error}")
            with lock:
                done += size
            if n % 20 == 0 or n == len(todo):
                print(f"{n}/{len(todo)} files, {done / 1e9:.1f} GB, {time.time() - start:.0f} s", flush=True)
    for line in failed:
        print("FAILED", line, file=sys.stderr)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
