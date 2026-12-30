"""Build standalone zero-Python single-file Windows EXE for CloudTune (云韵音乐).

Outputs a clean public release binary to release_out/ by default (excluding personal
desktop_oauth.local.json). Pass --bundle-oauth only for private personal builds.
"""
import argparse
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
VENV_PY = ROOT / ".venv" / "Scripts" / "python.exe"
DEFAULT_OUT_DIR = ROOT / "release_out"
WORK_DIR = ROOT / "build_exe_work"
SPEC_DIR = WORK_DIR / "spec"
APK_FILE = ROOT / "dist" / "云韵音乐.apk"
OAUTH_LOCAL_FILE = ROOT / "desktop_oauth.local.json"
ICO_FILE = ROOT / "app" / "static" / "cloudtune.ico"
EXE_NAME = "CloudTune-Windows-v2.0.0-p3.3"


def main() -> int:
    parser = argparse.ArgumentParser(description="Build standalone CloudTune Windows EXE")
    parser.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR, help="Output directory (default: ./release_out)")
    parser.add_argument("--name", default=EXE_NAME, help="Output EXE base name")
    parser.add_argument("--bundle-oauth", action="store_true", help="Bundle local desktop_oauth.local.json (for private builds only)")
    args = parser.parse_args()

    py_exe = VENV_PY if VENV_PY.exists() else Path(sys.executable)
    out_dir = args.out_dir.resolve()
    out_dir.mkdir(parents=True, exist_ok=True)
    WORK_DIR.mkdir(parents=True, exist_ok=True)
    SPEC_DIR.mkdir(parents=True, exist_ok=True)

    extra_data = ["--add-data", f"{ROOT / 'app' / 'static'};app/static"]
    if APK_FILE.exists():
        extra_data += ["--add-data", f"{APK_FILE};dist"]
    else:
        print(f"[EXE] Note: {APK_FILE} not found, building EXE without embedded APK.", flush=True)

    if args.bundle_oauth and OAUTH_LOCAL_FILE.exists():
        print("[EXE] WARNING: Bundling local desktop_oauth.local.json (do not publish publicly!)", flush=True)
        extra_data += ["--add-data", f"{OAUTH_LOCAL_FILE};."]

    cmd = [
        str(py_exe),
        "-m",
        "PyInstaller",
        "--noconfirm",
        "--clean",
        "--onefile",
        "--windowed",
        "--name",
        args.name,
        "--icon",
        str(ICO_FILE),
        "--distpath",
        str(out_dir),
        "--workpath",
        str(WORK_DIR / "build"),
        "--specpath",
        str(SPEC_DIR),
        *extra_data,
        "--hidden-import",
        "uvicorn.logging",
        "--hidden-import",
        "uvicorn.loops",
        "--hidden-import",
        "uvicorn.loops.auto",
        "--hidden-import",
        "uvicorn.protocols",
        "--hidden-import",
        "uvicorn.protocols.http",
        "--hidden-import",
        "uvicorn.protocols.http.auto",
        "--hidden-import",
        "uvicorn.protocols.http.h11_impl",
        "--hidden-import",
        "uvicorn.protocols.websockets",
        "--hidden-import",
        "uvicorn.protocols.websockets.auto",
        "--hidden-import",
        "uvicorn.lifespan",
        "--hidden-import",
        "uvicorn.lifespan.on",
        "--hidden-import",
        "pystray._win32",
        "--hidden-import",
        "multipart",
        "--hidden-import",
        "python_multipart",
        "--hidden-import",
        "mutagen.flac",
        "--hidden-import",
        "mutagen.id3",
        "--hidden-import",
        "mutagen.mp4",
        "--hidden-import",
        "mutagen.mp3",
        "--hidden-import",
        "mutagen.oggvorbis",
        "--hidden-import",
        "mutagen.oggopus",
        "--exclude-module",
        "tkinter",
        "--exclude-module",
        "_tkinter",
        "--exclude-module",
        "unittest",
        "--exclude-module",
        "pydoc",
        "--exclude-module",
        "test",
        str(ROOT / "cloudtune_entry.py"),
    ]
    print("[EXE] Running PyInstaller...", flush=True)
    res = subprocess.run(cmd, cwd=str(ROOT))
    if res.returncode != 0:
        return res.returncode

    exe_path = out_dir / f"{args.name}.exe"
    if not exe_path.exists():
        print("[EXE] ERROR: output EXE not found!", flush=True)
        return 1

    # Clean up temporary build workspace so the repo root stays tidy
    shutil.rmtree(WORK_DIR, ignore_errors=True)
    size_mb = exe_path.stat().st_size / (1024 * 1024)
    print(f"\n=== SINGLE-FILE EXE BUILT: {exe_path} ({size_mb:.2f} MB) ===", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
