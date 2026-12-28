#!/usr/bin/env python3
"""Decides for every app which logo and which colors it gets, how the icon is called and which start screens it is for.

Reads  ref/work/apps.json, ref/online/index.jsonl, ref/made/cut.jsonl, ref/made/sets, icons/own/choices.json, icons/hand.json
Writes ref/made/plan.json: one entry per icon
"""
import argparse
import collections
import concurrent.futures as futures
import hashlib
import html
import json
import os
import re
import sys
import unicodedata
from functools import lru_cache

for _name in ("OPENBLAS_NUM_THREADS", "OMP_NUM_THREADS", "MKL_NUM_THREADS"):
    os.environ.setdefault(_name, "1")

import cv2
import numpy as np

import cut_icons
import cutout
import draw_sets
import logos
import quality
import words

cv2.setNumThreads(1)
ROOT = cut_icons.ROOT
# Packs whose names for drawings stand for one app each. Only the names are used, except for the free ones
SHARE = ("lawnicons", "arcticons", "lena", "lux", "delta", "cuscon", "monocons")
SURE, FAIR, LAST = 0.80, 0.60, 0.50     # how good a cut-out has to be: always taken, taken before a symbol, taken if nothing else is there
JAVA = set("""abstract assert boolean break byte case catch char class const continue default do double else enum extends false final
finally float for goto if implements import instanceof int interface long native new null package private protected public return short
static strictfp super switch synchronized this throw throws transient true try void volatile while""".split())
TAKEN = {"gradient", "gradient_reversed", "splash_screen", "drawer_header", "menu_background", "wallpapers_details_gradient", "icon_back",
         "icon_light", "icon_shadow", "sundial_icon_pack"}
BLOCKED = re.compile(r"^(ic|abc|mtrl|m3|design|btn|notification|folder|letter|calendar|drawer|general|self_drawn)_")
MAKERS = {"sec": "samsung", "samsung": "samsung", "miui": "xiaomi", "xiaomi": "xiaomi", "mi": "xiaomi", "huawei": "huawei", "hihonor": "honor",
          "coloros": "oppo", "oppo": "oppo", "oplus": "oneplus", "oneplus": "oneplus", "vivo": "vivo", "bbk": "vivo", "asus": "asus", "lge": "lg",
          "htc": "htc", "motorola": "motorola", "sonyericsson": "sony", "sonymobile": "sony", "sony": "sony", "google": "google", "android": "aosp",
          "nothing": "nothing", "zte": "zte", "nubia": "nubia", "transsion": "transsion", "meizu": "meizu", "flyme": "meizu", "tcl": "tcl",
          "lenovo": "lenovo", "lineageos": "lineage", "realme": "realme", "heytap": "oppo", "hmdglobal": "nokia", "evenwell": "nokia", "fossify": "fossify",
          "simplemobiletools": "simple"}


def tidy(title: str) -> str:
    """The name of an app without its advertising: "Spotify: Music and Podcasts" -> "Spotify"."""
    title = html.unescape(title)
    title = "".join(c for c in title if unicodedata.category(c) not in ("So", "Cs", "Co", "Cn", "Cf", "Cc", "Sk") or c in "+&'|")
    title = re.sub(r"\s+", " ", title.replace("®", "").replace("™", "").replace("©", "")).strip(" -–—:|·•,.\"“”„‘’«»")
    first = re.split(r"\s*[:：－|–—•·・]\s*|\s+-\s+|\s*\(", title)[0].strip(" -,.")
    if len(logos.key(first)) >= 2 or (first and not first.isascii()):
        title = first
    return title[:40].strip() or "App"


def snake(text: str) -> str:
    text = unicodedata.normalize("NFKD", text.replace("ß", "ss").replace("ø", "o").replace("đ", "d").replace("ł", "l").replace("&", " and ").replace("+", " plus "))
    text = re.sub(r"[^a-z0-9]+", "_", text.encode("ascii", "ignore").decode().lower().replace("'", "")).strip("_")
    return text[:48].strip("_")


DETAILED = 16       # a line drawing with more in it than that is a jumble on a phone: a simple symbol is better, if the name has one
# From the user's review of 200 well-known apps: of the cut-outs above VERY_ROUGH they took another drawing in 3 of 4 cases, of those above
# ROUGH a simpler version as often as the cut-out itself
ROUGH, VERY_ROUGH = 2.44, 2.83
# The four hands of AVG look like a swastika when they are drawn in one color
NEVER = {"si:paypal", "lawn:avg_antivirus", "lawn:avg_cleaner", "arctic:avg_antivirus", "arctic:avg_cleaner", "arctic:avg_protection", "arctic:avg_vpn",
         "lawn:hindu_calendar", "arctic:hindu_calendar",
         "arctic:racing_car"}       # nobody sees a car in it


def shown(drawable: str) -> str:
    """A name to show, made from the name of a drawing."""
    return " ".join(w if w.isdigit() else w.capitalize() for w in drawable.strip("_").split("_") if w) or drawable


def from_id(app: str) -> str:
    """The part of an app id that says the most: com.eteration.ing.mobile.android -> ing"""
    parts = [p for p in re.split(r"[._]", app) if logos.key(p) and p.lower() not in NOTHING and len(p) > 1]
    return shown(snake(re.sub(r"(?<=[a-z])(?=[A-Z])", "_", parts[-1]))) if parts else ""


def vendor(app: str) -> str:
    parts = [p for p in app.lower().split(".") if p not in ("com", "org", "net", "de", "io", "app", "co", "uk", "www", "eu", "me", "dev", "in", "ru", "fr", "it")]
    return next((MAKERS[p] for p in parts[:2] if p in MAKERS), snake(parts[0]) if parts else "")


# Parts of app ids and names of drawings that say nothing about the app
NOTHING = set("""android app apps mobile client free pro lite main com org net application phone launcher activity release prod global play google
android2 androidapp mobileapp de io co uk us in ru fr it es br eu me tv www dev gp full paid plus ui view home user customer consumer live beta""".split())
NEAR_HOME = ROOT / "ref/work/sk_cz.json"
RELATIVE: dict[str, set[str]] = collections.defaultdict(set)


class Names:
    """Hands out names for icons, each only once."""

    def __init__(self, taken: set[str]):
        self.used = set(taken) | TAKEN | JAVA

    def get(self, *wishes: str) -> str:
        for wish in wishes:
            wish = self.valid(wish)
            if wish and wish not in self.used:
                self.used.add(wish)
                return wish
        base, n = next((self.valid(w) for w in wishes if self.valid(w)), "app"), 2
        while f"{base}_{n}" in self.used:
            n += 1
        self.used.add(f"{base}_{n}")
        return f"{base}_{n}"

    @staticmethod
    def valid(name: str) -> str:
        name = snake(name)
        if not name:
            return ""
        if BLOCKED.match(name) or name in TAKEN or name in JAVA:
            name = f"app_{name}"
        return f"_{name}" if name[0].isdigit() else name


def placed_like(mask: np.ndarray, other: np.ndarray) -> np.ndarray:
    """The mask moved and scaled so that its box covers the box of the other one."""
    ys, xs = np.where(mask > 0.5)
    yo, xo = np.where(other > 0.5)
    k = np.sqrt((np.ptp(yo) + 1) * (np.ptp(xo) + 1) / ((np.ptp(ys) + 1) * (np.ptp(xs) + 1)))
    matrix = np.array([[k, 0, (xo.min() + xo.max()) / 2 - k * (xs.min() + xs.max()) / 2], [0, k, (yo.min() + yo.max()) / 2 - k * (ys.min() + ys.max()) / 2]], np.float32)
    return np.clip(cv2.warpAffine(mask, matrix, mask.shape[::-1], flags=cv2.INTER_LINEAR), 0, 1)


def relatives(name: str, there: set[str]) -> list[str]:
    """The drawing itself and its other versions: whatsapp, whatsapp_alt, whatsapp_old"""
    if name not in there:
        return []
    return [name] + sorted(n for n in RELATIVE[name[:3]] if n in there and n.startswith(name + "_") and re.fullmatch(r"(alt|old|classic|new|legacy|v)(_?\d+)?", n[len(name) + 1:]))


def cut_of(app: str) -> np.ndarray | None:
    file = cut_icons.MADE / "cut" / f"{app}.npz"
    if not file.exists():
        return None
    with np.load(file) as data:
        return cut_icons.unpack(data)


@lru_cache(None)
def detail(source: str) -> float:
    """How much there is in a line drawing: the length of all its outlines, for a drawing of the size 1."""
    drawing = (draw_sets.load(*source.split(":")) > 0.5).astype(np.uint8)
    outlines, _ = cv2.findContours(drawing, cv2.RETR_CCOMP, cv2.CHAIN_APPROX_NONE)
    ys, xs = np.where(drawing)
    return sum(cv2.arcLength(o, True) for o in outlines) / (max(np.ptp(ys), np.ptp(xs)) + 1) if len(ys) else 0.0


def near(hexa: str, palette: list) -> bool:
    """Is one of the colors of the app near this one? (OKLab, difference of hue and strength more than of lightness)"""
    import colours
    a = colours.oklab(np.array([[int(hexa[i:i + 2], 16) for i in (0, 2, 4)]], np.float32))[0]
    b = colours.oklab(np.array(palette, np.float32).reshape(-1, 3))
    return bool((np.hypot((b[:, 0] - a[0]) * 0.6, np.hypot(b[:, 1] - a[1], b[:, 2] - a[2])) < 0.09).any())


def pieces(mask: np.ndarray) -> tuple[int, float]:
    """How many parts a logo has, and how large its holes are together."""
    solid = (mask > 0.5).astype(np.uint8)
    least = (2 * mask.shape[0] / cutout.UNIT) ** 2
    parts = cv2.connectedComponentsWithStats(solid, connectivity=8)[2][1:, cv2.CC_STAT_AREA]
    ground = cv2.connectedComponentsWithStats(1 - solid, connectivity=4)[2][1:, cv2.CC_STAT_AREA]
    return int((parts > least).sum()), float(np.sort(ground)[:-1].sum())


def rough(app: str) -> tuple[str, float, bool]:
    """How ragged the cut-out of an app is: its outlines against the line around all of it. And whether it stays the same logo when it is made simpler."""
    cut = cut_of(app)
    if cut is None or not (cut > 0.5).any():
        return app, 0.0, False
    solid = (cut > 0.5).astype(np.uint8)
    outlines, _ = cv2.findContours(solid, cv2.RETR_LIST, cv2.CHAIN_APPROX_NONE)
    hull = cv2.convexHull(np.vstack(outlines))
    value = sum(cv2.arcLength(cv2.approxPolyDP(c, 2, True), True) for c in outlines) / max(cv2.arcLength(hull, True), 1)
    if value < ROUGH:
        return app, value, False
    cut = cutout.settled(cut)
    simple = cutout.simpler(cut, 1)
    # Letters must not run together or disappear, and a pattern must not become a blot
    (parts, holes), (parts_left, holes_left) = pieces(cut), pieces(simple)
    return app, value, parts == parts_left and holes_left > 0.75 * holes and logos.alike(cut, simple) > 0.8


def compare(job: tuple[str, str]) -> tuple[str, float]:
    """How well the logo of Simple Icons covers the cut-out of an app."""
    app, slug = job
    cut, brand = cut_of(app), draw_sets.load("si", slug)
    if cut is None or brand is None:
        return app, 0.0
    return app, logos.alike(cut, placed_like(brand, cut))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-j", "--jobs", type=int, default=6, help="processes at the same time (default 6)")
    args = parser.parse_args()
    apps = json.loads((ROOT / "ref/work/apps.json").read_text())
    online = cut_icons.lines(cut_icons.ONLINE / "index.jsonl")
    cuts = cut_icons.lines(cut_icons.MADE / "cut.jsonl")
    own = json.loads((ROOT / "icons/own/choices.json").read_text())
    hand_file = ROOT / "icons/hand.json"
    hand = json.loads(hand_file.read_text()) if hand_file.exists() else {}
    simple = logos.simple_index()
    rate = quality.load()
    private = set(json.loads((ROOT / "icons/own/private.json").read_text()))
    own_labels = json.loads((ROOT / "ref/phone/labels.json").read_text())
    mine: dict[str, list[str]] = collections.defaultdict(list)
    for component in own:
        if component not in private:
            mine[component.split("/")[0]].append(component.split("/")[1])
    for app, activities in mine.items():
        # The one that most packs know opens the app itself, another one its settings for example
        known = apps.get(app, {}).get("components", {})
        activities.sort(key=lambda activity: -len(known.get(activity, {})))
    hidden = {c.split("/")[0] for c in private}
    sets = {kind: {f.stem for f in (draw_sets.OUT / kind).glob("*.npz") if f"{kind}:{f.stem}" not in NEVER} for kind in ("lawn", "arctic", "si")}
    for kind in ("lawn", "arctic"):
        for n in sets[kind]:
            if re.search(r"_(alt|old|classic|new|legacy|v)(_?\d+)?$", n):
                RELATIVE[n[:3]].add(n)
    arctic: dict[str, dict[str, str]] = collections.defaultdict(dict)
    for component, drawable in re.findall(r'ComponentInfo\{([^}"]+)\}" drawable="([^"]+)"', (ROOT / "ref/work/packs/arcticons.xml").read_text()):
        if "/" in component:
            package, activity = component.split("/", 1)
            arctic[package][activity] = drawable

    # 1. Every app: its start screens in groups (a pack gives one app several drawings), its names, its picture
    entries = []
    unknown = {app: {"mine": True, "names": [], "components": {}} for app in mine if app not in apps}
    # Apps from Slovakia and the Czech Republic that no list of start screens knows: for the search and the pack made on the phone
    near_home = json.loads(NEAR_HOME.read_text()) if NEAR_HOME.exists() else {}
    unknown |= {app: {"mine": False, "names": [data["title"]], "components": {}} for app, data in near_home.items() if app not in apps and app not in unknown}
    for app, data in {**apps, **unknown}.items():
        if app in hidden or (data["mine"] and app not in mine):
            continue
        # The user's own apps have the picture from the phone, nothing of them is looked up online
        line, cut = ({}, None) if app in mine else (online.get(app, {}), cuts.get(app))
        found = line.get("status", "").startswith("found")
        votes = collections.Counter()
        for packs in data["components"].values():
            for pack in SHARE:
                if pack in packs:
                    votes[(pack, packs[pack])] += 1
        lawn_votes = collections.Counter({d: n for (p, d), n in votes.items() if p == "lawnicons"})
        title = tidy(line["title"]) if line.get("title") else ""
        names = [n.split("~~")[-1].strip() for n in data["names"]]
        names += [tidy(n) for n in names if len(n) >= 30]
        main_lawn = ""
        if lawn_votes:
            best = title or (names[0] if names else "")
            main_lawn = max(lawn_votes, key=lambda d: (logos.key(best)[:5] in logos.key(d) if best else False, not d.startswith("generic"), lawn_votes[d], -len(d)))
        groups: dict[str, list[str]] = collections.defaultdict(list)
        for activity, packs in data["components"].items():
            if not activity.strip("./ "):
                continue        # some packs name only the app, no launcher finds that
            drawing = packs.get("lawnicons", "")
            other = drawing and main_lawn and drawing != main_lawn and logos.key(drawing)[:4] != logos.key(main_lawn)[:4]
            groups[drawing if other else ""].append(activity)
        arctic_votes = collections.Counter(arctic.get(app, {}).values())
        for activity in mine.get(app, []):
            groups["" if len(mine[app]) == 1 else f"own:{activity}"].append(activity)
            for others in list(groups):
                if others != ("" if len(mine[app]) == 1 else f"own:{activity}") and activity in groups[others]:
                    groups[others].remove(activity)
        groups = {k: sorted(set(v)) for k, v in groups.items() if v}
        title = title or (tidy(own_labels.get(app, {}).get("label", "")) if app in mine else "")
        # The names of the packs are shorter than the titles of the store, but some are plain wrong: only one that fits the title counts
        short = [n for n in names if n and len(n) < 30]
        fitting = [n for n in short if not title or logos.key(n) in logos.key(line.get("title", title)) or logos.key(title) in logos.key(n)] if lawn_votes or not title else []
        if title:
            # The name that says the same with about as many letters
            fitting.sort(key=lambda n: abs(len(logos.key(n)) - len(logos.key(title))))
        # Packs with names of their own for the drawings: app_digit, ic_whatsapp
        spare = collections.Counter(re.sub(r"^(app|apps|ic|icon|jus|i)_+", "", d) for packs in data["components"].values() for q, d in packs.items() if q not in SHARE)
        spare = [d for d, _ in spare.most_common() if not re.match(r"(com|org|net|matrix|_?\d)", d) and d not in NOTHING and len(d) > 1]
        label = (fitting[0] if fitting else "") or title or (short[0] if short else "") \
            or next((shown(d) for (q, d), _ in votes.most_common() if not d.startswith("generic")), "") or (shown(spare[0]) if spare else "") or from_id(app)
        if len(label) > 26 or re.search("[：－™®©★]", label):
            label = tidy(label)
        sure = bool(title or short or votes)        # a name somebody wrote, not one made from the app id
        if not label:
            continue
        entries.append({"app": app, "label": label, "sure": sure, "title": title, "names": names, "lawn": main_lawn, "arctic": arctic_votes.most_common(1)[0][0] if arctic_votes else "",
                        "groups": groups, "found": found, "cut": cut if cut and cut.get("logo") else None, "thumb": cut.get("thumb") if cut and found else None,
                        "drawings": [d for (_, d), _ in votes.most_common()], "category": line.get("category", ""),
                        "installs": data.get("installs") or line.get("installs") or 0, "known": bool({"lawnicons", "lena", "lux"} & {p for packs in data["components"].values() for p in packs}), "packs": len({p for packs in data["components"].values() for p in packs})})

    # 2. Quality of the cut-outs, and where a brand logo is the same as the cut-out
    jobs = []
    for e in entries:
        e["p"] = rate(e["cut"], str(e["category"] or "").startswith("GAME")) if e["cut"] else 0.0
        keys = [logos.key(n) for n in (e["label"], e["title"], *e["names"]) if n] if e["sure"] else []
        e["si"] = next((simple[k]["slug"] for k in keys if k in simple and simple[k]["slug"] in sets["si"]), "")
        e["si_hex"] = next((simple[k]["hex"] for k in keys if k in simple), "")
        if e["si"] and e["cut"]:
            jobs.append((e["app"], e["si"]))
    with futures.ProcessPoolExecutor(args.jobs) as pool:
        same = dict(pool.map(compare, jobs, chunksize=32))
        ragged = {app: (value, stays) for app, value, stays in pool.map(rough, [e["app"] for e in entries if e["cut"] and e["p"] >= LAST and e["app"] not in mine and e["app"] not in hand], chunksize=32)}

    # 3. The logo
    counts = collections.Counter()
    for e in entries:
        app, p = e["app"], e["p"]
        lawn = e["lawn"] if e["lawn"] in sets["lawn"] and not e["lawn"].startswith("generic") else ""
        line_drawing = f"lawn:{lawn}" if lawn else f"arctic:{e['arctic']}" if e["arctic"] in sets["arctic"] else ""
        palette = e["cut"]["info"].get("palette") if e["cut"] else None
        known = e["si"] and ((palette and near(e["si_hex"], palette)) or (len(e["si"]) > 4 and e["si"] in app.lower()))
        word = words.symbol(e["title"] or e["label"]) or (words.symbol(shown(e["lawn"].removeprefix("generic_"))) if e["lawn"].startswith("generic") else None)
        if app in mine:
            source = f"own:{app}/{mine[app][0]}"
        elif app in hand:
            # source~2#RRGGBB: made simpler by 1 to 3, and the color of the circle
            source, _, e["paint"] = hand[app].partition("#")
            source, _, simple = source.partition("~")
            e["simple"] = int(simple or 0)
        elif e["si"] and same.get(app, 0) >= 0.9:
            source = f"si:{e['si']}"
        elif p >= SURE or (p >= FAIR and not line_drawing):
            source = "cut"
        elif known and same.get(app, 0) >= 0.45:
            source = f"si:{e['si']}"
        elif line_drawing in words.SOLID:
            source = words.SOLID[line_drawing]
        elif line_drawing and not (word and detail(line_drawing) > DETAILED):
            source = line_drawing
        elif known:
            source = f"si:{e['si']}"
        elif p >= LAST:
            source = "cut"
        elif word:
            source = word
        else:
            source = ""
        if source == "cut" and app not in hand:
            value, stays = ragged.get(app, (0, False))
            if value >= VERY_ROUGH and lawn and detail(f"lawn:{lawn}") <= DETAILED:
                source = f"lawn:{lawn}"
                counts["drawing instead of a ragged cut-out"] += 1
            elif value >= ROUGH and stays:
                e["simple"] = 1
                counts["made simpler"] += 1
        e["source"], e["same"] = source, round(same.get(app, 0), 2)
        counts[source.split(":")[0] or "none"] += 1
    print(len(entries), "apps:", dict(counts.most_common()))

    # 4. Apps without a logo or picture of their own take the icon of an app that a pack draws the same
    by_drawing: dict[str, list[dict]] = collections.defaultdict(list)
    for e in entries:
        if (e["found"] or e["app"] in mine) and e["source"]:
            for d in {e["lawn"], *e["drawings"]}:
                if d and not d.startswith("generic"):
                    by_drawing[d].append(e)
    # Names like "camera" stand for the camera of every phone maker
    general_names = {d for d, users in by_drawing.items() if len({vendor(u["app"]) for u in users}) > 5}
    shared = 0
    for e in entries:
        e["same_as"] = ""
        if (not e["found"] or not e["source"]) and e["app"] not in mine and e["app"] not in hand:
            twins = [t for d in ([e["lawn"]] if e["lawn"] else []) + e["drawings"] if d not in general_names for t in by_drawing.get(d, []) if t is not e]
            if twins:
                vendor_of = vendor(e["app"])
                e["same_as"] = max(twins, key=lambda t: (vendor(t["app"]) == vendor_of, t["p"], -len(t["app"])))["app"]
                shared += 1
    # The same picture in two apps: one icon
    first: dict[str, dict] = {}
    for e in sorted(entries, key=lambda e: (-e["p"], len(e["app"]))):
        if e["same_as"] or not e["source"] or not e["thumb"]:
            continue
        twin = first.setdefault(e["thumb"], e)
        if twin is not e and (twin["source"] == e["source"] or twin["source"] == "cut" == e["source"]):
            a, b = cut_of(e["app"]), cut_of(twin["app"])
            if a is not None and b is not None and logos.alike(a, b) > 0.93:
                e["same_as"] = twin["app"]
                shared += 1
    print(shared, "share the icon of another app")

    # 5. Names and the list of icons
    extras = json.loads((cut_icons.MADE / "extras.json").read_text()) if (cut_icons.MADE / "extras.json").exists() else []
    names = Names({x["name"] for x in extras})
    plan, by_app = [], {}
    general: dict[str, dict] = {}
    order = sorted((e for e in entries if e["source"] and not e["same_as"]), key=lambda e: (not e["known"], -e["installs"], -e["packs"], e["app"]))
    for e in order:
        if e["source"].split(":")[0] in ("mat", "game", "lawn", "arctic") and not e["found"] and e["app"] not in mine:
            # Nobody knows its picture: all apps with the same symbol share one icon, all calculators of all phones for example
            icon = general.get(e["source"])
            if not icon:
                kind, sign = e["source"].split(":")
                sign = sign.replace("-", "_")
                own = kind in ("lawn", "arctic")
                icon = general[e["source"]] = {"name": names.get(sign, f"{sign}_{vendor(e['app'])}") if own else f"general_{sign}", "label": e["label"] if own and len(e["label"]) > 2 else words.NAMES.get(e["source"].split(":")[1], shown(sign)),
                                               "category": "apps" if own else "symbols", "source": e["source"], "from": e["app"] if own else "", "hex": e["si_hex"], "apps": [], "start": []}
                plan.append(icon)
        else:
            # Lawnicons draws some apps like a well-known one (a music player like Apple Music), so its name has to fit
            here, there = logos.key(e["lawn"]), logos.key(e["label"])
            fits = here and there and not e["lawn"].startswith("generic") and (here[:3] == there[:3] or here in there or there in here or not there.strip("0123456789"))
            wish = e["lawn"] if fits else e["label"]
            icon = {"name": names.get(wish, e["label"], f"{wish}_{vendor(e['app'])}"), "label": e["label"], "category": "apps", "source": e["source"], "from": e["app"],
                    "hex": e["si_hex"], "apps": [], "start": [], "p": round(e["p"], 3), "same": e["same"], "installs": e["installs"]}
            if e.get("paint"):
                icon["paint"] = e["paint"]
            if e.get("simple"):
                icon["simple"] = e["simple"]
            plan.append(icon)
        icon.setdefault("rank", -1 if e["app"] in mine else min(len(by_app), 5000) if e["app"] in near_home else len(by_app))
        icon["apps"].append(e["app"])
        icon["start"] += [f"{e['app']}/{a}" for a in e["groups"].get("", [])]
        by_app[e["app"]] = icon
    for e in entries:
        icon = by_app.get(e["same_as"]) if e["same_as"] else None
        if icon:
            icon["apps"].append(e["app"])
            icon["start"] += [f"{e['app']}/{a}" for a in e["groups"].get("", [])]
            by_app[e["app"]] = icon
    # Second start screens of an app with a drawing of their own
    drawn = {}
    for e in entries:
        for drawing, activities in e["groups"].items():
            if not drawing:
                continue
            if drawing.startswith("own:"):
                # Two start screens of one app on the phone, each with its own picture
                activity = drawing[4:]
                if activity == mine[e["app"]][0]:
                    by_app[e["app"]]["start"] += [f"{e['app']}/{a}" for a in activities]
                else:
                    plan.append({"name": names.get(f"{e['label']}_2"), "label": f"{e['label']} {'settings' if 'settings' in activity.lower() else 2}", "category": "apps", "source": f"own:{e['app']}/{activity}", "from": e["app"],
                                 "hex": "", "apps": [], "start": [f"{e['app']}/{a}" for a in activities]})
                continue
            word = words.symbol(shown(drawing.removeprefix("generic_"))) if drawing.startswith("generic") else None
            source = word or (f"lawn:{drawing}" if drawing in sets["lawn"] else "")
            if not source:
                icon = by_app.get(e["app"])
            else:
                icon = drawn.get((drawing, e["app"]))
                if not icon:
                    icon = drawn[(drawing, e["app"])] = {"name": names.get(drawing.removeprefix("generic_"), f"{drawing}_{vendor(e['app'])}"), "label": shown(drawing.removeprefix("generic_")),
                                                         "category": "apps", "source": source, "from": e["app"], "hex": e["si_hex"], "apps": [], "start": []}
                    plan.append(icon)
            if icon:
                icon["start"] += [f"{e['app']}/{a}" for a in activities]
    # 6. Other drawings of the same app, to choose from in the launcher
    others = []
    brands = json.loads((cut_icons.MADE / "brands.json").read_text())
    more = json.loads((ROOT / "icons/more.json").read_text())
    for place, e in enumerate(order):
        icon = by_app[e["app"]]
        if icon["category"] != "apps" or icon.get("from") != e["app"]:
            continue
        lawn = f"lawn:{e['lawn']}" if e["lawn"] in sets["lawn"] and not e["lawn"].startswith("generic") else ""
        brand = f"si:{e['si']}" if e["si"] and (e["same"] >= 0.45 or e["app"] in mine) else ""
        choices = [*more.get(e["app"], []), brand, "cut" if e["p"] >= SURE and e["app"] not in hand else "", lawn]
        # The brand sets know names only, so the logo has to fit the app in another way too
        keys = dict.fromkeys(k for n in (e["label"], e["title"]) for k in [logos.key(n)] if k in brands and len(k) > 1)
        if keys and (brand or any(len(k) > 3 and k in logos.key(e["app"]) for k in keys)):
            choices += [f"brand:{s}/{n}" for k in keys for s, n in brands[k]]
        choices += [f"arctic:{n}" for n in relatives(e["arctic"], sets["arctic"])] + [f"lawn:{n}" for n in relatives(e["lawn"], sets["lawn"]) if lawn]
        number = 0
        for source in dict.fromkeys(c for c in choices if c and c != e["source"]):
            number += 1
            others.append({"name": names.get(f"{icon['name']}_alt" if number == 1 else f"{icon['name']}_alt_{number}"), "rank": number if e["app"] in mine else 6 * place + 3000 * (number - 1), "label": icon["label"], "category": "alternatives",
                           "source": source, "from": e["app"], "hex": e["si_hex"], "main": icon["name"], "apps": [], "start": [], "same": e["same"]})
    plan += others
    with np.load(cut_icons.MADE / "app.npz") as data:
        # The app itself, and the pack that it makes on the phone
        plan.insert(0, {"name": "sundial_icon_pack", "label": "Sundial: Icon Pack", "category": "apps", "source": "app", "from": "", "hex": str(data["ground"]),
                        "apps": ["red.elevated.sundial", "red.elevated.sundial.custom"], "p": 1, "same": 0, "installs": 0, "rank": -1,
                        "start": ["red.elevated.sundial/red.elevated.sundial.MainActivity", "red.elevated.sundial.custom/android.app.Activity"]})
    print(len(others), "other drawings")
    left = [e for e in entries if e["app"] not in by_app]
    (cut_icons.MADE / "plan.json").write_text(json.dumps(plan, ensure_ascii=False, indent=0))
    (cut_icons.MADE / "left_out.json").write_text(json.dumps([{k: e[k] for k in ("app", "label", "category", "found", "p")} for e in left], ensure_ascii=False, indent=0))
    print(len(plan), "icons for", len(by_app), "apps and", sum(len(i["start"]) for i in plan), "start screens;", len(left), "apps left out,", sum(e["found"] for e in left), "of them with a picture")
    return 0


if __name__ == "__main__":
    sys.exit(main())
