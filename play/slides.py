"""Store graphics for WM Calendar, in the style of WM Pass's and WM Keyboard's (play/ there).

Each phone slide is a headline, a line under it, a row of feature chips and a framed screen from
app/build/play-shots/, which PlayShots.kt draws over a made-up calendar:

    ./gradlew :app:testDebugUnitTest --tests 'com.wasimaster.wmcalendar.PlayShots'
    python3 play/slides.py

Two sets, because the stores take different numbers:

  - F-Droid reads fastlane/metadata/android/en-US/ and takes any number of screenshots, so it
    gets every slide.
  - Google Play takes at most eight phone screenshots. Its listing lives in
    fastlane/play/metadata/android/en-US/ (fastlane supply's metadata_path), with the first
    eight slides, the feature graphic, the icon and both tablet sets.

Phone slides are 1200x2400 JPEGs (1:2, the tallest shape Play takes). Tablet slides lie on their side,
the words on the left and the tablet on the right: 1920x1080 for the 7-inch set and 2560x1440
for the 10-inch one. Also written: the 1024x500 feature graphic, the 512 px icon, and a 1280x640
banner for the README and GitHub's social preview (.github/media/).

    python3 play/slides.py            # everything
    python3 play/slides.py tablets    # only the tablet sets
"""

from __future__ import annotations

import shutil
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[1]
SHOTS = ROOT / "app/build/play-shots"
FONTS = ROOT / "vendor/wm-suite/theme/src/main/res/font"
LOGO = ROOT / "assets/icon/wm-calendar-1024.png"
FDROID = ROOT / "fastlane/metadata/android/en-US/images"
PLAY = ROOT / "fastlane/play/metadata/android/en-US/images"
MEDIA = ROOT / ".github/media"

PLAY_PHONE_LIMIT = 8

SS = 2  # drawn at twice the size, then scaled down, so edges stay clean
W, H = 1200, 2400

# The icon's colours: a coral page on a dark brown tile.
GROUND = (22, 10, 7)          # #160A07, darker than the tile so the icon stands out
TILE = (64, 24, 15)           # #40180F
CORAL = (255, 143, 107)       # #FF8F6B
TOMATO = (229, 83, 61)        # #E5533D
PEACH = (255, 211, 196)       # #FFD3C4
GOLD = (240, 180, 70)         # #F0B446
WHITE = (255, 255, 255)
BODY = (214, 190, 182)
CHIP_TEXT = (240, 226, 220)
FOOTER = "No ads. No tracking. Open source."

_fonts: dict[tuple, ImageFont.FreeTypeFont] = {}


def font(name: str, size: int) -> ImageFont.FreeTypeFont:
    key = (name, size)
    if key not in _fonts:
        _fonts[key] = ImageFont.truetype(str(FONTS / f"{name}.ttf"), size * SS)
    return _fonts[key]


def width(s: str, f) -> int:
    d = ImageDraw.Draw(Image.new("RGB", (8, 8)))
    b = d.textbbox((0, 0), s, font=f)
    return (b[2] - b[0]) // SS


def blob(img, cx, cy, r, color, alpha=80, blur=220):
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).ellipse([(cx - r) * SS, (cy - r) * SS, (cx + r) * SS, (cy + r) * SS], fill=color + (alpha,))
    layer = layer.filter(ImageFilter.GaussianBlur(blur * SS))
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"))


def vignette(img, strength=110):
    w, h = img.size
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).ellipse([-w * 0.25, -h * 0.18, w * 1.25, h * 1.12], fill=strength)
    mask = mask.filter(ImageFilter.GaussianBlur(min(w, h) // 6))
    img.paste(Image.composite(img, Image.new("RGB", (w, h)), mask.point(lambda p: 255 - (strength - p))))


def grain(img, opacity=6):
    w, h = img.size
    noise = Image.effect_noise((w // 2, h // 2), 22).resize((w, h))
    img.paste(Image.blend(img, Image.merge("RGB", (noise, noise, noise)), opacity / 255))


def gradient(size, c1, c2):
    g = Image.new("RGB", (256, 1))
    for x in range(256):
        t = x / 255
        g.putpixel((x, 0), tuple(int(c1[i] + (c2[i] - c1[i]) * t) for i in range(3)))
    return g.resize(size)


def text(img, xy, s, f, fill=WHITE, anchor="la"):
    ImageDraw.Draw(img).text((xy[0] * SS, xy[1] * SS), s, font=f, fill=fill, anchor=anchor)


def gradient_text(img, xy, s, f, c1=PEACH, c2=CORAL, glow=6):
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).text((xy[0] * SS, xy[1] * SS), s, font=f, fill=255)
    box = mask.getbbox()
    grad = Image.new("RGB", img.size)
    if box:
        grad.paste(gradient((box[2] - box[0], 1), c1, c2).resize((box[2] - box[0], img.size[1])), (box[0], 0))
    if glow:
        layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
        layer.paste(grad.convert("RGBA"), (0, 0), mask.filter(ImageFilter.GaussianBlur(glow * SS)))
        img.paste(Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"))
    img.paste(grad, (0, 0), mask)


def logo(size):
    return Image.open(LOGO).convert("RGBA").resize((size * SS, size * SS), Image.LANCZOS)


def headline_line(img, y, parts, size=84):
    """One centred line; parts is a list of (text, accented)."""
    f = font("manrope_bold", size)
    x = W // 2 - sum(width(s, f) for s, _ in parts) // 2
    for s, accent in parts:
        if accent:
            gradient_text(img, (x, y), s, f)
        else:
            text(img, (x, y), s, f)
        x += width(s, f)


def brand_row(img, y=92, size=60):
    f = font("inter_semibold", 34)
    total = size + 20 + width("WM Calendar", f)
    x0 = W // 2 - total // 2
    mark = logo(size)
    img.paste(mark, (x0 * SS, y * SS), mark)
    text(img, (x0 + size + 20, y + size // 2), "WM Calendar", f, fill=(240, 228, 222), anchor="lm")


def chip(d, x, y, s, accent, f, pad_x, pad_y, dot_w, h):
    w = width(s, f) + pad_x * 2 + (dot_w if accent else 0)
    outline = accent + (120,) if accent else (255, 255, 255, 30)
    d.rounded_rectangle([x * SS, y * SS, (x + w) * SS, (y + h) * SS], (h // 2) * SS,
                        fill=(255, 255, 255, 14), outline=outline, width=SS)
    tx = x + pad_x
    if accent:
        mid = y + h / 2
        r = dot_w // 4
        d.ellipse([(tx - 2) * SS, (mid - r) * SS, (tx - 2 + 2 * r) * SS, (mid + r) * SS], fill=accent + (255,))
        tx += dot_w
    d.text((tx * SS, (y + h / 2) * SS), s, font=f, fill=accent or CHIP_TEXT, anchor="lm")
    return w


def chip_row(img, y, labels):
    f = font("inter_medium", 29)
    pad_x, pad_y, gap, dot_w = 26, 15, 16, 18
    h = 34 + pad_y * 2
    d = ImageDraw.Draw(img, "RGBA")
    widths = [width(s, f) + pad_x * 2 + (dot_w if a else 0) for s, a in labels]
    x = W // 2 - (sum(widths) + gap * (len(labels) - 1)) // 2
    for s, accent in labels:
        x += chip(d, x, y, s, accent, f, pad_x, pad_y, dot_w, h) + gap


def framed(img, shot, x, y, w, bezel, radius, glow_blur=70, split="h"):
    """The screen in a slim dark bezel with a warm glow under it; returns the outer box."""
    h = int(w * shot.height / shot.width)
    ob = (x - bezel, y - bezel, x + w + bezel, y + h + bezel)

    glow = Image.new("RGBA", img.size, (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    if split == "h":
        mid = (ob[1] + ob[3]) / 2
        gd.rounded_rectangle([ob[0] * SS, ob[1] * SS, ob[2] * SS, mid * SS], (radius + bezel) * SS, fill=CORAL + (60,))
        gd.rounded_rectangle([ob[0] * SS, mid * SS, ob[2] * SS, ob[3] * SS], (radius + bezel) * SS, fill=TOMATO + (60,))
    else:
        mid = (ob[0] + ob[2]) / 2
        gd.rounded_rectangle([ob[0] * SS, ob[1] * SS, mid * SS, ob[3] * SS], (radius + bezel) * SS, fill=CORAL + (55,))
        gd.rounded_rectangle([mid * SS, ob[1] * SS, ob[2] * SS, ob[3] * SS], (radius + bezel) * SS, fill=TOMATO + (55,))
    glow = glow.filter(ImageFilter.GaussianBlur(glow_blur * SS))
    img.paste(Image.alpha_composite(img.convert("RGBA"), glow).convert("RGB"))

    shade = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(shade).rounded_rectangle([ob[0] * SS, (ob[1] + 26) * SS, ob[2] * SS, (ob[3] + 26) * SS],
                                            (radius + bezel) * SS, fill=(0, 0, 0, 180))
    shade = shade.filter(ImageFilter.GaussianBlur(40 * SS))
    img.paste(Image.alpha_composite(img.convert("RGBA"), shade).convert("RGB"))

    d = ImageDraw.Draw(img, "RGBA")
    d.rounded_rectangle([v * SS for v in ob], (radius + bezel) * SS, fill=(30, 20, 17, 255),
                        outline=(255, 255, 255, 28), width=SS)
    screen = shot.convert("RGB").resize((w * SS, h * SS), Image.LANCZOS)
    mask = Image.new("L", screen.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, screen.width, screen.height], radius * SS, fill=255)
    img.paste(screen, (x * SS, y * SS), mask)
    return ob


BLOBS = [
    ((1000, 260, CORAL), (120, 1100, TOMATO), (1050, 1900, GOLD)),
    ((180, 240, TOMATO), (1080, 1150, CORAL), (160, 2000, GOLD)),
    ((1020, 200, GOLD), (100, 1250, CORAL), (1100, 2050, TOMATO)),
]


def slide(path, lines, sub, chips, shot, n):
    img = Image.new("RGB", (W * SS, H * SS), GROUND)
    for cx, cy, c in BLOBS[n % len(BLOBS)]:
        blob(img, cx, cy, 420, c, 50)
    brand_row(img)
    y = 210
    for parts in lines:
        headline_line(img, y, parts)
        y += 108
    text(img, (W // 2, y + 20), sub, font("inter_regular", 35), fill=BODY, anchor="ma")
    chip_row(img, y + 104, chips)
    w = 860
    ob = framed(img, Image.open(SHOTS / f"{shot}.png"), (W - w) // 2, y + 230, w, bezel=9, radius=56)
    text(img, (W // 2, ob[3] + 78), FOOTER, font("inter_medium", 32), fill=BODY, anchor="ma")
    vignette(img)
    grain(img)
    save(img.resize((W, H), Image.LANCZOS), path)


# The first eight are Play's, in order; F-Droid shows them all.
SLIDES = [
    ([[("Your calendar,", False)], [("on ", False), ("your phone", True)]],
     "No account needed. Syncs only when you ask it to.",
     [("Google", CORAL), ("Outlook", None), ("CalDAV", None), ("Phone calendars", GOLD)], "month"),
    ([[("Type it ", False), ("the way", True)], [("you'd say it", True)]],
     "Read on the phone, in English, German, Spanish or French.",
     [("Quick add", CORAL), ("Voice", None), ("Templates", None)], "quickadd"),
    ([[("Every view,", False)], [("one ", False), ("pinch", True), (" apart", False)]],
     "Month, week, three days, day, schedule and year.",
     [("Drag to move", CORAL), ("Pinch to zoom", None)], "week"),
    ([[("Tasks ", False), ("beside", True)], [("your events", False)]],
     "Dates, priorities, subtasks and repeats, in every view.",
     [("Plan the day", CORAL), ("Board view", None), ("Tasks.org", None)], "tasks"),
    ([[("Habits that", False)], [("keep a ", False), ("streak", True)]],
     "Every day, some days, or a few times a week.",
     [("Streaks", CORAL), ("Targets", None), ("Widget", None)], "habits"),
    ([[("Your day ", False), ("at a glance", True)]],
     "The day's events as arcs on a 24-hour clock.",
     [("Day dial", CORAL), ("Schedule", None), ("Year heat map", None)], "dial"),
    ([[("Answer invites,", False)], [("hold back ", False), ("the spam", True)]],
     "Yes, maybe or no goes back the way the invitation came.",
     [("Yes, maybe, no", CORAL), ("Block senders", None)], "invites"),
    ([[("Make it ", False), ("yours", True)]],
     "Ready-made looks, any accent colour and true black.",
     [("Theme studio", CORAL), ("Light and dark", None), (".wmtheme files", None)], "month-dark"),
    # F-Droid only from here.
    ([[("What's next,", False)], [("in ", False), ("one list", True)]],
     "The coming days, event by event, with places and times.",
     [("Schedule", CORAL), ("Search everything", None)], "agenda"),
    ([[("A month and", False)], [("a day ", False), ("together", True)]],
     "A small month above the chosen day's events.",
     [("Month and day", CORAL), ("Swipe months", None)], "split"),
    ([[("Plan the day", False)], [("around ", False), ("your tasks", True)]],
     "Free time between events, inside your working hours.",
     [("Fit tasks", CORAL), ("Working hours", None)], "planner"),
    ([[("See where", False)], [("the time ", False), ("went", True)]],
     "Hours by calendar and weekday, against the stretch before.",
     [("Insights", CORAL), ("Week to year", None)], "insights"),
    ([[("Count down", False)], [("to ", False), ("what matters", True)]],
     "Trips, deadlines and dates that come round every year.",
     [("Countdowns", CORAL), ("Yearly", None), ("Widget", None)], "countdowns"),
    ([[("Plan across", False)], [("time zones", True)]],
     "Tap an hour and every zone shows what time it is there.",
     [("Time zones", CORAL), ("Second clock", None)], "zones"),
    ([[("A whole year", False)], [("on ", False), ("one screen", True)]],
     "Every month at once, swipe for the next year.",
     [("Year view", CORAL), ("Week numbers", None)], "year"),
    ([[("True black", True)], [("for OLED screens", False)]],
     "Any accent, the today mark in your colour.",
     [("AMOLED", GOLD), ("Accent colours", None)], "week-dark"),
    ([[("Ready-made looks,", False)], [("any ", False), ("colour", True)]],
     "Every change shows on a small calendar as you make it.",
     [("Presets", CORAL), ("Fonts", None), ("Corners", None)], "theme"),
]

# ---- tablets ----

TW, TH = 2560, 1440
TABLET_LEFT = 140
TABLET_SCREEN_W = 1560


def tablet_chip_rows(img, x, y, labels, room):
    f = font("inter_medium", 34)
    pad_x, pad_y, gap, dot_w = 30, 17, 18, 22
    h = 40 + pad_y * 2
    d = ImageDraw.Draw(img, "RGBA")
    cx = x
    for s, accent in labels:
        w = width(s, f) + pad_x * 2 + (dot_w if accent else 0)
        if cx > x and cx + w > x + room:
            cx = x
            y += h + gap
        cx += chip(d, cx, y, s, accent, f, pad_x, pad_y, dot_w, h) + gap
    return y + h


def tablet_slide(path, size, lines, sub, chips, shot, n):
    img = Image.new("RGB", (TW * SS, TH * SS), GROUND)
    for cx, cy, c in ((300, 200, CORAL), (2300, 260, GOLD), (1500, 1300, TOMATO)):
        blob(img, cx, cy, 520, c, 45)
    screen = Image.open(SHOTS / f"{shot}.png")
    sx = TW - 120 - TABLET_SCREEN_W
    sh = int(TABLET_SCREEN_W * screen.height / screen.width)
    framed(img, screen, sx, (TH - sh) // 2, TABLET_SCREEN_W, bezel=22, radius=34, glow_blur=90, split="v")

    room = sx - 22 - 80 - TABLET_LEFT
    mark = logo(64)
    img.paste(mark, (TABLET_LEFT * SS, 300 * SS), mark)
    text(img, (TABLET_LEFT + 64 + 22, 300 + 32), "WM Calendar", font("inter_semibold", 36), fill=(240, 228, 222), anchor="lm")

    pt = 92
    while pt > 56 and max(sum(width(s, font("manrope_bold", pt)) for s, _ in parts) for parts in lines) > room:
        pt -= 2
    head = font("manrope_bold", pt)
    y = 430
    for parts in lines:
        x = TABLET_LEFT
        for s, accent in parts:
            if accent:
                gradient_text(img, (x, y), s, head)
            else:
                text(img, (x, y), s, head)
            x += width(s, head)
        y += int(pt * 1.26)

    body = font("inter_regular", 40)
    line = ""
    y += 26
    for word in sub.split():
        trial = f"{line} {word}".strip()
        if width(trial, body) > room and line:
            text(img, (TABLET_LEFT, y), line, body, fill=BODY)
            y += 56
            line = word
        else:
            line = trial
    text(img, (TABLET_LEFT, y), line, body, fill=BODY)
    tablet_chip_rows(img, TABLET_LEFT, y + 96, chips, room)
    text(img, (TABLET_LEFT, TH - 300), FOOTER, font("inter_medium", 36), fill=BODY)

    vignette(img)
    grain(img)
    save(img.resize(size, Image.LANCZOS), path)


TABLET_SLIDES = [
    ([[("Your calendar,", False)], [("on ", False), ("your tablet", True)]],
     "The side menu stays open beside the month on a wide screen.",
     [("Google", CORAL), ("Outlook", None), ("CalDAV", None), ("Phone calendars", GOLD)], "tab-month"),
    ([[("Every view,", False)], [("one ", False), ("pinch", True), (" apart", False)]],
     "The whole week with room for every title.",
     [("Drag to move", CORAL), ("Keyboard shortcuts", None)], "tab-week"),
    ([[("A month and", False)], [("a day ", False), ("together", True)]],
     "A small month above the chosen day's events.",
     [("Month and day", CORAL), ("Right-click menus", None)], "tab-agenda"),
    ([[("Tasks ", False), ("beside", True)], [("your events", False)]],
     "Overdue, today, tomorrow and later, ticked off in place.",
     [("Plan the day", CORAL), ("Board view", None)], "tab-tasks"),
    ([[("Habits that", False)], [("keep a ", False), ("streak", True)]],
     "Every day, some days, or a few times a week.",
     [("Streaks", CORAL), ("Targets", None)], "tab-habits"),
    ([[("Make it ", False), ("yours", True)]],
     "Ready-made looks, any accent colour and true black.",
     [("Theme studio", CORAL), ("Light and dark", None)], "tab-dark"),
]

TABLET_SETS = [
    ("sevenInchScreenshots", (1920, 1080)),
    ("tenInchScreenshots", (2560, 1440)),
]


def save(img, path: Path):
    """A slide as JPEG at quality 90 with full colour detail, so small text stays sharp. Both
    stores take JPEG, and the grain that keeps gradients from banding makes a PNG about four
    times the size."""
    path.parent.mkdir(parents=True, exist_ok=True)
    img.convert("RGB").save(path, quality=90, subsampling=0, optimize=True, progressive=True)


def clear(folder: Path):
    folder.mkdir(parents=True, exist_ok=True)
    for old in [*folder.glob("*.png"), *folder.glob("*.jpg")]:
        old.unlink()


def tablet_sets():
    for folder, size in TABLET_SETS:
        out = PLAY / folder
        clear(out)
        for n, (lines, sub, chips, shot) in enumerate(TABLET_SLIDES, 1):
            tablet_slide(out / f"{n}.jpg", size, lines, sub, chips, shot, n)
        # F-Droid shows them too.
        clear(FDROID / folder)
        for jpg in out.glob("*.jpg"):
            shutil.copy(jpg, FDROID / folder / jpg.name)
        print("wrote", len(TABLET_SLIDES), "slides to", out, "and", FDROID / folder)


# ---- feature graphic, icon, banner ----

def card(shot, w, angle, crop=0.62):
    """The top of a screen in a dark bezel, tilted: for the feature graphic and the banner."""
    im = Image.open(SHOTS / f"{shot}.png").convert("RGB")
    im = im.crop((0, 0, im.width, int(im.height * crop)))
    h = int(w * im.height / im.width)
    pad, radius = 16, 40
    base = Image.new("RGBA", ((w + pad * 2) * SS, (h + pad * 2) * SS), (0, 0, 0, 0))
    ImageDraw.Draw(base).rounded_rectangle([0, 0, base.width - SS, base.height - SS], (radius + pad) * SS,
                                           fill=(30, 20, 17, 255), outline=(255, 255, 255, 32), width=SS)
    screen = im.resize((w * SS, h * SS), Image.LANCZOS)
    mask = Image.new("L", screen.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, screen.width, screen.height], radius * SS, fill=255)
    base.paste(screen, (pad * SS, pad * SS), mask)
    return base.rotate(angle, expand=True, resample=Image.BICUBIC)


def hero(size, title_pt, tag_pt, chip_pt, cards):
    """A logo, the name, a line and chips on the left, tilted screens on the right."""
    w, h = size
    img = Image.new("RGB", (w * SS, h * SS), GROUND)
    blob(img, int(w * 0.12), int(h * 0.25), int(h * 0.52), CORAL, 60, blur=int(h * 0.22))
    blob(img, int(w * 0.85), int(h * 0.85), int(h * 0.52), TOMATO, 50, blur=int(h * 0.22))
    blob(img, int(w * 0.73), int(h * 0.06), int(h * 0.30), GOLD, 26, blur=int(h * 0.22))

    rgba = img.convert("RGBA")
    for shot, cw, angle, x, y in cards:
        rgba.alpha_composite(card(shot, cw, angle), (x * SS, y * SS))
    left = int(w * 0.064)
    mark_size = int(h * 0.15)
    mark = logo(mark_size)
    top = int(h * 0.16)
    rgba.alpha_composite(mark, (left * SS, top * SS))
    img.paste(rgba.convert("RGB"))

    y = top + mark_size + int(h * 0.06)
    text(img, (left, y), "WM Calendar", font("manrope_bold", title_pt))
    y += int(title_pt * 1.35)
    gradient_text(img, (left + 2, y), "Your days, on your phone.", font("manrope_bold", tag_pt), PEACH, CORAL, glow=4)
    y += int(tag_pt * 1.9)
    f = font("inter_medium", chip_pt)
    d = ImageDraw.Draw(img, "RGBA")
    x = left + 2
    pad_y = int(chip_pt * 0.45)
    ch = int(chip_pt * 1.2) + pad_y * 2
    for s, a in (("No ads", CORAL), ("Quick add", None), ("Open source", GOLD)):
        x += chip(d, x, y, s, a, f, int(chip_pt * 0.74), pad_y, int(chip_pt * 0.6), ch) + int(chip_pt * 0.5)
    vignette(img, 90)
    grain(img)
    return img


def feature_graphic():
    img = hero((2048, 1000), 122, 58, 38, [
        ("month", 600, -8, 1060, 170),
        ("week-dark", 640, 6, 1440, 210),
    ])
    for out in (PLAY / "featureGraphic.png", FDROID / "featureGraphic.png"):
        out.parent.mkdir(parents=True, exist_ok=True)
        img.resize((1024, 500), Image.LANCZOS).save(out, optimize=True)
    print("wrote the feature graphic")


def banner():
    img = hero((2560, 1280), 140, 66, 42, [
        ("month", 720, -8, 1350, 230),
        ("week-dark", 760, 6, 1800, 280),
    ])
    MEDIA.mkdir(parents=True, exist_ok=True)
    img.resize((1280, 640), Image.LANCZOS).save(MEDIA / "banner.png", optimize=True)
    print("wrote", MEDIA / "banner.png")


def icon():
    im = Image.open(LOGO).convert("RGBA").resize((512, 512), Image.LANCZOS)
    for out in (PLAY / "icon.png", FDROID / "icon.png"):
        out.parent.mkdir(parents=True, exist_ok=True)
        im.save(out, optimize=True)


def phone_sets():
    fdroid = FDROID / "phoneScreenshots"
    play = PLAY / "phoneScreenshots"
    media = MEDIA / "shots"
    for folder in (fdroid, play, media):
        clear(folder)
    for n, (lines, sub, chips, shot) in enumerate(SLIDES, 1):
        out = fdroid / f"{n}.jpg"
        slide(out, lines, sub, chips, shot, n)
        if n <= PLAY_PHONE_LIMIT:
            shutil.copy(out, play / out.name)
            # A small copy for the README's row of screenshots.
            Image.open(out).resize((300, 600), Image.LANCZOS).save(media / f"{n}.png", optimize=True)
        print("wrote", out)


if __name__ == "__main__":
    if "tablets" not in sys.argv[1:]:
        phone_sets()
        feature_graphic()
        banner()
        icon()
    tablet_sets()
