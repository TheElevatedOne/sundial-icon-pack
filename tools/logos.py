#!/usr/bin/env python3
"""The free logo collections: Simple Icons (filled brand logos) and Lawnicons (line drawings), as masks for render.py."""
import io
import json
import re
import unicodedata
from functools import lru_cache
from pathlib import Path

import cv2
import numpy as np
from PIL import Image

import cutout

ROOT = Path(__file__).resolve().parent.parent
SIMPLE = ROOT / "ref/simple-icons"
LAWN = ROOT / "ref/lawnicons"
GAME = ROOT / "ref/game-icons"
ARCTIC = ROOT / "ref/arcticons/icons/black"
MATERIAL = ROOT / "ref/material-symbols/package/rounded"
LINE = 14.5         # Lawnicons draws 12 px lines, the pack needs them a little stronger


def key(name: str) -> str:
    """A name without case, accents, punctuation and spaces."""
    name = unicodedata.normalize("NFKD", name).encode("ascii", "ignore").decode().lower()
    return re.sub(r"[^a-z0-9]", "", name.replace("&", "and").replace("+", "plus"))


def svg_mask(text: str, size: int = 1024) -> np.ndarray:
    import resvg_py

    data = bytes(resvg_py.svg_to_bytes(svg_string=text, width=size, height=size))
    return np.asarray(Image.open(io.BytesIO(data)).convert("RGBA").getchannel("A"), np.float32) / 255


@lru_cache(1)
def simple_index() -> dict[str, dict]:
    """key of each title and alias -> {title, slug, hex}"""
    data = json.loads((SIMPLE / "data/simple-icons.json").read_text())
    icons = data if isinstance(data, list) else data["icons"]
    swaps = {"+": "plus", ".": "dot", "&": "and", "đ": "d", "ħ": "h", "ı": "i", "ĸ": "k", "ŀ": "l", "ł": "l", "ß": "ss", "ŧ": "t", "ø": "o"}
    index: dict[str, dict] = {}
    for icon in icons:
        slug = icon.get("slug")
        if not slug:
            lower = "".join(swaps.get(c, c) for c in icon["title"].lower())
            slug = re.sub(r"[^a-z0-9]", "", unicodedata.normalize("NFD", lower))
        if not (SIMPLE / f"icons/{slug}.svg").exists():
            continue
        entry = {"title": icon["title"], "slug": slug, "hex": icon["hex"]}
        aliases = icon.get("aliases", {})
        names = [icon["title"], *aliases.get("aka", []), *aliases.get("loc", {}).values()]
        for name in names:
            if key(name):
                index.setdefault(key(name), entry)
    return index


def placed(mask: np.ndarray) -> np.ndarray:
    """In the optical size of all logos, and as far from the middle as on its own sheet: whoever drew it has centerd it by eye."""
    return cutout.place(mask, (mask.shape[1] / 2, mask.shape[0] / 2))[0]


@lru_cache(4)
def simple_mask(slug: str) -> np.ndarray:
    return placed(svg_mask((SIMPLE / f"icons/{slug}.svg").read_text()))


def heavier(text: str, width: float) -> str:
    """An Arcticons drawing (lines of 1 of 48 px) with stronger lines."""
    # The lines take their width from the sheet of styles, from an attribute, or are 1 px wide because nothing says otherwise
    text = re.sub(r"stroke-width\s*[:=]\s*\"?\s*[\d.]+(px)?\"?;?", "", text)
    return re.sub(r"<svg\b", f'<svg stroke-width="{width:.2f}"', text, count=1)


def details(mask: np.ndarray) -> tuple[int, int]:
    """How many pieces a drawing has and how many gaps it encloses. Lines that are too strong swallow some of them."""
    ink = (mask > 0.5).astype(np.uint8)
    least = ink.size * 0.00012
    pieces = cv2.connectedComponentsWithStats(ink, connectivity=8)[2][1:, cv2.CC_STAT_AREA]
    gaps = cv2.connectedComponentsWithStats(1 - ink, connectivity=4)[2][1:, cv2.CC_STAT_AREA]
    return int((pieces > least).sum()), int((gaps > least).sum())


def as_strong_as_possible(draw, widths: list[float]) -> np.ndarray:
    """The drawing with the strongest lines (widths: strongest first, last = as thin as it was made) that keep its details."""
    pieces, gaps = details(draw(widths[-1], 384))
    for width in widths[:-1]:
        now = details(draw(width, 384))
        if now[0] >= pieces and now[1] >= gaps - (gaps > 8):
            return draw(width, 1024)
    return draw(widths[-1], 1024)


@lru_cache(4)
def lawn_mask(drawable: str) -> np.ndarray | None:
    file = LAWN / f"svgs/{drawable}.svg"
    if not file.exists():
        return None
    text = file.read_text()

    def draw(width: float, size: int) -> np.ndarray:
        return svg_mask(re.sub(r'stroke-width="(1[0-3](?:\.\d+)?)"', lambda m: f'stroke-width="{float(m[1]) * width / 12:.2f}"', text), size)

    return placed(as_strong_as_possible(draw, [15.2, LINE, 13.2, 12.0]))


@lru_cache(4)
def arctic_mask(drawable: str) -> np.ndarray | None:
    """A line drawing of Arcticons (CC BY-SA 4.0)."""
    file = ARCTIC / f"{drawable}.svg"
    if not file.exists():
        return None
    text = file.read_text()
    mask = as_strong_as_possible(lambda width, size: svg_mask(heavier(text, width), size), [3.0, 2.7, 2.4, 2.1, 1.8, 1.5])
    return placed(mask) if (mask > 0.5).sum() > 400 else None


def brand_mask(place: str) -> np.ndarray | None:
    """A brand logo of another free set: "set/name" as in ref/made/brands."""
    file = ROOT / f"ref/made/brands/{place}.svg"
    mask = svg_mask(file.read_text()) if file.exists() else np.zeros((8, 8))
    return placed(mask) if 0.01 < (mask > 0.5).mean() < 0.9 else None


def drawing_mask(name: str) -> np.ndarray:
    """A logo drawn for this pack (icons/drawings), with its size and place on the canvas of 208 units."""
    file = ROOT / f"icons/drawings/{name}.svg"
    if not file.exists():
        file = ROOT / f"ref/questions/svg/{name}.svg"
    return svg_mask(file.read_text())


def material_mask(name: str, fill: bool = True) -> np.ndarray:
    file = MATERIAL / f"{name}{'-fill' if fill else ''}.svg"
    return placed(svg_mask(file.read_text()))


@lru_cache(1)
def game_index() -> dict[str, Path]:
    """The symbols of game-icons.net (CC BY 3.0) by name."""
    return {file.stem: file for file in sorted(GAME.glob("*/*.svg"))}


def game_mask(name: str) -> np.ndarray:
    text = re.sub(r'<path d="M0 0h512v512H0z"[^>]*/>', "", game_index()[name].read_text())
    return placed(svg_mask(text))


def alike(a: np.ndarray, b: np.ndarray) -> float:
    """How far two masks cover each other, 0..1."""
    return float(np.minimum(a, b).sum() / max(np.maximum(a, b).sum(), 1))
