import asyncio
import base64
import collections
import io
import json
import os
import queue
import socket
import subprocess
import sys
import threading
import time
import uuid
from datetime import datetime
from pathlib import Path
from typing import Any, Callable, Deque, Dict, List, Optional
from urllib.parse import quote

import qrcode
from fastapi import BackgroundTasks, FastAPI, File, HTTPException, Query, Request, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, HTMLResponse, PlainTextResponse, RedirectResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from . import db, gdrive_auth, lyrics, media
from .config import (
    APK_PATH,
    APP_NAME,
    APP_VERSION,
    AUDIO_EXTS,
    COVERS_DIR,
    DATA_DIR,
    DEFAULT_PORT,
    DISCOVERY_UDP_PORT,
    LIBRARY_DIR,
    LYRICS_DIR,
    STATIC_DIR,
    ensure_directories,
)

ensure_directories()
db.init_db()

app = FastAPI(title=APP_NAME, version="2.0.0")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


# ----------------- Desktop Control Bus & LAN Transfer Monitor -----------------

_SSE_LOCK = threading.Lock()
_SSE_SUBSCRIBERS: List["queue.Queue[Dict[str, Any]]"] = []

_NOW_PLAYING_LOCK = threading.Lock()
_DESKTOP_NOW_PLAYING: Dict[str, Any] = {
    "track_id": None,
    "title": "",
    "artist": "",
    "album": "",
    "quality_badge": "",
    "paused": True,
    "play_mode": "loop",
    "volume": 0.88,
    "updated_at": 0.0,
}
_NOW_PLAYING_LISTENERS: List[Callable[[Dict[str, Any]], None]] = []
_WINDOW_ACTION_HANDLER: Optional[Callable[[str], bool]] = None


def register_window_action_handler(cb: Callable[[str], bool]) -> None:
    global _WINDOW_ACTION_HANDLER
    _WINDOW_ACTION_HANDLER = cb

_TRANSFER_LOCK = threading.Lock()
_UDP_STATUS: Dict[str, Any] = {
    "running": False,
    "port": DISCOVERY_UDP_PORT,
    "discover_hits": 0,
    "last_discover_ip": "",
    "last_discover_at": "",
}
_LAN_CLIENTS: Dict[str, Dict[str, Any]] = {}
_ACTIVE_TRANSFERS: Dict[str, Dict[str, Any]] = {}
_RECENT_TRANSFERS: Deque[Dict[str, Any]] = collections.deque(maxlen=30)


def register_now_playing_listener(cb: Callable[[Dict[str, Any]], None]) -> None:
    with _NOW_PLAYING_LOCK:
        if cb not in _NOW_PLAYING_LISTENERS:
            _NOW_PLAYING_LISTENERS.append(cb)


def get_desktop_now_playing() -> Dict[str, Any]:
    with _NOW_PLAYING_LOCK:
        snap = dict(_DESKTOP_NOW_PLAYING)
    with _SSE_LOCK:
        snap["connected_clients"] = len(_SSE_SUBSCRIBERS)
    return snap


def dispatch_desktop_command(action: str, payload: Optional[Dict[str, Any]] = None) -> int:
    """Broadcast a playback/window command from Windows Tray or API to active desktop player clients."""
    event = {
        "type": "command",
        "action": action,
        "payload": payload or {},
        "ts": time.time(),
    }
    delivered = 0
    with _SSE_LOCK:
        for q in list(_SSE_SUBSCRIBERS):
            try:
                q.put_nowait(event)
                delivered += 1
            except queue.Full:
                pass
    return delivered


def _broadcast_transfer_update(event_type: str = "sync_update") -> None:
    event = {"type": event_type, "ts": time.time()}
    with _SSE_LOCK:
        for q in list(_SSE_SUBSCRIBERS):
            try:
                q.put_nowait(event)
            except queue.Full:
                pass


gdrive_auth.register_gdrive_event_hook(lambda kind: _broadcast_transfer_update(kind))


def _touch_lan_client(request: Optional[Request], action_label: str = "") -> str:
    ip = (request.client.host if request and request.client else "") or "127.0.0.1"
    ua = (request.headers.get("user-agent") if request else "") or ""
    if ip in ("127.0.0.1", "::1", "localhost"):
        return ip
    device_label = "Android 手机" if "android" in ua.lower() or "okhttp" in ua.lower() or "dalvik" in ua.lower() else "局域网设备"
    with _TRANSFER_LOCK:
        entry = _LAN_CLIENTS.get(ip) or {
            "ip": ip,
            "device": device_label,
            "requests": 0,
            "last_action": "",
            "last_seen_ts": 0.0,
            "last_seen": "",
        }
        entry["device"] = device_label
        entry["requests"] = int(entry.get("requests", 0)) + 1
        if action_label:
            entry["last_action"] = action_label
        entry["last_seen_ts"] = time.time()
        entry["last_seen"] = datetime.now().strftime("%H:%M:%S")
        _LAN_CLIENTS[ip] = entry
    return ip


def _begin_transfer(
    direction: str,
    file_name: str,
    client_ip: str,
    total_bytes: int = 0,
    detail: str = "",
) -> str:
    tid = uuid.uuid4().hex[:10]
    now_ts = time.time()
    item = {
        "id": tid,
        "direction": direction,  # upload | download | sync
        "file_name": file_name,
        "client_ip": client_ip,
        "loaded_bytes": 0,
        "total_bytes": int(total_bytes or 0),
        "percent": 0,
        "status": "running",
        "detail": detail,
        "started_at": now_ts,
        "updated_at": now_ts,
        "time_str": datetime.now().strftime("%H:%M:%S"),
    }
    with _TRANSFER_LOCK:
        _ACTIVE_TRANSFERS[tid] = item
    _broadcast_transfer_update()
    return tid


def _update_transfer(tid: str, loaded_bytes: int, total_bytes: Optional[int] = None, detail: Optional[str] = None) -> None:
    with _TRANSFER_LOCK:
        item = _ACTIVE_TRANSFERS.get(tid)
        if not item:
            return
        item["loaded_bytes"] = int(loaded_bytes)
        if total_bytes is not None and total_bytes > 0:
            item["total_bytes"] = int(total_bytes)
        tb = item["total_bytes"]
        if tb > 0:
            item["percent"] = min(99, int(round(item["loaded_bytes"] * 100.0 / tb)))
        if detail is not None:
            item["detail"] = detail
        item["updated_at"] = time.time()


def _finish_transfer(tid: str, status: str = "done", detail: str = "") -> None:
    with _TRANSFER_LOCK:
        item = _ACTIVE_TRANSFERS.pop(tid, None)
        if not item:
            return
        item["status"] = status
        if status == "done":
            item["percent"] = 100
            if item["total_bytes"] > 0:
                item["loaded_bytes"] = item["total_bytes"]
        if detail:
            item["detail"] = detail
        item["updated_at"] = time.time()
        item["duration_ms"] = int((item["updated_at"] - item["started_at"]) * 1000)
        item["time_str"] = datetime.now().strftime("%H:%M:%S")
        _RECENT_TRANSFERS.appendleft(item)
    _broadcast_transfer_update()


def _start_udp_discovery(http_port: int = DEFAULT_PORT) -> None:
    """Reply to Android APK LAN auto-discovery broadcasts on UDP port 18765."""
    def _loop():
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            sock.bind(("0.0.0.0", DISCOVERY_UDP_PORT))
            _UDP_STATUS["running"] = True
            while True:
                data, addr = sock.recvfrom(1024)
                if b"CLOUDTUNE_DISCOVER" in data:
                    payload = json.dumps(
                        {
                            "app": APP_NAME,
                            "host": socket.gethostname(),
                            "port": http_port,
                        },
                        ensure_ascii=False,
                    ).encode("utf-8")
                    sock.sendto(payload, addr)
                    with _TRANSFER_LOCK:
                        _UDP_STATUS["discover_hits"] = int(_UDP_STATUS.get("discover_hits", 0)) + 1
                        _UDP_STATUS["last_discover_ip"] = addr[0]
                        _UDP_STATUS["last_discover_at"] = datetime.now().strftime("%H:%M:%S")
        except Exception:
            _UDP_STATUS["running"] = False

    threading.Thread(target=_loop, daemon=True).start()


def _get_local_ips() -> Dict[str, Any]:
    primary = "127.0.0.1"
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        primary = s.getsockname()[0]
        s.close()
    except Exception:
        pass

    lan_ips: List[str] = []
    tailscale_ips: List[str] = []
    try:
        host_ips = socket.gethostbyname_ex(socket.gethostname())[2]
        for ip in host_ips:
            if ip.startswith("127.") or ip.startswith("169.254."):
                continue
            if ip.startswith("100."):
                if ip not in tailscale_ips:
                    tailscale_ips.append(ip)
            else:
                if ip not in lan_ips:
                    lan_ips.append(ip)
    except Exception:
        pass

    if primary != "127.0.0.1":
        if primary.startswith("100."):
            if primary not in tailscale_ips:
                tailscale_ips.insert(0, primary)
        else:
            if primary in lan_ips:
                lan_ips.remove(primary)
            lan_ips.insert(0, primary)

    preferred = lan_ips[0] if lan_ips else (tailscale_ips[0] if tailscale_ips else "127.0.0.1")
    return {"primary_lan": preferred, "lan_ips": lan_ips, "tailscale_ips": tailscale_ips}


def _make_qr_data_url(text: str) -> str:
    qr = qrcode.QRCode(version=1, box_size=8, border=2)
    qr.add_data(text)
    qr.make(fit=True)
    img = qr.make_image(fill_color="#111111", back_color="#ffffff")
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return f"data:image/png;base64,{base64.b64encode(buf.getvalue()).decode('ascii')}"


def _is_local_request(request: Request) -> bool:
    host = request.client.host if request.client else ""
    return host in ("127.0.0.1", "::1", "localhost")


# ----------------- Schemas -----------------


class TrackUpdateReq(BaseModel):
    title: Optional[str] = None
    artist: Optional[str] = None
    album: Optional[str] = None
    album_artist: Optional[str] = None
    year: Optional[str] = None
    genre: Optional[str] = None
    disc_number: Optional[int] = None
    track_number: Optional[int] = None
    album_version: Optional[str] = None
    lyrics_lrc: Optional[str] = None
    lyrics_offset: Optional[float] = None
    liked: Optional[bool] = None
    playlist_ids: Optional[List[int]] = None


class BatchTrackIdsReq(BaseModel):
    track_ids: List[int]
    liked: Optional[bool] = None
    folder_name: str = ""


class AlbumCoverUrlReq(BaseModel):
    album: str
    url: str


class CloudDownloadReq(BaseModel):
    files: List[Dict[str, Any]]


class CloudFolderUploadReq(BaseModel):
    path: str
    cloud_folder_name: str = ""


class CustomCategoriesReq(BaseModel):
    hidden_builtins: Optional[List[str]] = None
    custom_items: Optional[List[Dict[str, Any]]] = None


class PlaylistCreateReq(BaseModel):
    name: str
    description: str = ""
    icon: str = "🎵"


class PlaylistAddTrackReq(BaseModel):
    track_id: int


class FolderAddReq(BaseModel):
    path: str


class FolderImportReq(BaseModel):
    path: str
    mode: str = "reference"  # reference (zero-copy default) | copy
    dest_mode: str = "library"  # library | gdrive (used when mode == 'copy')
    playlist_name: str = ""
    replace_lower: bool = True
    replace_strategy: str = "archive"  # archive | keep_hide


class ScanLibraryReq(BaseModel):
    auto_match: bool = True
    prune_missing: bool = True


class CoverUrlReq(BaseModel):
    url: str


class SystemSettingsReq(BaseModel):
    audiophile_passthrough: Optional[bool] = None
    minimize_to_tray: Optional[bool] = None
    auto_scan_on_start: Optional[bool] = None


class DesktopNowPlayingReq(BaseModel):
    track_id: Optional[int] = None
    title: str = ""
    artist: str = ""
    album: str = ""
    quality_badge: str = ""
    paused: bool = True
    play_mode: str = "loop"
    volume: float = 0.88


class DesktopCommandReq(BaseModel):
    action: str
    payload: Optional[Dict[str, Any]] = None


class DesktopPlayerStateReq(BaseModel):
    play_mode: Optional[str] = None
    volume: Optional[float] = None
    muted: Optional[bool] = None
    current_track_id: Optional[int] = None
    current_time: Optional[float] = None
    queue_ids: Optional[List[int]] = None
    active_view: Optional[str] = None
    cover_style: Optional[str] = None
    lyric_font: Optional[str] = None
    show_bilingual: Optional[bool] = None
    eq_enabled: Optional[bool] = None
    eq_preset: Optional[str] = None
    eq_bands: Optional[List[float]] = None
    eq_preamp: Optional[float] = None
    eq_balance: Optional[float] = None
    eq_limiter: Optional[bool] = None
    audio_sink_id: Optional[str] = None
    show_quality_badge: Optional[bool] = None
    ui_style: Optional[str] = None
    theme_preset: Optional[str] = None
    theme_auto_cover: Optional[bool] = None
    bg_mode: Optional[str] = None
    bg_dim: Optional[float] = None
    bg_blur: Optional[int] = None


class GDriveOAuthConfigReq(BaseModel):
    client_id: Optional[str] = None
    client_secret: Optional[str] = None
    raw_json: Optional[str] = None
    refresh_token: Optional[str] = None
    access_token: Optional[str] = None
    account_email: Optional[str] = None
    account_name: Optional[str] = None
    root_folder_id: Optional[str] = None
    root_folder_name: Optional[str] = None


# ----------------- Info, APK & Sync APIs -----------------


@app.on_event("startup")
def _on_startup():
    _start_udp_discovery(DEFAULT_PORT)

    def _bg_startup_scan():
        try:
            if db.get_setting("auto_scan_on_start", True):
                # High-speed zero-I/O incremental scan on startup
                media.scan_library_folders(auto_match=True, prune_missing=True)
            else:
                media.backfill_missing_audio_specs()
        except Exception:
            pass

    threading.Thread(target=_bg_startup_scan, daemon=True).start()


@app.get("/api/info")
def api_info(request: Request):
    ips = _get_local_ips()
    port = request.url.port or DEFAULT_PORT
    scheme = request.url.scheme or "http"
    lan_url = f"{scheme}://{ips['primary_lan']}:{port}"
    tailscale_url = (
        f"{scheme}://{ips['tailscale_ips'][0]}:{port}" if ips["tailscale_ips"] else ""
    )
    apk_ready = APK_PATH.exists()
    apk_url = f"{lan_url}/api/apk/download" if apk_ready else ""
    return {
        "app_name": APP_NAME,
        "version": APP_VERSION,
        "hostname": socket.gethostname(),
        "port": port,
        "primary_lan_ip": ips["primary_lan"],
        "lan_ips": ips["lan_ips"],
        "tailscale_ips": ips["tailscale_ips"],
        "lan_url": lan_url,
        "lan_qr": _make_qr_data_url(lan_url),
        "tailscale_url": tailscale_url,
        "tailscale_qr": _make_qr_data_url(tailscale_url) if tailscale_url else "",
        "apk_ready": apk_ready,
        "apk_size": APK_PATH.stat().st_size if apk_ready else 0,
        "apk_download_url": apk_url,
        "apk_qr": _make_qr_data_url(apk_url) if apk_ready else "",
        "library_dir": str(LIBRARY_DIR),
        "gdrive_dir": str(media.detect_gdrive_music_dirs()[0]) if media.detect_gdrive_music_dirs() else "",
        "extra_music_dirs": media.get_extra_music_dirs(),
        "audiophile_passthrough": media.get_audiophile_passthrough(),
        "minimize_to_tray": bool(db.get_setting("minimize_to_tray", True)),
        "auto_scan_on_start": bool(db.get_setting("auto_scan_on_start", True)),
        "gdrive_oauth": gdrive_auth.get_public_status(),
        "scan_status": media.get_scan_status(),
        "stats": db.get_stats(),
        "is_local_client": _is_local_request(request),
    }


@app.get("/api/system/settings")
def api_get_system_settings():
    return {
        "audiophile_passthrough": media.get_audiophile_passthrough(),
        "minimize_to_tray": bool(db.get_setting("minimize_to_tray", True)),
        "auto_scan_on_start": bool(db.get_setting("auto_scan_on_start", True)),
    }


@app.patch("/api/system/settings")
def api_update_system_settings(req: SystemSettingsReq):
    if req.audiophile_passthrough is not None:
        media.set_audiophile_passthrough(req.audiophile_passthrough)
    if req.minimize_to_tray is not None:
        db.set_setting("minimize_to_tray", bool(req.minimize_to_tray))
    if req.auto_scan_on_start is not None:
        db.set_setting("auto_scan_on_start", bool(req.auto_scan_on_start))
    return {
        "audiophile_passthrough": media.get_audiophile_passthrough(),
        "minimize_to_tray": bool(db.get_setting("minimize_to_tray", True)),
        "auto_scan_on_start": bool(db.get_setting("auto_scan_on_start", True)),
    }


# ----------------- Desktop Remote Control, Persistent State & Sync Monitor -----------------


@app.get("/api/desktop/events")
async def api_desktop_events(request: Request):
    """SSE stream pushing Windows Tray commands and live LAN transfer updates to desktop UI."""
    q: "queue.Queue[Dict[str, Any]]" = queue.Queue(maxsize=64)
    with _SSE_LOCK:
        _SSE_SUBSCRIBERS.append(q)

    async def _gen():
        try:
            yield f"data: {json.dumps({'type': 'hello', 'ts': time.time()})}\n\n"
            while True:
                if await request.is_disconnected():
                    break
                try:
                    ev = q.get_nowait()
                    yield f"data: {json.dumps(ev, ensure_ascii=False)}\n\n"
                except queue.Empty:
                    await asyncio.sleep(0.18)
        finally:
            with _SSE_LOCK:
                if q in _SSE_SUBSCRIBERS:
                    _SSE_SUBSCRIBERS.remove(q)

    return StreamingResponse(
        _gen(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )


@app.post("/api/desktop/command")
def api_desktop_command(req: DesktopCommandReq, request: Request):
    if not _is_local_request(request):
        raise HTTPException(status_code=403, detail="仅限本机桌面端控制")
    if req.action in ("show_window", "hide_window", "shutdown") and _WINDOW_ACTION_HANDLER is not None:
        handled = bool(_WINDOW_ACTION_HANDLER(req.action))
        return {"ok": True, "action": req.action, "handled": handled}
    delivered = dispatch_desktop_command(req.action, req.payload)
    return {"ok": True, "action": req.action, "delivered": delivered}


@app.post("/api/desktop/now-playing")
def api_desktop_now_playing(req: DesktopNowPlayingReq, request: Request):
    if not _is_local_request(request):
        raise HTTPException(status_code=403, detail="仅限本机桌面端更新")
    with _NOW_PLAYING_LOCK:
        _DESKTOP_NOW_PLAYING.update(
            {
                "track_id": req.track_id,
                "title": req.title,
                "artist": req.artist,
                "album": req.album,
                "quality_badge": req.quality_badge,
                "paused": bool(req.paused),
                "play_mode": req.play_mode,
                "volume": float(req.volume),
                "updated_at": time.time(),
            }
        )
        snap = dict(_DESKTOP_NOW_PLAYING)
        listeners = list(_NOW_PLAYING_LISTENERS)
    for cb in listeners:
        try:
            cb(snap)
        except Exception:
            pass
    return {"ok": True}


@app.get("/api/desktop/state")
def api_get_desktop_state():
    st = db.get_setting("desktop_player_state", {}) or {}
    if isinstance(st, dict):
        st["has_custom_bg"] = (DATA_DIR / "custom_bg.jpg").exists()
    return st


@app.post("/api/desktop/custom-bg")
async def api_upload_custom_bg(file: UploadFile = File(...)):
    raw = await file.read()
    if not raw or len(raw) > 25 * 1024 * 1024:
        raise HTTPException(status_code=400, detail="图片无效或体积超过 25MB")
    try:
        from PIL import Image
        im = Image.open(io.BytesIO(raw)).convert("RGB")
        im.thumbnail((1920, 1920), Image.Resampling.LANCZOS)
        dest = DATA_DIR / "custom_bg.jpg"
        im.save(dest, format="JPEG", quality=86, optimize=True)
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"无法读取该图片: {e}")
    return {"ok": True, "url": f"/api/desktop/custom-bg?t={int(time.time())}"}


@app.get("/api/desktop/custom-bg")
def api_get_custom_bg():
    fp = DATA_DIR / "custom_bg.jpg"
    if not fp.exists():
        raise HTTPException(status_code=404, detail="尚未设置自定义背景")
    return FileResponse(path=str(fp), media_type="image/jpeg", headers={"Cache-Control": "no-cache"})


@app.delete("/api/desktop/custom-bg")
def api_delete_custom_bg():
    (DATA_DIR / "custom_bg.jpg").unlink(missing_ok=True)
    return {"ok": True}


@app.post("/api/desktop/state")
def api_save_desktop_state(req: DesktopPlayerStateReq):
    cur = db.get_setting("desktop_player_state", {})
    if not isinstance(cur, dict):
        cur = {}
    data = req.model_dump(exclude_none=True)
    if "queue_ids" in data and isinstance(data["queue_ids"], list):
        data["queue_ids"] = [int(x) for x in data["queue_ids"][:2000]]
    cur.update(data)
    cur["saved_at"] = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    db.set_setting("desktop_player_state", cur)
    return {"ok": True}


@app.get("/api/library/scan/status")
def api_scan_status():
    return media.get_scan_status()


@app.get("/api/sync/status")
def api_sync_status(request: Request):
    ips = _get_local_ips()
    port = request.url.port or DEFAULT_PORT
    scheme = request.url.scheme or "http"
    now = time.time()
    with _TRANSFER_LOCK:
        clients = []
        for c in _LAN_CLIENTS.values():
            age = now - float(c.get("last_seen_ts") or 0)
            clients.append({**c, "online": age <= 120.0, "age_sec": int(age)})
        clients.sort(key=lambda x: x.get("last_seen_ts", 0), reverse=True)
        active = list(_ACTIVE_TRANSFERS.values())
        recent = list(_RECENT_TRANSFERS)
        udp_info = dict(_UDP_STATUS)
    return {
        "hostname": socket.gethostname(),
        "port": port,
        "primary_lan_ip": ips["primary_lan"],
        "lan_url": f"{scheme}://{ips['primary_lan']}:{port}",
        "lan_ips": ips["lan_ips"],
        "tailscale_ips": ips["tailscale_ips"],
        "tailscale_url": f"{scheme}://{ips['tailscale_ips'][0]}:{port}" if ips["tailscale_ips"] else "",
        "udp_discovery": udp_info,
        "clients": clients,
        "active_transfers": active,
        "recent_transfers": recent,
        "scan_status": media.get_scan_status(),
        "pushed_track_ids": db.get_setting("sync_pushed_track_ids", []) or [],
    }


@app.post("/api/sync/push-tracks")
def api_sync_push_tracks(req: BatchTrackIdsReq):
    cur = db.get_setting("sync_pushed_track_ids", []) or []
    merged = list(dict.fromkeys([int(x) for x in req.track_ids] + [int(x) for x in cur]))[:500]
    db.set_setting("sync_pushed_track_ids", merged)
    _broadcast_transfer_update("sync_update")
    return {"ok": True, "pushed_track_ids": merged, "count": len(req.track_ids)}


@app.delete("/api/sync/push-tracks")
def api_sync_clear_pushed():
    db.set_setting("sync_pushed_track_ids", [])
    _broadcast_transfer_update("sync_update")
    return {"ok": True}


@app.get("/api/system/custom-categories")
def api_get_custom_categories():
    cfg = db.get_setting("custom_categories_v1", None)
    if not isinstance(cfg, dict):
        cfg = {"hidden_builtins": [], "custom_items": []}
    return cfg


@app.post("/api/system/custom-categories")
def api_save_custom_categories(req: CustomCategoriesReq):
    cur = db.get_setting("custom_categories_v1", None)
    if not isinstance(cur, dict):
        cur = {"hidden_builtins": [], "custom_items": []}
    if req.hidden_builtins is not None:
        cur["hidden_builtins"] = [str(x) for x in req.hidden_builtins]
    if req.custom_items is not None:
        cur["custom_items"] = list(req.custom_items)[:50]
    db.set_setting("custom_categories_v1", cur)
    return cur


# ----------------- Google Drive Desktop PKCE OAuth & Bidirectional CloudTune_Music -----------------


@app.get("/api/gdrive/status")
def api_gdrive_status():
    return {**gdrive_auth.get_public_status(), "queue": gdrive_auth.cloud_queue.get_snapshot()}


@app.post("/api/gdrive/login")
def api_gdrive_desktop_login(request: Request):
    """One-click Desktop OAuth 2.0 (PKCE + local ephemeral 127.0.0.1 loopback + system browser)."""
    if not _is_local_request(request):
        raise HTTPException(status_code=403, detail="请在本机电脑端点击 Google Drive 登录")
    try:
        return gdrive_auth.start_desktop_pkce_login(open_browser=True)
    except Exception as e:
        raise HTTPException(status_code=400, detail=str(e))


@app.get("/api/gdrive/files")
def api_gdrive_list_files(folder_id: str = Query(""), recursive: bool = Query(True)):
    try:
        return gdrive_auth.list_cloud_library(folder_id=folder_id, recursive=recursive)
    except Exception as e:
        raise HTTPException(status_code=400, detail=str(e))


@app.get("/api/gdrive/stream/{file_id}")
def api_gdrive_stream_file(file_id: str, request: Request):
    """Stream audio directly from Google Drive CloudTune_Music with Range seek support."""
    range_header = request.headers.get("range") or ""
    try:
        upstream = gdrive_auth.open_cloud_audio_stream(file_id, range_header=range_header)
    except Exception as e:
        raise HTTPException(status_code=400, detail=str(e))

    resp_headers: Dict[str, str] = {"Accept-Ranges": "bytes"}
    for h in ("Content-Length", "Content-Range", "Content-Type"):
        if upstream.headers.get(h):
            resp_headers[h] = upstream.headers[h]

    def _iter():
        try:
            for chunk in upstream.iter_content(chunk_size=128 * 1024):
                if chunk:
                    yield chunk
        finally:
            upstream.close()

    return StreamingResponse(
        _iter(),
        status_code=upstream.status_code,
        media_type=upstream.headers.get("Content-Type") or "audio/mpeg",
        headers=resp_headers,
    )


@app.get("/api/gdrive/queue")
def api_gdrive_queue():
    return gdrive_auth.cloud_queue.get_snapshot()


@app.post("/api/gdrive/upload/tracks")
def api_gdrive_upload_tracks(req: BatchTrackIdsReq):
    if not gdrive_auth.get_public_status().get("authorized"):
        raise HTTPException(status_code=400, detail="请先在「云盘」页面一键登录 Google Drive")
    tasks = gdrive_auth.cloud_queue.enqueue_upload_tracks(req.track_ids, folder_name=req.folder_name)
    return {"ok": True, "enqueued": len(tasks), "queue": gdrive_auth.cloud_queue.get_snapshot()}


@app.post("/api/gdrive/upload/playlist/{playlist_id}")
def api_gdrive_upload_playlist(playlist_id: int):
    if not gdrive_auth.get_public_status().get("authorized"):
        raise HTTPException(status_code=400, detail="请先在「云盘」页面一键登录 Google Drive")
    if playlist_id == 0:
        tracks, pl_name = db.list_tracks(), ""
    elif playlist_id == -1:
        tracks, pl_name = db.list_tracks(liked_only=True), "我喜欢的音乐"
    else:
        pl = db.get_playlist(playlist_id)
        if not pl:
            raise HTTPException(status_code=404, detail="歌单不存在")
        tracks, pl_name = db.list_tracks(playlist_id=playlist_id), pl["name"]
    tasks = gdrive_auth.cloud_queue.enqueue_upload_tracks([t["id"] for t in tracks], folder_name=pl_name)
    return {"ok": True, "enqueued": len(tasks), "queue": gdrive_auth.cloud_queue.get_snapshot()}


@app.post("/api/gdrive/upload/folder")
def api_gdrive_upload_folder(req: CloudFolderUploadReq):
    if not gdrive_auth.get_public_status().get("authorized"):
        raise HTTPException(status_code=400, detail="请先在「云盘」页面一键登录 Google Drive")
    try:
        tasks = gdrive_auth.cloud_queue.enqueue_upload_folder(req.path, req.cloud_folder_name)
        return {"ok": True, "enqueued": len(tasks), "queue": gdrive_auth.cloud_queue.get_snapshot()}
    except Exception as e:
        raise HTTPException(status_code=400, detail=str(e))


@app.post("/api/gdrive/download")
def api_gdrive_download_files(req: CloudDownloadReq):
    if not gdrive_auth.get_public_status().get("authorized"):
        raise HTTPException(status_code=400, detail="请先登录 Google Drive")
    tasks = gdrive_auth.cloud_queue.enqueue_download_files(req.files)
    return {"ok": True, "enqueued": len(tasks), "queue": gdrive_auth.cloud_queue.get_snapshot()}


@app.post("/api/gdrive/queue/retry")
def api_gdrive_queue_retry():
    cnt = gdrive_auth.cloud_queue.retry_failed()
    return {"ok": True, "retried": cnt, "queue": gdrive_auth.cloud_queue.get_snapshot()}


@app.post("/api/gdrive/queue/clear")
def api_gdrive_queue_clear():
    cnt = gdrive_auth.cloud_queue.clear_finished()
    return {"ok": True, "cleared": cnt, "queue": gdrive_auth.cloud_queue.get_snapshot()}


@app.delete("/api/gdrive/files/{file_id}")
def api_gdrive_delete_file(file_id: str):
    ok = gdrive_auth.trash_cloud_file(file_id)
    if not ok:
        raise HTTPException(status_code=400, detail="移入回收站失败")
    return {"ok": True}


@app.post("/api/gdrive/config")
def api_gdrive_config(req: GDriveOAuthConfigReq):
    updates: Dict[str, Any] = {}
    if req.raw_json and req.raw_json.strip():
        try:
            parsed = gdrive_auth.parse_google_client_json(req.raw_json.strip())
            updates.update(parsed)
        except Exception as e:
            raise HTTPException(status_code=400, detail=f"解析 OAuth JSON 失败: {e}")
    if req.client_id is not None:
        updates["client_id"] = req.client_id.strip()
    if req.client_secret is not None:
        updates["client_secret"] = req.client_secret.strip()
    if req.refresh_token is not None:
        updates["refresh_token"] = req.refresh_token.strip()
    if req.access_token is not None:
        updates["access_token"] = req.access_token.strip()
    if req.account_email is not None:
        updates["account_email"] = req.account_email.strip()
    if req.account_name is not None:
        updates["account_name"] = req.account_name.strip()
    if req.root_folder_id is not None:
        updates["root_folder_id"] = req.root_folder_id.strip()
    if req.root_folder_name is not None:
        updates["root_folder_name"] = req.root_folder_name.strip()
    gdrive_auth.save_oauth_data(updates)
    return gdrive_auth.get_public_status()


@app.post("/api/gdrive/logout")
def api_gdrive_logout():
    gdrive_auth.clear_oauth_tokens()
    return gdrive_auth.get_public_status()


@app.get("/api/gdrive/oauth/start")
def api_gdrive_oauth_start(request: Request):
    port = request.url.port or DEFAULT_PORT
    redirect_uri = f"http://127.0.0.1:{port}/api/gdrive/oauth/callback"
    try:
        auth_url = gdrive_auth.build_auth_url(redirect_uri)
    except Exception as e:
        raise HTTPException(status_code=400, detail=str(e))
    return RedirectResponse(url=auth_url)


@app.get("/api/gdrive/oauth/callback", response_class=HTMLResponse)
def api_gdrive_oauth_callback(
    request: Request,
    code: str = Query(""),
    state: str = Query(""),
    error: str = Query(""),
):
    if error:
        return HTMLResponse(
            f"<html><body style='background:#0f111a;color:#f87171;font-family:sans-serif;padding:40px'>"
            f"<h2>Google Drive 授权已取消</h2><p>{error}</p></body></html>"
        )
    if not code:
        raise HTTPException(status_code=400, detail="缺少授权码 code")
    port = request.url.port or DEFAULT_PORT
    redirect_uri = f"http://127.0.0.1:{port}/api/gdrive/oauth/callback"
    try:
        saved = gdrive_auth.complete_oauth_callback(code, state, redirect_uri)
        email = saved.get("account_email") or "Google 账号"
        return HTMLResponse(
            "<html><body style='background:#0f111a;color:#e5e9f4;font-family:sans-serif;padding:40px;text-align:center'>"
            f"<h2 style='color:#4ade80'>✓ Google Drive 授权成功</h2>"
            f"<p>已绑定账号：<b>{email}</b></p>"
            "<p style='color:#94a3b8'>现在可在手机端「直传 Google Drive」点击「从电脑同步授权」，同步后即可脱离电脑随时用 5G 直传！</p>"
            "</body></html>"
        )
    except Exception as e:
        return HTMLResponse(
            f"<html><body style='background:#0f111a;color:#f87171;font-family:sans-serif;padding:40px'>"
            f"<h2>Google Drive 授权失败</h2><p>{e}</p></body></html>",
            status_code=400,
        )


@app.get("/api/gdrive/sync-credentials")
def api_gdrive_sync_credentials():
    """Export OAuth refresh token & Drive folder config to LAN Android APK for standalone mobile uploads."""
    d = gdrive_auth.refresh_access_token_if_needed()
    return {
        "has_client": bool(d.get("client_id")),
        "authorized": bool(d.get("client_id") and d.get("refresh_token")),
        "client_id": d.get("client_id") or "",
        "client_secret": d.get("client_secret") or "",
        "refresh_token": d.get("refresh_token") or "",
        "access_token": d.get("access_token") or "",
        "expires_at": int(d.get("expires_at") or 0),
        "account_email": d.get("account_email") or "",
        "account_name": d.get("account_name") or "",
        "root_folder_id": d.get("root_folder_id") or "",
        "root_folder_name": d.get("root_folder_name") or "CloudTune_Music",
    }


@app.get("/api/apk/download")
def api_download_apk():
    if not APK_PATH.exists():
        raise HTTPException(status_code=404, detail="APK 尚未生成")
    encoded = quote(APK_PATH.name)
    return FileResponse(
        path=str(APK_PATH),
        media_type="application/vnd.android.package-archive",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{encoded}"},
    )


@app.get("/api/sync/manifest")
def api_sync_manifest(request: Request, passthrough: Optional[bool] = Query(None)):
    """Full differential sync manifest consumed by the native Android APK."""
    client_ip = _touch_lan_client(request, "请求曲库同步清单")
    tid = _begin_transfer("sync", "曲库差异清单校验", client_ip, detail="增量扫描并生成清单")
    # Ensure freshly dropped files are included with full online matching before syncing
    media.scan_library_folders(auto_match=True, prune_missing=True)
    effective_passthrough = bool(passthrough) if passthrough is not None else media.get_audiophile_passthrough()
    tracks = db.list_tracks()
    playlists = db.list_playlists()
    sync_tracks = []
    for t in tracks:
        fp = db.resolve_track_path(t)
        if not fp.exists():
            continue
        raw_hash = t["file_hash"] or media.compute_fast_hash(fp)
        sync_tracks.append(
            {
                "id": t["id"],
                "title": t["title"],
                "artist": t["artist"],
                "album": t["album"],
                "duration": t["duration"],
                "file_name": t["file_name"],
                "relative_path": media.compute_relative_path(fp),
                "file_size": t["file_size"] or fp.stat().st_size,
                "raw_file_hash": raw_hash,
                "file_hash": f"{raw_hash}_raw" if effective_passthrough else f"{raw_hash}_m1",
                "mime_type": t["mime_type"],
                "cover_file": t["cover_file"],
                "theme_color": t["theme_color"],
                "lyrics_lrc": t["lyrics_lrc"],
                "lyrics_offset": t["lyrics_offset"],
                "liked": t["liked"],
                "playlist_ids": t["playlist_ids"],
                "download_path": (
                    f"/api/tracks/{t['id']}/mobile-stream?passthrough=1"
                    if effective_passthrough
                    else f"/api/tracks/{t['id']}/mobile-stream"
                ),
                "cover_path": f"/api/covers/{t['cover_file']}" if t["cover_file"] else "",
            }
        )
    _finish_transfer(tid, "done", f"已向 {client_ip} 下发 {len(sync_tracks)} 首清单")
    return {
        "server_name": socket.gethostname(),
        "server_time": datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        "audiophile_passthrough": effective_passthrough,
        "total_tracks": len(sync_tracks),
        "tracks": sync_tracks,
        "playlists": [
            {
                "id": p["id"],
                "name": p["name"],
                "description": p["description"],
                "icon": p["icon"],
                "is_system": p["is_system"],
            }
            for p in playlists
        ],
    }


@app.post("/api/system/open-folder")
def api_open_folder(request: Request):
    if not _is_local_request(request):
        raise HTTPException(status_code=403, detail="仅限电脑本机调用")
    LIBRARY_DIR.mkdir(parents=True, exist_ok=True)
    if os.name == "nt":
        os.startfile(str(LIBRARY_DIR))  # type: ignore[attr-defined]
    return {"ok": True, "path": str(LIBRARY_DIR)}


@app.post("/api/system/create-shortcut")
def api_create_shortcut(request: Request):
    if not _is_local_request(request):
        raise HTTPException(status_code=403, detail="仅限电脑本机调用")
    from .tray import create_desktop_shortcut
    ok = create_desktop_shortcut()
    return {"ok": ok}


@app.post("/api/system/backfill-specs")
def api_backfill_specs():
    count = media.backfill_missing_audio_specs(limit=2000)
    return {"ok": True, "filled": count}


@app.post("/api/system/browse-folder")
def api_browse_folder(request: Request):
    if not _is_local_request(request):
        raise HTTPException(status_code=403, detail="仅限电脑本机调用")
    try:
        # Works identically in both Python .venv and PyInstaller frozen single-file EXE!
        ps_script = (
            "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8; "
            "Add-Type -TypeDefinition 'using System.Runtime.InteropServices; "
            "public static class DpiAware { [DllImport(\"user32.dll\")] public static extern bool SetProcessDPIAware(); }' -ErrorAction SilentlyContinue; "
            "try { [DpiAware]::SetProcessDPIAware() | Out-Null } catch {}; "
            "Add-Type -AssemblyName System.Windows.Forms; "
            "$owner = New-Object System.Windows.Forms.Form; "
            "$owner.TopMost = $true; $owner.StartPosition = 'CenterScreen'; "
            "$owner.Width = 0; $owner.Height = 0; $owner.ShowInTaskbar = $false; "
            "$dlg = New-Object System.Windows.Forms.FolderBrowserDialog; "
            "$dlg.Description = '选择要导入或关联的音乐文件夹'; "
            "$dlg.ShowNewFolderButton = $false; "
            "$res = $dlg.ShowDialog($owner); "
            "$owner.Dispose(); "
            "if ($res -eq [System.Windows.Forms.DialogResult]::OK) { Write-Output $dlg.SelectedPath }"
        )
        res = subprocess.run(
            ["powershell.exe", "-NoProfile", "-STA", "-WindowStyle", "Hidden", "-Command", ps_script],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=180,
            creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
        )
        return {"path": (res.stdout or "").strip()}
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"打开目录选择器失败: {e}")


# ----------------- Library Scan & Folder Management -----------------


@app.post("/api/library/scan")
def api_scan_library(req: ScanLibraryReq):
    return media.scan_library_folders(auto_match=req.auto_match, prune_missing=req.prune_missing)


@app.post("/api/library/import-folder")
def api_import_folder(req: FolderImportReq):
    p = Path(req.path).expanduser()
    if not p.exists() or not p.is_dir():
        raise HTTPException(status_code=400, detail="选择的文件夹不存在")
    return media.import_folder_to_library(
        src_folder=p,
        mode=req.mode if req.mode in ("reference", "copy") else "reference",
        dest_mode=req.dest_mode if req.dest_mode in ("library", "gdrive") else "library",
        playlist_name=req.playlist_name,
        replace_lower=req.replace_lower,
        replace_strategy=req.replace_strategy if req.replace_strategy in ("archive", "keep_hide") else "archive",
    )


@app.post("/api/library/folders")
def api_add_music_folder(req: FolderAddReq):
    p = Path(req.path).expanduser()
    if not p.exists() or not p.is_dir():
        raise HTTPException(status_code=400, detail="文件夹不存在")
    dirs = media.get_extra_music_dirs()
    dirs.append(str(p.resolve()))
    saved = media.set_extra_music_dirs(dirs)
    scan_res = media.scan_library_folders(auto_match=True, prune_missing=False)
    return {"extra_music_dirs": saved, "scan": scan_res}


@app.delete("/api/library/folders")
def api_remove_music_folder(path: str = Query(...)):
    target = str(Path(path).resolve()).lower()
    dirs = [d for d in media.get_extra_music_dirs() if str(Path(d).resolve()).lower() != target]
    saved = media.set_extra_music_dirs(dirs)
    return {"extra_music_dirs": saved}


@app.post("/api/library/upload")
async def api_upload_to_library(
    request: Request,
    files: List[UploadFile] = File(...),
    folder: str = Query(""),
    replace_lower: bool = Query(True),
    dest_mode: str = Query("auto"),
    replace_strategy: str = Query("archive"),
):
    """
    Upload audio files from PC browser or Android APK directly into G:\\My Drive\\CloudTune_Music (or Library).
    Automatically deduplicates, compares audio quality, and upgrades lower-quality tracks in-place while
    safely backing up replaced files to Data/replaced_backup/.
    """
    client_ip = _touch_lan_client(request, f"上传 {len(files)} 个音频文件")
    tmp_root = DATA_DIR / "upload_tmp"
    tmp_root.mkdir(parents=True, exist_ok=True)

    results = []
    added = []
    replaced = []
    skipped_dups = 0
    skipped_lower = 0

    for idx_file, up in enumerate(files):
        orig_name = Path(up.filename or f"song_{idx_file}.flac").name
        ext = Path(orig_name).suffix.lower()
        if ext not in AUDIO_EXTS:
            results.append({"status": "unsupported", "file": orig_name, "message": "不支持的音频格式"})
            continue

        expected_size = int(getattr(up, "size", 0) or 0)
        tid = _begin_transfer("upload", orig_name, client_ip, total_bytes=expected_size, detail="正在接收音频流")
        tmp_dest = tmp_root / f"up_{os.getpid()}_{int(time.time() * 1000)}_{idx_file}{ext}"
        written = 0
        try:
            with tmp_dest.open("wb") as f:
                while True:
                    chunk = await up.read(1024 * 1024)
                    if not chunk:
                        break
                    f.write(chunk)
                    written += len(chunk)
                    _update_transfer(tid, written, total_bytes=max(expected_size, written))
            _update_transfer(tid, written, total_bytes=written, detail="解析音质标签并入库")
            res = media.ingest_uploaded_file(
                tmp_path=tmp_dest,
                orig_name=orig_name,
                folder_name=folder,
                replace_lower=replace_lower,
                dest_mode=dest_mode if dest_mode in ("library", "gdrive", "auto") else "auto",
                replace_strategy=replace_strategy if replace_strategy in ("archive", "keep_hide") else "archive",
            )
            results.append(res)
            st = res.get("status")
            if st == "added":
                added.append(res.get("file") or orig_name)
                _finish_transfer(tid, "done", res.get("message") or "上传入库成功")
            elif st == "replaced":
                replaced.append(res)
                _finish_transfer(tid, "done", res.get("message") or "高音质替换完成")
            elif st == "skipped_dup":
                skipped_dups += 1
                _finish_transfer(tid, "done", "已存在相同文件（跳过）")
            elif st == "skipped_lower":
                skipped_lower += 1
                _finish_transfer(tid, "done", "已有更高音质（保护跳过）")
            else:
                _finish_transfer(tid, "done", res.get("message") or "处理完成")
        except Exception as exc:
            tmp_dest.unlink(missing_ok=True)
            _finish_transfer(tid, "error", str(exc))
            results.append({"status": "error", "file": orig_name, "message": str(exc)})

    return {
        "uploaded": added,
        "replaced": replaced,
        "count": len(added),
        "replaced_count": len(replaced),
        "skipped_dups": skipped_dups,
        "skipped_lower": skipped_lower,
        "results": results,
        "total": len(db.list_tracks()),
    }


@app.post("/api/tracks/{track_id}/smart-fix")
def api_smart_fix_track(track_id: int):
    """Re-identify title/artist intelligently from filename, then refresh lyrics & cover."""
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    fp = db.resolve_track_path(track)
    parsed = media.parse_audio_filename(fp.name if fp.exists() else track["file_name"], use_online_hint=True)
    new_title = parsed["title"]
    new_artist = parsed["artist"]
    lrc_text, best_lrc = lyrics.auto_fetch_best_lyrics(new_title, new_artist, track["duration"])
    cov_file, color, cov_album = lyrics.auto_fetch_best_cover(new_title, new_artist)
    album = cov_album or (best_lrc.get("album") if best_lrc else "") or ""

    updated = db.update_track(
        track_id,
        title=new_title,
        artist=new_artist,
        album=album,
        lyrics_lrc=lrc_text or track["lyrics_lrc"],
        cover_file=cov_file or track["cover_file"],
        theme_color=color if cov_file else track["theme_color"],
        lyrics_offset=0.0,
    )
    if updated and fp.exists():
        media.embed_tags(fp, updated["title"], updated["artist"], updated["album"], updated["cover_file"], updated["lyrics_lrc"])
        if updated.get("lyrics_lrc"):
            lyrics.write_sidecar_lrc(updated["file_name"], updated["lyrics_lrc"], track_id)
    return updated


@app.post("/api/library/batch-match")
def api_batch_match_missing():
    tracks = db.list_tracks()
    lyrics_matched = 0
    covers_matched = 0
    for t in tracks:
        updates: Dict[str, Any] = {}
        title_use = t["title"]
        artist_use = t["artist"]
        # If both cover & lyrics are missing, also auto-fix possibly swapped "Artist - Title" filenames
        if not t["has_lyrics"] and not t["cover_file"]:
            fp = db.resolve_track_path(t)
            parsed = media.parse_audio_filename(fp.name if fp.exists() else t["file_name"], use_online_hint=True)
            if parsed["title"] != t["title"] or parsed["artist"] != t["artist"]:
                title_use = parsed["title"]
                artist_use = parsed["artist"]
                updates["title"] = title_use
                updates["artist"] = artist_use
        if not t["has_synced_lyrics"]:
            had_plain = bool(t["has_lyrics"])
            lrc_text, _ = lyrics.auto_fetch_best_lyrics(title_use, artist_use, t["duration"], require_synced=had_plain)
            if lrc_text:
                updates["lyrics_lrc"] = lrc_text
                updates["lyrics_offset"] = 0.0
                lyrics_matched += 1
        else:
            try:
                bi_lrc, did_bi = lyrics.make_bilingual_lrc(t.get("lyrics_lrc") or "")
                if did_bi:
                    updates["lyrics_lrc"] = bi_lrc
                    lyrics_matched += 1
            except Exception:
                pass
        if not t["cover_file"]:
            cov_file, color, cov_album = lyrics.auto_fetch_best_cover(title_use, artist_use)
            if cov_file:
                updates["cover_file"] = cov_file
                updates["theme_color"] = color
                if cov_album and not t["album"]:
                    updates["album"] = cov_album
                covers_matched += 1
        if updates:
            updated = db.update_track(t["id"], **updates)
            if updated:
                audio_fp = db.resolve_track_path(updated)
                if audio_fp.exists():
                    media.embed_tags(
                        audio_fp,
                        updated["title"],
                        updated["artist"],
                        updated["album"],
                        updated["cover_file"],
                        updated["lyrics_lrc"],
                    )
                if updated.get("lyrics_lrc"):
                    lyrics.write_sidecar_lrc(updated["file_name"], updated["lyrics_lrc"], t["id"])
    return {
        "checked": len(tracks),
        "lyrics_matched": lyrics_matched,
        "covers_matched": covers_matched,
    }


# ----------------- Tracks APIs -----------------


@app.get("/api/tracks")
def api_list_tracks(
    playlist_id: Optional[int] = Query(None),
    liked: bool = Query(False),
    q: str = Query(""),
):
    return {"tracks": db.list_tracks(playlist_id=playlist_id, liked_only=liked, search=q)}


@app.get("/api/tracks/{track_id}")
def api_get_track(track_id: int):
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    track["lyrics_lines"] = lyrics.parse_lrc_lines(track.get("lyrics_lrc") or "")
    return track


@app.patch("/api/tracks/{track_id}")
def api_update_track(track_id: int, req: TrackUpdateReq):
    existing = db.get_track(track_id)
    if not existing:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    updated = db.update_track(
        track_id,
        title=req.title,
        artist=req.artist,
        album=req.album,
        album_artist=req.album_artist,
        year=req.year,
        genre=req.genre,
        disc_number=req.disc_number,
        track_number=req.track_number,
        album_version=req.album_version,
        lyrics_lrc=req.lyrics_lrc,
        lyrics_offset=req.lyrics_offset,
        liked=req.liked,
        playlist_ids=req.playlist_ids,
    )
    if updated:
        audio_fp = db.resolve_track_path(updated)
        if audio_fp.exists() and any(
            v is not None for v in (req.title, req.artist, req.album, req.lyrics_lrc)
        ):
            media.embed_tags(
                audio_fp,
                updated["title"],
                updated["artist"],
                updated["album"],
                updated["cover_file"],
                updated["lyrics_lrc"],
            )
            if updated["lyrics_lrc"]:
                lyrics.write_sidecar_lrc(updated["file_name"], updated["lyrics_lrc"], track_id)
    return updated


@app.delete("/api/tracks/{track_id}")
def api_delete_track(track_id: int, delete_file: bool = Query(False)):
    track = db.delete_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    if delete_file:
        audio_fp = db.resolve_track_path(track)
        try:
            # Only physically remove if inside Library/
            audio_fp.resolve().relative_to(LIBRARY_DIR.resolve())
            audio_fp.unlink(missing_ok=True)
            audio_fp.with_suffix(".lrc").unlink(missing_ok=True)
        except Exception:
            pass
    (LYRICS_DIR / f"{track_id}.lrc").unlink(missing_ok=True)
    return {"ok": True, "deleted_id": track_id}


@app.post("/api/tracks/{track_id}/play")
def api_record_play(track_id: int):
    db.record_play(track_id)
    return {"ok": True}


@app.get("/api/tracks/{track_id}/stream")
def api_stream_track(track_id: int):
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    fp = db.resolve_track_path(track)
    if not fp.exists():
        raise HTTPException(status_code=404, detail="音频文件缺失")
    return FileResponse(
        path=str(fp),
        media_type=track.get("mime_type") or "audio/mpeg",
        headers={"Cache-Control": "public, max-age=86400"},
    )


@app.get("/api/tracks/{track_id}/mobile-stream")
def api_mobile_stream_track(request: Request, track_id: int, passthrough: Optional[bool] = Query(None)):
    """Serve audio to Android: strict byte-for-byte original when audiophile_passthrough is ON, else CD-compatible FLAC."""
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    fp = db.resolve_track_path(track)
    if not fp.exists():
        raise HTTPException(status_code=404, detail="音频文件缺失")
    client_ip = _touch_lan_client(request, f"拉取《{track['title']}》")
    effective_passthrough = bool(passthrough) if passthrough is not None else media.get_audiophile_passthrough()
    fhash = track.get("file_hash") or media.compute_fast_hash(fp)
    serve_fp, mime = media.get_mobile_compatible_audio(fp, fhash, passthrough=effective_passthrough)
    fsize = serve_fp.stat().st_size if serve_fp.exists() else 0
    tid = _begin_transfer(
        "download",
        f"{track['title']} ({serve_fp.suffix.lstrip('.').upper()})",
        client_ip,
        total_bytes=fsize,
        detail="原文件直传" if effective_passthrough else "兼容无损同步",
    )
    _finish_transfer(tid, "done", f"已推送至手机 ({track.get('quality_badge') or track.get('format_label')})")
    return FileResponse(
        path=str(serve_fp),
        media_type=mime,
        headers={
            "Cache-Control": "public, max-age=86400",
            "X-CloudTune-Audio-Mode": "passthrough-original" if effective_passthrough else "mobile-compat",
        },
    )


@app.get("/api/tracks/{track_id}/download")
def api_download_track(track_id: int):
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    fp = db.resolve_track_path(track)
    if not fp.exists():
        raise HTTPException(status_code=404, detail="音频文件缺失")
    encoded = quote(fp.name)
    return FileResponse(
        path=str(fp),
        media_type=track.get("mime_type") or "application/octet-stream",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{encoded}"},
    )


@app.get("/api/tracks/{track_id}/lrc")
def api_get_track_lrc(track_id: int):
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    raw = track.get("lyrics_lrc") or ""
    return {
        "track_id": track_id,
        "offset": track.get("lyrics_offset") or 0.0,
        "lrc": raw,
        "lines": lyrics.parse_lrc_lines(raw),
    }


@app.post("/api/tracks/{track_id}/translate-lyrics")
def api_translate_track_lyrics(track_id: int):
    """Generate and persist bilingual (original + Chinese) synced lyrics for a foreign-language track."""
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    raw = (track.get("lyrics_lrc") or "").strip()
    if not raw:
        raise HTTPException(status_code=400, detail="当前歌曲暂无歌词，请先联网匹配歌词")
    new_lrc, changed = lyrics.make_bilingual_lrc(raw)
    if changed:
        updated = db.update_track(track_id, lyrics_lrc=new_lrc)
        fp = db.resolve_track_path(track)
        if fp.exists():
            try:
                fp.with_suffix(".lrc").write_text(new_lrc.strip() + "\n", encoding="utf-8")
            except Exception:
                pass
            media.embed_tags(
                fp,
                track["title"],
                track["artist"],
                track.get("album") or "",
                track.get("cover_file") or "",
                new_lrc,
            )
        return {"changed": True, "track": updated, "message": "已生成双语中译歌词并保存"}
    return {"changed": False, "track": track, "message": "当前歌词已是中文或已含双语翻译"}


@app.get("/api/covers/{filename}")
def api_get_cover(filename: str, size: Optional[int] = Query(None)):
    safe = Path(filename).name
    fp = COVERS_DIR / safe
    if not fp.exists():
        raise HTTPException(status_code=404, detail="封面不存在")

    serve_path = fp
    if size and 48 <= size <= 512:
        bucket = 96 if size <= 128 else 256
        thumb_dir = COVERS_DIR / "_thumbs"
        thumb_path = thumb_dir / f"{fp.stem}_{bucket}.jpg"
        try:
            if not thumb_path.exists() or thumb_path.stat().st_mtime < fp.stat().st_mtime:
                from PIL import Image
                thumb_dir.mkdir(parents=True, exist_ok=True)
                with Image.open(fp) as im:
                    im = im.convert("RGB")
                    im.thumbnail((bucket, bucket), Image.Resampling.LANCZOS)
                    im.save(thumb_path, format="JPEG", quality=82, optimize=True)
            if thumb_path.exists():
                serve_path = thumb_path
        except Exception:
            serve_path = fp

    return FileResponse(
        path=str(serve_path),
        media_type="image/jpeg",
        headers={"Cache-Control": "public, max-age=2592000, immutable"},
    )


@app.post("/api/tracks/{track_id}/cover-url")
def api_set_track_cover_url(track_id: int, req: CoverUrlReq):
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    try:
        cov_file, color = lyrics.download_cover_from_url(req.url, seed_name=track["title"])
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"下载封面失败: {e}")
    updated = db.update_track(track_id, cover_file=cov_file, theme_color=color)
    audio_fp = db.resolve_track_path(updated)
    if updated and audio_fp.exists():
        media.embed_tags(audio_fp, updated["title"], updated["artist"], updated["album"], cov_file, updated["lyrics_lrc"])
    return updated


@app.post("/api/tracks/{track_id}/cover-upload")
async def api_upload_track_cover(track_id: int, file: UploadFile = File(...)):
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    raw = await file.read()
    try:
        cov_file, color = lyrics.save_cover_bytes(raw, seed_name=track["title"])
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"图片无效: {e}")
    updated = db.update_track(track_id, cover_file=cov_file, theme_color=color)
    audio_fp = db.resolve_track_path(updated)
    if updated and audio_fp.exists():
        media.embed_tags(audio_fp, updated["title"], updated["artist"], updated["album"], cov_file, updated["lyrics_lrc"])
    return updated


@app.post("/api/tracks/batch-like")
def api_batch_like_tracks(req: BatchTrackIdsReq):
    target_liked = True if req.liked is None else bool(req.liked)
    count = 0
    for tid in req.track_ids:
        if db.update_track(int(tid), liked=target_liked):
            count += 1
    return {"ok": True, "updated": count, "liked": target_liked}


@app.post("/api/tracks/{track_id}/reveal")
def api_reveal_track_file(track_id: int, request: Request):
    """Open Windows Explorer and select the exact audio file on disk."""
    if not _is_local_request(request):
        raise HTTPException(status_code=403, detail="仅限本机桌面端打开文件位置")
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    fp = db.resolve_track_path(track)
    if not fp.exists():
        raise HTTPException(status_code=404, detail=f"文件当前不存在或所在磁盘未挂载：{fp}")
    if os.name == "nt":
        subprocess.Popen(["explorer", f"/select,{str(fp)}"])
    return {"ok": True, "path": str(fp)}


@app.post("/api/tracks/{track_id}/import-lrc")
async def api_import_track_lrc(track_id: int, file: UploadFile = File(...)):
    track = db.get_track(track_id)
    if not track:
        raise HTTPException(status_code=404, detail="歌曲不存在")
    raw = await file.read()
    text = ""
    for enc in ("utf-8-sig", "utf-8", "gb18030", "latin-1"):
        try:
            text = raw.decode(enc).strip()
            break
        except Exception:
            continue
    if not text:
        raise HTTPException(status_code=400, detail="LRC 文件内容为空")
    updated = db.update_track(track_id, lyrics_lrc=text, lyrics_offset=0.0)
    if updated:
        audio_fp = db.resolve_track_path(updated)
        if audio_fp.exists():
            media.embed_tags(audio_fp, updated["title"], updated["artist"], updated["album"], updated["cover_file"], text)
            try:
                audio_fp.with_suffix(".lrc").write_text(text + "\n", encoding="utf-8")
            except Exception:
                pass
        lyrics.write_sidecar_lrc(updated["file_name"], text, track_id)
    return updated


@app.post("/api/albums/cover-url")
def api_set_album_cover_url(req: AlbumCoverUrlReq):
    target_alb = (req.album or "").strip().lower()
    if not target_alb:
        raise HTTPException(status_code=400, detail="专辑名称不能为空")
    tracks = [t for t in db.list_tracks() if ((t.get("album") or "").strip() or "单曲 / 未知专辑").lower() == target_alb]
    if not tracks:
        raise HTTPException(status_code=404, detail="未找到该专辑下的歌曲")
    try:
        cov_file, color = lyrics.download_cover_from_url(req.url, seed_name=req.album)
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"下载专辑封面失败: {e}")
    updated_list = []
    for t in tracks:
        u = db.update_track(t["id"], cover_file=cov_file, theme_color=color)
        if u:
            updated_list.append(u)
            fp = db.resolve_track_path(u)
            if fp.exists():
                media.embed_tags(fp, u["title"], u["artist"], u["album"], cov_file, u["lyrics_lrc"])
    return {"ok": True, "updated": len(updated_list), "cover_file": cov_file, "theme_color": color}


@app.post("/api/albums/cover-upload")
async def api_upload_album_cover(album: str = Query(...), file: UploadFile = File(...)):
    target_alb = (album or "").strip().lower()
    if not target_alb:
        raise HTTPException(status_code=400, detail="专辑名称不能为空")
    tracks = [t for t in db.list_tracks() if ((t.get("album") or "").strip() or "单曲 / 未知专辑").lower() == target_alb]
    if not tracks:
        raise HTTPException(status_code=404, detail="未找到该专辑下的歌曲")
    raw = await file.read()
    try:
        cov_file, color = lyrics.save_cover_bytes(raw, seed_name=album)
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"图片无效: {e}")
    updated_list = []
    for t in tracks:
        u = db.update_track(t["id"], cover_file=cov_file, theme_color=color)
        if u:
            updated_list.append(u)
            fp = db.resolve_track_path(u)
            if fp.exists():
                media.embed_tags(fp, u["title"], u["artist"], u["album"], cov_file, u["lyrics_lrc"])
    return {"ok": True, "updated": len(updated_list), "cover_file": cov_file, "theme_color": color}


@app.get("/api/lyrics/search")
def api_search_lyrics(title: str = Query(""), artist: str = Query(""), duration: float = Query(0.0)):
    return {"candidates": lyrics.search_lrclib(title=title, artist=artist, duration=duration, limit=10)}


@app.get("/api/covers/search")
def api_search_covers(q: str = Query("")):
    return {"candidates": lyrics.search_covers(q, limit=10)}


# ----------------- Playlists APIs -----------------


@app.get("/api/playlists")
def api_list_playlists():
    return {"playlists": db.list_playlists()}


@app.post("/api/playlists")
def api_create_playlist(req: PlaylistCreateReq):
    try:
        return db.create_playlist(req.name, req.description, req.icon)
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"创建歌单失败（可能重名）: {e}")


@app.delete("/api/playlists/{playlist_id}")
def api_delete_playlist(playlist_id: int):
    if not db.delete_playlist(playlist_id):
        raise HTTPException(status_code=404, detail="歌单不存在")
    return {"ok": True}


@app.post("/api/playlists/{playlist_id}/tracks")
def api_playlist_add_track(playlist_id: int, req: PlaylistAddTrackReq):
    db.add_track_to_playlist(playlist_id, req.track_id)
    return {"ok": True}


@app.delete("/api/playlists/{playlist_id}/tracks/{track_id}")
def api_playlist_remove_track(playlist_id: int, track_id: int):
    db.remove_track_from_playlist(playlist_id, track_id)
    return {"ok": True}


@app.post("/api/playlists/{playlist_id}/tracks/batch")
def api_playlist_add_tracks_batch(playlist_id: int, req: BatchTrackIdsReq):
    pl = db.get_playlist(playlist_id)
    if not pl:
        raise HTTPException(status_code=404, detail="歌单不存在")
    for tid in req.track_ids:
        db.add_track_to_playlist(playlist_id, int(tid))
    return {"ok": True, "added": len(req.track_ids), "playlist": db.get_playlist(playlist_id)}


@app.get("/api/playlists/{playlist_id}/m3u8")
def api_export_playlist_m3u8(playlist_id: int):
    if playlist_id == 0:
        tracks, pl_name = db.list_tracks(), "云韵全部曲库"
    elif playlist_id == -1:
        tracks, pl_name = db.list_tracks(liked_only=True), "我喜欢的音乐"
    else:
        pl = db.get_playlist(playlist_id)
        if not pl:
            raise HTTPException(status_code=404, detail="歌单不存在")
        tracks, pl_name = db.list_tracks(playlist_id=playlist_id), pl["name"]
    content = media.build_m3u8_content(tracks, pl_name)
    encoded = quote(f"{media.sanitize_filename(pl_name)}.m3u8")
    return PlainTextResponse(
        content=content,
        media_type="application/vnd.apple.mpegurl; charset=utf-8",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{encoded}"},
    )


@app.post("/api/playlists/import-m3u8")
async def api_import_playlist_m3u8(
    file: UploadFile = File(...),
    name: str = Query(""),
    playlist_id: Optional[int] = Query(None),
):
    raw = await file.read()
    fallback_name = name.strip() or Path(file.filename or "导入歌单").stem
    try:
        return media.import_m3u8_to_playlist(raw, playlist_name=fallback_name, playlist_id=playlist_id)
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"导入 M3U8 失败: {e}")


@app.get("/api/playlists/{playlist_id}/export")
def api_export_playlist(playlist_id: int, background_tasks: BackgroundTasks):
    if playlist_id == 0:
        tracks, pl_name = db.list_tracks(), "云韵全部曲库"
    elif playlist_id == -1:
        tracks, pl_name = db.list_tracks(liked_only=True), "我喜欢的音乐"
    else:
        pl = db.get_playlist(playlist_id)
        if not pl:
            raise HTTPException(status_code=404, detail="歌单不存在")
        tracks, pl_name = db.list_tracks(playlist_id=playlist_id), pl["name"]

    if not tracks:
        raise HTTPException(status_code=400, detail="歌单里还没有歌曲")

    zip_path = media.create_playlist_zip(tracks, pl_name)
    background_tasks.add_task(lambda p: p.unlink(missing_ok=True), zip_path)
    encoded = quote(f"{media.sanitize_filename(pl_name)}.zip")
    return FileResponse(
        path=str(zip_path),
        media_type="application/zip",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{encoded}"},
    )


# ----------------- Static Frontend -----------------


@app.get("/icon-192.png")
def pwa_icon_192():
    return FileResponse(str(STATIC_DIR / "icon-192.png"), media_type="image/png")


@app.get("/icon-512.png")
def pwa_icon_512():
    return FileResponse(str(STATIC_DIR / "icon-512.png"), media_type="image/png")


app.mount("/static", StaticFiles(directory=str(STATIC_DIR)), name="static")


@app.get("/")
def serve_index():
    return FileResponse(str(STATIC_DIR / "index.html"), media_type="text/html")
