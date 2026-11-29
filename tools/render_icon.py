#!/usr/bin/env python3
"""Render the NetMusic+ launcher icon (vector) to a PNG for the README.

Mirrors app/src/main/res/drawable/ic_launcher_bg.xml + ic_launcher_fg.xml at a
108-unit viewport, supersampled 4x, then downscaled.
"""

import sys
from PIL import Image, ImageDraw

SS = 4            # supersample factor
SIZE = 512        # final pixel size
U = SIZE * SS / 108.0   # units -> pixels

BG = (0x0B, 0x0C, 0x0F, 255)
DISC = (0x14, 0x18, 0x21, 255)
ACCENT = (0xFF, 0x2E, 0x55, 255)
RING = (0x2E, 0x33, 0x40, 255)
WHITE = (0xFF, 0xFF, 0xFF, 255)

CX = CY = 54.0


def px(v):
    return v * U


def circle(draw, cx, cy, r, fill=None, outline=None, width=0):
    box = [px(cx - r), px(cy - r), px(cx + r), px(cy + r)]
    draw.ellipse(box, fill=fill, outline=outline, width=max(1, int(width)))


def build():
    n = SIZE * SS
    img = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    # rounded-square background (matches the android:background of the icon)
    radius = n * 0.22
    d.rounded_rectangle([0, 0, n - 1, n - 1], radius=radius, fill=BG)

    # vinyl disc
    circle(d, CX, CY, 34, fill=DISC)
    circle(d, CX, CY, 34, outline=ACCENT, width=round(px(2.6)))
    for r in (26, 20, 14):
        circle(d, CX, CY, r, outline=RING, width=max(1, round(px(1.1))))
    circle(d, CX, CY, 9, fill=ACCENT)
    circle(d, CX, CY, 2.6, fill=BG)

    # eighth-note pair (white), as in ic_launcher_fg.xml
    d.rectangle([px(66.1), px(36), px(67.9), px(52)], fill=WHITE)
    d.rectangle([px(56.1), px(41.6), px(57.9), px(55)], fill=WHITE)
    d.polygon([(px(67.9), px(36)), (px(57.9), px(41.6)),
               (px(57.9), px(43.6)), (px(67.9), px(38))], fill=WHITE)
    circle(d, 62.0, 50.4, 5.0, fill=WHITE)   # right note head
    circle(d, 52.0, 53.4, 5.0, fill=WHITE)   # left note head

    return img.resize((SIZE, SIZE), Image.LANCZOS)


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "icon.png"
    build().save(out, "PNG", optimize=True)
    print("wrote", out)
