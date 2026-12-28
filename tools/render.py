#!/usr/bin/env python3
"""Draw one icon in the look of the pack: coloured circle, light from the top left, white logo, long shadow.

All measures were taken from the exported icon pack, on its 208 px canvas.
"""
import argparse
import io
import sys
from pathlib import Path

import numpy as np
from PIL import Image

UNIT = 208.0            # size of the canvas the measures belong to
RADIUS = 88.2           # circle
LIGHT_AT = 41.2         # middle of the light, x and y: the rim at the top left
LIGHT_RADIUS = 89.7
LIGHT = 0.167           # white, strongest in the middle of the light
SHADOW = 0.12           # black, from the logo to the middle of the canvas
SHADOW_FROM = 208.0     # x + y where the shadow starts to fade (the middle)
SHADOW_TO = 301.5       # x + y where it is gone
MASTER = 1024           # drawn at this size, then scaled down
SIZE = 256              # size of the finished icon

_cache: dict[int, tuple[np.ndarray, np.ndarray, np.ndarray]] = {}


def _layers(n: int) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Circle, light and shadow strength for a canvas of n px."""
    if n not in _cache:
        axis = (np.arange(n, dtype=np.float32) + 0.5) * (UNIT / n)
        x, y = axis[None, :], axis[:, None]
        px = UNIT / n
        distance = np.hypot(x - UNIT / 2, y - UNIT / 2)
        circle = np.clip((RADIUS - distance) / px + 0.5, 0, 1)
        light = LIGHT * np.clip(1 - np.hypot(x - LIGHT_AT, y - LIGHT_AT) / LIGHT_RADIUS, 0, 1)
        shadow = SHADOW * np.clip((SHADOW_TO - (x + y)) / (SHADOW_TO - SHADOW_FROM), 0, 1)
        _cache[n] = circle, light, shadow
    return _cache[n]


def long_shadow(mask: np.ndarray) -> np.ndarray:
    """The mask drawn out endlessly to the bottom right at 45 degrees."""
    out = mask.copy()
    for row in range(1, out.shape[0]):
        np.maximum(out[row, 1:], out[row - 1, :-1], out=out[row, 1:])
    return out


def parse_colour(text: str) -> tuple[int, int, int]:
    text = text.lstrip("#")
    if len(text) != 6:
        raise ValueError(f"colour {text!r} is not RRGGBB")
    return int(text[:2], 16), int(text[2:4], 16), int(text[4:], 16)


def draw(mask: np.ndarray, colour, size: int = SIZE) -> Image.Image:
    """mask: square array 0..1, how white each point of the logo is, on the whole canvas.

    colour: (r, g, b), or a small picture of colours (h, w, 3) that is stretched over the canvas.
    """
    n = mask.shape[0]
    circle, light, strength = _layers(n)
    mask = np.clip(mask.astype(np.float32), 0, 1)
    shadow = long_shadow(mask) * strength
    picture = np.empty((n, n, 4), np.float32)
    field = np.asarray(colour, np.float32)
    if field.ndim == 3:
        layers = [Image.fromarray(field[..., i]).resize((n, n), Image.Resampling.BICUBIC) for i in range(3)]
        ground = [np.clip(np.asarray(layer), 0, 255) for layer in layers]
    else:
        ground = [np.full((n, n), value, np.float32) for value in field]
    for channel in range(3):
        c = ground[channel].copy()
        c += (255 - c) * light
        c *= 1 - shadow
        c += (255 - c) * mask
        picture[..., channel] = c * circle
    picture[..., 3] = circle * 255
    if n % size == 0:
        k = n // size
        small = picture.reshape(size, k, size, k, 4).mean((1, 3))
    else:
        layers = [Image.fromarray(picture[..., i]).resize((size, size), Image.Resampling.BOX) for i in range(4)]
        small = np.stack([np.asarray(layer) for layer in layers], -1)
    alpha = small[..., 3:4]
    small[..., :3] = np.where(alpha > 0, small[..., :3] * 255 / np.maximum(alpha, 1e-3), 0)
    return Image.fromarray(np.clip(small + 0.5, 0, 255).astype(np.uint8), "RGBA")


def rasterise(path: Path, n: int = MASTER) -> np.ndarray:
    """A logo file as a mask on the canvas. SVG: what is painted counts. PNG: its transparency."""
    if path.suffix == ".svg":
        import resvg_py

        data = bytes(resvg_py.svg_to_bytes(svg_path=str(path), width=n, height=n))
        picture = Image.open(io.BytesIO(data))
    else:
        picture = Image.open(path)
    alpha = picture.convert("RGBA").getchannel("A")
    if alpha.size != (n, n):
        alpha = alpha.resize((n, n), Image.Resampling.LANCZOS)
    return np.asarray(alpha, np.float32) / 255


def save(icon: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    icon.save(path, "WEBP", lossless=True, quality=60, method=4)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logo", type=Path, help="SVG or PNG on a square canvas, only its shape is used")
    parser.add_argument("colour", type=parse_colour, help="colour of the circle, RRGGBB")
    parser.add_argument("out", type=Path, help="icon to write (.webp)")
    parser.add_argument("--size", type=int, default=SIZE, help=f"size in px (default: {SIZE})")
    args = parser.parse_args()
    save(draw(rasterise(args.logo), args.colour, args.size), args.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
