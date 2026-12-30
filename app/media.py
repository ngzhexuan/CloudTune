import hashlib
import json
import mimetypes
import os
import re
import shutil
import subprocess
import tempfile
import threading
import time
import zipfile
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from mutagen import File as MutagenFile
from mutagen.flac import FLAC, Picture
from mutagen.id3 import APIC, ID3, TALB, TIT2, TPE1, USLT, ID3NoHeaderError
from mutagen.mp4 import MP4, MP4Cover

from . import db
from .config import AUDIO_EXTS, COVERS_DIR, DATA_DIR, LIBRARY_DIR
from .lyrics import (
    auto_fetch_best_cover,
    auto_fetch_best_lyrics,
    clean_search_term,
    has_synced_timestamps,
    make_bilingual_lrc,
    save_cover_bytes,
    smart_disambiguate_pair,
    write_sidecar_lrc,
)

_SUBPROC_FLAGS = subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0


def _ffmpeg_bin(name: str = "ffmpeg") -> str:
    return shutil.which(name) or name


def sanitize_filename(name: str, max_len: int = 120) -> str:
    s = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", (name or "").strip())
    s = re.sub(r"\s+", " ", s).strip(" .")
    return (s or "Untitled")[:max_len]


def compute_fast_hash(path: Path) -> str:
    """Compute a fast fingerprint for incremental Android APK sync."""
    st = path.stat()
    h = hashlib.sha1()
    h.update(str(st.st_size).encode("ascii"))
    with path.open("rb") as f:
        h.update(f.read(65536))
        if st.st_size > 131072:
            f.seek(max(0, st.st_size - 65536))
            h.update(f.read(65536))
    return h.hexdigest()[:16]


def parse_audio_filename(filename: str, use_online_hint: bool = False) -> Dict[str, str]:
    stem = Path(filename).stem.strip()
    stem = re.sub(r"\s*\(\d{1,2}\)\s*$", "", stem).strip()
    stem = re.sub(r"^[\[\(【]?\s*[Pp]?\d{1,3}\s*[\]\)】\.\-、_\s]+", "", stem).strip()
    cleaned = clean_search_term(stem) or stem

    artist = "未知歌手"
    title = cleaned

    m_book = re.match(r"^(.+?)\s*《([^》]+)》", stem)
    if m_book:
        cand_a = clean_search_term(m_book.group(1))
        cand_t = clean_search_term(m_book.group(2))
        if cand_t:
            return {"title": cand_t, "artist": cand_a or "未知歌手"}

    # Split "A - B": default to "Title - Artist" (standard on Chinese music sites),
    # and auto-disambiguate online when enabled so both "Title - Artist" and "Artist - Title" work!
    parts = re.split(r"\s+[-—–]\s+|\s*-\s*", cleaned, maxsplit=1)
    if len(parts) == 2 and parts[0].strip() and parts[1].strip():
        left, right = parts[0].strip(), parts[1].strip()
        if use_online_hint:
            title, artist = smart_disambiguate_pair(left, right)
        else:
            title, artist = left, right

    return {"title": title or Path(filename).stem, "artist": artist or "未知歌手"}


def guess_audio_mime(path: Path) -> str:
    mapping = {
        ".mp3": "audio/mpeg",
        ".m4a": "audio/mp4",
        ".flac": "audio/flac",
        ".wav": "audio/wav",
        ".ogg": "audio/ogg",
        ".opus": "audio/ogg",
        ".aac": "audio/aac",
        ".wma": "audio/x-ms-wma",
    }
    return mapping.get(path.suffix.lower(), mimetypes.guess_type(str(path))[0] or "audio/mpeg")


def _parse_int_pair(raw: Any, default: int = 0) -> int:
    if isinstance(raw, (list, tuple)) and raw:
        raw = raw[0]
    if isinstance(raw, (list, tuple)) and raw:
        raw = raw[0]
    s = str(raw or "").strip()
    if not s:
        return default
    m = re.match(r"(\d+)", s)
    return int(m.group(1)) if m else default


def _parse_year_str(raw: Any) -> str:
    s = str(raw or "").strip()
    m = re.search(r"(19\d{2}|20\d{2})", s)
    return m.group(1) if m else ""


def _detect_album_version(album: str, folder_name: str = "") -> str:
    """Detect edition/version labels for multi-version albums (e.g. Deluxe, Remastered, Hi-Res, Live)."""
    combined = f"{album} {folder_name}"
    m = re.search(
        r"[\(\[【]([^()\[\]【】]{2,28}?(?:deluxe|remaster\w*|hi-?res|24\s*bit|sacd|vinyl|live|edition|version|限定|典藏|纪念|重制|豪华|现场|黑胶|母带)[^()\[\]【】]*)[\)\]】]",
        combined,
        flags=re.IGNORECASE,
    )
    if m:
        return m.group(1).strip()
    return ""


def read_audio_metadata(path: Path) -> Dict[str, Any]:
    """Read tags, duration, audio specs (sample rate/bit depth/bitrate), full classification tags, lyrics & cover."""
    info: Dict[str, Any] = {
        "title": "",
        "artist": "",
        "album": "",
        "album_artist": "",
        "year": "",
        "genre": "",
        "disc_number": 1,
        "track_number": 0,
        "album_version": "",
        "duration": 0.0,
        "sample_rate": 0,
        "bits_per_sample": 0,
        "bitrate_kbps": 0,
        "lyrics_lrc": "",
        "cover_bytes": None,
    }

    try:
        mf = MutagenFile(str(path))
        if mf is not None:
            minfo = getattr(mf, "info", None)
            if minfo:
                if getattr(minfo, "length", None):
                    info["duration"] = float(minfo.length)
                if getattr(minfo, "sample_rate", None):
                    info["sample_rate"] = int(minfo.sample_rate)
                if getattr(minfo, "bits_per_sample", None):
                    info["bits_per_sample"] = int(minfo.bits_per_sample)
                if getattr(minfo, "bitrate", None):
                    info["bitrate_kbps"] = int(round(float(minfo.bitrate) / 1000.0))
                elif info["duration"] > 0:
                    try:
                        fsize = path.stat().st_size
                        if fsize > 0:
                            info["bitrate_kbps"] = int(round((fsize * 8.0) / info["duration"] / 1000.0))
                    except Exception:
                        pass

            ext = path.suffix.lower()
            def _pick_better_lrc(cur: str, cand: str) -> str:
                c = (cand or "").strip()
                if not c:
                    return cur
                if not cur:
                    return c
                cur_sync = has_synced_timestamps(cur)
                cand_sync = has_synced_timestamps(c)
                if cand_sync and not cur_sync:
                    return c
                if not cand_sync and cur_sync:
                    return cur
                return c if len(c) > len(cur) else cur

            if ext == ".mp3" and mf.tags:
                if "TIT2" in mf.tags:
                    info["title"] = str(mf.tags["TIT2"].text[0]).strip()
                if "TPE1" in mf.tags:
                    info["artist"] = str(mf.tags["TPE1"].text[0]).strip()
                if "TPE2" in mf.tags:
                    info["album_artist"] = str(mf.tags["TPE2"].text[0]).strip()
                if "TALB" in mf.tags:
                    info["album"] = str(mf.tags["TALB"].text[0]).strip()
                for yk in ("TDRC", "TYER", "TDOR"):
                    if yk in mf.tags and mf.tags[yk].text:
                        yr = _parse_year_str(mf.tags[yk].text[0])
                        if yr:
                            info["year"] = yr
                            break
                if "TCON" in mf.tags and mf.tags["TCON"].text:
                    info["genre"] = str(mf.tags["TCON"].text[0]).strip()
                if "TPOS" in mf.tags and mf.tags["TPOS"].text:
                    info["disc_number"] = max(1, _parse_int_pair(mf.tags["TPOS"].text[0], 1))
                if "TRCK" in mf.tags and mf.tags["TRCK"].text:
                    info["track_number"] = max(0, _parse_int_pair(mf.tags["TRCK"].text[0], 0))
                for k, v in mf.tags.items():
                    if k.startswith("USLT"):
                        info["lyrics_lrc"] = _pick_better_lrc(info["lyrics_lrc"], str(getattr(v, "text", "") or ""))
                    elif k.startswith("TXXX") and "LYRIC" in str(getattr(v, "desc", "") or "").upper():
                        txt = "\n".join(str(x) for x in (getattr(v, "text", []) or []))
                        info["lyrics_lrc"] = _pick_better_lrc(info["lyrics_lrc"], txt)
                    elif k.startswith("SYLT") and getattr(v, "text", None):
                        # Convert binary ID3 SYLT (text, ms) entries to standard LRC
                        sylt_lines = []
                        for chunk, ts_val in v.text:
                            c = str(chunk or "").replace("\r", "").replace("\n", " ").strip()
                            if c and isinstance(ts_val, (int, float)):
                                sec = max(0.0, float(ts_val) / 1000.0)
                                mins = int(sec // 60)
                                rem = sec - mins * 60
                                sylt_lines.append(f"[{mins:02d}:{int(rem):02d}.{int(round((rem - int(rem)) * 100)) % 100:02d}]{c}")
                        if sylt_lines:
                            info["lyrics_lrc"] = _pick_better_lrc(info["lyrics_lrc"], "\n".join(sylt_lines))
                    elif k.startswith("APIC") and info["cover_bytes"] is None:
                        info["cover_bytes"] = bytes(v.data)
            elif ext in (".m4a", ".mp4", ".aac") and mf.tags:
                if "\xa9nam" in mf.tags:
                    info["title"] = str(mf.tags["\xa9nam"][0]).strip()
                if "\xa9ART" in mf.tags:
                    info["artist"] = str(mf.tags["\xa9ART"][0]).strip()
                if "aART" in mf.tags:
                    info["album_artist"] = str(mf.tags["aART"][0]).strip()
                if "\xa9alb" in mf.tags:
                    info["album"] = str(mf.tags["\xa9alb"][0]).strip()
                if "\xa9day" in mf.tags:
                    info["year"] = _parse_year_str(mf.tags["\xa9day"][0])
                if "\xa9gen" in mf.tags:
                    info["genre"] = str(mf.tags["\xa9gen"][0]).strip()
                if "disk" in mf.tags and mf.tags["disk"]:
                    info["disc_number"] = max(1, _parse_int_pair(mf.tags["disk"][0], 1))
                if "trkn" in mf.tags and mf.tags["trkn"]:
                    info["track_number"] = max(0, _parse_int_pair(mf.tags["trkn"][0], 0))
                if "\xa9lyr" in mf.tags:
                    info["lyrics_lrc"] = _pick_better_lrc(info["lyrics_lrc"], str(mf.tags["\xa9lyr"][0]))
                for k, v in mf.tags.items():
                    if k.startswith("----:") and "LYRIC" in k.upper() and v:
                        raw_v = v[0]
                        txt = raw_v.decode("utf-8", errors="ignore") if isinstance(raw_v, (bytes, bytearray)) else str(raw_v)
                        info["lyrics_lrc"] = _pick_better_lrc(info["lyrics_lrc"], txt)
                if "covr" in mf.tags and mf.tags["covr"]:
                    info["cover_bytes"] = bytes(mf.tags["covr"][0])
            elif ext == ".flac" and isinstance(mf, FLAC):
                info["title"] = (mf.get("title") or [""])[0].strip()
                info["artist"] = (mf.get("artist") or [""])[0].strip()
                info["album_artist"] = (mf.get("albumartist") or mf.get("album_artist") or [""])[0].strip()
                info["album"] = (mf.get("album") or [""])[0].strip()
                info["year"] = _parse_year_str((mf.get("date") or mf.get("year") or [""])[0])
                info["genre"] = (mf.get("genre") or [""])[0].strip()
                info["disc_number"] = max(1, _parse_int_pair((mf.get("discnumber") or mf.get("disc") or ["1"])[0], 1))
                info["track_number"] = max(0, _parse_int_pair((mf.get("tracknumber") or mf.get("track") or ["0"])[0], 0))
                for lk, lv in (mf.tags or []):
                    kl = str(lk or "").lower()
                    if kl in ("lyrics", "lrc") or "lyric" in kl:
                        info["lyrics_lrc"] = _pick_better_lrc(info["lyrics_lrc"], str(lv or ""))
                if mf.pictures:
                    info["cover_bytes"] = bytes(mf.pictures[0].data)
            elif mf.tags:
                for key_dst, keys in (
                    ("title", ("title",)),
                    ("artist", ("artist", "albumartist")),
                    ("album_artist", ("albumartist", "album_artist")),
                    ("album", ("album",)),
                    ("genre", ("genre",)),
                ):
                    for k in keys:
                        if k in mf.tags and mf.tags[k]:
                            val = mf.tags[k]
                            info[key_dst] = str(val[0] if isinstance(val, list) else val).strip()
                            break
                for yk in ("date", "year"):
                    if yk in mf.tags and mf.tags[yk]:
                        val = mf.tags[yk]
                        yr = _parse_year_str(val[0] if isinstance(val, list) else val)
                        if yr:
                            info["year"] = yr
                            break
                for dk in ("discnumber", "disc"):
                    if dk in mf.tags and mf.tags[dk]:
                        info["disc_number"] = max(1, _parse_int_pair(mf.tags[dk], 1))
                        break
                for tk in ("tracknumber", "track"):
                    if tk in mf.tags and mf.tags[tk]:
                        info["track_number"] = max(0, _parse_int_pair(mf.tags[tk], 0))
                        break
                for k in list(mf.tags.keys()):
                    kl = str(k).lower()
                    if kl in ("lyrics", "lrc") or "lyric" in kl:
                        val = mf.tags[k]
                        txt = str(val[0] if isinstance(val, list) else val)
                        info["lyrics_lrc"] = _pick_better_lrc(info["lyrics_lrc"], txt)
    except Exception:
        pass

    # Fallback duration via ffprobe if needed
    if info["duration"] <= 0 and shutil.which("ffprobe"):
        try:
            res = subprocess.run(
                [_ffmpeg_bin("ffprobe"), "-v", "quiet", "-print_format", "json", "-show_format", str(path)],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=10,
                creationflags=_SUBPROC_FLAGS,
            )
            if res.returncode == 0 and res.stdout.strip():
                info["duration"] = float((json.loads(res.stdout).get("format") or {}).get("duration") or 0)
        except Exception:
            pass

    # Check sidecar .lrc next to audio file (also upgrades plain unsynced embedded lyrics!)
    if not has_synced_timestamps(info["lyrics_lrc"]):
        sidecar = path.with_suffix(".lrc")
        if sidecar.exists():
            for enc in ("utf-8-sig", "utf-8", "gb18030"):
                try:
                    sc_txt = sidecar.read_text(encoding=enc).strip()
                    if has_synced_timestamps(sc_txt) or not info["lyrics_lrc"]:
                        info["lyrics_lrc"] = sc_txt
                    break
                except Exception:
                    continue

    # Infer multi-disc number from folder name like "CD2" / "Disc 2" when tag is missing
    if info["disc_number"] <= 1:
        dm = re.search(r"\b(?:disc|cd)\s*0?(\d{1,2})\b", path.parent.name, flags=re.IGNORECASE)
        if dm:
            info["disc_number"] = max(1, int(dm.group(1)))
    if info["track_number"] <= 0:
        tm = re.match(r"^(?:\d{1,2}[-.])?0?(\d{1,3})[\s._\-]+", path.stem)
        if tm:
            info["track_number"] = int(tm.group(1))
    info["album_version"] = _detect_album_version(info["album"], path.parent.name)

    return info


def get_extra_music_dirs() -> List[str]:
    dirs = db.get_setting("extra_music_dirs", [])
    return [str(d) for d in dirs if str(d).strip()] if isinstance(dirs, list) else []


def set_extra_music_dirs(dirs: List[str]) -> List[str]:
    cleaned: List[str] = []
    seen = set()
    lib_resolved = str(LIBRARY_DIR.resolve()).lower()
    for d in dirs:
        p = Path(d).expanduser()
        if p.exists() and p.is_dir():
            rp = str(p.resolve())
            if rp.lower() not in seen and rp.lower() != lib_resolved:
                seen.add(rp.lower())
                cleaned.append(rp)
    db.set_setting("extra_music_dirs", cleaned)
    return cleaned


_GENRE_ICONS = {
    "华语流行": "🎤",
    "粤语经典": "📻",
    "欧美": "🎸",
    "日韩ACG": "🎧",
    "驾车提神": "🚗",
    "驾车精选": "🚗",
    "纯音乐": "🎹",
    "轻音乐": "🎹",
}


def _ensure_folder_playlist(folder_name: str) -> Optional[int]:
    clean = (folder_name or "").strip()
    if not clean or clean.lower() in ("library", "covers", "lyrics", "cloudtune_music", "music"):
        return None
    for pl in db.list_playlists():
        pname = (pl.get("name") or "").strip()
        if pname == clean or pname.endswith(clean):
            return int(pl["id"])
    icon = _GENRE_ICONS.get(clean, "💿")
    created = db.create_playlist(clean, f"自动同步自「{clean}」分类文件夹", icon)
    return int(created["id"])


def detect_gdrive_music_dirs() -> List[Path]:
    """Automatically detect Google Drive for Desktop streamed CloudTune_Music folders (e.g. G:\\My Drive\\CloudTune_Music)."""
    found: List[Path] = []
    if os.name != "nt":
        return found
    for letter in "GHIJKLMNOPQRSTUVWXYZEF":
        drive = Path(f"{letter}:\\")
        if not drive.exists():
            continue
        for sub in ("My Drive\\CloudTune_Music", "我的云端硬盘\\CloudTune_Music"):
            cand = drive / sub
            if cand.exists() and cand.is_dir():
                found.append(cand.resolve())
                break
    return found


_SCAN_LOCK = threading.Lock()
_SCAN_STATE: Dict[str, Any] = {
    "scanning": False,
    "started_at": 0.0,
    "finished_at": 0.0,
    "duration_ms": 0,
    "scanned": 0,
    "skipped_fast": 0,
    "added": 0,
    "updated": 0,
    "removed": 0,
    "total": 0,
    "roots": [],
    "current_root": "",
}
_BACKFILL_RUNNING = False


def get_scan_status() -> Dict[str, Any]:
    return dict(_SCAN_STATE)


def _fast_walk_audio_files(
    root: Path,
    skip_root_subdirs: bool = False,
) -> List[Tuple[Path, Optional[str], int, float]]:
    """Fast recursive os.scandir traversal avoiding redundant Win32 stat RPCs on local & Google Drive virtual disks."""
    root_res = root.resolve()
    results: List[Tuple[Path, Optional[str], int, float]] = []
    stack: List[Tuple[Path, Optional[str]]] = [(root_res, None)]

    while stack:
        cur_dir, sub_name = stack.pop()
        is_root = cur_dir == root_res
        subdirs: List[Tuple[Path, Optional[str]]] = []
        files_in_dir: List[Tuple[Path, Optional[str], int, float]] = []
        try:
            with os.scandir(cur_dir) as it:
                for entry in it:
                    name = entry.name
                    if name.startswith("."):
                        continue
                    try:
                        if entry.is_dir(follow_symlinks=False):
                            if is_root and skip_root_subdirs and name.lower() in ("covers", "lyrics"):
                                continue
                            subdirs.append((Path(entry.path), name))
                        elif entry.is_file(follow_symlinks=False):
                            dot = name.rfind(".")
                            if dot < 0:
                                continue
                            if name[dot:].lower() not in AUDIO_EXTS:
                                continue
                            st = entry.stat(follow_symlinks=False)
                            files_in_dir.append((Path(entry.path), sub_name, int(st.st_size), float(st.st_mtime)))
                    except OSError:
                        continue
        except OSError:
            continue

        files_in_dir.sort(key=lambda item: item[0].name.lower())
        results.extend(files_in_dir)
        subdirs.sort(key=lambda item: item[0].name.lower(), reverse=True)
        stack.extend(subdirs)

    return results


def backfill_missing_audio_specs(limit: int = 400) -> int:
    """Background lightweight backfill of audio specs & classification tags (album_artist/year/genre/disc) for legacy rows."""
    global _BACKFILL_RUNNING
    if _BACKFILL_RUNNING:
        return 0
    _BACKFILL_RUNNING = True
    filled = 0
    try:
        tracks = db.list_tracks(include_hidden=False)
        for t in tracks:
            if filled >= limit:
                break
            has_specs = int(t.get("sample_rate") or 0) > 0 and int(t.get("bitrate_kbps") or 0) > 0
            has_tags = bool((t.get("album_artist") or "").strip() or (t.get("year") or "").strip() or (t.get("genre") or "").strip())
            if has_specs and has_tags:
                continue
            fp = db.resolve_track_path(t)
            if not fp.exists():
                continue
            try:
                st = fp.stat()
                meta = read_audio_metadata(fp)
                sr = int(meta.get("sample_rate") or 0)
                bits = int(meta.get("bits_per_sample") or 0)
                kbps = int(meta.get("bitrate_kbps") or 0)
                if kbps <= 0 and float(t.get("duration") or 0) > 0 and st.st_size > 0:
                    kbps = int(round((st.st_size * 8.0) / float(t["duration"]) / 1000.0))
                db.update_track(
                    t["id"],
                    sample_rate=sr,
                    bits_per_sample=bits,
                    bitrate_kbps=kbps,
                    file_mtime=float(st.st_mtime),
                    album_artist=meta.get("album_artist") or t.get("album_artist") or "",
                    year=meta.get("year") or t.get("year") or "",
                    genre=meta.get("genre") or t.get("genre") or "",
                    disc_number=int(meta.get("disc_number") or 1),
                    track_number=int(meta.get("track_number") or 0),
                    album_version=meta.get("album_version") or t.get("album_version") or "",
                )
                filled += 1
            except Exception:
                continue
    finally:
        _BACKFILL_RUNNING = False
    return filled


def scan_library_folders(auto_match: bool = True, prune_missing: bool = True) -> Dict[str, Any]:
    """High-speed incremental scan of Library/, Google Drive CloudTune_Music, and user-added folders."""
    if not _SCAN_LOCK.acquire(blocking=False):
        return {**get_scan_status(), "already_running": True}

    t0 = time.perf_counter()
    try:
        LIBRARY_DIR.mkdir(parents=True, exist_ok=True)
        roots: List[Path] = [LIBRARY_DIR.resolve()]
        seen_roots = {str(LIBRARY_DIR.resolve()).lower()}
        gdrive_dirs = detect_gdrive_music_dirs()
        for cand in [Path(d) for d in get_extra_music_dirs()] + gdrive_dirs:
            try:
                if cand.exists() and cand.is_dir():
                    rk = str(cand.resolve()).lower()
                    if rk not in seen_roots:
                        seen_roots.add(rk)
                        roots.append(cand.resolve())
            except OSError:
                continue

        _SCAN_STATE.update(
            {
                "scanning": True,
                "started_at": time.time(),
                "roots": [str(r) for r in roots],
                "current_root": "",
            }
        )

        discovered: List[Tuple[Path, Optional[str], int, float]] = []
        seen_paths = set()
        lib_res = LIBRARY_DIR.resolve()

        for root in roots:
            _SCAN_STATE["current_root"] = str(root)
            entries = _fast_walk_audio_files(root, skip_root_subdirs=(root == lib_res))
            for fp, subfolder_name, fsize, fmtime in entries:
                rpath = str(fp)
                key = rpath.lower()
                if key not in seen_paths:
                    seen_paths.add(key)
                    discovered.append((fp, subfolder_name, fsize, fmtime))

        existing_tracks = db.list_tracks(include_hidden=True)
        existing_by_path: Dict[str, Dict[str, Any]] = {}
        existing_hashes: Dict[str, Dict[str, Any]] = {}
        for t in existing_tracks:
            fp_str = (t.get("full_path") or "").strip()
            p = Path(fp_str) if fp_str else (LIBRARY_DIR / t["file_name"])
            existing_by_path[str(p).lower()] = t
            if t.get("file_hash"):
                existing_hashes[t["file_hash"]] = t

        # Cache playlist lookup in memory so scanning 1000+ tracks never loops SQL queries
        all_pls = db.list_playlists()
        pl_by_name: Dict[str, int] = {}
        auto_folder_pids = set()
        for pl in all_pls:
            pname = (pl.get("name") or "").strip()
            if pname:
                pl_by_name[pname] = int(pl["id"])
            if (pl.get("description") or "").startswith("自动同步自「"):
                auto_folder_pids.add(int(pl["id"]))

        def _ensure_folder_pl_cached(folder_name: Optional[str]) -> Optional[int]:
            clean = (folder_name or "").strip()
            if not clean or clean.lower() in ("library", "covers", "lyrics", "cloudtune_music", "music"):
                return None
            if clean in pl_by_name:
                return pl_by_name[clean]
            for pname, pid in pl_by_name.items():
                if pname.endswith(clean):
                    pl_by_name[clean] = pid
                    return pid
            icon = _GENRE_ICONS.get(clean, "💿")
            created = db.create_playlist(clean, f"自动同步自「{clean}」分类文件夹", icon)
            pid = int(created["id"])
            pl_by_name[clean] = pid
            auto_folder_pids.add(pid)
            return pid

        def _sync_folder_membership(track_obj: Dict[str, Any], target_pid: Optional[int]) -> None:
            if target_pid:
                auto_folder_pids.add(target_pid)
            cur_pids = list(track_obj.get("playlist_ids") or [])
            if target_pid and target_pid not in cur_pids:
                db.add_track_to_playlist(target_pid, track_obj["id"])
                cur_pids.append(target_pid)
            for old_pid in list(cur_pids):
                if old_pid in auto_folder_pids and old_pid != target_pid:
                    db.remove_track_from_playlist(old_pid, track_obj["id"])
                    cur_pids.remove(old_pid)
            track_obj["playlist_ids"] = cur_pids

        added = 0
        updated = 0
        removed = 0
        skipped_fast = 0
        need_spec_backfill = False

        for fp, subfolder_name, fsize, fmtime in discovered:
            key = str(fp).lower()
            folder_pid = _ensure_folder_pl_cached(subfolder_name) if subfolder_name else None

            if key in existing_by_path:
                t = existing_by_path[key]
                old_size = int(t.get("file_size") or 0)
                old_mtime = float(t.get("file_mtime") or 0.0)
                old_hash = (t.get("file_hash") or "").strip()

                # Zero-I/O Fast Path: same path + same size + unchanged mtime (or legacy row with matching size & hash)
                # Avoids opening files on Google Drive virtual disk completely!
                if old_hash and old_size == fsize and (old_mtime <= 0 or abs(old_mtime - fmtime) < 1.5):
                    if old_mtime <= 0 or not t.get("full_path"):
                        db.update_track(t["id"], full_path=str(fp), file_mtime=fmtime)
                        t["file_mtime"] = fmtime
                        t["full_path"] = str(fp)
                    if int(t.get("sample_rate") or 0) <= 0:
                        need_spec_backfill = True
                    existing_hashes[old_hash] = t
                    _sync_folder_membership(t, folder_pid)
                    skipped_fast += 1
                    continue

                # File actually changed on disk -> re-hash & refresh audio specs
                fhash = compute_fast_hash(fp)
                meta_upd = read_audio_metadata(fp)
                db.update_track(
                    t["id"],
                    full_path=str(fp),
                    file_hash=fhash,
                    file_size=fsize,
                    file_mtime=fmtime,
                    duration=round(meta_upd["duration"], 2) if meta_upd["duration"] > 0 else t.get("duration"),
                    sample_rate=meta_upd["sample_rate"],
                    bits_per_sample=meta_upd["bits_per_sample"],
                    bitrate_kbps=meta_upd["bitrate_kbps"],
                )
                t["file_hash"] = fhash
                t["file_size"] = fsize
                t["file_mtime"] = fmtime
                t["full_path"] = str(fp)
                updated += 1
                existing_hashes[fhash] = t
                _sync_folder_membership(t, folder_pid)
                continue

            # Brand new path -> compute fast hash to detect moved/duplicate files
            fhash = compute_fast_hash(fp)
            if fhash in existing_hashes:
                t = existing_hashes[fhash]
                old_p = db.resolve_track_path(t)
                if not old_p.exists():
                    db.update_track(
                        t["id"],
                        full_path=str(fp),
                        file_name=fp.name,
                        file_size=fsize,
                        file_mtime=fmtime,
                        source_info=str(fp.parent),
                    )
                    t["full_path"] = str(fp)
                    t["file_name"] = fp.name
                    t["file_mtime"] = fmtime
                    existing_by_path[key] = t
                    updated += 1
                _sync_folder_membership(t, folder_pid)
                continue

            meta = read_audio_metadata(fp)
            parsed = parse_audio_filename(fp.name, use_online_hint=auto_match and not (meta["title"] and meta["artist"]))
            title = meta["title"] or parsed["title"]
            artist = meta["artist"] or parsed["artist"]
            album = meta["album"]
            duration = round(meta["duration"], 2)
            lyrics_lrc = meta["lyrics_lrc"]
            cover_file = ""
            theme_color = "#c20c0c"

            if meta["cover_bytes"]:
                try:
                    cover_file, theme_color = save_cover_bytes(meta["cover_bytes"], seed_name=fp.name)
                except Exception:
                    pass

            if auto_match:
                if not has_synced_timestamps(lyrics_lrc):
                    had_plain = bool((lyrics_lrc or "").strip())
                    lrc_txt, best = auto_fetch_best_lyrics(title, artist, duration, require_synced=had_plain)
                    if lrc_txt:
                        lyrics_lrc = lrc_txt
                        if best and not album and best.get("album"):
                            album = best["album"]
                else:
                    try:
                        bi_lrc, _ = make_bilingual_lrc(lyrics_lrc)
                        lyrics_lrc = bi_lrc
                    except Exception:
                        pass
                if not cover_file:
                    cov_f, col, cov_alb = auto_fetch_best_cover(title, artist)
                    if cov_f:
                        cover_file = cov_f
                        theme_color = col
                        if cov_alb and not album:
                            album = cov_alb

            track = db.create_track(
                title=title,
                artist=artist,
                album=album,
                album_artist=meta.get("album_artist") or "",
                year=meta.get("year") or "",
                genre=meta.get("genre") or "",
                disc_number=int(meta.get("disc_number") or 1),
                track_number=int(meta.get("track_number") or 0),
                album_version=meta.get("album_version") or "",
                duration=duration,
                file_name=fp.name,
                full_path=str(fp),
                file_hash=fhash,
                file_size=fsize,
                file_mtime=fmtime,
                sample_rate=meta["sample_rate"],
                bits_per_sample=meta["bits_per_sample"],
                bitrate_kbps=meta["bitrate_kbps"],
                mime_type=guess_audio_mime(fp),
                cover_file=cover_file,
                theme_color=theme_color,
                lyrics_lrc=lyrics_lrc,
                source_info=str(fp.parent),
                playlist_ids=[folder_pid] if folder_pid else None,
            )
            if lyrics_lrc:
                write_sidecar_lrc(fp.name, lyrics_lrc, track["id"])
            existing_hashes[fhash] = track
            existing_by_path[key] = track
            added += 1

        if prune_missing:
            # Offline Drive Protection: never prune tracks whose drive/volume (e.g. Google Drive G:\)
            # or CloudTune_Music mount root is currently unmounted/offline!
            online_root_prefixes = [str(r).lower() for r in roots]
            for t in existing_tracks:
                fp_str = (t.get("full_path") or "").strip()
                p = Path(fp_str) if fp_str else (LIBRARY_DIR / t["file_name"])
                k_check = str(p).lower()
                if k_check in seen_paths:
                    continue
                try:
                    if p.anchor and not Path(p.anchor).exists():
                        continue
                    # If track belongs to an external/cloud folder not among currently mounted roots, skip pruning
                    if fp_str and not any(k_check.startswith(pref) for pref in online_root_prefixes):
                        if "cloudtune_music" in k_check or not p.parent.exists():
                            continue
                    if not p.exists():
                        db.delete_track(t["id"])
                        removed += 1
                except OSError:
                    continue

        if need_spec_backfill:
            threading.Thread(target=backfill_missing_audio_specs, daemon=True).start()

        duration_ms = int((time.perf_counter() - t0) * 1000)
        total = db.get_stats()["tracks"]
        res = {
            "scanned": len(discovered),
            "skipped_fast": skipped_fast,
            "added": added,
            "updated": updated,
            "removed": removed,
            "total": total,
            "duration_ms": duration_ms,
            "roots": [str(r) for r in roots],
        }
        _SCAN_STATE.update(
            {
                **res,
                "scanning": False,
                "finished_at": time.time(),
                "current_root": "",
            }
        )
        return res
    finally:
        _SCAN_STATE["scanning"] = False
        _SCAN_STATE["current_root"] = ""
        _SCAN_LOCK.release()


def embed_tags(
    audio_path: Path,
    title: str,
    artist: str,
    album: str = "",
    cover_file: str = "",
    lyrics_lrc: str = "",
) -> None:
    ext = audio_path.suffix.lower()
    cover_bytes: Optional[bytes] = None
    if cover_file:
        cp = COVERS_DIR / cover_file
        if cp.exists():
            cover_bytes = cp.read_bytes()

    try:
        if ext in (".m4a", ".mp4", ".aac"):
            mp4 = MP4(str(audio_path))
            mp4["\xa9nam"] = [title]
            mp4["\xa9ART"] = [artist]
            if album:
                mp4["\xa9alb"] = [album]
            if lyrics_lrc:
                mp4["\xa9lyr"] = [lyrics_lrc]
            if cover_bytes:
                mp4["covr"] = [MP4Cover(cover_bytes, imageformat=MP4Cover.FORMAT_JPEG)]
            mp4.save()
        elif ext == ".mp3":
            try:
                tags = ID3(str(audio_path))
            except ID3NoHeaderError:
                tags = ID3()
            tags.delall("TIT2")
            tags.delall("TPE1")
            tags.delall("TALB")
            tags.add(TIT2(encoding=3, text=title))
            tags.add(TPE1(encoding=3, text=artist))
            if album:
                tags.add(TALB(encoding=3, text=album))
            if lyrics_lrc:
                tags.delall("USLT")
                tags.add(USLT(encoding=3, lang="zho", desc="", text=lyrics_lrc))
            if cover_bytes:
                tags.delall("APIC")
                tags.add(APIC(encoding=3, mime="image/jpeg", type=3, desc="Cover", data=cover_bytes))
            tags.save(str(audio_path))
        elif ext == ".flac":
            fl = FLAC(str(audio_path))
            fl["title"] = title
            fl["artist"] = artist
            if album:
                fl["album"] = album
            if lyrics_lrc:
                fl["lyrics"] = lyrics_lrc
            if cover_bytes:
                fl.clear_pictures()
                pic = Picture()
                pic.type = 3
                pic.mime = "image/jpeg"
                pic.data = cover_bytes
                fl.add_picture(pic)
            fl.save()
    except Exception:
        pass


def inspect_audio_quality(path: Path) -> Dict[str, Any]:
    """Inspect real acoustic specs (format, sample rate, bit depth, bitrate) and compute a monotonic quality score."""
    ext = path.suffix.lower()
    is_lossless = ext in (".flac", ".wav")
    sr = 44100
    bits = 16 if is_lossless else 0
    kbps = 0
    size = path.stat().st_size if path.exists() else 0

    try:
        mf = MutagenFile(str(path))
        if mf is not None and getattr(mf, "info", None):
            info = mf.info
            sr = int(getattr(info, "sample_rate", 44100) or 44100)
            if getattr(info, "bits_per_sample", None):
                bits = int(info.bits_per_sample)
            if getattr(info, "bitrate", None):
                kbps = int(round(float(info.bitrate) / 1000.0))
    except Exception:
        pass

    if is_lossless:
        # Lossless always outranks lossy; 24-bit > 16-bit; higher sample rate > lower; higher bitrate > lower
        fmt_bonus = 200 if ext == ".flac" else 0
        score = 100000 + (25000 if bits >= 24 else 0) + min(sr, 192000) // 10 + min(kbps, 5000) + fmt_bonus
        sr_khz = f"{sr / 1000:.1f}".rstrip("0").rstrip(".")
        label = f"{ext[1:].upper()} {bits}bit/{sr_khz}kHz" + (f" ({kbps}kbps)" if kbps > 0 else "")
    else:
        codec_bonus = 1500 if ext in (".m4a", ".opus", ".aac", ".ogg") else 0
        score = 10000 + codec_bonus + min(kbps, 1000) * 10 + min(sr, 48000) // 100
        label = f"{ext[1:].upper()} {kbps}kbps" if kbps > 0 else ext[1:].upper()

    return {
        "ext": ext,
        "is_lossless": is_lossless,
        "sample_rate": sr,
        "bits_per_sample": bits,
        "bitrate_kbps": kbps,
        "size": size,
        "score": score,
        "label": label,
    }


def _norm_match_token(text: str) -> str:
    s = (text or "").strip().lower()
    s = re.sub(r"[\s\-_·•,，.。!！?？'\"“”‘’()（）\[\]【】《》/\\]+", "", s)
    return s


def _extract_version_flags(text: str) -> str:
    s = (text or "").lower()
    flags = []
    for kw in ("live", "现场", "remix", "dj", "伴奏", "instrumental", "纯音乐", "acoustic", "翻唱", "cover"):
        if kw in s:
            flags.append(kw)
    return "|".join(flags)


def find_matching_existing_track(
    title: str,
    artist: str,
    existing_tracks: List[Dict[str, Any]],
) -> Optional[Dict[str, Any]]:
    """Find an existing track representing the same studio/live song for safe higher-quality replacement."""
    nt = _norm_match_token(title)
    na = _norm_match_token(artist)
    vf = _extract_version_flags(title)
    if not nt:
        return None

    best: Optional[Dict[str, Any]] = None
    for t in existing_tracks:
        et = _norm_match_token(t.get("title") or "")
        ea = _norm_match_token(t.get("artist") or "")
        evf = _extract_version_flags(t.get("title") or "")
        if et != nt or evf != vf:
            continue
        # Exact artist match or subset match (e.g. "孙燕姿" vs "孙燕姿 Stefanie Sun")
        if na and ea:
            if na == ea or na in ea or ea in na:
                return t
        if not na or na == "未知歌手" or not ea or ea == "未知歌手":
            best = t
    return best


def compute_relative_path(fp: Path) -> str:
    """Compute a stable relative path (e.g. '华语流行/晴天.flac') against Library, Google Drive, or mounted folders."""
    try:
        rfp = fp.resolve()
        roots = [LIBRARY_DIR.resolve()] + [p.resolve() for p in detect_gdrive_music_dirs()] + [
            Path(d).resolve() for d in get_extra_music_dirs() if Path(d).exists()
        ]
        for r in roots:
            try:
                return rfp.relative_to(r).as_posix()
            except ValueError:
                continue
        if rfp.parent and rfp.parent.name:
            return f"{rfp.parent.name}/{rfp.name}"
        return rfp.name
    except Exception:
        return fp.name


def get_preferred_upload_dir(folder_name: str = "", dest_mode: str = "auto") -> Path:
    """
    Resolve target upload/backup directory:
    - dest_mode == 'library': ALWAYS back up inside the software's own Library/ folder!
    - dest_mode == 'gdrive' or 'auto': prefer mounted Google Drive CloudTune_Music if present, else Library/.
    """
    gdirs = [] if dest_mode == "library" else detect_gdrive_music_dirs()
    base = gdirs[0] if gdirs else LIBRARY_DIR
    clean_sub = sanitize_filename(folder_name or "", max_len=40) if folder_name else ""
    if clean_sub and clean_sub.lower() not in ("all", "全部", "library", "default", "默认"):
        target = base / clean_sub
    elif gdirs:
        target = base / "华语流行"
    else:
        target = base
    target.mkdir(parents=True, exist_ok=True)
    return target


def ingest_uploaded_file(
    tmp_path: Path,
    orig_name: str,
    folder_name: str = "",
    replace_lower: bool = True,
    dest_mode: str = "auto",
    sidecar_lrc_text: str = "",
    replace_strategy: str = "archive",
) -> Dict[str, Any]:
    """
    Smartly ingest an uploaded audio file:
    - Skips exact hash duplicates
    - Compares audio quality against matching existing track:
        * If strictly higher quality and replace_lower=True: backs up old file to Data/replaced_backup/,
          writes clean high-quality file in place, preserves likes/playlists/covers/lyrics, updates DB!
        * If equal/lower quality: safely skips so high-res masters are never overwritten by low-bitrate files!
    - Otherwise saves cleanly into G:\\My Drive\\CloudTune_Music\\<folder> (or Library\\) and indexes with cover & lyrics!
    """
    ext = Path(orig_name).suffix.lower()
    if ext not in AUDIO_EXTS:
        tmp_path.unlink(missing_ok=True)
        return {"status": "unsupported", "file": orig_name, "message": "不支持的音频格式"}

    existing_tracks = db.list_tracks(include_hidden=True)
    new_hash = compute_fast_hash(tmp_path)
    for t in existing_tracks:
        if t.get("file_hash") == new_hash:
            tmp_path.unlink(missing_ok=True)
            return {
                "status": "skipped_dup",
                "file": orig_name,
                "title": t.get("title") or orig_name,
                "message": "曲库已存在完全相同文件",
            }

    meta = read_audio_metadata(tmp_path)
    parsed = parse_audio_filename(orig_name, use_online_hint=not (meta["title"] and meta["artist"]))
    title = (meta["title"] or parsed["title"] or Path(orig_name).stem).strip()
    artist = (meta["artist"] or parsed["artist"] or "未知歌手").strip()
    new_q = inspect_audio_quality(tmp_path)

    matched = find_matching_existing_track(title, artist, existing_tracks)
    if matched is not None:
        old_fp = db.resolve_track_path(matched)
        old_q = inspect_audio_quality(old_fp) if old_fp.exists() else {"score": 0, "label": "缺失"}
        if replace_lower and new_q["score"] > old_q["score"] + 150:
            if replace_strategy == "keep_hide":
                # Keep original old lower-quality file 100% untouched on disk; hide old DB row and add upgraded lossless!
                target_dir = old_fp.parent if old_fp.exists() else get_preferred_upload_dir(folder_name, dest_mode=dest_mode)
                target_dir.mkdir(parents=True, exist_ok=True)
                clean_stem = sanitize_filename(
                    f"{matched['title']} - {matched['artist']}" if matched.get("artist") and matched["artist"] != "未知歌手" else matched["title"]
                )
                new_dest = target_dir / f"{clean_stem}{ext}"
                ni = 2
                while new_dest.exists() and str(new_dest.resolve()).lower() != str(old_fp.resolve()).lower():
                    new_dest = target_dir / f"{clean_stem} ({ni}){ext}"
                    ni += 1
                if new_dest.exists() and str(new_dest.resolve()).lower() == str(old_fp.resolve()).lower():
                    new_dest = target_dir / f"{clean_stem} (HQ){ext}"
                shutil.move(str(tmp_path), str(new_dest))

                lrc_keep = matched.get("lyrics_lrc") or meta.get("lyrics_lrc") or sidecar_lrc_text or ""
                cov_keep = matched.get("cover_file") or ""
                alb_keep = matched.get("album") or meta.get("album") or ""
                embed_tags(new_dest, matched["title"], matched["artist"], alb_keep, cov_keep, lrc_keep)
                if lrc_keep:
                    try:
                        new_dest.with_suffix(".lrc").write_text(lrc_keep.strip() + "\n", encoding="utf-8")
                    except Exception:
                        pass

                db.update_track(matched["id"], hidden=True)
                new_st = new_dest.stat()
                new_track = db.create_track(
                    title=matched["title"],
                    artist=matched["artist"],
                    album=alb_keep,
                    duration=round(meta["duration"], 2) if meta["duration"] > 0 else matched["duration"],
                    file_name=new_dest.name,
                    full_path=str(new_dest.resolve()),
                    file_hash=compute_fast_hash(new_dest),
                    file_size=new_st.st_size,
                    file_mtime=float(new_st.st_mtime),
                    sample_rate=int(new_q.get("sample_rate") or meta.get("sample_rate") or 0),
                    bits_per_sample=int(new_q.get("bits_per_sample") or meta.get("bits_per_sample") or 0),
                    bitrate_kbps=int(new_q.get("bitrate_kbps") or meta.get("bitrate_kbps") or 0),
                    mime_type=guess_audio_mime(new_dest),
                    cover_file=cov_keep,
                    theme_color=matched.get("theme_color") or "#c20c0c",
                    lyrics_lrc=lrc_keep,
                    source_info=str(new_dest.parent),
                    liked=bool(matched.get("liked", False)),
                    playlist_ids=list(matched.get("playlist_ids") or []),
                )
                if matched.get("lyrics_offset"):
                    db.update_track(new_track["id"], lyrics_offset=matched["lyrics_offset"])
                return {
                    "status": "replaced",
                    "file": new_dest.name,
                    "track_id": new_track["id"],
                    "title": new_track["title"],
                    "artist": new_track["artist"],
                    "old_quality": old_q["label"],
                    "new_quality": new_q["label"],
                    "message": f"音质升级（原文件已保留，旧版已隐藏）：{old_q['label']} → {new_q['label']}",
                }

            # Archive mode: Upgrade in-place while backing up the old low-quality file safely!
            backup_dir = DATA_DIR / "replaced_backup"
            backup_dir.mkdir(parents=True, exist_ok=True)
            target_dir = old_fp.parent if old_fp.exists() else get_preferred_upload_dir(folder_name)
            target_dir.mkdir(parents=True, exist_ok=True)

            clean_stem = sanitize_filename(
                f"{matched['title']} - {matched['artist']}" if matched.get("artist") and matched["artist"] != "未知歌手" else matched["title"]
            )
            new_dest = target_dir / f"{clean_stem}{ext}"

            if old_fp.exists():
                bak_dest = backup_dir / old_fp.name
                bi = 2
                while bak_dest.exists():
                    bak_dest = backup_dir / f"{old_fp.stem}_{bi}{old_fp.suffix}"
                    bi += 1
                try:
                    shutil.move(str(old_fp), str(bak_dest))
                except Exception:
                    shutil.copy2(str(old_fp), str(bak_dest))
                    old_fp.unlink(missing_ok=True)

                # If a duplicate old file exists in GDrive (when old_fp was local Library), also back it up
                for gdir in detect_gdrive_music_dirs():
                    g_dup = gdir / old_fp.parent.name / old_fp.name
                    if g_dup.exists() and str(g_dup.resolve()).lower() != str(old_fp.resolve()).lower():
                        try:
                            g_dup.unlink(missing_ok=True)
                        except Exception:
                            pass

            if new_dest.exists():
                new_dest.unlink(missing_ok=True)
            shutil.move(str(tmp_path), str(new_dest))

            # Clear old mobile transcode cache so phone re-downloads upgraded audio
            old_hash = (matched.get("file_hash") or "")[:16]
            if old_hash:
                old_cache = DATA_DIR / "mobile_cache" / f"{old_hash}_cd16.flac"
                old_cache.unlink(missing_ok=True)

            # Re-embed existing cover & lyrics into the upgraded lossless master
            embed_tags(
                new_dest,
                matched["title"],
                matched["artist"],
                matched.get("album") or meta.get("album") or "",
                matched.get("cover_file") or "",
                matched.get("lyrics_lrc") or "",
            )
            # Ensure sidecar .lrc sits alongside the upgraded file
            if matched.get("lyrics_lrc"):
                try:
                    new_dest.with_suffix(".lrc").write_text(matched["lyrics_lrc"].strip() + "\n", encoding="utf-8")
                except Exception:
                    pass

            final_hash = compute_fast_hash(new_dest)
            final_st = new_dest.stat()
            updated = db.update_track(
                matched["id"],
                file_name=new_dest.name,
                full_path=str(new_dest.resolve()),
                file_hash=final_hash,
                file_size=final_st.st_size,
                file_mtime=float(final_st.st_mtime),
                sample_rate=int(new_q.get("sample_rate") or meta.get("sample_rate") or 0),
                bits_per_sample=int(new_q.get("bits_per_sample") or meta.get("bits_per_sample") or 0),
                bitrate_kbps=int(new_q.get("bitrate_kbps") or meta.get("bitrate_kbps") or 0),
                mime_type=guess_audio_mime(new_dest),
                duration=round(meta["duration"], 2) if meta["duration"] > 0 else matched["duration"],
                source_info=str(new_dest.parent),
            )
            # Also mirror into GDrive if old_fp was in local Library and GDrive is mounted
            for gdir in detect_gdrive_music_dirs():
                if not str(new_dest.resolve()).lower().startswith(str(gdir.resolve()).lower()):
                    g_sub = gdir / (new_dest.parent.name if new_dest.parent.resolve() != LIBRARY_DIR.resolve() else "华语流行")
                    g_sub.mkdir(parents=True, exist_ok=True)
                    try:
                        shutil.copy2(str(new_dest), str(g_sub / new_dest.name))
                        if matched.get("lyrics_lrc"):
                            (g_sub / f"{new_dest.stem}.lrc").write_text(matched["lyrics_lrc"].strip() + "\n", encoding="utf-8")
                    except Exception:
                        pass

            return {
                "status": "replaced",
                "file": new_dest.name,
                "track_id": matched["id"],
                "title": matched["title"],
                "artist": matched["artist"],
                "old_quality": old_q["label"],
                "new_quality": new_q["label"],
                "message": f"音质升级：{old_q['label']} → {new_q['label']}",
            }
        else:
            tmp_path.unlink(missing_ok=True)
            return {
                "status": "skipped_lower",
                "file": orig_name,
                "title": matched["title"],
                "old_quality": old_q["label"],
                "new_quality": new_q["label"],
                "message": f"已有更高或同等音质 ({old_q['label']})，已保护跳过",
            }

    # Brand new song -> save cleanly into target directory (Library\<folder> or G:\My Drive\CloudTune_Music\<folder>)
    target_dir = get_preferred_upload_dir(folder_name, dest_mode=dest_mode)
    clean_stem = sanitize_filename(f"{title} - {artist}" if artist and artist != "未知歌手" else title)
    dest = target_dir / f"{clean_stem}{ext}"
    idx = 2
    while dest.exists():
        dest = target_dir / f"{clean_stem} ({idx}){ext}"
        idx += 1
    shutil.move(str(tmp_path), str(dest))

    # Index immediately with cover & synced lyrics + playlist link
    folder_pid = _ensure_folder_playlist(target_dir.name)
    album = meta["album"]
    duration = round(meta["duration"], 2)
    lyrics_lrc = meta["lyrics_lrc"]
    if sidecar_lrc_text and (has_synced_timestamps(sidecar_lrc_text) or not lyrics_lrc):
        lyrics_lrc = sidecar_lrc_text.strip()
    cover_file = ""
    theme_color = "#c20c0c"

    if meta["cover_bytes"]:
        try:
            cover_file, theme_color = save_cover_bytes(meta["cover_bytes"], seed_name=dest.name)
        except Exception:
            pass
    if not has_synced_timestamps(lyrics_lrc):
        had_plain = bool((lyrics_lrc or "").strip())
        lrc_txt, best = auto_fetch_best_lyrics(title, artist, duration, require_synced=had_plain)
        if lrc_txt:
            lyrics_lrc = lrc_txt
            if best and not album and best.get("album"):
                album = best["album"]
    else:
        try:
            bi_lrc, _ = make_bilingual_lrc(lyrics_lrc)
            lyrics_lrc = bi_lrc
        except Exception:
            pass
    if not cover_file:
        cov_f, col, cov_alb = auto_fetch_best_cover(title, artist)
        if cov_f:
            cover_file = cov_f
            theme_color = col
            if cov_alb and not album:
                album = cov_alb

    embed_tags(dest, title, artist, album, cover_file, lyrics_lrc)
    if lyrics_lrc:
        try:
            dest.with_suffix(".lrc").write_text(lyrics_lrc.strip() + "\n", encoding="utf-8")
        except Exception:
            pass

    final_hash = compute_fast_hash(dest)
    final_st = dest.stat()
    track = db.create_track(
        title=title,
        artist=artist,
        album=album,
        album_artist=meta.get("album_artist") or "",
        year=meta.get("year") or "",
        genre=meta.get("genre") or "",
        disc_number=int(meta.get("disc_number") or 1),
        track_number=int(meta.get("track_number") or 0),
        album_version=meta.get("album_version") or "",
        duration=duration,
        file_name=dest.name,
        full_path=str(dest.resolve()),
        file_hash=final_hash,
        file_size=final_st.st_size,
        file_mtime=float(final_st.st_mtime),
        sample_rate=int(new_q.get("sample_rate") or meta.get("sample_rate") or 0),
        bits_per_sample=int(new_q.get("bits_per_sample") or meta.get("bits_per_sample") or 0),
        bitrate_kbps=int(new_q.get("bitrate_kbps") or meta.get("bitrate_kbps") or 0),
        mime_type=guess_audio_mime(dest),
        cover_file=cover_file,
        theme_color=theme_color,
        lyrics_lrc=lyrics_lrc,
        source_info=str(dest.parent),
        playlist_ids=[folder_pid] if folder_pid else None,
    )
    return {
        "status": "added",
        "file": dest.name,
        "track_id": track["id"],
        "title": track["title"],
        "artist": track["artist"],
        "new_quality": new_q["label"],
        "dest_dir": str(dest.parent),
        "message": f"新歌入库 ({new_q['label']})",
    }


def import_folder_to_library(
    src_folder: Path,
    dest_mode: str = "library",
    playlist_name: str = "",
    replace_lower: bool = True,
    mode: str = "reference",
    replace_strategy: str = "archive",
) -> Dict[str, Any]:
    """
    Import an entire music folder in one of two user-selected modes:
    - mode == 'reference' (DEFAULT RECOMMENDED): Zero-copy in-place indexing! Adds src_folder to monitored
      music dirs without copying or modifying any original files, preserving nested subfolders as playlists.
    - mode == 'copy': Copies all audio (+ sidecar .lrc) into Library/ or Google Drive CloudTune_Music/ as
      an independent backup copy, keeping original files untouched.
    """
    src = src_folder.expanduser().resolve()
    if not src.exists() or not src.is_dir():
        raise ValueError("选择的文件夹不存在")

    if mode == "reference":
        dirs = get_extra_music_dirs()
        dirs.append(str(src))
        set_extra_music_dirs(dirs)
        scan_res = scan_library_folders(auto_match=True, prune_missing=False)
        return {
            "mode": "reference",
            "found": scan_res.get("scanned", 0),
            "added": scan_res.get("added", 0),
            "replaced_count": 0,
            "skipped_dups": 0,
            "skipped_lower": 0,
            "errors": 0,
            "target_dir": str(src),
            "total": scan_res.get("total", len(db.list_tracks())),
        }

    tmp_root = DATA_DIR / "upload_tmp"
    tmp_root.mkdir(parents=True, exist_ok=True)

    discovered: List[Tuple[Path, str]] = []
    default_cat = sanitize_filename(playlist_name.strip() or src.name, max_len=40)

    for dirpath, dirnames, filenames in os.walk(src):
        cur_dir = Path(dirpath)
        dirnames[:] = [d for d in dirnames if not d.startswith(".") and d.lower() not in ("covers", "lyrics")]
        rel_sub = ""
        if cur_dir.resolve() != src:
            rel_sub = cur_dir.name
        cat = sanitize_filename(rel_sub or default_cat, max_len=40)
        for fname in sorted(filenames):
            fp = cur_dir / fname
            if fp.suffix.lower() in AUDIO_EXTS:
                discovered.append((fp, cat))

    added = 0
    replaced_count = 0
    skipped_dups = 0
    skipped_lower = 0
    errors = 0
    touched_dirs = set()

    for idx, (fp, cat) in enumerate(discovered):
        tmp_dest = tmp_root / f"fimp_{os.getpid()}_{idx}{fp.suffix.lower()}"
        sidecar_lrc = ""
        sc = fp.with_suffix(".lrc")
        if sc.exists():
            for enc in ("utf-8-sig", "utf-8", "gb18030"):
                try:
                    sidecar_lrc = sc.read_text(encoding=enc).strip()
                    break
                except Exception:
                    continue
        try:
            shutil.copy2(str(fp), str(tmp_dest))
            res = ingest_uploaded_file(
                tmp_path=tmp_dest,
                orig_name=fp.name,
                folder_name=cat,
                replace_lower=replace_lower,
                dest_mode=dest_mode,
                sidecar_lrc_text=sidecar_lrc,
                replace_strategy=replace_strategy,
            )
            st = res.get("status")
            if st == "added":
                added += 1
                if res.get("dest_dir"):
                    touched_dirs.add(res["dest_dir"])
            elif st == "replaced":
                replaced_count += 1
            elif st == "skipped_dup":
                skipped_dups += 1
            elif st == "skipped_lower":
                skipped_lower += 1
        except Exception:
            tmp_dest.unlink(missing_ok=True)
            errors += 1

    target_root = str(get_preferred_upload_dir(default_cat, dest_mode=dest_mode))
    return {
        "mode": "copy",
        "found": len(discovered),
        "added": added,
        "replaced_count": replaced_count,
        "skipped_dups": skipped_dups,
        "skipped_lower": skipped_lower,
        "errors": errors,
        "target_dir": sorted(touched_dirs)[0] if touched_dirs else target_root,
        "total": len(db.list_tracks()),
    }


def get_audiophile_passthrough() -> bool:
    return bool(db.get_setting("audiophile_passthrough", False))


def set_audiophile_passthrough(enabled: bool) -> bool:
    val = bool(enabled)
    db.set_setting("audiophile_passthrough", val)
    return val


def get_mobile_compatible_audio(audio_path: Path, file_hash: str, passthrough: bool = False) -> Tuple[Path, str]:
    """
    Serve audio for Android sync:
    - When audiophile passthrough is enabled (`passthrough=True`), ALWAYS return the original file
      byte-for-byte untouched (zero downsampling / zero CD-FLAC transcoding for 24-bit/96kHz/192kHz masters).
    - Otherwise, standard MP3/M4A/16-bit<=48kHz FLAC are returned as-is, while 24-bit or >48kHz Hi-Res FLAC/WAV
      are transparently converted to 16-bit/44.1kHz CD FLAC in Data/mobile_cache/.
    """
    if passthrough:
        return audio_path, guess_audio_mime(audio_path)

    ext = audio_path.suffix.lower()
    if ext not in (".flac", ".wav"):
        return audio_path, guess_audio_mime(audio_path)
    if ext == ".flac":
        try:
            fl = FLAC(str(audio_path))
            sr = getattr(fl.info, "sample_rate", 44100)
            bps = getattr(fl.info, "bits_per_sample", 16)
            if sr <= 48000 and bps <= 16:
                return audio_path, "audio/flac"
        except Exception:
            return audio_path, "audio/flac"

    cache_dir = DATA_DIR / "mobile_cache"
    cache_dir.mkdir(parents=True, exist_ok=True)
    key = (file_hash or audio_path.stem)[:16]
    cached = cache_dir / f"{key}_cd16.flac"
    if cached.exists() and cached.stat().st_size > 10000:
        return cached, "audio/flac"

    tmp = cache_dir / f"{key}_cd16.tmp.flac"
    cmd = [
        _ffmpeg_bin("ffmpeg"),
        "-y",
        "-i",
        str(audio_path),
        "-vn",
        "-ar",
        "44100",
        "-sample_fmt",
        "s16",
        "-c:a",
        "flac",
        str(tmp),
    ]
    res = subprocess.run(
        cmd,
        capture_output=True,
        timeout=120,
        creationflags=_SUBPROC_FLAGS,
    )
    if res.returncode == 0 and tmp.exists() and tmp.stat().st_size > 10000:
        tmp.replace(cached)
        return cached, "audio/flac"
    tmp.unlink(missing_ok=True)
    return audio_path, "audio/flac"


def create_playlist_zip(tracks: List[Dict[str, Any]], playlist_name: str) -> Path:
    tmp = tempfile.NamedTemporaryFile(prefix="cloudtune_export_", suffix=".zip", delete=False)
    tmp.close()
    zip_path = Path(tmp.name)

    m3u_lines = ["#EXTM3U", f"#PLAYLIST:{playlist_name}"]
    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
        for t in tracks:
            audio_fp = db.resolve_track_path(t)
            if not audio_fp.exists():
                continue
            zf.write(audio_fp, arcname=audio_fp.name)
            m3u_lines.append(f"#EXTINF:{int(t.get('duration') or 0)},{t['artist']} - {t['title']}")
            m3u_lines.append(audio_fp.name)
            lrc = (t.get("lyrics_lrc") or "").strip()
            if lrc:
                zf.writestr(f"{audio_fp.stem}.lrc", (lrc + "\n").encode("utf-8"))

        zf.writestr(
            f"{sanitize_filename(playlist_name)}.m3u8",
            ("\n".join(m3u_lines) + "\n").encode("utf-8"),
        )
    return zip_path


def build_m3u8_content(tracks: List[Dict[str, Any]], playlist_name: str) -> str:
    lines = ["#EXTM3U", f"#PLAYLIST:{playlist_name}"]
    for t in tracks:
        dur = int(round(float(t.get("duration") or 0)))
        artist = (t.get("artist") or "未知歌手").strip()
        title = (t.get("title") or "未命名").strip()
        lines.append(f"#EXTINF:{dur},{artist} - {title}")
        fp = db.resolve_track_path(t)
        lines.append(str(fp) if fp.exists() else (t.get("full_path") or t.get("file_name") or ""))
    return "\n".join(lines) + "\n"


def import_m3u8_to_playlist(raw_bytes: bytes, playlist_name: str, playlist_id: Optional[int] = None) -> Dict[str, Any]:
    """Parse an uploaded .m3u/.m3u8 playlist and match tracks against the local library."""
    text = ""
    for enc in ("utf-8-sig", "utf-8", "gb18030", "latin-1"):
        try:
            text = raw_bytes.decode(enc)
            break
        except Exception:
            continue

    all_tracks = db.list_tracks()
    by_full = {str(db.resolve_track_path(t)).lower(): t for t in all_tracks}
    by_name = {(t.get("file_name") or "").lower(): t for t in all_tracks}
    by_stem = {Path(t.get("file_name") or "").stem.lower(): t for t in all_tracks}
    by_title_artist = {
        (_norm_match_token(t.get("title") or ""), _norm_match_token(t.get("artist") or "")): t
        for t in all_tracks
    }

    parsed_name = playlist_name.strip()
    matched_ids: List[int] = []
    seen = set()
    total_entries = 0
    pending_extinf = ""

    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        if line.startswith("#PLAYLIST:"):
            if not parsed_name:
                parsed_name = line.split(":", 1)[1].strip()
            continue
        if line.startswith("#EXTINF:"):
            pending_extinf = line.split(",", 1)[1].strip() if "," in line else ""
            continue
        if line.startswith("#"):
            continue

        total_entries += 1
        norm_path = line.replace("/", "\\").lower()
        base_name = Path(line.replace("\\", "/")).name.lower()
        stem = Path(base_name).stem.lower()
        hit = by_full.get(norm_path) or by_name.get(base_name) or by_stem.get(stem)
        if not hit and pending_extinf and " - " in pending_extinf:
            p1, p2 = [x.strip() for x in pending_extinf.split(" - ", 1)]
            hit = by_title_artist.get((_norm_match_token(p2), _norm_match_token(p1))) or by_title_artist.get(
                (_norm_match_token(p1), _norm_match_token(p2))
            )
        pending_extinf = ""
        if hit and hit["id"] not in seen:
            seen.add(hit["id"])
            matched_ids.append(int(hit["id"]))

    if playlist_id:
        pl = db.get_playlist(playlist_id)
        if not pl:
            raise ValueError("目标歌单不存在")
    else:
        final_name = parsed_name or f"导入歌单_{datetime.now().strftime('%m%d_%H%M')}"
        existing = next((p for p in db.list_playlists() if p["name"] == final_name), None)
        pl = existing or db.create_playlist(final_name, "通过 .m3u8 导入", "📄")

    for tid in matched_ids:
        db.add_track_to_playlist(int(pl["id"]), tid)

    return {
        "playlist": db.get_playlist(int(pl["id"])),
        "total_entries": total_entries,
        "matched": len(matched_ids),
        "unmatched": max(0, total_entries - len(matched_ids)),
    }
