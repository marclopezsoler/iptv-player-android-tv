#!/usr/bin/env python3
"""Writes the website into docs/: one plain page per language, plus what search engines and AI crawlers look for."""
import json, os, re, subprocess
from pages import write_pages
from devices import DEVICES, KINDS, links
from texts import T, NAMES

HERE = os.path.dirname(os.path.abspath(__file__)); DOCS = os.path.join(HERE, "../../docs")
SITE = "https://stream.marclopez.xyz"; REPO = "https://github.com/marclopezsoler/iptv-player-android-tv"; APK = REPO + "/releases/latest/download/stream.apk"
page = open(os.path.join(HERE, "page.html"), encoding="utf-8").read()
# The published version, asked of GitHub (needs the gh command). Run this again after each release.
rel = json.loads(subprocess.run(["gh", "release", "view", "-R", REPO, "--json", "tagName,publishedAt,assets"], check=True, capture_output=True, text=True).stdout)
VERSION = rel["tagName"].removeprefix("v"); DATE = rel["publishedAt"][:10]
SHA = next(x["digest"] for x in rel["assets"] if x["name"] == "stream.apk").removeprefix("sha256:"); assert re.fullmatch("[0-9a-f]{64}", SHA)
FILE = f"{REPO}/releases/download/v{VERSION}/stream.apk"  # this exact version, so the checksum beside it always matches
link = lambda u, t: f'<a href="{u}">{t}</a>'
url = lambda l: SITE + ("/" if l == "en" else f"/{l}/")

def app(lang):  # the names the app itself uses
    return dict(x.split("|", 1) for x in open(os.path.join(HERE, f"../strings/{lang}.txt"), encoding="utf-8").read().splitlines() if "|" in x)

def write(path, text):
    path = os.path.join(DOCS, path); os.makedirs(os.path.dirname(path), exist_ok=True); open(path, "w", encoding="utf-8").write(text)

for l, t in T.items():
    assert t.keys() == T["en"].keys() and len(t["rows"]) == 8 and len(t["say"]) == 3 and len(t["feats"]) == 16 and len(t["more"]) == 4, l
    a = app(l); v = {k: x for k, x in t.items() if isinstance(x, str)}
    v["w2a"] = t["w2a"].format(o=link("https://obtainium.imranr.dev", "Obtainium")); v["w3a"] = t["w3a"].format(d=link(FILE, t["w3d"]))
    v["by"] = t["by"].format(m=link("https://marclopez.xyz", "Marc López"))
    def tabs(items): return "\n".join(f'      <button role="tab" aria-selected="{str(n == 0).lower()}"{"" if n == 0 else " tabindex=-1"} data-img="{img}" data-say="{say}">{name}</button>' for n, (img, name, say) in enumerate(items))
    v["tabs"] = tabs([("home", a["view_dock"], t["say"][0]), ("rows", a["view_rows"], t["say"][1]), ("tiles", a["view_tiles"], t["say"][2]), ("phone", t["phone"], t["phonep"])])
    v["sources"] = tabs([("live", a["live"], t["live"]), ("radio", {"ca": "Ràdio", "zh": "广播"}.get(l, "Radio"), t["radio"]), ("guide", a["guide"], t["guide"]), ("films", a["films"], t["films"])])
    v["powers"] = tabs([("multi", a["multiview"], t["multi"]), ("now", a["now_on_tv"], t["nowp"]), ("pause", t["tpause"], t["pause"]), ("remind", t["tremind"], t["remind"])])
    v["say0"] = t["say"][0]
    v.update(n1=a["free"], n2=a["xtream"], n3=a["m3u_link"], n4=a["m3u_file"], n5=a["my_files"], how=t["how"], devices=links(l))
    v["table"] = "\n".join(f'      <tr><th scope="row">{x}</th><td>{y}</td></tr>' for x, y in t["rows"])
    more = t["feats"][:7] + t["more"] + t["feats"][7:]
    v["features"] = tabs([(img, x, y) for img, (x, y) in zip(("helper", "sync", "viewers", "remind", "calendar", "lock", "files", "search", "trailer", "last", "sleep", "fav", "resume", "audio", "past", "dolby", "rate", "profiles", "cats", "update"), more, strict=True)]); v["feat0"] = more[0][1]
    v["alternates"] = "\n".join(f'<link rel="alternate" hreflang="{"zh-Hans" if x == "zh" else x}" href="{url(x)}">' for x in T) + f'\n<link rel="alternate" hreflang="x-default" href="{url("en")}">'
    v["languages"] = " ".join(f'<a href="{"/" if x == "en" else f"/{x}/"}" lang="{x}" hreflang="{x}" data-lang="{x}"{" aria-current=page" if x == l else ""}>{NAMES[x]}</a>' for x in T)
    v["ld"] = json.dumps({"@context": "https://schema.org", "@type": "SoftwareApplication", "name": "Stream", "description": t["desc"], "url": url(l), "inLanguage": l, "keywords": t["keys"], "alternateName": "Stream IPTV player", "applicationCategory": "MultimediaApplication", "operatingSystem": "Android 9+, Android TV 9+, Google TV",
        "offers": {"@type": "Offer", "price": "0", "priceCurrency": "EUR"}, "isAccessibleForFree": True, "license": "https://www.gnu.org/licenses/gpl-3.0.html", "downloadUrl": APK, "sameAs": REPO, "image": SITE + "/site/share.jpg?2", "screenshot": [f"{SITE}/images/{x}.jpg" for x in ("home", "live", "guide", "films")],
        "author": {"@type": "Person", "name": "Marc López", "url": "https://marclopez.xyz"}}, ensure_ascii=False)
    v.update(base="/" if l == "en" else f"/{l}/", url=url(l), htmllang="zh-Hans" if l == "zh" else l, code_=l, repo=REPO, apk=APK, version=VERSION, date=DATE, sha=SHA, langs=json.dumps(list(T)))
    out = re.sub(r"\{\{(\w+)\}\}", lambda m: v[m.group(1)], page)
    write("index.html" if l == "en" else f"{l}/index.html", out)

small = write_pages({x: NAMES[x] for x in T}, SITE, write, app, APK)
at = lambda l, page: SITE + ("/" if l == "en" else f"/{l}/") + (page and page + "/")
write("sitemap.xml", '<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:xhtml="http://www.w3.org/1999/xhtml">\n' + "\n".join(f"<url><loc>{at(l, page)}</loc>" + "".join(f'<xhtml:link rel="alternate" hreflang="{"zh-Hans" if x == "zh" else x}" href="{at(x, page)}"/>' for x in T) + "</url>" for page in ["", *small] for l in T) + "\n</urlset>\n")
write("robots.txt", f"User-agent: *\nAllow: /\n\nSitemap: {SITE}/sitemap.xml\n")
e = T["en"]; plain = lambda s: re.sub("<[^>]+>", "", s).replace("&nbsp;", " ")
write("llms.txt", f"# Stream\n\n> {e['desc']} Licensed under GPL-3.0.\n\n{plain(e['f1'])}\n\n## What it does\n\n- {plain(e['openp'])}\n- {e['live']}\n- {e['films']}\n- Multiview: {e['multi']}\n- Now on TV: {e['nowp']}\n- Pause live TV: {e['pause']}\n- Reminders: {e['remind']}\n- " + "\n- ".join(f"{x}: {y}" for x, y in e["more"] + e["feats"]) + "\n- Layouts: Dock, Rows, Tiles. 49 interface languages.\n- Style: " + e['say'][0] + "\n- Phones: " + e['phonep'] + "\n- Needs Android 9 or later. Tested on a Chromecast with Google TV.\n\n## Privacy: what each party can see\n\n- Us: Nothing\n" + "\n".join(f"- {x}: {plain(y)}" for x, y in e["rows"]) + f"\n\n{e['key']}\n\n## Install\n\n" + "".join(f"- {n}, step by step: {SITE}/install/{k}/\n" for k, n in zip(KINDS, DEVICES["en"]["names"])) + f"- On the TV, with the Downloader app: {SITE.removeprefix('https://')}/tv\n- With Obtainium, for updates: {REPO}\n- On an Android phone or tablet: open {SITE} there and press the download button. The same file works on both.\n- File: {APK} (version {VERSION}, {DATE}, SHA-256 {SHA})\n\n## How to connect\n\n{e['connp']}\n\n- Free channels: {e['c1']}\n- Xtream Codes: {e['c2'].rstrip(':')}, for example tv.example.com:8080.\n- M3U link: {e['c3']}\n- M3U file: {e['c4']}\n\n{plain(e['connn'])}\n\n## Links\n\n- [Source code]({REPO})\n- [Privacy and security in detail]({REPO}#privacy-and-security)\n- [Report a problem]({REPO}/issues)\n- [Legal note]({SITE}/legal/)\n\n## Languages\n\n" + "\n".join(f"- [{NAMES[x]}]({url(x)})" for x in T) + "\n")
print("wrote", ", ".join(T))
