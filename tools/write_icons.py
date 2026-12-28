#!/usr/bin/env python3
"""Draws every icon of the plan and writes it as a vector drawable, with the gradients it needs.

Reads  ref/made/plan.json (tools/choose.py) and ref/made/extras.json (tools/make_extras.py)
Writes <out>/drawable/<name>.xml, <out>/color/<gradient>.xml and ref/made/icons.json (what was written)
"""
import argparse
import contextlib
import concurrent.futures as futures
import hashlib
import json
import os
import re
import shutil
import sys
import time
from functools import lru_cache
from pathlib import Path

for _name in ("OPENBLAS_NUM_THREADS", "OMP_NUM_THREADS", "MKL_NUM_THREADS"):
    os.environ.setdefault(_name, "1")

import cv2
import numpy as np

import brands
import choose
import colours
import cut_icons
import cutout
import draw_sets
import logos
import own_apps
import render
import vector

cv2.setNumThreads(1)
ROOT = cut_icons.ROOT
OUT = ROOT / "app/src/main/icons"
MOST = 63_000               # files in the pack: icons and gradients. An APK holds 65,535
# Colors for apps of which nobody knows one: taken by the name, so that they stay the same with every run
SPARE = ["3D7EF5", "0AA5A0", "34A853", "E0A100", "F57C1F", "E5433D", "EA4C89", "8B5CD6", "4F6BD8", "2E9CCA", "7A9E1F", "C2527A"]
BY_SYMBOL = {"photo_camera": "8B5CD6", "call": "34A853", "settings": "5B6B7F", "schedule": "3D7EF5", "alarm": "3D7EF5", "calculate": "F57C1F", "contacts": "3D7EF5", "folder": "E0A100",
             "sms": "34A853", "chat": "34A853", "photo_library": "EA4C89", "mic": "E5433D", "music_note": "F57C1F", "calendar_month": "3D7EF5", "language": "3D7EF5", "mail": "E5433D",
             "flashlight_on": "E0A100", "explore": "E5433D", "partly_cloudy_day": "2E9CCA", "radio": "F57C1F", "sticky_note_2": "E0A100", "storefront": "0AA5A0", "security": "34A853",
             "live_tv": "8B5CD6", "download": "34A853", "palette": "EA4C89", "keyboard": "5B6B7F", "terminal": "34A853", "picture_as_pdf": "E5433D", "wallpaper": "EA4C89"}
UNCLEAR = ("picture", "too many areas", "frayed")
KEPT = cut_icons.MADE / "kept"
ALIKE, OTHERS = 0.76, 8     # other drawings: how much two may cover each other, and how many an app gets
PROBLEMS = (OSError, ValueError, ArithmeticError, IndexError, KeyError, cv2.error)
# A change of the drawing code makes everything new
CODE = b"".join((Path(__file__).parent / f"{name}.py").read_bytes() for name in ("vector", "gradients", "render"))
_cuts: dict = {}


@lru_cache(4)
def symbol(source: str) -> np.ndarray:
    kind, name = source.split(":", 1)
    return logos.material_mask(name) if kind == "mat" else logos.game_mask(name)


@lru_cache(1)
def own_data():
    return own_apps.load()


@lru_cache(2)
def own_build(component: str) -> tuple:
    choices, layers, names = own_data()
    return own_apps.build(component, choices[component], layers, names)


def colour_of(item: dict) -> tuple[np.ndarray, list]:
    """The circle, and the main colors of the real icon."""
    if item.get("paint"):
        return colours.named(item["paint"])
    line = _cuts.get(item.get("from", ""))
    if line:
        palette = line["info"].get("palette") or []
        if item["source"] != "cut" and any(d.startswith(UNCLEAR) for d in line["doubts"]):
            # The colors of a picture are a jumble: the most important one is enough
            return (colours.flat(palette[0]) if palette else colours.neutral()), palette
        file = cut_icons.MADE / "cut" / f"{item['from']}.npz"
        if file.exists():
            with np.load(file) as data:
                return data["field"].astype(np.float32), palette
        if palette:
            return colours.flat(palette[0]), palette
    if item.get("hex"):
        rgb = render.parse_colour(item["hex"])
        return colours.flat(rgb), [rgb]
    name = item["source"].split(":")[-1]
    code = BY_SYMBOL.get(name) or SPARE[int(hashlib.sha1((item.get("from") or name).encode()).hexdigest(), 16) % len(SPARE)]
    rgb = render.parse_colour(code)
    return colours.flat(rgb), [rgb]


def logo_of(source: str, app: str, same: float) -> np.ndarray | None:
    if source == "cut":
        return choose.cut_of(app)
    if source == "app":
        with np.load(cut_icons.MADE / "app.npz") as data:
            return cut_icons.unpack(data)
    kind, name = source.split(":", 1)
    if kind in ("mat", "game"):
        return symbol(source)
    if kind == "brand":
        return logos.brand_mask(name)
    if kind == "draw":
        return logos.drawing_mask(name)
    mask = draw_sets.load(kind, name)
    if kind == "si" and mask is not None and same >= 0.9:
        cut = choose.cut_of(app)
        return choose.placed_like(mask, cut) if cut is not None else mask
    return mask


def sized(logo: np.ndarray | None, item: dict) -> np.ndarray | None:
    """Logos that were cut or drawn before the last change of the size get the one of today. Our own drawings have theirs."""
    if logo is not None and not item["source"].startswith("draw:"):
        logo = cutout.settled(logo)
    return cutout.simpler(logo, item["simple"]) if logo is not None and item.get("simple") else logo


def build(item: dict) -> tuple[np.ndarray | None, np.ndarray, list]:
    if item["category"] in ("folders", "letters", "calendar", "drawer") or item["source"] == "extras":
        with np.load(cut_icons.MADE / "extras" / f"{item['name']}.npz") as data:
            return cut_icons.unpack(data), data["field"].astype(np.float32), item["palette"]
    if item["source"].startswith("own:"):
        return own_build(item["source"][4:])
    if item.get("own"):
        # Another drawing for an app of the phone: the colors of the first one
        _, field, palette = own_build(item["own"])
        return sized(logo_of(item["source"], "", 0), item), field, palette
    return sized(logo_of(item["source"], item.get("from", ""), item.get("same", 0)), item), *colour_of(item)


def drawn(mask: np.ndarray, field: np.ndarray, palette: list) -> tuple[str, dict[str, str]]:
    """vector.icon, but what was drawn once is kept: a second run only draws what is new."""
    key = hashlib.sha1(CODE + np.round(np.clip(mask, 0, 1) * 255).astype(np.uint8).tobytes() + np.round(field).astype(np.int16).tobytes() + repr([[int(v) for v in c] for c in palette]).encode()).hexdigest()
    file = KEPT / key[:2] / f"{key}.json"
    if file.exists():
        text, files = json.loads(file.read_text())
        return text, files
    text, files = vector.icon(mask, field, palette)
    file.parent.mkdir(parents=True, exist_ok=True)
    part = file.with_suffix(f".{os.getpid()}")
    part.write_text(json.dumps([text, files]))
    os.replace(part, file)
    return text, files


def start(cuts: dict) -> None:
    _cuts.update(cuts)


def group(job: tuple[list[dict], str, dict | None]) -> list[tuple[str, str, dict, list]]:
    """One icon, or all other drawings of an app (main: its icon), of which only the really different ones are written."""
    items, folder, main = job
    before = []
    if main:
        with contextlib.suppress(*PROBLEMS):
            before.append(build(main)[0])
    return [one(item, folder, before if main else None) for item in items]


def one(item: dict, folder: str, before: list | None) -> tuple[str, str, dict, list]:
    """(name, error or nothing, gradients, colors)"""
    try:
        mask, field, palette = build(item)
        if mask is None or (mask > 0.5).sum() < 400:
            return item["name"], "no logo", {}, []
        if before is not None:
            most = max((logos.alike(mask, b) for b in before if b is not None), default=0.0)
            if most > ALIKE:
                return item["name"], "same as another one", {}, []
            # A set of all kinds of symbols can mean something else by the name: signal, the messenger or the bars of the phone
            if most < 0.3 and item["source"].startswith("brand:") and brands.SETS[item["source"][6:].split("/")[0]][1]:
                return item["name"], "another thing", {}, []
            if len(before) > OTHERS:
                return item["name"], "enough others", {}, []
            before.append(mask)
        text, files = drawn(mask, field, palette)
        Path(folder, "drawable", f"{item['name']}.xml").write_text(text)
        return item["name"], "", files, [[int(v) for v in c] for c in palette]
    except PROBLEMS as error:
        return item["name"], f"error: {type(error).__name__}: {error}"[:200], {}, []


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-j", "--jobs", type=int, default=6, help="processes at the same time (default 6)")
    parser.add_argument("--out", type=Path, default=OUT, help="folder for drawable/ and color/ (default app/src/main/icons)")
    parser.add_argument("--only", help="only icons whose name matches this pattern, added to what is there")
    parser.add_argument("--sample", type=int, help="only every n-th icon, to try it out")
    args = parser.parse_args()
    plan = json.loads((cut_icons.MADE / "plan.json").read_text())
    extras = json.loads((cut_icons.MADE / "extras.json").read_text())
    items = plan + extras
    by_name = {i["name"]: i for i in items}
    for item in items:
        first = by_name.get(item.get("main", ""))
        if item["category"] == "alternatives" and first and first["source"].startswith("own:"):
            item["own"] = first["source"][4:]
    # Folders and the like come first, then apps and their other drawings in the order of the plan, until the pack is full
    items.sort(key=lambda i: i.get("rank", -1))
    if args.only:
        items = [i for i in items if re.search(args.only, i["name"])]
    if args.sample:
        items = items[::args.sample]
    new = args.out if args.only else args.out.with_name(args.out.name + ".new")
    if not args.only and new.exists():
        shutil.rmtree(new)
    for part in ("drawable", "color"):
        (new / part).mkdir(parents=True, exist_ok=True)
    wanted = {i.get("from") for i in items}
    cuts = {k: v for k, v in cut_icons.lines(cut_icons.MADE / "cut.jsonl").items() if k in wanted and v.get("logo")}
    # The other drawings of an app are looked at together, at the place of the first one
    jobs, groups = [], {}
    for item in items:
        if item["category"] != "alternatives":
            jobs.append(([item], str(new), None))
        elif item["main"] in groups:
            groups[item["main"]].append(item)
        else:
            groups[item["main"]] = [item]
            jobs.append((groups[item["main"]], str(new), by_name.get(item["main"])))
    ranks = {i["name"]: i.get("rank", -1) for i in items}
    begin, written, skipped, gradients = time.time(), [], {}, {}
    with futures.ProcessPoolExecutor(args.jobs, initializer=start, initargs=(cuts,)) as pool:
        results = []
        for n, answers in enumerate(pool.map(group, jobs, chunksize=12), 1):
            results += answers
            if n % 1000 == 0 or n == len(jobs):
                speed = n / (time.time() - begin)
                print(f"{n}/{len(jobs)}, {speed:.1f}/s, {(len(jobs) - n) / speed / 60:.0f} min left", flush=True)
    for name, error, files, palette in sorted(results, key=lambda r: ranks[r[0]]):
        if error:
            skipped[name] = error
        elif len(written) + len(gradients.keys() | files.keys()) >= MOST:
            skipped[name] = "the pack is full"
            (new / "drawable" / f"{name}.xml").unlink()
        else:
            gradients |= files
            written.append({**by_name[name], "palette": palette})
    for name, text in {**gradients, **vector.shared()}.items():
        (new / "color" / f"{name}.xml").write_text(text)
    if not args.only:
        if args.out.exists():
            old = args.out.with_name(args.out.name + ".old")
            if old.exists():
                shutil.rmtree(old)
            args.out.rename(old)
            new.rename(args.out)
            shutil.rmtree(old)
        else:
            new.rename(args.out)
        (cut_icons.MADE / "icons.json").write_text(json.dumps(written, ensure_ascii=False, indent=0))
        (cut_icons.MADE / "skipped.json").write_text(json.dumps(skipped, ensure_ascii=False, indent=0))
    reasons: dict[str, int] = {}
    for error in skipped.values():
        reasons[error.split(":")[0]] = reasons.get(error.split(":")[0], 0) + 1
    print(f"{len(written)} icons, {len(gradients) + 2} gradients, left out: {reasons}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
