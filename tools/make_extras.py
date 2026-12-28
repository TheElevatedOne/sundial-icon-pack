#!/usr/bin/env python3
"""Icons that belong to no app: folders with a symbol, letters, calendar days, app drawer, general symbols.

Writes ref/made/extras/<name>.npz (logo, colors) and ref/made/extras.json (name, shown name, category, main colors).
"""
import argparse
import concurrent.futures as futures
import json
import os
import re
import sys
from functools import lru_cache
from pathlib import Path

for _name in ("OPENBLAS_NUM_THREADS", "OMP_NUM_THREADS", "MKL_NUM_THREADS"):
    os.environ.setdefault(_name, "1")

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

import colours
import cut_icons
import logos
import render

cv2.setNumThreads(1)
ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "ref/made/extras"
FONT = ROOT / "ref/fonts/Nunito_wght.ttf"
N = render.MASTER
U = N / render.UNIT             # px per point of the 208 canvas

COLOURS = {"blue": "3D7EF5", "teal": "0AA5A0", "green": "34A853", "yellow": "F2B200", "orange": "F57C1F", "red": "E5433D",
           "pink": "EA4C89", "purple": "8B5CD6"}

# Folder categories: name -> (symbol, first color). The names of the categories come from the lists of the packs.
FOLDERS = {
    "ai": ("wand_stars", "purple"), "android": ("android", "green"), "anime": ("animated_images", "pink"), "apps": ("apps", "blue"),
    "art": ("palette", "orange"), "audio": ("headphones", "orange"), "backup": ("settings_backup_restore", "teal"),
    "banking": ("account_balance", "green"), "battery": ("battery_charging_full", "green"), "beauty": ("health_and_beauty", "pink"),
    "bluetooth": ("bluetooth", "blue"), "bookmarks": ("bookmark", "red"), "books": ("menu_book", "orange"),
    "business": ("business_center", "blue"), "calculator": ("calculate", "orange"), "calendar": ("calendar_month", "blue"),
    "camera": ("photo_camera", "purple"), "cars": ("directions_car", "red"), "chart": ("bar_chart", "teal"), "chat": ("chat", "green"),
    "chess": ("chess_knight", "purple"), "clock": ("schedule", "blue"), "clouds": ("cloud", "blue"), "coding": ("code", "teal"),
    "communication": ("forum", "green"), "contacts": ("contacts", "blue"), "cooking": ("skillet", "orange"),
    "cpu": ("memory", "teal"), "crypto": ("currency_bitcoin", "orange"), "customization": ("tune", "purple"),
    "cycling": ("directions_bike", "green"), "dating": ("favorite", "pink"), "debugging": ("bug_report", "red"),
    "delete": ("delete", "red"), "delivery": ("local_shipping", "orange"), "documents": ("description", "blue"),
    "download": ("download", "green"), "drawing": ("brush", "pink"), "education": ("school", "blue"), "emails": ("mail", "red"),
    "entertainment": ("theater_comedy", "purple"), "events": ("event", "red"), "family": ("family_restroom", "teal"),
    "favorites": ("star", "yellow"), "files": ("description", "yellow"), "finance": ("payments", "green"),
    "fitness": ("fitness_center", "red"), "food": ("restaurant", "orange"), "gallery": ("photo_library", "pink"),
    "games": ("sports_esports", "purple"), "garden": ("potted_plant", "green"), "gifts": ("redeem", "red"),
    "health": ("ecg_heart", "red"), "heart": ("favorite", "red"), "home": ("home", "blue"), "ideas": ("lightbulb", "yellow"),
    "internet": ("language", "blue"), "keys": ("key", "yellow"), "kids": ("toys", "orange"), "language": ("translate", "blue"),
    "link": ("link", "teal"), "lists": ("checklist", "green"), "location": ("location_on", "red"), "lock": ("lock", "yellow"),
    "maps": ("map", "green"), "market": ("storefront", "teal"), "medical": ("medical_services", "red"),
    "messages": ("sms", "green"), "microphone": ("mic", "red"), "money": ("account_balance_wallet", "green"), "motorbike": ("two_wheeler", "orange"),
    "mouse": ("mouse", "purple"), "movies": ("movie", "red"), "music": ("music_note", "orange"), "nature": ("eco", "green"),
    "network": ("lan", "teal"), "news": ("newspaper", "red"), "night": ("bedtime", "purple"), "notes": ("sticky_note_2", "yellow"),
    "notifications": ("notifications", "orange"), "office": ("work", "blue"), "parking": ("local_parking", "blue"),
    "people": ("group", "blue"), "pets": ("pets", "orange"), "phone": ("call", "green"), "photography": ("camera", "purple"),
    "podcasts": ("podcasts", "purple"), "printer": ("print", "teal"), "productivity": ("task_alt", "green"),
    "programming": ("terminal", "green"), "quotes": ("format_quote", "yellow"), "radio": ("radio", "orange"),
    "reading": ("auto_stories", "teal"), "recordings": ("graphic_eq", "red"), "remote": ("settings_remote", "blue"), "robots": ("robot_2", "teal"),
    "science": ("science", "teal"), "search": ("search", "blue"), "security": ("shield", "green"), "settings": ("settings", "teal"),
    "sharing": ("share", "blue"), "shopping": ("shopping_cart", "pink"), "smart_home": ("home_iot_device", "teal"),
    "social": ("groups", "blue"), "sound": ("volume_up", "orange"), "space": ("rocket_launch", "purple"), "speed": ("speed", "red"),
    "sports": ("sports_soccer", "green"), "stars": ("star_shine", "yellow"), "streaming": ("smart_display", "red"),
    "student": ("backpack", "blue"), "system": ("mobile_gear", "teal"), "tickets": ("confirmation_number", "orange"),
    "tools": ("build", "orange"), "torrent": ("swap_vert", "teal"), "transport": ("directions_bus", "blue"), "travel": ("flight", "blue"),
    "tv": ("tv", "purple"), "upload": ("upload", "blue"), "usb": ("usb", "teal"), "utility": ("handyman", "teal"),
    "videos": ("play_circle", "red"), "voice": ("record_voice_over", "purple"), "vpn": ("vpn_key", "green"),
    "wallet": ("wallet", "green"), "wallpapers": ("wallpaper", "pink"), "weather": ("partly_cloudy_day", "blue"),
    "widgets": ("widgets", "purple"), "wifi": ("wifi", "blue"), "work": ("work", "orange"), "writing": ("edit_note", "yellow"),
    "zip": ("folder_zip", "yellow"),
}
# Folders with the sign of a maker: from Simple Icons (CC0)
MAKERS = {"google": ("google", "blue"), "samsung": ("samsung", "blue"), "xiaomi": ("xiaomi", "orange"), "meta": ("meta", "blue"),
          "github": ("github", "purple"), "fdroid": ("fdroid", "blue"), "apple": ("apple", "red"), "linux": ("linux", "yellow"),
          "steam": ("steam", "blue"), "spotify": ("spotify", "green"), "youtube": ("youtube", "red"), "discord": ("discord", "purple")}
DRAWER = {"apps": "apps", "grid": "grid_view", "dots": "drag_indicator", "menu": "menu", "list": "view_list", "search": "search",
          "home": "home", "circle": "blur_on", "arrow_up": "keyboard_arrow_up", "arrows_up": "keyboard_double_arrow_up", "widgets": "widgets",
          "category": "category", "drawer": "inbox", "layers": "layers", "phone": "mobile_layout"}

FOLDER = ('<path d="M54 74Q54 62 66 62H89Q94 62 97.500 65.500L103 71H142Q154 71 154 83V134Q154 146 142 146H66Q54 146 54 134Z"/>')
PAGE = ('<path fill-rule="evenodd" d="M62 74Q62 62 74 62H134Q146 62 146 74V79H62ZM62 85H146V136Q146 148 134 148H74Q62 148 62 136Z'
        'M80 54Q80 50.500 83.500 50.500T87 54V68H80ZM121 54Q121 50.500 124.500 50.500T128 54V68H121Z"/>')


def svg(body: str) -> np.ndarray:
    return logos.svg_mask(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 208 208">{body}</svg>', N)


def fitted(mask: np.ndarray, size: float, x: float, y: float) -> np.ndarray:
    """A mask made so large that it spans size points, its box in the middle of x, y."""
    ys, xs = np.where(mask > 0.5)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    # Wide and high symbols may be a little longer than square ones
    k = size * U / (max(x1 - x0, y1 - y0) * 0.75 + np.sqrt((x1 - x0) * (y1 - y0)) * 0.25)
    matrix = np.array([[k, 0, x * U - (x0 + x1) / 2 * k], [0, k, y * U - (y0 + y1) / 2 * k]], np.float32)
    source = cv2.GaussianBlur(mask, (0, 0), 0.4 / k) if k < 1 else mask
    return np.clip(cv2.warpAffine(source, matrix, (N, N), flags=cv2.INTER_CUBIC), 0, 1)


@lru_cache(4)
def symbol(name: str) -> np.ndarray:
    return logos.svg_mask((logos.MATERIAL / f"{name}-fill.svg").read_text())


@lru_cache(4)
def maker(name: str) -> np.ndarray:
    return logos.svg_mask((logos.SIMPLE / f"icons/{name}.svg").read_text())


@lru_cache(4)
def text(value: str, weight: int = 900) -> np.ndarray:
    font = ImageFont.truetype(str(FONT), 560 if len(value) < 2 else 430)
    font.set_variation_by_axes([weight])
    picture = Image.new("L", (N, N), 0)
    ImageDraw.Draw(picture).text((N / 2, N / 2), value, font=font, fill=255, anchor="mm")
    return np.asarray(picture, np.float32) / 255


def letter(value: str) -> np.ndarray:
    """All letters and digits are equally high and stand on one line, the tail of the Q below it. Sideways the outline is in the middle."""
    lines = np.where(text("H") > 0.5)[0]
    top, bottom = lines.min(), lines.max() + 1
    mask = text(value)
    columns = np.where(mask > 0.5)[1]
    k = 84 / logos.cutout.UNIT * N / (bottom - top)
    matrix = np.array([[k, 0, N / 2 - (columns.min() + columns.max() + 1) / 2 * k], [0, k, N / 2 - (top + bottom) / 2 * k]], np.float32)
    matrix[:, 2] += (k - 1) / 2
    return np.clip(cv2.warpAffine(mask, matrix, (N, N), flags=cv2.INTER_CUBIC), 0, 1)


def cut_out(base: np.ndarray, hole: np.ndarray) -> np.ndarray:
    return np.clip(base * (1 - hole), 0, 1)


def folder(inside: np.ndarray, size: float = 47) -> np.ndarray:
    return cut_out(svg(FOLDER), fitted(inside, size, 104, 109.5))


def page(day: int) -> np.ndarray:
    digits = text(str(day))
    ys, xs = np.where(digits > 0.5)
    high = np.ptp(ys) + 1
    k = 40 * U / high
    matrix = np.array([[k, 0, 104 * U - (xs.min() + xs.max() + 1) / 2 * k], [0, k, 116.5 * U - (ys.min() + ys.max() + 1) / 2 * k]], np.float32)
    return cut_out(svg(PAGE), np.clip(cv2.warpAffine(digits, matrix, (N, N), flags=cv2.INTER_AREA), 0, 1))


def frame(day: int) -> np.ndarray:
    """The page of Google Calendar with the number of a day."""
    base = logos.drawing_mask("calendar_google")
    digits = text(str(day))
    ys, xs = np.where(digits > 0.5)
    k = min(31 * U / (np.ptp(ys) + 1), 39 * U / (np.ptp(xs) + 1))
    matrix = np.array([[k, 0, 104 * U - (xs.min() + xs.max() + 1) / 2 * k], [0, k, 104 * U - (ys.min() + ys.max() + 1) / 2 * k]], np.float32)
    return np.maximum(base, np.clip(cv2.warpAffine(digits, matrix, (N, N), flags=cv2.INTER_AREA), 0, 1))


def draw(kind: str, what: str) -> np.ndarray:
    if kind == "folder":
        return folder(symbol(what))
    if kind == "folder_maker":
        return folder(maker(what), 45)
    if kind == "folder_text":
        return folder(text(what), 42)
    if kind == "folder_plain":
        return svg(FOLDER)
    if kind == "page":
        return page(int(what))
    if kind == "frame":
        return frame(int(what))
    if kind == "text":
        return letter(what)
    if kind == "symbol":
        return logos.material_mask(what)
    raise ValueError(f"unknown kind {kind}")


def wanted() -> list[dict]:
    out = []

    def add(name, label, category, kind, what, colour, main):
        out.append({"name": name, "label": label, "category": category, "kind": kind, "what": what, "colour": COLOURS.get(colour, colour), "main": main})

    def shown(word: str) -> str:
        return {"ai": "AI", "tv": "TV", "vpn": "VPN", "usb": "USB", "cpu": "CPU", "wifi": "Wi-Fi", "fdroid": "F-Droid",
                "github": "GitHub", "youtube": "YouTube"}.get(word, word.replace("_", " ").capitalize())

    for colour in COLOURS:
        add(f"folder_{colour}", f"Folder {colour}", "folders", "folder_plain", "", colour, "folder_blue")
    for name, (what, first) in {**FOLDERS, **MAKERS}.items():
        kind = "folder_maker" if name in MAKERS else "folder"
        for colour in [first, *(c for c in COLOURS if c != first)]:
            own = f"folder_{name}" if colour == first else f"folder_{name}_{colour}"
            add(own, f"Folder {shown(name)}" + ("" if colour == first else f" {colour}"), "folders", kind, what, colour, f"folder_{name}")
    signs = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    for i, sign in enumerate(signs):
        first = list(COLOURS)[i % len(COLOURS)]
        for colour in [first, *(c for c in COLOURS if c != first)]:
            tail = "" if colour == first else f"_{colour}"
            word = "" if colour == first else f" {colour}"
            add(f"letter_{sign.lower()}{tail}", f"Letter {sign}{word}", "letters", "text", sign, colour, f"letter_{sign.lower()}")
            add(f"folder_letter_{sign.lower()}{tail}", f"Folder {sign}{word}", "folders", "folder_text", sign, colour, f"folder_letter_{sign.lower()}")
    for colour in COLOURS:
        for day in range(1, 32):
            add(f"calendar_{colour}_{day}", f"Calendar {day} {colour}", "calendar", "page", str(day), colour, f"calendar_{colour}_{day}")
    for day in range(1, 32):
        add(f"calendar_google_{day}", f"Google Calendar {day}", "calendar", "frame", str(day), "90A4FF-3089FF", f"calendar_google_{day}")
    for name, what in DRAWER.items():
        for colour in COLOURS:
            tail = "" if colour == "blue" else f"_{colour}"
            add(f"drawer_{name}{tail}", f"App drawer {name.replace('_', ' ')}" + ("" if colour == "blue" else f" {colour}"), "drawer", "symbol", what, colour, f"drawer_{name}")
    return out


def one(item: dict) -> dict:
    mask = draw(item["kind"], item["what"])
    field, palette = colours.named(item["colour"])
    np.savez_compressed(OUT / f"{item['name']}.npz", field=(field + 0.5).astype(np.uint8), **cut_icons.pack(mask))
    return {**{k: item[k] for k in ("name", "label", "category", "main")}, "palette": [list(c) for c in palette], "source": "extras"}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-j", "--jobs", type=int, default=5, help="processes at the same time (default 5)")
    parser.add_argument("--only", help="only names that match this pattern (does not write the list)")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    items = wanted()
    names = [i["name"] for i in items]
    if len(set(names)) != len(names):
        raise SystemExit("a name is there twice: " + ", ".join(sorted({n for n in names if names.count(n) > 1})[:5]))
    if args.only:
        items = [i for i in items if re.search(args.only, i["name"])]
    # The same symbol in eight colors stays in one process, so that it is drawn once
    items.sort(key=lambda i: (i["kind"], i["what"]))
    with futures.ProcessPoolExecutor(args.jobs) as pool:
        done = list(pool.map(one, items, chunksize=24))
    if not args.only:
        done.sort(key=lambda d: names.index(d["name"]))
        (OUT.parent / "extras.json").write_text(json.dumps(done, ensure_ascii=False, indent=0))
    print(f"{len(done)} icons")
    return 0


if __name__ == "__main__":
    sys.exit(main())
