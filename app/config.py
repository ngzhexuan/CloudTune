from pathlib import Path
import os
import shutil
import sys

IS_FROZEN = bool(getattr(sys, "frozen", False))
BUNDLE_DIR = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent.parent))

if IS_FROZEN:
    # Single-file EXE mode: writable Library/ and Data/ live right beside 云韵音乐.exe
    BASE_DIR = Path(sys.executable).resolve().parent
    APP_DIR = BUNDLE_DIR / "app"
    STATIC_DIR = BUNDLE_DIR / "app" / "static"
    BUNDLED_APK_PATH = BUNDLE_DIR / "dist" / "云韵音乐.apk"
    BUNDLED_OAUTH_PATH = BUNDLE_DIR / "desktop_oauth.local.json"
else:
    APP_DIR = Path(__file__).resolve().parent
    BASE_DIR = APP_DIR.parent
    STATIC_DIR = APP_DIR / "static"
    BUNDLED_APK_PATH = BASE_DIR / "dist" / "云韵音乐.apk"
    BUNDLED_OAUTH_PATH = BASE_DIR / "desktop_oauth.local.json"

LIBRARY_DIR = BASE_DIR / "Library"
COVERS_DIR = LIBRARY_DIR / "covers"
LYRICS_DIR = LIBRARY_DIR / "lyrics"
DATA_DIR = BASE_DIR / "Data"
DIST_DIR = BASE_DIR / "dist"
APK_PATH = DIST_DIR / "云韵音乐.apk"
DB_PATH = DATA_DIR / "musichub.db"

AUDIO_EXTS = {".mp3", ".m4a", ".flac", ".wav", ".ogg", ".opus", ".aac", ".wma"}

DEFAULT_PORT = int(os.environ.get("MUSICHUB_PORT", "8765"))
DISCOVERY_UDP_PORT = 18765
APP_NAME = "云韵音乐"
APP_VERSION = "2.0.0-p3.3"


def ensure_directories() -> None:
    for d in (LIBRARY_DIR, COVERS_DIR, LYRICS_DIR, DATA_DIR, DIST_DIR):
        d.mkdir(parents=True, exist_ok=True)
    # In standalone EXE mode, automatically materialize embedded Android APK into dist/ for QR sync!
    if IS_FROZEN and BUNDLED_APK_PATH.exists():
        try:
            need_copy = (
                not APK_PATH.exists()
                or APK_PATH.stat().st_size != BUNDLED_APK_PATH.stat().st_size
            )
            if need_copy:
                shutil.copy2(BUNDLED_APK_PATH, APK_PATH)
        except Exception:
            pass
