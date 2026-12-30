#!/usr/bin/env python3
"""Writes docs/preview/, a clickable tour of the TV and phone app made of screenshots.

  python3 tools/site/preview.py FOLDER

FOLDER holds <tv|ph>-<screen>.png and the .xml that `uiautomator dump` gives for it, which says where the buttons are.
"""
import json, os, re, sys
import xml.etree.ElementTree as ET
from PIL import Image

SRC = sys.argv[1]
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../docs/preview")
NAV = {"Home": "home", "Films": "films", "Series": "series", "Live": "live", "Search": "search", "Settings": "settings"}
MAIN = set(NAV.values())
LIVE = {"Now on TV": "now", "Guide": "guide", "Beacon 24": "channel"}
# On each screen: the text of a button, and where it goes.
LINKS = {
    "tv": {"home": {"Play": "player", "Details": "film", "#0": "film"}, "films": {"#0": "film", "#4": "film2", "#5": "film2"}, "live": LIVE, "guide": {"Markets Today": "channel"},
           "film": {"Resume": "player"}, "film2": {"Play": "player2", "Resume": "player2"}, "menu": {"Add to favourites": "<", "Hide channel": "<"}},
    "ph": {"home": {"Resume": "player", "Play": "player", "Details": "film", "Spring": "film"}, "films": {"Sprite Fright": "film2", "Spring": "film"}, "live": LIVE,
           "film": {"Resume": "player", "Play": "player"}, "film2": {"Play": "player2", "Resume": "player2"}, "menu": {"Add to favourites": "<", "Hide channel": "<"}},
}
HOLD = {"live": {"Beacon 24": "menu"}}


def buttons(path):
    """Every pressable place, with the texts in it."""
    found = []
    def walk(n):
        for c in n:
            if c.get("clickable") == "true":
                words = [x.get("text") or x.get("content-desc") for x in c.iter() if x.get("text") or x.get("content-desc")]
                found.append((words, [int(v) for v in re.findall(r"\d+", c.get("bounds"))]))
            walk(c)
    s = open(path, encoding="utf-8").read()
    walk(ET.fromstring(s[s.index("<?xml"):s.rindex("</hierarchy>") + 12]))
    return found


os.makedirs(OUT, exist_ok=True)
data = {"tv": {}, "ph": {}}
for name in sorted(f[:-4] for f in os.listdir(SRC) if f.endswith(".png")):
    dev, screen = name.split("-", 1)
    im = Image.open(f"{SRC}/{name}.png").convert("RGB"); w, h = im.size
    im.resize((1280, 720) if dev == "tv" else (w * 2 // 3, h * 2 // 3), Image.LANCZOS).save(f"{OUT}/{name}.webp", quality=82, method=6)
    links, spots, done, bare = LINKS[dev].get(screen, {}), [], set(), 0
    for words, (a, b, c, d) in buttons(f"{SRC}/{name}.xml"):
        to = hold = None
        if not words: to = links.get(f"#{bare}"); bare += 1; label = {"film": "Hero", "film2": "Sprite Fright"}.get(to, "")
        for x in words:
            if x in links and x not in done: to, label = links[x], x; done.add(x); hold = HOLD.get(screen, {}).get(x); break
        if not to and screen in MAIN and len(words) == 1 and words[0] in NAV and b > h * .85: to, label = NAV[words[0]], words[0]
        if not to and words == ["Back"]: to, label = "<", "Back"
        if to and to != screen: spots.append({"n": label, "to": to, **({"hold": hold} if hold else {}), "at": [round(v * 100, 2) for v in (a / w, b / h, (c - a) / w, (d - b) / h)]})
    data[dev][screen] = {"s": [w, h], "b": spots}
    print(name, [f"{s['n']}>{s['to']}" for s in spots])
for dev, screens in data.items():
    for k, v in screens.items():
        for s in v["b"]: assert s["to"] == "<" or s["to"] in screens, (dev, k, s)
page = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "preview.html"), encoding="utf-8").read()
open(f"{OUT}/index.html", "w", encoding="utf-8").write(page.replace("{{data}}", json.dumps(data, separators=(",", ":"))))
