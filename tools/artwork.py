#!/usr/bin/env python3
"""Draws the launcher icon and TV banner: a screen inside a screen, lit from the far end.
Every frame shares one centre and keeps the same distance to the next, and all have the same corners."""
import os
from PIL import Image, ImageDraw, ImageFilter, ImageFont
res = os.path.join(os.path.dirname(__file__), "../app/src/main/res")
S = 4
FRAMES = [(59, 31, 74), (107, 42, 91), (168, 58, 98), (224, 96, 90)]
W, H, STEP, R = 152, 124, 10.5, 11

def ground(w, h):
    im = Image.new("RGB", (w, h)); d = ImageDraw.Draw(im)
    for y in range(h):
        t = y / h; d.line([(0, y), (w, y)], fill=(int(36 - 24 * t), int(20 - 13 * t), int(44 - 28 * t)))
    return im

def glow(im, box, colour, strength, blur):
    m = Image.new("L", im.size); ImageDraw.Draw(m).ellipse(box, fill=int(255 * strength))
    im.paste(colour, mask=m.filter(ImageFilter.GaussianBlur(blur)))

def portal(im, cx, cy, k):
    """k: pixels per unit; the mark is 152 by 124 units."""
    glow(im, [cx - 88 * k, cy - 74 * k, cx + 88 * k, cy + 74 * k], (255, 122, 92), .30, 16 * k)
    box = lambda i, e=0: [cx - (W / 2 - i * STEP - e) * k, cy - (H / 2 - i * STEP - e) * k, cx + (W / 2 - i * STEP - e) * k, cy + (H / 2 - i * STEP - e) * k]
    radius = R * k
    for i, c in enumerate(FRAMES):
        rim = tuple(int(v + (255 - v) * (.20 + .07 * i)) for v in c)
        d = ImageDraw.Draw(im)
        d.rounded_rectangle(box(i), radius, fill=rim)
        d.rounded_rectangle(box(i, 1.1), radius - 1.1 * k, fill=c)
    # The lit screen at the end, brighter at the top.
    m = Image.new("L", im.size); ImageDraw.Draw(m).rounded_rectangle(box(4), radius, fill=255)
    halo = m.filter(ImageFilter.GaussianBlur(5 * k)); im.paste((255, 190, 130), mask=halo.point(lambda v: int(v * .7)))
    x0, y0, x1, y1 = box(4); light = Image.new("RGB", im.size); d = ImageDraw.Draw(light)
    for y in range(int(y0), int(y1) + 2):
        t = min(1, max(0, (y - y0) / (y1 - y0))); d.line([(x0 - 1, y), (x1 + 1, y)], fill=(255, int(243 - 70 * t), int(208 - 110 * t)))
    im.paste(light, mask=m)
    # The triangle's centre of mass, not its box, sits in the middle.
    a, b, r = 5.6 * k, 9.2 * k, 2.6 * k; p = [(cx - a, cy - b), (cx + 2 * a, cy), (cx - a, cy + b)]; d = ImageDraw.Draw(im); ink = (84, 22, 54)
    d.polygon(p, fill=ink); d.line(p + p[:2], fill=ink, width=int(2 * r), joint="curve")
    for x, y in p: d.ellipse([x - r, y - r, x + r, y + r], fill=ink)

if __name__ == "__main__":
    i = ground(432 * S, 432 * S); portal(i, 216 * S, 216 * S, 2.05 * S); i.resize((432, 432), Image.LANCZOS).save(f"{res}/drawable-nodpi/icon.png")
    b = ground(640 * S, 360 * S); k = 1.45 * S; gap = 26 * S
    f = ImageFont.truetype(f"{res}/font/inter.ttf", 84 * S); f.set_variation_by_axes([32, 650])
    l, t, r, u = f.getbbox("Stream", anchor="ls")
    x = (640 * S - (W * k + gap + r - l)) / 2
    portal(b, x + W * k / 2, 180 * S, k)
    ImageDraw.Draw(b).text((x + W * k + gap - l, 180 * S - (t + u) / 2), "Stream", font=f, fill="white", anchor="ls")
    b.resize((640, 360), Image.LANCZOS).save(f"{res}/drawable-nodpi/banner.png")
