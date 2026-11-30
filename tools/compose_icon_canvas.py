#!/usr/bin/env python3
"""Compose the NetMusic+ icon onto a transparent 1440x1920 canvas.

Spec: canvas 1440x1920 fully transparent; icon 390x390, horizontally centred
and clearly above the vertical centre.
"""

import os
import sys

from PIL import Image

CANVAS_W, CANVAS_H = 1440, 1920
ICON = 390
# Icon centre at 33% of the canvas height: clearly above the middle (960),
# while leaving the 390 px tall icon comfortably inside the canvas.
CENTER_Y_RATIO = 0.33


def main():
    src = sys.argv[1]
    out = sys.argv[2]

    canvas = Image.new("RGBA", (CANVAS_W, CANVAS_H), (0, 0, 0, 0))
    icon = Image.open(src).convert("RGBA").resize((ICON, ICON), Image.LANCZOS)

    left = (CANVAS_W - ICON) // 2
    top = int(CANVAS_H * CENTER_Y_RATIO) - ICON // 2
    canvas.alpha_composite(icon, (left, top))
    canvas.save(out, "PNG", optimize=True)

    alpha = canvas.getchannel("A")
    bbox = alpha.getbbox()
    print("wrote", out, os.path.getsize(out), "B")
    print("canvas", canvas.size, "icon at", (left, top), "opaque bbox", bbox)
    print("icon centre y", (bbox[1] + bbox[3]) // 2,
          "ratio", round(((bbox[1] + bbox[3]) / 2) / CANVAS_H, 4))


if __name__ == "__main__":
    main()
