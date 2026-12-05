<div align="center">

<img src="docs/screenshots/fin-happy.png" alt="Fin, the Finboy jellyfish" width="168">

# Finboy

**A native Android client for Jellyfin: browse, stream and download for offline viewing, with a squishy jellyfish design.**

[![Download APK](https://img.shields.io/badge/Download-APK-8b5cf6?style=for-the-badge&logo=android&logoColor=white)](https://github.com/boydotdev/finboy/releases/latest)
&nbsp;
![Android 12+](https://img.shields.io/badge/Android-12%2B-3ddc84?style=for-the-badge&logo=android&logoColor=white)
&nbsp;
[![MIT License](https://img.shields.io/badge/License-MIT-blue?style=for-the-badge)](LICENSE)

[![Latest release](https://img.shields.io/github/v/release/boydotdev/finboy?label=release&color=8b5cf6)](https://github.com/boydotdev/finboy/releases/latest)
![Phone and Android TV](https://img.shields.io/badge/phone%20%2B%20Android%20TV-supported-3ddc84)
![Kotlin and Jetpack Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7f52ff?logo=kotlin&logoColor=white)

<sub>[Install](#install) · [Getting started](#getting-started) · [Features](#features) · [Build from source](#building-from-source) · [Docs](#project-docs)</sub>

<br>

<img src="docs/screenshots/home-dark.png" alt="Finboy home screen in the dark Abyss theme" width="260">
&nbsp;&nbsp;
<img src="docs/screenshots/home-light.png" alt="Finboy home screen in the light Milk theme" width="260">

<sub><b>Abyss</b> (dark) and <b>Milk</b> (light): the same home screen in both themes, or follow the system.</sub>

</div>

<br>

Finboy connects to your own [Jellyfin](https://jellyfin.org) server. It's built in Kotlin with
Jetpack Compose and Media3. Downloads fit a storage budget you set, playback resumes where you
left off, and you can request new titles through [Jellyseerr](https://github.com/Fallenbagel/jellyseerr)
if you run it. There are no accounts, analytics or ads. Finboy only talks to the servers you add.

## Screenshots

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/detail-movie.png" alt="Movie detail screen" width="190"><br><sub><b>Movie detail</b><br>Resume, download, tracks</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/downloads-quality.png" alt="Download quality picker" width="190"><br><sub><b>Download quality</b><br>Size and free space up front</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/audio-now-playing.png" alt="Audio now playing sheet" width="190"><br><sub><b>Now playing</b><br>10/30 s skips, sleep timer, queue</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/requests-discover.png" alt="Jellyseerr requests discover tab" width="190"><br><sub><b>Requests</b><br>Jellyseerr discover</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="4"><img src="docs/screenshots/player-landscape.png" alt="Landscape video player with Skip Intro" width="800"><br><sub><b>Video player</b>: chapter-tick scrubber, Skip Intro, subtitle tracks, picture-in-picture</sub></td>
  </tr>
</table>

<details>
<summary><b>Meet Fin</b>, the mascot (four moods from the design gallery)</summary>
<br>
<p align="center"><img src="docs/screenshots/fin-mascot.png" alt="Fin in four moods: Float, Swim, Droop and Happy, plus the bead loader" width="300"></p>
<p align="center"><sub>Float, Swim, Droop and Happy, plus the bead loader. See the <a href="docs/JELLY.md#fin">Jelly design language</a>.</sub></p>
</details>

## Features

- **Jellyfin browsing.** Home shelves for Continue Watching, Next Up, Continue Listening and
  Recently Added, plus Library browsing with sorting and filters, search, series, seasons and
  episodes. Cached pages stay browsable offline.
- **Media3 player.** ExoPlayer with direct play or transcoding, audio and subtitle track
  selection, streaming-quality presets, trickplay thumbnails when you scrub, and Skip Intro, Recap
  and Credits from Jellyfin media segments. Picture-in-picture and background audio come with a
  mini-player. Playback progress syncs back to Jellyfin and is queued when you're offline.
- **Audio resume.** Long audio such as audiobooks and podcasts remembers your position on the
  device, even though Jellyfin doesn't track it for plain audio.
- **Offline downloads that fit a budget.** Pick a quality profile per download, see size estimates
  before you commit, set a storage cap, and auto-delete watched episodes. Downloads can be limited
  to Wi-Fi and run as a background queue. Downloads include subtitles and artwork.
- **Jellyseerr requests (optional).** Browse trending and upcoming titles, search, and request
  movies or individual seasons. Track your requests and jump straight to the item when it lands.
- **Several servers and accounts.** Switch between saved accounts. Each server can have an
  optional direct LAN or Tailscale address that Finboy prefers when it's reachable.
- **Android TV and Google TV.** Finboy appears in the TV launcher with its own banner, and no
  touchscreen is required.
- **Abyss and Milk themes.** A dark violet theme and a light porcelain theme, or follow the system.
  Gel buttons, glass surfaces and a floating dock. Motion can be set to Lively, Calm or Still.

## Install

1. On your Android phone or TV (Android 12 or newer), download **Finboy-v*.apk** from the
   [latest release](https://github.com/boydotdev/finboy/releases/latest).
2. Open it and allow your browser or file manager to install unknown apps when Android asks.
3. To update later, install the newer APK from Releases over the top. Your sign-in and downloads
   are kept.

## Getting started

1. Open Finboy and enter your Jellyfin server address, for example `https://jellyfin.example.com`.
2. Sign in with **Quick Connect**: approve the code from the Jellyfin web dashboard or another
   signed-in app. You can also use your username and password.
3. Optionally tap **Direct / local URL** and add your server's LAN or Tailscale address, such as
   `http://192.168.1.20:8096`. Finboy checks that it's the same server and uses it when it's reachable,
   which is faster at home and avoids a reverse proxy. Otherwise, it falls back to the main address.

### Which addresses work?

| Address | Example | Allowed |
|---|---|---|
| HTTPS, any host | `https://jellyfin.example.com` | ✅ |
| HTTP on a home network (RFC 1918) | `http://192.168.1.20:8096`, `http://10.0.0.5:8096`, `http://172.16.0.2:8096` | ✅ |
| HTTP on Tailscale (100.64.0.0/10) | `http://100.101.102.103:8096` | ✅ |
| HTTP on mDNS / loopback | `http://jellyfin.local:8096`, `http://localhost:8096` | ✅ |
| HTTP on a public host | `http://jellyfin.example.com` | ❌ Use HTTPS |

Finboy refuses plain HTTP to public hosts so your password and access token aren't sent
unencrypted over the internet. If your server is only on your LAN or tailnet, plain HTTP is fine.

### Requests (Jellyseerr)

The **Requests** tab is optional. If you run Jellyseerr, enter its URL there (or under
**Settings → Requests**). Finboy checks the server before saving the URL. Then sign in with your
Jellyfin account or a local Jellyseerr account. The same HTTPS and private-network rules apply.

### Tips

- **Settings → Download defaults** sets the default quality, the storage cap, Wi-Fi only and
  auto-delete for watched items.
- If your server sends H.264, Settings explains how a server admin can turn on HEVC encoding
  for downloads about 35–45% smaller. Finboy never changes server settings.
- Downloads play offline from the **Downloads** tab, and playback progress syncs when you're back online.

## Building from source

Requirements: JDK 17 and the Android SDK (compile SDK 36). Gradle is provided by the wrapper.

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk

./gradlew testDebugUnitTest      # JVM unit + Compose UI tests (no emulator needed)
./gradlew recordRoborazziDebug   # render screenshots to app/build/outputs/roborazzi
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
```

### Signed release builds

Create a `keystore.properties` file outside the repo:

```properties
storeFile=/absolute/path/to/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

Then build:

```bash
./gradlew assembleRelease -PreleaseSigningFile=/absolute/path/to/keystore.properties
```

Release builds use R8 and resource shrinking.

### Optional: self-hosted update feed

Public builds don't check for updates. Settings links to GitHub Releases instead. If you host
your own builds, pass an origin and Finboy will poll `<origin>/downloads/finboy.json` and install
updates signed with the same key:

```bash
./gradlew assembleRelease -PupdateOrigin=https://updates.example.com -PreleaseSigningFile=…
```

The feed is JSON with `versionCode`, `versionName`, `sha256`, `url` (`/downloads/Finboy.apk`) and
optional `notes`. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#automatic-updates).

## Project docs

- [Design](docs/DESIGN.md): navigation, user experience and download profiles.
- [Jelly design language](docs/JELLY.md): palettes, typography, gel, glass and motion.
- [Architecture](docs/ARCHITECTURE.md): packages, contracts, offline engine, security policy.

## Tech stack

Kotlin · Jetpack Compose · Material 3 · AndroidX Media3 (ExoPlayer) · OkHttp · Coil ·
kotlinx.serialization · WorkManager · Robolectric + Roborazzi

## License

Finboy is released under the [MIT License](LICENSE). Bundled fonts (Fredoka and Google Sans Flex)
are licensed under the SIL Open Font License; see [docs/licenses](docs/licenses).

Finboy is an independent project and isn't affiliated with Jellyfin or Jellyseerr.
