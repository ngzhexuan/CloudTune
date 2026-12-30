import argparse
import ctypes
import json
import logging
import os
import shutil
import socket
import subprocess
import sys
import threading
import time
import traceback
import urllib.request
import webbrowser
from pathlib import Path
from typing import List, Optional

# Allow running both as `python -m app.tray` and `python app/tray.py`
ROOT = Path(__file__).resolve().parent.parent
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))


def enable_windows_high_dpi() -> None:
    """Enable Per-Monitor V2 DPI awareness on Windows for razor-sharp 2K/4K rendering."""
    if os.name != "nt":
        return
    try:
        ctypes.windll.user32.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
        return
    except Exception:
        pass
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)
        return
    except Exception:
        pass
    try:
        ctypes.windll.user32.SetProcessDPIAware()
    except Exception:
        pass


enable_windows_high_dpi()

from app import db
from app.config import (
    APP_NAME,
    APP_VERSION,
    DATA_DIR,
    DEFAULT_PORT,
    DIST_DIR,
    IS_FROZEN,
    LIBRARY_DIR,
    STATIC_DIR,
    ensure_directories,
)

# Under pythonw.exe / PyInstaller --windowed on Windows, sys.stdout/stderr are None.
ensure_directories()
LOG_FILE = DATA_DIR / "musichub.log"
if sys.stdout is None or sys.stderr is None:
    _log_fp = open(LOG_FILE, "a", encoding="utf-8", buffering=1)
    if sys.stdout is None:
        sys.stdout = _log_fp
    if sys.stderr is None:
        sys.stderr = _log_fp

logging.basicConfig(
    filename=str(LOG_FILE),
    level=logging.WARNING,
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)

from PIL import Image
import uvicorn

from app.server import (
    app as fastapi_app,
    dispatch_desktop_command,
    get_desktop_now_playing,
    register_now_playing_listener,
    register_window_action_handler,
)

DESKTOP_PROFILE_DIR = DATA_DIR / "desktop_profile"
_WINDOW_TITLE_TOKEN = "云韵音乐"

# Win32 window state constants
_SW_HIDE = 0
_SW_SHOW = 5
_SW_RESTORE = 9
_WM_CLOSE = 0x0010


def _show_error_box(title: str, text: str) -> None:
    try:
        if os.name == "nt":
            ctypes.windll.user32.MessageBoxW(0, text, title, 0x10)
    except Exception:
        pass


def _is_port_open(port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.settimeout(0.6)
        return s.connect_ex(("127.0.0.1", port)) == 0


def _get_running_version(port: int) -> str:
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(f"http://127.0.0.1:{port}/api/info", timeout=1.5) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="ignore") or "{}")
            return str(data.get("version") or "")
    except Exception:
        return ""


def _send_local_command(port: int, action: str) -> bool:
    """Ask an already-running CloudTune instance to restore its main window or shut down."""
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        req = urllib.request.Request(
            f"http://127.0.0.1:{port}/api/desktop/command",
            data=json.dumps({"action": action}).encode("utf-8"),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with opener.open(req, timeout=2.0) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="ignore") or "{}")
            return bool(data.get("handled") or data.get("ok"))
    except Exception:
        return False


def _find_chromium_browser() -> str:
    candidates = [
        r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
        r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
        r"C:\Program Files\Google\Chrome\Application\chrome.exe",
        r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe",
        os.path.expandvars(r"%LOCALAPPDATA%\Google\Chrome\Application\chrome.exe"),
    ]
    for c in candidates:
        if c and Path(c).exists():
            return c
    return shutil.which("msedge") or shutil.which("chrome") or ""


class DesktopWindowManager:
    """Manages the dedicated Chromium App window: HiDPI launch, restore/show, hide-to-tray, and clean close."""

    def __init__(self, port: int) -> None:
        self.port = port
        self._lock = threading.Lock()
        self._known_hwnd: int = 0
        self._proc: Optional[subprocess.Popen] = None
        self._stop_watch = threading.Event()

    def _find_app_windows(self) -> List[int]:
        if os.name != "nt":
            return []
        user32 = ctypes.windll.user32
        found: List[int] = []

        @ctypes.WINFUNCTYPE(ctypes.c_bool, ctypes.c_void_p, ctypes.c_void_p)
        def _enum_cb(hwnd, _lparam):
            try:
                if not hwnd:
                    return True
                length = user32.GetWindowTextLengthW(hwnd)
                if length <= 0:
                    return True
                buf = ctypes.create_unicode_buffer(length + 1)
                user32.GetWindowTextW(hwnd, buf, length + 1)
                title = buf.value or ""
                if _WINDOW_TITLE_TOKEN not in title:
                    return True
                cls_buf = ctypes.create_unicode_buffer(128)
                user32.GetClassNameW(hwnd, cls_buf, 128)
                cls_name = cls_buf.value or ""
                if "Chrome_WidgetWin" in cls_name:
                    found.append(int(hwnd))
            except Exception:
                pass
            return True

        try:
            user32.EnumWindows(_enum_cb, 0)
        except Exception:
            pass
        return found

    def _get_live_hwnd(self) -> int:
        if os.name != "nt":
            return 0
        user32 = ctypes.windll.user32
        if self._known_hwnd and user32.IsWindow(self._known_hwnd):
            return self._known_hwnd
        wins = self._find_app_windows()
        if wins:
            self._known_hwnd = wins[0]
            return self._known_hwnd
        return 0

    def show_or_launch(self, browser_fallback: bool = False) -> bool:
        with self._lock:
            url = f"http://127.0.0.1:{self.port}"
            if browser_fallback:
                webbrowser.open(url)
                return True

            hwnd = self._get_live_hwnd()
            if hwnd and os.name == "nt":
                try:
                    user32 = ctypes.windll.user32
                    user32.ShowWindow(hwnd, _SW_SHOW)
                    user32.ShowWindow(hwnd, _SW_RESTORE)
                    user32.SetForegroundWindow(hwnd)
                    return True
                except Exception:
                    pass

            browser = _find_chromium_browser()
            if browser:
                try:
                    DESKTOP_PROFILE_DIR.mkdir(parents=True, exist_ok=True)
                    self._proc = subprocess.Popen(
                        [
                            browser,
                            f"--app={url}",
                            f"--user-data-dir={DESKTOP_PROFILE_DIR}",
                            "--window-size=1380,860",
                            "--no-first-run",
                            "--no-default-browser-check",
                            "--high-dpi-support=1",
                        ],
                        stdout=subprocess.DEVNULL,
                        stderr=subprocess.DEVNULL,
                    )
                    return True
                except Exception:
                    pass

            webbrowser.open(url)
            return True

    def hide_to_tray(self) -> bool:
        if os.name != "nt":
            return False
        with self._lock:
            hwnd = self._get_live_hwnd()
            if hwnd:
                try:
                    ctypes.windll.user32.ShowWindow(hwnd, _SW_HIDE)
                    return True
                except Exception:
                    return False
            return False

    def close_app_windows(self) -> None:
        if os.name != "nt":
            return
        with self._lock:
            user32 = ctypes.windll.user32
            targets = set(self._find_app_windows())
            if self._known_hwnd and user32.IsWindow(self._known_hwnd):
                targets.add(self._known_hwnd)
            for hwnd in targets:
                try:
                    user32.PostMessageW(hwnd, _WM_CLOSE, 0, 0)
                except Exception:
                    pass
            self._known_hwnd = 0

    def start_minimize_watcher(self) -> None:
        """Auto-hide main window into system tray when minimized so music keeps playing cleanly in background."""
        if os.name != "nt":
            return

        def _watch():
            user32 = ctypes.windll.user32
            while not self._stop_watch.is_set():
                try:
                    if db.get_setting("minimize_to_tray", True):
                        hwnd = self._get_live_hwnd()
                        if hwnd and user32.IsWindowVisible(hwnd) and user32.IsIconic(hwnd):
                            user32.ShowWindow(hwnd, _SW_HIDE)
                except Exception:
                    pass
                self._stop_watch.wait(0.45)

        threading.Thread(target=_watch, daemon=True).start()

    def stop_watcher(self) -> None:
        self._stop_watch.set()


def open_app_window(port: int = DEFAULT_PORT, browser_fallback: bool = False) -> None:
    DesktopWindowManager(port).show_or_launch(browser_fallback=browser_fallback)


def open_folder(path: Path) -> None:
    path.mkdir(parents=True, exist_ok=True)
    if os.name == "nt":
        os.startfile(str(path))  # type: ignore[attr-defined]


def create_desktop_shortcut() -> bool:
    """Create a red-vinyl Desktop shortcut pointing to the running EXE (or VBS launcher)."""
    if os.name != "nt":
        return False
    try:
        target = Path(sys.executable).resolve() if IS_FROZEN else (ROOT / "启动云韵音乐_无黑框.vbs")
        if not target.exists():
            return False
        work_dir = target.parent
        ico = STATIC_DIR / "cloudtune.ico"
        icon_loc = str(target) if IS_FROZEN else (str(ico) if ico.exists() else str(target))
        ps = (
            "$ws = New-Object -ComObject WScript.Shell; "
            "$desk = [Environment]::GetFolderPath('Desktop'); "
            "$lnk = $ws.CreateShortcut((Join-Path $desk '云韵音乐.lnk')); "
            f"$lnk.TargetPath = '{str(target).replace(chr(39), chr(39)*2)}'; "
            f"$lnk.WorkingDirectory = '{str(work_dir).replace(chr(39), chr(39)*2)}'; "
            f"$lnk.IconLocation = '{icon_loc.replace(chr(39), chr(39)*2)}'; "
            "$lnk.Description = '云韵音乐 CloudTune Studio'; "
            "$lnk.Save()"
        )
        subprocess.run(
            ["powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-Command", ps],
            capture_output=True,
            timeout=10,
            creationflags=subprocess.CREATE_NO_WINDOW,
        )
        return True
    except Exception:
        return False


def _load_tray_icon_image() -> Image.Image:
    ico_path = STATIC_DIR / "cloudtune.ico"
    png_path = STATIC_DIR / "icon-192.png"
    for p in (png_path, ico_path):
        if p.exists():
            try:
                img = Image.open(p).convert("RGBA")
                return img.resize((64, 64), Image.Resampling.LANCZOS)
            except Exception:
                continue
    return Image.new("RGBA", (64, 64), (236, 65, 65, 255))


def main() -> int:
    parser = argparse.ArgumentParser(description=f"{APP_NAME} 桌面托盘启动器")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    parser.add_argument("--no-open", action="store_true", help="启动后台服务但不自动弹窗")
    parser.add_argument("--server-only", action="store_true", help="仅运行 HTTP 服务（不启托盘图标）")
    args = parser.parse_args()

    ensure_directories()

    if _is_port_open(args.port):
        running_ver = _get_running_version(args.port)
        if running_ver and running_ver != APP_VERSION:
            # A stale older background instance is holding the port -> ask it to exit gracefully
            _send_local_command(args.port, "shutdown")
            for _ in range(25):
                if not _is_port_open(args.port):
                    break
                time.sleep(0.15)
        if _is_port_open(args.port):
            if not args.no_open:
                if not _send_local_command(args.port, "show_window"):
                    open_app_window(args.port)
            return 0

    win_mgr = DesktopWindowManager(args.port)
    tray_ref = [None]

    config = uvicorn.Config(
        fastapi_app,
        host="0.0.0.0",
        port=args.port,
        log_level="warning",
        log_config=None,
        use_colors=False,
        access_log=False,
    )
    server = uvicorn.Server(config)

    def _handle_window_action(action: str) -> bool:
        if action == "show_window":
            return win_mgr.show_or_launch(browser_fallback=False)
        if action == "hide_window":
            return win_mgr.hide_to_tray()
        if action == "shutdown":
            win_mgr.stop_watcher()
            win_mgr.close_app_windows()
            server.should_exit = True
            if tray_ref[0] is not None:
                try:
                    tray_ref[0].stop()
                except Exception:
                    pass
            return True
        return False

    register_window_action_handler(_handle_window_action)

    if args.server_only:
        server.run()
        return 0

    srv_err = []

    def _run_srv():
        try:
            server.run()
        except Exception as exc:
            srv_err.append(exc)
            logging.exception("Server thread crashed")

    srv_thread = threading.Thread(target=_run_srv, daemon=True)
    srv_thread.start()

    # Wait briefly until HTTP server is accepting connections
    started = False
    for _ in range(50):
        if _is_port_open(args.port):
            started = True
            break
        if srv_err:
            break
        time.sleep(0.15)

    if not started:
        err_msg = str(srv_err[0]) if srv_err else f"端口 {args.port} 启动超时，请查看日志 {LOG_FILE}"
        _show_error_box(f"{APP_NAME} 启动失败", err_msg)
        return 1

    win_mgr.start_minimize_watcher()
    if not args.no_open:
        win_mgr.show_or_launch(browser_fallback=False)

    # Start Windows system tray icon with full playback controls
    try:
        import pystray

        image = _load_tray_icon_image()

        def _status_text(_item) -> str:
            np = get_desktop_now_playing()
            title = (np.get("title") or "").strip()
            artist = (np.get("artist") or "").strip()
            if not title:
                return f"{APP_NAME} · 等待播放"
            mark = "⏸" if np.get("paused", True) else "▶"
            label = f"{mark} {title}" + (f" - {artist}" if artist else "")
            return label[:42] + ("…" if len(label) > 42 else "")

        def _play_pause_label(_item) -> str:
            np = get_desktop_now_playing()
            if np.get("title") and not np.get("paused", True):
                return "⏸ 暂停播放"
            return "▶ 播放 / 继续"

        def on_toggle_play(icon, item):
            delivered = dispatch_desktop_command("toggle_play")
            if delivered == 0:
                win_mgr.show_or_launch(browser_fallback=False)

        def on_prev(icon, item):
            dispatch_desktop_command("prev")

        def on_next(icon, item):
            dispatch_desktop_command("next")

        def on_open_app(icon, item):
            win_mgr.show_or_launch(browser_fallback=False)

        def on_hide_to_tray(icon, item):
            win_mgr.hide_to_tray()

        def on_open_browser(icon, item):
            win_mgr.show_or_launch(browser_fallback=True)

        def on_open_library(icon, item):
            open_folder(LIBRARY_DIR)

        def on_open_dist(icon, item):
            open_folder(DIST_DIR)

        def on_create_shortcut(icon, item):
            create_desktop_shortcut()

        def on_quit(icon, item):
            win_mgr.stop_watcher()
            win_mgr.close_app_windows()
            server.should_exit = True
            icon.stop()

        menu = pystray.Menu(
            pystray.MenuItem(_status_text, lambda i, it: None, enabled=False),
            pystray.Menu.SEPARATOR,
            pystray.MenuItem(_play_pause_label, on_toggle_play),
            pystray.MenuItem("⏮ 上一首", on_prev),
            pystray.MenuItem("⏭ 下一首", on_next),
            pystray.Menu.SEPARATOR,
            pystray.MenuItem("🎵 显示主窗口", on_open_app, default=True),
            pystray.MenuItem("📥 隐藏到托盘（后台播歌）", on_hide_to_tray),
            pystray.MenuItem("🌐 在默认浏览器中打开", on_open_browser),
            pystray.Menu.SEPARATOR,
            pystray.MenuItem("💿 打开音乐曲库文件夹", on_open_library),
            pystray.MenuItem("📱 打开安卓 APK 目录", on_open_dist),
            pystray.MenuItem("📌 创建桌面快捷方式", on_create_shortcut),
            pystray.Menu.SEPARATOR,
            pystray.MenuItem("❌ 退出云韵音乐", on_quit),
        )
        tray = pystray.Icon(
            "CloudTuneMusicHub",
            image,
            f"{APP_NAME} (运行中 · 端口 {args.port})",
            menu,
        )
        tray_ref[0] = tray

        def _on_now_playing(snap):
            try:
                title = (snap.get("title") or "").strip()
                artist = (snap.get("artist") or "").strip()
                if title:
                    state = "播放中" if not snap.get("paused", True) else "已暂停"
                    tip = f"{APP_NAME} · {state}：{title}" + (f" - {artist}" if artist else "")
                    tray.title = tip[:120]
                else:
                    tray.title = f"{APP_NAME} (运行中 · 端口 {args.port})"
                tray.update_menu()
            except Exception:
                pass

        register_now_playing_listener(_on_now_playing)
        tray.run()
    except Exception:
        logging.exception("Tray icon failed")
        try:
            while srv_thread.is_alive():
                time.sleep(0.5)
        except KeyboardInterrupt:
            server.should_exit = True
    finally:
        win_mgr.stop_watcher()

    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except SystemExit:
        raise
    except Exception:
        tb = traceback.format_exc()
        try:
            with open(LOG_FILE, "a", encoding="utf-8") as f:
                f.write(tb + "\n")
        except Exception:
            pass
        _show_error_box(f"{APP_NAME} 异常退出", tb[-600:])
        raise SystemExit(1)
