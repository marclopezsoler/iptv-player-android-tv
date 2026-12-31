#!/usr/bin/env python3
"""Draws the logo, a white ball in 3D glasses, and places it on the launcher icon, the TV banner and the website.
Writes tools/logo.svg too. Turning it into pictures needs Google Chrome; its place can be given in CHROME."""
import os, subprocess, tempfile
from PIL import Image, ImageDraw, ImageFont
root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
res = f"{root}/app/src/main/res"
CHROME = os.environ.get("CHROME", "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")

# The drawing, around 0,0, with a ball of radius 200. It is kept to what Android's vector pictures can do: paths, straight gradients and cuts.
BLACK = "#0B0B0D"

def n(v): return f"{v:.2f}".rstrip("0").rstrip(".")
def oval(x, y, a, b): return f"M{n(x - a)} {n(y)}a{n(a)} {n(b)} 0 1 0 {n(2 * a)} 0a{n(a)} {n(b)} 0 1 0 {n(-2 * a)} 0Z"
def box(x, y, a, b, r):
    c = f"a{n(r)} {n(r)} 0 0 1 "
    return f"M{n(x - a + r)} {n(y - b)}h{n(2 * (a - r))}{c}{n(r)} {n(r)}v{n(2 * (b - r))}{c}{n(-r)} {n(r)}h{n(-2 * (a - r))}{c}{n(-r)} {n(-r)}v{n(-2 * (b - r))}{c}{n(r)} {n(-r)}Z"
def fill(d, colour, alpha=1): return ("fill", d, colour, alpha)
def fade(d, top, bottom, *stops): return ("fade", d, top, bottom, stops)
def line(d, width): return ("line", d, width)
def cut(d, *inside): return ("cut", d, inside)

def drawing():
    k, y = 1.12, -32  # size and height of the glasses
    out = [fill(oval(0, 14, 200, 200), "#000000", .16), fade(oval(0, 0, 200, 200), -200, 200, (0, "#FFFFFF"), (.55, "#F7F5F6"), (1, "#D9D7E3"))]
    for s in (-1, 1): out.append(line(f"M{n(s * 150 * k)} {n(y - 12 * k)}L{n(s * 182 * k)} {n(y - 18 * k)}", 16 * k))
    out.append(line(f"M{n(-20 * k)} {n(y - 8 * k)}Q0 {n(y - 24 * k)} {n(20 * k)} {n(y - 8 * k)}", 20 * k))
    for s, light, dark in ((-1, "#FF5C6C", "#F0213A"), (1, "#4AD6FF", "#0FA9EE")):
        x = s * 87 * k
        glass = box(x, y, 59 * k, 45 * k, 23 * k)
        shine = [fill("M" + "L".join(f"{n(x + a * k)} {n(y + b * k)}" for a, b in q) + "Z", "#FFFFFF", .34) for q in (((-34, -70), (2, -70), (-44, 70), (-80, 70)), ((16, -70), (28, -70), (-18, 70), (-30, 70)))]
        out += [fill(box(x, y, 76 * k, 62 * k, 36 * k), BLACK), fade(glass, y - 62 * k, y + 62 * k, (0, light), (1, dark)), cut(glass, *shine)]
    inner = oval(0, 112, 21 * 1.16, 28 * 1.16)
    return out + [fill(oval(0, 112, 27 * 1.16, 34 * 1.16), BLACK), fill(inner, "#3A0A14"), cut(inner, fill(oval(0, 112 + 25.5 * 1.16, 21.6 * 1.16, 21.1 * 1.16), "#FF5C74"))]

TILE = (0, "#34343C"), (1, "#0C0C0F")
TILE_SHAPE = "M172 0H340C464 0 512 48 512 172V340C512 464 464 512 340 512H172C48 512 0 464 0 340V172C0 48 48 0 172 0Z"

def svg(shapes, name="g"):
    out = ""
    for i, s in enumerate(shapes):
        key = f"{name}{i}"
        if s[0] == "fill": out += f'<path d="{s[1]}" fill="{s[2]}" fill-opacity="{s[3]}"/>'
        elif s[0] == "line": out += f'<path d="{s[1]}" fill="none" stroke="{BLACK}" stroke-width="{n(s[2])}" stroke-linecap="round"/>'
        elif s[0] == "cut": out += f'<clipPath id="{key}"><path d="{s[1]}"/></clipPath><g clip-path="url(#{key})">{svg(s[2], key + "_")}</g>'
        else:
            stops = "".join(f'<stop offset="{o}" stop-color="{c}"/>' for o, c in s[4])
            out += f'<linearGradient id="{key}" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="{n(s[2])}" y2="{n(s[3])}">{stops}</linearGradient><path d="{s[1]}" fill="url(#{key})"/>'
        out += "\n"
    return out

def vector(shapes, pad="        "):
    out = ""
    for s in shapes:
        if s[0] == "fill": out += f'{pad}<path android:fillColor="{s[2]}" android:fillAlpha="{s[3]}" android:pathData="{s[1]}" />\n'
        elif s[0] == "line": out += f'{pad}<path android:strokeColor="{BLACK}" android:strokeWidth="{n(s[2])}" android:strokeLineCap="round" android:pathData="{s[1]}" />\n'
        elif s[0] == "cut": out += f'{pad}<group>\n{pad}    <clip-path android:pathData="{s[1]}" />\n{vector(s[2], pad + "    ")}{pad}</group>\n'
        else:
            stops = "".join(f'<item android:offset="{o}" android:color="{c}" />' for o, c in s[4])
            out += f'{pad}<path android:pathData="{s[1]}">\n{pad}    <aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="0" android:startY="{n(s[2])}" android:endX="0" android:endY="{n(s[3])}">{stops}</gradient></aapt:attr>\n{pad}</path>\n'
    return out

def android(name, body):
    open(f"{res}/drawable/{name}.xml", "w").write(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Written by tools/artwork.py -->
<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
{body}</vector>
''')

def picture(source, size):
    with tempfile.TemporaryDirectory() as d:
        open(f"{d}/a.html", "w").write(f'<style>body{{margin:0}}svg{{display:block;width:{size}px;height:{size}px}}</style>{source}')
        subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", f"--user-data-dir={d}/chrome", "--default-background-color=00000000", f"--window-size={size},{size}", f"--screenshot={d}/a.png", f"file://{d}/a.html"], check=True, stderr=subprocess.DEVNULL)
        im = Image.open(f"{d}/a.png").convert("RGBA"); im.load(); return im

character = svg(drawing())
tile = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">
<clipPath id="tile"><path d="{TILE_SHAPE}"/></clipPath>
<g clip-path="url(#tile)">{svg([fade("M0 0H512V512H0Z", 0, 512, *TILE)], "back")}<g transform="translate(256 256) scale(.94)">
{character}</g></g>
</svg>
'''
open(f"{root}/tools/logo.svg", "w").write(tile)

# The launcher icon. Phones cut it to their own shape and show the middle 72 of its 108 points, which is the whole tile above.
part = 72 / 512 * .94
android("icon_front", f'    <group android:translateX="54" android:translateY="54" android:scaleX="{part:.5f}" android:scaleY="{part:.5f}">\n{vector(drawing())}    </group>\n')
android("icon_back", vector([fade("M0 0H108V108H0Z", 18, 90, *TILE)], "    "))

def ground(w, h):
    im = Image.new("RGB", (w, h)); d = ImageDraw.Draw(im)
    for y in range(h):
        t = y / h; d.line([(0, y), (w, y)], fill=(int(52 - 40 * t), int(52 - 40 * t), int(60 - 45 * t)))
    return im

def place(im, cx, cy, width):
    m = mark.resize((width, round(width * mark.height / mark.width)), Image.LANCZOS)
    im.paste(m, (round(cx - m.width / 2), round(cy - m.height / 2)), m)

S = 4; size, gap = 224, 30
font = ImageFont.truetype(f"{res}/font/inter.ttf", 84 * S); font.set_variation_by_axes([32, 650])
l, t, r, b = font.getbbox("Stream", anchor="ls")
text = Image.new("L", (640 * S, 360 * S), 0)
x = (640 - (size + gap + (r - l) / S)) / 2
ImageDraw.Draw(text).text(((x + size + gap) * S - l, 180 * S - (t + b) / 2), "Stream", font=font, fill=255, anchor="ls")
mark = picture(f'<svg viewBox="-216 -216 432 432">{character}</svg>', 1080)
banner = ground(640, 360); place(banner, x + size / 2, 180, size)
banner.paste("white", mask=text.resize((640, 360), Image.LANCZOS)); banner.save(f"{res}/drawable-nodpi/banner.png", optimize=True)

# The website's tab icon: the whole tile.
picture(tile, 768).resize((192, 192), Image.LANCZOS).save(f"{root}/docs/site/icon.png", optimize=True)

# The large character on the website. tools/site/lens.py finds its lenses by their colours and puts the film there; tools/lens_app.py makes the app's from it.
hero = picture(f'<svg viewBox="-214 -214 428 428">{svg(drawing()[1:])}</svg>', 1500)  # without the shadow, which is for the tile
hero.save(f"{root}/docs/site/hero.webp", quality=92, method=6)
hero.resize((800, 800), Image.LANCZOS).save(f"{root}/docs/site/hero-800.webp", quality=92, method=6)

# The picture shown when somebody shares the website's address: the top of the page.
share = Image.new("RGB", (1200, 630), (233, 233, 236))
d = ImageDraw.Draw(share); f = ImageFont.truetype(f"{res}/font/inter.ttf", 330); f.set_variation_by_axes([32, 650]); d.text((600, 290), "Stream", font=f, fill=(13, 13, 16), anchor="ms")
mark = hero; place(share, 600, 452, 430)
share.save(f"{root}/docs/site/share.jpg", quality=90)
