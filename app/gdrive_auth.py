"""Google Drive Desktop OAuth 2.0 (PKCE + Loopback) & CloudTune_Music Bidirectional Sync Engine."""
import base64
import collections
import hashlib
import json
import os
import queue
import secrets
import threading
import time
import uuid
import webbrowser
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Callable, Deque, Dict, List, Optional, Tuple
from urllib.parse import parse_qs, urlencode, urlparse

import requests

from .config import AUDIO_EXTS, BASE_DIR, BUNDLED_OAUTH_PATH, DATA_DIR

OAUTH_FILE = DATA_DIR / "gdrive_oauth.json"
FOLDERS_FILE = DATA_DIR / "gdrive_folders.json"

GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token"
GOOGLE_ABOUT_URL = "https://www.googleapis.com/drive/v3/about?fields=user(emailAddress,displayName,photoLink)"
GOOGLE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
GOOGLE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"

# Strictly locked to drive.file scope (app-created/managed files & CloudTune_Music only)
DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
CLOUD_ROOT_NAME = "CloudTune_Music"

_pending_states: Dict[str, Dict[str, str]] = {}
_login_lock = threading.Lock()
_active_loopback_server: Optional[ThreadingHTTPServer] = None
_login_session: Dict[str, Any] = {
    "status": "idle",  # idle | waiting | success | error
    "message": "",
    "auth_url": "",
    "updated_at": 0.0,
}

_folder_cache: Dict[str, str] = {}
_event_hook: Optional[Callable[[str], None]] = None


def register_gdrive_event_hook(cb: Callable[[str], None]) -> None:
    global _event_hook
    _event_hook = cb


def _emit_event(kind: str = "gdrive_update") -> None:
    if _event_hook is not None:
        try:
            _event_hook(kind)
        except Exception:
            pass


def _load_bundled_client_credentials() -> Dict[str, str]:
    """Load zero-config desktop OAuth client credentials from bundled, EXE-adjacent, or repo root JSON."""
    pkg_root = Path(__file__).resolve().parent.parent
    candidates = [
        BUNDLED_OAUTH_PATH,
        BASE_DIR / "desktop_oauth.local.json",
        pkg_root / "desktop_oauth.local.json",
        Path.cwd() / "desktop_oauth.local.json",
    ]
    seen = set()
    for cand in candidates:
        try:
            if not cand:
                continue
            key = str(cand.resolve()).lower()
            if key in seen:
                continue
            seen.add(key)
            if cand.exists() and cand.is_file():
                obj = json.loads(cand.read_text(encoding="utf-8-sig"))
                node = obj.get("installed") or obj.get("web") or obj
                cid = str(node.get("client_id") or "").strip()
                csec = str(node.get("client_secret") or "").strip()
                if cid:
                    return {"client_id": cid, "client_secret": csec, "bundled": True}
        except Exception:
            continue
    return {"client_id": "", "client_secret": "", "bundled": False}


def _load_default_folder() -> Dict[str, str]:
    root_id = ""
    root_name = CLOUD_ROOT_NAME
    try:
        if FOLDERS_FILE.exists():
            obj = json.loads(FOLDERS_FILE.read_text(encoding="utf-8"))
            root_id = str(obj.get("root_id") or "").strip()
            root_name = str(obj.get("root_name") or CLOUD_ROOT_NAME).strip() or CLOUD_ROOT_NAME
    except Exception:
        pass
    return {"root_folder_id": root_id, "root_folder_name": root_name}


def load_oauth_data() -> Dict[str, Any]:
    bundled = _load_bundled_client_credentials()
    base: Dict[str, Any] = {
        "client_id": bundled.get("client_id") or "",
        "client_secret": bundled.get("client_secret") or "",
        "refresh_token": "",
        "access_token": "",
        "expires_at": 0,
        "account_email": "",
        "account_name": "",
        "account_photo": "",
        **_load_default_folder(),
    }
    try:
        if OAUTH_FILE.exists():
            raw = json.loads(OAUTH_FILE.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                for k in base:
                    if raw.get(k) not in (None, ""):
                        base[k] = raw[k]
    except Exception:
        pass
    # Always fall back to bundled desktop OAuth client when saved JSON has blank client_id
    if not base.get("client_id") and bundled.get("client_id"):
        base["client_id"] = bundled["client_id"]
        base["client_secret"] = bundled["client_secret"]
    return base


def save_oauth_data(updates: Dict[str, Any]) -> Dict[str, Any]:
    cur = load_oauth_data()
    for k, v in updates.items():
        if v is not None:
            cur[k] = v
    OAUTH_FILE.parent.mkdir(parents=True, exist_ok=True)
    OAUTH_FILE.write_text(json.dumps(cur, ensure_ascii=False, indent=2), encoding="utf-8")
    return cur


def clear_oauth_tokens() -> Dict[str, Any]:
    _folder_cache.clear()
    with _login_lock:
        _login_session.update({"status": "idle", "message": "已退出 Google 账号", "auth_url": "", "updated_at": time.time()})
    res = save_oauth_data(
        {
            "refresh_token": "",
            "access_token": "",
            "expires_at": 0,
            "account_email": "",
            "account_name": "",
            "account_photo": "",
            "root_folder_id": "",
        }
    )
    _emit_event("gdrive_update")
    return res


def parse_google_client_json(raw_text: str) -> Dict[str, str]:
    """Parse Google Cloud Console OAuth client JSON (installed / web) or flat dict."""
    obj = json.loads(raw_text)
    node = obj.get("installed") or obj.get("web") or obj
    cid = str(node.get("client_id") or "").strip()
    csec = str(node.get("client_secret") or "").strip()
    if not cid:
        raise ValueError("未在 JSON 中找到 client_id")
    return {"client_id": cid, "client_secret": csec}


def get_public_status() -> Dict[str, Any]:
    d = load_oauth_data()
    bundled = _load_bundled_client_credentials()
    with _login_lock:
        login_st = dict(_login_session)
    return {
        "has_client": bool(d.get("client_id")),
        "bundled_oauth": bool(bundled.get("bundled")),
        "scope": DRIVE_SCOPE,
        "client_id_hint": (d["client_id"][:18] + "...") if d.get("client_id") else "",
        "authorized": bool(d.get("client_id") and d.get("refresh_token")),
        "account_email": d.get("account_email") or "",
        "account_name": d.get("account_name") or "",
        "account_photo": d.get("account_photo") or "",
        "root_folder_id": d.get("root_folder_id") or "",
        "root_folder_name": d.get("root_folder_name") or CLOUD_ROOT_NAME,
        "login_session": login_st,
    }


def _make_pkce_pair() -> Tuple[str, str]:
    verifier = secrets.token_urlsafe(64)[:96]
    digest = hashlib.sha256(verifier.encode("ascii")).digest()
    challenge = base64.urlsafe_b64encode(digest).rstrip(b"=").decode("ascii")
    return verifier, challenge


def build_auth_url(redirect_uri: str, code_challenge: str = "", state: str = "") -> str:
    d = load_oauth_data()
    cid = (d.get("client_id") or "").strip()
    if not cid:
        raise ValueError("缺少 Google OAuth 客户端凭据 (desktop_oauth.local.json)")
    st = state or secrets.token_urlsafe(24)
    params = {
        "client_id": cid,
        "redirect_uri": redirect_uri,
        "response_type": "code",
        "scope": DRIVE_SCOPE,
        "access_type": "offline",
        "include_granted_scopes": "true",
        "prompt": "consent",
        "state": st,
    }
    if code_challenge:
        params["code_challenge"] = code_challenge
        params["code_challenge_method"] = "S256"
    else:
        _pending_states[st] = {"redirect_uri": redirect_uri, "code_verifier": ""}
    return f"{GOOGLE_AUTH_URL}?{urlencode(params)}"


def complete_oauth_callback(
    code: str,
    state: str,
    fallback_redirect_uri: str,
    code_verifier: str = "",
) -> Dict[str, Any]:
    pending = _pending_states.pop(state, {})
    redirect_uri = pending.get("redirect_uri") or fallback_redirect_uri
    verifier = code_verifier or pending.get("code_verifier") or ""

    d = load_oauth_data()
    cid = (d.get("client_id") or "").strip()
    csec = (d.get("client_secret") or "").strip()
    if not cid:
        raise ValueError("缺少 Google OAuth client_id")

    payload: Dict[str, str] = {
        "code": code,
        "client_id": cid,
        "redirect_uri": redirect_uri,
        "grant_type": "authorization_code",
    }
    if csec:
        payload["client_secret"] = csec
    if verifier:
        payload["code_verifier"] = verifier

    r = requests.post(GOOGLE_TOKEN_URL, data=payload, timeout=18)
    if r.status_code != 200:
        raise ValueError(f"换取 Google Token 失败 ({r.status_code}): {r.text[:260]}")
    tok = r.json()
    access_token = str(tok.get("access_token") or "")
    refresh_token = str(tok.get("refresh_token") or d.get("refresh_token") or "")
    expires_in = int(tok.get("expires_in") or 3600)

    email = d.get("account_email") or ""
    name = d.get("account_name") or ""
    photo = d.get("account_photo") or ""
    if access_token:
        try:
            ar = requests.get(
                GOOGLE_ABOUT_URL,
                headers={"Authorization": f"Bearer {access_token}"},
                timeout=12,
            )
            if ar.status_code == 200:
                u = ar.json().get("user") or {}
                email = str(u.get("emailAddress") or email)
                name = str(u.get("displayName") or name)
                photo = str(u.get("photoLink") or photo)
        except Exception:
            pass

    saved = save_oauth_data(
        {
            "access_token": access_token,
            "refresh_token": refresh_token,
            "expires_at": int(time.time()) + max(60, expires_in - 60),
            "account_email": email,
            "account_name": name,
            "account_photo": photo,
        }
    )

    # Immediately locate or initialize CloudTune_Music root folder so PC & Android share it seamlessly
    try:
        ensure_cloud_root()
    except Exception:
        pass

    _emit_event("gdrive_update")
    return saved


def start_desktop_pkce_login(open_browser: bool = True) -> Dict[str, Any]:
    """
    Standard Desktop OAuth 2.0 (PKCE + ephemeral http://127.0.0.1 loopback listener + system browser).
    Strictly requests drive.file scope so friends using the bundled EXE can sign in with one click.
    """
    global _active_loopback_server
    d = load_oauth_data()
    if not d.get("client_id"):
        raise ValueError("未找到内置或本地 Google Drive OAuth 客户端配置 (desktop_oauth.local.json)")

    with _login_lock:
        if _active_loopback_server is not None:
            try:
                _active_loopback_server.shutdown()
                _active_loopback_server.server_close()
            except Exception:
                pass
            _active_loopback_server = None

    code_verifier, code_challenge = _make_pkce_pair()
    state = secrets.token_urlsafe(24)
    done_evt = threading.Event()

    class _LoopbackHandler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def do_GET(self) -> None:
            parsed = urlparse(self.path)
            if parsed.path not in ("/callback", "/"):
                self.send_response(404)
                self.end_headers()
                return
            qs = parse_qs(parsed.query)
            err = (qs.get("error") or [""])[0]
            code = (qs.get("code") or [""])[0]
            got_state = (qs.get("state") or [""])[0]

            if err:
                msg = f"授权已取消或被拒绝：{err}"
                with _login_lock:
                    _login_session.update({"status": "error", "message": msg, "updated_at": time.time()})
                _emit_event("gdrive_update")
                self._send_html(
                    f"<h2 style='color:#f87171'>Google Drive 授权未完成</h2><p>{err}</p><p style='color:#94a3b8'>可关闭此页面返回云韵音乐。</p>",
                    400,
                )
                done_evt.set()
                return

            if not code or got_state != state:
                msg = "授权回调校验失败（state 不匹配或缺少 code）"
                with _login_lock:
                    _login_session.update({"status": "error", "message": msg, "updated_at": time.time()})
                _emit_event("gdrive_update")
                self._send_html(f"<h2 style='color:#f87171'>授权校验失败</h2><p>{msg}</p>", 400)
                done_evt.set()
                return

            try:
                redirect_uri = f"http://127.0.0.1:{self.server.server_port}/callback"
                saved = complete_oauth_callback(
                    code=code,
                    state=got_state,
                    fallback_redirect_uri=redirect_uri,
                    code_verifier=code_verifier,
                )
                who = saved.get("account_email") or saved.get("account_name") or "Google 账号"
                with _login_lock:
                    _login_session.update(
                        {
                            "status": "success",
                            "message": f"已登录：{who}",
                            "updated_at": time.time(),
                        }
                    )
                _emit_event("gdrive_update")
                self._send_html(
                    "<h2 style='color:#4ade80'>✓ 云韵音乐 · Google Drive 一键登录成功</h2>"
                    f"<p style='font-size:15px'>已绑定账号：<b>{who}</b></p>"
                    "<p style='color:#94a3b8'>权限范围已安全限定为 <code>drive.file</code>，现在可关闭此标签页返回云韵音乐桌面端，自由上传或下载 <b>CloudTune_Music</b> 无损曲库！</p>"
                    "<script>setTimeout(function(){ try{ window.close(); }catch(e){} }, 1800);</script>",
                    200,
                )
            except Exception as exc:
                with _login_lock:
                    _login_session.update({"status": "error", "message": str(exc), "updated_at": time.time()})
                _emit_event("gdrive_update")
                self._send_html(f"<h2 style='color:#f87171'>授权失败</h2><p>{exc}</p>", 400)
            finally:
                done_evt.set()

        def _send_html(self, body_html: str, status: int = 200) -> None:
            page = (
                "<!doctype html><html><head><meta charset='utf-8'><title>云韵音乐 · Google Drive 授权</title></head>"
                "<body style='margin:0;min-height:100vh;display:grid;place-items:center;background:#0b0c10;color:#f1f5f9;"
                "font-family:\"Microsoft YaHei UI\",\"Segoe UI\",sans-serif'>"
                f"<div style='max-width:480px;padding:32px 36px;border-radius:18px;background:#14161f;border:1px solid rgba(255,255,255,0.12);text-align:center;line-height:1.7'>{body_html}</div>"
                "</body></html>"
            ).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(page)))
            self.end_headers()
            self.wfile.write(page)

    httpd = ThreadingHTTPServer(("127.0.0.1", 0), _LoopbackHandler)
    ephemeral_port = int(httpd.server_address[1])
    redirect_uri = f"http://127.0.0.1:{ephemeral_port}/callback"
    _pending_states[state] = {"redirect_uri": redirect_uri, "code_verifier": code_verifier}
    auth_url = build_auth_url(redirect_uri=redirect_uri, code_challenge=code_challenge, state=state)

    with _login_lock:
        _active_loopback_server = httpd
        _login_session.update(
            {
                "status": "waiting",
                "message": "已在默认浏览器打开 Google 登录页，请完成授权...",
                "auth_url": auth_url,
                "updated_at": time.time(),
            }
        )

    def _serve_and_cleanup() -> None:
        global _active_loopback_server
        try:
            serve_th = threading.Thread(target=httpd.serve_forever, kwargs={"poll_interval": 0.25}, daemon=True)
            serve_th.start()
            completed = done_evt.wait(timeout=180.0)
            if not completed:
                with _login_lock:
                    if _login_session.get("status") == "waiting":
                        _login_session.update(
                            {
                                "status": "error",
                                "message": "授权超时（3 分钟内未完成），请重新点击登录",
                                "updated_at": time.time(),
                            }
                        )
                _emit_event("gdrive_update")
            time.sleep(0.6)
        finally:
            try:
                httpd.shutdown()
                httpd.server_close()
            except Exception:
                pass
            with _login_lock:
                if _active_loopback_server is httpd:
                    _active_loopback_server = None

    threading.Thread(target=_serve_and_cleanup, daemon=True).start()

    if open_browser:
        try:
            webbrowser.open(auth_url)
        except Exception:
            pass

    _emit_event("gdrive_update")
    return {
        "ok": True,
        "auth_url": auth_url,
        "loopback_port": ephemeral_port,
        "scope": DRIVE_SCOPE,
    }


def refresh_access_token_if_needed(force: bool = False) -> Dict[str, Any]:
    d = load_oauth_data()
    now = int(time.time())
    if not force and d.get("access_token") and int(d.get("expires_at") or 0) > now + 150:
        return d
    if not d.get("client_id") or not d.get("refresh_token"):
        return d
    payload = {
        "client_id": d["client_id"],
        "refresh_token": d["refresh_token"],
        "grant_type": "refresh_token",
    }
    if d.get("client_secret"):
        payload["client_secret"] = d["client_secret"]
    try:
        r = requests.post(GOOGLE_TOKEN_URL, data=payload, timeout=15)
        if r.status_code == 200:
            tok = r.json()
            access = str(tok.get("access_token") or "")
            expires_in = int(tok.get("expires_in") or 3600)
            if access:
                d = save_oauth_data(
                    {
                        "access_token": access,
                        "expires_at": now + max(60, expires_in - 60),
                    }
                )
        elif r.status_code in (400, 401) and "invalid_grant" in (r.text or "").lower():
            clear_oauth_tokens()
            d = load_oauth_data()
    except Exception:
        pass
    return d


def get_valid_access_token() -> str:
    d = refresh_access_token_if_needed()
    token = (d.get("access_token") or "").strip()
    if not token:
        raise ValueError("尚未登录 Google Drive 或授权已过期，请先点击「一键登录 Google Drive」")
    return token


# ----------------- Google Drive v3 CloudTune_Music API Client -----------------


def _escape_drive_q(s: str) -> str:
    return (s or "").replace("\\", "\\\\").replace("'", "\\'")


def _drive_request(
    method: str,
    url: str,
    *,
    params: Optional[Dict[str, Any]] = None,
    json_body: Optional[Dict[str, Any]] = None,
    headers: Optional[Dict[str, str]] = None,
    data: Any = None,
    stream: bool = False,
    timeout: int = 30,
) -> requests.Response:
    token = get_valid_access_token()
    hdrs = {"Authorization": f"Bearer {token}", **(headers or {})}
    r = requests.request(method, url, params=params, json=json_body, headers=hdrs, data=data, stream=stream, timeout=timeout)
    if r.status_code == 401:
        refreshed = refresh_access_token_if_needed(force=True)
        new_tok = (refreshed.get("access_token") or "").strip()
        if new_tok:
            hdrs["Authorization"] = f"Bearer {new_tok}"
            r = requests.request(method, url, params=params, json=json_body, headers=hdrs, data=data, stream=stream, timeout=timeout)
    return r


def ensure_cloud_root() -> str:
    d = load_oauth_data()
    cached_id = (d.get("root_folder_id") or "").strip()
    root_name = (d.get("root_folder_name") or CLOUD_ROOT_NAME).strip() or CLOUD_ROOT_NAME

    if cached_id:
        r = _drive_request("GET", f"{GOOGLE_FILES_URL}/{cached_id}", params={"fields": "id,name,trashed"})
        if r.status_code == 200 and not r.json().get("trashed"):
            _folder_cache["__ROOT__"] = cached_id
            return cached_id

    q = (
        f"name = '{_escape_drive_q(root_name)}' "
        "and mimeType = 'application/vnd.google-apps.folder' and trashed = false"
    )
    r = _drive_request(
        "GET",
        GOOGLE_FILES_URL,
        params={"q": q, "fields": "files(id,name)", "pageSize": 5, "spaces": "drive"},
    )
    if r.status_code == 200:
        files = r.json().get("files") or []
        if files:
            fid = str(files[0]["id"])
            save_oauth_data({"root_folder_id": fid, "root_folder_name": root_name})
            _folder_cache["__ROOT__"] = fid
            return fid

    cr = _drive_request(
        "POST",
        GOOGLE_FILES_URL,
        params={"fields": "id,name"},
        json_body={"name": root_name, "mimeType": "application/vnd.google-apps.folder"},
    )
    if cr.status_code not in (200, 201):
        raise ValueError(f"创建云盘根目录 {root_name} 失败 ({cr.status_code}): {cr.text[:220]}")
    fid = str(cr.json()["id"])
    save_oauth_data({"root_folder_id": fid, "root_folder_name": root_name})
    _folder_cache["__ROOT__"] = fid
    return fid


def ensure_cloud_subfolder(folder_name: str, parent_id: Optional[str] = None) -> str:
    root_id = parent_id or ensure_cloud_root()
    clean = (folder_name or "").strip().strip("/\\")
    if not clean or clean.lower() in ("all", "全部", "library", "default", "默认", CLOUD_ROOT_NAME.lower()):
        return root_id

    # Support nested paths like "华语流行/周杰伦"
    cur_parent = root_id
    for segment in [s.strip() for s in clean.replace("\\", "/").split("/") if s.strip()]:
        cache_key = f"{cur_parent}/{segment.lower()}"
        if cache_key in _folder_cache:
            cur_parent = _folder_cache[cache_key]
            continue
        q = (
            f"'{_escape_drive_q(cur_parent)}' in parents "
            f"and name = '{_escape_drive_q(segment)}' "
            "and mimeType = 'application/vnd.google-apps.folder' and trashed = false"
        )
        r = _drive_request("GET", GOOGLE_FILES_URL, params={"q": q, "fields": "files(id,name)", "pageSize": 5})
        if r.status_code == 200 and (r.json().get("files") or []):
            fid = str(r.json()["files"][0]["id"])
            _folder_cache[cache_key] = fid
            cur_parent = fid
            continue
        cr = _drive_request(
            "POST",
            GOOGLE_FILES_URL,
            params={"fields": "id,name"},
            json_body={
                "name": segment,
                "mimeType": "application/vnd.google-apps.folder",
                "parents": [cur_parent],
            },
        )
        if cr.status_code not in (200, 201):
            raise ValueError(f"创建云盘子目录「{segment}」失败 ({cr.status_code}): {cr.text[:200]}")
        fid = str(cr.json()["id"])
        _folder_cache[cache_key] = fid
        cur_parent = fid
    return cur_parent


def _list_folder_children(folder_id: str) -> List[Dict[str, Any]]:
    items: List[Dict[str, Any]] = []
    page_token = ""
    while True:
        params: Dict[str, Any] = {
            "q": f"'{_escape_drive_q(folder_id)}' in parents and trashed = false",
            "fields": "nextPageToken,files(id,name,mimeType,size,modifiedTime,parents)",
            "pageSize": 200,
            "orderBy": "folder,name",
        }
        if page_token:
            params["pageToken"] = page_token
        r = _drive_request("GET", GOOGLE_FILES_URL, params=params, timeout=25)
        if r.status_code != 200:
            raise ValueError(f"读取 Google Drive 目录失败 ({r.status_code}): {r.text[:220]}")
        body = r.json()
        items.extend(body.get("files") or [])
        page_token = str(body.get("nextPageToken") or "")
        if not page_token or len(items) >= 2000:
            break
    return items


def list_cloud_library(folder_id: str = "", recursive: bool = True) -> Dict[str, Any]:
    """Browse CloudTune_Music folders and audio tracks, cross-referencing local DB sync status."""
    from . import db

    root_id = ensure_cloud_root()
    target_id = (folder_id or "").strip() or root_id

    local_tracks = db.list_tracks()
    local_by_name: Dict[str, Dict[str, Any]] = {}
    local_by_stem: Dict[str, Dict[str, Any]] = {}
    for t in local_tracks:
        fn = (t.get("file_name") or "").lower()
        if fn:
            local_by_name[fn] = t
            local_by_stem[Path(fn).stem.lower()] = t

    folders: List[Dict[str, Any]] = []
    audio_files: List[Dict[str, Any]] = []

    def _collect(fid: str, rel_folder: str, depth: int) -> None:
        children = _list_folder_children(fid)
        for item in children:
            mime = str(item.get("mimeType") or "")
            name = str(item.get("name") or "")
            if mime == "application/vnd.google-apps.folder":
                sub_rel = f"{rel_folder}/{name}" if rel_folder else name
                folders.append(
                    {
                        "id": item["id"],
                        "name": name,
                        "path": sub_rel,
                        "parent_id": fid,
                        "modified_time": item.get("modifiedTime") or "",
                    }
                )
                if recursive and depth < 3:
                    _collect(str(item["id"]), sub_rel, depth + 1)
            else:
                ext = Path(name).suffix.lower()
                if ext not in AUDIO_EXTS:
                    continue
                matched = local_by_name.get(name.lower()) or local_by_stem.get(Path(name).stem.lower())
                audio_files.append(
                    {
                        "id": item["id"],
                        "name": name,
                        "title": Path(name).stem,
                        "ext": ext.lstrip(".").upper(),
                        "is_lossless": ext in (".flac", ".wav", ".alac", ".ape"),
                        "size": int(item.get("size") or 0),
                        "mime_type": mime or "audio/mpeg",
                        "modified_time": item.get("modifiedTime") or "",
                        "folder_id": fid,
                        "folder_name": rel_folder or CLOUD_ROOT_NAME,
                        "local_synced": matched is not None,
                        "local_track_id": matched["id"] if matched else None,
                        "stream_url": f"/api/gdrive/stream/{item['id']}",
                    }
                )

    _collect(target_id, "", 0)
    return {
        "root_id": root_id,
        "root_name": CLOUD_ROOT_NAME,
        "current_folder_id": target_id,
        "folders": folders,
        "files": audio_files,
        "total_files": len(audio_files),
        "total_size": sum(int(x.get("size") or 0) for x in audio_files),
    }


def _find_existing_cloud_file(parent_id: str, file_name: str) -> Optional[Dict[str, Any]]:
    q = f"'{_escape_drive_q(parent_id)}' in parents and name = '{_escape_drive_q(file_name)}' and trashed = false"
    r = _drive_request("GET", GOOGLE_FILES_URL, params={"q": q, "fields": "files(id,name,size)", "pageSize": 3})
    if r.status_code == 200 and (r.json().get("files") or []):
        return r.json()["files"][0]
    return None


def upload_file_resumable(
    local_path: Path,
    folder_name: str = "",
    progress_cb: Optional[Callable[[int, int, str], None]] = None,
) -> Dict[str, Any]:
    """Upload a local audio file (and sidecar .lrc if present) to Google Drive CloudTune_Music via resumable chunks."""
    if not local_path.exists() or not local_path.is_file():
        raise FileNotFoundError(f"本地文件不存在：{local_path}")

    parent_id = ensure_cloud_subfolder(folder_name)
    file_size = local_path.stat().st_size
    file_name = local_path.name

    existing = _find_existing_cloud_file(parent_id, file_name)
    if existing and int(existing.get("size") or 0) == file_size:
        if progress_cb:
            progress_cb(file_size, file_size, "云盘已存在同名原文件（跳过重复上传）")
        return {"id": existing["id"], "name": file_name, "skipped": True, "size": file_size}

    from . import media

    mime = media.guess_audio_mime(local_path)
    init_headers = {
        "X-Upload-Content-Type": mime,
        "X-Upload-Content-Length": str(file_size),
        "Content-Type": "application/json; charset=UTF-8",
    }
    meta_body = {"name": file_name, "parents": [parent_id]}
    if existing:
        # Update existing file content in-place if size changed
        init_resp = _drive_request(
            "PATCH",
            f"{GOOGLE_UPLOAD_URL}/{existing['id']}",
            params={"uploadType": "resumable"},
            headers=init_headers,
            json_body={"name": file_name},
            timeout=25,
        )
    else:
        init_resp = _drive_request(
            "POST",
            GOOGLE_UPLOAD_URL,
            params={"uploadType": "resumable"},
            headers=init_headers,
            json_body=meta_body,
            timeout=25,
        )
    if init_resp.status_code not in (200, 201):
        raise ValueError(f"初始化云盘分块上传失败 ({init_resp.status_code}): {init_resp.text[:220]}")

    upload_uri = init_resp.headers.get("Location")
    if not upload_uri:
        raise ValueError("Google Drive 未返回 resumable Location URL")

    chunk_size = 2 * 1024 * 1024  # 2 MiB chunks
    uploaded = 0
    file_id = ""

    with local_path.open("rb") as fp:
        while uploaded < file_size:
            chunk = fp.read(chunk_size)
            if not chunk:
                break
            end = uploaded + len(chunk) - 1
            put_headers = {
                "Content-Length": str(len(chunk)),
                "Content-Range": f"bytes {uploaded}-{end}/{file_size}",
                "Content-Type": mime,
            }
            resp = requests.put(upload_uri, headers=put_headers, data=chunk, timeout=90)
            if resp.status_code in (200, 201):
                uploaded = file_size
                file_id = str((resp.json() or {}).get("id") or "")
                if progress_cb:
                    progress_cb(uploaded, file_size, "上传完成")
                break
            if resp.status_code == 308:
                uploaded = end + 1
                if progress_cb:
                    progress_cb(uploaded, file_size, "正在分块直传 Google Drive")
                continue
            raise ValueError(f"分块上传失败 ({resp.status_code}): {resp.text[:220]}")

    # Also upload sidecar .lrc if present next to audio file so phone gets synced lyrics automatically
    sidecar_lrc = local_path.with_suffix(".lrc")
    if sidecar_lrc.exists() and sidecar_lrc.stat().st_size > 0:
        try:
            lrc_bytes = sidecar_lrc.read_bytes()
            lrc_existing = _find_existing_cloud_file(parent_id, sidecar_lrc.name)
            if not lrc_existing:
                lrc_init = _drive_request(
                    "POST",
                    GOOGLE_UPLOAD_URL,
                    params={"uploadType": "resumable"},
                    headers={
                        "X-Upload-Content-Type": "text/plain; charset=utf-8",
                        "X-Upload-Content-Length": str(len(lrc_bytes)),
                        "Content-Type": "application/json; charset=UTF-8",
                    },
                    json_body={"name": sidecar_lrc.name, "parents": [parent_id]},
                    timeout=15,
                )
                lrc_loc = lrc_init.headers.get("Location")
                if lrc_loc:
                    requests.put(
                        lrc_loc,
                        headers={
                            "Content-Length": str(len(lrc_bytes)),
                            "Content-Range": f"bytes 0-{len(lrc_bytes) - 1}/{len(lrc_bytes)}",
                            "Content-Type": "text/plain; charset=utf-8",
                        },
                        data=lrc_bytes,
                        timeout=20,
                    )
        except Exception:
            pass

    return {"id": file_id, "name": file_name, "skipped": False, "size": file_size}


def download_cloud_file_to_library(
    file_id: str,
    file_name: str = "",
    folder_name: str = "",
    progress_cb: Optional[Callable[[int, int, str], None]] = None,
) -> Dict[str, Any]:
    """Download an audio file from Google Drive CloudTune_Music into local Library/ and index it."""
    from . import media

    meta_r = _drive_request("GET", f"{GOOGLE_FILES_URL}/{file_id}", params={"fields": "id,name,size,parents"})
    if meta_r.status_code != 200:
        raise ValueError(f"获取云盘文件信息失败 ({meta_r.status_code})")
    meta = meta_r.json()
    real_name = Path(file_name or meta.get("name") or f"{file_id}.flac").name
    total_size = int(meta.get("size") or 0)
    ext = Path(real_name).suffix.lower()
    if ext not in AUDIO_EXTS:
        raise ValueError(f"不支持的云盘音频格式：{real_name}")

    # Check if sidecar .lrc exists in same cloud folder
    sidecar_lrc_text = ""
    parents = meta.get("parents") or []
    if parents:
        try:
            lrc_info = _find_existing_cloud_file(str(parents[0]), f"{Path(real_name).stem}.lrc")
            if lrc_info:
                lr = _drive_request("GET", f"{GOOGLE_FILES_URL}/{lrc_info['id']}", params={"alt": "media"}, timeout=20)
                if lr.status_code == 200:
                    sidecar_lrc_text = lr.content.decode("utf-8", errors="ignore")
        except Exception:
            pass

    tmp_root = DATA_DIR / "upload_tmp"
    tmp_root.mkdir(parents=True, exist_ok=True)
    tmp_path = tmp_root / f"gd_dl_{uuid.uuid4().hex[:10]}{ext}"

    dl_resp = _drive_request("GET", f"{GOOGLE_FILES_URL}/{file_id}", params={"alt": "media"}, stream=True, timeout=60)
    if dl_resp.status_code != 200:
        raise ValueError(f"下载云盘文件失败 ({dl_resp.status_code})")

    loaded = 0
    try:
        with tmp_path.open("wb") as fp:
            for chunk in dl_resp.iter_content(chunk_size=512 * 1024):
                if not chunk:
                    continue
                fp.write(chunk)
                loaded += len(chunk)
                if progress_cb:
                    progress_cb(loaded, max(total_size, loaded), "正在从云盘下载无损音频")
        if progress_cb:
            progress_cb(loaded, max(total_size, loaded), "正在解析标签、封面并写入本地曲库")
        res = media.ingest_uploaded_file(
            tmp_path=tmp_path,
            orig_name=real_name,
            folder_name=folder_name,
            replace_lower=True,
            dest_mode="library",
            sidecar_lrc_text=sidecar_lrc_text,
            replace_strategy="keep_hide",
        )
        return res
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise


def open_cloud_audio_stream(file_id: str, range_header: str = "") -> requests.Response:
    """Open a streaming HTTP response from Google Drive with Range support for instant playback."""
    hdrs: Dict[str, str] = {}
    if range_header:
        hdrs["Range"] = range_header
    r = _drive_request(
        "GET",
        f"{GOOGLE_FILES_URL}/{file_id}",
        params={"alt": "media"},
        headers=hdrs,
        stream=True,
        timeout=30,
    )
    if r.status_code not in (200, 206):
        raise ValueError(f"云盘流式播放失败 ({r.status_code})")
    return r


def trash_cloud_file(file_id: str) -> bool:
    r = _drive_request("PATCH", f"{GOOGLE_FILES_URL}/{file_id}", json_body={"trashed": True})
    return r.status_code in (200, 204)


# ----------------- Background Cloud Upload / Download Transfer Queue -----------------


class CloudTransferQueue:
    """Sequential background worker executing Google Drive upload & download tasks with live progress."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._tasks: Dict[str, Dict[str, Any]] = {}
        self._order: Deque[str] = collections.deque(maxlen=200)
        self._q: "queue.Queue[str]" = queue.Queue()
        self._worker_started = False

    def _ensure_worker(self) -> None:
        with self._lock:
            if self._worker_started:
                return
            self._worker_started = True
        threading.Thread(target=self._run_loop, daemon=True).start()

    def _add_task(self, task: Dict[str, Any]) -> Dict[str, Any]:
        self._ensure_worker()
        tid = task["id"]
        with self._lock:
            self._tasks[tid] = task
            self._order.appendleft(tid)
        self._q.put(tid)
        _emit_event("gdrive_update")
        return dict(task)

    def enqueue_upload_tracks(self, track_ids: List[int], folder_name: str = "") -> List[Dict[str, Any]]:
        from . import db

        created: List[Dict[str, Any]] = []
        for track_id in track_ids:
            t = db.get_track(int(track_id))
            if not t:
                continue
            fp = db.resolve_track_path(t)
            if not fp.exists():
                continue
            target_folder = folder_name.strip() or t.get("folder_name") or ""
            task = {
                "id": uuid.uuid4().hex[:10],
                "direction": "upload",
                "title": t.get("title") or fp.name,
                "artist": t.get("artist") or "",
                "file_name": fp.name,
                "local_path": str(fp),
                "folder_name": target_folder,
                "track_id": t["id"],
                "cloud_file_id": "",
                "status": "queued",
                "loaded_bytes": 0,
                "total_bytes": int(fp.stat().st_size),
                "percent": 0,
                "message": "排队等待上传至 Google Drive",
                "time_str": datetime.now().strftime("%H:%M:%S"),
            }
            created.append(self._add_task(task))
        return created

    def enqueue_upload_folder(self, folder_path: str, cloud_folder_name: str = "") -> List[Dict[str, Any]]:
        root = Path(folder_path).expanduser().resolve()
        if not root.exists() or not root.is_dir():
            raise ValueError("选择的文件夹不存在")
        base_name = cloud_folder_name.strip() or root.name
        created: List[Dict[str, Any]] = []
        for dirpath, dirnames, filenames in os.walk(root):
            cur = Path(dirpath)
            dirnames[:] = [d for d in dirnames if not d.startswith(".") and d.lower() not in ("covers", "lyrics")]
            rel = cur.relative_to(root).as_posix() if cur != root else ""
            sub_target = f"{base_name}/{rel}" if rel else base_name
            for fname in sorted(filenames):
                fp = cur / fname
                if fp.suffix.lower() not in AUDIO_EXTS:
                    continue
                task = {
                    "id": uuid.uuid4().hex[:10],
                    "direction": "upload",
                    "title": fp.stem,
                    "artist": "",
                    "file_name": fp.name,
                    "local_path": str(fp),
                    "folder_name": sub_target,
                    "track_id": None,
                    "cloud_file_id": "",
                    "status": "queued",
                    "loaded_bytes": 0,
                    "total_bytes": int(fp.stat().st_size),
                    "percent": 0,
                    "message": "排队等待上传至 Google Drive",
                    "time_str": datetime.now().strftime("%H:%M:%S"),
                }
                created.append(self._add_task(task))
        return created

    def enqueue_download_files(self, items: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
        created: List[Dict[str, Any]] = []
        for it in items:
            fid = str(it.get("id") or "").strip()
            if not fid:
                continue
            fname = str(it.get("name") or f"{fid}.flac")
            task = {
                "id": uuid.uuid4().hex[:10],
                "direction": "download",
                "title": Path(fname).stem,
                "artist": "",
                "file_name": fname,
                "local_path": "",
                "folder_name": str(it.get("folder_name") or ""),
                "track_id": None,
                "cloud_file_id": fid,
                "status": "queued",
                "loaded_bytes": 0,
                "total_bytes": int(it.get("size") or 0),
                "percent": 0,
                "message": "排队等待从云盘下载回本地",
                "time_str": datetime.now().strftime("%H:%M:%S"),
            }
            created.append(self._add_task(task))
        return created

    def retry_failed(self) -> int:
        count = 0
        with self._lock:
            for tid in list(self._order):
                t = self._tasks.get(tid)
                if t and t.get("status") == "error":
                    t["status"] = "queued"
                    t["percent"] = 0
                    t["loaded_bytes"] = 0
                    t["message"] = "已重新加入队列"
                    self._q.put(tid)
                    count += 1
        if count:
            _emit_event("gdrive_update")
        return count

    def clear_finished(self) -> int:
        removed = 0
        with self._lock:
            keep: List[str] = []
            for tid in list(self._order):
                t = self._tasks.get(tid)
                if t and t.get("status") in ("done", "error"):
                    self._tasks.pop(tid, None)
                    removed += 1
                elif t:
                    keep.append(tid)
            self._order = collections.deque(keep, maxlen=200)
        if removed:
            _emit_event("gdrive_update")
        return removed

    def get_snapshot(self) -> Dict[str, Any]:
        with self._lock:
            items = [dict(self._tasks[tid]) for tid in self._order if tid in self._tasks]
        running = sum(1 for x in items if x["status"] in ("queued", "running"))
        done = sum(1 for x in items if x["status"] == "done")
        failed = sum(1 for x in items if x["status"] == "error")
        return {"items": items[:60], "running": running, "done": done, "failed": failed}

    def _update_task(self, tid: str, **kwargs: Any) -> None:
        with self._lock:
            t = self._tasks.get(tid)
            if not t:
                return
            t.update(kwargs)
            t["time_str"] = datetime.now().strftime("%H:%M:%S")
        _emit_event("gdrive_update")

    def _run_loop(self) -> None:
        while True:
            tid = self._q.get()
            with self._lock:
                task = dict(self._tasks.get(tid) or {})
            if not task or task.get("status") != "queued":
                continue

            self._update_task(tid, status="running", message="正在连接 Google Drive...")

            def _prog(loaded: int, total: int, msg: str) -> None:
                pct = min(99, int(round(loaded * 100.0 / total))) if total > 0 else 0
                self._update_task(tid, loaded_bytes=loaded, total_bytes=total, percent=pct, message=msg)

            try:
                if task["direction"] == "upload":
                    res = upload_file_resumable(
                        local_path=Path(task["local_path"]),
                        folder_name=task.get("folder_name") or "",
                        progress_cb=_prog,
                    )
                    msg = "云盘已存在同名原文件（跳过）" if res.get("skipped") else f"已上传至 CloudTune_Music/{task.get('folder_name') or ''}".rstrip("/")
                    self._update_task(
                        tid,
                        status="done",
                        percent=100,
                        loaded_bytes=task.get("total_bytes") or res.get("size") or 0,
                        cloud_file_id=res.get("id") or "",
                        message=msg,
                    )
                else:
                    res = download_cloud_file_to_library(
                        file_id=task["cloud_file_id"],
                        file_name=task.get("file_name") or "",
                        folder_name=task.get("folder_name") or "",
                        progress_cb=_prog,
                    )
                    self._update_task(
                        tid,
                        status="done",
                        percent=100,
                        track_id=res.get("track_id"),
                        message=res.get("message") or "已下载并入库本地曲库",
                    )
                    _emit_event("library_update")
            except Exception as exc:
                self._update_task(tid, status="error", message=str(exc)[:220])


cloud_queue = CloudTransferQueue()
