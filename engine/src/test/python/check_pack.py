#!/usr/bin/env python3
"""Checks a pack that the engine wrote with Google's tools, and draws its icons from what these tools read in it.

    ./gradlew :engine:pack "-Ppack=FOLDER;OUT.apk;STYLE"
    .venv/bin/python engine/src/test/python/check_pack.py OUT.apk [--expected LINES.tsv] [--sheet OUT.png]
LINES.tsv is what :engine:sheet writes for the same style. The icons of the APK then have to look like the ones in it.
"""
import argparse
import io
import os
import re
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np
import resvg_py
from PIL import Image

SDK = Path(os.environ.get("ANDROID_HOME", Path.home() / ".local/share/android/sdk"))
UNITS = {"translateX": 0, "translateY": 0, "scaleX": 1, "scaleY": 1, "rotation": 0, "pivotX": 0, "pivotY": 0}


class Node:
    def __init__(self, tag: str):
        self.tag, self.values, self.children = tag, {}, []


def trees(text: str) -> list[Node]:
    """The output of "aapt2 dump xmltree" as trees, one for each file."""
    root = Node("")
    stack = [(-1, root)]
    for line in text.splitlines():
        depth = len(line) - len(line.lstrip())
        line = line.strip()
        if line.startswith("E: "):
            while stack[-1][0] >= depth:
                stack.pop()
            node = Node(line[3:].split(" (line=")[0])
            stack[-1][1].children.append(node)
            stack.append((depth, node))
        elif line.startswith("A: "):
            name, value = re.match(r"(?:\S*[:/])?(\w+)(?:\(0x\w+\))?=(.*)", line[3:]).groups()
            raw = re.search(r'\(Raw: "(.*)"\)$', value)
            stack[-1][1].values[name] = raw.group(1) if raw else value
    return root.children


class Pack:
    def __init__(self, apk: Path, tools: Path):
        self.apk, self.tools = apk, tools
        self.colours, self.icons = {}, {}
        self.read_table()
        self.trees = {}
        self.load(file for values in self.colours.values() for file in values.values() if file.startswith("res/"))

    def aapt2(self, *args: str) -> str:
        return subprocess.run([self.tools / "aapt2", "dump", *args, self.apk], capture_output=True, text=True, check=True).stdout

    def read_table(self) -> None:
        number = name = None
        for line in self.aapt2("resources").splitlines():
            line = line.strip()
            if found := re.match(r"resource (0x\w+) (\S+)", line):
                number, name = found.groups()
            elif found := re.match(r"\((.*?)\) (?:\(file\) (\S+)|(\S+))", line):
                config, file, value = found.groups()
                if name.startswith("drawable/"):
                    self.icons.setdefault(name[9:], {})[config] = file
                elif name.startswith("color"):
                    self.colours.setdefault(number, {})[config] = file or value

    def load(self, files) -> None:
        """Reads files of the APK, many at once: starting aapt2 takes longer than reading."""
        files = list(dict.fromkeys(files))
        for i in range(0, len(files), 400):
            part = files[i:i + 400]
            args = [word for file in part for word in ("--file", file)]
            self.trees |= zip(part, trees(self.aapt2("xmltree", *args)), strict=True)

    def svg(self, file: str, night: bool) -> str:
        defs, count = [], [0]

        def colour(text: str) -> tuple[str, float]:
            if text.startswith("@0x01"):
                return f"#{int(text[1:], 16) * 40503 & 0xFFFFFF:06x}", 1     # a colour of the system, see TEST_SYSTEM in Sheet.kt
            return "#" + text[-6:], int(text[1:3], 16) / 255

        def fill(text: str) -> tuple[str, float]:
            if not text.startswith("@0x7f"):
                return colour(text)
            values = self.colours[text[1:]]
            value = values.get("night", values[""]) if night else values[""]
            if not value.startswith("res/"):
                return colour(value)
            g = self.trees[value]
            v = g.values
            stops = "".join('<stop offset="{}" stop-color="{}" stop-opacity="{}"/>'.format(i.values["offset"], *colour(i.values["color"]))
                            for i in g.children)
            count[0] += 1
            name = f"g{count[0]}"
            units = f'id="{name}" gradientUnits="userSpaceOnUse"'
            if v["type"] == "0":
                defs.append(f'<linearGradient {units} x1="{v["startX"]}" y1="{v["startY"]}" x2="{v["endX"]}" y2="{v["endY"]}">{stops}</linearGradient>')
            elif v["type"] == "1":
                defs.append(f'<radialGradient {units} cx="{v["centerX"]}" cy="{v["centerY"]}" r="{v["gradientRadius"]}">{stops}</radialGradient>')
            else:
                raise ValueError(f"{value}: SVG has no gradients that go round")
            return f"url(#{name})", 1

        def draw(node: Node) -> str:
            v = node.values
            if node.tag == "path":
                paint, alpha = fill(v["fillColor"])
                rule = ' fill-rule="evenodd"' if v.get("fillType") == "1" else ""
                return f'<path d="{v["pathData"]}" fill="{paint}" fill-opacity="{alpha}"{rule}/>'
            if node.tag == "group":
                x, y, sx, sy, turn, px, py = (float(v.get(k, d)) for k, d in UNITS.items())
                inner = "".join(map(draw, (c for c in node.children if c.tag != "clip-path")))
                for clip in (c for c in node.children if c.tag == "clip-path"):
                    count[0] += 1
                    defs.append(f'<clipPath id="c{count[0]}"><path d="{clip.values["pathData"]}"/></clipPath>')
                    inner = f'<g clip-path="url(#c{count[0]})">{inner}</g>'
                return f'<g transform="translate({x + px} {y + py}) rotate({turn}) scale({sx} {sy}) translate({-px} {-py})">{inner}</g>'
            raise ValueError(f"{file}: unknown tag {node.tag}")

        root = self.trees[file]
        if root.tag == "adaptive-icon":
            # As a start screen with round icons shows it: 72 of the 108 dp
            vectors = [part.children[0] for part in root.children if part.tag != "monochrome"]
            box = "441 441 1764 1764"
        else:
            vectors = [root]
            box = f'0 0 {root.values["viewportWidth"]} {root.values["viewportHeight"]}'
        body = "".join(draw(child) for vector in vectors for child in vector.children)
        return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{box}"><defs>{"".join(defs)}</defs>{body}</svg>'


def picture(svg: str, size: int) -> Image.Image:
    return Image.open(io.BytesIO(bytes(resvg_py.svg_to_bytes(svg_string=svg, width=size, height=size, skip_system_fonts=True)))).convert("RGBA")


def tools_accept(apk: Path, tools: Path) -> None:
    """Raises an error if one of the tools finds something wrong."""
    badging = subprocess.run([tools / "aapt2", "dump", "badging", apk], capture_output=True, text=True, check=True).stdout
    print(badging.splitlines()[0])
    done = subprocess.run([tools / "apksigner", "verify", "--verbose", "--min-sdk-version", "24", apk], capture_output=True, text=True, check=True)
    warnings = [line for line in (done.stdout + done.stderr).splitlines() if line.startswith("WARNING") and "java" not in line.lower() and "native" not in line]
    print("apksigner:", ", ".join(re.findall(r"using (\S+) scheme.*: true", done.stdout)), *warnings)
    subprocess.run([tools / "zipalign", "-c", "4", apk], check=True)
    print("zipalign: fine")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--expected", type=Path, help="lines of :engine:sheet with the same style")
    parser.add_argument("--sheet", type=Path, help="picture of the icons to write")
    parser.add_argument("--icons", type=int, default=150, help="how many icons to draw (default 150)")
    parser.add_argument("--tools", type=Path, help="folder with aapt2 (default: the newest build-tools)")
    args = parser.parse_args()
    tools = args.tools or max((SDK / "build-tools").iterdir())
    tools_accept(args.apk, tools)
    pack = Pack(args.apk, tools)
    expected = {}
    for line in args.expected.read_text().splitlines() if args.expected else ():
        _, kind, name, svg = line.split("\t", 3)
        expected[name, kind == "dark"] = svg
    names = sorted({name for name, _ in expected} or pack.icons)[:args.icons]
    missing = [name for name in names if name not in pack.icons]
    if missing:
        print(f"{len(missing)} icons are not in the pack, for example {missing[0]}", file=sys.stderr)
        return 1
    pack.load(file for name in names for file in pack.icons[name].values())
    looks = sorted({night for _, night in expected}) or [False]

    def one(job: tuple[str, bool]) -> tuple[Image.Image, float]:
        name, night = job
        files = pack.icons[name]
        got = picture(pack.svg(files.get("night", files[""]) if night else files[""], night), 208)
        if job not in expected:
            return got, 0
        wanted = picture(expected[job], 208)
        a, b = (np.asarray(i.convert("RGBa"), np.float32) for i in (got, wanted))
        return got, float(np.abs(a - b).mean())

    jobs = [(name, night) for night in looks for name in names]
    with ThreadPoolExecutor() as pool:
        results = list(pool.map(one, jobs))
    if expected:
        worst = max(range(len(jobs)), key=lambda i: results[i][1])
        print(f"{len(jobs)} icons compared, mean difference {np.mean([r[1] for r in results]):.3f} of 255, "
              f"the worst is {jobs[worst][0]} with {results[worst][1]:.3f}")
    if args.sheet:
        columns, cell = 20, 100
        sheet = Image.new("RGB", (columns * cell, -(-len(jobs) // columns) * cell), (120, 126, 138))
        for i, (icon, _) in enumerate(results):
            icon = icon.resize((88, 88), Image.Resampling.LANCZOS)
            sheet.paste(icon, (i % columns * cell + 6, i // columns * cell + 6), icon)
        sheet.save(args.sheet)
        print(args.sheet)
    return 0


if __name__ == "__main__":
    sys.exit(main())
