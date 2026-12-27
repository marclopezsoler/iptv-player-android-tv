# Finestra TV

A clean, fast IPTV player for Android TV and Google TV. No ads, no trackers, no account, no server in between: it connects only to the provider you enter and to the image addresses that provider lists.

![Home](docs/images/home.png)

| Films | Guide |
|---|---|
| ![Films](docs/images/films.png) | ![Guide](docs/images/guide.png) |

*Screenshots use the made-up provider in `tools/`.*

**Finestra TV is only a player. It includes no channels, films, series or playlists.** Use it with a service you are entitled to watch.

## Features

- Log in with Xtream Codes, an M3U link or an M3U file; keep several profiles
- Home with "Continue watching", favourites and recent additions
- Films and series with tidied titles, artwork, sorting and instant search
- Live TV with channel zapping, a programme guide and past programmes, where the provider offers them
- Built-in player: resume, next episode, audio and subtitle choice
- Dolby Digital, Dolby Digital Plus, DTS and MP2 sound decoded in the app
- Matches the TV's refresh rate to the video for smooth motion
- Hide and reorder categories; adult ones start hidden (this is not a PIN lock)
- English, Catalan and Spanish

## Install

Needs Android 9 or later on the TV. Developed and tested on a Chromecast with Google TV (HD output); other devices are untested.

1. Download `finestra-tv.apk` from [Releases](../../releases/latest).
2. Install it with a file manager on the TV, or from a computer: `adb install finestra-tv.apk`

## Privacy

Logins are encrypted on the device with a key held by the Android Keystore. Many providers only offer `http`, in which case your login travels unencrypted between the TV and the provider. The app marks those profiles.

## Build

Needs JDK 17 or later and the Android SDK.

```
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

For a signed release build, create `signing/finestra.jks` with a key named `finestra`, and `signing/signing.properties` with `password=…`. Both are ignored by git.

`tools/fake_provider.py <folder>` runs a made-up provider for testing (needs Python and ffmpeg; user and password are both `test`).

## Licence

GPL-3.0, see [LICENSE](LICENSE). Sound decoding uses [Jellyfin's FFmpeg decoder for Media3](https://github.com/jellyfin/jellyfin-androidx-media) (GPL-3.0). The Inter typeface is under the [SIL Open Font License](docs/Inter-LICENSE.txt).

Not affiliated with any IPTV provider or with Google.
