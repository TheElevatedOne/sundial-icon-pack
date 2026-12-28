#!/usr/bin/env python3
"""Checks what the other scripts wrote, before the app is built. Ends with 1 if something is wrong."""
import argparse
import collections
import concurrent.futures as futures
import json
import re
import sys
from pathlib import Path

import numpy as np

import choose
import cut_icons
import make_clocks
import vector

ROOT = cut_icons.ROOT
APP = ROOT / "app/src/main"
SOURCES = ("cut", "si", "brand", "lawn", "arctic", "mat", "game", "own", "app", "draw", "extras")
FROM = ("play", "fdroid", "izzy", "archive", "apple")
LIGHT = ((0, 0.299), (2, 0.587), (4, 0.114))
NAME = re.compile(r"^[a-z_][a-z0-9_]*$")


def extreme(text: str, folder: Path) -> bool:
    """Is the circle nearly white or black somewhere, with all colors that lie on it?"""
    bare = re.sub(r'<path android:name="(?:shadow|logo)"[^>]*/>', "", text)
    gradients = {c: (folder / f"{c}.xml").read_text() for c in re.findall(r"@color/(\w+)", bare)}
    picture = np.asarray(vector.render_file(bare, gradients, 64)).astype(float)
    light = (picture[..., :3] @ [w for _, w in LIGHT])[picture[..., 3] > 250]
    return bool(np.percentile(light, 2) < 35 or np.percentile(light, 98) > 235)


def look(files: list[str]) -> tuple[list[str], set[str], int]:
    """Problems of these icon files, the gradients they use, and their size."""
    wrong, used, size = [], set(), 0
    for file in files:
        text = Path(file).read_text()
        name = Path(file).stem
        size += len(text)
        parts = collections.Counter(re.findall(r'<path android:name="(\w+)"', text))
        if not text.rstrip().endswith("</vector>"):
            wrong.append(f"{name}: cut off")
        if any(not parts[p] for p in ("ground", "light", "shadow", "logo")):
            wrong.append(f"{name}: a layer is missing, it has {dict(parts)}")
        head = re.match(r'<vector [^>]*android:name="([^"]*)"', text)
        if not head or not re.fullmatch(r"-|[0-9A-F]{6}(,[0-9A-F]{6}){0,3}", head[1]):
            wrong.append(f"{name}: colours of the app are not written right")
        if any(len(p) > 32_000 for p in re.findall(r'pathData="([^"]*)"', text)):
            wrong.append(f"{name}: a path is too long for a compiled file")
        flat = re.search(r'name="ground"[^>]*fillColor="#(?:FF)?([0-9A-F]{6})"', text)
        if flat and not 35 < sum(int(flat[1][i:i + 2], 16) * w for i, w in LIGHT) < 232 and extreme(text, Path(file).parent.parent / "color"):
            wrong.append(f"{name}: circle nearly white or black (#{flat[1]})")
        used |= set(re.findall(r"@color/(\w+)", text))
    return wrong, used, size


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-j", "--jobs", type=int, default=6, help="processes at the same time (default 6)")
    args = parser.parse_args()
    wrong: list[str] = []
    icons = json.loads((cut_icons.MADE / "icons.json").read_text())
    files = {f.stem: str(f) for f in (APP / "icons/drawable").glob("*.xml")}
    colours = {f.stem for f in (APP / "icons/color").glob("*.xml")}
    names = [i["name"] for i in icons]

    # Names
    wrong += [f"{n}: twice in the list" for n, c in collections.Counter(names).items() if c > 1]
    wrong += [f"{n}: not a valid name" for n in names if not NAME.match(n) or n in choose.JAVA or n in choose.TAKEN - {"sundial_icon_pack"}]
    wrong += [f"{n}: in the list, but there is no file" for n in set(names) - files.keys()]
    wrong += [f"{n}: a file that is not in the list" for n in files.keys() - set(names)]
    here = {f.stem.split(".")[0] for d in (APP / "res").glob("drawable*") for f in d.iterdir()}
    wrong += [f"{n}: the app has a drawable of the same name" for n in here & set(names)]
    count = len(files) + len(colours)
    if count > 64_000:
        wrong.append(f"{count} files: more than an APK can hold together with the rest of the app")

    # Files
    order = sorted(files.values())
    used: set[str] = set()
    size = 0
    with futures.ProcessPoolExecutor(args.jobs) as pool:
        for problems, gradients, length in pool.map(look, [order[i:i + 500] for i in range(0, len(order), 500)]):
            wrong += problems
            used |= gradients
            size += length
    wrong += [f"{n}: a gradient that icons use is missing" for n in used - colours]
    wrong += [f"{n}: a gradient that no icon uses" for n in colours - used]

    # Lists
    text = (APP / "res/xml/appfilter.xml").read_text()
    items = re.findall(r'<item component="ComponentInfo\{([^}]*)\}" drawable="([^"]*)"', text)
    starts = collections.Counter(c for c, _ in items)
    wrong += [f"{c}: twice in appfilter.xml" for c, n in starts.items() if n > 1]
    wrong += [f"{c}: gets {d}, which is not there" for c, d in items if d not in files]
    wrong += [f"{c}: not a start screen" for c, _ in items if c.count("/") != 1 or c.startswith("/") or c.endswith("/") or " " in c]
    for prefix in set(re.findall(r'prefix="([^"]*)"', text)):
        wrong += [f"{prefix}{day}: a calendar day is missing" for day in range(1, 32) if f"{prefix}{day}" not in files]
    listed = set(re.findall(r'<item drawable="([^"]*)"', (APP / "res/xml/drawable.xml").read_text()))
    clocks = {f.stem for f in make_clocks.OUT.glob("live_clock_*.xml")}
    wrong += [f"{n}: not in drawable.xml" for n in set(names) - listed] + [f"{n}: in drawable.xml, but not there" for n in listed - files.keys() - clocks]
    wrong += [f"{n}: a live clock is missing" for n in set(make_clocks.names()) - clocks]
    for name in ("appfilter.xml", "drawable.xml"):
        if (APP / "res/xml" / name).read_bytes() != (APP / "assets" / name).read_bytes():
            wrong.append(f"{name}: res/xml and assets differ")
    rows = [r.split("\t") for r in (APP / "assets/icons.tsv").read_text().splitlines()]
    wrong += [f"{r[0]}: a line in icons.tsv has {len(r)} columns" for r in rows if len(r) != 6 or not r[5].isdigit()]
    if {r[0] for r in rows} != set(names):
        wrong.append("icons.tsv has other icons than the pack")

    # Where the drawings come from
    online = cut_icons.lines(cut_icons.ONLINE / "index.jsonl")
    for icon in icons:
        kind = icon["source"].split(":")[0]
        if kind not in SOURCES:
            wrong.append(f"{icon['name']}: unknown source {icon['source']}")
        if kind == "cut" and online.get(icon["from"], {}).get("source") not in FROM:
            wrong.append(f"{icon['name']}: nobody knows where its picture is from")

    # The user's own apps
    launcher = json.loads((ROOT / "ref/phone/launcher.json").read_text())
    private = json.loads((ROOT / "icons/own/private.json").read_text())
    missing = [c for c in launcher if c not in private and c not in starts]
    wrong += [f"{c}: an app of the phone without an icon" for c in missing]
    everything = text + (APP / "assets/icons.tsv").read_text()
    wrong += ["a private app is in the lists" for c in private if c.split("/")[0] in everything]

    kinds = collections.Counter(i["category"] for i in icons)
    print(f"{len(names)} icons {dict(kinds)}, {len(colours)} gradients, {size / 1e6:.0f} MB, {len(items)} start screens, {len(launcher) - len(missing) - len(private)} of {len(launcher) - len(private)} own apps")
    print(f"sources: {dict(collections.Counter(i['source'].split(':')[0] for i in icons).most_common())}")
    for line in wrong[:40]:
        print("WRONG", line)
    print(f"{len(wrong)} problems" if wrong else "nothing wrong")
    return 1 if wrong else 0


if __name__ == "__main__":
    sys.exit(main())
