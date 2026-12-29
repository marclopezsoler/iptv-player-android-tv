#!/usr/bin/env python3
"""Writes down how many times each version has been downloaded, and draws the README's badge.

GitHub already keeps these totals (needs the gh command). Only the date, the version and the number are saved.
"""
import csv, datetime, json, os, subprocess, sys

HERE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../docs/stats")
REPO = os.environ.get("REPO", "marclopezsoler/iptv-player-android-tv")

def add(rows, today, counts):
    """Running twice in a day replaces that day's lines."""
    return [r for r in rows if r[0] != today] + [(today, v, n) for v, n in counts]

def total(rows):
    """A release taken off GitHub keeps the last number it had."""
    best = {}
    for _, v, n in rows: best[v] = max(best.get(v, 0), n)
    return sum(best.values())

def badge(n):
    n = f"{n:,}"; left = 78; right = 16 + round(6.9 * len(n)); w = left + right
    return f'''<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="22" role="img" aria-label="downloads: {n}"><title>downloads: {n}</title><clipPath id="r"><rect width="{w}" height="22" rx="5"/></clipPath><g clip-path="url(#r)"><path fill="#3a3a41" d="M0 0h{left}v22H0z"/><path fill="#f4f4f5" d="M{left} 0h{right}v22H{left}z"/></g><g font-family="Inter,Verdana,DejaVu Sans,sans-serif" font-size="11" text-anchor="middle"><text x="{left / 2}" y="15" fill="#fff" textLength="62">downloads</text><text x="{left + right / 2}" y="15" fill="#0d0d10" font-weight="700">{n}</text></g></svg>
'''

def main():
    path = os.path.join(HERE, "downloads.csv")
    with open(path, newline="") as f: rows = [(d, v, int(n)) for d, v, n in list(csv.reader(f))[1:]]
    out = subprocess.run(["gh", "api", "--paginate", f"repos/{REPO}/releases", "--jq", ".[] | [.tag_name, ([.assets[] | select(.name | endswith(\".apk\")) | .download_count] | add // 0)]"], check=True, capture_output=True, text=True).stdout
    counts = sorted((json.loads(x) for x in out.splitlines()), key=lambda c: [int(p) for p in c[0].lstrip("v").split(".")])
    if not counts: sys.exit("GitHub gave no releases; nothing changed")
    rows = add(rows, datetime.datetime.now(datetime.timezone.utc).date().isoformat(), counts)
    with open(path, "w", newline="") as f:
        w = csv.writer(f, lineterminator="\n"); w.writerow(("date", "version", "downloads")); w.writerows(rows)
    with open(os.path.join(HERE, "badge.svg"), "w") as f: f.write(badge(total(rows)))
    print("total", total(rows))

if __name__ == "__main__": main()
