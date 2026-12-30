#!/usr/bin/env python3
"""Draws the QR code that leads to the website, for the app, and the one to the steps for a server. Needs qrencode. Run: python3 tools/qr.py"""
import os, subprocess
root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
for name, address in (("qr", "https://stream.marclopez.xyz"), ("qr_server", "https://stream.marclopez.xyz/server")):
    rows = subprocess.run(["qrencode", "-t", "ASCII", "-l", "M", "-m", "4", address], check=True, capture_output=True, text=True).stdout.splitlines()
    n = len(rows); dark = [[r[2 * x] == "#" for x in range(n)] for r in rows]
    path = ""
    for y, r in enumerate(dark):
        x = 0
        while x < n:
            w = 0
            while x + w < n and r[x + w]: w += 1
            if w: path += f"M{x},{y}h{w}v1h-{w}z"
            x += w or 1
    open(os.path.join(root, f"app/src/main/res/drawable/{name}.xml"), "w").write(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Drawn by tools/qr.py: {address} -->
<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{n}dp" android:height="{n}dp" android:viewportWidth="{n}" android:viewportHeight="{n}">
    <path android:fillColor="#FFFFFFFF" android:pathData="M0,0h{n}v{n}h-{n}z" />
    <path android:fillColor="#FF000000" android:pathData="{path}" />
</vector>
''')
    print(name, n, "modules")
