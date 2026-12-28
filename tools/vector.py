#!/usr/bin/env python3
"""A logo mask and a colour field as an Android vector drawable: ground, light, long shadow, logo."""
import re
import subprocess

import cv2
import numpy as np

import gradients
import render

UNITS = gradients.UNITS
K = UNITS / render.UNIT                 # units per point of the 208 canvas
FINE = 2048                             # px the logo is traced at
COARSE = 1024                           # px the shadow is traced at
LONGEST = 30000                         # characters a string of a compiled file may have (32767), with room
_MIDDLE, _R = UNITS // 2, round(render.RADIUS * K)
CIRCLE = f"M{_MIDDLE},{_MIDDLE - _R}a{_R},{_R} 0 1 0 1,0z"
_token = re.compile(r"[Mmclz]|-?\d+")


def _potrace(bits: np.ndarray, speck: int, corner: float, tolerance: float) -> str:
    h, w = bits.shape
    data = b"P4\n%d %d\n" % (w, h) + np.packbits(bits, axis=1).tobytes()
    done = subprocess.run(["potrace", "-b", "svg", "--flat", "-t", str(speck), "-a", str(corner), "-O", str(tolerance),
                           "-u", "10", "-o", "-", "-"], input=data, capture_output=True, check=True)
    found = re.search(rb'<path d="([^"]*)"', done.stdout)
    return found.group(1).decode() if found else ""


def _numbers(values) -> str:
    out = ""
    for v in values:
        out += str(v) if v < 0 or not out else " " + str(v)
    return out


def trace(bits: np.ndarray, speck: int = 12, corner: float = 1.0, tolerance: float = 0.3) -> list[str]:
    """Path strings on the 2080 canvas, each one shorter than a compiled file allows."""
    text = _potrace(bits, speck, corner, tolerance)
    n = bits.shape[0]
    k = UNITS / (n * 10)
    parts, current = [], []
    x = y = sx = sy = 0             # potrace, exact
    px = py = 0                     # ours, rounded
    command, numbers = "", []
    last = ""

    def whole(ax, ay):
        return round(ax * k), round(UNITS - ay * k)

    tokens = _token.findall(text)
    i = 0
    while i < len(tokens):
        t = tokens[i]
        if t.isalpha():
            command = t
            i += 1
            if t == "z":
                current.append("z")
                x, y = sx, sy
                last = "z"
                if sum(map(len, current)) > LONGEST - 6000:
                    parts.append("".join(current))
                    current = []
            continue
        if command in "Mm":
            a, b = int(tokens[i]), int(tokens[i + 1])
            i += 2
            x, y = (a, b) if command == "M" else (x + a, y + b)
            sx, sy = x, y
            px, py = whole(x, y)
            current.append(f"M{px},{py}")
            command = "l"
            last = "M"
        elif command == "l":
            x, y = x + int(tokens[i]), y + int(tokens[i + 1])
            i += 2
            qx, qy = whole(x, y)
            if (qx, qy) != (px, py):
                piece = _numbers((qx - px, qy - py))
                current.append(("" if last == "l" and piece[0] == "-" else " " if last == "l" else "l") + piece)
                px, py, last = qx, qy, "l"
        else:
            v = [int(q) for q in tokens[i:i + 6]]
            i += 6
            points = [whole(x + v[0], y + v[1]), whole(x + v[2], y + v[3]), whole(x + v[4], y + v[5])]
            x, y = x + v[4], y + v[5]
            piece = _numbers([d for a, b in points for d in (a - px, b - py)])
            current.append(("" if last == "c" and piece[0] == "-" else " " if last == "c" else "c") + piece)
            (px, py), last = points[2], "c"
    if current:
        parts.append("".join(current))
    return parts


def inside_circle(n: int) -> np.ndarray:
    axis = np.arange(n) + 0.5 - n / 2
    # A touch wider than the circle, so that no line of the ground shows at the rim
    return np.hypot(axis[None], axis[:, None]) <= (render.RADIUS + 0.3) * n / render.UNIT


def logo_paths(mask: np.ndarray) -> list[str]:
    big = cv2.resize(mask.astype(np.float32), (FINE, FINE), interpolation=cv2.INTER_CUBIC)
    return trace((big > 0.5) & inside_circle(FINE), speck=20, corner=1.0, tolerance=0.4)


def shadow_paths(mask: np.ndarray) -> list[str]:
    n = COARSE
    if mask.shape[0] != n:
        mask = cv2.resize(mask.astype(np.float32), (n, n), interpolation=cv2.INTER_AREA)
    solid = render.long_shadow((mask > 0.5).astype(np.uint8))
    at = np.arange(n) + 0.5
    end = render.SHADOW_TO / render.UNIT * n
    return trace(solid & (at[:, None] + at[None] <= end) & inside_circle(n), speck=30, corner=0.9, tolerance=1.0)


def _hex(c, alpha: float = 1.0) -> str:
    r, g, b = (int(min(max(v, 0), 255) + 0.5) for v in c[:3])
    return f"#{r:02X}{g:02X}{b:02X}" if alpha >= 0.999 else f"#{int(alpha * 255 + 0.5):02X}{r:02X}{g:02X}{b:02X}"


NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'


def gradient_xml(where: str, stops) -> str:
    items = "".join(f'<item android:offset="{round(float(o), 3):g}" android:color="{_hex(c, c[3])}"/>' for o, c in stops)
    return f'<gradient {NS} {where}>{items}</gradient>\n'


SPOT = 'android:type="radial" android:centerX="0" android:centerY="0" android:gradientRadius="1000"'
RAMP = 'android:type="linear" android:startX="0" android:startY="0" android:endX="1000" android:endY="0"'


def ground_layer(layer: dict) -> tuple[str, str, str]:
    """(lines of the icon file, name of the gradient, the gradient). The gradient has the size 1000 and is put into place."""
    kind, colour = layer["kind"], layer["colour"]
    name = f"{kind}_{colour[0] // 17:x}{colour[1] // 17:x}{colour[2] // 17:x}"
    fades = zip(gradients.STOPS, gradients.BUMP) if kind == "spot" else ((0, 0.0), (1, 1.0))
    text = gradient_xml(SPOT if kind == "spot" else RAMP, [(o, (*colour, a)) for o, a in fades])
    x, y = (round(v * UNITS) for v in layer["at"])
    scale = round(layer["size"] * UNITS / 1000, 4)
    turn = round(layer["turn"], 1)
    # The circle as seen from inside the moved, turned and scaled group
    angle = np.radians(turn)
    dx, dy = _MIDDLE - x, _MIDDLE - y
    mx = (dx * np.cos(angle) + dy * np.sin(angle)) / scale
    my = (-dx * np.sin(angle) + dy * np.cos(angle)) / scale
    r = _R / scale
    path = f"M{mx - r:.1f},{my:.1f}a{r:.1f},{r:.1f} 0 1 0 {2 * r:.1f},0a{r:.1f},{r:.1f} 0 1 0 {-2 * r:.1f},0z"
    where = f'android:translateX="{x}" android:translateY="{y}" android:scaleX="{scale:g}" android:scaleY="{scale:g}"'
    if turn:
        where += f' android:rotation="{turn:g}"'
    return (f'<group {where}><path android:name="ground" android:pathData="{path}" android:fillColor="@color/{name}"/></group>',
            name, text)


def icon(mask: np.ndarray, field: np.ndarray, app_colours: list) -> tuple[str, dict[str, str]]:
    """The file of an icon and the gradients it needs, by name."""
    flat, over, _ = gradients.fit(field)
    flat, over = gradients.layers(flat, over)
    files = {}
    path = '<path android:name="{}" android:pathData="{}" android:fillColor="{}"/>'
    lines = [path.format("ground", CIRCLE, _hex(flat))]
    for layer in over:
        line, name, files_text = ground_layer(layer)
        files[name] = files_text
        lines.append(line)
    lines.append(path.format("light", CIRCLE, "@color/icon_light"))
    lines += [path.format("shadow", p, "@color/icon_shadow") for p in shadow_paths(mask)]
    lines += [path.format("logo", p, "#FFFFFF") for p in logo_paths(mask)]
    names = ",".join(_hex(c)[1:] for c in app_colours) or "-"
    head = (f'<vector {NS} android:name="{names}" android:width="48dp" android:height="48dp" '
            f'android:viewportWidth="{UNITS}" android:viewportHeight="{UNITS}">')
    return head + "".join("\n" + line for line in lines) + "\n</vector>\n", files


def shared() -> dict[str, str]:
    """The two gradients that every icon uses."""
    u = lambda v: round(v * K)
    light = (f'android:type="radial" android:centerX="{u(render.LIGHT_AT)}" android:centerY="{u(render.LIGHT_AT)}" '
             f'android:gradientRadius="{u(render.LIGHT_RADIUS)}"')
    a, b = u(render.SHADOW_FROM / 2), u(render.SHADOW_TO / 2)
    shadow = f'android:type="linear" android:startX="{a}" android:startY="{a}" android:endX="{b}" android:endY="{b}"'
    return {"icon_light": gradient_xml(light, [(0, (255, 255, 255, render.LIGHT)), (1, (255, 255, 255, 0))]),
            "icon_shadow": gradient_xml(shadow, [(0, (0, 0, 0, render.SHADOW)), (1, (0, 0, 0, 0))])}


def to_svg(text: str, files: dict[str, str]) -> str:
    """An icon file as SVG, to look at it on this computer."""
    out, defs = [], {}

    def value(attribute, piece):
        found = re.search(rf'android:{attribute}="([^"]*)"', piece)
        return found.group(1) if found else None

    def colour(text):
        text = text.lstrip("#")
        return ("#" + text[-6:], int(text[:2], 16) / 255 if len(text) == 8 else 1)

    for piece in re.findall(r"<path [^>]*/>|<group [^>]*>|</group>", text):
        if piece == "</group>":
            out.append("</g>")
            continue
        if piece.startswith("<group"):
            v = lambda a, default="0": value(a, piece) or default
            out.append(f'<g transform="translate({v("translateX")} {v("translateY")}) rotate({v("rotation")}) '
                       f'scale({v("scaleX", "1")} {v("scaleY", "1")})">')
            continue
        fill, opacity = value("fillColor", piece), 1
        if fill.startswith("@color/"):
            name = fill[7:]
            if name not in defs:
                g = files[name]
                stops = "".join('<stop offset="{}" stop-color="{}" stop-opacity="{:.4f}"/>'.format(o, *colour(c))
                                for o, c in re.findall(r'offset="([^"]*)" android:color="([^"]*)"', g))
                v = lambda a: value(a, g)
                if v("type") == "linear":
                    defs[name] = (f'<linearGradient id="{name}" gradientUnits="userSpaceOnUse" x1="{v("startX")}" y1="{v("startY")}" '
                                  f'x2="{v("endX")}" y2="{v("endY")}">{stops}</linearGradient>')
                else:
                    defs[name] = (f'<radialGradient id="{name}" gradientUnits="userSpaceOnUse" cx="{v("centerX")}" cy="{v("centerY")}" '
                                  f'r="{v("gradientRadius")}">{stops}</radialGradient>')
            fill = f"url(#{name})"
        else:
            fill, opacity = colour(fill)
        out.append(f'<path d="{value("pathData", piece)}" fill="{fill}" fill-opacity="{opacity:g}"/>')
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {UNITS} {UNITS}"><defs>{"".join(defs.values())}</defs>'
            f'{"".join(out)}</svg>')


def render_file(text: str, files: dict[str, str], size: int):
    import io

    import resvg_py
    from PIL import Image

    return Image.open(io.BytesIO(bytes(resvg_py.svg_to_bytes(svg_string=to_svg(text, files), width=size, height=size)))).convert("RGBA")
