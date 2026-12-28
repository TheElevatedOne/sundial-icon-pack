#!/usr/bin/env python3
"""The color of the circle: taken from the real icon, a gradient when the icon has several colors.

Never white, black or close to them, so that the icon stands out on a light and on a dark home screen.
A color field is a small square picture (FIELD px, sRGB 0..255) that render.py stretches over the canvas.
"""
import cv2
import numpy as np

import render

FIELD = 32
DARKEST, LIGHTEST = 0.47, 0.80          # OKLab lightness of the circle
YELLOW_LIGHTEST = 0.86
NEUTRAL = (0.53, -0.004, -0.014)        # for black, white and gray icons: a slate gray

_M1 = np.array([[0.4122214708, 0.5363325363, 0.0514459929], [0.2119034982, 0.6806995451, 0.1073969566],
                [0.0883024619, 0.2817188376, 0.6299787005]], np.float32)
_M2 = np.array([[0.2104542553, 0.7936177850, -0.0040720468], [1.9779984951, -2.4285922050, 0.4505937099],
                [0.0259040371, 0.4505937099 + 0.3321823, -0.8086757660]], np.float32)
_M2[2] = (0.0259040371, 0.7827717662, -0.8086757660)
_I1, _I2 = np.linalg.inv(_M1), np.linalg.inv(_M2)


def oklab(rgb: np.ndarray) -> np.ndarray:
    c = np.asarray(rgb, np.float32) / 255
    linear = np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)
    return np.cbrt(linear @ _M1.T) @ _M2.T


def srgb(lab: np.ndarray) -> np.ndarray:
    linear = ((np.asarray(lab, np.float32) @ _I2.T) ** 3) @ _I1.T
    c = np.where(linear <= 0.0031308, 12.92 * linear, 1.055 * np.clip(linear, 0, None) ** (1 / 2.4) - 0.055)
    return c * 255


def in_gamut(lab: np.ndarray) -> np.ndarray:
    """Less color strength until the color can be shown."""
    lab = np.array(lab, np.float32)
    low, high = np.zeros(lab.shape[:-1], np.float32), np.ones(lab.shape[:-1], np.float32)
    for _ in range(9):
        middle = (low + high) / 2
        test = lab.copy()
        test[..., 1:] *= middle[..., None]
        rgb = srgb(test)
        fits = ((rgb > -0.6) & (rgb < 255.6)).all(-1)
        low, high = np.where(fits, middle, low), np.where(fits, high, middle)
    full = srgb(lab)
    fits = ((full > -0.6) & (full < 255.6)).all(-1)
    lab[..., 1:] *= np.where(fits, 1, low)[..., None]
    return np.clip(srgb(lab), 0, 255)


def strength(lab: np.ndarray) -> np.ndarray:
    return np.hypot(lab[..., 1], lab[..., 2])


def allowed(lab: np.ndarray) -> np.ndarray:
    """Into the range that shows up on white and on black, with room for a white logo."""
    lab = np.array(lab, np.float32)
    c = strength(lab)
    hue = np.degrees(np.arctan2(lab[..., 2], lab[..., 1])) % 360
    yellow = np.clip(1 - np.abs(hue - 98) / 34, 0, 1) * np.clip((c - 0.08) / 0.07, 0, 1)
    top = LIGHTEST + (YELLOW_LIGHTEST - LIGHTEST) * yellow - 0.05 * np.clip(1 - c / 0.06, 0, 1)
    before = lab[..., 0].copy()
    lab[..., 0] = np.clip(before, DARKEST, top)
    # A dark blue that is made lighter needs more color to stay the same blue
    lift = np.clip(lab[..., 0] / np.maximum(before, 0.12), 1, 2.2)
    lab[..., 1:] *= lift[..., None]
    # Gray stays gray, but not the dullest one
    grey = np.clip(1 - c / 0.022, 0, 1)[..., None]
    lab[..., 1:] = lab[..., 1:] * (1 - grey) + np.array(NEUTRAL[1:], np.float32) * grey
    return lab


def flat(rgb) -> np.ndarray:
    """A field of one color."""
    lab = allowed(oklab(np.array(rgb, np.float32)))
    return np.broadcast_to(in_gamut(lab), (FIELD, FIELD, 3)).astype(np.float32).copy()


def blend(first, last) -> np.ndarray:
    """From one color at the top left to another at the bottom right."""
    a, b = (allowed(oklab(np.array(c, np.float32))) for c in (first, last))
    at = (np.arange(FIELD) + 0.5) / FIELD - 0.5
    # The circle takes 0.85 of the field
    t = np.clip((at[:, None] + at[None]) / np.sqrt(2) / 0.85 + 0.5, 0, 1)[..., None]
    return in_gamut((a * (1 - t) + b * t).astype(np.float32)).astype(np.float32)


def named(text: str) -> tuple[np.ndarray, list]:
    """The field and its colors for "RRGGBB" or, for a gradient, "RRGGBB-RRGGBB"."""
    found = [render.parse_colour(c) for c in text.split("-")]
    return (flat(found[0]) if len(found) == 1 else blend(*found)), found


def neutral() -> np.ndarray:
    return np.broadcast_to(in_gamut(np.array(NEUTRAL, np.float32)), (FIELD, FIELD, 3)).astype(np.float32).copy()


def field(rgb: np.ndarray, weight: np.ndarray, spread: float = 0.17) -> np.ndarray:
    """Colors of the weighted pixels, each about where it is in the icon, blended softly into each other.

    rgb: square picture. weight: how much each pixel counts, 0 for none.
    """
    n = rgb.shape[0]
    ys, xs = np.where(weight > 0.05)
    if len(ys) < 30:
        return neutral()
    # The part that has the colors is stretched over the circle
    y0, y1 = np.percentile(ys, [1, 99])
    x0, x1 = np.percentile(xs, [1, 99])
    side = max(y1 - y0, x1 - x0, n * 0.2)
    side = min(side * 1.04, n)
    cy, cx = (y0 + y1) / 2, (x0 + x1) / 2
    m = 96
    circle = m * 0.85
    k = circle / side
    matrix = np.array([[k, 0, m / 2 - cx * k], [0, k, m / 2 - cy * k]], np.float32)
    lab = oklab(rgb)
    small = cv2.GaussianBlur(np.dstack([lab * weight[..., None], weight]).astype(np.float32), (0, 0), max(0.5 / k, 0.6))
    small = cv2.warpAffine(small, matrix, (m, m), flags=cv2.INTER_LINEAR)
    weights = small[..., 3]
    lab_small = small[..., :3] / np.maximum(weights, 1e-4)[..., None]
    c = strength(lab_small)
    layers = np.dstack([lab_small * weights[..., None], c * weights, weights])
    blurred = np.zeros_like(layers)
    # Near colors count most, far ones fill where there is nothing near
    for sigma, share in ((spread, 1.0), (spread * 2.2, 0.05), (0.9, 0.002)):
        blurred += cv2.GaussianBlur(layers, (0, 0), sigma * m, borderType=cv2.BORDER_CONSTANT) * share
    total = np.maximum(blurred[..., 4:], 1e-9)
    mixed = blurred[..., :3] / total
    wanted = blurred[..., 3] / total[..., 0]
    have = np.maximum(strength(mixed), 1e-4)
    # Between two strong colors lies another strong one, not gray
    mixed[..., 1:] *= np.clip(wanted / have, 1, 1.9)[..., None] ** 0.85
    out = in_gamut(allowed(mixed))
    return cv2.resize(out.astype(np.float32), (FIELD, FIELD), interpolation=cv2.INTER_AREA)


def range_of(colours: np.ndarray) -> float:
    """How far the colors of a field are apart."""
    lab = oklab(colours.reshape(-1, 3))
    middle = np.median(lab, 0)
    return float(np.percentile(np.linalg.norm(lab - middle, axis=1), 90))


def palette(rgb: np.ndarray, weight: np.ndarray, first: np.ndarray | None = None, most: int = 4) -> list[tuple[int, int, int]]:
    """Up to four clearly different colors of the icon, the most important first, as they are in the icon.

    first: the area the first color should come from."""
    keep = weight.ravel() > 0.05
    if keep.sum() < 30:
        return []
    w = weight.ravel()[keep].astype(np.float64)
    colour = rgb.reshape(-1, 3)[keep]
    lab = oklab(colour)
    # Two shades of one color are nearer to each other than two colors
    space = lab * np.array([0.55, 1, 1], np.float32)
    cell = np.floor(space / 0.025).astype(np.int64)
    key = (cell[:, 0] + 100) * 1_000_000 + (cell[:, 1] + 100) * 1000 + cell[:, 2] + 100
    order = np.argsort(key, kind="stable")
    starts = np.flatnonzero(np.r_[True, np.diff(key[order]) != 0])
    mass = np.add.reduceat(w[order], starts)
    middle = np.add.reduceat(space[order] * w[order][:, None], starts, axis=0) / mass[:, None]
    chroma = np.hypot(middle[:, 1], middle[:, 2])
    # Strong colors count a little more than pale ones
    lift = np.clip(0.55 + chroma * 3, 0.6, 1.2)
    boost = np.ones(len(mass))
    if first is not None:
        boost = 1 + 5 * np.add.reduceat((w * (first.ravel()[keep] > 0))[order], starts) / mass
    mass = mass * lift
    total, left, out = mass.sum(), mass.copy(), []
    while len(out) < most:
        near = np.exp(-(((middle[:, None] - middle[None]) / 0.035) ** 2).sum(-1))
        i = int(np.argmax(near @ (left * boost if not out else left)))
        distance = np.linalg.norm(middle - middle[i], axis=1)
        share = left[distance < 0.085].sum() / total
        if out and share < 0.028:
            break
        taken = np.linalg.norm(space - middle[i], axis=1) < 0.05
        out.append(tuple(int(v) for v in np.average(colour[taken], axis=0, weights=w[taken]) + 0.5) if taken.any()
                   else tuple(int(v) for v in np.clip(srgb(middle[i] / np.array([0.55, 1, 1])), 0, 255)))
        left[distance < 0.085] = 0
        if left.sum() <= 0:
            break
    return out


def circle(rgb: np.ndarray, opaque: np.ndarray, ground: np.ndarray, plates: np.ndarray, logo: np.ndarray) -> tuple[np.ndarray, str, list]:
    """The field for an icon, where it comes from, and the main colors of the icon. ground: the outermost area, plates: plates below the logo, logo: the logo with its insides."""
    n = rgb.shape[0]
    lab = oklab(rgb)
    c = strength(lab)
    light = lab[..., 0]
    colourful = np.clip((c - 0.045) / 0.05, 0, 1) * np.clip((light - 0.16) / 0.10, 0, 1) * np.clip((0.985 - light) / 0.03, 0, 1)
    yy, xx = np.mgrid[:n, :n]
    seen = np.hypot(yy - n / 2, xx - n / 2) < n * 0.5      # what a round launcher icon would show

    def share(mask):
        return float((colourful * mask).sum() / max(mask.sum(), 1))

    grounds = []
    for name, mask in (("ground", ground & opaque), ("plate", plates & opaque)):
        size = float((mask & seen).sum() / seen.sum())
        if size < 0.05:
            continue
        middle = np.median(lab[mask], 0)
        grounds.append({"name": name, "mask": mask, "size": size, "colour": middle, "coloured": share(mask)})
    grounds.sort(key=lambda g: -g["size"])

    logo = logo & opaque
    for g in grounds:
        # Holes that show the ground are not part of the logo
        logo = logo & (np.linalg.norm(lab - g["colour"], axis=2) > 0.07)
    logo_colour = share(logo)
    kind = mask = None
    weight = colourful
    for g in grounds:
        level, tone = float(g["colour"][0]), float(strength(g["colour"]))
        if g["coloured"] > 0.45 and level > 0.33 and not (level > 0.90 and tone < 0.07):
            kind, mask = g["name"], g["mask"]
            break
        if 0.40 < level < 0.80 and g["size"] > 0.3 and (tone > 0.05 or logo_colour < 0.3):
            # A plain gray or blue gray is a color too
            kind, mask, weight = g["name"], g["mask"], np.ones_like(c)
            break
    if kind is None and logo_colour > 0.05 and logo_colour * logo.sum() / n**2 > 0.004:
        kind, mask = "logo", logo
    if kind is None:
        # A dark ground with a white logo: its color, made lighter
        for g in grounds:
            if g["colour"][0] <= 0.42 and float(strength(g["colour"])) > 0.022:
                kind, mask, weight = "dark " + g["name"], g["mask"], np.clip((c - 0.012) / 0.02, 0, 1)
                break
    if kind is None:
        return neutral(), "neutral", []
    # The color of the circle first, then what else is in the icon
    everything = np.maximum(colourful, weight * mask) * (opaque & seen)
    found = palette(rgb, everything, mask)
    weight = weight * mask
    out = field(rgb, weight.astype(np.float32))
    if range_of(out) < 0.045:
        w = weight.reshape(-1)
        chosen = rgb.reshape(-1, 3)[w > 0.5] if (w > 0.5).any() else rgb.reshape(-1, 3)[w > 0]
        return flat(np.median(chosen, 0)), kind, found
    return out, kind + " gradient", found
