#!/usr/bin/env python3
"""Clocks that show the real time, for launchers that turn the hands (<dynamic-clock> in appfilter.xml: Lawnchair, Kvaesitso, Neo Launcher).

Such an icon has to be an adaptive one whose foreground is a list of layers, with hands in <rotate>. Because the launcher cuts
adaptive icons into its own shape, these clocks are extra icons to choose by hand; clock apps get the normal ones by themselves.

Writes res/drawable-v26/live_clock_COLOUR.xml (white dial) and live_clock_COLOUR_ring.xml (white ring and hands)
"""
import argparse
import sys
from pathlib import Path

from make_extras import COLOURS

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "app/src/main/res/drawable-v26"
STEP = 36 / 88.2            # dp of an adaptive icon for one unit of the normal icons (their circle has a radius of 88.2 of 208)
HOUR, MINUTE = 10, 10       # what a launcher shows that does not turn the hands
SHADOW, LIGHT = 0.12, 0.167
HEAD = '<?xml version="1.0" encoding="utf-8"?>\n<!-- Made by tools/make_clocks.py -->\n'
SPACES = 'xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"'


def dp(units: float) -> str:
    """A place on the 208 canvas -> on the 108 dp canvas"""
    return f"{54 + (units - 104) * STEP:.2f}"


def alpha(share: float, colour: str = "000000") -> str:
    return f"#{round(share * 255):02X}{colour}"


def circle(radius: float, hole: bool = False) -> str:
    """A hole goes the other way round than the larger circle that it is in."""
    return f"M54,{54 - radius:.2f}a{radius:.2f},{radius:.2f} 0 1 {'1 -0.01' if hole else '0 0.01'},0z"


def vector(body: str) -> str:
    return f'<vector android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">{body}</vector>'


def shadow(radius: float, hole: float = 0) -> str:
    """The long shadow of a round thing in the middle, or of the inner edge of a ring"""
    a, far = radius * 0.7071, 70
    fill = f'<aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="{dp(104)}" android:startY="{dp(104)}" android:endX="{dp(150.75)}" ' \
           f'android:endY="{dp(150.75)}" android:startColor="{alpha(SHADOW)}" android:endColor="{alpha(0)}"/></aapt:attr>'
    band = f"M{54 + a:.2f},{54 - a:.2f}l{far},{far}l{-2 * a:.2f},{2 * a:.2f}l{-far},{-far}z"
    if not hole:
        return f'<path android:pathData="{band}">{fill}</path>'
    # Inside a ring everything is in the shadow of its upper left half. The band above covers the lower right half already
    b = hole * 0.7071
    half = f"M{54 + b:.2f},{54 - b:.2f}A{hole:.2f},{hole:.2f} 0 0 0 {54 - b:.2f},{54 + b:.2f}z"
    return f'<path android:pathData="{band}">{fill}</path><path android:fillColor="{alpha(SHADOW)}" android:pathData="{half}"/>'


def hand(length: float, wide: float, colour: str) -> str:
    """Drawn upright. It starts in the middle, which is where it turns."""
    r = wide / 2
    path = f"M{54 - r:.2f},54v{-(length - r):.2f}a{r:.2f},{r:.2f} 0 0 1 {wide:.2f},0v{length - r:.2f}a{r:.2f},{r:.2f} 0 0 1 {-wide:.2f},0z"
    return vector(f'<path android:fillColor="#{colour}" android:pathData="{path}"/>')


def turning(drawable: str, start: int, whole: int) -> str:
    """The launcher sets the level: minutes since the shown time. 10000 levels make `whole` degrees."""
    return f'<item><aapt:attr name="android:drawable"><rotate android:fromDegrees="{start}" android:toDegrees="{start + whole}" android:pivotX="50%" android:pivotY="50%">' \
           f'<aapt:attr name="android:drawable">{drawable}</aapt:attr></rotate></aapt:attr></item>'


def clock(colour: str, ring: bool) -> str:
    ground = vector(f'<path android:fillColor="#{colour}" android:pathData="M0,0h108v108h-108z"/><path android:pathData="M0,0h108v108h-108z"><aapt:attr name="android:fillColor">'
                    f'<gradient android:type="radial" android:centerX="{dp(41.2)}" android:centerY="{dp(41.2)}" android:gradientRadius="{89.7 * STEP:.2f}" '
                    f'android:startColor="{alpha(LIGHT, "FFFFFF")}" android:endColor="{alpha(0, "FFFFFF")}"/></aapt:attr></path>')
    radius = 48 * STEP
    if ring:
        inner = radius - 8.5 * STEP
        dial = shadow(radius, inner) + f'<path android:fillColor="#FFFFFF" android:pathData="{circle(radius)}{circle(inner, True)}"/>'
        hands, long_, short = "FFFFFF", 29 * STEP, 20 * STEP
    else:
        marks = "".join(f'<path android:fillColor="#{colour}" android:pathData="{p}"/>' for p in
                        ("M53.2,37.2h1.6v3.2h-1.6z", "M53.2,67.6h1.6v3.2h-1.6z", "M37.2,53.2h3.2v1.6h-3.2z", "M67.6,53.2h3.2v1.6h-3.2z"))
        dial = shadow(radius) + f'<path android:fillColor="#FFFFFF" android:pathData="{circle(radius)}"/>' + marks
        hands, long_, short = colour, 35 * STEP, 24 * STEP
    layers = f'<item><aapt:attr name="android:drawable">{vector(dial)}</aapt:attr></item>' + turning(hand(short, 7.5 * STEP, hands), HOUR * 30, 5000) \
        + turning(hand(long_, 6 * STEP, hands), MINUTE * 6, 60000)
    return f'{HEAD}<adaptive-icon {SPACES}>\n<background><aapt:attr name="android:drawable">{ground}</aapt:attr></background>\n' \
           f'<foreground><aapt:attr name="android:drawable"><layer-list>{layers}</layer-list></aapt:attr></foreground>\n</adaptive-icon>\n'


def names() -> list[str]:
    return [f"live_clock_{name}{kind}" for name in COLOURS for kind in ("", "_ring")]


def entries() -> list[str]:
    """What appfilter.xml says about them. Layer 0 is the dial."""
    return [f'\t<dynamic-clock drawable="{n}" defaultHour="{HOUR}" defaultMinute="{MINUTE}" defaultSecond="0" hourLayerIndex="1" minuteLayerIndex="2" secondLayerIndex="-1"/>' for n in names()]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, default=OUT, help="folder for the files (default app/src/main/res/drawable-v26)")
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    for name, colour in COLOURS.items():
        for kind in ("", "_ring"):
            (args.out / f"live_clock_{name}{kind}.xml").write_text(clock(colour, bool(kind)))
    print(len(names()), "clocks in", args.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
