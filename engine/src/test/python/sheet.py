#!/usr/bin/env python3
"""A picture of icons in many styles, on a light and on a dark home screen.

First let the engine draw them, then make the picture:
    ./gradlew :engine:sheet -Psheet=FOLDER,LINES.tsv,STYLES.txt,NAME,NAME
    .venv/bin/python engine/src/test/python/sheet.py LINES.tsv out.png
FOLDER has the icons in drawable/ and color/. STYLES.txt has lines with: label, tab, "light" or "dark" (home screen), tab,
style as JSON
"""
import argparse
import io
import subprocess
import sys
from pathlib import Path

import resvg_py
from PIL import Image, ImageDraw, ImageFont

WALLPAPER = {"light": ((236, 238, 243), (212, 220, 232)), "dark": ((34, 37, 46), (12, 13, 17))}
TEXT = {"light": (40, 42, 48), "dark": (222, 224, 230)}


def wallpaper(kind: str, size: tuple[int, int]) -> Image.Image:
    top, bottom = WALLPAPER[kind]
    column = Image.new("RGB", (1, 256))
    column.putdata([tuple(round(a + (b - a) * i / 255) for a, b in zip(top, bottom)) for i in range(256)])
    return column.resize(size)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("lines", type=Path, help="what the engine wrote")
    parser.add_argument("out", type=Path, help="picture to write")
    parser.add_argument("--size", type=int, default=112, help="px of an icon (default 112)")
    parser.add_argument("--columns", type=int, default=1, help="styles beside each other (default 1)")
    args = parser.parse_args()
    rows: dict[tuple[str, str], list[str]] = {}
    for line in args.lines.read_text().splitlines():
        label, kind, _, svg = line.split("\t", 3)
        rows.setdefault((label, kind), []).append(svg)
    cell, gap, name = round(args.size * 1.16), 14, 26
    width = cell * max(map(len, rows.values())) + 2 * gap
    height = cell + name + gap
    down = -(-len(rows) // args.columns)
    sheet = Image.new("RGB", (width * args.columns, height * down))
    font = ImageFont.truetype(subprocess.run(["fc-match", "-f", "%{file}", "sans"], capture_output=True, text=True, check=True).stdout, 17)
    for i, ((label, kind), svgs) in enumerate(rows.items()):
        row = wallpaper(kind, (width, height))
        ImageDraw.Draw(row).text((gap, 6), label, TEXT[kind], font)
        for k, svg in enumerate(svgs):
            data = bytes(resvg_py.svg_to_bytes(svg_string=svg, width=args.size, height=args.size, skip_system_fonts=True))
            icon = Image.open(io.BytesIO(data)).convert("RGBA")
            row.paste(icon, (gap + k * cell + (cell - args.size) // 2, name + (cell - args.size) // 2), icon)
        sheet.paste(row, (width * (i // down), height * (i % down)))
    sheet.save(args.out)
    print(f"{args.out}: {len(rows)} styles, {sheet.size[0]} x {sheet.size[1]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
