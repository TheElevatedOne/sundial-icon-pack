#!/usr/bin/env python3
"""Writes the lists that launchers and the app read: which start screen gets which icon, and all icons by category.

Reads  ref/made/icons.json (tools/write_icons.py) and ref/work/calendars.json
Writes appfilter.xml, drawable.xml, appmap.xml, icons.tsv, icon_pack.xml and icon_back.webp into the app, and the numbers of icons and apps into the texts
"""
import argparse
import collections
import json
import math
import re
import sys
from xml.sax.saxutils import quoteattr

import numpy as np
from PIL import Image

import choose
import colours
import cut_icons
import make_clocks
import render
from make_extras import COLOURS

ROOT = cut_icons.ROOT
APP = ROOT / "app/src/main"
SYMBOL = re.compile("(mat|game|lawn|arctic):")
ALIKE = 0.16                # how different two colors may be for one icon (OKLab)
SCALE = 0.62                # how large a launcher draws the icon of an unknown app on the empty circle
PREVIEW = """whatsapp youtube instagram spotify chrome gmail netflix telegram facebook google_maps google_play_store discord reddit x tiktok signal
firefox amazon paypal duolingo google_photos google_drive messenger pinterest twitch linkedin snapchat steam github shazam uber airbnb outlook vlc
google_calendar google_keep protonmail bitwarden waze booking_com""".split()
# They say how many icons there are, always as "1,234 icons for 1,234 apps" or "1,234 round icons with a long shadow for 1,234 apps"
TEXTS = ("README.md", "CHANGELOG.md", "app/src/main/res/xml/changelog.xml", "fastlane/metadata/android/en-US/full_description.txt",
         "fastlane/metadata/android/en-US/changelogs/1.txt")
HEAD = '<?xml version="1.0" encoding="utf-8"?>\n'
TITLES = {"folders": "Folders", "calendar": "Calendar", "drawer": "App drawer", "clocks": "Clocks that show the time", "symbols": "Symbols", "letters": "Letters"}


def full(start: str) -> str:
    """package/.Activity -> package/package.Activity"""
    start = start.replace("\ufeff", "")        # one list has a byte order mark in a name
    package, activity = start.split("/", 1)
    return f"{package}/{package}{activity}" if activity.startswith(".") else start


def guesses(app: str, game: bool, near_home: bool) -> list[str]:
    """Start screens that many apps have, for an app whose own one nobody knows. A wrong guess does nothing: no launcher asks for it."""
    names = [f"{app}.MainActivity", f"{app}.SplashActivity"]
    if game:
        names.append("com.unity3d.player.UnityPlayerActivity")
    if near_home:
        names += [f"{app}.{n}" for n in ("activities.MainActivity", "activities.SplashActivity", "ui.MainActivity", "activity.SplashActivity", "activity.MainActivity",
                                         "ui.splash.SplashActivity", "Main", "ui.SplashActivity", "LauncherActivity", "ui.main.MainActivity")]
    return [f"{app}/{n}" for n in names]


def lab(palette: list) -> np.ndarray:
    return colours.oklab(np.array(palette[:1], np.float32).reshape(1, 1, 3))[0, 0]


def relatives(icons: list[dict]) -> dict[str, str]:
    """Start screens of apps whose icon found no room in the pack -> an icon in it with the same symbol in nearly the same color."""
    there = {i["name"] for i in icons}
    by_symbol: dict[str, list[tuple[str, np.ndarray]]] = collections.defaultdict(list)
    for icon in icons:
        if icon["category"] in ("apps", "symbols") and icon["palette"] and SYMBOL.match(icon["source"]):
            by_symbol[icon["source"]].append((icon["name"], lab(icon["palette"])))
    cuts = cut_icons.lines(cut_icons.MADE / "cut.jsonl")
    out = {}
    for left in json.loads((cut_icons.MADE / "plan.json").read_text()):
        if left["category"] != "apps" or left["name"] in there or left["source"] not in by_symbol:
            continue
        palette = cuts.get(left["from"], {}).get("info", {}).get("palette")
        if not palette:
            continue
        mine = lab(palette)
        name, far = min(((n, float(np.linalg.norm(c - mine))) for n, c in by_symbol[left["source"]]), key=lambda pair: pair[1])
        if far < ALIKE:
            out |= {full(start): name for start in left["start"]}
    return out


def known(icon: dict, own: dict[str, int]) -> int:
    """How well known an app is, 0 to about 100, so that the search can show Facebook before Face Changer: ten times the
    decimal logarithm of its installs. The author's own apps are never looked up, theirs are estimates (own)."""
    installs = icon.get("installs") or max((own.get(a, 0) for a in icon.get("apps", [])), default=0)
    return round(10 * math.log10(installs + 1)) if icon["category"] == "apps" else 0


def nearest(palette: list) -> str:
    """The calendar color next to the color of an app."""
    if not palette:
        return "blue"
    lab = colours.oklab(np.array([render.parse_colour(c) for c in COLOURS.values()], np.float32))
    own = colours.oklab(np.array(palette[0], np.float32))
    if colours.strength(own) < 0.04:
        return "blue"
    return list(COLOURS)[int(np.hypot(lab[:, 1] - own[1], lab[:, 2] - own[2]).argmin())]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.parse_args()
    icons = json.loads((cut_icons.MADE / "icons.json").read_text())
    there = {i["name"] for i in icons}
    own = json.loads((ROOT / "icons/own/installs.json").read_text())
    calendars = {full(c) for c in json.loads((ROOT / "ref/work/calendars.json").read_text())}

    # Which start screen gets which icon. Each one only once, the first icon wins
    given: dict[str, str] = {}
    for icon in icons:
        for start in icon.get("start", []):
            given.setdefault(full(start), icon["name"])
    for start, name in relatives(icons).items():
        given.setdefault(start, name)
    sure = {c.split("/")[0] for c in given}
    online = cut_icons.lines(cut_icons.ONLINE / "index.jsonl")
    near_home = json.loads(choose.NEAR_HOME.read_text()) if choose.NEAR_HOME.exists() else {}
    for icon in icons:
        for app in icon.get("apps", []):
            if app not in sure:
                for start in guesses(app, str(online.get(app, {}).get("category") or "").startswith("GAME"), app in near_home):
                    given.setdefault(start, icon["name"])
    # By name: the order of the plan would show which apps are on the phone of the author
    icons.sort(key=lambda i: (i["category"] == "alternatives", i["category"], i["name"]) if i["category"] in ("apps", "alternatives") else (False, "z", ""))
    palettes = {i["name"]: i["palette"] for i in icons}
    lines = [HEAD + "<resources>", '\t<iconback img1="icon_back"/>', f'\t<scale factor="{SCALE}"/>']
    for component in sorted(calendars & given.keys()):
        google = component.startswith("com.google.android.calendar/")
        prefix = f"calendar_{'google' if google else nearest(palettes[given[component]])}_"
        lines.append(f'\t<calendar component={quoteattr("ComponentInfo{" + component + "}")} prefix="{prefix}"/>')
    lines += make_clocks.entries()
    for component, name in sorted(given.items()):
        lines.append(f'\t<item component={quoteattr("ComponentInfo{" + component + "}")} drawable="{name}"/>')
    appfilter = "\n".join(lines) + "\n</resources>\n"

    # All icons by category, for the choice in the launcher
    groups: dict[str, list[str]] = collections.defaultdict(list)
    for icon in sorted(icons, key=lambda i: (i["label"].casefold(), i["name"])):
        kind = icon["category"]
        first = icon["name"].lstrip("_")[0].upper()
        letter = "#" if first.isdigit() else first
        if kind == "apps":
            if "google" in icon["name"] or any(a.startswith("com.google.") for a in icon["apps"]):
                groups["Google"].append(icon["name"])
            groups[letter].append(icon["name"])
        elif kind == "alternatives":
            groups[f"More drawings {letter}"].append(icon["name"])
        else:
            groups[TITLES[kind]].append(icon["name"])
    keep = [i["name"] for i in icons if i["category"] in ("folders", "calendar", "drawer", "letters")]
    for title in ("Folders", "Calendar", "App drawer", "Letters"):
        groups[title] = [n for n in keep if n in set(groups[title])]
    groups[TITLES["clocks"]] = make_clocks.names()
    order = ["Google", "Symbols", "Folders", "Calendar", TITLES["clocks"], "App drawer", "Letters", "#", *map(chr, range(65, 91))]
    order += [f"More drawings {t}" for t in ("#", *map(chr, range(65, 91)))]
    lines = [HEAD + "<resources>", "\t<version>1</version>"]
    for title in order:
        if groups[title]:
            lines.append(f"\t<category title={quoteattr(title)}/>")
            lines += [f'\t<item drawable="{n}"/>' for n in groups[title]]
    drawable = "\n".join(lines) + "\n</resources>\n"

    appmap = HEAD + "<appmap>\n" + "".join(f'\t<item class={quoteattr(c.split("/", 1)[1])} name="{n}"/>\n' for c, n in sorted(given.items())) + "</appmap>\n"
    table = "".join("\t".join((i["name"], i["label"].replace("\t", " "), i["category"], i.get("main") or i["name"], " ".join(sorted(i.get("apps", []), key=len)[:3]), str(known(i, own)))) + "\n" for i in icons)
    chosen = [n for n in PREVIEW if n in there]
    if len(chosen) < 20:
        chosen += [i["name"] for i in icons if i["category"] == "apps" and i["name"] not in chosen][:20 - len(chosen)]
    preview = HEAD + "<resources>\n    <string-array name=\"icons_preview\">\n" + "".join(f"        <item>{n}</item>\n" for n in chosen) + "    </string-array>\n</resources>\n"

    for folder in (APP / "res/xml", APP / "assets"):
        (folder / "appfilter.xml").write_text(appfilter)
        (folder / "drawable.xml").write_text(drawable)
    (APP / "res/xml/appmap.xml").write_text(appmap)
    (APP / "assets/icons.tsv").write_text(table)
    (APP / "res/values/icon_pack.xml").write_text(preview)
    circle = render.draw(np.zeros((render.MASTER, render.MASTER), np.float32), colours.neutral(), 432)
    Image.Image.save(circle, APP / "res/drawable-nodpi/icon_back.webp", lossless=True, method=6)
    for name in TEXTS:
        text, found = re.subn(r"(?:[\d,]+|ICON_COUNT)((?: [a-z]+)*? icons(?: [a-z]+)*?) for (?:[\d,]+|APP_COUNT) apps",
                              lambda m: f"{len(icons):,}{m[1]} for {len(sure):,} apps", (ROOT / name).read_text())
        if not found:
            raise ValueError(f"{name}: no place for the numbers of icons and apps")
        (ROOT / name).write_text(text)
    print(f"{len(icons)} icons for {len(sure)} apps, {len(given)} start screens, {len(calendars & given.keys())} calendars, {len(chosen)} in the preview")
    return 0


if __name__ == "__main__":
    sys.exit(main())
