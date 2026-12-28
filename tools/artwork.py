#!/usr/bin/env python3
"""Places the logo (tools/logo.png, made by tools/logo.py) on the launcher icon, the TV banner and the website."""
import os
from PIL import Image, ImageDraw, ImageFont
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


# Phones cut the launcher icon to their own shape, so the ball stands alone and well inside, over a plain ground.
os.makedirs(f"{res}/mipmap-anydpi", exist_ok=True)
fore = Image.new("RGBA", (432, 432)); m = mark.resize((250, round(250 * mark.height / mark.width)), Image.LANCZOS); fore.paste(m, (91, round(216 - m.height / 2)), m)
fore.save(f"{res}/drawable-nodpi/icon_front.png", optimize=True)

S = 4; size, gap = 214, 30
font = ImageFont.truetype(f"{res}/font/inter.ttf", 84 * S); font.set_variation_by_axes([32, 650])
l, t, r, b = font.getbbox("Stream", anchor="ls")
text = Image.new("L", (640 * S, 360 * S), 0)
x = (640 - (size + gap + (r - l) / S)) / 2
ImageDraw.Draw(text).text(((x + size + gap) * S - l, 180 * S - (t + b) / 2), "Stream", font=font, fill=255, anchor="ls")
banner = ground(640, 360); place(banner, x + size / 2, 180, size)
banner.paste("white", mask=text.resize((640, 360), Image.LANCZOS)); banner.save(f"{res}/drawable-nodpi/banner.png", optimize=True)

# The website's tab icon has the amazed face of the website's large picture.
big = ground(1024, 1024); wow = Image.open(f"{root}/docs/site/hero.webp").convert("RGBA").resize((820, 820), Image.LANCZOS); big.paste(wow, (102, 102), wow)
corners = Image.new("L", (1024, 1024), 0); ImageDraw.Draw(corners).rounded_rectangle((0, 0, 1023, 1023), 230, fill=255); big.putalpha(corners)
big.resize((192, 192), Image.LANCZOS).save(f"{root}/docs/site/icon.png", optimize=True)

# The picture shown when somebody shares the website's address: the top of the page.
# The page's own large picture, docs/site/hero.webp, is tools/logo.py rendered at 1800 pixels.
share = Image.new("RGB", (1200, 630), (233, 233, 236))
d = ImageDraw.Draw(share); f = ImageFont.truetype(f"{res}/font/inter.ttf", 330); f.set_variation_by_axes([32, 650]); d.text((600, 290), "Stream", font=f, fill=(13, 13, 16), anchor="ms")
place(share, 600, 452, 430)
share.save(f"{root}/docs/site/share.jpg", quality=90)
