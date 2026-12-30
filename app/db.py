import json
import re
import sqlite3
from contextlib import contextmanager
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional

from .config import DB_PATH, LIBRARY_DIR, ensure_directories


def _now_iso() -> str:
    return datetime.now().strftime("%Y-%m-%d %H:%M:%S")


@contextmanager
def get_conn():
    ensure_directories()
    conn = sqlite3.connect(str(DB_PATH), timeout=15, check_same_thread=False)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA foreign_keys=ON;")
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def init_db() -> None:
    with get_conn() as conn:
        conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS tracks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                artist TEXT NOT NULL DEFAULT '未知歌手',
                album TEXT NOT NULL DEFAULT '',
                album_artist TEXT NOT NULL DEFAULT '',
                year TEXT NOT NULL DEFAULT '',
                genre TEXT NOT NULL DEFAULT '',
                disc_number INTEGER NOT NULL DEFAULT 1,
                track_number INTEGER NOT NULL DEFAULT 0,
                album_version TEXT NOT NULL DEFAULT '',
                duration REAL NOT NULL DEFAULT 0,
                file_name TEXT NOT NULL UNIQUE,
                full_path TEXT NOT NULL DEFAULT '',
                file_hash TEXT NOT NULL DEFAULT '',
                file_size INTEGER NOT NULL DEFAULT 0,
                file_mtime REAL NOT NULL DEFAULT 0,
                sample_rate INTEGER NOT NULL DEFAULT 0,
                bits_per_sample INTEGER NOT NULL DEFAULT 0,
                bitrate_kbps INTEGER NOT NULL DEFAULT 0,
                mime_type TEXT NOT NULL DEFAULT 'audio/mpeg',
                cover_file TEXT NOT NULL DEFAULT '',
                theme_color TEXT NOT NULL DEFAULT '#c20c0c',
                lyrics_lrc TEXT NOT NULL DEFAULT '',
                lyrics_offset REAL NOT NULL DEFAULT 0.0,
                source_info TEXT NOT NULL DEFAULT '',
                liked INTEGER NOT NULL DEFAULT 0,
                play_count INTEGER NOT NULL DEFAULT 0,
                last_played_at TEXT NOT NULL DEFAULT '',
                created_at TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS playlists (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                description TEXT NOT NULL DEFAULT '',
                icon TEXT NOT NULL DEFAULT '🎵',
                is_system INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS playlist_tracks (
                playlist_id INTEGER NOT NULL,
                track_id INTEGER NOT NULL,
                position INTEGER NOT NULL DEFAULT 0,
                added_at TEXT NOT NULL,
                PRIMARY KEY (playlist_id, track_id),
                FOREIGN KEY (playlist_id) REFERENCES playlists(id) ON DELETE CASCADE,
                FOREIGN KEY (track_id) REFERENCES tracks(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );
            """
        )

        # Safe migrations for older DBs
        cols = {r["name"] for r in conn.execute("PRAGMA table_info(tracks)").fetchall()}
        if "full_path" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN full_path TEXT NOT NULL DEFAULT ''")
        if "file_hash" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN file_hash TEXT NOT NULL DEFAULT ''")
        if "hidden" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0")
        if "file_mtime" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN file_mtime REAL NOT NULL DEFAULT 0")
        if "sample_rate" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN sample_rate INTEGER NOT NULL DEFAULT 0")
        if "bits_per_sample" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN bits_per_sample INTEGER NOT NULL DEFAULT 0")
        if "bitrate_kbps" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN bitrate_kbps INTEGER NOT NULL DEFAULT 0")
        if "album_artist" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN album_artist TEXT NOT NULL DEFAULT ''")
        if "year" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN year TEXT NOT NULL DEFAULT ''")
        if "genre" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN genre TEXT NOT NULL DEFAULT ''")
        if "disc_number" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN disc_number INTEGER NOT NULL DEFAULT 1")
        if "track_number" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN track_number INTEGER NOT NULL DEFAULT 0")
        if "album_version" not in cols:
            conn.execute("ALTER TABLE tracks ADD COLUMN album_version TEXT NOT NULL DEFAULT ''")
        conn.execute("CREATE INDEX IF NOT EXISTS idx_tracks_full_path ON tracks(lower(full_path))")
        conn.execute("CREATE INDEX IF NOT EXISTS idx_tracks_file_hash ON tracks(file_hash)")

        # Clean up legacy auto-seeded empty default playlists (keep any playlist that actually has tracks!)
        conn.execute(
            """
            DELETE FROM playlists
            WHERE name IN ('驾车精选', '深夜沉浸')
              AND id NOT IN (SELECT DISTINCT playlist_id FROM playlist_tracks)
            """
        )
        conn.execute(
            "INSERT OR REPLACE INTO settings (key, value) VALUES ('defaults_seeded', '1')"
        )


def resolve_track_path(track: Dict[str, Any]) -> Path:
    fp_str = (track.get("full_path") or "").strip()
    if fp_str:
        p = Path(fp_str)
        if p.exists():
            return p
    return LIBRARY_DIR / track["file_name"]


def _row_to_track(row: sqlite3.Row, playlist_ids: Optional[List[int]] = None) -> Dict[str, Any]:
    d = dict(row)
    d["liked"] = bool(d.get("liked", 0))
    d["hidden"] = bool(d.get("hidden", 0))
    d["has_lyrics"] = bool((d.get("lyrics_lrc") or "").strip())
    lrc_raw = d.get("lyrics_lrc") or ""
    d["has_synced_lyrics"] = bool(re.search(r"\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]", lrc_raw))
    d["cover_url"] = f"/api/covers/{d['cover_file']}" if d.get("cover_file") else ""
    d["stream_url"] = f"/api/tracks/{d['id']}/stream"
    ext = Path(d.get("file_name") or "").suffix.lstrip(".").upper()
    d["format_label"] = ext or "AUDIO"
    d["is_lossless"] = ext in ("FLAC", "WAV", "ALAC", "APE")

    sr = int(d.get("sample_rate") or 0)
    bits = int(d.get("bits_per_sample") or 0)
    kbps = int(d.get("bitrate_kbps") or 0)
    if kbps <= 0 and float(d.get("duration") or 0) > 1.0 and int(d.get("file_size") or 0) > 10000:
        kbps = int(round((int(d["file_size"]) * 8.0) / float(d["duration"]) / 1000.0))
    d["sample_rate"] = sr
    d["bits_per_sample"] = bits
    d["bitrate_kbps"] = kbps
    d["file_mtime"] = float(d.get("file_mtime") or 0.0)

    sr_text = f"{sr / 1000:.1f}".rstrip("0").rstrip(".") + "kHz" if sr > 0 else ""
    if d["is_lossless"]:
        is_hires = bits >= 24 or sr > 48000
        d["quality_tier"] = "hires" if is_hires else "lossless"
        spec_parts = []
        if bits > 0 and sr_text:
            spec_parts.append(f"{bits}bit/{sr_text}")
        elif sr_text:
            spec_parts.append(sr_text)
        elif bits > 0:
            spec_parts.append(f"{bits}bit")
        if kbps > 0:
            spec_parts.append(f"{kbps}kbps")
        d["quality_short"] = " · ".join(spec_parts)
        d["quality_badge"] = f"{d['format_label']} · {d['quality_short']}" if d["quality_short"] else d["format_label"]
    else:
        d["quality_tier"] = "hq" if kbps >= 256 else "standard"
        spec_parts = []
        if sr_text and sr != 44100:
            spec_parts.append(sr_text)
        if kbps > 0:
            spec_parts.append(f"{kbps}kbps")
        elif sr_text:
            spec_parts.append(sr_text)
        d["quality_short"] = " · ".join(spec_parts)
        d["quality_badge"] = f"{d['format_label']} · {d['quality_short']}" if d["quality_short"] else d["format_label"]

    src_dir = (d.get("source_info") or "").strip()
    if not src_dir and d.get("full_path"):
        src_dir = str(Path(d["full_path"]).parent)
    d["folder_path"] = src_dir
    d["folder_name"] = Path(src_dir).name if src_dir else "Library"
    d["album_artist"] = (d.get("album_artist") or "").strip()
    d["year"] = (d.get("year") or "").strip()
    d["genre"] = (d.get("genre") or "").strip()
    d["disc_number"] = max(1, int(d.get("disc_number") or 1))
    d["track_number"] = max(0, int(d.get("track_number") or 0))
    d["album_version"] = (d.get("album_version") or "").strip()

    if playlist_ids is not None:
        d["playlist_ids"] = playlist_ids
    return d


def _get_playlist_map(conn: sqlite3.Connection) -> Dict[int, List[int]]:
    mapping: Dict[int, List[int]] = {}
    for row in conn.execute("SELECT track_id, playlist_id FROM playlist_tracks"):
        mapping.setdefault(row["track_id"], []).append(row["playlist_id"])
    return mapping


def list_tracks(
    playlist_id: Optional[int] = None,
    liked_only: bool = False,
    search: str = "",
    include_hidden: bool = False,
) -> List[Dict[str, Any]]:
    with get_conn() as conn:
        pmap = _get_playlist_map(conn)
        params: List[Any] = []
        if playlist_id is not None:
            sql = """
                SELECT t.* FROM tracks t
                INNER JOIN playlist_tracks pt ON pt.track_id = t.id
                WHERE pt.playlist_id = ?
            """
            params.append(playlist_id)
            order = "ORDER BY pt.added_at DESC, t.id DESC"
        else:
            sql = "SELECT t.* FROM tracks t WHERE 1=1"
            order = "ORDER BY t.created_at DESC, t.id DESC"

        if not include_hidden:
            sql += " AND COALESCE(t.hidden, 0) = 0"
        if liked_only:
            sql += " AND t.liked = 1"

        q = (search or "").strip()
        if q:
            like = f"%{q}%"
            sql += " AND (t.title LIKE ? OR t.artist LIKE ? OR t.album LIKE ?)"
            params.extend([like, like, like])

        sql += f" {order}"
        rows = conn.execute(sql, params).fetchall()
        return [_row_to_track(r, pmap.get(r["id"], [])) for r in rows]


def get_track(track_id: int) -> Optional[Dict[str, Any]]:
    with get_conn() as conn:
        row = conn.execute("SELECT * FROM tracks WHERE id = ?", (track_id,)).fetchone()
        if not row:
            return None
        pids = [
            r["playlist_id"]
            for r in conn.execute(
                "SELECT playlist_id FROM playlist_tracks WHERE track_id = ?", (track_id,)
            ).fetchall()
        ]
        return _row_to_track(row, pids)


def find_track_by_path(full_path: str, file_name: str = "") -> Optional[Dict[str, Any]]:
    with get_conn() as conn:
        row = conn.execute(
            "SELECT * FROM tracks WHERE lower(full_path) = lower(?) OR (? != '' AND lower(file_name) = lower(?))",
            (full_path, file_name, file_name),
        ).fetchone()
        if not row:
            return None
        return _row_to_track(row, [])


def create_track(
    title: str,
    artist: str,
    file_name: str,
    file_size: int,
    mime_type: str,
    duration: float = 0.0,
    album: str = "",
    album_artist: str = "",
    year: str = "",
    genre: str = "",
    disc_number: int = 1,
    track_number: int = 0,
    album_version: str = "",
    full_path: str = "",
    file_hash: str = "",
    file_mtime: float = 0.0,
    sample_rate: int = 0,
    bits_per_sample: int = 0,
    bitrate_kbps: int = 0,
    cover_file: str = "",
    theme_color: str = "#c20c0c",
    lyrics_lrc: str = "",
    source_info: str = "",
    liked: bool = False,
    playlist_ids: Optional[List[int]] = None,
) -> Dict[str, Any]:
    now = _now_iso()
    with get_conn() as conn:
        # Ensure unique file_name key in DB even when scanning external folders with same basename
        unique_name = file_name
        idx = 2
        while conn.execute("SELECT 1 FROM tracks WHERE file_name = ?", (unique_name,)).fetchone():
            p = Path(file_name)
            unique_name = f"{p.stem} ({idx}){p.suffix}"
            idx += 1

        cur = conn.execute(
            """
            INSERT INTO tracks (
                title, artist, album, album_artist, year, genre, disc_number, track_number, album_version,
                duration, file_name, full_path, file_hash,
                file_size, file_mtime, sample_rate, bits_per_sample, bitrate_kbps,
                mime_type, cover_file, theme_color, lyrics_lrc,
                source_info, liked, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                title.strip() or "未命名歌曲",
                artist.strip() or "未知歌手",
                album.strip(),
                album_artist.strip(),
                year.strip(),
                genre.strip(),
                max(1, int(disc_number or 1)),
                max(0, int(track_number or 0)),
                album_version.strip(),
                float(duration or 0.0),
                unique_name,
                full_path,
                file_hash,
                int(file_size or 0),
                float(file_mtime or 0.0),
                int(sample_rate or 0),
                int(bits_per_sample or 0),
                int(bitrate_kbps or 0),
                mime_type,
                cover_file,
                theme_color or "#c20c0c",
                lyrics_lrc or "",
                source_info or "",
                1 if liked else 0,
                now,
            ),
        )
        track_id = cur.lastrowid
        if playlist_ids:
            for pid in playlist_ids:
                conn.execute(
                    """
                    INSERT OR IGNORE INTO playlist_tracks (playlist_id, track_id, position, added_at)
                    VALUES (?, ?, 0, ?)
                    """,
                    (int(pid), track_id, now),
                )
    return get_track(track_id)  # type: ignore


def update_track(track_id: int, **fields: Any) -> Optional[Dict[str, Any]]:
    allowed = {
        "title",
        "artist",
        "album",
        "album_artist",
        "year",
        "genre",
        "disc_number",
        "track_number",
        "album_version",
        "duration",
        "file_name",
        "full_path",
        "file_hash",
        "file_size",
        "file_mtime",
        "sample_rate",
        "bits_per_sample",
        "bitrate_kbps",
        "mime_type",
        "cover_file",
        "theme_color",
        "lyrics_lrc",
        "lyrics_offset",
        "source_info",
        "liked",
        "hidden",
    }
    updates: Dict[str, Any] = {}
    for k, v in fields.items():
        if k in allowed and v is not None:
            updates[k] = (1 if bool(v) else 0) if k in ("liked", "hidden") else v

    playlist_ids = fields.get("playlist_ids", None)

    with get_conn() as conn:
        exists = conn.execute("SELECT id FROM tracks WHERE id = ?", (track_id,)).fetchone()
        if not exists:
            return None
        if updates:
            set_clause = ", ".join(f"{k} = ?" for k in updates)
            conn.execute(
                f"UPDATE tracks SET {set_clause} WHERE id = ?",
                [*updates.values(), track_id],
            )
        if playlist_ids is not None:
            conn.execute("DELETE FROM playlist_tracks WHERE track_id = ?", (track_id,))
            now = _now_iso()
            for pid in playlist_ids:
                conn.execute(
                    """
                    INSERT OR IGNORE INTO playlist_tracks (playlist_id, track_id, position, added_at)
                    VALUES (?, ?, 0, ?)
                    """,
                    (int(pid), track_id, now),
                )
    return get_track(track_id)


def delete_track(track_id: int) -> Optional[Dict[str, Any]]:
    track = get_track(track_id)
    if not track:
        return None
    with get_conn() as conn:
        conn.execute("DELETE FROM tracks WHERE id = ?", (track_id,))
    return track


def record_play(track_id: int) -> None:
    with get_conn() as conn:
        conn.execute(
            "UPDATE tracks SET play_count = play_count + 1, last_played_at = ? WHERE id = ?",
            (_now_iso(), track_id),
        )


def list_playlists() -> List[Dict[str, Any]]:
    with get_conn() as conn:
        rows = conn.execute(
            """
            SELECT p.*,
                   COUNT(CASE WHEN COALESCE(t_join.hidden, 0) = 0 THEN t_join.id END) AS track_count,
                   (
                       SELECT t.cover_file FROM tracks t
                       INNER JOIN playlist_tracks pt2 ON pt2.track_id = t.id
                       WHERE pt2.playlist_id = p.id AND COALESCE(t.hidden, 0) = 0 AND t.cover_file != ''
                       ORDER BY pt2.added_at DESC LIMIT 1
                   ) AS cover_file
            FROM playlists p
            LEFT JOIN playlist_tracks pt ON pt.playlist_id = p.id
            LEFT JOIN tracks t_join ON t_join.id = pt.track_id
            GROUP BY p.id
            ORDER BY p.is_system DESC, p.id ASC
            """
        ).fetchall()
        result = []
        for r in rows:
            d = dict(r)
            d["is_system"] = bool(d.get("is_system", 0))
            d["cover_url"] = f"/api/covers/{d['cover_file']}" if d.get("cover_file") else ""
            result.append(d)
        return result


def get_playlist(playlist_id: int) -> Optional[Dict[str, Any]]:
    for p in list_playlists():
        if p["id"] == playlist_id:
            return p
    return None


def create_playlist(name: str, description: str = "", icon: str = "🎵") -> Dict[str, Any]:
    clean = name.strip()
    if not clean:
        raise ValueError("歌单名称不能为空")
    with get_conn() as conn:
        cur = conn.execute(
            """
            INSERT INTO playlists (name, description, icon, is_system, created_at)
            VALUES (?, ?, ?, 0, ?)
            """,
            (clean, description.strip(), icon.strip() or "🎵", _now_iso()),
        )
        pid = cur.lastrowid
    return get_playlist(pid)  # type: ignore


def delete_playlist(playlist_id: int) -> bool:
    with get_conn() as conn:
        cur = conn.execute("DELETE FROM playlists WHERE id = ?", (playlist_id,))
        return cur.rowcount > 0


def add_track_to_playlist(playlist_id: int, track_id: int) -> None:
    with get_conn() as conn:
        conn.execute(
            """
            INSERT OR IGNORE INTO playlist_tracks (playlist_id, track_id, position, added_at)
            VALUES (?, ?, 0, ?)
            """,
            (playlist_id, track_id, _now_iso()),
        )


def remove_track_from_playlist(playlist_id: int, track_id: int) -> None:
    with get_conn() as conn:
        conn.execute(
            "DELETE FROM playlist_tracks WHERE playlist_id = ? AND track_id = ?",
            (playlist_id, track_id),
        )


def get_setting(key: str, default: Any = None) -> Any:
    with get_conn() as conn:
        row = conn.execute("SELECT value FROM settings WHERE key = ?", (key,)).fetchone()
        if not row:
            return default
        try:
            return json.loads(row["value"])
        except Exception:
            return row["value"]


def set_setting(key: str, value: Any) -> None:
    with get_conn() as conn:
        conn.execute(
            "INSERT OR REPLACE INTO settings (key, value) VALUES (?, ?)",
            (key, json.dumps(value, ensure_ascii=False)),
        )


def get_stats() -> Dict[str, int]:
    with get_conn() as conn:
        total = conn.execute("SELECT COUNT(*) AS c FROM tracks WHERE COALESCE(hidden, 0) = 0").fetchone()["c"]
        liked = conn.execute("SELECT COUNT(*) AS c FROM tracks WHERE COALESCE(hidden, 0) = 0 AND liked = 1").fetchone()["c"]
        with_lyrics = conn.execute(
            "SELECT COUNT(*) AS c FROM tracks WHERE COALESCE(hidden, 0) = 0 AND TRIM(lyrics_lrc) != ''"
        ).fetchone()["c"]
        playlists = conn.execute("SELECT COUNT(*) AS c FROM playlists").fetchone()["c"]
        return {
            "tracks": total,
            "liked": liked,
            "with_lyrics": with_lyrics,
            "playlists": playlists,
        }
