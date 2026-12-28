<img src="docs/site/icon.png" width="96" alt="Stream logo: a white plush ball in red and blue 3D glasses">

# Stream

A private IPTV player for Android TV and Google TV, made to reach open channels with nobody in between.

Website: https://stream.marclopez.xyz

- **No ads, no trackers, no account, no server of ours.** A fresh install contacts nobody until you add a source.
- **Your keys stay yours.** Your login is encrypted on the TV with a key that the TV creates and keeps. We never have it, so we cannot read, reset or hand over anything.
- **Nothing is shared.** No analytics, no crash reports, no cloud backup, and no viewing history given to other apps unless you turn that on.
- **Open channels first.** Public TV and radio by country, with no sign-up.

![Home](docs/images/home.jpg)

| Films | Film page |
|---|---|
| ![Films](docs/images/films.jpg) | ![Film page](docs/images/film.jpg) |

| Live, with free channels | Programme guide |
|---|---|
| ![Live, with free channels](docs/images/live.jpg) | ![Programme guide](docs/images/guide.jpg) |

| Radio | Tiles layout |
|---|---|
| ![Radio](docs/images/radio.jpg) | ![Tiles layout](docs/images/tiles.jpg) |

| Rows layout | Neon style |
|---|---|
| ![Rows layout](docs/images/rows.jpg) | ![Neon style](docs/images/neon.jpg) |

| Retro style | Pixel style |
|---|---|
| ![Retro style](docs/images/retro.jpg) | ![Pixel style](docs/images/pixel.jpg) |

*The films and series shown are made up and drawn by `tools/demo_art.py`. The Live, guide and radio pictures show the free channels for Spain; those names and logos belong to their broadcasters, who are not connected to this project.*

**Stream is only a player. It hosts no channels, films or series.** Use it with a service you are entitled to watch, or with the free channels below.

## Free channels

No provider? Choose "Free channels" and a country, and Stream loads public TV and radio from lists kept by others:

| List | Used for | |
|---|---|---|
| [TDTChannels](https://github.com/LaQuay/TDTChannels) | Spain: TV, radio and programme guide | Links to the broadcasters' official streams; free for personal, non-commercial use |
| [Free-TV](https://github.com/Free-TV/IPTV) | TV in about 80 other countries | Accepts only channels that are officially free |
| [Radio Browser](https://www.radio-browser.info) | Radio, the 200 most voted stations per country | Open community directory |

The lists are fetched only if you choose this, straight from those sites, and none is copied into this repository. Stream does not control them: some channels will not work, or only inside their own country. To have a channel corrected or removed, contact the list it comes from.

## Features

- Free public TV and radio by country, no account needed
- Log in with Xtream Codes, an M3U link or an M3U file; keep several profiles
- Full-screen artwork with liquid glass menus: "Continue watching", favourites and recent additions in one row (Android 13 or later; plain dark panels before that)
- Films and series with tidied titles, artwork, sorting and instant search
- Channels start playing behind the menu as you move over them, and carry on without a break when you open them (can be turned off)
- A side menu lists every category of films, series and channels
- Three layouts (dock, rows, tiles) and five styles (liquid glass, minimal, pixel, retro, neon), under Settings > Appearance
- Live TV with channel zapping, a programme guide and past programmes, where the provider offers them
- Built-in player: resume, next episode, audio and subtitle choice
- Dolby Digital, Dolby Digital Plus, DTS and MP2 sound decoded in the app
- Matches the TV's refresh rate to the video for smooth motion
- Can show what you were watching on the TV's home screen, ready to resume (off by default)
- Hide and reorder categories; adult ones start hidden (this is not a PIN lock)
- 49 languages, chosen in the app or taken from the TV, right-to-left ones included: Arabic, Basque, Bengali, Bulgarian, Catalan, Chinese (Simplified and Traditional), Croatian, Czech, Danish, Dutch, English, Estonian, Filipino, Finnish, French, Galician, German, Greek, Hebrew, Hindi, Hungarian, Icelandic, Indonesian, Italian, Japanese, Korean, Latvian, Lithuanian, Malay, Norwegian, Persian, Polish, Portuguese (Portugal and Brazil), Romanian, Russian, Serbian, Slovak, Slovenian, Spanish, Swahili, Swedish, Tamil, Thai, Turkish, Ukrainian, Urdu and Vietnamese

The translations were written by an AI and have not been checked by native speakers. Corrections are welcome: edit `tools/strings/<language>.txt` and run `python3 tools/strings.py`.

## Install

Needs Android 9 or later on the TV. Developed and tested on a Chromecast with Google TV (HD output); other devices are untested.

Pick one:

- **Type an address on the TV:** install Downloader from Google Play, open it and type `stream.marclopez.xyz/tv`.
- **Get updates too:** add `https://github.com/marclopezsoler/iptv-player-android-tv` in [Obtainium](https://github.com/ImranR98/Obtainium), an open source app that installs from the source and tells you about new versions.
- **Use the file:** download `stream.apk` from [Releases](../../releases/latest) and open it with a file manager on the TV, or from a computer: `adb install stream.apk`

Downloader and Obtainium are made by others, with their own privacy rules.

## Privacy and security

### Who the app talks to

Stream has no server and no advertising, analytics or crash-reporting code, and it does not use Google Play services. A fresh install sends nothing. After that, it connects only to:

| Who | When | What they can see |
|---|---|---|
| Your provider or playlist | When you add it, on refresh and while you browse or watch | Your IP address, your login and what you open |
| TDTChannels, Free-TV (on GitHub) or Radio Browser | Only if you choose "Free channels", and on refresh | Your IP address and the country you picked |
| The broadcaster of a channel | When it plays, including the preview while you browse (can be turned off) | Your IP address and the channel |
| Sites that host posters and logos | When those pictures are shown (can be turned off) | Your IP address and the picture |

No player can hide your IP address from the server it plays from. Requests carry no name, no identifier and no cookies: servers only see the name of the network library, which many apps share.

### Your keys

- Your account is encrypted on the device (AES-256-GCM): name, server address, username, password, playlist links and expiry date. The key is created on the TV and held by the Android Keystore, which does not let apps read it out, not even this one. Stream addresses from your own playlists, which often contain a login or a token, are encrypted too. Imported playlist files are deleted once read.
- There is no recovery and no copy. If the TV is reset, you log in again.
- Not encrypted: the names of channels and films, artwork links (which can show the provider's address, but not your login), favourites and history. Other apps cannot read them.
- Many providers only offer `http`, in which case your login travels unencrypted between the TV and the provider, and no player can change that. If you type a server without `http://` or `https://`, the encrypted connection is tried first. The app marks unencrypted profiles, and moves them to the encrypted address by itself if the provider has one that works.

### What stays on the TV

- Nothing is backed up to the cloud or moved to another device, nothing is written to the system log, and the login form is hidden from screenshots and screen recordings.
- Playlists can only point to network addresses, never to files on the TV. Downloads have size limits, and a playlist sent by another app is added only after you confirm.
- Showing what you were watching on the TV's home screen is off by default. If you turn it on, the app writes titles, progress and a picture to Android TV's shared Watch Next list, which the home screen app can read; on most TVs that app is Google's. The picture is the artwork, or a still of the video taken on the TV. No adult content, hidden categories, addresses or logins are written. Anyone updating from 1.5 or earlier keeps the setting they had, which was on unless they had changed it.
- The app file contains no hidden data for Google: the encrypted library list that Android's build tools add by default is left out.

### Check it yourself

All the code is here. The tests fail if any address other than the three free lists is ever written into the app, or if an advertising or analytics library is added.

## Build

Needs JDK 17 or later and the Android SDK.

```
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

For a signed release build, create `signing/stream.jks` with a key named `stream`, and `signing/signing.properties` with `password=…`. Both are ignored by git.

`tools/fake_provider.py <folder>` runs a made-up provider for testing (needs Python and ffmpeg; user and password are both `test`).

## Licence

GPL-3.0, see [LICENSE](LICENSE). Sound decoding uses [Jellyfin's FFmpeg decoder for Media3](https://github.com/jellyfin/jellyfin-androidx-media) (GPL-3.0). The typefaces are under the SIL Open Font License: [Inter](docs/Inter-LICENSE.txt), [Jersey](docs/Jersey-LICENSE.txt), [Righteous](docs/Righteous-LICENSE.txt) and [Oxanium](docs/Oxanium-LICENSE.txt).

Not affiliated with any IPTV provider or with Google.
