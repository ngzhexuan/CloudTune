# CloudTune (云韵音乐) Project Map

## Overview
- **Windows Desktop**: FastAPI + Vanilla ES Modules Web UI + Windows System Tray (`app/tray.py`, `cloudtune_entry.py`, packaged via `build_exe.py`).
- **Android Native**: Jetpack Media3 (`MusicService`) + programmatic UI (`android/src/com/cloudtune/musichub/`, packaged via `android/build_apk.py`).
- **UI Localization**: Lightweight Chinese/English switcher (default `zh`):
  - Windows: `app/static/js/i18n.js` (`localStorage["ct_lang"]`, toggle in `views_extra.js` Settings).
  - Android: `android/src/com/cloudtune/musichub/AppI18n.java` (`SharedPreferences["cloudtune_prefs"]["app_lang"]`, toggle in `HomeSheets.java` Settings).

## Key Directories & Files
- `app/` — Python backend (`config.py`, `db.py`, `server.py`, `media.py`, `lyrics.py`, `gdrive_auth.py`, `tray.py`) and frontend (`app/static/`).
- `android/` — Flat Gradle 8.7 Android project (`build.gradle`, `AndroidManifest.xml`, `build_apk.py`, `src/`, `res/`).
- `docs/screenshots/` — Static screenshot slots referenced by `README.md` and `README_EN.md`.
- `release_out/` — Gitignored local build output directory for clean public Windows EXE & Android APK binaries.
- Templates: `desktop_oauth.local.json.example`, `android/local.properties.example`, `requirements.txt`, `LICENSE`.

## Local-Only (Gitignored) Files
- `Data/`, `Library/`, `ToSort/`, `desktop_oauth.local.json`, `android/local.properties`, `android/cloudtune_release.jks`, `dist/`, `release_out/`.

## Build Commands (Clean Public Release)
- Android APK: `.venv\Scripts\python.exe android/build_apk.py` (uses `-PpublicRelease=true`, excludes personal OAuth Client ID).
- Windows EXE: `.venv\Scripts\python.exe build_exe.py` (excludes personal `desktop_oauth.local.json`, embeds clean APK for LAN QR install).
