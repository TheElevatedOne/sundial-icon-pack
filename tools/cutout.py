#!/usr/bin/env python3
"""Turn the picture of an app icon into a white logo and one color for the circle behind it.

1. The picture is divided into areas between which the color jumps. Slow changes (gradients, soft shadows) stay one area.
2. What touches the rim is ground. A plain plate (disc, rounded square) with something on it is ground too.
3. Areas on the ground become white. Areas inside a white one become holes, except when they touch the ground themselves:
   then a thin gap keeps the two apart.
4. The logo is centerd and brought to the size that logos have in the pack.
A result carries a list of doubts. An empty list means it is good enough to use without looking at it.
"""
import argparse
import dataclasses
import sys
from pathlib import Path

import cv2
import numpy as np
from PIL import Image
from scipy import ndimage

import colours
import redraw

WORK = 512          # px the picture is examined at
MASTER = 1024       # px of the finished mask, the whole canvas
UNIT = 208.0        # canvas the measures of the pack belong to


@dataclasses.dataclass
class Cut:
    mask: np.ndarray | None             # white share of each point of the canvas, 0..1, MASTER px
    colour: np.ndarray                  # field of colors for the circle, see colors.py
    doubts: list[str]
    info: dict


def to_lab(rgb: np.ndarray) -> np.ndarray:
    return cv2.cvtColor(rgb.astype(np.float32) / 255, cv2.COLOR_RGB2LAB)


def lab_of(colour) -> np.ndarray:
    return to_lab(np.array(colour, np.float32).reshape(1, 1, 3))[0, 0]


def chroma(lab: np.ndarray) -> float:
    return float(np.hypot(lab[1], lab[2]))


def prepare(picture: Image.Image) -> tuple[np.ndarray, np.ndarray]:
    """Color and opacity at WORK px, transparent parts filled with their nearest color."""
    rgba = picture.convert("RGBA")
    if rgba.size != (WORK, WORK):
        side = max(rgba.size)
        square = Image.new("RGBA", (side, side), (0, 0, 0, 0))
        square.paste(rgba, ((side - rgba.width) // 2, (side - rgba.height) // 2))
        rgba = square.resize((WORK, WORK), Image.Resampling.LANCZOS)
    a = np.asarray(rgba).astype(np.float32)
    rgb, alpha = a[..., :3].copy(), a[..., 3] / 255
    if (alpha < 0.98).any() and (alpha > 0.9).any():
        near = ndimage.distance_transform_edt(alpha <= 0.9, return_distances=False, return_indices=True)
        rgb = rgb[near[0], near[1]]
    return rgb, alpha


def renumber(labels: np.ndarray) -> np.ndarray:
    """The same areas with numbers from 0 without gaps."""
    used = np.bincount(labels.ravel()) > 0
    return (np.cumsum(used) - 1)[labels].astype(np.int32)


def areas(lab: np.ndarray, opaque: np.ndarray, step: float) -> np.ndarray:
    """Number of the area each pixel belongs to. 0 = transparent."""
    soft = cv2.GaussianBlur(lab, (0, 0), 0.9)
    dy = np.linalg.norm(np.diff(soft, axis=0, append=soft[-1:]), axis=2)
    dx = np.linalg.norm(np.diff(soft, axis=1, append=soft[:, -1:]), axis=2)
    calm = (np.maximum(dx, dy) < step) & opaque
    _, labels, stats, _ = cv2.connectedComponentsWithStats(calm.astype(np.uint8), connectivity=4)
    keep = stats[:, cv2.CC_STAT_AREA] >= 24
    keep[0] = False
    seeds = np.where(keep[labels], labels, 0)
    if not seeds.any():
        return np.where(opaque, 1, 0).astype(np.int32)
    # Every pixel of an edge goes to the neighboring area whose color it is closest to
    near = ndimage.distance_transform_edt(seeds == 0, return_distances=False, return_indices=True)
    out = seeds[near[0], near[1]]
    out[~opaque] = 0
    # Thin strokes have no calm middle and went to the area around them: whatever differs clearly from it is an own area
    n = out.max() + 1
    size = np.maximum(np.bincount(out.ravel(), minlength=n), 1)
    blur = np.empty_like(lab)
    weight = (seeds > 0).astype(np.float32)
    total = cv2.GaussianBlur(weight, (0, 0), 14)
    for c in range(3):
        mean = np.bincount(out.ravel(), lab[..., c].ravel(), n) / size
        # local color of the area where there is one, else its mean
        away = np.where(seeds > 0, lab[..., c] - mean[seeds], 0).astype(np.float32)
        blur[..., c] = mean[out] + cv2.GaussianBlur(away, (0, 0), 14) / np.maximum(total, 0.05)
    strange = (np.linalg.norm(lab - blur, axis=2) > 24) & (seeds == 0) & opaque
    _, extra, stats, _ = cv2.connectedComponentsWithStats(strange.astype(np.uint8), connectivity=8)
    inner = ndimage.distance_transform_edt(strange)
    deep = ndimage.maximum(inner, extra, np.arange(len(stats))) if len(stats) > 1 else np.zeros(1)
    # An edge between two areas is also strange, but it hugs both of them and is only a pixel or two thin
    for i in range(1, len(stats)):
        x, y, w, h, count = stats[i]
        if count < 14 or deep[i] < 1.0:
            continue
        box = (slice(max(y - 2, 0), y + h + 2), slice(max(x - 2, 0), x + w + 2))
        mine = extra[box] == i
        around = (cv2.dilate(mine.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0) & ~mine
        hosts = np.bincount(out[box][around])
        if hosts.max() > 0.72 * hosts.sum() and out[box][around].size:
            out[box][mine] = n + i
    out = renumber(out)
    return out if (~opaque).any() else out + 1


class Map:
    """Areas with their color, size and neighbors."""

    def __init__(self, labels: np.ndarray, lab: np.ndarray):
        self.labels, self.lab = labels, lab
        self.refresh()

    def refresh(self) -> None:
        n = self.labels.max() + 1
        flat = self.labels.ravel()
        self.size = np.bincount(flat, minlength=n).astype(np.float64)
        sums = np.stack([np.bincount(flat, self.lab[..., c].ravel(), n) for c in range(3)], 1)
        self.mean = sums / np.maximum(self.size, 1)[:, None]
        pairs, jumps = [], []
        for a, b, la, lb in (
            (self.labels[:-3], self.labels[3:], self.lab[:-3], self.lab[3:]),
            (self.labels[:, :-3], self.labels[:, 3:], self.lab[:, :-3], self.lab[:, 3:]),
        ):
            edge = a != b
            pairs.append(np.stack([a[edge], b[edge]], 1))
            jumps.append(np.linalg.norm(la[edge] - lb[edge], axis=1))
        pairs, jumps = np.concatenate(pairs), np.concatenate(jumps)
        pairs.sort(1)
        key = pairs[:, 0].astype(np.int64) * n + pairs[:, 1]
        keys, inverse, count = np.unique(key, return_inverse=True, return_counts=True)
        jump = np.bincount(inverse, jumps) / np.maximum(count, 1)
        # Three rows are compared, so a border is counted about three times
        self.border = {(int(k // n), int(k % n)): (c / 3, j) for k, c, j in zip(keys, count, jump)}

    def neighbours(self, a: int) -> dict[int, float]:
        return {(y if x == a else x): c for (x, y), (c, _) in self.border.items() if a in (x, y)}

    def join(self, small: float, contrast: float) -> None:
        """Join tiny areas and neighbors without a real color step."""
        for _ in range(12):
            parent = np.arange(len(self.size))
            touched: set[int] = set()
            todo = []
            # A small area that lies alone on one other and stands out from it is a letter or a dot
            around: dict[int, dict[int, int]] = {}
            for (a, b), (count, _) in self.border.items():
                for own, other in ((a, b), (b, a)):
                    if small * 0.25 <= self.size[own] < small:
                        around.setdefault(own, {})[other] = count
            alone = set()
            for own, near in around.items():
                other = max(near, key=near.get)
                if near[other] > 0.85 * sum(near.values()) and np.linalg.norm(self.mean[own] - self.mean[other]) > 32:
                    alone.add(own)
            for (a, b), (count, jump) in self.border.items():
                if a == 0 and self.has_outside:
                    continue
                difference = np.linalg.norm(self.mean[a] - self.mean[b])
                little = min(self.size[a], self.size[b])
                if little < small and not (a in alone or b in alone):
                    todo.append((difference + 1 / max(count, 1), a, b))
                elif min(difference, jump) < contrast:
                    todo.append((difference - 100, a, b))
            for _, a, b in sorted(todo):
                if a in touched or b in touched:
                    continue
                parent[max(a, b)] = min(a, b)
                touched |= {a, b}
            if not touched:
                return
            _, new = np.unique(parent, return_inverse=True)
            self.labels = new[self.labels].astype(np.int32)
            if not self.has_outside:
                self.labels += 1 - self.labels.min()
            self.refresh()

    has_outside = False


def filled(mask: np.ndarray) -> np.ndarray:
    return ndimage.binary_fill_holes(mask)


def solidity(mask: np.ndarray) -> float:
    contours, _ = cv2.findContours(mask.astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    if not contours:
        return 0.0
    hull = cv2.contourArea(cv2.convexHull(np.vstack(contours)))
    return float(mask.sum() / hull) if hull else 0.0


def is_plate(mask: np.ndarray, least: float) -> bool:
    """A disc or a square with round corners, in the middle of the picture."""
    solid = filled(mask)
    share = solid.mean()
    if share < least:
        return False
    ys, xs = np.where(solid)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    h, w = y1 - y0, x1 - x0
    if not 0.86 < w / h < 1.16 or abs((y0 + y1) / 2 / WORK - 0.5) > 0.09 or abs((x0 + x1) / 2 / WORK - 0.5) > 0.09:
        return False
    shape = cv2.resize(solid[y0:y1, x0:x1].astype(np.float32), (128, 128), interpolation=cv2.INTER_AREA)
    # |x|^n + |y|^n < 1 runs from the disc (n = 2) to the full square
    axis = np.abs(np.linspace(-1, 1, 128) * (127 / 128))
    best = 0.0
    for power in (2.0, 2.5, 3.2, 4.2, 6.0, 10.0, 40.0):
        ideal = (axis[None, :] ** power + axis[:, None] ** power <= 1).astype(np.float32)
        best = max(best, float(np.minimum(shape, ideal).sum() / np.maximum(shape, ideal).sum()))
    return best > 0.962


def is_ring(outer: np.ndarray, inner: np.ndarray) -> bool:
    """The inside repeats the outside in small: a ring or a frame, not a plate with a logo."""
    if not inner.any():
        return False
    pictures = []
    for mask in (outer, inner):
        ys, xs = np.where(mask)
        part = mask[ys.min():ys.max() + 1, xs.min():xs.max() + 1].astype(np.float32)
        pictures.append(cv2.resize(part, (96, 96), interpolation=cv2.INTER_AREA))
        pictures.append(((ys.min() + ys.max()) / 2, (xs.min() + xs.max()) / 2, np.ptp(ys) + 1, np.ptp(xs) + 1))
    a, (ay, ax, ah, aw), b, (by, bx, bh, bw) = pictures
    alike = float(np.minimum(a, b).sum() / np.maximum(a, b).sum())
    centred = abs(ay - by) < 0.12 * ah and abs(ax - bx) < 0.12 * aw
    return bool(alike > 0.86 and centred and abs(np.log((aw / ah) / (bw / bh))) < 0.22)


def smooth(mask: np.ndarray, size: int) -> np.ndarray:
    """A hard mask scaled up with clean, soft edges."""
    big = cv2.resize(mask.astype(np.float32), (size, size), interpolation=cv2.INTER_CUBIC)
    k = size / mask.shape[0]
    big = cv2.GaussianBlur(big, (0, 0), 0.75 * k)
    return np.clip((big - 0.5) * 2.2 + 0.5, 0, 1)


def ground_model(rgb: np.ndarray, ground: np.ndarray) -> np.ndarray:
    """The ground as if nothing lay on it: a smooth surface through its visible pixels, per channel."""
    yy, xx = np.mgrid[-1:1:WORK * 1j, -1:1:WORK * 1j].astype(np.float32)
    terms = np.stack([np.ones_like(xx), xx, yy, xx * yy, xx**2, yy**2], -1)
    points = np.argwhere(ground)
    if len(points) > 6000:
        points = points[np.linspace(0, len(points) - 1, 6000).astype(int)]
    a = terms[points[:, 0], points[:, 1]]
    b = rgb[points[:, 0], points[:, 1]]
    for _ in range(3):
        fit, *_ = np.linalg.lstsq(a, b, rcond=None)
        error = np.abs(a @ fit - b).max(1)
        good = error < max(np.percentile(error, 85), 3)
        a, b = a[good], b[good]
    return np.clip(terms @ fit, 0, 255)


def without_badges(on: np.ndarray, body: np.ndarray) -> np.ndarray:
    """Leaves out ribbons, badges ("2026", "PRO", "+") and flags that hang at the rim of the icon beside the logo."""
    near = cv2.dilate(on.astype(np.uint8), np.ones((11, 11), np.uint8))
    count, groups = cv2.connectedComponents(near, connectivity=8)
    if count < 3:
        return on
    ys, xs = np.where(body)
    room = 0.022 * WORK
    area = np.bincount(groups[on], minlength=count).astype(np.float64)
    edge = body & ~(cv2.erode(np.pad(body, 1).astype(np.uint8), np.ones((9, 9), np.uint8)) > 0)[1:-1, 1:-1]
    beyond = np.bincount(groups[on & (edge | ~body)], minlength=count)
    sides = np.zeros(count, int)
    for i, box in enumerate(ndimage.find_objects(np.where(on, groups, 0), max_label=count - 1), 1):
        if box:
            sides[i] = sum((box[1].start < xs.min() + room, box[0].start < ys.min() + room, box[1].stop > xs.max() - room, box[0].stop > ys.max() - room))
    free = [i for i in range(1, count) if sides[i] < 2 and beyond[i] < 30]
    if not free:
        return on
    main = max(free, key=lambda i: area[i])
    hanging = [i for i in range(1, count) if i != main and (sides[i] >= 2 or (beyond[i] >= 30 and area[i] < 0.35 * area[main]))]
    if not hanging or len(hanging) > 2 or area[hanging].sum() > 1.4 * area[main]:
        return on
    return on & ~np.isin(groups, hanging)


def without_outlines(m: Map, white: np.ndarray, opaque: np.ndarray, ground: np.ndarray | None) -> np.ndarray | None:
    """Light shapes with a dark line around them, a white ghost with a black rim for example. The line alone would be a thin,
    empty outline, so what it encloses is the logo, and the lines in it are gaps. None if there is no such shape.

    ground: the color below the logo in Lab, None if there is nothing below it.
    """
    on = white[m.labels] & opaque
    count, parts = cv2.connectedComponents(on.astype(np.uint8), connectivity=8)
    united = filled(on).sum()
    out = white.copy()
    found = False
    for i in range(1, count):
        line = parts == i
        whole = filled(line)
        inside = whole & ~line & opaque
        if whole.sum() < 0.12 * united or inside.sum() < 0.45 * whole.sum():
            continue
        thick = ndimage.distance_transform_edt(line)
        width = 2 * float(np.median(thick[line & (thick >= ndimage.maximum_filter(thick, 5))]))
        if width > 0.12 * np.sqrt(whole.sum()) or (thick > width).sum() > 0.02 * whole.sum():
            continue        # too wide for a line, or it has solid parts of its own
        members = [a for a in np.unique(m.labels[inside]) if a and not white[a]]
        body = [a for a in members if ground is None or np.linalg.norm(m.mean[a] - ground) > 14]
        for a in members:
            near = m.neighbours(a)
            if a not in body and near:
                main = max(near, key=near.get)
                if main in body and np.linalg.norm(m.mean[a] - m.mean[main]) < 16:
                    body.append(a)      # its shaded side
        light = np.isin(m.labels, body) & inside
        lines = [a for a in np.unique(m.labels[line]) if a]
        if light.sum() < 0.6 * inside.sum() or np.average(m.mean[body][:, 0], weights=m.size[body]) < np.average(m.mean[lines][:, 0], weights=m.size[lines]) + 12:
            continue
        out[np.unique(m.labels[whole])] = False
        out[body] = True
        found = True
    out[0] = False
    return out if found else None


def core(solid: np.ndarray) -> np.ndarray:
    """The logo without tiny pieces beside it, which would make it look small and out of the middle: sparkles, or the holes of
    letters that were left out with their plate."""
    if not solid.any():
        return solid
    ys, xs = np.where(solid)
    size = max(np.ptp(ys), np.ptp(xs)) + 1
    # Letters of a word and parts of a sign belong together
    reach = max(3, round(0.05 * size)) | 1
    near = cv2.dilate(solid.astype(np.uint8), cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (reach, reach)))
    count, groups = cv2.connectedComponents(near, connectivity=8)
    if count < 3:
        return solid
    area = np.bincount(groups[solid], minlength=count) / solid.sum()
    boxes = ndimage.find_objects(np.where(solid, groups, 0), count)
    big = [i for i in range(1, count) if area[i] >= 0.03]
    if not big or len(big) == count - 1:
        return solid
    y0, y1 = min(boxes[i - 1][0].start for i in big), max(boxes[i - 1][0].stop for i in big)
    x0, x1 = min(boxes[i - 1][1].start for i in big), max(boxes[i - 1][1].stop for i in big)
    away = cv2.distanceTransform((~np.isin(groups, big)).astype(np.uint8), cv2.DIST_L2, 5)
    beside = []
    for i in range(1, count):
        box = boxes[i - 1]
        if i in big or area[i] >= 0.025:
            continue
        y, x = (box[0].start + box[0].stop) / 2, (box[1].start + box[1].stop) / 2
        # The dot of an i is close to its letter
        if (x < x0 or x > x1 or y < y0 or y > y1) and away[box][groups[box] == i].min() > 1.2 * max(s.stop - s.start for s in box):
            beside.append(i)
    if not beside:
        return solid
    spots = solid & np.isin(groups, beside)
    # Three or more of one size are meant: the rays of a sun, the dots of Threema
    parts = [cv2.connectedComponentsWithStats(part.astype(np.uint8), connectivity=8)[2][1:, cv2.CC_STAT_AREA] / solid.sum()
             for part in (spots, solid & ~np.isin(groups, big))]
    usual = np.median(parts[0])
    if usual > 0.004 and ((parts[1] > 0.7 * usual) & (parts[1] < 1.4 * usual)).sum() >= 3:
        return solid
    return solid & ~spots


OPTICAL = 80.0      # root of the area a logo spans (its convex hull), on the 208 px canvas
FULL = 0.76         # how much of its box a logo has to span for that. A triangle spans half of it: its corners reach far out, and
                    # with the same area it looks much larger than a circle. So it gets smaller by as much as is missing
LONGEST = 111.0     # but never wider or higher than this
FARTHEST = 74.0     # and never further from the middle
AT_RIM = (60.0, 135.0)      # optical sizes at which a logo that runs out of its icon does the same here
CENTRED = 4.5       # how far off its visual middle a logo may be in the original icon and still count as centerd


def weight_middle(weight: np.ndarray) -> np.ndarray:
    """The point around which a weight lies evenly (x, y).

    Weight counts less the further out it is, so a thin flap, an antenna or a tail hardly moves the point: about what the
    program visual-center of javierbyte does (sum of weight * sqrt(1 - distance / size) as large as possible).
    """
    h, w = weight.shape
    y, x = np.mgrid[:h, :w].reshape(2, -1) + 0.5
    weight = weight.ravel().astype(np.float64)
    far = 1.25 * np.hypot(h, w)
    cx, cy = np.average(x, weights=weight), np.average(y, weights=weight)
    for _ in range(40):
        d = np.maximum(np.hypot(x - cx, y - cy), 0.7)
        g = weight / (d * np.sqrt(np.maximum(1 - d / far, 0.05)))
        nx, ny = (g * x).sum() / g.sum(), (g * y).sum() / g.sum()
        moved, cx, cy = np.hypot(nx - cx, ny - cy), nx, ny
        if moved < 0.01:
            break
    return np.array([cx, cy])


def round_part(outline: np.ndarray) -> tuple[np.ndarray, float, float, float] | None:
    """The largest circle that much of an outline follows: (middle, radius, share of the circle that is there, share of it
    that is drawn as a line). Letters touch a circle in many places, but only a ring or a disc runs along it."""
    step = max(1, len(outline) // 320)
    points = outline[::step, 0, :].astype(np.float64)
    if len(points) < 24:
        return None
    size = np.ptp(points, axis=0).max()
    pick = np.random.default_rng(1).integers(0, len(points), (260, 3))
    a, b, c = points[pick[:, 0]], points[pick[:, 1]], points[pick[:, 2]]
    ab, ac = b - a, c - a
    cross = 2 * (ab[:, 0] * ac[:, 1] - ab[:, 1] * ac[:, 0])
    good = np.abs(cross) > 0.05 * size * size
    if not good.any():
        return None
    a, ab, ac, cross = a[good], ab[good], ac[good], cross[good]
    ab2, ac2 = (ab ** 2).sum(1), (ac ** 2).sum(1)
    middle = a + np.stack([ac[:, 1] * ab2 - ab[:, 1] * ac2, ab[:, 0] * ac2 - ac[:, 0] * ab2], 1) / cross[:, None]
    radius = np.linalg.norm(middle - a, axis=1)
    fits = (radius > 0.24 * size) & (radius < 0.56 * size)
    middle, radius = middle[fits], radius[fits]
    if not len(middle):
        return None
    away = points[None] - middle[:, None]
    near = np.abs(np.linalg.norm(away, axis=2) - radius[:, None]) < 0.018 * size
    sector = ((np.arctan2(away[..., 1], away[..., 0]) + np.pi) / (2 * np.pi) * 24).astype(int) % 24
    there = np.stack([(near & (sector == s)).any(1) for s in range(24)], 1).sum(1) / 24
    best = int(np.argmax(there * (0.6 + radius / size)))
    on = points[near[best]]
    # A little more exact with all points that lie on it
    left = np.c_[2 * on, np.ones(len(on))]
    solved = np.linalg.lstsq(left, (on ** 2).sum(1), rcond=None)[0]
    centre = solved[:2]
    in_sector = np.bincount(sector[best][near[best]], minlength=24) * step
    drawn = float((in_sector > 0.55 * 2 * np.pi * radius[best] / 24).mean())
    return centre, float(np.sqrt(max(solved[2] + centre @ centre, 0))), float(there[best]), drawn


def middles(solid: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """(where the eye sees the middle of a logo, all points that can pass for it), as x, y in px.

    There is no one rule for it. A triangle is centerd by its weight, an open ring or a pie by its circle, a word by its
    outline, a sign with a small mark beside it by the sign.
    """
    ys, xs = np.where(solid)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    part = solid[y0:y1, x0:x1]
    k = min(1.0, 96 / max(part.shape))
    small = cv2.resize(part.astype(np.float32), None, fx=k, fy=k, interpolation=cv2.INTER_AREA)
    h, w = small.shape
    # A closed outline, also one with a small opening, is seen as an area
    room = max(h, w) // 4
    padded = np.pad(small > 0.4, room)
    reach = max(3, round(0.17 * max(h, w))) | 1
    disc = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (reach, reach))
    closed = filled(cv2.morphologyEx(padded.astype(np.uint8), cv2.MORPH_CLOSE, disc) > 0)[room:-room or None, room:-room or None]
    weight = (small + closed) / 2
    heavy = weight_middle(weight)
    box = np.array([w / 2, h / 2])
    contours, _ = cv2.findContours((small > 0.4).astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    points = [box, heavy]
    if contours:
        outline = np.vstack(contours)
        (ex, ey), _ = cv2.minEnclosingCircle(outline)
        points.append(np.array([ex + 0.5, ey + 0.5]))
        moments = cv2.moments(cv2.convexHull(outline))
        if moments["m00"] > 0:
            points.append(np.array([moments["m10"], moments["m01"]]) / moments["m00"] + 0.5)
        # The main piece, when the rest is only something small beside it
        count, parts, stats, _ = cv2.connectedComponentsWithStats((closed & (small > 0.1)).astype(np.uint8), connectivity=8)
        if count > 2:
            main = 1 + int(np.argmax([(closed & (parts == i)).sum() for i in range(1, count)]))
            piece = filled(parts == main)
            if piece.sum() > 0.6 * closed.sum():
                x, y, pw, ph = stats[main][:4]
                points += [np.array([x + pw / 2, y + ph / 2]), weight_middle(piece.astype(np.float32))]
    seen = box * 0.35 + heavy * 0.65
    if contours:
        found = round_part(np.vstack(contours))
        if found and found[2] >= 0.4:
            # A round sign is centerd by its circle, whatever sticks out of it or is missing in it
            points.append(found[0] + 0.5)
            ys, xs = np.where(closed)
            inside = (np.hypot(xs - found[0][0], ys - found[0][1]) < 1.05 * found[1]).mean() if len(ys) else 0
            if found[1] > 0.34 * max(h, w) and found[3] >= 0.6 and inside > 0.85:
                seen = found[0] + 0.5
    scale = np.array([part.shape[1] / w, part.shape[0] / h])
    corner = np.array([x0, y0])
    return seen * scale + corner, np.array(points) * scale + corner


def off_middle(point: np.ndarray, points: np.ndarray) -> float:
    """How far a point lies outside of what the points enclose."""
    hull = cv2.convexHull(points.astype(np.float32))
    if len(hull) < 3:
        a, b = points.min(0), points.max(0)
        return float(np.linalg.norm(point - np.clip(point, a, b)))
    return max(0.0, -float(cv2.pointPolygonTest(hull, (float(point[0]), float(point[1])), True)))


def cuts_letters(solid: np.ndarray, middle: tuple[float, float], radius: float) -> bool:
    """Would the circle cut something off a word or another logo of several parts? The icons of the stores are square."""
    _, labels, stats, _ = cv2.connectedComponentsWithStats(solid.astype(np.uint8), connectivity=8)
    parts = [i for i in range(1, len(stats)) if stats[i, cv2.CC_STAT_AREA] > 0.02 * solid.sum()]
    if len(parts) < 4:
        return False
    ys, xs = np.nonzero(solid)
    outside = labels[ys, xs][np.hypot(xs + 0.5 - middle[0], ys + 0.5 - middle[1]) > radius]
    gone = np.bincount(outside, minlength=len(stats))
    return max(gone[i] / stats[i, cv2.CC_STAT_AREA] for i in parts) >= (0.02 if len(parts) >= 6 else 0.045)


def pointed(hull: np.ndarray) -> float:
    """1 for round and square logos, less for those with far corners, such as a triangle (0.75: as wide as a circle)."""
    area = cv2.contourArea(hull)
    _, _, w, h = cv2.boundingRect(hull)
    a, b = cv2.minAreaRect(hull)[1]
    # The upright box and the tightest one: a long logo that lies askew is not a pointed one
    return min(1.0, max(0.75, float(np.sqrt(area / max(w * h, 1) * area / max(a * b, 1))) / FULL))


def settled(mask: np.ndarray) -> np.ndarray:
    """The size of today for a logo that place() has put on its canvas before pointed logos got smaller."""
    contours, _ = cv2.findContours((mask > 0.5).astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    if not contours:
        return mask
    hull = cv2.convexHull(np.vstack(contours)[:, 0, :])
    n = mask.shape[0]
    far = pointed(hull)
    scale = OPTICAL * far / (np.sqrt(max(cv2.contourArea(hull), 1.0)) * UNIT / n)
    at_rim = np.linalg.norm(hull[:, 0, :] + 0.5 - n / 2, axis=1).max() * UNIT / n > FARTHEST + 2
    if at_rim or far > 0.98 or scale > 0.97:
        return mask
    shift = n / 2 * (1 - scale) + (scale - 1) / 2
    matrix = np.array([[scale, 0, shift], [0, scale, shift]], np.float32)
    small = cv2.warpAffine(cv2.GaussianBlur(mask.astype(np.float32), (0, 0), 0.4 / scale), matrix, (n, n), flags=cv2.INTER_AREA)
    return redraw.redraw(np.clip(small, 0, 1))[0]


def place(mask: np.ndarray, middle: tuple[float, float] | None = None, side: float | None = None,
          open_rim: bool = False, letters: bool = True) -> tuple[np.ndarray, dict]:
    """Give a logo the same optical size as all others and center it by eye, not by its outline.

    middle: the middle of the original icon in the mask (x, y in px). Is the logo visually centerd there, it keeps exactly
    that place: designers center by eye, a flap at one side does not move a round logo. Otherwise it is centerd here.
    side: how wide the original icon is in the mask. open_rim: the logo runs out of the original icon, like the f of
    Facebook; it does the same here if its size fits in with the others. letters: but not if the circle cuts off letters.
    """
    solid = mask > 0.5
    ys, xs = np.where(solid)
    kept = core(redraw.without_small_text(solid, LONGEST / (max(np.ptp(ys), np.ptp(xs)) + 1)))
    if kept is not solid:
        near = cv2.dilate(kept.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0
        mask, solid = np.where(near, mask, 0), kept
    ys, xs = np.where(solid)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    h, w = y1 - y0, x1 - x0
    contours, _ = cv2.findContours(solid.astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    hull = cv2.convexHull(np.vstack(contours)[:, 0, :])
    spanned = np.sqrt(max(cv2.contourArea(hull), 1.0))
    points = hull[:, 0, :].astype(np.float64) + 0.5
    size = min(OPTICAL * pointed(hull) / spanned, LONGEST / max(w, h))
    box = np.array([(x0 + x1) / 2, (y0 + y1) / 2])
    centre, candidates = middles(solid)
    natural = 2 * 88.2 / side if side else 0
    at_rim = bool(open_rim and middle is not None and AT_RIM[0] <= spanned * natural <= AT_RIM[1])
    if at_rim and letters and cuts_letters(solid, middle, 88.2 / natural):
        at_rim = False
    off = 0.0
    if middle is not None:
        original = np.array(middle, np.float64)
        off = off_middle(original, candidates) * size
        if at_rim or off <= CENTRED:
            centre = original
    if at_rim:
        size = natural
    else:
        reach = np.linalg.norm(points - centre, axis=1).max()
        if FARTHEST / reach < 0.9 * size:
            # A long part at one side: a little nearer to the middle of the outline, so that the logo does not get small
            for step in range(1, 11):
                centre = centre + (box - centre) * step / 10
                reach = np.linalg.norm(points - centre, axis=1).max()
                if FARTHEST / reach >= 0.9 * size:
                    break
        size = min(size, FARTHEST / reach)
    cx, cy = centre
    k = MASTER / UNIT * size
    matrix = np.array([[k, 0, MASTER / 2 - cx * k], [0, k, MASTER / 2 - cy * k]], np.float32)
    # warpAffine speaks of pixel centers
    matrix[:, 2] += (k - 1) / 2
    source = mask.astype(np.float32)
    if k < 1:
        source = cv2.GaussianBlur(source, (0, 0), 0.4 / k)
    out = np.clip(cv2.warpAffine(source, matrix, (MASTER, MASTER), flags=cv2.INTER_CUBIC if k > 1 else cv2.INTER_AREA), 0, 1)
    out, lost = redraw.redraw(out)
    specks = (out > 0.5) & ~core(out > 0.5)
    if specks.any():
        # Pieces that have become specks only now
        specks = cv2.dilate(specks.astype(np.uint8), np.ones((9, 9), np.uint8))
        there = cv2.warpAffine(specks, matrix, mask.shape[::-1], flags=cv2.INTER_NEAREST | cv2.WARP_INVERSE_MAP) > 0
        if (solid & there).any():
            return place(np.where(there, 0, mask), middle, side, open_rim, letters)
    if at_rim:
        axis = np.arange(MASTER) + 0.5 - MASTER / 2
        out = out * np.clip(88.2 * MASTER / UNIT - np.hypot(axis[None], axis[:, None]) + 0.5, 0, 1)
    return out, {"w": w * size, "h": h * size, "k": k, "off": off, "at_rim": at_rim, "lost": lost}


def simpler(mask: np.ndarray, level: int) -> np.ndarray:
    """A finished logo (1024 px) with fewer details. level 1 to 3: the smallest part, hole or gap that stays gets larger."""
    unit = MASTER / UNIT
    least = (5.0, 7.5, 10.5)[level - 1] * unit
    solid = (mask > 0.5).astype(np.uint8)
    if not solid.any():
        return mask

    def disc(share: float) -> np.ndarray:
        r = max(1, round(share * least))
        return cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * r + 1, 2 * r + 1))

    lines = redraw._thin(solid > 0, 0.8 * least).sum() / solid.sum() > 0.55
    at_rim = np.linalg.norm(np.argwhere(solid) - MASTER / 2, axis=1).max() / unit > FARTHEST + 2
    if lines:
        # A line drawing: stronger lines, then the gaps between them close
        solid = cv2.morphologyEx(cv2.dilate(solid, disc(0.10)), cv2.MORPH_CLOSE, disc(0.30))
    else:
        solid = cv2.morphologyEx(solid, cv2.MORPH_CLOSE, disc(0.20))
        opened = cv2.morphologyEx(solid, cv2.MORPH_OPEN, disc(0.27))
        solid = opened if opened.sum() > 0.6 * solid.sum() else solid
    count, parts, stats, _ = cv2.connectedComponentsWithStats(1 - solid, connectivity=4)
    small = [i for i in range(1, count) if stats[i, cv2.CC_STAT_AREA] < least ** 2]
    solid[np.isin(parts, small)] = 1
    count, parts, stats, _ = cv2.connectedComponentsWithStats(solid, connectivity=8)
    largest = stats[1:, cv2.CC_STAT_AREA].max(initial=0)
    small = [i for i in range(1, count) if stats[i, cv2.CC_STAT_AREA] < min(0.9 * least ** 2, 0.12 * largest)]
    solid[np.isin(parts, small)] = 0
    soft = cv2.GaussianBlur(solid.astype(np.float32), (0, 0), 0.16 * least)
    out = redraw.redraw(np.clip((soft - 0.5) * 5 + 0.5, 0, 1))[0]
    return out if at_rim or not (out > 0.5).any() else place(out, (MASTER / 2, MASTER / 2))[0]


def cut(picture: Image.Image, plates: int = 3, keep: int | None = None, hard_edges: bool = False, letters: bool = True, bodies: bool = True) -> Cut:
    """plates: how many plates below the logo are taken away. keep: only the largest pieces of the logo. letters: see place.
    bodies: see without_outlines."""
    rgb, alpha = prepare(picture)
    opaque = alpha > 0.5
    total = WORK * WORK
    doubts: list[str] = []
    info: dict = {}
    if opaque.mean() < 0.02:
        return Cut(None, colours.neutral(), ["empty"], info)
    calm = cv2.bilateralFilter(rgb, 5, 12, 2)
    lab = to_lab(calm)
    outside = ~opaque
    see_through = outside.mean() > 0.012

    m = Map(areas(lab, opaque, 2.6), lab)
    m.has_outside = bool(see_through)
    m.join(total * 0.0004, 7.0)
    n = len(m.size)
    info["areas"] = int((m.size[1:] > total * 0.001).sum())

    # Ground: what touches the rim. With see-through corners the plate comes next.
    is_ground = np.zeros(n, bool)
    rim = np.zeros((WORK, WORK), bool)
    rim[:3], rim[-3:], rim[:, :3], rim[:, -3:] = True, True, True, True
    if see_through:
        is_ground[0] = True
    else:
        length = 4.0 * WORK * 3
        for a, count in enumerate(np.bincount(m.labels[rim], minlength=n)):
            # Logos may run over the rim, the ground takes most of it
            if count > length * 0.2:
                is_ground[a] = True
        if not is_ground.any():
            is_ground[np.bincount(m.labels[rim], minlength=n).argmax()] = True

        on_rim = np.bincount(m.labels[rim], minlength=n)
        if is_ground.sum() > 1:
            left = sum(m.size[a] for a in range(1, n) if not is_ground[a] and m.size[a] > total * 0.0004)
            if left < total * 0.03:
                is_ground[:] = False
                is_ground[on_rim.argmax()] = True
                info["rim_logo"] = True

    ground_rgb = None

    def mean_rgb(area_mask: np.ndarray) -> np.ndarray:
        return np.median(rgb[area_mask & (alpha > 0.95)], axis=0) if (area_mask & (alpha > 0.95)).any() else rgb[area_mask].mean(0)

    if not see_through:
        ground_rgb = mean_rgb(is_ground[m.labels])

    first_areas = np.flatnonzero(is_ground)
    grounds = []
    body = np.ones((WORK, WORK), bool)      # the icon itself: the picture, or the largest plate in it
    if ground_rgb is not None:
        grounds.append(ground_rgb)
    for _ in range(plates):
        rest = ~is_ground[m.labels]
        if not rest.any():
            break
        united = filled(rest)
        candidates = [a for a in range(1, n) if not is_ground[a]]
        if not candidates or not is_plate(united, 0.2 if grounds else 0.12):
            break
        touching = {a: sum(c for b, c in m.neighbours(a).items() if is_ground[b]) for a in candidates}
        around = sum(touching.values()) or 1
        plate = [a for a in candidates if touching[a] > 0.15 * around]
        if not 1 <= len(plate) <= 3 or sum(touching[a] for a in plate) < 0.75 * around:
            break
        base = np.isin(m.labels, plate)
        main = max(plate, key=lambda a: m.size[a])
        # On the plate there has to be something with a clear color of its own
        inside = rest & ~base
        far = np.min([np.linalg.norm(m.mean - m.mean[a], axis=1) for a in plate], axis=0) > 14
        inside &= far[m.labels]
        first = not grounds
        if inside.sum() < united.sum() * (0.02 if first else 0.05):
            break
        if not first and base.sum() < united.sum() * 0.35:
            break
        if not first and is_ring(united, filled(inside)):
            break
        for a in plate:
            is_ground[a] = True
        if united.sum() > total * 0.3:
            body = united
        grounds.append(mean_rgb(m.labels == main))
        info["plates"] = info.get("plates", 0) + 1

    if not grounds:
        # A free shape on nothing: the shape is the logo
        grounds.append(np.array([255.0, 255.0, 255.0]))
        info["free"] = True

    ground_rgb = grounds[-1]
    last = lab_of(grounds[-1])

    # Decoration in nearly the color of the ground (patterns, hard long shadows) belongs to the ground
    contrast = np.linalg.norm(m.mean - last, axis=1)
    contrast[is_ground] = 0
    seen = [a for a in range(1, n) if not is_ground[a] and m.size[a] > total * 0.0004]
    if not seen:
        return Cut(None, colours.flat(ground_rgb), ["no logo"], info)
    strongest = np.percentile(np.repeat(contrast[seen], np.maximum((m.size[seen] / 100).astype(int), 1)), 90)
    for a in seen:
        near = m.neighbours(a)
        on_ground = sum(c for b, c in near.items() if is_ground[b]) / max(sum(near.values()), 1)
        same_hue = np.linalg.norm(m.mean[a][1:] - last[1:]) < 14 + 0.25 * chroma(last)
        darker = m.mean[a][0] < last[0]
        if contrast[a] < 9 or (contrast[a] < 0.34 * strongest and on_ground > 0.3 and same_hue and (darker or contrast[a] < 14)):
            is_ground[a] = True
    seen = [a for a in seen if not is_ground[a]]
    if not seen:
        return Cut(None, colours.flat(ground_rgb), ["no logo"], info)

    # White or hole
    near_all = {a: m.neighbours(a) for a in seen}
    white = np.zeros(n, bool)
    undecided = []
    for a in seen:
        near = near_all[a]
        whole = max(sum(near.values()), 1)
        ground_share = sum(c for b, c in near.items() if is_ground[b]) / whole
        if ground_share > 0.12:
            white[a] = True
        else:
            undecided.append(a)
    for _ in range(8):
        left = []
        for a in undecided:
            known = {b: c for b, c in near_all[a].items() if b not in undecided}
            if not known:
                left.append(a)
                continue
            main = max(known, key=known.get)
            step = np.linalg.norm(m.mean[a] - m.mean[main])
            white[a] = white[main] if step < 12 else not (white[main] and not is_ground[main])
        if not left or len(left) == len(undecided):
            break
        undecided = left

    enclosed = without_outlines(m, white, opaque, None if info.get("free") else last) if bodies else None
    if enclosed is not None:
        white = enclosed
        info["body"] = True
    on = white[m.labels] & opaque
    # Two white areas of different color side by side: a gap keeps them apart
    gap = np.zeros_like(on)
    big = total * 0.004
    for (a, b), (count, _) in m.border.items():
        if white[a] and white[b] and np.linalg.norm(m.mean[a] - m.mean[b]) > 16 and count > 6:
            if min(m.size[a], m.size[b]) < big:
                continue
            small = a if m.size[a] < m.size[b] else b
            other = m.labels == (b if small == a else a)
            reach = max(2.0, 0.017 * np.sqrt(on.sum()) * 1.3)
            gap |= (m.labels == small) & (ndimage.distance_transform_edt(~other) <= reach)
    on &= ~gap
    info["gaps"] = bool(gap.any())

    # Specks and pinholes
    _, parts, stats, _ = cv2.connectedComponentsWithStats(on.astype(np.uint8), connectivity=8)
    least = max(on.sum() * 0.002, 16)
    corners = []
    side = np.minimum(np.arange(WORK), WORK - 1 - np.arange(WORK)) / WORK
    in_corner = (np.maximum(side[None], side[:, None]) < 0.17) & (np.minimum(side[None], side[:, None]) < 0.13)
    in_corner |= np.minimum(side[None], side[:, None]) < 0.015
    for i in range(1, len(stats)):
        x, y, w, h, size = stats[i]
        if size < least and not (size > 24 and h > 9):
            on[parts == i] = False
        elif min(x, y, WORK - x - w, WORK - y - h) < 0.015 * WORK and in_corner[parts == i].mean() > 0.97:
            corners.append(i)
    if 0 < len(corners) < len(stats) - 1:
        # What a plate with round corners leaves over in the corners of the picture
        on[np.isin(parts, corners)] = False
    on = without_badges(on, body)
    _, parts, stats, _ = cv2.connectedComponentsWithStats((~on).astype(np.uint8), connectivity=4)
    for i in range(1, len(stats)):
        if stats[i, cv2.CC_STAT_AREA] < least * 0.6:
            on[parts == i] = True
    if keep:
        _, parts, stats, _ = cv2.connectedComponentsWithStats(on.astype(np.uint8), connectivity=8)
        order = np.argsort(-stats[1:, cv2.CC_STAT_AREA])[:keep] + 1
        on = np.isin(parts, order)
    if on.sum() < total * 0.002:
        return Cut(None, colours.flat(ground_rgb), ["no logo"], info)

    # Two colors only: take the share of the logo color in each pixel, that keeps thin lines and round edges
    hard = on
    visible_ground = is_ground[m.labels] & opaque
    logo_mean = rgb[on & (alpha > 0.95)] if (on & (alpha > 0.95)).any() else rgb[on]
    one_colour = np.median(logo_mean, axis=0)
    spread = np.linalg.norm(to_lab(logo_mean.reshape(-1, 1, 3))[:, 0] - lab_of(one_colour), axis=1)
    plain_logo = np.percentile(spread, 88) < 9 and not gap.any()
    soft = None
    if plain_logo and not hard_edges and visible_ground.sum() > total * 0.05 and not info.get("free"):
        surface = ground_model(rgb, visible_ground)
        rest = np.abs(surface - rgb).max(-1)[visible_ground]
        if np.percentile(rest, 90) < 14:
            line = one_colour - surface
            share = ((rgb - surface) * line).sum(-1) / np.maximum((line * line).sum(-1), 1)
            soft = np.clip((share - 0.08) / 0.84, 0, 1).astype(np.float32)
            # Only around the logo that was found, so that no decoration comes back
            allowed = cv2.dilate(hard.astype(np.uint8), np.ones((7, 7), np.uint8)) > 0
            soft[~allowed] = 0
            soft[outside] = 0
            info["matted"] = True
    if soft is None and info.get("free") and plain_logo and see_through:
        soft = (alpha * hard).astype(np.float32)
        info["matted"] = True
    if soft is None:
        soft = smooth(hard, WORK * 2)

    # Rating
    contours, _ = cv2.findContours(hard.astype(np.uint8), cv2.RETR_CCOMP, cv2.CHAIN_APPROX_NONE)
    outline = sum(cv2.arcLength(c, True) for c in contours)
    size = np.sqrt(hard.sum())
    info["outline"] = round(float(outline / size), 1)
    pieces = [c for c in stats_of(hard) if c > hard.sum() * 0.004]
    info["pieces"] = len(pieces)
    flat = np.linalg.norm(lab - cv2.GaussianBlur(lab, (0, 0), 6), axis=2)
    info["busy"] = round(float((flat > 5).mean()), 3)
    thick = ndimage.distance_transform_edt(hard)
    info["thick"] = round(float(np.percentile(thick[hard], 90) / size), 3)

    ys, xs = np.where(body)
    k = soft.shape[0] / WORK
    middle = ((xs.min() + xs.max() + 1) / 2 * k, (ys.min() + ys.max() + 1) / 2 * k)
    side = max(np.ptp(xs), np.ptp(ys)) + 1
    # Does the logo run out of the icon?
    framed = np.pad(body, 1)
    edge = body & ~(cv2.erode(framed.astype(np.uint8), np.ones((7, 7), np.uint8)) > 0)[1:-1, 1:-1]
    open_rim = not info.get("free") and (hard & edge).sum() > 0.012 * edge.sum()
    mask, placed = place(soft, middle if not keep else None, side * k, open_rim, letters)
    info.update({k: round(float(v), 2) for k, v in placed.items()})
    disc = np.pi * (88.2 / UNIT * MASTER) ** 2
    info["share"] = round(float(mask.sum() / disc), 3)

    if info["areas"] > 26:
        doubts.append("too many areas")
    if info["outline"] > 34:
        doubts.append("frayed")
    if info["pieces"] > 14:
        doubts.append("many pieces")
    if info["busy"] > 0.42:
        doubts.append("picture")
    if info["share"] < 0.035:
        doubts.append("too thin")
    if info["share"] > 0.36:
        doubts.append("too full")
    if is_plate(hard, 0.0) and info["outline"] < 5.2:
        doubts.append("plain plate")
    if placed["k"] > 9:
        doubts.append("tiny source")
    ys, xs = np.where(hard)
    if not see_through and sum((ys.min() < 2, xs.min() < 2, ys.max() > WORK - 3, xs.max() > WORK - 3)) >= 1:
        if not placed["at_rim"]:
            doubts.append("cut off at the rim")

    logo_area = filled(~is_ground[m.labels] & opaque)
    first_ground = (m.labels == 0) if see_through else np.isin(m.labels, first_areas)
    plates_area = is_ground[m.labels] & opaque & ~first_ground
    field, info["colour"], info["palette"] = colours.circle(rgb, opaque, first_ground & opaque, plates_area, logo_area)
    return Cut(mask, field, doubts, info)


def stats_of(mask: np.ndarray) -> list[int]:
    _, _, stats, _ = cv2.connectedComponentsWithStats(mask.astype(np.uint8), connectivity=8)
    return [int(s) for s in stats[1:, cv2.CC_STAT_AREA]]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("picture", type=Path, help="icon of an app (PNG, WebP, JPEG)")
    parser.add_argument("out", type=Path, help="icon in the look of the pack (.webp)")
    args = parser.parse_args()
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import render

    result = cut(Image.open(args.picture))
    print("colour:", result.info.get("colour"), "doubts:", ", ".join(result.doubts) or "none", result.info)
    if result.mask is None:
        return 1
    render.save(render.draw(result.mask, result.colour), args.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
