#!/usr/bin/env python3
"""Draws the free logo collections once in the size and place of this pack, so that the other scripts only load them.

Writes ref/made/sets/<set>/<name>.npz for Lawnicons, Arcticons and Simple Icons. Can be stopped and started again.
"""
import argparse
import concurrent.futures as futures
import os
import sys
import time

for _name in ("OPENBLAS_NUM_THREADS", "OMP_NUM_THREADS", "MKL_NUM_THREADS"):
    os.environ.setdefault(_name, "1")

import cv2
import numpy as np

import cut_icons
import logos

cv2.setNumThreads(1)
OUT = cut_icons.MADE / "sets"
FOLDERS = {"lawn": logos.LAWN / "svgs", "arctic": logos.ARCTIC, "si": logos.SIMPLE / "icons"}
DRAW = {"lawn": logos.lawn_mask, "arctic": logos.arctic_mask, "si": logos.simple_mask}


def load(kind: str, name: str) -> np.ndarray | None:
    file = OUT / kind / f"{name}.npz"
    if not file.exists():
        return None
    with np.load(file) as data:
        return cut_icons.unpack(data)


def one(job: tuple[str, str]) -> str:
    kind, name = job
    try:
        mask = DRAW[kind](name)
        if mask is None or (mask > 0.5).sum() < 400:
            return f"{kind}/{name}: empty"
        part = OUT / kind / f"{name}.part.npz"
        np.savez_compressed(part, **cut_icons.pack(mask))
        os.replace(part, OUT / kind / f"{name}.npz")
    except (ValueError, ArithmeticError, IndexError, cv2.error) as error:
        return f"{kind}/{name}: {type(error).__name__}: {error}"[:200]
    return ""


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-j", "--jobs", type=int, default=6, help="processes at the same time (default 6)")
    parser.add_argument("--limit", type=int, help="stop after this many drawings")
    args = parser.parse_args()
    jobs = []
    for kind, folder in FOLDERS.items():
        (OUT / kind).mkdir(parents=True, exist_ok=True)
        there = {file.stem for file in (OUT / kind).glob("*.npz")}
        jobs += [(kind, file.stem) for file in sorted(folder.glob("*.svg")) if file.stem not in there]
    jobs = jobs[:args.limit]
    print(f"{len(jobs)} drawings to do", flush=True)
    start, failed = time.time(), []
    with futures.ProcessPoolExecutor(args.jobs) as pool:
        for i, error in enumerate(pool.map(one, jobs, chunksize=16), 1):
            if error:
                failed.append(error)
            if i % 500 == 0 or i == len(jobs):
                rate = i / (time.time() - start)
                print(f"{i}/{len(jobs)}, {len(failed)} failed, {rate:.1f}/s, {(len(jobs) - i) / rate / 60:.0f} min left", flush=True)
    (OUT / "failed.txt").write_text("\n".join(failed))
    return 0


if __name__ == "__main__":
    sys.exit(main())
