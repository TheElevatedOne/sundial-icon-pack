#!/usr/bin/env python3
"""Draws docs/icons.png for the README from the finished icons: well-known apps, folders, calendar, letters.

Run it after make_lists.py:  .venv/bin/python tools/preview.py
"""
import argparse
import re
from pathlib import Path

from PIL import Image

import vector

ROOT = Path(__file__).resolve().parent.parent
ICONS = ROOT / "app/src/main/icons"
LIST = ROOT / "app/src/main/assets/icons.tsv"
SIZE, GAP = 96, 14
# Many of the most installed apps are parts of a phone that nobody knows by their icon
APPS = """whatsapp instagram facebook youtube tiktok spotify netflix reddit discord telegram pinterest snapchat
google_chrome gmail google_maps google_photos google_drive google_play_store firefox signal x messenger duolingo uber
microsoft_word microsoft_excel microsoft_onedrive dropbox github wikipedia twitch paypal amazon_shopping ebay airbnb booking
steam roblox candy_crush_saga subway_surfers hill_climb_racing clash_royale pokemon_go minecraft chess vlc shazam soundcloud"""
OTHERS = """folder_games folder_music folder_photography folder_finance folder_travel folder_shopping
calendar_blue_1 calendar_red_24 letter_a_teal letter_s_orange drawer_grid_green drawer_dots_purple"""


def draw(name: str) -> Image.Image:
    text = (ICONS / "drawable" / f"{name}.xml").read_text()
    colours = {c: (ICONS / "color" / f"{c}.xml").read_text() for c in re.findall(r"@color/(\w+)", text)}
    return vector.render_file(text, colours, SIZE)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--out", type=Path, default=ROOT / "docs/icons.png")
    parser.add_argument("--columns", type=int, default=12)
    args = parser.parse_args()
    there = {line.split("\t")[0] for line in LIST.read_text().splitlines()}
    names = (APPS + "\n" + OTHERS).split()
    missing = [n for n in names if n not in there]
    if missing:
        raise SystemExit(f"Not in {LIST.name}: {' '.join(missing)}")
    step = SIZE + GAP
    rows = -(-len(names) // args.columns)
    sheet = Image.new("RGBA", (args.columns * step + GAP, rows * step + GAP), (0, 0, 0, 0))
    for i, name in enumerate(names):
        icon = draw(name)
        sheet.paste(icon, (GAP + i % args.columns * step, GAP + i // args.columns * step), icon)
    args.out.parent.mkdir(exist_ok=True)
    sheet.save(args.out, optimize=True)
    print(f"{len(names)} icons, {args.out.stat().st_size // 1024} kB")


if __name__ == "__main__":
    main()
