"""Writes dist/news.txt, to be attached to a release beside stream.apk: what the version brings, in every language of the app.
"Check for updates" shows it before anything is downloaded. Lines are language|title|text, made from the app's own texts.
Run: python3 tools/news.py my_lists/news_lists_desc audio_and_subtitles/news_tracks_desc play_on_tv/tip_send_desc"""
import pathlib, sys
root = pathlib.Path(__file__).parent.parent; out = []
for f in sorted((root / "tools/strings").glob("*.txt")):
    t = dict(l.split("|", 1) for l in f.read_text(encoding="utf-8").splitlines() if "|" in l)
    for pair in sys.argv[1:]:
        title, text = (t[k].replace("|", "/").replace("\\'", "'") for k in pair.split("/")); out.append(f"{f.stem}|{title}|{text}")
(root / "dist").mkdir(exist_ok=True); (root / "dist/news.txt").write_text("\n".join(out) + "\n", encoding="utf-8"); print(len(out), "lines")
