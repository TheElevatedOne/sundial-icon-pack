#!/usr/bin/env python3
"""Find the real icon of every app in ref/work/apps.json. Start it with python3 -I.

Sources, asked in this order until one has the app:
  fdroid, izzy  F-Droid and IzzyOnDroid; their lists are downloaded once and tell what is there
  play          Google Play, first in the USA, then in the country that the id of the app names (uk.co.bbc.android)
  fdroid-old    the archive of F-Droid with its retired apps, noted as "fdroid"
  archive       a copy of the app's Google Play page in the Internet Archive
  hand          ref/online/by_hand.json: [{"id", "url", "title", "developer", "category", "page", "source", "local"}],
                local = the picture in ref/online, if it was drawn from the file at url (a vector drawable)

Apps from the user's own phone ("mine") are never looked up. All apps of Lawnicons, Lena and Lux are, those in
ref/work/sk_cz.json (well known in Slovakia and the Czech Republic, and asked for there), and of the others the first
45,000 (--more), sorted by installs and by the number of packs that have them. The archive is only
asked for apps of the first three packs and for apps with more than a million installs, and not if they can share the
icon of another app (same drawable name in a pack), for web apps and for the general apps of phone makers (calculator,
clock, ...).

  ref/online/icons/ID.webp or ID.png  the icon as it was delivered
  ref/online/index.jsonl              one line per app, "source" is null if nobody has it
  ref/online/similar.jsonl            other apps that the Google Play page of an app links to

A refusal is a refusal: an app or an address that a server refuses is not asked for again in another way. Google Play
gets a pause and then half the speed. The Internet Archive is not used any more after its first refusal, in later
runs neither (ref/online/archive.stopped); the apps that are left then say so in their lines.

Can be stopped and started again: what was asked is written down at once and not asked again. Apps that failed
because of the network are. The archive can run beside the stores, it then follows them. While a run is at work an
app may have several lines, then the last one counts.
"""
import argparse
import csv
import datetime
import email.utils
import fcntl
import html
import http.client
import io
import json
import os
import re
import shutil
import signal
import ssl
import sys
import threading
import time
import zlib
from collections import Counter
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass
from functools import cache
from pathlib import Path
from urllib.parse import parse_qs, quote, urljoin, urlsplit

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
AGENT = "Mozilla/5.0 (compatible; icon-collector/1.0)"
PLAY = "https://play.google.com/store/apps/details?id="
REPOS = {
    "fdroid": "https://f-droid.org/repo",
    "izzy": "https://apt.izzysoft.de/fdroid/repo",
    "fdroid-old": "https://f-droid.org/archive",
}
STAGES = {"stores": ("fdroid", "izzy", "play", "fdroid-old"), "archive": ("archive",), "hand": ("hand",)}
SMALLEST = 128  # pixels; a smaller picture is no use
GOOD = 256  # a smaller picture of F-Droid is only taken if Google Play does not have the app
LARGEST = 200_000_000  # bytes, unpacked
KEEP_FREE = 40e9  # bytes that have to stay free on the disk
PAUSE = (60, 900)  # seconds to wait after a block: at first, at most
REFUSED = (400, 401, 403, 451)  # answers with which a server refuses something
STOP = threading.Event()

MAKERS = re.compile(
    r"com\.(android|sec|osp|samsung|mi|miui|xiaomi|huawei|hihonor|honor|hmct|oppo|coloros|heytap|oplus|realme|nearme"
    r"|oneplus|vivo|bbk|iqoo|sony|sonyericsson|sonymobile|lge|motorola|lenovo|zui|asus|htc|meizu|flyme|zte|gionee"
    r"|transsion|infinix|tecno|itel|tcl|tct|alcatel|jrdcom|nothing|hmdglobal|nokia|evenwell|fihtdc|blackberry|letv"
    r"|smartisanos|qualcomm|qti|mediatek|sprd|vinsmart|cyanogenmod|cyngn|wingtech|tinno|longcheer|caf)\."
    r"|cn\.nubia\.|jp\.co\.sharp\.|org\.lineageos\.|org\.codeaurora\."
)
MAKER_WORDS = set(
    "android aosp stock samsung galaxy mi miui hyperos xiaomi redmi poco huawei emui honor oppo coloros oplus heytap"
    " realme vivo funtouch iqoo oneplus oxygen moto motorola lg htc sony xperia asus zenui zenfone lenovo zui nokia hmd"
    " nothing meizu flyme zte nubia tcl alcatel tecno infinix itel transsion gionee letv vsmart lineageos lineage"
    " blackberry sharp my a the and for of".split()
)
GENERAL_WORDS = set(
    "alarm album apps assistant audio backup browser calculator calendar call calls camera clean cleaner clock compass"
    " contact contacts deskclock dialer document documents download downloads email explorer feedback file filemanager"
    " files flashlight fm gallery help home image images info internet ir keyboard launcher lock mail manager memo"
    " message messages messaging mms music myfiles note notepad notes people phone photo photos picture player radio"
    " recorder remote scanner screen security setting settings setup sim sms sound stk stopwatch storage system theme"
    " themes tips tool toolbox toolkit tools torch update updater upgrade video videos voice voicemail voicerecorder"
    " wallpaper wallpapers weather widget widgets".split()
)


# Countries with Google Play, as they are written in ids. Those that are also common words (it, me, tv, io) are left out,
# except Italy, which has many apps.
COUNTRIES = set(
    "ae ar at au az ba bd be bg bh bo br by ca ch cl cr cy cz de dk do dz ec ee eg es fi fr gb ge gr gt hk hr hu id ie il"
    " in iq it jo jp ke kr kw kz lb lk lt lu lv ma md mk mm mt mx my ng nl no np nz om pa pe ph pk pl ps pt py qa ro rs ru"
    " sa se sg si sk sv th tn tr tw tz ua uk uy uz ve vn za".split()
)


class Stopped(Exception):
    """The run is to end."""


class Refusal(Exception):
    """A server that must not be asked again after a refusal has refused."""


class FetchError(Exception):
    """An address gave no usable answer. The app is asked for again in the next run."""


class BadPicture(Exception):
    """The picture is broken, empty, too small or refused."""


class Gone(BadPicture):
    """The picture is no longer there."""


@dataclass
class Reply:
    status: int
    headers: http.client.HTTPMessage
    body: bytes
    url: str


class Pace:
    """Spreads the requests to a host over time.

    After a block all threads wait, then go on at half the speed. With last=True the first block is the end.
    """

    def __init__(self, host: str, rate: float, at_once: int = 20, last: bool = False):
        self.host = host
        self.gap = 1 / rate
        self.slots = threading.Semaphore(at_once)
        self.last = last
        self.ended: str | None = None
        self.next = 0.0
        self.blocks = self.in_a_row = self.good = self.bad = 0
        self.lock = threading.Lock()

    def turn(self) -> int:
        """Wait for the next free moment. Returns the number of blocks up to now."""
        while True:
            with self.lock:
                now = time.monotonic()
                start = max(now, self.next)
                self.next = start + self.gap
                blocks = self.blocks
            if STOP.wait(start - now):
                raise Stopped
            if self.ended:
                raise Refusal(self.ended)
            if blocks == self.blocks:
                return blocks

    def answered(self) -> None:
        with self.lock:
            self.bad = 0
            self.good += 1
            if self.good == 100:
                self.in_a_row = 0

    def failed(self, seen: int, problem: str) -> None:
        with self.lock:
            self.bad += 1
            many = self.bad >= 10
        if many:
            self.blocked(seen, f"10 errors in a row, {problem}")

    def blocked(self, seen: int, why: str, retry_after: str | None = None) -> None:
        """seen: blocks before the request, so that threads that ran into the same block count once."""
        with self.lock:
            if self.last:
                if not self.ended:
                    self.ended = why
                    print(f"REFUSED by {self.host}, {why}: it is not used any more", flush=True)
                raise Refusal(self.ended)
            if seen != self.blocks:
                return
            pause = min(PAUSE[0] * 2**self.in_a_row, PAUSE[1])
            if retry_after and retry_after.isdigit():
                pause = max(pause, int(retry_after))
            self.blocks += 1
            self.in_a_row += 1
            self.good = self.bad = 0
            self.gap *= 2
            self.next = time.monotonic() + pause
            print(f"BLOCKED by {self.host}, {why}: {pause} s pause, then at most {1 / self.gap:.2f} per second", flush=True)
            if self.in_a_row > 8:
                print("Still blocked after 8 pauses, giving up. Start again later.", flush=True)
                STOP.set()


class Web:
    """GET requests over connections that stay open, one per thread and host."""

    def __init__(self, paces: list[Pace]):
        self.paces = {pace.host: pace for pace in paces}
        self.local = threading.local()
        self.tls = ssl.create_default_context()

    def once(self, url: str) -> Reply:
        parts = urlsplit(url)
        if parts.scheme != "https" or not parts.hostname:
            raise FetchError(f"{url}: not a https address")
        path = quote(parts.path or "/", safe="/%=+,;:@&$!*'()~") + (f"?{parts.query}" if parts.query else "")
        open_ones = self.local.__dict__.setdefault("connections", {})
        for fresh in (False, True):
            connection = None if fresh else open_ones.get(parts.netloc)
            reused = connection is not None
            if connection is None:
                connection = http.client.HTTPSConnection(parts.netloc, timeout=90, context=self.tls)
                open_ones[parts.netloc] = connection
            try:
                connection.request("GET", path, headers={"User-Agent": AGENT, "Accept-Encoding": "gzip"})
                answer = connection.getresponse()
                body = answer.read()
                if answer.headers.get("Content-Encoding") == "gzip":
                    body = zlib.decompressobj(31).decompress(body, LARGEST)
                return Reply(answer.status, answer.headers, body, url)
            except (OSError, http.client.HTTPException, zlib.error):
                connection.close()
                open_ones.pop(parts.netloc, None)
                if not reused:
                    raise
        raise AssertionError("not reached")

    def get(self, url: str) -> Reply:
        """The answer after redirects. Waits when the host asks for it, tries again after network errors."""
        pace = self.paces.get(urlsplit(url).netloc)
        if not pace:
            return self.ask(url, None)
        with pace.slots:
            return self.ask(url, pace)

    def ask(self, url: str, pace: Pace | None) -> Reply:
        failures = pauses = 0
        while True:
            if STOP.is_set():
                raise Stopped
            seen = pace.turn() if pace else 0
            try:
                reply = self.once(url)
                for _ in range(4):
                    target = reply.headers.get("Location")
                    if reply.status not in (301, 302, 303, 307, 308) or not target:
                        break
                    if pace:
                        pace.turn()
                    reply = self.once(re.sub("^http:", "https:", urljoin(reply.url, target)))
                problem = f"status {reply.status}" if reply.status >= 500 else None
            except (OSError, http.client.HTTPException, zlib.error) as error:
                reply, problem = None, f"{type(error).__name__}: {error}"
            if reply and pace and (why := block(reply)):
                pace.blocked(seen, why, reply.headers.get("Retry-After"))
                pauses += 1
                if pauses == 3:
                    raise FetchError(f"{url}: refused, {why}")
                continue
            if not problem:
                if pace:
                    pace.answered()
                return reply
            if pace:
                pace.failed(seen, problem)
            failures += 1
            if failures == 3:
                raise FetchError(f"{url}: {problem}")
            STOP.wait(5 * failures)


def block(reply: Reply) -> str | None:
    """Why this answer means that we ask too much, or None."""
    parts = urlsplit(reply.url)
    if reply.headers.get("Memento-Datetime"):
        return None  # the status that Google Play gave when the archive made this copy
    # Elsewhere, at the picture servers for example, 403 refuses only the one address
    if reply.status in (429, 503) or (reply.status == 403 and parts.netloc in ("play.google.com", "web.archive.org")):
        return f"status {reply.status}"
    if parts.netloc.startswith("consent.") or parts.path.startswith("/sorry"):
        return f"sent to {parts.netloc}{parts.path}"
    if (
        parts.netloc == "play.google.com"
        and b"og:image" not in reply.body
        and (b"consent.google.com" in reply.body or b"unusual traffic" in reply.body)
    ):
        return "consent page or captcha"
    return None


def check_picture(data: bytes) -> dict:
    """Open the picture completely. Returns its bytes, kind and size; a JPEG becomes a PNG."""
    try:
        with Image.open(io.BytesIO(data), formats=("PNG", "WEBP", "JPEG", "GIF")) as picture:
            picture.load()
            size, kind = picture.size, picture.format
            if min(size) < SMALLEST:
                raise BadPicture(f"only {size[0]}x{size[1]} px")
            if max(size) > 1.25 * min(size):
                raise BadPicture(f"not square, {size[0]}x{size[1]} px")
            colours = picture.convert("RGBA")
            if all(low == high for low, high in colours.getextrema()):
                raise BadPicture("only one colour")
            if kind not in ("PNG", "WEBP"):
                kind, buffer = "PNG", io.BytesIO()
                colours.save(buffer, "PNG")
                data = buffer.getvalue()
    except (OSError, SyntaxError, ValueError, Image.DecompressionBombError) as error:
        raise BadPicture(f"does not open: {error}") from error
    return {"data": data, "kind": kind.lower(), "size": size}


def load_picture(web: Web, url: str) -> dict:
    reply = web.get(url)
    if reply.status in (404, 410):
        raise Gone(f"picture: status {reply.status}")
    if reply.status != 200:
        raise BadPicture(f"picture{' refused' if reply.status in REFUSED else ''}: status {reply.status}")
    return {"url": url, **check_picture(reply.body)}


def save_picture(found: dict, app: str, out: Path) -> str:
    """Write the picture under the id of the app. Returns the file name, seen from ref/online."""
    name = f"icons/{app}.{found['kind']}"
    part = out / f"{name}.part"
    part.write_bytes(found["data"])
    part.rename(out / name)
    for old in (out / f"icons/{app}.png", out / f"icons/{app}.webp"):
        if old != out / name:
            old.unlink(missing_ok=True)
    return name


def line(app: str, found: dict, status: str) -> dict:
    """A line for the index."""
    keys = ("source", "file", "title", "developer", "category", "url", "size")
    entry = {"id": app, **{key: found.get(key) for key in keys}, "status": status}
    return entry | {key: found[key] for key in ("installs", "page") if found.get(key)}


class Index:
    """ref/online/index.jsonl. Runs only ever add lines, so that it can be read meanwhile."""

    def __init__(self, path: Path):
        self.path = path
        self.lines: dict[str, dict] = {}
        self.position = 0
        self.lock = path.with_name("index.lock").open("w")
        fcntl.flock(self.lock, fcntl.LOCK_SH)
        path.touch()
        self.refresh()
        self.file = os.open(path, os.O_WRONLY | os.O_APPEND)

    def refresh(self) -> None:
        """Read the lines that came since the last time, also those of other runs."""
        with self.path.open("rb") as file:
            file.seek(self.position)
            for raw in file:
                if not raw.endswith(b"\n"):
                    break
                self.position += len(raw)
                try:
                    entry = json.loads(raw)
                except ValueError:
                    continue  # the last line of a run that was killed
                self.lines[entry["id"]] = entry

    def add(self, entry: dict) -> None:
        """Written with a single call, so that readers only ever see whole lines."""
        self.lines[entry["id"]] = entry
        os.write(self.file, (json.dumps(entry, ensure_ascii=False) + "\n").encode())

    def tidy(self) -> bool:
        """Leave one line per app, if no other run is at work."""
        try:
            fcntl.flock(self.lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            fcntl.flock(self.lock, fcntl.LOCK_SH)
            return False
        self.refresh()
        part = self.path.with_suffix(".part")
        text = "".join(json.dumps(self.lines[app], ensure_ascii=False) + "\n" for app in sorted(self.lines))
        part.write_text(text, "utf-8")
        part.rename(self.path)
        self.position = len(text.encode())
        os.close(self.file)
        self.file = os.open(self.path, os.O_WRONLY | os.O_APPEND)
        fcntl.flock(self.lock, fcntl.LOCK_SH)
        return True

    def found(self, app: str) -> bool:
        return bool(self.lines.get(app, {}).get("source"))


class Lists:
    """What the packs say about the apps: names, and which of them have the same icon."""

    # Packs with a drawing of its own for each brand. In others one drawing stands for many different apps.
    SHARING = ("lawnicons", "arcticons", "lena", "lux", "delta", "cuscon", "monocons")
    FIRST = {"lawnicons", "lena", "lux"}
    # Lists that have not changed since then
    OLD = {
        "sorenholm": "20140601", "greatfreedom": "20140801", "numixfold": "20150301", "evildorito": "20150801",
        "unico": "20150801", "crapcons": "20151001", "heimbold": "20170601", "novas8": "20170601", "thedesignchild": "20171001",
    }  # fmt: skip

    def __init__(self, work: Path, index: Index):
        self.apps = json.loads((work / "apps.json").read_text("utf-8"))
        self.names = json.loads((work / "names.json").read_text("utf-8"))
        extra = work / "sk_cz.json"
        self.local = json.loads(extra.read_text("utf-8")) if extra.exists() else {}
        for app, about in self.local.items():
            self.apps.setdefault(app, {"mine": False, "names": [about["title"]] if about["title"] else [], "components": {}})
        self.index = index
        self.mates = cache(self._mates)
        self.in_2021 = set()
        popular = work / "popular/play2021_small.csv"
        if popular.exists():
            with popular.open(encoding="utf-8", newline="") as file:
                self.in_2021 = {row[0] for row in csv.reader(file) if row[0] in self.apps}

    @cache
    def packs(self, app: str) -> set[str]:
        return {pack for drawables in self.apps[app]["components"].values() for pack in drawables}

    def day_alive(self, app: str) -> str | None:
        """A day on which Google Play surely had the app, if one is known."""
        if app in self.in_2021:
            return "20210701"
        packs = self.packs(app)
        return max(self.OLD[p] for p in packs) if packs and packs <= self.OLD.keys() else None

    def rank(self, app: str) -> tuple:
        """Sorts the apps: often installed first, then those that many packs have."""
        return -self.apps[app].get("installs", 0) // 1_000_000, -len(self.packs(app))

    def countries(self, app: str) -> list[str]:
        """Where to ask Google Play for the app: in the USA, then in the country its id names. Some are only shown there."""
        named = country(app)
        if app in self.local:
            return ["CZ", "SK"] if named == "CZ" else ["SK", "CZ"]
        return ["US", named] if named else ["US"]

    def drawables(self, app: str) -> dict[tuple[str, str], None]:
        packs = self.apps[app]["components"].values()
        return dict.fromkeys(pair for drawables in packs for pair in drawables.items())

    def _mates(self, app: str) -> list[str]:
        """Apps with the same drawable name, but not a general one such as "camera" or "generic_player"."""

        def is_brand(drawable: str) -> bool:
            words = [w for w in re.split(r"[_\d]+", drawable.lower()) if w]
            return not drawable.startswith(("generic_", "themed_icon_")) and not all(w in GENERAL_WORDS for w in words)

        pairs = [(p, d) for p, d in self.drawables(app) if p in self.SHARING and is_brand(d)]
        return [mate for mate in dict.fromkeys(m for p, d in pairs for m in self.names[p][d]) if mate != app]

    def has_icon(self, app: str) -> bool:
        return self.apps[app]["mine"] or self.index.found(app)

    def shares(self, app: str) -> str | None:
        """The app whose icon this one can use: rather one whose id begins the same."""
        able = [mate for mate in self.mates(app) if self.has_icon(mate)]
        start = app.split(".")[:2]
        return min(able, key=lambda mate: mate.split(".")[:2] != start, default=None)

    @cache
    def is_general(self, app: str) -> bool:
        """A calculator, clock, file manager, ... of a phone maker."""
        if not MAKERS.match(app):
            return False
        for _, drawable in self.drawables(app):
            words = [w for w in re.split(r"[_\d]+", drawable.lower()) if w]
            left = [w for w in words if w not in MAKER_WORDS]
            if words[:1] == ["generic"] or words[-1:] == ["system"] or (left and all(w in GENERAL_WORDS for w in left)):
                return True
        return False

    def wanted(self, more: int, seed: int) -> list[str]:
        """The apps of the first three packs, the local ones and as many others, those that many people have first.

        Apps of the same rank are mixed. Those that have a line already come first, so that the limit stays where it is.
        """
        apps = [app for app, about in self.apps.items() if not about["mine"]]
        apps.sort(key=lambda app: (self.rank(app), app not in self.index.lines, zlib.crc32(f"{seed} {app}".encode())))
        first = {app for app in apps if app in self.local or self.packs(app) & self.FIRST}
        return [app for app in apps if app in first] + [app for app in apps if app not in first][:more]

    def for_archive(self, sure: bool, skip: set[str]) -> list[str]:
        """Apps that Google Play does not have and for which the archive is asked, those without a Lawnicons drawing first.

        sure: Google Play is through, so no other app will be found that has the same icon.
        """
        todo = []
        for app, entry in self.index.lines.items():
            if app not in self.apps or app in skip:
                continue
            if entry["source"] or "play:" not in entry["status"] or "archive:" in entry["status"]:
                continue
            if not (self.packs(app) & self.FIRST or self.apps[app].get("installs", 0) > 1_000_000):
                continue
            if self.is_general(app) or self.shares(app):
                continue
            if sure or all(mate in self.index.lines or self.apps[mate]["mine"] for mate in self.mates(app)):
                todo.append(app)

        def order(app: str) -> tuple:
            packs = self.packs(app)
            return not packs & self.FIRST, bool(packs & self.FIRST) and "lawnicons" in packs, *self.rank(app)

        return sorted(todo, key=order)


def load_repo(name: str, web: Web, out: Path) -> dict[str, dict]:
    """Name, icon address, developer and category of every app in F-Droid or IzzyOnDroid."""
    small = out / f"{name}.json"
    if small.exists():
        return json.loads(small.read_text("utf-8"))
    raw = out / f"{name}-index-v2.json"
    if not raw.exists():
        print(f"{name}: loading the list of its apps", flush=True)
        reply = web.get(f"{REPOS[name]}/index-v2.json")
        if reply.status != 200:
            raise FetchError(f"{reply.url}: status {reply.status}")
        part = raw.with_suffix(".part")
        part.write_bytes(reply.body)
        part.rename(raw)

    def english(texts: dict | None):
        texts = texts or {}
        return next((texts[k] for k in ("en-US", "en", "en-GB") if k in texts), next(iter(texts.values()), None))

    found = {}
    for app, entry in json.loads(raw.read_text("utf-8"))["packages"].items():
        about = entry["metadata"]
        icon = (english(about.get("icon")) or {}).get("name", "")
        # A few entries name a screenshot as their icon
        if not re.search(r"/icons?[^/]*(/[^/]+)?\.(png|jpe?g|webp)$", icon):
            continue
        found[app] = {
            "title": english(about.get("name")),
            "developer": about.get("authorName"),
            "category": ", ".join(about.get("categories", [])),
            "icon": icon,
        }
    part = small.with_suffix(".part")
    part.write_text(json.dumps(found, ensure_ascii=False, indent=1) + "\n", "utf-8")
    part.rename(small)
    return found


def country(app: str) -> str | None:
    """The country that the id of an app begins or ends with. Some apps are only shown there."""
    parts = app.lower().split(".")
    named = next((part for part in (parts[0], parts[-1]) if part in COUNTRIES), None)
    return "GB" if named == "uk" else named and named.upper()


def play_page(page: str, app: str) -> dict | None:
    """Icon address, title, developer and category from a page of Google Play, also from an old one."""

    def first(*patterns: str) -> str:
        found = (html.unescape(match.group(1)).strip() for p in patterns if (match := re.search(p, page)))
        return next(filter(None, found), "")

    shown = parse_qs(urlsplit(first(r'<meta property="og:url" content="([^"]*)"')).query).get("id", [app])[0]
    if shown != app:
        return None
    about = {}
    for text in re.findall(r'<script type="application/ld\+json"[^>]*>(.*?)</script>', page, re.S):
        try:
            data = json.loads(text)
        except ValueError:
            continue
        if isinstance(data, dict) and data.get("@type") == "SoftwareApplication":
            about = data
    # In pages from before 2022 og:image is a wide banner
    icon = about.get("image") or first(
        r'<img src="([^"]+=s\d+(?:-rw)?)"[^>]*itemprop="image"',
        r'<img[^>]*class="cover-image"[^>]*src="([^"]+)"',
        r'<img[^>]*src="([^"]+)"[^>]*class="cover-image"',
        r'<meta itemprop="image" content="([^"]+)"',
        r'<meta property="og:image" content="([^"]*)"',
    )
    icon = urljoin("https://play.google.com/", icon)
    if not re.fullmatch(r"[\w-]+\.(googleusercontent|ggpht)\.com", urlsplit(icon).netloc):
        return None
    title = html.unescape(about.get("name") or "") or first(
        r'<h1[^>]*itemprop="name"[^>]*>(?:<[^>]*>)*([^<]+)<',
        r'class="(?:id-app-title|document-title|doc-banner-title)"[^>]*>(?:\s*<[^>]*>)*([^<]+)<',
        r'<meta property="og:title" content="([^"]+?)(?:\s[-–]\s[^-–"]*Google Play[^-–"]*)?"',
        r"<title[^>]*>([^<]+?)(?:\s[-–]\s[^-–<]*Google Play[^-–<]*)?</title>",
    )
    developer = html.unescape((about.get("author") or {}).get("name") or "") or first(
        r'href="[^"]*/store/apps/dev(?:eloper)?\?id=[^"]*"[^>]*>(?:\s*<[^>]*>)*([^<]+)<'
    )
    category = about.get("applicationCategory") or first(
        r'<a(?=[^>]*(?:itemprop="genre"|document-subtitle))[^>]*/store/apps/category/([A-Z_]+)'
    )
    # ["10,000+",10000,23235,"10K+"]: the third number is the exact one
    installs = first(r'\["[\d,]+\+",\d+,(\d+)[,\]]', r'itemprop="numDownloads"[^>]*>\s*([\d.,]+)')
    return {
        "title": title.strip() or None,
        "developer": developer.strip() or None,
        "category": category or None,
        "installs": int(re.sub(r"\D", "", installs)) if installs else None,
        "icon": icon,
        "url": icon.split("=")[0] + "=s512-rw",
    }


class Stores:
    """F-Droid, IzzyOnDroid and Google Play."""

    def __init__(self, web: Web, lists: Lists, sources: list[str], out: Path):
        self.web = web
        self.lists = lists
        self.out = out
        self.play = "play" in sources
        self.repos = {name: load_repo(name, web, out) for name in REPOS if name in sources}
        self.similar = (out / "similar.jsonl").open("a", encoding="utf-8")
        self.lock = threading.Lock()

    def note_similar(self, page: str, app: str) -> None:
        others = sorted(set(re.findall(r"/store/apps/details\?id=([\w.]+)", page)) - {app})
        with self.lock:
            self.similar.write(json.dumps({"id": app, "similar": others}) + "\n")
            self.similar.flush()

    def from_repos(self, app: str, *names: str) -> tuple[dict | None, list[str]]:
        """The largest icon that these repositories have, and what went wrong."""
        best, notes = None, []
        for name in names:
            about = self.repos.get(name, {}).get(app)
            if not about or (best and min(best["size"]) >= GOOD):
                continue
            # Icons taken out of an APK are there in several sizes
            large = re.sub(r"^/icons/", "/icons-640/", about["icon"])
            for path in dict.fromkeys((large, about["icon"])):
                try:
                    found = load_picture(self.web, REPOS[name] + path)
                except BadPicture as error:
                    notes.append(f"{name}: {error}")
                    continue
                if not best or min(found["size"]) > min(best["size"]):
                    source = name.removesuffix("-old")
                    best = {"source": source, **{k: about[k] for k in ("title", "developer", "category")}, **found}
                break
        return best, notes

    def from_play(self, app: str, land: str) -> tuple[dict | None, str]:
        """What Google Play shows in a country, or why there is nothing."""
        page = self.web.get(f"{PLAY}{app}&hl=en&gl={land}")
        if page.status == 404:
            return None, "play: not there"
        if page.status != 200:
            raise FetchError(f"{page.url}: status {page.status}")
        shown = parse_qs(urlsplit(page.url).query).get("id", [app])[0]
        if shown != app:
            return None, f"play: leads to {shown}"
        text = page.body.decode("utf-8", "replace")
        about = play_page(text, app)
        if not about:
            raise FetchError(f"{page.url}: no icon in the page ({len(text)} characters)")
        self.note_similar(text, app)
        try:
            return {"source": "play", **about, **load_picture(self.web, about["url"])}, "found"
        except BadPicture as error:
            return None, f"play: {error}"

    def find(self, app: str) -> dict | None:
        """The line for the index, or None if the asked sources cannot tell."""
        if ".webapk." in app:
            return line(app, {}, "web app, made on the phone itself")
        best, notes = self.from_repos(app, "fdroid", "izzy")
        status = "found"
        if self.play and not (best and min(best["size"]) >= GOOD):
            for number, land in enumerate(self.lists.countries(app)):
                found, note = self.from_play(app, land)
                if note != "play: not there":
                    status = f"found, shown in {land}" if number and found else status
                    break
            best = found or best
            notes.append(note)
        if not best:
            best, more = self.from_repos(app, "fdroid-old")
            notes += more
        if best:
            return line(app, best | {"file": save_picture(best, app, self.out)}, status)
        return line(app, {}, "; ".join(notes)) if self.play else None


class Archive:
    """The Internet Archive keeps old pages of Google Play, and the pictures in them are mostly still online.

    It is asked for the copy next to a day on which Google Play had the app, or next to a day in 2025 if none is known.
    As long as that copy only says that the app is not there, it is asked for one about two years earlier.
    """

    DAYS = [datetime.date(year, 1, 1) for year in (2025, 2023, 2021, 2019, 2017, 2015, 2013)]
    NEVER = re.compile(r"(?i)bash")  # its firewall has refused such an id

    def __init__(self, web: Web, lists: Lists, index: Index, out: Path):
        self.web = web
        self.lists = lists
        self.index = index
        self.out = out

    def find(self, app: str) -> dict:
        status = self.index.lines[app]["status"]
        if self.NEVER.search(app):
            print(f"REFUSED by the archive: {app}", flush=True)
            return line(app, {}, f"{status}; archive: refused")
        known = self.lists.day_alive(app)
        day = datetime.datetime.strptime(known, "%Y%m%d").date() if known else self.DAYS[0]
        about = None
        while day and not about:
            page = self.web.get(f"https://web.archive.org/web/{day:%Y%m%d}id_/{PLAY}{app}")
            copied = page.headers.get("Memento-Datetime")
            if page.status in REFUSED and not copied:
                print(f"REFUSED by the archive: {app}, status {page.status}", flush=True)
                return line(app, {}, f"{status}; archive: refused (status {page.status})")
            if not copied:
                break  # it has no copy at all
            copied = email.utils.parsedate_to_datetime(copied).date()
            about = play_page(page.body.decode("utf-8", "replace"), app) if page.status == 200 else None
            # No copy is nearer to that day than this one, so an earlier one is at least as far away on the other side
            before = min(copied, day - (copied - day)) - datetime.timedelta(90)
            day = next((earlier for earlier in self.DAYS if earlier < before), None)
        if not about:
            return line(app, {}, f"{status}; archive: no copy with an icon")
        try:
            try:
                picture = load_picture(self.web, about["url"])
            except Gone:
                picture = load_picture(self.web, re.sub(r"id_/.*", "im_/", page.url) + about["icon"])
        except BadPicture as error:
            return line(app, {}, f"{status}; archive: copy of {copied:%Y%m%d}, {error}")
        found = {"source": "archive", **about, **picture, "page": page.url}
        return line(app, found | {"file": save_picture(found, app, self.out)}, f"found, page of {copied:%Y%m%d}")


class Run:
    """Looks up lists of apps, several at once, writes the lines and tells how far it is."""

    def __init__(self, index: Index, jobs: int, every: int):
        self.index = index
        self.jobs = jobs
        self.every = every
        self.found: Counter[str] = Counter()
        self.failed: set[str] = set()
        self.refusal: str | None = None
        self.done = 0
        self.start = time.monotonic()

    def work(self, todo: list[str], find: Callable[[str], dict | None], later: int = 0) -> None:
        """later: how many apps come after this list, for the time that is left."""
        pool = ThreadPoolExecutor(self.jobs)
        futures = {pool.submit(find, app): app for app in todo}
        try:
            for number, future in enumerate(as_completed(futures), 1):
                try:
                    entry = future.result()
                except Stopped:
                    continue
                except Refusal as refusal:
                    self.refusal = str(refusal)
                    continue
                except FetchError as error:
                    self.failed.add(futures[future])
                    print(f"FAILED {futures[future]}: {error}", flush=True)
                else:
                    if entry:
                        self.index.add(entry)
                        self.found[entry["source"] or "nowhere"] += 1
                self.done += 1
                if self.done % self.every == 0:
                    self.tell(len(todo) - number + later)
        finally:
            pool.shutdown(cancel_futures=True)
        if STOP.is_set():
            raise Stopped

    def tell(self, left: int) -> None:
        spent = time.monotonic() - self.start
        parts = ", ".join(f"{name} {n}" for name, n in self.found.most_common())
        speed = self.done / spent if spent else 0
        print(
            f"{self.done}/{self.done + left}: {parts or 'nothing'}, failed {len(self.failed)}; "
            f"{speed:.1f}/s, {left / speed / 60 if speed else 0:.0f} min left",
            flush=True,
        )
        if shutil.disk_usage(self.index.path).free < KEEP_FREE:
            print(f"Less than {KEEP_FREE / 1e9:.0f} GB are free on the disk, stopping", flush=True)
            STOP.set()


def take(path: Path) -> io.IOBase | None:
    """Lock a file, so that no two runs ask the same source. None if another run has it."""
    file = path.open("w")
    try:
        fcntl.flock(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        file.close()
        return None
    return file


def is_busy(path: Path) -> bool:
    file = take(path)
    if file:
        file.close()
    return file is None


def ask_archive(source: Archive, lists: Lists, run: Run, out: Path, limit: int | None) -> None:
    """Ask the archive for the apps that Google Play does not have, as long as new ones come."""
    note = out / "archive.stopped"
    while not note.exists() and (limit is None or run.done < limit):
        sure = not is_busy(out / "stores.lock")
        lists.index.refresh()
        todo = lists.for_archive(sure, run.failed)
        group = todo[: 200 if limit is None else min(200, limit - run.done)]
        if group:
            run.work(group, source.find, len(todo) - len(group))
        elif sure:
            return
        elif STOP.wait(30):
            raise Stopped
        if run.refusal:
            note.write_text(f"{run.refusal}, {datetime.date.today()}\n", "utf-8")
    if note.exists():
        why = note.read_text("utf-8").strip()
        rest = lists.for_archive(True, set())
        for app in rest:
            lists.index.add(line(app, {}, f"{lists.index.lines[app]['status']}; archive: not asked, it refused ({why})"))
        print(f"The archive refused ({why}), {len(rest)} apps are left without a picture", flush=True)


def by_hand(web: Web, index: Index, out: Path, run: Run) -> None:
    """Pictures from a list that was put together by hand."""
    path = out / "by_hand.json"
    if not path.exists():
        return
    wanted = {entry["id"]: entry for entry in json.loads(path.read_text("utf-8"))}

    def find(app: str) -> dict:
        about = {"source": "web", **wanted[app]}
        try:
            local = about.pop("local", None)
            found = about | (check_picture((out / local).read_bytes()) if local else load_picture(web, about["url"]))
        except BadPicture as error:
            raise FetchError(f"{about['url']}: {error}") from error
        return line(app, found | {"file": save_picture(found, app, out)}, "found by hand")

    run.work([app for app in wanted if index.lines.get(app, {}).get("url") != wanted[app]["url"]], find)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sources = [name for names in STAGES.values() for name in names]
    parser.add_argument(
        "--source", nargs="+", choices=sources, default=sources, metavar="NAME", help="ask only these (default: all)"
    )
    parser.add_argument("--limit", type=int, help="stop after this many apps of each source")
    parser.add_argument("--tidy", action="store_true", help="only leave one line per app in index.jsonl")
    parser.add_argument("--more", type=int, default=45_000, help="apps beyond the first three packs (default: 45000)")
    parser.add_argument("--rate", type=float, default=5, help="pages of Google Play per second (default: 5)")
    parser.add_argument("--jobs", type=int, default=6, help="apps looked up at the same time (default: 6)")
    parser.add_argument("--seed", type=int, default=1, help="number that mixes apps of the same rank (default: 1)")
    parser.add_argument("--every", type=int, default=200, help="apps between two lines of progress (default: 200)")
    parser.add_argument("--ref", type=Path, default=ROOT / "ref", help="folder with work/ and online/ (default: ref)")
    args = parser.parse_args()

    out = args.ref / "online"
    (out / "icons").mkdir(parents=True, exist_ok=True)

    def interrupt(*_) -> None:
        print("Stopping, the same command goes on from here", flush=True)
        STOP.set()
        signal.signal(signal.SIGINT, signal.SIG_DFL)

    signal.signal(signal.SIGINT, interrupt)
    signal.signal(signal.SIGTERM, interrupt)

    index = Index(out / "index.jsonl")
    if args.tidy:
        done = index.tidy()
        state = "one line for each" if done else "left alone, another run is at work"
        print(f"{index.path}: {len(index.lines)} apps, {state}")
        return 0 if done else 1
    lists = Lists(args.ref / "work", index)
    web = Web(
        [
            Pace("play.google.com", args.rate),
            Pace("play-lh.googleusercontent.com", 20),
            Pace("f-droid.org", 2),
            Pace("apt.izzysoft.de", 2),
            Pace("web.archive.org", 2, at_once=4, last=True),
        ]
    )
    failed = 0
    try:
        for stage, names in STAGES.items():
            asked = [name for name in names if name in args.source]
            if not asked:
                continue
            lock = take(out / f"{stage}.lock")
            if not lock:
                print(f"{', '.join(names)}: another run is at work on this", file=sys.stderr)
                return 1
            index.refresh()
            run = Run(index, args.jobs, args.every)
            print(f"{', '.join(asked)}: {len(index.lines)} of {len(lists.apps)} apps have a line", flush=True)
            if stage == "stores":
                todo = [app for app in lists.wanted(args.more, args.seed) if app not in index.lines]
                run.work(todo[: args.limit], Stores(web, lists, asked, out).find)
            elif stage == "archive":
                ask_archive(Archive(web, lists, index, out), lists, run, out, args.limit)
            else:
                by_hand(web, index, out, run)
            run.tell(0)
            failed += len(run.failed)
            lock.close()
    except Stopped:
        return 1
    except FetchError as error:
        print(error, file=sys.stderr)
        return 1
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
