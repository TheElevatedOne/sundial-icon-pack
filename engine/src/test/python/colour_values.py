#!/usr/bin/env python3
"""Values from tools/colours.py that ColoursTest compares the Kotlin code with.

Writes src/test/resources/colours.tsv. Run it again when the formulas in tools/colours.py change:
    .venv/bin/python engine/src/test/python/colour_values.py
"""
import argparse
import random
import sys
from pathlib import Path

import numpy as np

ENGINE = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ENGINE.parent / "tools"))
import colours  # noqa: E402


def text(rgb) -> str:
    return "".join(f"{int(v + 0.5):02X}" for v in np.asarray(rgb).reshape(3))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--count", type=int, default=220, help="number of random colours (default 220)")
    args = parser.parse_args()
    pick = random.Random(4)
    # The corners of the cube, greys, yellows, and colours from everywhere
    chosen = [(r, g, b) for r in (0, 255) for g in (0, 255) for b in (0, 255)]
    chosen += [(v, v, v) for v in range(16, 255, 24)]
    chosen += [(255, g, b) for g in range(170, 256, 17) for b in (0, 60)]
    chosen += [tuple(pick.randrange(256) for _ in range(3)) for _ in range(args.count)]
    lines = ["# colour, OKLab, allowed(colour) as shown, colour with twice the strength as shown"]
    for c in chosen:
        lab = colours.oklab(np.array(c, np.float32))
        strong = lab * np.array([1, 2, 2], np.float32)
        lines.append("\t".join([text(c), " ".join(f"{v:.5f}" for v in lab), text(colours.in_gamut(colours.allowed(lab))),
                                text(colours.in_gamut(strong))]))
    out = ENGINE / "src/test/resources/colours.tsv"
    out.write_text("\n".join(lines) + "\n")
    print(f"{len(chosen)} colours in {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
