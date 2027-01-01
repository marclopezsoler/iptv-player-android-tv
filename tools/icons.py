"""Turns Phosphor icons (MIT, https://phosphoricons.com) into app/src/main/java/xyz/marclopez/stream/ui/Ph.kt.

Give it a folder with <name>.<weight>.svg files from the package @phosphor-icons/core 2.1.1:
  python3 tools/icons.py FOLDER
"""
import re, sys
FROM = sys.argv[1]
OUT = "app/src/main/java/xyz/marclopez/stream/ui/Ph.kt"
B, R, F = "bold", "regular", "fill"
ICONS = [
    ("Play", "play", F), ("Pause", "pause", F), ("Next", "skip-forward", F), ("Again", "arrow-counter-clockwise", B),
    ("Rewind", "rewind", F), ("Skip", "fast-forward", F), ("Add", "plus", B), ("Close", "x", B), ("Up", "caret-up", B), ("Down", "caret-down", B), ("Forward", "arrow-right", B), ("Back", "arrow-left", B),
    ("Home", "house", R), ("HomeOn", "house", F), ("Film", "film-strip", R), ("FilmOn", "film-strip", F), ("Series", "monitor-play", R), ("SeriesOn", "monitor-play", F),
    ("Tv", "television-simple", R), ("TvOn", "television-simple", F), ("Search", "magnifying-glass", B), ("SearchOn", "magnifying-glass", F), ("Gear", "gear-six", R), ("GearOn", "gear-six", F),
    ("Trailer", "video", F), ("Swap", "arrows-left-right", B), ("Subtitles", "subtitles", B), ("World", "globe-hemisphere-west", B), ("Server", "hard-drives", B), ("Link", "link", B),
    ("File", "file-text", B), ("Folder", "folder-open", B), ("Info", "info", B), ("History", "clock-counter-clockwise", B), ("Grid", "squares-four", B), ("Guide", "calendar-dots", B),
    ("Heart", "heart", B), ("HeartOn", "heart", F), ("Moon", "moon", B), ("Sound", "speaker-high", F), ("Sun", "sun", B), ("Tune", "sliders-horizontal", B), ("Language", "translate", B),
    ("Qr", "qr-code", B), ("Bell", "bell", B), ("BellOn", "bell-ringing", F), ("Lock", "lock-simple", F), ("Unlock", "lock-simple-open", B), ("Trash", "trash", B), ("Leave", "sign-out", B),
    ("List", "list-bullets", B), ("Erase", "backspace", B), ("Mic", "microphone", B), ("Speed", "gauge", B), ("Hidden", "eye-slash", B), ("Cast", "screencast", B), ("Mobile", "device-mobile", B), ("Check", "check", B), ("Timer", "timer", B), ("User", "user", B), ("Frame", "frame-corners", B), ("Save", "download-simple", B), ("Record", "record", F), ("Stop", "stop", F),
]
FLIP = {"Forward", "Back", "Leave", "List", "Erase"}
rows = []
for name, file, weight in ICONS:
    svg = open(f"{FROM}/{file}.{weight}.svg").read()
    body = re.sub(r"</?svg[^>]*>", "", svg).strip()
    paths = re.findall(r'<path d="([^"]+)"\s*/>', body)
    assert paths and not re.sub(r'<path d="[^"]+"\s*/>', "", body).strip(), (name, body[:200])
    rows.append(f'    val {name} by icon("{" ".join(paths)}"{", flip = true" if name in FLIP else ""})')
open(OUT, "w").write('''package xyz.marclopez.stream.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private fun icon(path: String, flip: Boolean = false) = lazy(LazyThreadSafetyMode.NONE) {
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 256f, viewportHeight = 256f, autoMirror = flip).addPath(addPathNodes(path), fill = SolidColor(Color.White)).build()
}

/** Phosphor icons, MIT licence, (c) 2023 Phosphor Icons. Written by tools/icons.py. */
@Suppress("MaxLineLength")
object Ph {
''' + "\n".join(rows) + "\n}\n")
print(len(rows), "icons")
