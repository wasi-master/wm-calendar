#!/usr/bin/env python3
"""WM Calendar's icon: the WM bubble over a calendar page with its corner turned and today marked.

Writes wm-calendar.svg (full icon), wm-calendar-foreground.svg, wm-calendar-monochrome.svg and
PNG sizes here, then the app's adaptive-icon layers into app/src/main/res. Needs rsvg-convert
and ImageMagick. The bubble and monogram are WM Pass's, unchanged, so the family matches.
"""
import os, subprocess

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, '..', '..', 'app', 'src', 'main', 'res')

BG = ('#40180F', '#1F0A06')
BODY = ('#FF8F6B', '#E5533D')
FOLD = '#FFD3C4'
TODAY = '#FFF4EC'

BUBBLE_CUT = 'M43,15.9 H65 A11.1,11.1 0 0 1 76.1,27 V41 A11.1,11.1 0 0 1 65,52.1 H60.58 L54,63.2 L47.42,52.1 H43 A11.1,11.1 0 0 1 31.9,41 V27 A11.1,11.1 0 0 1 43,15.9 Z'
BUBBLE = 'M43,17.5 H65 A9.5,9.5 0 0 1 74.5,27 V41 A9.5,9.5 0 0 1 65,50.5 H58.9 L54,60 L49.1,50.5 H43 A9.5,9.5 0 0 1 33.5,41 V27 A9.5,9.5 0 0 1 43,17.5 Z'
WM = 'M45.63,39.30 L40.06,35.51V26.13L42.81 28.36V34.05L45.51 35.86V28.50L48.33 26.51V35.89L51.13 34.02V28.28L53.95 26.09V35.45L48.26 39.30Z M54.79,27.09H66.77Q67.94 27.38 67.94 28.59V36.68L64.55 38.76V29.58H63.13V36.55L59.60 38.90V29.58H58.18V38.49L54.79 40.71Z'
PAGE = 'M33,45 H75 A8,8 0 0 1 83,53 V80 L67,96 H33 A8,8 0 0 1 25,88 V53 A8,8 0 0 1 33,45 Z'
FOLD_PATH = 'M83,80 L67,96 V86 A6,6 0 0 1 73,80 Z'
TODAY_AT = (47.65, 79.6)


def rr(x, y, w, h, r):
    return f'M{x+r},{y} H{x+w-r} A{r},{r} 0 0 1 {x+w},{y+r} V{y+h-r} A{r},{r} 0 0 1 {x+w-r},{y+h} H{x+r} A{r},{r} 0 0 1 {x},{y+h-r} V{y+r} A{r},{r} 0 0 1 {x+r},{y} Z'


def circ(cx, cy, r):
    return f'M{cx},{cy} m-{r},0 a{r},{r} 0 1 0 {2*r},0 a{r},{r} 0 1 0 -{2*r},0'


def cuts():
    cells = []
    for ri, y in enumerate([66.5, 76.5, 86.5]):
        for ci, x in enumerate([30.5, 43.2, 55.9, 68.6]):
            if (ci, ri) in [(1, 1), (2, 2), (3, 2)]:
                continue
            cells.append(rr(x, y, 8.9, 6.2, 1.6))
    return ' '.join(cells + [circ(31.5, 52.5, 2.6), circ(76.5, 52.5, 2.6), circ(*TODAY_AT, 5.6)])


def foreground(mono=False):
    if mono:
        return f'''<defs><mask id="body"><rect width="108" height="108" fill="black"/><path d="{PAGE}" fill="white"/><path d="{cuts()}" fill="black"/><path d="{BUBBLE_CUT}" fill="black"/></mask>
<mask id="bubble"><rect width="108" height="108" fill="black"/><path d="{BUBBLE}" fill="white"/><path d="{WM}" fill="black"/></mask></defs>
<g transform="translate(54,54) scale(0.6972) translate(-54,-54)"><rect width="108" height="108" fill="#fff" mask="url(#body)"/>
<path d="{FOLD_PATH}" fill="#fff" fill-opacity="0.55"/><path d="{circ(*TODAY_AT, 3.4)}" fill="#fff"/><rect width="108" height="108" fill="#fff" mask="url(#bubble)"/></g>'''
    return f'''<defs><filter id="sh" x="-30%" y="-30%" width="160%" height="175%"><feDropShadow dx="0" dy="1.6" stdDeviation="1.7" flood-color="#000" flood-opacity="0.45"/></filter>
<mask id="body"><rect width="108" height="108" fill="black"/><path d="{PAGE}" fill="white"/><path d="{cuts()}" fill="black"/><path d="{BUBBLE_CUT}" fill="black"/></mask>
<linearGradient id="bodyg" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="{BODY[0]}"/><stop offset="1" stop-color="{BODY[1]}"/></linearGradient></defs>
<g transform="translate(54,54) scale(0.6972) translate(-54,-54)"><g filter="url(#sh)"><rect width="108" height="108" fill="url(#bodyg)" mask="url(#body)"/>
<path d="{FOLD_PATH}" fill="{FOLD}"/><path d="{circ(*TODAY_AT, 3.4)}" fill="{TODAY}"/><path d="{BUBBLE}" fill="#FFFFFF"/></g><path d="{WM}" fill="url(#bodyg)"/></g>'''


def svg(inner, view='0 0 108 108'):
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="108" height="108" viewBox="{view}">{inner}</svg>'


def full(view='0 0 108 108', corner=24):
    x = 0 if view.startswith('0') else 18
    size = 108 - 2 * x
    return svg(f'<defs><linearGradient id="bg" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="{BG[0]}"/><stop offset="1" stop-color="{BG[1]}"/></linearGradient>'
               f'<clipPath id="sq"><rect x="{x}" y="{x}" width="{size}" height="{size}" rx="{corner}"/></clipPath></defs>'
               f'<g clip-path="url(#sq)"><rect width="108" height="108" fill="url(#bg)"/>{foreground()}</g>', view)


def write(path, text):
    with open(path, 'w') as f:
        f.write(text)


def render(src, out, px):
    png = out if out.endswith('.png') else out + '.tmp.png'
    subprocess.run(['rsvg-convert', '-w', str(px), '-h', str(px), src, '-o', png], check=True)
    if not out.endswith('.png'):
        subprocess.run(['magick', png, '-define', 'webp:lossless=true', out], check=True)
        os.remove(png)


os.chdir(HERE)
write('wm-calendar-foreground.svg', svg(foreground()))
write('wm-calendar-monochrome.svg', svg(foreground(mono=True)))
# As a launcher shows it: the middle 72 of the 108 canvas.
write('wm-calendar.svg', full('18 18 72 72', 16))
for px in (16, 32, 48, 128, 256, 512, 1024):
    render('wm-calendar.svg', f'wm-calendar-{px}.png', px)

for dpi, px in [('mdpi', 108), ('hdpi', 162), ('xhdpi', 216), ('xxhdpi', 324), ('xxxhdpi', 432)]:
    d = os.path.join(RES, f'mipmap-{dpi}')
    os.makedirs(d, exist_ok=True)
    render('wm-calendar-foreground.svg', os.path.join(d, 'ic_launcher_fg.webp'), px)
    render('wm-calendar-monochrome.svg', os.path.join(d, 'ic_launcher_mono.webp'), px)

write(os.path.join(RES, 'drawable', 'ic_launcher_background.xml'), f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Made by assets/icon/make.py. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr name="android:fillColor">
            <gradient android:startX="0" android:startY="0" android:endX="108" android:endY="108" android:type="linear">
                <item android:color="#FF{BG[0][1:]}" android:offset="0.0" />
                <item android:color="#FF{BG[1][1:]}" android:offset="1.0" />
            </gradient>
        </aapt:attr>
    </path>
</vector>
''')
adaptive = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_fg" />
    <monochrome android:drawable="@mipmap/ic_launcher_mono" />
</adaptive-icon>
'''
write(os.path.join(RES, 'mipmap-anydpi-v26', 'ic_launcher.xml'), adaptive)
write(os.path.join(RES, 'mipmap-anydpi-v26', 'ic_launcher_round.xml'), adaptive)
print('icon written')
