"""Standalone Windows single-file EXE entry point for CloudTune Studio (云韵音乐)."""
import ctypes
import multiprocessing
import os
import sys
from pathlib import Path


def _enable_high_dpi() -> None:
    if os.name != "nt":
        return
    try:
        # Per-Monitor V2 DPI Awareness (-4) for sharp text/icons on 2K/4K displays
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


if __name__ == "__main__":
    multiprocessing.freeze_support()
    _enable_high_dpi()
    root = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
    if str(root) not in sys.path:
        sys.path.insert(0, str(root))
    from app.tray import main
    raise SystemExit(main())
