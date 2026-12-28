#!/usr/bin/env python3
"""Every logo goes through the same hand: slightly round corners, no ragged edges, no hairlines, no tiny text."""
import cv2
import numpy as np
from scipy import ndimage

UNIT = 1024 / 208           # px of the finished mask per point of the 208 canvas
ROUND = 1.7                 # softness of the corners in points: a square corner gets a radius of about 1.9 times this
FINE = 0.45                 # the same for thin lines and narrow gaps, that would vanish otherwise
LINE = 3.6                  # points a line should be wide
GAP = 2.6                   # points that stay free between two parts
SMALL_TEXT = 10.0           # rows of letters lower than this are left out when there is something else to see


def _pieces(solid: np.ndarray):
    count, parts, stats, middle = cv2.connectedComponentsWithStats(solid.astype(np.uint8), connectivity=8)
    return count, parts, stats, middle


def without_small_text(solid: np.ndarray, scale: float) -> np.ndarray:
    """Leaves out rows of tiny letters and signs like (R). scale: points per px."""
    count, parts, stats, _ = _pieces(solid)
    if count < 4:
        return solid
    x, y, w, h, area = (stats[:, i].astype(np.float64) for i in range(5))
    total = area[1:].sum()
    drop = np.zeros(count, bool)
    small = [i for i in range(1, count) if h[i] * scale < SMALL_TEXT * 1.25 and w[i] * scale < SMALL_TEXT * 4 and area[i] < 0.06 * total]
    left = sorted(small, key=lambda i: x[i])
    while left:
        row = [left.pop(0)]
        grown = True
        while grown:
            grown = False
            top, bottom = min(y[i] for i in row), max(y[i] + h[i] for i in row)
            high = max(h[i] for i in row)
            start, end = min(x[i] for i in row), max(x[i] + w[i] for i in row)
            for i in list(left):
                shared = min(bottom, y[i] + h[i]) - max(top, y[i])
                if shared > 0.45 * min(h[i], bottom - top) and x[i] - end < 1.6 * high and start - x[i] - w[i] < 1.6 * high and h[i] < 2.4 * high:
                    row.append(i)
                    left.remove(i)
                    grown = True
        # Capitals and tall letters of the same word count too: a word stays or goes as a whole
        top, bottom, high = min(y[i] for i in row), max(y[i] + h[i] for i in row), max(h[i] for i in row)
        start, end = min(x[i] for i in row), max(x[i] + w[i] for i in row)
        beside = [i for i in range(1, count) if i not in row and i not in left and h[i] < 2 * high
                  and min(bottom, y[i] + h[i]) - max(top, y[i]) > 0.8 * (bottom - top) and x[i] - end < 0.8 * high and start - x[i] - w[i] < 0.8 * high]
        if beside:
            continue
        tall = max(h[i] for i in row) * scale
        letters = [i for i in row if h[i] * scale > 0.35 * tall]
        wide = (max(x[i] + w[i] for i in row) - min(x[i] for i in row)) * scale
        if len(letters) >= 3 and tall < SMALL_TEXT * 1.25 and np.median([h[i] for i in letters]) * scale < SMALL_TEXT and wide > 1.8 * tall:
            drop[row] = True
        elif len(row) <= 2 and tall < 7.5 and wide < 9 and count > 3:
            # (R) and (TM): a tiny ring at the outside
            i = row[0]
            hole = ndimage.binary_fill_holes(parts[int(y[i]):int(y[i] + h[i]), int(x[i]):int(x[i] + w[i])] == i).sum() / max(area[i], 1)
            if hole > 1.25 and area[row].sum() < 0.03 * total:
                drop[row] = True
    if not drop.any() or area[1:][~drop[1:]].sum() < 0.5 * total:
        return solid
    return solid & ~drop[parts]


def _away(mask: np.ndarray) -> np.ndarray:
    """Distance of every px to the mask."""
    return cv2.distanceTransform((~mask).astype(np.uint8), cv2.DIST_L2, 5) if mask.any() else np.full(mask.shape, 1e6, np.float32)


def _thin(solid: np.ndarray, width: float) -> np.ndarray:
    """What is narrower than width."""
    r = width / 2
    inner = cv2.distanceTransform(solid.astype(np.uint8), cv2.DIST_L2, 5) > r
    return solid & (_away(inner) > r + 0.8)


def stronger(solid: np.ndarray) -> np.ndarray:
    """Hairlines become as wide as LINE, where there is room for it."""
    r = LINE * UNIT / 2
    depth = cv2.distanceTransform(solid.astype(np.uint8), cv2.DIST_L2, 5)
    thin = solid & (_away(depth > r) > r + 0.8)
    if not thin.any():
        return solid
    room = _away(solid)
    # Px in gaps that would become too narrow stay free
    close = ~solid & (_away(room > (GAP / 2 + LINE / 4) * UNIT) > (GAP / 2 + LINE / 4) * UNIT)
    out = solid.copy()
    count, parts, stats, _ = _pieces(thin)
    for i in range(1, count):
        x, y, w, h, area = stats[i]
        if area < (LINE * UNIT) ** 2 * 0.25 or max(w, h) < 1.6 * LINE * UNIT:
            continue            # the tip of a corner, not a line
        part = parts[y:y + h, x:x + w] == i
        half = float(np.percentile(depth[y:y + h, x:x + w][part], 88))
        more = min(r - half, 1.3 * UNIT)
        if more < 0.6:
            continue
        m = int(more) + 2
        y0, x0 = max(y - m, 0), max(x - m, 0)
        window = np.zeros((min(y + h + m, solid.shape[0]) - y0, min(x + w + m, solid.shape[1]) - x0), bool)
        window[y - y0:y - y0 + h, x - x0:x - x0 + w] = part
        grown = (_away(window) <= more) & ~close[y0:y0 + window.shape[0], x0:x0 + window.shape[1]]
        out[y0:y0 + window.shape[0], x0:x0 + window.shape[1]] |= grown
    return out


def redraw(mask: np.ndarray) -> tuple[np.ndarray, float]:
    """(the logo redrawn, share of it that changed). mask: finished size, 1024 px."""
    ys, xs = np.where(mask > 0.02)
    if not len(ys):
        return mask, 0.0
    m = int(4 * ROUND * UNIT)
    y0, y1, x0, x1 = ys.min() - m, ys.max() + 1 + m, xs.min() - m, xs.max() + 1 + m
    # The logo may run beyond the canvas: its edge there goes on
    pad = max(0, -y0, -x0, y1 - mask.shape[0], x1 - mask.shape[1])
    wide = np.pad(mask, pad, mode="edge") if pad else mask
    part = wide[y0 + pad:y1 + pad, x0 + pad:x1 + pad]
    before = part > 0.5
    solid = stronger(before)
    # Specks and pinholes
    least = 2.2 * UNIT * UNIT
    count, parts, stats, _ = _pieces(solid)
    tiny = np.flatnonzero(stats[:, cv2.CC_STAT_AREA] < least)
    solid = solid & ~np.isin(parts, tiny[tiny > 0])
    count, parts, stats, _ = _pieces(~solid)
    tiny = np.flatnonzero(stats[:, cv2.CC_STAT_AREA] < least)
    solid = solid | np.isin(parts, tiny[tiny > 0])
    changed = solid != before
    fine_input = np.where(changed, solid, part).astype(np.float32)
    soft = cv2.GaussianBlur(fine_input, (0, 0), ROUND * UNIT)
    fine = cv2.GaussianBlur(fine_input, (0, 0), FINE * UNIT)
    narrow = _thin(solid, 2.6 * ROUND * UNIT) | _thin(~solid, 2.3 * ROUND * UNIT)
    # Only lines and gaps, not the tips of corners: those are what gets round
    count, parts, stats, _ = _pieces(narrow)
    long = np.flatnonzero((np.maximum(stats[:, 2], stats[:, 3]) > 3.4 * ROUND * UNIT) & (stats[:, 4] > (1.5 * ROUND * UNIT) ** 2))
    narrow = np.isin(parts, long[long > 0])
    share = cv2.GaussianBlur((_away(narrow) < 0.8 * ROUND * UNIT).astype(np.float32), (0, 0), 0.6 * ROUND * UNIT)
    level = soft * (1 - share) + fine * share
    out = np.clip((level - 0.5) * 5.0 + 0.5, 0, 1)
    lost = float(((out > 0.5) != before).sum() / max(before.sum(), 1))
    whole = np.zeros_like(wide)
    whole[y0 + pad:y1 + pad, x0 + pad:x1 + pad] = out
    return (whole[pad:-pad, pad:-pad] if pad else whole), lost
