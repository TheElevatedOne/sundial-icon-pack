#!/usr/bin/env python3
"""The icon of the app itself: eight drafts in one picture, or one of them as the files of the app.

The symbols come from free icon sets (see SYMBOLS for names and licences) and are kept as SVG in icons/app/.
"""
import argparse
import sys
from dataclasses import dataclass
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

import cut_icons
import cutout
import logos
import render
import vector

ROOT = Path(__file__).resolve().parent.parent
HERE = ROOT / "icons/app"
N = 1296                    # px of the whole canvas of an adaptive icon: 108 dp, so 12 px are 1 dp
DP = N / 108
LIGHT, LIGHT_AT, LIGHT_RADIUS = 0.17, 27, 42      # strength, place and size of the light in dp
# file in icons/app -> where it is from
SYMBOLS = {"crow": "Font Awesome Free 6, crow, CC BY 4.0", "cat": "Font Awesome Free 6, cat, CC BY 4.0", "umbrella": "Material Design Icons, umbrella-beach, Apache-2.0",
           "lamp": "Material Design Icons, post-lamp, Apache-2.0", "pawn": "Material Design Icons, chess-pawn, Apache-2.0",
           "queen": "Material Design Icons, chess-queen, Apache-2.0", "cactus": "Phosphor Icons, cactus-fill, MIT", "shapes": "Font Awesome Free 6, shapes, CC BY 4.0"}


def mask(name: str) -> np.ndarray:
    return logos.svg_mask((HERE / f"{name}.svg").read_text(), 1024)


def put(shape: np.ndarray, high: float, x: float = 54, y: float = 54, wide: float | None = None) -> np.ndarray:
    """The shape with its box in the middle of x, y (dp), so high or so wide (dp)."""
    ys, xs = np.where(shape > 0.5)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    k = wide * DP / (x1 - x0) if wide else high * DP / (y1 - y0)
    matrix = np.array([[k, 0, x * DP - (x0 + x1) / 2 * k], [0, k, y * DP - (y0 + y1) / 2 * k]], np.float32)
    source = cv2.GaussianBlur(shape, (0, 0), 0.4 / k) if k < 1 else shape
    return np.clip(cv2.warpAffine(source, matrix, (N, N), flags=cv2.INTER_CUBIC), 0, 1)


def shapes(text: str) -> np.ndarray:
    return logos.svg_mask(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108">{text}</svg>', N)


def long_shadow(solid: np.ndarray) -> np.ndarray:
    return cv2.GaussianBlur(render.long_shadow((solid > 0.5).astype(np.uint8)).astype(np.float32), (0, 0), 0.8)


@dataclass
class Layer:
    """A shape in one colour. A shadow fades out between start and end (x + y in dp)."""
    shape: np.ndarray
    colour: str
    strength: float = 1.0
    start: float | None = None
    end: float = 158


@dataclass
class Draft:
    ground: str
    layers: list[Layer]
    # What a themed icon of one colour shows
    single: np.ndarray


def shadow(solid: np.ndarray, strength: float, colour: str, start: float = 100, end: float = 158) -> Layer:
    return Layer(long_shadow(solid), colour, strength, start, end)


def sundial() -> Draft:
    marks = shapes("".join(f'<rect x="52.4" y="31.5" width="3.200" height="{8 if a % 90 == 0 else 5}" rx="1.6" transform="rotate({a} 54 54)"/>' for a in range(0, 360, 45) if a != 135))
    plate = shapes('<circle cx="54" cy="54" r="28"/>')
    # A round peg stands in the middle, its long shadow is the only hand of this clock
    peg = shapes('<circle cx="54" cy="54" r="6.2"/>')
    fall = long_shadow(peg) * plate
    return Draft("2E6BD6", [shadow(plate, 0.34, "06153A"), Layer(plate, "FFFFFF"), Layer(marks, "2E6BD6"), Layer(fall, "1B2F55", 0.86, 116, 158), Layer(peg, "F2A516")],
                 plate * (1 - marks) * (1 - np.maximum(fall, peg)))


def pawn() -> Draft:
    # Both stand on the same line
    piece = put(mask("pawn"), 41, 41.5, 56.5)
    queen = put(mask("queen"), 46, 64, 54)
    return Draft("1F8F5C", [Layer(queen, "04261A", 0.42), Layer(piece, "FFFFFF")], piece)


def one_symbol(name: str, ground: str, colour: str, dark: str, strength: float, high: float, x: float = 54, y: float = 54) -> Draft:
    shape = put(mask(name), high, x, y)
    return Draft(ground, [shadow(shape, strength, dark), Layer(shape, colour)], shape)


def crow() -> Draft:
    return one_symbol("crow", "F7B928", "2A2D34", "7A3B00", 0.30, 38, 53, 55)


def cat() -> Draft:
    return one_symbol("cat", "0C9A94", "FFFFFF", "012A2B", 0.34, 43)


def lamp() -> Draft:
    body = put(mask("lamp"), 50, 54, 55)
    # The pane is the hole that the lamp encloses
    flood = (body > 0.5).astype(np.uint8)
    cv2.floodFill(flood, np.zeros((N + 2, N + 2), np.uint8), (0, 0), 2)
    glass = cv2.GaussianBlur(cv2.dilate((flood == 0).astype(np.uint8), np.ones((3, 3), np.uint8)).astype(np.float32), (0, 0), 1)
    return Draft("3B4C66", [shadow(np.maximum(body, glass), 0.42, "050A14"), Layer(glass, "FFC83D"), Layer(body, "FFFFFF")], body)


def things() -> Draft:
    return one_symbol("shapes", "E2483D", "FFFFFF", "3A0503", 0.32, 45, 54, 52.5)


def cactus() -> Draft:
    return one_symbol("cactus", "E9812F", "FFF6E6", "4A1700", 0.36, 45)


def umbrella() -> Draft:
    top = put(mask("umbrella"), 46, 54, 54)
    count, parts, stats, _ = cv2.connectedComponentsWithStats((top > 0.5).astype(np.uint8), connectivity=8)
    # The pole is the part that reaches furthest to the bottom right, the others are the cloth
    pole = max(range(1, count), key=lambda i: stats[i, 0] + stats[i, 2] + stats[i, 1] + stats[i, 3])
    points = np.argwhere((parts > 0) & (parts != pole))[:, ::-1].astype(np.int32)
    cloth = np.zeros((N, N), np.uint8)
    cv2.fillConvexPoly(cloth, cv2.convexHull(points), 1, cv2.LINE_AA)
    cloth = cv2.GaussianBlur(cloth.astype(np.float32), (0, 0), 0.8)
    stick, red = top * (parts == pole), top * (parts != pole)
    return Draft("E8B96A", [shadow(np.maximum(cloth, stick), 0.34, "4F2A05"), Layer(stick, "8C4A1F"), Layer(cloth, "FFFFFF"), Layer(red, "D8412F")], top)


def compose(draft: Draft) -> np.ndarray:
    """The whole canvas as a picture: ground colour, light from the top left, then the layers."""
    colour = lambda c: np.array(render.parse_colour(c), np.float32)
    out = np.broadcast_to(colour(draft.ground), (N, N, 3)).copy()
    at = (np.arange(N) + 0.5) / DP
    light = LIGHT * np.clip(1 - np.hypot(at[:, None] - LIGHT_AT, at[None] - LIGHT_AT) / LIGHT_RADIUS, 0, 1)
    out += (255 - out) * light[..., None]
    for layer in draft.layers:
        alpha = layer.shape * layer.strength
        if layer.start is not None:
            alpha = alpha * np.clip((layer.end - at[:, None] - at[None]) / (layer.end - layer.start), 0, 1)
        out += (colour(layer.colour) - out) * alpha[..., None]
    return np.clip(out, 0, 255)


DRAFTS = [("Sundial", sundial), ("Pawn, shadow of a queen", pawn), ("Crow", crow), ("Cat", cat), ("Street lamp", lamp), ("Shapes", things), ("Cactus", cactus), ("Parasol", umbrella)]


def masked(picture: np.ndarray, size: int, round_: bool = True) -> Image.Image:
    """What a launcher shows: the inner 72 dp, cut to a circle or a soft square."""
    a, b = round(18 * DP), round(90 * DP)
    inner = picture[a:b, a:b]
    n = inner.shape[0]
    at = np.abs((np.arange(n) + 0.5) / n * 2 - 1)
    edge = np.hypot(at[:, None], at[None]) if round_ else (at[:, None] ** 5 + at[None] ** 5) ** 0.2
    alpha = np.clip((1 - edge) * n / 2 + 0.5, 0, 1)
    return Image.fromarray(np.dstack([inner, alpha * 255]).round().astype(np.uint8), "RGBA").resize((size, size), Image.Resampling.LANCZOS)


HEAD = """<?xml version="1.0" encoding="utf-8"?>
<!-- Written by tools/app_icon.py -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"{more}
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="{u}"
    android:viewportHeight="{u}">
"""


def paths(shape: np.ndarray, fill: str, fade: tuple[str, float, float, float] | None = None) -> str:
    """The lines of one shape. fade: colour, strength, start and end of a shadow."""
    big = cv2.resize(shape.astype(np.float32), (2 * N, 2 * N), interpolation=cv2.INTER_CUBIC) > 0.5
    out = ""
    for path in vector.trace(big, speck=30, corner=1.0, tolerance=0.4):
        if not fade:
            out += f'    <path\n        android:fillColor="#{fill}"\n        android:pathData="{path}" />\n'
            continue
        colour, strength, start, end = fade
        a, b = (round(v / 2 / 108 * vector.UNITS) for v in (start, end))
        out += (f'    <path android:pathData="{path}">\n        <aapt:attr name="android:fillColor">\n            <gradient\n                android:type="linear"\n'
                f'                android:startX="{a}"\n                android:startY="{a}"\n                android:endX="{b}"\n                android:endY="{b}"\n'
                f'                android:startColor="#{round(strength * 255):02X}{colour}"\n                android:endColor="#00{colour}" />\n        </aapt:attr>\n    </path>\n')
    return out


def write(draft: Draft, res: Path) -> None:
    """The adaptive icon, the one-colour layer, the pictures for old Android versions and the start picture."""
    u = vector.UNITS
    head = HEAD.format(more='\n    xmlns:aapt="http://schemas.android.com/aapt"', u=u)
    whole = f"M0,0h{u}v{u}h-{u}z"
    k = u / 108
    ground = (f'    <path\n        android:fillColor="#{draft.ground}"\n        android:pathData="{whole}" />\n    <path android:pathData="{whole}">\n'
              f'        <aapt:attr name="android:fillColor">\n            <gradient\n                android:type="radial"\n                android:centerX="{round(LIGHT_AT * k)}"\n'
              f'                android:centerY="{round(LIGHT_AT * k)}"\n                android:gradientRadius="{round(LIGHT_RADIUS * k)}"\n'
              f'                android:startColor="#{round(LIGHT * 255):02X}FFFFFF"\n                android:endColor="#00FFFFFF" />\n        </aapt:attr>\n    </path>\n')
    front = ""
    for layer in draft.layers:
        if layer.start is not None:
            front += paths(layer.shape, "", (layer.colour, layer.strength, layer.start, layer.end))
        else:
            front += paths(layer.shape, (f"{round(layer.strength * 255):02X}" if layer.strength < 1 else "") + layer.colour)
    (res / "drawable/ic_launcher_foreground.xml").write_text(head + front + "</vector>\n")
    (res / "drawable/ic_launcher_background.xml").write_text(head + ground + "</vector>\n")
    (res / "drawable/ic_launcher_monochrome.xml").write_text(HEAD.format(more="", u=u) + paths(draft.single, "FFFFFF") + "</vector>\n")
    picture = compose(draft)
    for density, size in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
        for name, round_ in (("ic_launcher", False), ("ic_launcher_round", True)):
            # A free rim of 4 % like the icons of other apps
            inner = round(size * 0.92)
            canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
            canvas.paste(masked(picture, inner, round_), ((size - inner) // 2, (size - inner) // 2))
            canvas.save(res / f"mipmap-{density}/{name}.png", optimize=True)
    masked(picture, 288).save(res / "drawable-nodpi/app_splash_screen_picture.png", optimize=True)


def own_icon(draft: Draft) -> None:
    """The app wears an icon of the pack too: its symbol with the size and the shadow of all others (tools/write_icons.py draws it)."""
    symbol = cv2.resize(draft.single.astype(np.float32), (render.MASTER, render.MASTER), interpolation=cv2.INTER_AREA)
    np.savez_compressed(cut_icons.MADE / "app.npz", ground=draft.ground, **cut_icons.pack(cutout.place(symbol)[0]))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--sheet", type=Path, help="write a picture with all drafts (PNG)")
    parser.add_argument("--use", type=int, choices=range(1, len(DRAFTS) + 1), help="write this draft into the app")
    args = parser.parse_args()
    if not args.sheet and not args.use:
        parser.error("say --sheet FILE or --use NUMBER")
    if args.use:
        draft = DRAFTS[args.use - 1][1]()
        write(draft, ROOT / "app/src/main/res")
        own_icon(draft)
        print(f"the app has draft {args.use}, {DRAFTS[args.use - 1][0]}")
    if not args.sheet:
        return 0
    cell, high = 400, 560
    sheet = Image.new("RGB", (4 * cell, 2 * high), (250, 250, 250))
    draw = ImageDraw.Draw(sheet)
    font = ImageFont.truetype(str(ROOT / "ref/fonts/Nunito_wght.ttf"), 26)
    for i, (name, make) in enumerate(DRAFTS):
        picture, x, y = compose(make()), i % 4 * cell, i // 4 * high
        draw.rectangle((x + cell // 2, y, x + cell - 1, y + high - 60), fill=(20, 22, 26))
        big = masked(picture, 280)
        sheet.paste(big, (x + 60, y + 40), big)
        for k, (size, round_, at) in enumerate(((96, True, 28), (32, True, 144), (96, False, 224), (32, True, 340))):
            small = masked(picture, size, round_)
            sheet.paste(small, (x + at, y + 350 + (96 - size) // 2), small)
        draw.text((x + 14, y + high - 48), f"{i + 1}  {name}", font=font, fill=(30, 30, 30))
    sheet.save(args.sheet)
    return 0


if __name__ == "__main__":
    sys.exit(main())
