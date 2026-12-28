#!/usr/bin/env python3
"""Cuts the logo out of every icon that was found online. Can be stopped and started again: only new pictures are done.

Reads  ref/online/index.jsonl and the pictures it names
Writes ref/made/cut/<app id>.npz (logo, colours) and one line per app in ref/made/cut.jsonl
"""
import argparse
import concurrent.futures as futures
import hashlib
import json
import os
import sys
import time
from pathlib import Path

# Many processes with one thread each are faster than many with sixteen, and leave the computer usable
for _name in ("OPENBLAS_NUM_THREADS", "OMP_NUM_THREADS", "MKL_NUM_THREADS"):
    os.environ.setdefault(_name, "1")

import cv2
import numpy as np
from PIL import Image

import cutout

cv2.setNumThreads(1)

ROOT = Path(__file__).resolve().parent.parent
ONLINE = ROOT / "ref/online"
MADE = ROOT / "ref/made"
OUTLINED = frozenset(json.loads((ROOT / "icons/outlined.json").read_text()))    # look better with the line than without it
VERSION = 6             # raise it when cutout.py draws something else: everything is done again


def pack(mask: np.ndarray) -> dict:
    """The logo without the empty rest of the canvas."""
    small = (np.clip(mask, 0, 1) * 255 + 0.5).astype(np.uint8)
    ys, xs = np.where(small > 0)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    return {"logo": small[y0:y1, x0:x1], "at": np.array([y0, x0, mask.shape[0]])}


def unpack(data) -> np.ndarray:
    y0, x0, n = (int(v) for v in data["at"])
    logo = data["logo"]
    out = np.zeros((n, n), np.float32)
    out[y0:y0 + logo.shape[0], x0:x0 + logo.shape[1]] = logo.astype(np.float32) / 255
    return out


def thumb(picture: Image.Image) -> str:
    """A coarse print of the picture: the same icon in two apps has the same one."""
    small = picture.convert("RGBA")
    flat = Image.new("RGBA", small.size, (255, 255, 255, 255))
    flat.alpha_composite(small)
    values = np.asarray(flat.convert("RGB").resize((12, 12), Image.Resampling.BOX), np.int32)
    return hashlib.sha1(((values + 12) // 24).astype(np.uint8).tobytes()).hexdigest()[:16]


def one(job: tuple[str, str]) -> dict:
    app, name = job
    file = ONLINE / name
    line = {"id": app, "file": name, "version": VERSION, "stamp": int(file.stat().st_mtime)}
    try:
        with Image.open(file) as picture:
            picture.load()
            line["thumb"] = thumb(picture)
            line["size"] = list(picture.size)
            result = cutout.cut(picture, bodies=app not in OUTLINED)
    except (OSError, ValueError, SyntaxError, ArithmeticError, IndexError, Image.DecompressionBombError, cv2.error) as error:
        return {**line, "doubts": [f"error: {type(error).__name__}: {error}"[:200]], "info": {}}
    info = {k: (v.item() if isinstance(v, np.generic) else v) for k, v in result.info.items()}
    line |= {"doubts": result.doubts, "info": info}
    if result.mask is not None:
        field = (np.clip(result.colour, 0, 255) + 0.5).astype(np.uint8)
        target = MADE / "cut" / f"{app}.npz"
        part = target.with_suffix(".part.npz")
        np.savez_compressed(part, field=field, **pack(result.mask))
        os.replace(part, target)
        line["logo"] = True
    return line


def lines(file: Path) -> dict[str, dict]:
    """The last line of every app."""
    found = {}
    if file.exists():
        for text in file.read_text().splitlines():
            if text.strip():
                line = json.loads(text)
                found[line["id"]] = line
    return found


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-j", "--jobs", type=int, default=6, help="processes at the same time (default 6)")
    parser.add_argument("--redo", metavar="WORD", help="do pictures again whose doubts or measures contain this word")
    parser.add_argument("--limit", type=int, help="stop after this many pictures")
    args = parser.parse_args()
    (MADE / "cut").mkdir(parents=True, exist_ok=True)
    done = lines(MADE / "cut.jsonl")
    jobs = []
    for app, line in lines(ONLINE / "index.jsonl").items():
        if line.get("status") != "found" or not line.get("file") or not (ONLINE / line["file"]).exists():
            continue
        old = done.get(app)
        again = args.redo and old and (args.redo in ",".join(old["doubts"]) or old["info"].get(args.redo))
        if old and not again and old["version"] == VERSION and old["file"] == line["file"] and old["stamp"] == int((ONLINE / line["file"]).stat().st_mtime):
            continue
        jobs.append((app, line["file"]))
    jobs = jobs[:args.limit]
    print(f"{len(jobs)} pictures to do, {len(done)} done before", flush=True)
    start = time.time()
    with futures.ProcessPoolExecutor(args.jobs) as pool, (MADE / "cut.jsonl").open("a") as out:
        for i, line in enumerate(pool.map(one, jobs, chunksize=8), 1):
            out.write(json.dumps(line, ensure_ascii=False) + "\n")
            if i % 200 == 0 or i == len(jobs):
                out.flush()
                rate = i / (time.time() - start)
                print(f"{i}/{len(jobs)}, {rate:.1f}/s, {(len(jobs) - i) / rate / 60:.0f} min left", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
