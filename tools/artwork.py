#!/usr/bin/env python3
"""Draws the launcher icon and TV banner: an open window with warm light."""
import os
from PIL import Image, ImageDraw, ImageFont
res = os.path.join(os.path.dirname(__file__), "../app/src/main/res")
def ground(w, h):
    im = Image.new("RGB", (w, h)); d = ImageDraw.Draw(im)
    for y in range(h):
        t = y / h; d.line([(0, y), (w, y)], fill=(int(28 - 16 * t), int(30 - 17 * t), int(40 - 20 * t)))
    return im
def window(im, cx, cy, s):
    d = ImageDraw.Draw(im); w, h = s * .72, s; r = s * .1; g = s * .045
    for i, (x0, y0) in enumerate([(cx - w / 2, cy - h / 2), (cx + g / 2, cy - h / 2), (cx - w / 2, cy + g / 2), (cx + g / 2, cy + g / 2)]):
        d.rounded_rectangle([x0, y0, x0 + w / 2 - g / 2, y0 + h / 2 - g / 2], r, fill=[(255, 214, 140), (255, 186, 110), (255, 150, 96), (240, 112, 92)][i])
S = 4
i = ground(432 * S, 432 * S); window(i, 216 * S, 216 * S, 210 * S); i.resize((432, 432), Image.LANCZOS).save(f"{res}/drawable-nodpi/icon.png")
b = ground(640 * S, 360 * S); window(b, 150 * S, 180 * S, 150 * S)
f = ImageFont.truetype(f"{res}/font/inter.ttf", 78 * S); f.set_variation_by_axes([32, 650])
ImageDraw.Draw(b).text((236 * S, 180 * S), "Finestra", font=f, fill="white", anchor="lm"); b.resize((640, 360), Image.LANCZOS).save(f"{res}/drawable-nodpi/banner.png")
