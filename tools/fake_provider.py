#!/usr/bin/env python3
"""Fake Xtream/M3U provider for testing. User "test", password "test".

usage: fake_provider.py MEDIA_DIR [--port 8899] [--big] [--poster-only] [--demo]
--show 300: how long each programme lasts, in seconds.
--demo: English names and Blender Studio's open films, for screenshots (needs Pillow).
GET /_fail?mode=off|drop|500|403 changes how streams and lists behave; with &id=3000,3001 only those channels answer 403.
GET /_most?n=1&strict=1 refuses streams beyond the account's limit.
Channels 3000 to 3004 are one and the same in several qualities, and 3010 is a radio station.
"""
import argparse, base64, json, os, subprocess, sys, time, zlib, struct, random
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

A = argparse.ArgumentParser(); A.add_argument("media"); A.add_argument("--port", type=int, default=8899)
A.add_argument("--big", action="store_true"); A.add_argument("--poster-only", action="store_true"); A.add_argument("--demo", action="store_true"); A.add_argument("--show", type=int, default=3600); A = A.parse_args()
if A.demo: import demo_art
CLIPS = {  # name: (fps, video, audio, seconds, extension)
    "aac24": ("24000/1001", "libx264", "aac", 300, "mkv"), "ac3": ("25", "libx264", "ac3", 60, "mkv"),
    "eac3": ("24", "libx264", "eac3", 60, "mkv"), "dts": ("25", "libx264", "dca", 60, "mkv"),
    "mp2": ("25", "mpeg2video", "mp2", 60, "ts"), "hevc": ("50", "libx265", "aac", 60, "mkv"),
    "live50": ("50", "libx264", "mp2", 120, "ts"), "live25": ("25", "libx264", "ac3", 120, "ts"),
}
def clip(name): return os.path.join(A.media, f"{name}.{CLIPS[name][4]}")
def make(name):
    if os.path.exists(clip(name)): return
    fps, v, a, secs, ext = CLIPS[name]
    subs = os.path.join(A.media, "s.srt")
    cmd = ["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"testsrc2=s=1280x720:r={fps}", "-f", "lavfi", "-i", "sine=f=440:r=48000"]
    if ext == "mkv": cmd += ["-i", subs, "-map", "0", "-map", "1", "-map", "1", "-map", "2", "-c:s", "srt", "-metadata:s:a:0", "language=spa", "-metadata:s:a:1", "language=cat", "-metadata:s:s:0", "language=spa"]
    cmd += ["-t", str(secs), "-c:v", v, "-b:v", "3M", "-g", "50", "-pix_fmt", "yuv420p", "-c:a", a, "-ac", "2", "-threads", "2"]
    if v.startswith("libx"): cmd += ["-preset", "ultrafast"]
    subprocess.run(cmd + ["-strict", "-2", clip(name)], check=True)
os.makedirs(A.media, exist_ok=True)
with open(os.path.join(A.media, "s.srt"), "w") as f:
    for i in range(100): f.write(f"{i+1}\n00:{i*3//60:02}:{i*3%60:02},000 --> 00:{(i*3+2)//60:02}:{(i*3+2)%60:02},500\nSubtítol de prova {i+1}\n\n")
with ThreadPoolExecutor(3) as ex: list(ex.map(make, CLIPS))

def png(seed, w, h):
    r = random.Random(seed); a, b = [[r.randrange(30, 220) for _ in range(3)] for _ in range(2)]
    rows = b"".join(b"\0" + bytes(a[c] + (b[c] - a[c]) * y // h for c in range(3)) * w for y in range(h))
    ch = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    return b"\x89PNG\r\n\x1a\n" + ch(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + ch(b"IDAT", zlib.compress(rows)) + ch(b"IEND", b"")

NF, NS, NL, NC = (50000, 15000, 15000, 150) if A.big else (120, 24, 40, 5)
W = "Camí Nit Mar Foc Llum Pedra Vent Ombra Riu Ciutat Somni Porta Hivern Lluna Bosc Mirall Torre Illa".split()
KINDS = [k for k in CLIPS if not k.startswith("live")]
def name(i): r = random.Random(i); return f"{r.choice(W)} {r.choice(['de', 'sense', 'i'])} {r.choice(W)}" + (f" {i}" if A.big else "")
now = int(time.time())
def cats(p): return [{"category_id": str(i), "category_name": f"{p} {i}"} for i in range(1, NC)] + [{"category_id": "99", "category_name": "XXX Adults"}]
def host(h): return f"http://{h.headers.get('Host')}"
def films(h):
    for i in range(NF):
        yield {"num": i, "name": f"{name(i)} ({1960+i%65})_1080p_x264 {KINDS[i%6] if i < 6 else ''}".strip(), "stream_id": i, "stream_icon": "" if i % 17 == 9 else f"{host(h)}/img/{i}.png?p",
               "rating": str(i % 10), "added": str(now - i * 3600), "category_id": "99" if i % 50 == 49 else str(1 + i % (NC - 1)), "container_extension": CLIPS[KINDS[i % 6]][4]}
def series(h):
    for i in range(NS): yield {"series_id": i, "name": f"Sèrie {name(i+7)}", "cover": f"{host(h)}/img/s{i}.png?p", "last_modified": str(now - i * 5000), "category_id": str(1 + i % (NC - 1)), "rating": "7", "plot": "Una sèrie de prova."}
def live(h):
    for i in range(NL): yield {"num": i + 1, "name": f"Canal {i+1} {'50' if i % 2 == 0 else '25'}", "stream_id": 1000 + i, "stream_icon": f"{host(h)}/img/c{i}.png?l", "epg_channel_id": f"Canal{i}.test", "added": "1", "category_id": str(1 + i % (NC - 1)), "tv_archive": int(i % 3 == 0), "tv_archive_duration": 3}
TWINS = {3000: "Prova FHD", 3001: "Prova HD", 3002: "Prova SD", 3003: "ES| Prova HD", 3004: "Prova 4K", 3010: "Ràdio Prova"}
_live = live
def live(h):
    yield from _live(h)
    for i, n in TWINS.items(): yield {"num": i, "name": n, "stream_id": i, "stream_icon": "", "epg_channel_id": "Canal1.test", "added": "1", "category_id": "1", "tv_archive": 0}
DEMO_LIVE = 4
if A.demo:
    demo_art.fetch(A.media)
    CHANNELS = "Aurora One,Harbour News,Summit Sport,Kite Kids,Lumen Cinema,Meadow Nature,Atlas Travel,Copper Music,Beacon 24,Orbit Science,Pepper Kitchen,Velvet Drama".split(",")
    # What each channel shows, and the category it is in, so that "Now on TV" makes sense in pictures.
    SHOWS = [x.split(",") for x in ("Morning Briefing,City at Night,The Quiet Hour,Makers", "Evening News,Weather and Sea,World Report,Harbour Live", "Football: Aurora v Harbour,Tennis: Summit Open,Cycling: Coast Stage,Match Replay", "Small Wonders,Kite Club,Moon Bus,The Paper Zoo", "The Long Road,Night Train,A Winter Letter,Lighthouse Nine", "Wild Coast,Deep Blue,Meadow Year,Birds of Passage", "Slow Trains,Island Hopping,Old Towns,Border Roads", "Late Session,Copper Live,Studio One,Vinyl Hour", "News at the Hour,The Interview,Markets Today,Front Pages", "How Stars Form,Ocean Labs,The Small World,Orbit Tonight", "Open Kitchen,Bread and Salt,Market Day,Five Spices", "The Harbour House,Two Sisters,Velvet Street,The Inheritance")]
    PLACE = [1, 0, 2, 3, 4, 5, 1, 6, 0, 5, 1, 1]
    CATS = {"Canals": "News,Entertainment,Sport,Kids,Films,Nature,Music".split(","), "Cinema": ["New releases", "Drama", "Adventure", "Science fiction", "Comedy", "Thriller", "Family", "Documentaries"] + [f"Films {y}" for y in range(2023, 2009, -1)], "Sèries": "New episodes,Drama,Mystery,Comedy,Documentary,Kids".split(",")}
    NF, NS, NL = 440, 90, 63
    pick = lambda i: (i + i // 15 * 4) % 15  # every row starts with another film
    def name(i): return demo_art.film(pick(i))["title"]
    def cats(p): return [{"category_id": str(i + 1), "category_name": c} for i, c in enumerate(CATS[p])]
    def films(h):
        for i in range(NF): yield {"num": i, "name": f"{name(i)} ({demo_art.film(pick(i))["year"]})", "stream_id": i, "stream_icon": f"{host(h)}/img/{i}.png?p", "rating": "", "added": str(now - i * 3600), "category_id": str(1 + i // 15 % len(CATS["Cinema"])), "container_extension": "mkv"}
    def series(h):
        for i in range(NS): yield {"series_id": i, "name": name(i + 100), "cover": f"{host(h)}/img/{i + 100}.png?p", "last_modified": str(now - i * 5000), "category_id": str(1 + i % len(CATS["Sèries"])), "rating": "", "plot": ""}
    def channel(i): return CHANNELS[i % 12] + ("" if i < 12 else f" {i // 12 + 1}")
    def live(h):
        for i in range(NL): yield {"num": i + 1, "name": channel(i), "stream_id": 1000 + i, "stream_icon": "", "epg_channel_id": f"Canal{i}.test", "added": "1", "category_id": str(1 + PLACE[i % 12]), "tv_archive": 1, "tv_archive_duration": 3}
    for i in range(DEMO_LIVE):  # a slow move across a still
        f = os.path.join(A.media, f"demo{i}")
        if not os.path.exists(f + ".ts"):
            demo_art.still((2, 7, 0, 3)[i]).resize((2240, 1260)).crop((0, 90, 2240, 1170)).save(f + ".png")
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-loop", "1", "-r", "25", "-i", f + ".png", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-t", "60", "-vf", "crop=1920:1080:x='160+150*sin(t*2*PI/60)':y=0,scale=1280:720", "-c:v", "libx264", "-preset", "veryfast", "-b:v", "3M", "-g", "50", "-pix_fmt", "yuv420p", "-c:a", "aac", f + ".ts"], check=True)
    f = os.path.join(A.media, "demofilm.mkv")  # one with several languages, for pictures of the choice
    if not os.path.exists(f):
        srt = os.path.join(A.media, "demo.srt"); open(srt, "w").write("1\n00:00:01,000 --> 00:09:59,000\nIs somebody there?\n")
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-stream_loop", "9", "-i", os.path.join(A.media, "demo2.ts"), "-f", "lavfi", "-t", "600", "-i", "anullsrc=r=48000:cl=5.1", "-i", srt, "-map", "0:v"] + ["-map", "1:a"] * 3 + ["-map", "2:s"] * 3 + ["-c:v", "copy", "-c:a:0", "eac3", "-c:a:1", "ac3", "-c:a:2", "dca", "-strict", "-2", "-c:s", "srt", "-t", "600"]
            + [x for i, l in enumerate(("eng", "spa", "fra")) for k in "as" for x in (f"-metadata:s:{k}:{i}", f"language={l}")] + [f], check=True)
def shows(ch, a, b):
    n = A.show; t = a - a % n
    while t < b:
        yield t, t + n, SHOWS[ch % 12][(t // n + ch // 12) % 4] if A.demo else f"Programa {(t // n + ch) % 97}"
        t += n
b64 = lambda s: base64.b64encode(s.encode()).decode()
MODE = "off"; BAD = set(); MOST = 1; STRICT = False; OPEN = {"now": 0, "max": 0}

def radio():
    f = os.path.join(A.media, "radio.ts")
    if not os.path.exists(f): subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=f=330:r=48000", "-t", "120", "-c:a", "mp2", "-b:a", "192k", f], check=True)
    return f

class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def send(self, body, kind="application/json", code=200):
        if isinstance(body, str): body = body.encode()
        self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(body))); self.end_headers()
        self.wfile.write(body[: len(body) // 2] if MODE == "drop" and kind == "application/json" else body)
        if MODE == "drop": self.close_connection = True
    def do_GET(self):
        global MODE, MOST, STRICT
        u = urlparse(self.path); q = {k: v[0] for k, v in parse_qs(u.query).items()}; seg = u.path.strip("/").split("/")
        print(time.strftime("%H:%M:%S"), self.client_address[0], u.path.replace("/test/test", ""), q.get("action", ""), self.headers.get("Range", ""), flush=True)
        try:
            if seg[0] == "_fail":
                BAD.clear(); BAD.update(int(x) for x in q.get("id", "").split(",") if x)
                MODE = "off" if BAD else q["mode"]
                return self.send(json.dumps({"mode": MODE, "connections": OPEN}))
            if seg[0] == "_most": MOST = int(q["n"]); STRICT = "strict" in q; return self.send(json.dumps({"most": MOST, "connections": OPEN}))
            if seg[0] == "img":
                s = seg[1]
                if A.demo:
                    i = int("".join(c for c in s if c.isdigit()))
                    return self.send(demo_art.wide(pick(i)) if "w" in u.query else demo_art.poster(pick(i)), "image/jpeg")
                return self.send(png(s, 640, 360) if "w" in u.query else png(s, 160, 160) if "l" in u.query else png(s, 200, 300), "image/png")
            if MODE == "500": return self.send("", code=500)
            if MODE == "403": return self.send("", code=403)
            if seg[0] == "list.m3u": return self.send(self.playlist(), "audio/x-mpegurl")
            if seg[0] in ("live", "movie", "series", "timeshift"): return self.stream(seg)
            if q.get("username") != "test" or q.get("password") != "test": return self.send(json.dumps({"user_info": {"auth": 0}}))
            if seg[0] == "xmltv.php": return self.send(self.xmltv(), "text/xml")
            self.api(q)
        except (BrokenPipeError, ConnectionResetError): pass
    def api(self, q):
        a = q.get("action")
        if not a: r = {"user_info": {"auth": 1, "status": "Active", "exp_date": str(now + 86400 * 280), "max_connections": str(MOST), "active_cons": str(OPEN["now"])}, "server_info": {"timezone": "Europe/Madrid"}}
        elif a.endswith("_categories"): r = cats({"get_live_categories": "Canals", "get_vod_categories": "Cinema", "get_series_categories": "Sèries"}[a])
        elif a == "get_vod_streams": r = list(films(self))
        elif a == "get_series": r = list(series(self))
        elif a == "get_live_streams": r = list(live(self))
        elif a == "get_vod_info":
            i = int(q["vod_id"]); r = {"info": {"plot": "Dues germanes tornen al poble on van créixer i descobreixen que res no és com recordaven. " * 2, "cast": "Anna Puig, Joan Serra", "director": "Marta Roca", "genre": "Drama", "duration_secs": CLIPS[KINDS[i % 6]][3], "rating": "7.1", "backdrop_path": [] if A.poster_only else [f"{host(self)}/img/w{i}.png?w"]}, "movie_data": {}}
        elif a == "get_series_info":
            r = {"info": {"plot": "Una sèrie de prova.", "backdrop_path": [f"{host(self)}/img/ws{q['series_id']}.png?w"]}, "episodes": {str(s): [{"id": str(int(q["series_id"]) * 100 + s * 10 + e), "episode_num": e, "season": s, "title": f"Episodi {e}", "container_extension": "mkv", "info": {"duration_secs": 60, "plot": "Resum."}} for e in range(1, 7)] for s in (1, 2)}}
        elif a in ("get_short_epg", "get_simple_data_table"):
            i = int(q["stream_id"]) - 1000; t = int(time.time()); lo, hi = (t, t + 4 * 3600) if "short" in a else (t - 3 * 86400, t + 2 * 86400)
            r = {"epg_listings": [{"title": b64(n), "description": b64("A look at the day, live from the studio."), "start_timestamp": str(s), "stop_timestamp": str(e)} for s, e, n in shows(i, lo, hi)]}
        else: r = []
        if A.demo and a == "get_vod_info": f = demo_art.film(pick(int(q["vod_id"]))); r["info"].update(plot=f["plot"], cast="", director="", genre=f["genre"], duration_secs=f["minutes"] * 60, rating="", youtube_trailer={"Big Buck Bunny": "aqz-KE-bpKQ", "Sintel": "eRsGyueVLvQ"}.get(f.get("title"), ""))
        if A.demo and a == "get_series_info":
            f = demo_art.film(pick(int(q["series_id"]) + 100)); r["info"].update(plot=f["plot"], backdrop_path=[f"{host(self)}/img/w{int(q['series_id']) + 100}.png?w"])
            for eps in r["episodes"].values():
                for e in eps: e.update(title=f"Part {e['episode_num']}"); e["info"] = {"duration_secs": 600, "plot": ""}
        self.send(json.dumps(r))
    def xmltv(self):
        f = lambda t: time.strftime("%Y%m%d%H%M%S +0000", time.gmtime(t)); t = int(time.time())
        return "<tv>" + "".join(f'<programme start="{f(s)}" stop="{f(e)}" channel="canal{i}.test"><title>{n}</title></programme>' for i in range(NL if not A.big else 300) for s, e, n in shows(i, t - 86400, t + 2 * 86400)) + "</tv>"
    def playlist(self):
        h = host(self); o = [f'#EXTM3U url-tvg="{h}/xmltv.php?username=test&password=test"']
        for c in live(self): o += [f'#EXTINF:-1 tvg-id="{c["epg_channel_id"]}" tvg-logo="{c["stream_icon"]}" group-title="Canals {c["category_id"]}",{c["name"]}', f'{h}/live/test/test/{c["stream_id"]}.ts']
        for c in films(self): o += [f'#EXTINF:-1 tvg-logo="{c["stream_icon"]}" group-title="Cinema {c["category_id"]}",{c["name"]}', f'{h}/movie/test/test/{c["stream_id"]}.{c["container_extension"]}']
        for i in range(6): o += [f'#EXTINF:-1 group-title="Sèries",Plats de prova S01E0{i+1}', f'{h}/series/test/test/{i}.mkv']
        return "\n".join(o)
    def stream(self, seg):
        n = int(seg[-1].split(".")[0]); is_live = seg[0] == "live"
        if is_live and not seg[-1].endswith(".ts"): return self.send("", code=404)
        if n in BAD or STRICT and OPEN["now"] >= MOST: return self.send("", code=403)
        path = radio() if n == 3010 else clip("live50" if n % 2 == 0 else "live25") if seg[0] in ("live", "timeshift") else clip("ac3" if seg[0] == "series" else KINDS[n % 6])
        if A.demo: path = os.path.join(A.media, "demofilm.mkv" if seg[0] == "movie" else f"demo{n % DEMO_LIVE}.ts")
        OPEN["now"] += 1; OPEN["max"] = max(OPEN["max"], OPEN["now"])
        try:
            size = os.path.getsize(path)
            if is_live:
                self.send_response(200); self.send_header("Content-Type", "video/mp2t"); self.send_header("Connection", "close"); self.end_headers(); self.close_connection = True
                rate = size / (60 if A.demo else CLIPS["live50"][3]); t0 = time.time(); sent = 0
                with open(path, "rb") as f:
                    while d := f.read(188 * 200):
                        if MODE == "drop" or n in BAD: return
                        self.wfile.write(d); sent += len(d)
                        time.sleep(max(0, sent / rate - (time.time() - t0) - 4))
                return
            a = 0; rng = self.headers.get("Range")
            if rng: a = int(rng.split("=")[1].split("-")[0])
            if a >= size: return self.send("", code=416)
            self.send_response(206 if rng else 200); self.send_header("Content-Type", "video/mp2t" if path.endswith("ts") else "video/x-matroska"); self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(size - a)); self.send_header("Content-Range", f"bytes {a}-{size-1}/{size}"); self.end_headers()
            with open(path, "rb") as f:
                f.seek(a)
                while d := f.read(65536): self.wfile.write(d)
        finally: OPEN["now"] -= 1
print("ready", flush=True)
ThreadingHTTPServer(("0.0.0.0", A.port), H).serve_forever()
