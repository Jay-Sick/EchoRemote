# Echo Remote

<p align="center">
  <img src="EchoRemote.jpg" alt="Echo Remote running on an Amazon Echo Show 5" width="700">
</p>

**An always-on music display for a repurposed Amazon Echo Show 5.**

Echo Remote is an Android app that turns a 2019 Amazon Echo Show 5 running LineageOS 18.1 (Android 11) into a dedicated Bluetooth speaker display. When a phone streams music to the Echo, the app shows what's playing: title, artist, album, album art, a live progress bar and a clock. It also has playback and volume controls you can use from the touchscreen.

---

## Contents

- [Features](#features)
- [How it works](#how-it-works)
  - [Overview](#overview)
  - [Reading what's playing](#1-reading-whats-playing)
  - [Sending playback commands](#2-sending-playback-commands)
  - [Volume](#3-volume)
  - [Album art lookup](#4-album-art-lookup)
  - [The always-on display](#5-the-always-on-display)
  - [Launch on startup](#6-launch-on-startup)
  - [Settings and storage](#7-settings-and-storage)
- [Project structure](#project-structure)
- [Requirements](#requirements)
- [Building and installing](#building-and-installing)
- [First-time setup](#first-time-setup)
- [Limitations](#limitations)
- [Tech stack](#tech-stack)
- [What I learned](#what-i-learned)

---

## Features

- **Now playing:** the song title, artist and album, album art, a progress bar with elapsed and total time, and a clock.
- **Playback controls:** previous, play/pause and next are sent to the phone over Bluetooth.
- **Volume control:** a thick slider plus −/+ buttons for the Echo's speaker. It stays in sync when the volume is changed from the phone or the hardware buttons.
- **Album art lookup:** finds covers online and falls back across three free services. A label on the cover shows which service supplied it.
- **Always-on display:** the screen never sleeps and the app runs full screen with no status or navigation bars.
- **Settings menu (⚙):**
  - Brightness slider, or follow the system brightness
  - Dark / light mode
  - Show or hide album art. Hiding it switches to a larger, centered layout.
  - Launch on startup, which sets Echo Remote as the home screen
  - Open other apps, to reach the normal launcher
- **Remembers settings:** all settings are saved and restored after a restart.

---

## How it works

### Overview

```
 ┌─────────────┐   A2DP (audio)          ┌──────────────────────────────────────────┐
 │             │ ──────────────────────► │  Echo Show 5 (LineageOS 18.1, A2DP sink) │
 │    Phone    │                         │                                          │
 │ (Spotify,   │   AVRCP (song info,     │  Android Bluetooth stack                 │
 │  YT Music…) │ ◄────── play/pause/skip)│    └─ AVRCP controller media session     │
 │             │ ──────────────────────► │           │                              │
 └─────────────┘                         │           ▼                              │
                                         │  Echo Remote                             │
                                         │    ├─ MediaConnector  (song + controls)  │
                                         │    ├─ VolumeState     (speaker volume)   │
                                         │    ├─ ArtworkLookup ──┼──► iTunes /      │
                                         │    │                  │    MusicBrainz / │
                                         │    │                  │    Deezer (Wi-Fi)│
                                         │    └─ PlayerScreen    (the UI)           │
                                         └──────────────────────────────────────────┘
```

Two Bluetooth profiles connect the phone and the Echo:

- **A2DP** carries the audio. This LineageOS build lets the Echo act as an A2DP **sink** (a Bluetooth speaker), so the phone streams music to it like any other speaker.
- **AVRCP** carries remote-control data in both directions. The phone (the AVRCP target) sends song details and playback state. The Echo (the AVRCP controller) sends commands like play, pause and skip.

Android's Bluetooth stack takes the incoming AVRCP data and exposes it as a standard Android **media session**. That's the same interface that music apps, lock screens and car displays use. Echo Remote reads that session and draws its own interface on top of it.

### 1. Reading what's playing

**`MediaConnector.kt`**

The app finds the Bluetooth media session in two ways:

1. **Direct connection (primary).** It connects a `MediaBrowser` to the Bluetooth stack's own service, `com.android.bluetooth/.avrcpcontroller.BluetoothMediaBrowserService`. This needs no permission. The connection returns a session token, which becomes a `MediaController`. If the service isn't available yet (for example, nothing is paired), the app retries every 5 seconds.
2. **Active sessions (optional backup).** If the user grants notification access, the app also watches every active media session through `MediaSessionManager`. It prefers the Bluetooth session, then whichever session is playing. `MediaListenerService.kt` is an empty `NotificationListenerService` that exists only because Android ties this permission to such a service.

Once it has a `MediaController`, the app registers a callback for two events:

- `onMetadataChanged`: the song title, artist, album, duration and any embedded artwork
- `onPlaybackStateChanged`: playing or paused, plus the position at the moment of the last update

These values are stored in Compose state, so the screen redraws automatically whenever they change.

**Smooth progress bar.** The phone reports the song position only now and then, not every second. The app estimates the current position between updates:

```
position = lastReportedPosition + (timeNow − timeOfLastReport) × playbackSpeed
```

A timer refreshes this twice a second, which also keeps the clock current.

### 2. Sending playback commands

The previous, play/pause and next buttons call `MediaController.transportControls` (`skipToPrevious()`, `play()`, `pause()`, `skipToNext()`). The Bluetooth stack turns these into AVRCP pass-through commands and sends them to the phone, which controls whatever app is playing.

### 3. Volume

**`VolumeState.kt`**

Audio received over Bluetooth plays through the Echo's media stream (`STREAM_MUSIC`), so the slider and buttons use `AudioManager` to change that stream directly. A broadcast receiver listens for `android.media.VOLUME_CHANGED_ACTION`, so the slider also moves when the volume changes elsewhere. That includes the Echo's hardware buttons and the phone's volume through Bluetooth absolute volume.

### 4. Album art lookup

**`ArtworkLookup.kt`**

Android 11 can receive cover art over Bluetooth (AVRCP 1.6 cover art), but only if the ROM turns on a system setting called `avrcp_controller_enable_cover_art`. This LineageOS build leaves it off, and apps can't change it. So when the media session has no artwork, Echo Remote looks it up online.

**Cleaning up the search.** Song titles from streaming apps often include extras that make searches miss. Before searching, the app removes:

- Bracketed extras: "(Remastered 2011)", "[Official Video]"
- Suffixes after a dash: " - Live", " - Radio Edit"
- Featured artists: "feat. …", "ft. …"
- Additional artists, keeping only the first ("A, B", "A & B", "A x B")
- " - Topic" from YouTube Music channel names

**Sources, tried in order.** The first one that returns an image is used:

| # | Service | How |
|---|---|---|
| 1 | **Apple Music** (iTunes Search API) | Searches songs by artist and title, then asks for a 600×600 version of the cover. |
| 2 | **MusicBrainz** + **Cover Art Archive** | Finds matching recordings in MusicBrainz, then checks up to 4 of their releases for front cover art. This is good for independent and older music. |
| 3 | **Deezer** | Tries an exact `artist:"…" track:"…"` search first, then a looser one. |

None of these services need an account or API key. Lookups run on a background thread so the screen never freezes. The results for the last 30 songs are cached, so a repeated song doesn't trigger another lookup.

A small label in the bottom-left corner of the cover shows where it came from: **Apple Music**, **MusicBrainz**, **Deezer**, or **Bluetooth** if the phone ever sends it directly.

### 5. The always-on display

**`MainActivity.kt`**

- `FLAG_KEEP_SCREEN_ON` keeps the screen awake while the app is showing.
- The status and navigation bars are hidden. They come back temporarily if you swipe from the edge, and are hidden again whenever the app regains focus.
- **Brightness** is set on the app's own window (`WindowManager.LayoutParams.screenBrightness`) rather than system-wide. That avoids needing the "Modify system settings" permission, which this low-RAM ROM restricts. The setting applies whenever Echo Remote is on screen, which is all the time when it's used as the display. "Use system" hands control back to the Echo's normal brightness.

### 6. Launch on startup

Android 11 blocks apps from opening themselves in the background, including at boot. The usual exception, the "Display over other apps" permission, is turned off on low-RAM builds like this one.

Echo Remote works around this by acting as a **home screen**, because Android always opens the home screen after booting:

- The manifest has an `activity-alias` named `HomeAlias` that points at the main screen and has the `HOME` category. It's **disabled by default**, so installing the app never takes over the home button unexpectedly.
- Tapping **Change** in Settings enables the alias with `PackageManager.setComponentEnabledSetting` and opens Android's *Default home app* screen. Pick Echo Remote there.
- The setting shows **On** when Echo Remote is the current default home app. The app checks this each time it comes back to the foreground by resolving the `HOME` intent.
- **Open other apps** finds the Echo's normal launcher (Trebuchet) and opens it, so Settings and other apps are still reachable. Pressing Home returns to Echo Remote.
- While Echo Remote is the home screen, the Back button does nothing, so the display can't be closed by accident.

### 7. Settings and storage

Settings are stored in `SharedPreferences` (`dark_mode`, `show_art`, `brightness`). Launch on startup isn't stored there; it's read from Android's actual default home app each time. The settings menu takes 85% of the screen width and scrolls. `Scrollbar.kt` draws an always-visible scroll bar so it's clear there are more settings below.

When **Show album art** is off, the cover and its online lookup are skipped. The rest of the screen switches to a centered layout with bigger text and buttons.

---

## Project structure

```
EchoRemote/
├── app/
│   ├── build.gradle.kts                  App config: SDK levels, Compose, dependencies
│   └── src/main/
│       ├── AndroidManifest.xml           Permissions, main screen, home-screen alias, listener service
│       ├── java/com/example/echoremote/
│       │   ├── MainActivity.kt           Always-on window, brightness, theme, settings storage, home-screen logic
│       │   ├── PlayerScreen.kt           The whole UI (now playing, controls, volume, settings menu)
│       │   ├── MediaConnector.kt         Finds the Bluetooth media session; song info and playback commands
│       │   ├── VolumeState.kt            Echo speaker volume, kept in sync with outside changes
│       │   ├── ArtworkLookup.kt          Online album art search across three services, with caching
│       │   ├── MediaListenerService.kt   Empty service that enables the optional notification access
│       │   └── Scrollbar.kt              Always-visible scroll bar for the settings menu
│       └── res/
│           ├── drawable/                 Icons (play, pause, skip, volume, settings, music note, app icon)
│           ├── mipmap-anydpi-v26/        Adaptive launcher icon
│           └── values/                   App name, theme, icon background color
├── build.gradle.kts                      Plugin versions (Android Gradle Plugin, Kotlin, Compose compiler)
├── settings.gradle.kts                   Project name and repositories
├── gradle.properties
└── gradle/wrapper/                       Gradle wrapper (8.14.3)
```

---

## Requirements

**Target device**
- 2019 Amazon Echo Show 5 (codename `checkers`) running **LineageOS 18.1** with Bluetooth A2DP sink support
- Wi-Fi, for album art lookup (optional)

**To build**
- Android Studio (recent version)
- JDK 17–24. Gradle 8.14.3 doesn't support JDK 25; if prompted, choose **Use JVM 21**.
- Android SDK Platform 35. Android Studio installs it when asked.

**Versions**

| | |
|---|---|
| minSdk / targetSdk / compileSdk | 26 / 35 / 35 |
| Kotlin | 2.1.20 |
| Android Gradle Plugin | 8.11.1 |
| Gradle | 8.14.3 |
| Compose BOM | 2025.06.00 |

The app is pure Kotlin with no native code, so one APK runs on any CPU architecture, including the Echo's arm64-v8a.

---

## Building and installing

**Build the APK**

In Android Studio, go to **Build → Build App Bundle(s) / APK(s) → Build APK(s)**, or run:

```
.\gradlew assembleDebug
```

The APK is created at:

```
app\build\outputs\apk\debug\app-debug.apk
```

**Install on the Echo**

- **From Android Studio:** turn on USB debugging on the Echo, connect it by USB, select it in the device dropdown and press **Run ▶**.
- **Without a cable:** copy `app-debug.apk` to the Echo and open it with the file manager, allowing installs from unknown sources when asked.

**Test without the Echo (optional)**

Create an emulator in Device Manager with a custom hardware profile: 5.5", 960×480, landscape, API 30. The emulator can't act as a Bluetooth speaker, so it's only useful for checking the layout, settings and volume.

---

## First-time setup

1. Pair your phone with the Echo over Bluetooth, the same way as any Bluetooth speaker.
2. Open **Echo Remote** and play music on your phone.
3. If song info doesn't appear, tap **"Not detecting music?"** at the top and turn on notification access for Echo Remote.
4. *(Optional)* In **⚙ Settings → Launch on startup → Change**, pick **Echo Remote** as the home app so it opens automatically after every reboot.

---

## Limitations

- **No seeking or scrubbing.** AVRCP has no "jump to a time" command, so the progress bar is read-only. Holding fast-forward and rewind was tried, but phones and music apps handle it inconsistently.
- **Album art comes from online lookups, not the phone.** This ROM has Bluetooth cover art turned off. Songs not in any of the three databases (some YouTube-only uploads, covers, remixes) show the music-note placeholder.
- **Brightness only applies while Echo Remote is on screen.** It's set on the app's own window, not system-wide.
- **Built for one device.** It should run on any Android 8+ device that acts as a Bluetooth A2DP sink, but it was designed and tested for the Echo Show 5's 960×480 landscape screen.

---

## Tech stack

- **Language:** Kotlin
- **UI:** Jetpack Compose with Material 3
- **Android APIs:** `MediaBrowser`, `MediaController`, `MediaSessionManager`, `NotificationListenerService`, `AudioManager`, `PackageManager` component toggling, window insets and brightness
- **Bluetooth:** A2DP sink and AVRCP controller, through the system Bluetooth stack's media browser service
- **Web APIs:** iTunes Search API, MusicBrainz, Cover Art Archive, Deezer
- **Tools:** Android Studio, Gradle, ADB, TWRP, LineageOS 18.1

---

## What I learned

- **Bluetooth media works differently from how it looks.** The phone and speaker exchange only a small set of AVRCP commands, so features that seem simple, like dragging to a spot in a song, can't be done.
- **Working around platform restrictions.** Android 11 blocks background app launches, and low-RAM builds hide the usual permission. Making the app an optional home screen solved launch-on-boot cleanly with no permissions.
- **Building reliable fallbacks.** No single music database has every cover, so chaining several free APIs with title cleanup and caching gives much better coverage than any one alone.
- **Designing for unusual hardware.** A 5.5" 960×480 landscape screen that's always on needs large touch targets, readable text at a distance, and settings that fit or scroll.
