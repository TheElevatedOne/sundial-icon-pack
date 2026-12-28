#!/usr/bin/env python3
"""Logos of the apps on the own phone, chosen by hand in icons/own/choices.json (not in git).

One entry per start screen:
  {"id/activity": {"from": "mono", "color": "real", "scale": 1.0, "bold": 0}}
from:    mono, mono-solid   one-colour layer of the app; -solid: without half-transparent parts
         cut                cut out of the real icon; options "plates", "keep", "hard"
         export, export-solid  traced from the exported icon pack
         si:SLUG, lawn:NAME, mat:NAME, png:NAME   free collections, own drawing in icons/own (white share, whole canvas)
         raw:mono, raw:fg, raw:cut   in the original place and size, may run over the rim of the circle
color:  real (default, from the real icon, see colors.py), export (from the exported icon pack), RRGGBB or RRGGBB-RRGGBB
"""
import json
import re
from pathlib import Path

import cv2
import numpy as np
from PIL import Image

import colours
import cutout
import draw_sets
import logos
import render

ROOT = Path(__file__).resolve().parent.parent
PHONE = ROOT / "ref/phone"
OWN = ROOT / "icons/own"
N = render.MASTER
VISIBLE = 2 * render.RADIUS / render.UNIT      # share of the canvas the circle takes


def exported() -> dict[str, str]:
    text = (ROOT / "ref/lists/exported/appfilter.xml").read_text()
    return dict(re.findall(r'component="ComponentInfo\{([^"}]+)\}" drawable="(\w+)"', text))


def layer_folder(component: str, layers: dict) -> Path:
    package, activity = component.split("/")
    own = layers.get(package, {}).get("starts", {}).get(activity)
    folder = PHONE / "icons" / package
    return folder / activity.split(".")[-1] if own and own["layers"] else folder


def true_icon(component: str, layers: dict, size: int = 512) -> Image.Image | None:
    """The icon as the phone shows it, without the mask of the launcher."""
    folder = layer_folder(component, layers)
    if (folder / "fg.png").exists():
        picture = Image.new("RGBA", (864, 864), (255, 255, 255, 255))
        if (folder / "bg.png").exists():
            picture = Image.open(folder / "bg.png").convert("RGBA")
        picture.alpha_composite(Image.open(folder / "fg.png").convert("RGBA"))
        return picture.crop((144, 144, 720, 720)).resize((size, size), Image.Resampling.LANCZOS)
    for name in ("full", "legacy", "bg"):
        if (folder / f"{name}.png").exists():
            return Image.open(folder / f"{name}.png").convert("RGBA")
    return None


def export_colour(name: str) -> tuple[int, int, int] | None:
    v = np.asarray(Image.open(ROOT / f"ref/export/icons/{name}.png").convert("RGBA")).astype(int)
    flat = v[(v[..., 3] > 250) & (v[..., :3].min(-1) < 235)][:, :3]
    if len(flat) < 3000:
        return None
    values, count = np.unique(flat, axis=0, return_counts=True)
    return tuple(int(x) for x in values[count.argmax()])


def export_mask(name: str, solid: bool) -> np.ndarray:
    """The white share of an exported icon, enlarged with clean edges."""
    v = np.asarray(Image.open(ROOT / f"ref/export/icons/{name}.png").convert("RGBA")).astype(np.float32)
    base = np.array(export_colour(name), np.float32)
    low = base.argmin()
    white = np.clip((v[..., low] - base[low]) / (255 - base[low]), 0, 1)
    circle, light, _ = render._layers(208)
    white = np.clip((white - light) / (1 - light), 0, 1) * (circle > 0.99)
    white[white < 0.04] = 0
    big = cv2.resize(white, (N, N), interpolation=cv2.INTER_CUBIC)
    big = cv2.GaussianBlur(big, (0, 0), 2.2)
    if solid:
        return np.clip((big - 0.62) * 3 + 0.5, 0, 1)
    return np.clip((big - 0.5) * 2.4 + 0.5, 0, 1)


def natural(mask: np.ndarray) -> np.ndarray:
    """A layer of 108 dp so that its visible 72 dp fill the circle."""
    side = round(N * VISIBLE * 108 / 72)
    big = cv2.resize(mask.astype(np.float32), (side, side), interpolation=cv2.INTER_AREA if side < mask.shape[0] else cv2.INTER_CUBIC)
    start = (side - N) // 2
    return np.clip(big[start:start + N, start:start + N], 0, 1)


def layer_alpha(file: Path) -> np.ndarray:
    return np.asarray(Image.open(file).convert("RGBA").getchannel("A"), np.float32) / 255


def resize(mask: np.ndarray, scale: float, dx: float = 0, dy: float = 0) -> np.ndarray:
    k = N / render.UNIT
    matrix = np.array([[scale, 0, N / 2 * (1 - scale) + dx * k], [0, scale, N / 2 * (1 - scale) + dy * k]], np.float32)
    source = cv2.GaussianBlur(mask, (0, 0), 0.4 / scale) if scale < 1 else mask
    return np.clip(cv2.warpAffine(source.astype(np.float32), matrix, (N, N), flags=cv2.INTER_CUBIC), 0, 1)


def bolder(mask: np.ndarray, px: float) -> np.ndarray:
    """Lines stronger by px of the 208 px canvas on each side."""
    r = px * N / render.UNIT
    k = 2 * int(np.ceil(r)) + 1
    y, x = np.mgrid[:k, :k] - k // 2
    return cv2.GaussianBlur(cv2.dilate(mask, (np.hypot(x, y) <= r).astype(np.uint8)), (0, 0), 1.0)


def build(component: str, choice: dict, layers: dict, names: dict[str, str]) -> tuple[np.ndarray, np.ndarray, list]:
    """(logo, color field, main colors of the app) for one start screen."""
    source = choice["from"]
    folder = layer_folder(component, layers)
    icon = true_icon(component, layers)
    options = {"plates": choice.get("plates", 3), "keep": choice.get("keep"), "hard_edges": choice.get("hard", False), "letters": choice.get("letters", True)}
    wanted = choice.get("colour", "real")
    result = cutout.cut(icon, **options) if source == "cut" or wanted == "real" else None
    if source in ("mono", "mono-solid"):
        alpha = layer_alpha(folder / "mono.png")
        inside = np.zeros_like(alpha)
        inside[108:756, 108:756] = alpha[108:756, 108:756]
        if source == "mono-solid":
            inside = np.clip((cv2.GaussianBlur(inside, (0, 0), 0.8) - choice.get("level", 0.5)) * 4 + 0.5, 0, 1)
        # The layer is 108 dp wide, 864 px, and 72 dp of it are the icon
        beyond = inside.copy()
        beyond[156:708, 156:708] = 0
        mask = cutout.place(inside, None if choice.get("balance") else (432, 432), 576, bool((beyond > 0.5).sum() > 60))[0]
    elif source == "cut":
        mask = result.mask
    elif source in ("export", "export-solid"):
        mask = export_mask(names[component], source == "export-solid")
        if choice.get("place", True):
            mask = cutout.place(mask)[0]
    elif source.startswith("raw:"):
        kind = source[4:]
        mask = natural(layer_alpha(folder / f"{kind}.png"))
    elif source.startswith("si:"):
        mask = logos.simple_mask(source[3:])
    elif source.startswith("draw:"):
        mask = logos.drawing_mask(source[5:])
    elif source.startswith("lawn:"):
        mask = logos.lawn_mask(source[5:])
    elif source.startswith(("arctic:", "brand:")):
        # Drawings of other free sets, from the cache of draw_sets.py and choose.py
        kind, name = source.split(":", 1)
        mask = logos.brand_mask(name) if kind == "brand" else draw_sets.load(kind, name)
        mask = None if mask is None else cutout.settled(mask)
    elif source.startswith("mat:"):
        mask = logos.material_mask(source[4:])
    elif source.startswith("game:"):
        mask = logos.game_mask(source[5:])
    elif source.startswith("png:"):
        mask = np.asarray(Image.open(OWN / f"{source[4:]}.png").convert("L"), np.float32) / 255
    else:
        raise ValueError(f"{component}: unknown source {source!r}")
    if mask is None:
        raise ValueError(f"{component}: {source} gives no logo")
    if "window" in choice:
        # A logo that fills the whole icon, seen through a round window: it stays clear of the rim like all others
        axis = np.arange(N) + 0.5 - N / 2
        inside = np.hypot(axis[None] - choice.get("wx", 0) * N / render.UNIT, axis[:, None] - choice.get("wy", 0) * N / render.UNIT)
        mask = mask * np.clip(choice["window"] * N / render.UNIT - inside + 0.5, 0, 1)
        mask = cutout.place(mask)[0]
    if choice.get("simple"):
        mask = cutout.simpler(mask, choice["simple"])
    if choice.get("bold"):
        mask = bolder(mask, choice["bold"])
    if choice.get("scale", 1) != 1 or choice.get("dx") or choice.get("dy"):
        mask = resize(mask, choice.get("scale", 1), choice.get("dx", 0), choice.get("dy", 0))
    if wanted == "real":
        if result.info.get("colour", "neutral") == "neutral" and (folder / "fg.png").exists():
            # The cutter saw no logo with a color: ask the foreground layer itself
            layer = np.asarray(Image.open(folder / "fg.png").convert("RGBA").crop((144, 144, 720, 720)), np.float32)
            weight = np.clip((colours.strength(colours.oklab(layer[..., :3])) - 0.045) / 0.05, 0, 1) * layer[..., 3] / 255
            if weight.mean() > 0.01:
                return mask, colours.field(layer[..., :3], weight.astype(np.float32)), colours.palette(layer[..., :3], weight)
        return mask, result.colour, result.info.get("palette", [])
    if wanted == "export":
        found = export_colour(names[component]) if component in names else None
        if not found:
            whole = cutout.cut(icon)
            return mask, whole.colour, whole.info.get("palette", [])
    elif "-" in wanted:
        return mask, *colours.named(wanted)
    else:
        found = render.parse_colour(wanted)
    others = (result or cutout.cut(icon)).info.get("palette", [])
    apart = [c for c in others if np.linalg.norm(colours.oklab(np.array(c, np.float32)) - colours.oklab(np.array(found, np.float32))) > 0.1]
    return mask, colours.flat(found), [found, *apart][:4]


def load() -> tuple[dict, dict, dict]:
    choices = json.loads((OWN / "choices.json").read_text())
    return choices, json.loads((PHONE / "icons/layers.json").read_text()), exported()
