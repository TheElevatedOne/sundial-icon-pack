#!/usr/bin/env python3
"""Writes the files in engine/src/main/resources/sundial, which the engine needs for apps that no list knows:

words.txt    words in the name of an app and the symbol for it, from tools/words.py
symbols.txt  the logo and the long shadow of these symbols as paths
quality.txt  how good a cut-out probably is, from tools/quality.json
Run it again when one of these files in tools/ has changed:  .venv/bin/python engine/src/main/python/make_resources.py
With --quick it does not draw the symbols again: enough when only words or numbers have changed.
"""
import argparse
import concurrent.futures as futures
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4]
OUT = ROOT / "engine/src/main/resources/sundial"
sys.path.insert(0, str(ROOT / "tools"))

import logos
import vector
import words


def paths(symbol: str) -> str:
    kind, name = symbol.split(":", 1)
    mask = logos.material_mask(name) if kind == "mat" else logos.game_mask(name)
    logo, shadow = "".join(vector.logo_paths(mask)), "".join(vector.shadow_paths(mask))
    if not logo:
        raise ValueError(f"{symbol} is empty")
    return f"{symbol}\t{logo}\t{shadow}\n"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-j", "--jobs", type=int, default=2, help="processes at the same time (default 2)")
    parser.add_argument("--quick", action="store_true", help="draw only symbols that are not there yet")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    symbols = sorted({symbol for _, symbol in words.TABLE})
    file = OUT / "symbols.txt"
    done = {line.split("\t")[0]: line for line in file.read_text().splitlines(True)} if args.quick and file.exists() else {}
    new = [symbol for symbol in symbols if symbol not in done]
    with futures.ProcessPoolExecutor(args.jobs) as pool:
        done.update(zip(new, pool.map(paths, new, chunksize=8)))
    file.write_text("".join(done[symbol] for symbol in symbols))
    (OUT / "words.txt").write_text("".join(f"{word}\t{symbol}\n" for word, symbol in words.TABLE))
    numbers = json.loads((ROOT / "tools/quality.json").read_text())
    (OUT / "quality.txt").write_text("".join(f"{name} {' '.join(map(str, numbers[name]))}\n" for name in ("weights", "middle", "spread")))
    print(f"{len(words.TABLE)} words, {len(symbols)} symbols, {len(new)} of them drawn")
    return 0


if __name__ == "__main__":
    sys.exit(main())
