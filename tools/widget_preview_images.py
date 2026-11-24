#!/usr/bin/env python3
"""Draws the widgets' picker preview images (drawable/widget_<name>_preview_image.xml).

Launchers before Android 12, and some later ones such as OPPO's, show android:previewImage
instead of the preview layout. A vector drawable holds no text, so this script draws each
preview layout (layout/widget_<name>_preview.xml) as vector paths: its shapes, and its text
as Roboto's outlines. Colours stay @color references, so night mode and dynamic colour apply.

Where things go comes from WidgetPreviewShots, which lays each preview layout out at the
widget's default size and writes widget-<name>-preview-layout.json: run it first.

    ./gradlew :app:testDebugUnitTest --tests '*WidgetPreviewShots*'
    python3 tools/widget_preview_images.py --font <Roboto variable font>

The font is Roboto's variable TTF (wght axis), as in Android Studio's layoutlib:
/Applications/Android Studio.app/Contents/plugins/design-tools/resources/layoutlib/data/fonts/Roboto-Regular.ttf
Needs fontTools (pip install fonttools).
"""
import argparse
import json
import os
import xml.etree.ElementTree as ET

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

A = "{http://schemas.android.com/apk/res/android}"
WIDGETS = {
    "agenda": "Schedule", "today": "Today", "next": "Next event", "month": "Month",
    "tasks": "Tasks", "countdown": "Countdowns", "habits": "Habits",
}


def n(v):
    return f"{v:.2f}".rstrip("0").rstrip(".")


def rounded(x, y, w, h, r):
    r = max(0.0, min(r, w / 2, h / 2))
    if r == 0:
        return f"M{n(x)},{n(y)} H{n(x + w)} V{n(y + h)} H{n(x)} Z"
    return (f"M{n(x + r)},{n(y)} H{n(x + w - r)} A{n(r)},{n(r)} 0 0 1 {n(x + w)},{n(y + r)} V{n(y + h - r)} "
            f"A{n(r)},{n(r)} 0 0 1 {n(x + w - r)},{n(y + h)} H{n(x + r)} A{n(r)},{n(r)} 0 0 1 {n(x)},{n(y + h - r)} "
            f"V{n(y + r)} A{n(r)},{n(r)} 0 0 1 {n(x + r)},{n(y)} Z")


def dp(v):
    return float(v.removesuffix("dp")) if v else 0.0


class Text:
    def __init__(self, font_path):
        self.font = TTFont(font_path)
        self.cmap = self.font.getBestCmap()
        self.sets = {}
        self.upem = self.font["head"].unitsPerEm

    def glyphs(self, weight):
        if weight not in self.sets:
            self.sets[weight] = self.font.getGlyphSet(location={"wght": weight})
        return self.sets[weight]

    def path(self, text, x, base, size, weight):
        """The outline of [text] set at [size] dp from [x] on [base], or the characters Roboto lacks."""
        gs = self.glyphs(weight)
        s = size / self.upem
        pen = SVGPathPen(gs, ntos=n)
        missing = []
        for ch in text:
            name = self.cmap.get(ord(ch))
            if name is None:
                missing.append((ch, x))
                x += size * 0.6
                continue
            g = gs[name]
            g.draw(TransformPen(pen, (s, 0, 0, -s, x, base)))
            x += g.width * s
        return pen.getCommands(), missing


def check_mark(x, base, size):
    """A tick, for the ✓ Android draws from a fallback font."""
    w = size * 0.8
    t = size * 0.13
    top = base - size * 0.7
    return (f"M{n(x)},{n(top + w * 0.5)} L{n(x + w * 0.36)},{n(top + w * 0.86)} L{n(x + w)},{n(top + w * 0.1)} "
            f"L{n(x + w - t)},{n(top + w * 0.1 - t * 0.2)} L{n(x + w * 0.36)},{n(top + w * 0.86 - t * 1.4)} "
            f"L{n(x + t * 0.9)},{n(top + w * 0.5 - t * 0.9)} Z")


def draw(name, res, shots, text):
    root = ET.parse(f"{res}/layout/widget_{name}_preview.xml").getroot()
    views = list(root.iter())
    boxes = json.load(open(f"{shots}/widget-{name}-preview-layout.json"))
    if len(views) != len(boxes):
        raise SystemExit(f"{name}: {len(views)} views in the layout, {len(boxes)} laid out; rerun WidgetPreviewShots")
    w, h = boxes[0]["w"], boxes[0]["h"]
    box = {id(v): b for v, b in zip(views, boxes)}
    parent = {id(c): v for v in views for c in v}

    def inner(v):
        """The part of [v] its children and text are drawn in: a view group clips to its padding."""
        b = box[id(v)]
        pad = dp(v.get(A + "padding"))
        left = dp(v.get(A + "paddingStart")) or dp(v.get(A + "paddingHorizontal")) or pad
        right = dp(v.get(A + "paddingEnd")) or dp(v.get(A + "paddingHorizontal")) or pad
        top = dp(v.get(A + "paddingTop")) or dp(v.get(A + "paddingVertical")) or pad
        bottom = dp(v.get(A + "paddingBottom")) or dp(v.get(A + "paddingVertical")) or pad
        return b["x"] + left, b["y"] + top, b["x"] + b["w"] - right, b["y"] + b["h"] - bottom

    def clip_of(v, own):
        """Where [v] can show: inside every ancestor's padding, and for text inside its own."""
        x0, y0, x1, y1 = inner(v) if own else (0.0, 0.0, w, h)
        p = parent.get(id(v))
        while p is not None:
            a = inner(p)
            x0, y0, x1, y1 = max(x0, a[0]), max(y0, a[1]), min(x1, a[2]), min(y1, a[3])
            p = parent.get(id(p))
        return x0, y0, x1, y1

    items = []  # (colour, path, the item's extent, where it may show)

    for v in views[1:]:
        b = box[id(v)]
        bounds = (b["x"], b["y"], b["x"] + b["w"], b["y"] + b["h"])
        bg = v.get(A + "background")
        tint = v.get(A + "backgroundTint")
        shape = None
        if bg == "@drawable/widget_preview_round":
            shape = (tint, rounded(b["x"], b["y"], b["w"], b["h"], 8))
        elif bg == "@drawable/widget_preview_line":
            shape = (tint, rounded(b["x"], b["y"], b["w"], b["h"], 1.5))
        elif bg == "@drawable/widget_preview_circle":
            shape = (tint, rounded(b["x"], b["y"], b["w"], b["h"], min(b["w"], b["h"]) / 2))
        elif bg and bg.startswith("@color/"):
            shape = (bg, rounded(b["x"], b["y"], b["w"], b["h"], 0))
        if shape:
            items.append((*shape, bounds, clip_of(v, own=False)))
        lines = b.get("lines", [])
        if v.get(A + "maxLines"):
            lines = lines[: int(v.get(A + "maxLines"))]
        for line in lines:
            weight = 700 if v.get(A + "textStyle") == "bold" else 500 if v.get(A + "fontFamily") == "sans-serif-medium" else 400
            d, missing = text.path(line["text"], line["x"], line["base"], b["size"], weight)
            for ch, at in missing:
                if ch == "✓":
                    d += check_mark(at, line["base"], b["size"])
                else:
                    raise SystemExit(f"{name}: Roboto has no {ch!r}")
            if d:
                extent = (bounds[0], line["base"] - b["size"], bounds[2], line["base"] + b["size"] * 0.3)
                items.append((v.get(A + "textColor"), d, extent, clip_of(v, own=True)))

    parts = []
    for colour, d, (ex0, ey0, ex1, ey1), (cx0, cy0, cx1, cy1) in items:
        if cx1 <= cx0 or cy1 <= cy0 or ex0 >= cx1 or ey0 >= cy1 or ex1 <= cx0 or ey1 <= cy0:
            continue  # wholly cut off
        path = f'android:fillColor="{colour}"\n{{i}}    android:pathData="{d}" />'
        if ex0 >= cx0 - 0.01 and ey0 >= cy0 - 0.01 and ex1 <= cx1 + 0.01 and ey1 <= cy1 + 0.01:
            parts.append("        <path\n        " + path.format(i="        "))
        else:
            parts.append(
                f'        <group>\n            <clip-path android:pathData="{rounded(cx0, cy0, cx1 - cx0, cy1 - cy0, 0)}" />\n'
                "            <path\n            " + path.format(i="            ") + "\n        </group>"
            )
    body = "\n".join(parts)
    title = WIDGETS[name]
    out = f'''<?xml version="1.0" encoding="utf-8"?>
<!--
    The {title} widget in the widget picker where the launcher shows android:previewImage (before
    Android 12, and some later launchers such as OPPO's), at its default size of {n(w)} x {n(h)} dp.
    Generated from layout/widget_{name}_preview.xml by tools/widget_preview_images.py, its text drawn
    as Roboto's outlines: do not edit by hand. Change the preview layout, then regenerate.
-->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{n(w)}dp"
    android:height="{n(h)}dp"
    android:viewportWidth="{n(w)}"
    android:viewportHeight="{n(h)}">
    <group android:name="corners">
        <clip-path android:pathData="{rounded(0, 0, w, h, 24)}" />
        <path
            android:fillColor="@color/widget_preview_background"
            android:pathData="M0,0 H{n(w)} V{n(h)} H0 Z" />
{body}
    </group>
</vector>
'''
    open(f"{res}/drawable/widget_{name}_preview_image.xml", "w").write(out)


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--font", required=True, help="Roboto's variable TTF")
    ap.add_argument("--res", default=os.path.join(here, "../app/src/main/res"))
    ap.add_argument("--shots", default=os.path.join(here, "../app/build/outputs/roborazzi"))
    a = ap.parse_args()
    text = Text(a.font)
    for name in WIDGETS:
        draw(name, a.res, a.shots, text)


if __name__ == "__main__":
    main()
