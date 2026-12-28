#!/usr/bin/env python3
"""Take the launcher icon of each copied app apart: foreground, background, one-colour layer, old picture.

Reads the APKs in ref/phone/apk with aapt2 and draws their drawables (vector, bitmap, inset, layer list, shape)
to ref/phone/icons/ID/*.png.
"""
import argparse
import concurrent.futures as cf
import io
import json
import math
import os
import re
import struct
import subprocess
import sys
import zipfile
from pathlib import Path
from xml.sax.saxutils import quoteattr

import numpy as np
import resvg_py
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
DENSITY = {"ldpi": 120, "mdpi": 160, "tvdpi": 213, "hdpi": 240, "xhdpi": 320, "xxhdpi": 480, "xxxhdpi": 640}
ANDROID = "http://schemas.android.com/apk/res/android:"


def aapt2() -> str:
    sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / ".local/share/android/sdk"))
    tools = sorted(sdk.glob("build-tools/*/aapt2"))
    if not tools:
        raise FileNotFoundError(f"no aapt2 below {sdk}/build-tools")
    return str(tools[-1])


AAPT2 = aapt2()


def dump(*args: str) -> str:
    return subprocess.run([AAPT2, "dump", *args], capture_output=True, text=True, errors="replace", check=False).stdout


class Node:
    def __init__(self, name: str):
        self.name = name
        self.attrs: dict[str, str] = {}
        self.children: list["Node"] = []

    def get(self, name: str, default: str | None = None) -> str | None:
        return self.attrs.get(name, default)


def parse_tree(text: str) -> Node | None:
    """The indented text of `aapt2 dump xmltree` as nodes."""
    stack: list[tuple[int, Node]] = []
    root = None
    for line in text.splitlines():
        m = re.match(r"( *)E: ([\w.:$-]+)", line)
        if m:
            depth, node = len(m[1]), Node(m[2].split(":")[-1])
            while stack and stack[-1][0] >= depth:
                stack.pop()
            if stack:
                stack[-1][1].children.append(node)
            elif root is None:
                root = node
            stack.append((depth, node))
            continue
        m = re.match(r" *A: (?:.*?:)?([\w]+)(?:\(0x[0-9a-f]+\))?=(.*)$", line)
        if m and stack:
            value = m[2]
            raw = re.match(r'"(.*?)"(?: \(Raw: .*)?$', value, re.S)
            stack[-1][1].attrs[m[1]] = raw[1] if raw else value.split(" (Raw:")[0]
    return root


def binary_tree(data: bytes) -> Node | None:
    """A compiled XML file, for the few that aapt2 gives up on. Values are written the way aapt2 prints them."""
    u16 = lambda at: struct.unpack_from("<H", data, at)[0]  # noqa: E731
    u32 = lambda at: struct.unpack_from("<I", data, at)[0]  # noqa: E731
    strings: list[str] = []
    stack: list[Node] = []
    root = None
    at = u16(2)
    while at + 8 <= len(data):
        kind, head, size = u16(at), u16(at + 2), u32(at + 4)
        if size < 8:
            break
        if kind == 0x0001:
            count, flags, start = u32(at + 8), u32(at + 16), u32(at + 20)
            for i in range(count):
                s = at + start + u32(at + head + 4 * i)
                if flags & 0x100:
                    s += 2 if data[s] & 0x80 else 1
                    n = data[s]
                    s += 1
                    if n & 0x80:
                        n = (n & 0x7F) << 8 | data[s]
                        s += 1
                    strings.append(data[s:s + n].decode("utf-8", "replace"))
                else:
                    n = u16(s)
                    s += 2
                    if n & 0x8000:
                        n = (n & 0x7FFF) << 16 | u16(s)
                        s += 2
                    strings.append(data[s:s + 2 * n].decode("utf-16-le", "replace"))
        elif kind == 0x0102:
            body = at + head
            node = Node(strings[u32(body + 4)])
            first, step, count = u16(body + 8), u16(body + 10), u16(body + 12)
            for i in range(count):
                a = body + first + i * step
                name, raw, what, value = strings[u32(a + 4)], u32(a + 8), data[a + 15], u32(a + 16)
                if what == 0x03 or (raw != 0xFFFFFFFF and what == 0x00):
                    text = strings[value if what == 0x03 else raw]
                elif what in (0x01, 0x07):
                    text = f"@0x{value:08x}"
                elif what == 0x02:
                    text = f"?0x{value:08x}"
                elif what == 0x04:
                    text = f"{struct.unpack('<f', struct.pack('<I', value))[0]:f}"
                elif what in (0x05, 0x06):
                    mantissa = struct.unpack("<i", struct.pack("<I", value & 0xFFFFFF00))[0]
                    amount = mantissa * (1 / 256, 1 / 32768, 1 / 8388608, 1 / 2147483648)[value >> 4 & 3]
                    unit = ("px", "dp", "sp", "pt", "in", "mm")[value & 15] if what == 0x05 and value & 15 < 6 else "%"
                    text = f"{amount:f}{unit}"
                elif 0x1C <= what <= 0x1F:
                    text = f"#{value:08x}"
                elif what == 0x12:
                    text = "true" if value else "false"
                else:
                    text = str(value)
                node.attrs[name] = text
            if stack:
                stack[-1].children.append(node)
            elif root is None:
                root = node
            stack.append(node)
        elif kind == 0x0103 and stack:
            stack.pop()
        at += size
    return root


class App:
    """Resources of one app, with the pictures of its density split."""

    frameworks: dict[str, "App"] = {}

    def __init__(self, files: list[Path]):
        self.files = files
        self.zips = [zipfile.ZipFile(f) for f in files]
        self.values: dict[str, list[tuple[str, str, int]]] = {}
        self.names: dict[str, str] = {}
        for index, file in enumerate(files):
            current = None
            for line in dump("resources", str(file)).splitlines():
                m = re.match(r"\s+resource (0x[0-9a-f]{8}) (\S+)", line)
                if m:
                    current = m[1]
                    self.names.setdefault(m[2], current)
                    continue
                m = re.match(r"\s+\(([^)]*)\) (.*)$", line)
                if m and current:
                    self.values.setdefault(current, []).append((m[1], m[2], index))

    def tree(self, path: str, index: int) -> Node | None:
        node = parse_tree(dump("xmltree", "--file", path, str(self.files[index])))
        if node is None or not (node.children or node.attrs):
            try:
                node = binary_tree(self.zips[index].read(path))
            except (KeyError, IndexError, struct.error):
                return node
        return node

    def manifest(self) -> Node:
        return parse_tree(dump("xmltree", "--file", "AndroidManifest.xml", str(self.files[0]))) or Node("manifest")

    def framework(self) -> "App | None":
        file = ROOT / "ref/phone/framework/framework-res.apk"
        if "android" not in App.frameworks and file.exists():
            App.frameworks["android"] = App([file])
        return App.frameworks.get("android")

    def candidates(self, reference: str) -> list[tuple[str, str, "App", int]]:
        """What a reference stands for: (configuration, value, app, apk), the best first."""
        key = reference.lstrip("@+")
        if not key.startswith("0x"):
            key = key.split(":")[-1]
            key = self.names.get(key, "")
        if key.startswith("0x01"):
            other = self.framework()
            found = [(c, v, other, i) for c, v, i in other.values.get(key, [])] if other else []
        else:
            found = [(c, v, self, i) for c, v, i in self.values.get(key, [])]

        def rank(item):
            config = item[0]
            density = next((DENSITY[d] for d in sorted(DENSITY, key=len, reverse=True) if d in config.split("-")), 0)
            version = re.search(r"v(\d+)", config)
            level = int(version[1]) if version else 0
            any_density = "anydpi" in config or "nodpi" in config
            return ("night" not in config, not re.search(r"ldrtl|watch|car|television|land", config),
                    any_density, level if any_density else 0, density, level)

        return sorted(found, key=rank, reverse=True)


def colour(app: App, value: str | None, depth: int = 0) -> tuple[int, int, int, int] | None:
    """#aarrggbb or a reference to one, as r, g, b, a. A gradient or an unknown gives None."""
    if value is None or depth > 8:
        return None
    value = value.strip()
    if value.startswith("#"):
        h = value[1:]
        if len(h) in (3, 4):
            h = "".join(c * 2 for c in h)
        if len(h) == 6:
            h = "ff" + h
        return int(h[2:4], 16), int(h[4:6], 16), int(h[6:8], 16), int(h[:2], 16)
    if value.startswith("@"):
        for _, found, other, index in app.candidates(value):
            if found.startswith("(file)"):
                node = other.tree(found.split()[1], index)
                if node and node.name == "selector":
                    items = [c for c in node.children if c.name == "item"]
                    plain = [c for c in items if not any(k.startswith("state_") for k in c.attrs)]
                    for item in plain or items:
                        got = colour(other, item.get("color"), depth + 1)
                        if got:
                            alpha = number(item.get("alpha"), 1.0)
                            return got[0], got[1], got[2], int(got[3] * min(max(alpha, 0), 1))
                return None
            got = colour(other, found, depth + 1)
            if got:
                return got
    return None


def number(value: str | None, default: float = 0.0) -> float:
    m = re.match(r"-?[\d.]+(?:e-?\d+)?", value or "")
    return float(m[0]) if m else default


def length(app: App, value: str | None, whole: float, default: float = 0.0) -> float:
    """dp, or a share of the whole. aapt2 prints 25 % as 0.25%."""
    if value is None:
        return default
    if value.startswith("@"):
        found = app.candidates(value)
        return length(found[0][2], found[0][1], whole, default) if found else default
    if "%" in value:
        share = number(value)
        return share * whole if abs(share) <= 1 else share / 100 * whole
    return number(value, default)


def rgb(c: tuple[int, int, int, int]) -> str:
    return f"rgb({c[0]},{c[1]},{c[2]})"


class Svg:
    """A vector drawable as SVG."""

    def __init__(self, app: App, node: Node):
        self.app = app
        self.defs: list[str] = []
        self.width = number(node.get("viewportWidth"), 24) or 24
        self.height = number(node.get("viewportHeight"), 24) or 24
        self.dp = (length(app, node.get("width"), 0, 24) or 24, length(app, node.get("height"), 0, 24) or 24)
        tint = colour(app, node.get("tint"))
        self.tint = tint if node.get("tintMode") in (None, "5", "src_in") else None
        body = self.group(node)
        self.text = (
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {self.width} {self.height}" '
            f'preserveAspectRatio="none" opacity="{number(node.get("alpha"), 1)}"><defs>{"".join(self.defs)}</defs>{body}</svg>'
        )

    def paint(self, value: str | None) -> tuple[str, float] | None:
        if value is None:
            return None
        if self.tint:
            base = colour(self.app, value)
            return rgb(self.tint), self.tint[3] / 255 * ((base[3] / 255) if base else 1)
        plain = colour(self.app, value)
        if plain:
            return rgb(plain), plain[3] / 255
        if value.startswith("@"):
            for _, found, other, index in self.app.candidates(value):
                if found.startswith("(file)"):
                    node = other.tree(found.split()[1], index)
                    if node and node.name == "gradient":
                        return self.gradient(other, node), 1.0
        # A colour of the theme, not known here
        return "rgb(0,0,0)", 1.0

    def gradient(self, app: App, node: Node) -> str:
        key = f"g{len(self.defs)}"
        stops = []
        for item in node.children:
            c = colour(app, item.get("color")) or (0, 0, 0, 255)
            stops.append((number(item.get("offset")), c))
        if not stops:
            start, centre, end = (colour(app, node.get(k)) for k in ("startColor", "centerColor", "endColor"))
            stops = [(0.0, start or (0, 0, 0, 0))]
            if centre:
                stops.append((0.5, centre))
            stops.append((1.0, end or (0, 0, 0, 0)))
        inner = "".join(
            f'<stop offset="{o}" stop-color="{rgb(c)}" stop-opacity="{c[3] / 255:.4f}"/>' for o, c in stops
        )
        spread = {"1": "repeat", "2": "reflect"}.get(node.get("tileMode") or "", "pad")
        kind = (node.get("type") or "0").strip()
        n = lambda k: number(node.get(k))  # noqa: E731
        if kind in ("1", "radial"):
            self.defs.append(
                f'<radialGradient id="{key}" gradientUnits="userSpaceOnUse" cx="{n("centerX")}" cy="{n("centerY")}" '
                f'r="{n("gradientRadius") or 1}" spreadMethod="{spread}">{inner}</radialGradient>'
            )
        else:
            x1, y1, x2, y2 = n("startX"), n("startY"), n("endX"), n("endY")
            if kind in ("2", "sweep"):
                x1, y1, x2, y2 = 0, 0, self.width, 0
            self.defs.append(
                f'<linearGradient id="{key}" gradientUnits="userSpaceOnUse" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" '
                f'spreadMethod="{spread}">{inner}</linearGradient>'
            )
        return f"url(#{key})"

    def path_data(self, node: Node) -> str:
        data = node.get("pathData") or ""
        if data.startswith("@"):
            found = self.app.candidates(data)
            data = found[0][1].strip('"') if found else ""
        return data

    def group(self, node: Node) -> str:
        out, closing = [], 0
        for child in node.children:
            if child.name == "clip-path":
                key = f"c{len(self.defs)}"
                self.defs.append(f'<clipPath id="{key}"><path d={quoteattr(self.path_data(child))}/></clipPath>')
                out.append(f'<g clip-path="url(#{key})">')
                closing += 1
            elif child.name == "group":
                px, py = number(child.get("pivotX")), number(child.get("pivotY"))
                sx, sy = number(child.get("scaleX"), 1), number(child.get("scaleY"), 1)
                tx, ty = number(child.get("translateX")), number(child.get("translateY"))
                turn = number(child.get("rotation"))
                out.append(
                    f'<g transform="translate({tx + px} {ty + py}) rotate({turn}) scale({sx} {sy}) '
                    f'translate({-px} {-py})">{self.group(child)}</g>'
                )
            elif child.name == "path":
                out.append(self.path(child))
        return "".join(out) + "</g>" * closing

    def path(self, node: Node) -> str:
        data = self.path_data(node)
        if not data:
            return ""
        fill = self.paint(node.get("fillColor"))
        stroke = self.paint(node.get("strokeColor"))
        attrs = [f"d={quoteattr(data)}"]
        if fill:
            attrs.append(f'fill="{fill[0]}" fill-opacity="{fill[1] * number(node.get("fillAlpha"), 1):.4f}"')
            if node.get("fillType") in ("1", "evenOdd"):
                attrs.append('fill-rule="evenodd"')
        else:
            attrs.append('fill="none"')
        width = number(node.get("strokeWidth"))
        if stroke and width:
            cap = {"1": "round", "2": "square"}.get(node.get("strokeLineCap") or "", "butt")
            join = {"1": "round", "2": "bevel"}.get(node.get("strokeLineJoin") or "", "miter")
            attrs.append(
                f'stroke="{stroke[0]}" stroke-opacity="{stroke[1] * number(node.get("strokeAlpha"), 1):.4f}" '
                f'stroke-width="{width}" stroke-linecap="{cap}" stroke-linejoin="{join}" '
                f'stroke-miterlimit="{number(node.get("strokeMiterLimit"), 4)}"'
            )
        return f"<path {' '.join(attrs)}/>"


def raster(svg: str, w: int, h: int) -> Image.Image:
    data = bytes(resvg_py.svg_to_bytes(svg_string=svg, width=max(w, 1), height=max(h, 1)))
    picture = Image.open(io.BytesIO(data)).convert("RGBA")
    return picture if picture.size == (w, h) else picture.resize((max(w, 1), max(h, 1)))


class Renderer:
    def __init__(self, app: App):
        self.app = app

    def value(self, app: App, value: str | None, w: int, h: int, scale: float, depth: int = 0) -> Image.Image | None:
        """A colour or a reference, filling w x h px. scale: px per dp."""
        if value is None or depth > 12 or w < 1 or h < 1:
            return None
        if value.startswith("#"):
            return Image.new("RGBA", (w, h), colour(app, value))
        for config, found, other, index in app.candidates(value):
            if found.startswith("#"):
                return Image.new("RGBA", (w, h), colour(other, found))
            if found.startswith("@"):
                return self.value(other, found, w, h, scale, depth + 1)
            if found.startswith("(file)"):
                path = found.split()[1]
                if path.endswith(".xml"):
                    node = other.tree(path, index)
                    got = self.node(other, node, w, h, scale, depth + 1) if node else None
                else:
                    got = self.bitmap(other, path, index)
                    got = got.resize((w, h), Image.Resampling.LANCZOS) if got else None
                if got:
                    return got
        return None

    def bitmap(self, app: App, path: str, index: int) -> Image.Image | None:
        for z in [app.zips[index], *app.zips]:
            try:
                picture = Image.open(io.BytesIO(z.read(path))).convert("RGBA")
            except KeyError:
                continue
            return picture.crop((1, 1, picture.width - 1, picture.height - 1)) if path.endswith(".9.png") else picture
        return None

    def content(self, app: App, node: Node, w: int, h: int, scale: float, depth: int) -> Image.Image | None:
        """What an <item>, <inset>, <foreground> ... holds: an attribute or a nested drawable."""
        if node.get("drawable"):
            return self.value(app, node.get("drawable"), w, h, scale, depth + 1)
        for child in node.children:
            got = self.node(app, child, w, h, scale, depth + 1)
            if got:
                return got
        return None

    def node(self, app: App, node: Node, w: int, h: int, scale: float, depth: int = 0) -> Image.Image | None:
        if w < 1 or h < 1 or depth > 14:
            return None
        blank = lambda: Image.new("RGBA", (w, h), (0, 0, 0, 0))  # noqa: E731
        name = node.name
        if name == "vector":
            return raster(Svg(app, node).text, w, h)
        if name in ("animated-vector", "rotate", "animated-rotate", "clip", "maskable-icon"):
            got = self.content(app, node, w, h, scale, depth)
            turn = number(node.get("fromDegrees")) if name == "rotate" else 0
            return got.rotate(-turn, Image.Resampling.BICUBIC) if got and turn else got
        if name == "color":
            c = colour(app, node.get("color"))
            return Image.new("RGBA", (w, h), c) if c else None
        if name in ("inset", "scale"):
            if name == "scale":
                fx, fy = (number((node.get(k) or "100").rstrip("%"), 1) for k in ("scaleWidth", "scaleHeight"))
                fx, fy = (f / 100 if f > 1 else f for f in (fx, fy))
                left = right = w * (1 - fx) / 2 if fx else 0
                top = bottom = h * (1 - fy) / 2 if fy else 0
            else:
                every = node.get("inset")
                left, right = (length(app, node.get(k) or every, w / scale) * scale for k in ("insetLeft", "insetRight"))
                top, bottom = (length(app, node.get(k) or every, h / scale) * scale for k in ("insetTop", "insetBottom"))
            got = self.content(app, node, round(w - left - right), round(h - top - bottom), scale, depth)
            out = blank()
            if got:
                out.alpha_composite(got, (max(round(left), 0), max(round(top), 0))) if left >= 0 and top >= 0 else out.paste(
                    got, (round(left), round(top)), got)
            return out if got else None
        if name == "bitmap":
            return self.placed_bitmap(app, node, w, h, scale)
        if name in ("layer-list", "ripple", "transition"):
            out, any_layer = blank(), False
            for item in node.children:
                if item.name != "item":
                    continue
                l, t, r, b = (length(app, item.get(k), w / scale) * scale for k in ("left", "top", "right", "bottom"))
                iw, ih = w - l - r, h - t - b
                gravity = item.get("gravity")
                if item.get("width") or item.get("height"):
                    nw = length(app, item.get("width"), w / scale) * scale or iw
                    nh = length(app, item.get("height"), h / scale) * scale or ih
                    g = int(gravity, 16) if gravity and gravity.startswith("0x") else 0x11
                    l += {1: (iw - nw) / 2, 5: iw - nw}.get(g & 7, 0)
                    t += {1: (ih - nh) / 2, 5: ih - nh}.get(g >> 4 & 7, 0)
                    iw, ih = nw, nh
                got = self.content(app, item, round(iw), round(ih), scale, depth)
                if got:
                    layer = blank()
                    layer.paste(got, (round(l), round(t)), got)
                    out.alpha_composite(layer)
                    any_layer = True
            return out if any_layer else None
        if name in ("selector", "animated-selector", "level-list", "animation-list"):
            items = [c for c in node.children if c.name == "item"]
            plain = [c for c in items if not any(k.startswith("state_") for k in c.attrs)]
            for item in plain or items:
                got = self.content(app, item, w, h, scale, depth)
                if got:
                    return got
            return None
        if name == "adaptive-icon":
            out = blank()
            for part in ("background", "foreground"):
                got = next((self.content(app, c, w, h, scale, depth) for c in node.children if c.name == part), None)
                if got:
                    out.alpha_composite(got)
            return out
        if name == "shape":
            return raster(self.shape(app, node, w, h, scale), w, h)
        if name in ("drawable", "nine-patch") and (node.get("drawable") or node.get("src")):
            return self.value(app, node.get("drawable") or node.get("src"), w, h, scale, depth + 1)
        return None

    def placed_bitmap(self, app: App, node: Node, w: int, h: int, scale: float) -> Image.Image | None:
        for config, found, other, index in app.candidates(node.get("src") or ""):
            if not found.startswith("(file)"):
                continue
            path = found.split()[1]
            if path.endswith(".xml"):
                return self.value(app, node.get("src"), w, h, scale, 1)
            picture = self.bitmap(other, path, index)
            if not picture:
                continue
            tint = colour(app, node.get("tint"))
            if tint:
                flat = Image.new("RGBA", picture.size, tint[:3] + (0,))
                flat.putalpha(picture.getchannel("A"))
                picture = flat
            gravity = node.get("gravity")
            if gravity is None or gravity in ("0x77", "0x00000077", "119"):
                return picture.resize((w, h), Image.Resampling.LANCZOS)
            density = next((DENSITY[d] for d in config.split("-") if d in DENSITY), 160)
            nw, nh = (round(v / density * 160 * scale) for v in picture.size)
            picture = picture.resize((max(nw, 1), max(nh, 1)), Image.Resampling.LANCZOS)
            out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
            out.paste(picture, ((w - nw) // 2, (h - nh) // 2), picture)
            return out
        return None

    def shape(self, app: App, node: Node, w: int, h: int, scale: float) -> str:
        fill, defs, radius, stroke = "none", "", 0.0, ""
        for child in node.children:
            if child.name == "solid":
                c = colour(app, child.get("color"))
                if c:
                    fill = f"rgba({c[0]},{c[1]},{c[2]},{c[3] / 255:.4f})"
            elif child.name == "corners":
                radius = length(app, child.get("radius") or child.get("topLeftRadius"), 0) * scale
            elif child.name == "stroke":
                c = colour(app, child.get("color"))
                if c:
                    stroke = f' stroke="{rgb(c)}" stroke-opacity="{c[3] / 255}" stroke-width="{length(app, child.get("width"), 0) * scale}"'
            elif child.name == "gradient":
                colours = [colour(app, child.get(k)) for k in ("startColor", "centerColor", "endColor")]
                colours = [c for c in colours if c]
                if not colours:
                    continue
                stops = "".join(
                    f'<stop offset="{i / max(len(colours) - 1, 1)}" stop-color="{rgb(c)}" stop-opacity="{c[3] / 255}"/>'
                    for i, c in enumerate(colours)
                )
                if (child.get("type") or "0") in ("1", "radial"):
                    r = length(app, child.get("gradientRadius"), w / scale) * scale or w / 2
                    defs = f'<radialGradient id="s" gradientUnits="userSpaceOnUse" cx="{w / 2}" cy="{h / 2}" r="{r}">{stops}</radialGradient>'
                else:
                    a = math.radians(number(child.get("angle")))
                    dx, dy = math.cos(a) / 2, -math.sin(a) / 2
                    defs = (f'<linearGradient id="s" x1="{.5 - dx}" y1="{.5 - dy}" x2="{.5 + dx}" y2="{.5 + dy}">'
                            f'{stops}</linearGradient>')
                fill = "url(#s)"
        if (node.get("shape") or "0") in ("1", "oval"):
            body = f'<ellipse cx="{w / 2}" cy="{h / 2}" rx="{w / 2}" ry="{h / 2}" fill="{fill}"{stroke}/>'
        else:
            body = f'<rect width="{w}" height="{h}" rx="{radius}" fill="{fill}"{stroke}/>'
        return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}"><defs>{defs}</defs>{body}</svg>'


def icon_references(app: App) -> tuple[str | None, dict[str, str]]:
    """Icon of the app and of each start screen that has its own."""
    manifest = app.manifest()
    package = manifest.get("package") or ""
    application = next((c for c in manifest.children if c.name == "application"), Node("application"))
    own = {}
    for child in application.children:
        if child.name in ("activity", "activity-alias"):
            launcher = any(
                c.name == "intent-filter"
                and any(g.name == "category" and (g.get("name") or "").endswith("category.LAUNCHER") for g in c.children)
                for c in child.children
            )
            if launcher:
                name = child.get("name") or ""
                name = package + name if name.startswith(".") else name
                own[name] = child.get("icon") or application.get("icon")
    return application.get("icon") or application.get("roundIcon"), own


def split_layers(app: App, reference: str | None, out: Path, size: int, path: str | None = None) -> dict:
    """Draw all layers of an icon reference. Returns what was found."""
    out.mkdir(parents=True, exist_ok=True)
    info: dict = {"layers": []}
    draw = Renderer(app)
    if not reference:
        return info
    choices = app.candidates(reference)
    if path and choices and choices[0][1].startswith("@"):
        # In apps with scrambled names a name does not say which resource is meant, aapt2 knows the file
        choices.insert(0, ("", f"(file) {path} type=XML", app, 0))
    for config, found, other, index in choices:
        hops = 0
        while found.startswith("@") and hops < 6:
            follow = other.candidates(found)
            if not follow:
                break
            config, found, other, index = follow[0]
            hops += 1
        if found.startswith("(file)") and found.split()[1].endswith(".xml"):
            node = other.tree(found.split()[1], index)
            if node and node.name == "adaptive-icon" and "fg" not in info["layers"]:
                for part, name in (("background", "bg"), ("foreground", "fg"), ("monochrome", "mono")):
                    for child in node.children:
                        if child.name == part:
                            got = draw.content(other, child, size, size, size / 108, 0)
                            if got:
                                got.save(out / f"{name}.png")
                                info["layers"].append(name)
            elif node and "full" not in info["layers"] and node.name != "adaptive-icon":
                got = draw.node(other, node, size, size, size / 48)
                if got:
                    got.save(out / "full.png")
                    info["layers"].append("full")
        elif found.startswith("(file)") and "legacy" not in info["layers"]:
            got = draw.bitmap(other, found.split()[1], index)
            if got:
                got.save(out / "legacy.png")
                info["layers"].append("legacy")
                info["legacy_px"] = got.width
    return info


def work(package: str, folder: Path, out: Path, size: int, starts: list[str]) -> tuple[str, dict]:
    files = sorted(folder.glob("*.apk"), key=lambda f: (f.name.startswith("split_"), f.name))
    app = App(files)
    default, own = icon_references(app)
    badge = re.search(r"^application: .*? icon='([^']+)'", dump("badging", str(files[0])), re.M)
    info = {"icon": split_layers(app, default, out / package, size, badge[1] if badge else None)}
    for start in starts:
        reference = own.get(start)
        if reference and reference != default:
            info.setdefault("starts", {})[start] = split_layers(app, reference, out / package / start.split(".")[-1], size)
    others = [n for n in own if n not in starts]
    if others:
        info["other_starts"] = others
    return package, info


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, default=ROOT / "ref/phone/apk", help="folder with one folder per app")
    parser.add_argument("--out", type=Path, default=ROOT / "ref/phone/icons", help="where the layers go")
    parser.add_argument("--size", type=int, default=864, help="px of a layer of 108 dp (default: 864)")
    parser.add_argument("--only", nargs="*", help="only these app ids")
    args = parser.parse_args()
    starts: dict[str, list[str]] = {}
    for entry in json.loads((args.apk.parent / "launcher.json").read_text()):
        package, activity = entry.split("/", 1)
        starts.setdefault(package, []).append(activity)
    result_file = args.out / "layers.json"
    result = json.loads(result_file.read_text()) if args.only and result_file.exists() else {}
    packages = [p for p in starts if not args.only or p in args.only]
    failed = 0
    with cf.ProcessPoolExecutor(6) as pool:
        jobs = {pool.submit(work, p, args.apk / p, args.out, args.size, starts[p]): p for p in packages}
        for job in cf.as_completed(jobs):
            try:
                package, info = job.result()
                result[package] = info
            except (OSError, ValueError, KeyError, zipfile.BadZipFile) as error:
                failed += 1
                print(f"{jobs[job]}: {type(error).__name__} {error}", file=sys.stderr)
    args.out.mkdir(parents=True, exist_ok=True)
    result_file.write_text(json.dumps(dict(sorted(result.items())), indent=1) + "\n")
    count = {k: sum(k in i["icon"]["layers"] for i in result.values()) for k in ("fg", "mono", "bg", "full", "legacy")}
    print(f"{len(result)} apps, {failed} failed, layers: {count}")
    print("nothing found:", [p for p, i in result.items() if not i["icon"]["layers"]])
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
