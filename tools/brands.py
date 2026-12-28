#!/usr/bin/env python3
"""Collects the brand logos of the free symbol sets in ref/iconify: other drawings for well-known apps.

Writes ref/made/brands/<set>/<name>.svg and ref/made/brands.json: key of the brand -> [set, name] in the order of choice
"""
import argparse
import collections
import json
import re
import sys

import cut_icons
import logos

ROOT = cut_icons.ROOT
FROM = ROOT / "ref/iconify/json"
OUT = cut_icons.MADE / "brands"
# set -> (names that are brands, license). A set with True has other symbols too: only names that a brand set knows count
SETS = {
    "ph": (r"(.+)-logo-fill", False, "MIT"), "streamline-logos": (r"(.+?)-logo-solid", False, "CC BY 4.0"), "tabler": (r"brand-(.+?)", False, "MIT"),
    "ri": (r"(.+)-fill", True, "Apache-2.0"), "mingcute": (r"(.+)-fill", True, "Apache-2.0"), "cib": (r"(.+)", False, "CC0"), "thesvg": (r"(.+)", False, "MIT"),
    "fa7-brands": (r"(?!square-)(.+)", False, "CC BY 4.0"), "bxl": (r"(.+)", False, "MIT"), "cbi": (r"(.+)", False, "MIT"), "lineicons": (r"(.+)", True, "MIT"),
    "mage": (r"(.+)", True, "Apache-2.0"), "akar-icons": (r"(.+)-fill", True, "MIT"), "ion": (r"logo-(.+)", False, "MIT"), "hugeicons": (r"(.+)", True, "MIT"),
    "meteor-icons": (r"(.+)", True, "MIT"), "entypo-social": (r"(?!.*with-circle)(.+)", False, "CC BY-SA 4.0"),
}


def main() -> int:
    argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter).parse_args()
    known = {logos.key(entry["title"]) for entry in logos.simple_index().values()} | set(logos.simple_index())
    found: dict[str, list[tuple[str, str, str]]] = collections.defaultdict(list)
    sets = {}
    for name, (pattern, mixed, _) in SETS.items():
        sets[name] = data = json.loads((FROM / f"{name}.json").read_text())
        for icon in data["icons"]:
            match = re.fullmatch(pattern, icon)
            if match and not mixed:
                known.add(logos.key(match[1]))
    index: dict[str, list[list[str]]] = {}
    for name, (pattern, mixed, _) in SETS.items():
        for icon in sets[name]["icons"]:
            match = re.fullmatch(pattern, icon)
            key = logos.key(match[1]) if match else ""
            if len(key) > 1 and (not mixed or key in known):
                found[key].append((name, icon, ""))
    count = 0
    for key, places in found.items():
        index[key] = []
        for name, icon, _ in places:
            data = sets[name]
            entry = data["icons"][icon]
            left, top = entry.get("left", data.get("left", 0)), entry.get("top", data.get("top", 0))
            wide, high = entry.get("width", data.get("width", 16)), entry.get("height", data.get("height", 16))
            body = entry["body"].replace("currentColor", "#000")
            (OUT / name).mkdir(parents=True, exist_ok=True)
            (OUT / name / f"{icon}.svg").write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{left} {top} {wide} {high}">{body}</svg>\n')
            index[key].append([name, icon])
            count += 1
    (cut_icons.MADE / "brands.json").write_text(json.dumps(index, indent=0))
    print(f"{len(index)} brands, {count} logos")
    return 0


if __name__ == "__main__":
    sys.exit(main())
