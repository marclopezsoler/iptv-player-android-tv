"""Draws made-up landscapes, posters and channel logos for the fake provider's --demo mode. Needs Pillow."""
import io, math, os, random
from functools import lru_cache
from PIL import Image, ImageDraw, ImageFilter, ImageFont

FONT = os.path.join(os.path.dirname(__file__), "../app/src/main/res/font")
SKIES = [("#0B1026", "#3A2A6B", "#E0708A"), ("#10243F", "#2F6C8F", "#F3C98B"), ("#1B0F2E", "#7A2F5D", "#F58F5B"),
         ("#07131F", "#134B5F", "#6FC7B0"), ("#2A1410", "#A3432C", "#F6B65C"), ("#0A0F1F", "#22396B", "#9DB7E8"),
         ("#14201A", "#3F6B4F", "#E6D9A0"), ("#1A1030", "#4A3A9A", "#D9A3E8")]
rgb = lambda s: tuple(int(s[i:i + 2], 16) for i in (1, 3, 5))
mix = lambda a, b, t: tuple(int(x + (y - x) * t) for x, y in zip(a, b))

def font(size, weight=600):
    f = next(os.path.join(FONT, n) for n in sorted(os.listdir(FONT)) if n.startswith("inter"))
    f = ImageFont.truetype(f, size)
    try: f.set_variation_by_axes([min(32, max(14, size)), weight][-len(f.get_variation_axes()):])
    except OSError: pass
    return f

def scene(seed, w, h):
    """A sky, a sun or moon, and layers of hills, city, forest or sea that get darker towards the viewer."""
    r = random.Random(f"scene{seed}"); top, mid, low = map(rgb, r.choice(SKIES)); kind = r.choice(["hills", "city", "forest", "sea"])
    im = Image.new("RGB", (w, h)); d = ImageDraw.Draw(im); horizon = int(h * r.uniform(.56, .68))
    for y in range(h):
        t = min(1, y / horizon); d.line([(0, y), (w, y)], fill=mix(top, mid, t * 2) if t < .5 else mix(mid, low, t * 2 - 1))
    for _ in range(w * h // 5000):
        x, y = r.randrange(w), int(r.random() ** 2 * horizon * .7); s = r.choice([0, 0, 1]); d.ellipse([x, y, x + s, y + s], fill=mix(top, (255, 255, 255), r.uniform(.3, .9)))
    cx, cy, R = w * r.uniform(.55, .8), horizon * r.uniform(.35, .8), min(w, h) * r.uniform(.07, .13); disc = mix(low, (255, 250, 235), .7)
    glow = Image.new("L", (w, h)); ImageDraw.Draw(glow).ellipse([cx - 3 * R, cy - 3 * R, cx + 3 * R, cy + 3 * R], fill=120)
    im.paste(Image.new("RGB", (w, h), disc), mask=glow.filter(ImageFilter.GaussianBlur(R * 1.3))); d = ImageDraw.Draw(im)
    d.ellipse([cx - R, cy - R, cx + R, cy + R], fill=disc)
    dark = mix(top, (4, 6, 12), .55)
    if kind == "sea":
        for y in range(horizon, h): d.line([(0, y), (w, y)], fill=mix(mix(low, mid, .55), dark, ((y - horizon) / (h - horizon)) ** .7))
        for _ in range(110):
            y = horizon + int((h - horizon) * r.random() ** 1.6); half = R * (.5 + 1.6 * (y - horizon) / (h - horizon)) * r.random(); x = cx + r.uniform(-half, half)
            d.line([(x - half / 2, y), (x + half / 2, y)], fill=mix(disc, mid, r.uniform(.1, .6)), width=max(1, h // 400))
    n = 2 if kind == "sea" else 4
    for k in range(n):
        t = (k + 1) / n; col = mix(mix(low, mid, .6), dark, t)
        base = horizon + (h - horizon) * (k / n) * (.05 if kind == "sea" else .85); amp = h * (.07 if kind == "sea" else .15) * (1 - .35 * t)
        waves = [(r.uniform(.6, 1.6) * 2 ** i, r.uniform(0, 6.3), .55 ** i) for i in range(5)]
        ridge = lambda x: base - amp * (.4 + sum(a * math.sin(f * 6.3 * x / max(w, h) + p) for f, p, a in waves) / 2)
        foot = (lambda x: horizon + h * .01 * (k + 1)) if kind == "sea" else (lambda x: h)
        if kind == "sea":
            side = k % 2; pts = [(x, min(foot(x), ridge(x) + abs(x - side * w) / w * amp * 3)) for x in range(0, w + 3, 3)]
            d.polygon([(0, foot(0))] + pts + [(w, foot(w))], fill=col); continue
        d.polygon([(0, h)] + [(x, ridge(x)) for x in range(0, w + 3, 3)] + [(w, h)], fill=col)
        if kind == "city" and k:
            x = 0
            while x < w:
                bw = int(h * r.uniform(.04, .09)); top_y = ridge(x) - h * r.uniform(.03, .22) * (1.15 - t / 2); d.rectangle([x, top_y, x + bw, h], fill=col); q = max(2, h // 170)
                for wy in range(int(top_y) + 2 * q, int(min(h, top_y + h * .3)), 4 * q):
                    for wx in range(x + 2 * q, x + bw - 2 * q, 4 * q):
                        if r.random() < .22: d.rectangle([wx, wy, wx + q, wy + q], fill=mix(col, (255, 214, 140), .75))
                x += bw + r.choice([0, 0, h // 90])
        if kind == "forest" and k:
            x = -10
            while x < w + 10:
                th = h * r.uniform(.05, .1) * (.6 + t); y = ridge(x) + th * .25
                for j in range(3): d.polygon([(x, y - th * (1 - j * .22)), (x - th * (.13 + .07 * j), y - th * (.55 - j * .22)), (x + th * (.13 + .07 * j), y - th * (.55 - j * .22))], fill=col)
                d.rectangle([x - 1, y - th * .2, x + 1, y + 4], fill=col); x += th * r.uniform(.22, .5)
    return im

def out(im):
    b = io.BytesIO(); im.save(b, "PNG"); return b.getvalue()

@lru_cache(400)
def wide(seed): return out(scene(seed, 1920, 1080).resize((1280, 720), Image.LANCZOS))

@lru_cache(2000)
def poster(seed, title):
    im = scene(seed, 640, 960); shade = Image.new("L", (1, 960)); shade.putdata([int(150 * max(0, 1 - y / 420)) for y in range(960)])
    im.paste(Image.new("RGB", im.size, (5, 7, 14)), mask=shade.resize(im.size)); d = ImageDraw.Draw(im); f = font(84, 700); lines, line = [], ""
    for word in title.split():
        if line and d.textlength(f"{line} {word}", f) > 540: lines.append(line); line = word
        else: line = f"{line} {word}".strip()
    for i, l in enumerate(lines + [line]): d.text((48, 48 + i * 92), l, font=f, fill="white")
    return out(im.resize((400, 600), Image.LANCZOS))

@lru_cache(200)
def logo(seed, name):
    r = random.Random(f"logo{seed}"); a, b, c = map(rgb, r.choice(SKIES)); im = Image.new("RGB", (320, 320)); d = ImageDraw.Draw(im)
    for y in range(320): d.line([(0, y), (320, y)], fill=mix(b, mix(b, c, .8), y / 320))
    t = "".join(w[0] for w in name.split())[:2]; d.text((160, 160), t, font=font(150, 700), fill="white", anchor="mm"); return out(im)
