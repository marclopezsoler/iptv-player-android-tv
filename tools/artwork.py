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


# The amazed face of the website's large picture.
wow = Image.open(f"{root}/docs/site/hero.webp").convert("RGBA")
wow = wow.crop(wow.getchannel("A").point(lambda v: 255 * (v > 128)).getbbox())

# Phones cut the launcher icon to their own shape and never leave it see-through. The ball is larger than that shape, so its fur is all there is.
os.makedirs(f"{res}/mipmap-anydpi", exist_ok=True)
fore = Image.new("RGBA", (432, 432)); m = wow.resize((336, round(336 * wow.height / wow.width)), Image.LANCZOS); fore.paste(m, (48, round(216 - m.height / 2)), m)
fore.save(f"{res}/drawable-nodpi/icon_front.png", optimize=True)

S = 4; size, gap = 214, 30
font = ImageFont.truetype(f"{res}/font/inter.ttf", 84 * S); font.set_variation_by_axes([32, 650])
l, t, r, b = font.getbbox("Stream", anchor="ls")
text = Image.new("L", (640 * S, 360 * S), 0)
x = (640 - (size + gap + (r - l) / S)) / 2
ImageDraw.Draw(text).text(((x + size + gap) * S - l, 180 * S - (t + b) / 2), "Stream", font=font, fill=255, anchor="ls")
mark = wow
banner = ground(640, 360); place(banner, x + size / 2, 180, size)
banner.paste("white", mask=text.resize((640, 360), Image.LANCZOS)); banner.save(f"{res}/drawable-nodpi/banner.png", optimize=True)

# The website's tab icon: the character alone, with nothing behind it.
tab = Image.new("RGBA", (1024, 1024)); m = wow.resize((1024, round(1024 * wow.height / wow.width)), Image.LANCZOS); tab.paste(m, (0, round(512 - m.height / 2)))
tab.resize((192, 192), Image.LANCZOS).save(f"{root}/docs/site/icon.png", optimize=True)

# The picture shown when somebody shares the website's address: the top of the page.
# The page's own large picture, docs/site/hero.webp, is tools/logo.py rendered at 1800 pixels.
share = Image.new("RGB", (1200, 630), (233, 233, 236))
d = ImageDraw.Draw(share); f = ImageFont.truetype(f"{res}/font/inter.ttf", 330); f.set_variation_by_axes([32, 650]); d.text((600, 290), "Stream", font=f, fill=(13, 13, 16), anchor="ms")
place(share, 600, 452, 430)
share.save(f"{root}/docs/site/share.jpg", quality=90)
