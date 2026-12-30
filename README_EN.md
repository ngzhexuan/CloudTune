<div align="center">

# CloudTune (云韵音乐)

**Pure Offline Lossless Music Player · PC-to-Phone Wi-Fi Incremental Sync · Driver-Friendly Car Mode**

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Windows%20%7C%20Android-2ea44f.svg)](#quick-start)
[![Audio](https://img.shields.io/badge/Audio-FLAC%20%7C%20Hi--Res%20%7C%20USB%20DAC-ec4141.svg)](#core-highlights)
[![Language](https://img.shields.io/badge/UI-%E4%B8%AD%E6%96%87%20%2F%20English-7c3aed.svg)](#bilingual-ui-chinese--english)

[中文](README.md) | **English**

</div>

---

CloudTune is a clean, self-owned offline music ecosystem built for lossless library enthusiasts. It pairs a **standalone single-file Windows desktop player** with a **native Android app (Jetpack Media3)** supporting phones, large-screen tablets, and Android Auto — with zero ads, zero forced accounts, and zero telemetry.

---

## Core Highlights

### 1. Pure Offline Lossless Playback
- **Full Lossless Format Support**: Native playback for `FLAC / WAV / ALAC / APE / MP3 / M4A / AAC / OGG / Opus` with Gapless playback and configurable Crossfade.
- **Audiophile DSP & Output Pipeline**:
  - **Android**: 64-bit floating-point 10-band parametric EQ (31Hz–16kHz), preamp gain, L/R balance, ReplayGain, soft clipping limiter, and three output paths (**Standard / AAudio Hi-Res / Android 14+ USB DAC Bit-Perfect**) with a live 4-stage audio signal chain inspector.
  - **Windows**: Web Audio 32-bit 10-band real-time EQ, live frequency response curve, hot-swappable audio output device selection, background system tray playback, and Windows SMTC media key support.
- **Rich Library & Bilingual Lyrics**: Synced LRC lyrics with dual-language merging, multi-edition album grouping, multi-disc sections (`Disc 1 / Disc 2`), A–Z quick jump, `.m3u8` playlist import/export, and 3 UI style presets (*Fluid Minimal*, *Dark Efficiency*, *Audiophile Pro*).

### 2. PC-to-Phone Wi-Fi Incremental Sync
- **Zero-Cable LAN Discovery**: Connect your PC and phone to the same Wi-Fi, tap **Auto-Discover PC** (UDP broadcast) or scan the QR code to pair instantly.
- **Delta Sync in One Tap**: Only transfers newly added or modified tracks, album art, synced `.lrc` lyrics, and playlists. Supports **Lossless File Passthrough** (no transcoding) and mobile-to-PC upload with automatic quality upgrade.
- **Built-in QR APK Installer**: Install or update the Android app directly over LAN from the Windows desktop app.

### 3. Driver-Friendly Car Mode & Android Auto
- **Built for Eyes-Free Control**: Dedicated Car Mode keeps the screen awake with a glare-free blurred dark backdrop, centered driving session timer, oversized transport buttons, high-contrast large synced lyrics, and a driver-friendly song picker.
- **Full Automotive Integration**: Background playback with screen locked, audio focus ducking for navigation prompts, auto-pause on Bluetooth disconnect, steering wheel media controls, and native **Android Auto** media library browsing.

---

## Screenshots

> Drop your screenshots into `docs/screenshots/` using the filenames below and they will appear automatically.

| Windows Desktop Player | Android Player & Car Mode |
| :---: | :---: |
| ![Windows Desktop Player](docs/screenshots/desktop-player.png) | ![Android & Car Mode](docs/screenshots/android-car-mode.png) |

---

## Quick Start

### Option 1: Download Prebuilt Binaries (Recommended)
Grab the latest release from **[Releases](../../releases)**:
1. **Windows**: Download `CloudTune-Windows-*.exe` and double-click to launch (no Python required; creates `Library/` and `Data/` alongside the executable).
2. **Android**: Download and install `CloudTune-Android-*.apk`, or scan the QR code inside the Windows app under **Phone Sync**.

### Option 2: Build from Source

#### Windows Desktop (Python 3.10+)
```bash
# 1. Create a virtual environment and install dependencies
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt

# 2. Run directly from source
python app/tray.py

# 3. (Optional) Package a clean single-file Windows EXE to release_out/
pip install pyinstaller
python build_exe.py
```

#### Android App (JDK 17 + Android SDK 34 + Gradle 8.7)
```bash
# 1. Copy the template and set your Android SDK path
copy android\local.properties.example android\local.properties

# 2. Build a clean public APK to release_out/ and dist/
python android/build_apk.py
```

---

## Bilingual UI (Chinese / English)

Both Windows and Android apps include a lightweight Chinese / English UI switch (defaulting to Chinese):
- **Windows**: Open **Settings → Language / 语言** and click `中文` or `English`.
- **Android**: Open **Settings → Language / 语言** and toggle between `中文` and `English` without interrupting playback.

---

## Optional: Self-Hosted Google Drive Sync

Public release binaries and this repository contain **no personal OAuth credentials**. Offline playback and LAN Wi-Fi sync work completely out of the box. To optionally enable Google Drive (`CloudTune_Music`) backup:
1. Create your own OAuth 2.0 client credentials in Google Cloud Console (only the `drive.file` scope is used).
2. **Windows**: Copy [`desktop_oauth.local.json.example`](desktop_oauth.local.json.example) to `desktop_oauth.local.json` beside the app (ignored by `.gitignore`).
3. **Android**: Copy [`android/local.properties.example`](android/local.properties.example) to `android/local.properties`, set `CLOUDTUNE_GDRIVE_ANDROID_CLIENT_ID`, and build with `python android/build_apk.py --with-local-oauth`.

---

## License

Released under the **[MIT License](LICENSE)**.

---

## Support

If CloudTune improves your offline listening or daily drive, consider giving the repo a **Star ⭐** or optionally buying the author a coffee:

- ☕ **Ko-fi**: [https://ko-fi.com/your-handle](https://ko-fi.com/your-handle) *(replace with your Ko-fi link)*
- ⚡ **Afdian (爱发电)**: [https://afdian.com/a/your-handle](https://afdian.com/a/your-handle) *(replace with your Afdian link)*
