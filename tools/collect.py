#!/usr/bin/env python3
"""Merge the app lists of icon packs, F-Droid and lists of popular apps into ref/work.

Reads the appfilter.xml of each pack and nothing else of it, so no picture is touched. Lawnicons, Lena and Lux are
fixed, further packs stand in ref/work/packs.json (name, file, ...). Writes

  apps.json       app id -> "mine": is it on the user's phone
                            "names": its names
                            "components": its start screens with the drawable name each pack gives them, "" stands
                                          for a pack that names no start screen
                            "installs": how often it was installed from Google Play, if known
  calendars.json  start screens whose icon shows the day, as "package/activity"
  names.json      pack -> drawable name -> app ids that use it
  dropped.json    entries that name no app (placeholders, broken ids), with their drawable name

Sources beside the packs, used when they are there:
  ref/online/fdroid.json, izzy.json   every app of F-Droid and IzzyOnDroid (written by fetch_icons.py)
  ref/online/index.jsonl              install numbers that fetch_icons.py has seen in Google Play
  ref/work/popular/                   lists of popular apps with install numbers, newest first: top30/ (daily charts of
                                      145 countries), androidrank.jsonl, play2026_sample.csv, play2021/ (2.3 million apps)
"""
import argparse
import csv
import html
import io
import json
import re
import sys
import tarfile
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PACKS = {
    "lawnicons": "lawnicons/app/assets/appfilter.xml",
    "lena": "lists/one4studio.iconpack.lena/appfilter.xml",
    "lux": "lists/com.jndapp.lux.iconpack/appfilter.xml",
}
NAMED = ("lawnicons", "arcticons", "monocons", "snow")  # packs that name every app with care
PACKAGE = re.compile(r"[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+")
WRAPPER = re.compile(r"(?i)^componentinfo[{(]?")
TAG = re.compile(r"<!--(?P<comment>.*?)-->|<(?P<tag>item|calendar|package)\b(?P<rest>[^>]*)>", re.S)
ATTRIBUTE = re.compile(r"""([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")


def read_pack(file: Path) -> list[tuple[str, str, str, str]]:
    """Kind (item or calendar), component, drawable name and name of the app for every entry.

    Read tag by tag, because not every list is proper XML. Arcticons and some others write the name of the app
    as a comment over its entries.
    """
    entries, comments, name = [], 0, ""
    for match in TAG.finditer(file.read_text("utf-8", errors="replace")):
        if match["tag"] is None:
            comment = " ".join(html.unescape(match["comment"]).split())
            is_name = 0 < len(comment) < 80 and "<" not in comment and "=" not in comment
            comments += is_name
            name = comment if is_name else ""
            continue
        attributes = {k: html.unescape(a or b) for k, a, b in ATTRIBUTE.findall(match["rest"])}
        if match["tag"] == "package":  # <package name="app id" drawable="..."/> stands for all its start screens
            if attributes.get("name") and attributes.get("drawable"):
                entries.append(("item", attributes["name"], attributes["drawable"], None, ""))
            continue
        # One pack has entries with a misspelt "componevnt"
        component = attributes.get("component") or next((v for v in attributes.values() if WRAPPER.match(v)), "")
        drawable = attributes.get("drawable") or attributes.get("prefix") or ""
        if component and drawable:
            entries.append((match["tag"], component, drawable, attributes.get("name"), name))
    # A few comments in a long list are headings of whole sections, not names
    by_comment = comments > 0.3 * len({entry[2] for entry in entries})
    return [(*entry, name or (comment if by_comment else "")) for *entry, name, comment in entries]


def split_component(text: str) -> tuple[str, str] | str:
    """Package and full activity name, or the reason why the entry names no app."""
    if text.startswith(":"):
        return "placeholder for a kind of app"
    # Typing errors that occur: "ComponentINfo{", no brace, round brackets, a space inside a name, ">" at the end
    body = re.sub(r"\s", "", WRAPPER.sub("", text)).rstrip("})>")
    package, slash, activity = body.partition("/")
    if not PACKAGE.fullmatch(package):
        return "no valid app id"
    if package.startswith("missing."):
        return "placeholder for an app without an id"
    if not slash and re.search(r"\.[A-Z]\w*Activity$", package):
        return "activity without an app id"
    # Some entries hold two activities ("package/one/two"): the last one is the real one.
    # Launchers write "#0" (the number of the user) behind the name, it does not belong to it.
    activity = re.sub(r"#\d+$", "", activity.rsplit("/", 1)[-1])
    if activity.startswith("."):
        activity = package + activity
    elif activity and "." not in activity:
        activity = f"{package}.{activity}"
    return package, activity


def popular_apps(folder: Path, least: int) -> tuple[dict[str, str], dict[str, int]]:
    """Names of popular apps, and install numbers of all apps that the lists know. Newer lists count more."""
    names: dict[str, str] = {}
    installs: dict[str, int] = {}

    def add(app: str, name: str, number: int, wanted: bool) -> None:
        if not PACKAGE.fullmatch(app):
            return
        if number:
            installs.setdefault(app, number)
        if wanted or installs.get(app, 0) >= least:
            names.setdefault(app, " ".join(name.split()))

    for file in sorted(folder.glob("top30/docs/api/rankings/play_*.json"), reverse=True):
        for row in json.loads(file.read_text("utf-8"))["rows"]:
            add(row["app_id"], row["name"], 0, True)
    rank = folder / "androidrank.jsonl"
    if rank.exists():
        for text in rank.read_text("utf-8").splitlines():
            for app, name, cells in json.loads(text)["rows"]:
                number = re.fullmatch(r"([\d.,]+) ?([kKMB]?)", cells[4])
                scale = {"": 1, "k": 1e3, "K": 1e3, "M": 1e6, "B": 1e9}
                add(app, name, int(float(number[1].replace(",", "")) * scale[number[2]]) if number else 0, False)
    csv.field_size_limit(10**7)
    sample = folder / "play2026_sample.csv"
    if sample.exists():
        with sample.open(encoding="utf-8", newline="") as file:
            for row in csv.DictReader(file):
                add(row["app_id"], row["title"], int(re.sub(r"\D", "", row["installs"]) or 0), False)
    small = folder / "play2021_small.csv"
    if not small.exists():
        shorten(sorted(folder.glob("play2021/dataset/Part*.csv.tar.gz")), small)
    with small.open(encoding="utf-8", newline="") as file:
        for app, name, number in csv.reader(file):
            add(app, name, int(number), False)
    return names, installs


def shorten(files: list[Path], small: Path) -> None:
    """Id, name and installs of the apps with 10,000 installs or more, because reading all 2.3 million takes long."""
    with small.open("w", encoding="utf-8", newline="") as target:
        writer = csv.writer(target)
        for file in files:
            with tarfile.open(file) as archive, archive.extractfile(archive.getmembers()[0]) as data:
                # Name, id, category, rating, rating count, "10,000+", least and exact number of installs, ...
                for row in csv.reader(io.TextIOWrapper(data, encoding="utf-8", errors="replace")):
                    if len(row) > 7 and re.fullmatch(r"\d+(\.0)?", row[7]) and float(row[7]) >= 10_000:
                        writer.writerow((row[1], " ".join(row[0].split()), int(float(row[7]))))


def lines_of(data: dict | list, depth: int) -> str:
    """JSON with one line per app, start screen or drawable name, so that grep finds whole entries."""

    def text(value) -> str:
        return lines_of(value, depth - 1) if depth > 1 else json.dumps(value, ensure_ascii=False)

    if isinstance(data, dict):
        return "{\n" + ",\n".join(f"{json.dumps(key, ensure_ascii=False)}: {text(value)}" for key, value in data.items()) + "\n}"
    return "[\n" + ",\n".join(map(text, data)) + "\n]"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--ref", type=Path, default=ROOT / "ref", help="folder with the lists (default: ref)")
    parser.add_argument("--out", type=Path, help="target folder (default: work inside the folder of --ref)")
    parser.add_argument("--least", type=int, default=5_000_000, help="installs of a popular app (default: 5000000)")
    args = parser.parse_args()
    out = args.out or args.ref / "work"
    out.mkdir(parents=True, exist_ok=True)

    launcher = args.ref / "phone/launcher.json"
    mine = {entry.split("/")[0] for entry in json.loads(launcher.read_text("utf-8"))}
    packs = {name: args.ref / path for name, path in PACKS.items()}
    more = args.ref / "work/packs.json"
    if more.exists():
        packs |= {pack["name"]: args.ref / "work" / pack["file"] for pack in json.loads(more.read_text("utf-8"))}

    names: dict[str, dict[str, str]] = defaultdict(dict)
    spare_names: dict[str, dict[str, str]] = defaultdict(dict)
    components: dict[str, dict[str, dict[str, str]]] = defaultdict(lambda: defaultdict(dict))
    used_by: dict[str, dict[str, set[str]]] = {}
    calendars = set()
    dropped = []

    def add_name(package: str, name: str | None, good: bool = True) -> None:
        name = " ".join((name or "").split())
        first, _, second = name.partition(" / ")
        name = first if first == second else name
        if name and not re.fullmatch(r"[a-z\d]+(_[a-z\d]+)+", name):  # some lists have "ic_music" as a name
            (names if good else spare_names)[package].setdefault(name.casefold(), name)

    for pack, file in packs.items():
        used_by[pack] = defaultdict(set)
        count = Counter()
        before = len(components)
        for tag, text, drawable, name in read_pack(file):
            count[tag] += 1
            found = split_component(text)
            if isinstance(found, str):
                count["dropped"] += 1
                dropped.append({"pack": pack, "component": text, "drawable": drawable, "name": name or None, "reason": found})
                continue
            package, activity = found
            if tag == "calendar":
                calendars.add(f"{package}/{activity}")
                continue
            if pack in components[package][activity]:
                count["doubled"] += 1
                continue
            components[package][activity][pack] = drawable
            used_by[pack][drawable].add(package)
            add_name(package, name, pack in NAMED)
        apps = {p for users in used_by[pack].values() for p in users}
        print(
            f"{pack:14} {count['item']:6} entries, {len(apps):6} apps ({len(components) - before:5} new), "
            f"{len(used_by[pack]):6} drawable names, {count['calendar']:4} calendar entries, "
            f"{count['doubled']:4} doubled, {count['dropped']:3} dropped"
        )

    extra = {}
    for repo in ("fdroid", "izzy"):
        file = args.ref / f"online/{repo}.json"
        for package, about in json.loads(file.read_text("utf-8")).items() if file.exists() else ():
            extra[package] = None
            add_name(package, about["title"])
    print(f"F-Droid and IzzyOnDroid: {len(extra)} apps, {len(extra.keys() - components.keys())} new")
    popular, installs = popular_apps(args.ref / "work/popular", args.least)
    print(f"popular: {len(popular)} apps, {len(popular.keys() - components.keys() - extra.keys())} new")
    for package, name in popular.items():
        extra[package] = None
        add_name(package, name)
    index = args.ref / "online/index.jsonl"
    if index.exists():
        with index.open(encoding="utf-8") as lines:
            for text in lines:
                if '"installs": ' in text and text.endswith("\n"):
                    line = json.loads(text)
                    installs[line["id"]] = line["installs"]

    apps = {}
    for package in sorted(components.keys() | extra.keys()):
        screens = components.get(package, {})
        apps[package] = {
            "mine": package in mine,
            "names": list((names.get(package) or spare_names.get(package) or {}).values()),
            "components": {activity: dict(sorted(screens[activity].items())) for activity in sorted(screens)},
        }
        if package in installs:
            apps[package]["installs"] = installs[package]
    result = {
        "apps": apps,
        "calendars": sorted(calendars),
        "names": {pack: {d: sorted(users) for d, users in sorted(used.items())} for pack, used in sorted(used_by.items())},
        "dropped": dropped,
    }
    for name, data in result.items():
        part = out / f"{name}.part"
        part.write_text(lines_of(data, 2 if name == "names" else 1) + "\n", "utf-8")
        part.rename(out / f"{name}.json")

    without = sorted({c.split("/")[0] for c in calendars} - set(apps))
    print(
        f"{len(apps)} apps with {sum(len(a['components']) for a in apps.values())} start screens, "
        f"{sum(bool(a['names']) for a in apps.values())} with a name, {sum('installs' in a for a in apps.values())} with "
        f"installs; {sum(a['mine'] for a in apps.values())} are on the phone, {len(mine - set(apps))} apps of the phone are in no list"
    )
    print(f"{len(calendars)} calendars ({len(without)} apps only there), {len(dropped)} entries dropped, written to {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
