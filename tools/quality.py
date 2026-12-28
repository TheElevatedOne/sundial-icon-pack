#!/usr/bin/env python3
"""How likely a cut-out is good, learned from icons that were judged by eye.

icons/judged.json   app id -> 1 (good) or 0 (bad), written by hand; counts more than what is worked out
tools/quality.json  what was learned from it; made again with: quality.py --learn
"""
import argparse
import json
import sys
from pathlib import Path

import numpy as np

FILE = Path(__file__).with_suffix(".json")
JUDGED = Path(__file__).resolve().parent.parent / "icons/judged.json"
DOUBTS = ["too many areas", "frayed", "many pieces", "picture", "cut off at the rim", "too thin", "too full", "plain plate"]


def features(line: dict, game: bool = False) -> np.ndarray:
    """What cutting noticed (cut.jsonl), and whether the app is a game: their icons are pictures more often"""
    info = line["info"]

    def value(name: str) -> float:
        return float(info.get(name) or 0)

    doubts = [float(any(d.startswith(name) for d in line["doubts"])) for name in DOUBTS]
    a = [np.log1p(value("areas")), value("outline") / 30, np.log1p(value("pieces")), value("busy"), value("thick") * 5, value("share") * 3,
         min(value("lost"), 0.6) * 3, min(value("off"), 20) / 10, len(info.get("palette") or []) / 4, value("at_rim"), value("matted"), value("gaps"),
         value("plates") / 2, value("free"), min(value("k"), 8) / 4]
    return np.array([1.0, float(game), *doubts, *a, a[0] ** 2, a[1] ** 2, a[3] ** 2, a[5] ** 2, a[0] * a[3], a[1] * a[5], a[3] * a[11]])


def train(x: np.ndarray, y: np.ndarray, calm: float = 0.6) -> np.ndarray:
    w = np.zeros(x.shape[1])
    for _ in range(60):
        p = 1 / (1 + np.exp(-x @ w))
        weight = p * (1 - p) + 1e-6
        w -= np.linalg.solve((x * weight[:, None]).T @ x + calm * np.eye(len(w)), x.T @ (p - y) + calm * w)
    return w


def load():
    """A function: line of cut.jsonl, is it a game -> 0..1"""
    data = json.loads(FILE.read_text())
    judged = json.loads(JUDGED.read_text())
    w, middle, spread = (np.array(data[k]) for k in ("weights", "middle", "spread"))

    def rate(line: dict, game: bool = False) -> float:
        if line["id"] in judged:
            return float(judged[line["id"]])
        x = features(line, game)
        x[1:] = (x[1:] - middle) / spread
        return float(1 / (1 + np.exp(-x @ w)))

    return rate


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--learn", action="store_true", help="learn again from icons/judged.json and say how good it is")
    if not parser.parse_args().learn:
        parser.print_help()
        return 1
    import cut_icons
    cuts, online = (cut_icons.lines(f) for f in (cut_icons.MADE / "cut.jsonl", cut_icons.ONLINE / "index.jsonl"))
    judged = {app: good for app, good in json.loads(JUDGED.read_text()).items() if app in cuts and cuts[app].get("logo")}
    game = np.array([str(online.get(app, {}).get("category") or "").startswith("GAME") for app in judged])
    x = np.stack([features(cuts[app], g) for app, g in zip(judged, game)])
    y = np.array(list(judged.values()), float)
    middle, spread = x[:, 1:].mean(0), x[:, 1:].std(0) + 1e-6
    x[:, 1:] = (x[:, 1:] - middle) / spread
    # Every icon is rated by a judge that has not seen it
    rng, p = np.random.default_rng(1), np.zeros(len(y))
    for _ in range(4):
        part = rng.permutation(len(y)) % 6
        for k in range(6):
            p[part == k] += 1 / (1 + np.exp(-x[part == k] @ train(x[part != k], y[part != k]))) / 4
    for name, those in (("games", game), ("others", ~game)):
        for limit in (0.6, 0.7, 0.8, 0.9):
            kept = those & (p >= limit)
            print(f"{name}: {those.sum()}, from {limit}: {kept.sum()} kept, {(kept & (y == 0)).sum()} of them bad, {(those & (p < limit) & (y == 1)).sum()} good ones lost")
    FILE.write_text(json.dumps({"weights": train(x, y).round(5).tolist(), "middle": middle.round(5).tolist(), "spread": spread.round(5).tolist()}))
    return 0


if __name__ == "__main__":
    sys.exit(main())
