#!/usr/bin/env python3
"""Places the logo (tools/logo.png, made by tools/logo.py) on the launcher icon, the TV banner and the website."""
import os
from PIL import Image, ImageDraw, ImageFilter, ImageFont
root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
res = f"{root}/app/src/main/res"

mark = Image.open(f"{root}/tools/logo.png").convert("RGBA")
Image.frombytes("RGBA", mark.size, mark.tobytes()).save(f"{root}/tools/logo.png", optimize=True)  # drops what the renderer wrote about the computer
# The ball is centred by its fur, not by a stray hair.
mark = mark.crop(mark.getchannel("A").point(lambda v: 255 * (v > 128)).getbbox())

def ground(w, h):
    im = Image.new("RGB", (w, h)); d = ImageDraw.Draw(im)
    for y in range(h):
        t = y / h; d.line([(0, y), (w, y)], fill=(int(28 - 20 * t), int(28 - 20 * t), int(34 - 23 * t)))
    return im

def place(im, cx, cy, width):
    m = mark.resize((width, round(width * mark.height / mark.width)), Image.LANCZOS)
    im.paste(m, (round(cx - m.width / 2), round(cy - m.height / 2)), m)

icon = ground(432, 432); place(icon, 216, 216, 316); icon.save(f"{res}/drawable-nodpi/icon.png", optimize=True)

S = 4; size, gap = 214, 30
font = ImageFont.truetype(f"{res}/font/inter.ttf", 84 * S); font.set_variation_by_axes([32, 650])
l, t, r, b = font.getbbox("Stream", anchor="ls")
text = Image.new("L", (640 * S, 360 * S), 0)
x = (640 - (size + gap + (r - l) / S)) / 2
ImageDraw.Draw(text).text(((x + size + gap) * S - l, 180 * S - (t + b) / 2), "Stream", font=font, fill=255, anchor="ls")
banner = ground(640, 360); place(banner, x + size / 2, 180, size)
banner.paste("white", mask=text.resize((640, 360), Image.LANCZOS)); banner.save(f"{res}/drawable-nodpi/banner.png", optimize=True)

big = ground(1024, 1024); place(big, 512, 512, 780)
corners = Image.new("L", (1024, 1024), 0); ImageDraw.Draw(corners).rounded_rectangle((0, 0, 1023, 1023), 230, fill=255); big.putalpha(corners)
big.resize((192, 192), Image.LANCZOS).save(f"{root}/docs/site/icon.png", optimize=True)

side = max(mark.size); hero = Image.new("RGBA", (side, side)); hero.paste(mark, ((side - mark.width) // 2, (side - mark.height) // 2))
hero.resize((480, 480), Image.LANCZOS).save(f"{root}/docs/site/logo.webp", quality=88, method=6)

# The picture shown when somebody shares the website's address, lit by the two lenses.
share = ground(1200, 630)
for x, colour in ((150, (255, 59, 78)), (560, (34, 199, 255))):
    light = Image.new("L", share.size); ImageDraw.Draw(light).ellipse((x - 170, 145, x + 170, 485), fill=70); share.paste(colour, mask=light.filter(ImageFilter.GaussianBlur(90)))
place(share, 340, 315, 400)
d = ImageDraw.Draw(share); f = ImageFont.truetype(f"{res}/font/inter.ttf", 132); f.set_variation_by_axes([32, 300]); d.text((590, 300), "Stream", font=f, fill="white", anchor="ls")
f = ImageFont.truetype(f"{res}/font/inter.ttf", 34); f.set_variation_by_axes([32, 400])
for i, line in enumerate(("A private IPTV player for your TV.", "No ads, no trackers, no account.")): d.text((598, 366 + i * 48), line, font=f, fill=(196, 200, 212), anchor="ls")
share.save(f"{root}/docs/site/share.jpg", quality=90)
