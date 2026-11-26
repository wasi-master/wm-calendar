#!/usr/bin/env python3
"""The desktop packages' icons, made from the PNGs that assets/icon/make.py writes.

Writes desktop/icons/wm-calendar.icns (macOS) and desktop/icons/wm-calendar.ico (Windows). The
Linux package uses assets/icon/wm-calendar-512.png as it is. Needs Pillow. Run it again after
the icon changes; desktop/build.gradle.kts picks the files up when they exist.
"""
import os
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ICONS = os.path.normpath(os.path.join(HERE, '..', '..', 'assets', 'icon'))
OUT = os.path.normpath(os.path.join(HERE, '..', 'icons'))


def source(px):
    """The PNG drawn at px, or the 1024 one scaled down when that size was not drawn."""
    path = os.path.join(ICONS, f'wm-calendar-{px}.png')
    if os.path.exists(path):
        return Image.open(path).convert('RGBA')
    big = Image.open(os.path.join(ICONS, 'wm-calendar-1024.png')).convert('RGBA')
    return big.resize((px, px), Image.LANCZOS)


def main():
    if not os.path.exists(os.path.join(ICONS, 'wm-calendar-1024.png')):
        sys.exit('assets/icon/wm-calendar-1024.png is missing; run assets/icon/make.py first')
    os.makedirs(OUT, exist_ok=True)

    # ICNS: Pillow writes every size macOS asks for (16 to 1024) from the largest image, and uses
    # the drawn smaller ones where they are given.
    icns = os.path.join(OUT, 'wm-calendar.icns')
    source(1024).save(icns, format='ICNS', append_images=[source(px) for px in (16, 32, 128, 256, 512)])

    # ICO: the sizes Windows shows, from 16 in the title bar to 256 in a large Explorer view.
    ico = os.path.join(OUT, 'wm-calendar.ico')
    sizes = [16, 24, 32, 48, 64, 128, 256]
    source(256).save(ico, format='ICO', sizes=[(px, px) for px in sizes], append_images=[source(px) for px in sizes if px != 256])

    print(f'wrote {icns}\nwrote {ico}')


if __name__ == '__main__':
    main()
