#!/usr/bin/env python3
"""Turns tools/strings/<language>.txt into Android resources. Each line is name|text; en.txt decides which names exist."""
import os, re, sys
from xml.sax.saxutils import escape
here = os.path.dirname(os.path.abspath(__file__))
res = os.path.join(here, "../app/src/main/res")
# Android still uses old codes for some languages.
FOLDERS = {"en": "values", "he": "values-iw", "id": "values-in", "zh-Hant": "values-b+zh+Hant", "pt-BR": "values-pt-rBR"}
def read(code):
    lines = open(f"{here}/strings/{code}.txt", encoding="utf-8").read().strip().splitlines()
    return dict(l.split("|", 1) for l in lines if l.strip())
english = read("en")
marks = lambda s: sorted(re.findall(r"%(?:\d\$)?[sd]", s))
wrong = 0
codes = sorted(f[:-4] for f in os.listdir(f"{here}/strings") if f.endswith(".txt"))
for code in codes:
    t = read(code)
    problems = [f"missing {k}" for k in english if not t.get(k, "").strip()] + [f"unknown {k}" for k in t if k not in english]
    problems += [f"placeholders in {k}" for k in t if k in english and marks(t[k]) != marks(english[k])]
    if problems: print(code, problems); wrong += 1; continue
    folder = f"{res}/{FOLDERS.get(code, 'values-' + code)}"
    os.makedirs(folder, exist_ok=True)
    with open(f"{folder}/strings.xml", "w", encoding="utf-8") as f:
        f.write('<resources>\n' + ('    <string name="app_name" translatable="false">Stream</string>\n' if code == "en" else ""))
        for k in english: f.write(f'    <string name="{k}">{escape(t[k], {chr(39): chr(92) + chr(39), chr(34): chr(92) + chr(34)})}</string>\n')
        f.write("</resources>\n")
print(len(english), "strings in", len(codes), "languages"); sys.exit(wrong > 0)
