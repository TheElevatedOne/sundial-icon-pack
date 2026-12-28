#!/usr/bin/env python3
"""A colour field as one flat colour with a few soft gradients over it, the way a vector drawable can show it."""
import numpy as np
from scipy.optimize import least_squares

import colours
import render

UNITS = 2080                                    # canvas of the vector files
STOPS = np.array([0, 0.25, 0.5, 0.75, 1.0])
BUMP = (1 + np.cos(np.pi * STOPS)) / 2          # how a soft spot fades from its middle to its rim
FLAT = 0.045                                    # fields with less difference than this become one colour
GOOD = 4.0                                      # mean error (of 255) at which a simpler form is good enough

_n = colours.FIELD
_axis = (np.arange(_n) + 0.5) / _n
_x, _y = (a.ravel() for a in np.meshgrid(_axis, _axis))
_inside = np.hypot(_x - 0.5, _y - 0.5) < render.RADIUS / render.UNIT + 0.5 / _n
_X, _Y = _x[_inside], _y[_inside]
_R = render.RADIUS / render.UNIT


def _error(wanted: np.ndarray, got: np.ndarray) -> float:
    return float(np.sqrt(((wanted - got) ** 2).mean()))


def _solve(basis: np.ndarray, wanted: np.ndarray, pull: float = 0.03) -> np.ndarray:
    """Colours for given weights; a little pull to the mean keeps badly covered ones sensible."""
    mean = wanted.mean(0)
    k = basis.shape[1]
    left = basis.T @ basis + pull * len(wanted) / 40 * np.eye(k)
    return np.clip(np.linalg.solve(left, basis.T @ (wanted - mean)) + mean, 0, 255)


def _along(angle: float) -> np.ndarray:
    """0 to 1 from one rim of the circle to the other."""
    return np.clip(((_X - 0.5) * np.cos(angle) + (_Y - 0.5) * np.sin(angle)) / (2 * _R) + 0.5, 0, 1)


def _hats(t: np.ndarray, at: np.ndarray) -> np.ndarray:
    return np.stack([np.interp(t, at, np.eye(len(at))[i]) for i in range(len(at))], 1)


def linear(wanted: np.ndarray) -> tuple[float, dict]:
    best = None
    for angle in np.arange(0, np.pi, np.pi / 24):
        basis = _hats(_along(angle), STOPS)
        colour = _solve(basis, wanted)
        error = _error(wanted, basis @ colour)
        if best is None or error < best[0]:
            best = error, angle, colour
    error, angle, colour = best
    at = STOPS
    # Fewer stops where the colour runs evenly
    while len(at) > 2:
        tries = []
        for i in range(1, len(at) - 1):
            fewer = np.delete(at, i)
            basis = _hats(_along(angle), fewer)
            c = _solve(basis, wanted)
            tries.append((_error(wanted, basis @ c), fewer, c))
        least = min(tries, key=lambda t: t[0])
        if least[0] > error + 1.0:
            break
        at, colour = least[1], least[2]
    dx, dy = np.cos(angle) * _R, np.sin(angle) * _R
    return _error(wanted, _hats(_along(angle), at) @ colour), {
        "type": "linear", "from": (0.5 - dx, 0.5 - dy), "to": (0.5 + dx, 0.5 + dy),
        "stops": [(float(o), (*c, 1.0)) for o, c in zip(at, colour)]}


def _weights(where: np.ndarray) -> np.ndarray:
    """Share of the flat colour and of every soft spot, each painted over the ones before."""
    left = np.ones(len(_X))
    shares = []
    for cx, cy, r in where.reshape(-1, 3)[::-1]:
        a = np.interp(np.hypot(_X - cx, _Y - cy) / max(r, 0.05), STOPS, BUMP)
        shares.append(left * a)
        left = left * (1 - a)
    return np.stack([left, *shares[::-1]], 1)


def spots(wanted: np.ndarray, count: int) -> tuple[float, tuple, list[dict]]:
    # Start where the colour differs most from the mean, away from the spots there are
    where = []
    rest = wanted - wanted.mean(0)
    for _ in range(count):
        near = np.exp(-((_X[:, None] - _X[None]) ** 2 + (_Y[:, None] - _Y[None]) ** 2) / 0.02)
        soft = near @ rest / near.sum(1)[:, None]
        i = int(np.argmax((soft ** 2).sum(1)))
        where += [_X[i], _Y[i], 0.45]
        basis = _weights(np.array(where))
        rest = wanted - basis @ _solve(basis, wanted)

    def miss(p):
        basis = _weights(p)
        return ((basis @ _solve(basis, wanted) - wanted) / 10).ravel()

    low = np.tile([-0.1, -0.1, 0.18], count)
    high = np.tile([1.1, 1.1, 1.0], count)
    found = least_squares(miss, np.clip(where, low + 1e-3, high - 1e-3), bounds=(low, high), max_nfev=14, diff_step=0.02)
    basis = _weights(found.x)
    colour = _solve(basis, wanted)
    out = []
    for (cx, cy, r), c in zip(found.x.reshape(-1, 3), colour[1:]):
        out.append({"type": "radial", "at": (cx, cy), "radius": r, "stops": [(float(o), (*c, float(a))) for o, a in zip(STOPS, BUMP)]})
    return _error(wanted, basis @ colour), tuple(colour[0]), out


def fit(field: np.ndarray) -> tuple[tuple, list[dict], float]:
    """(flat colour, gradients over it, mean error of 255)."""
    wanted = field.reshape(-1, 3)[_inside].astype(np.float64)
    middle = np.median(wanted, 0)
    if colours.range_of(field) < FLAT:
        return tuple(middle), [], _error(wanted, middle)
    error, straight = linear(wanted)
    if error < GOOD:
        return tuple(middle), [straight], error
    best = error * 0.8, tuple(middle), [straight]
    for count in (2, 3, 4):
        e, flat, over = spots(wanted, count)
        if e < best[0]:
            best = e, flat, over
        if e < GOOD:
            break
    return best[1], best[2], best[0]


def layers(flat: tuple, gradients: list[dict]) -> tuple[tuple, list[dict]]:
    """The same as one flat colour and layers of one colour each, that fade: spots (radial) and ramps (linear).

    An APK holds at most 65,535 files and every gradient is a file. A layer of one colour can be moved, turned and scaled
    to its place in the icon, so there is one file per colour (4 bits per channel) and not one per icon.
    """
    coarse = lambda c: tuple(int(min(max(v, 0), 255) / 17 + 0.5) * 17 for v in c[:3])
    out = []
    for g in gradients:
        if g["type"] == "radial":
            out.append({"kind": "spot", "colour": coarse(g["stops"][0][1]), "at": g["at"], "size": g["radius"], "turn": 0.0})
            continue
        (x0, y0), (x1, y1) = g["from"], g["to"]
        length, turn = np.hypot(x1 - x0, y1 - y0), float(np.degrees(np.arctan2(y1 - y0, x1 - x0)))
        flat = g["stops"][0][1][:3]
        for (a, _), (b, colour) in zip(g["stops"], g["stops"][1:]):
            out.append({"kind": "ramp", "colour": coarse(colour), "at": (x0 + (x1 - x0) * a, y0 + (y1 - y0) * a),
                        "size": length * (b - a), "turn": turn})
    return flat, out


def draw(flat: tuple, gradients: list[dict]) -> np.ndarray:
    """The field again, from its description (for checks)."""
    out = np.tile(np.asarray(flat, np.float64), (_n * _n, 1))
    for g in gradients:
        if g["type"] == "linear":
            (x0, y0), (x1, y1) = g["from"], g["to"]
            t = ((_x - x0) * (x1 - x0) + (_y - y0) * (y1 - y0)) / ((x1 - x0) ** 2 + (y1 - y0) ** 2)
        else:
            t = np.hypot(_x - g["at"][0], _y - g["at"][1]) / g["radius"]
        at = [s[0] for s in g["stops"]]
        parts = np.stack([np.interp(t, at, [s[1][i] for s in g["stops"]]) for i in range(4)], 1)
        out += (parts[:, :3] - out) * parts[:, 3:]
    return out.reshape(_n, _n, 3)
