"""Artwork for the fake provider's --demo mode: the open films of Blender Studio, listed in demo_films.json. Needs Pillow.

The pictures are (c) Blender Foundation, studio.blender.org, under CC BY 4.0. They are fetched once and kept in the media
folder. Posters are cropped from them, with the title added.
"""
import io, json, os, subprocess
from functools import lru_cache
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
FILMS = json.load(open(os.path.join(HERE, "demo_films.json"), encoding="utf-8"))
FOLDER = None

def fetch(media):
    global FOLDER
    FOLDER = os.path.join(media, "films"); os.makedirs(FOLDER, exist_ok=True)
    for i, f in enumerate(FILMS):
        if not os.path.exists(path(i)): subprocess.run(["curl", "-sfL", "-m", "30", "-o", path(i), f["image"]], check=True)

def path(i): return os.path.join(FOLDER, f"{i}.webp")
def film(i): return FILMS[i % len(FILMS)]
def still(i): return Image.open(path(i % len(FILMS))).convert("RGB").resize((1280, 720), Image.LANCZOS)
def out(im):
    b = io.BytesIO(); im.save(b, "JPEG", quality=90); return b.getvalue()

@lru_cache(None)
def wide(i): return out(still(i))

@lru_cache(None)
def poster(i):
    f = film(i); im = still(i); w = 480; x = min(1280 - w, max(0, int(1280 * f["focus"]) - w // 2))
    im = im.crop((x, 0, x + w, 720))
    dark = Image.new("L", (1, 720)); dark.putdata([int(225 * max(0, (y - 400) / 320) ** .8) for y in range(720)])
    im.paste((8, 8, 10), mask=dark.resize((w, 720)))
    d = ImageDraw.Draw(im); size = 92
    def face(s):
        t = ImageFont.truetype(os.path.join(HERE, "../app/src/main/res/font/inter.ttf"), s); t.set_variation_by_axes([32, 700]); return t
    words = f["title"].split()
    while max(d.textlength(x, face(size)) for x in words) > w - 60: size -= 2
    size = min(size, 78); font = face(size); lines = [""]
    for x in words:
        if d.textlength((lines[-1] + " " + x).strip(), font) <= w - 60: lines[-1] = (lines[-1] + " " + x).strip()
        else: lines.append(x)
    y = 690 - len(lines) * int(size * 1.02)
    for n, l in enumerate(lines): d.text((30, y + n * int(size * 1.02)), l, font=font, fill="white")
    return out(im)
