import hashlib
import io
import re
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import requests
from PIL import Image

from .config import COVERS_DIR, LIBRARY_DIR, LYRICS_DIR

HEADERS = {
    "User-Agent": "CloudTuneMusicHub/1.0 (Local Personal Music Manager)",
    "Accept": "application/json",
}

NOISE_PATTERNS = [
    r"\[[^\]]*\]",
    r"【[^】]*】",
    r"\((?:official|mv|live|audio|lyrics?|hd|4k|1080p|60fps|hi-?res|ver\.?|version|完整版|纯享版|歌词版|无损|动态歌词|高音质)[^)]*\)",
    r"（(?:完整版|纯享版|歌词版|无损|动态歌词|高音质|现场版|官方)[^）]*）",
    r"\b(?:official\s+video|official\s+audio|official\s+mv|music\s+video|lyrics?\s+video|hd|4k|1080p|hi-?res|flac|mp3)\b",
    r"(?:feat\.?|ft\.?)\s+.*$",
]


SYNCED_TS_RE = re.compile(r"\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]")


def has_synced_timestamps(lrc_text: str) -> bool:
    """Return True if LRC text contains real [mm:ss] synced timestamps (>= 3 lines)."""
    if not lrc_text or "[" not in lrc_text:
        return False
    return len(SYNCED_TS_RE.findall(lrc_text)) >= 3


def _split_cjk_latin(text: str) -> str:
    s = re.sub(r"([\u4e00-\u9fff])([A-Za-z0-9])", r"\1 \2", text or "")
    s = re.sub(r"([A-Za-z0-9])([\u4e00-\u9fff])", r"\1 \2", s)
    return re.sub(r"\s+", " ", s).strip()


def _extract_query_variants(clean_title: str, clean_artist: str) -> List[str]:
    """Generate smart NetEase search queries including CJK/Latin splits for names like '下坠Falling' + 'Corki刘宗鑫'."""
    queries: List[str] = []

    def _add(q: str) -> None:
        q = re.sub(r"\s+", " ", (q or "").strip())
        if q and q not in queries:
            queries.append(q)

    spaced_title = _split_cjk_latin(clean_title)
    spaced_artist = _split_cjk_latin(clean_artist)
    latin_artist = " ".join(re.findall(r"[A-Za-z]{2,}", clean_artist)).strip()
    cjk_title = "".join(re.findall(r"[\u4e00-\u9fff]+", clean_title)).strip()

    if clean_artist:
        _add(f"{clean_title} {clean_artist}")
    if latin_artist and latin_artist.lower() != clean_artist.lower():
        _add(f"{clean_title} {latin_artist}")
    if spaced_title != clean_title and spaced_artist:
        _add(f"{spaced_title} {latin_artist or spaced_artist}")
    _add(clean_title)
    if spaced_title != clean_title:
        _add(spaced_title)
    if cjk_title and len(cjk_title) >= 2 and cjk_title != clean_title:
        _add(f"{cjk_title} {latin_artist or clean_artist}".strip())
    return queries[:5]


def clean_search_term(text: str) -> str:
    s = (text or "").strip()
    s = s.replace("《", "").replace("》", "")
    for pat in NOISE_PATTERNS:
        s = re.sub(pat, " ", s, flags=re.IGNORECASE)
    s = re.sub(r"\s+", " ", s).strip(" -_·•|")
    return s


def parse_lrc_lines(lrc_text: str) -> List[Dict[str, Any]]:
    """Parse LRC text (supporting multiple timestamps, [offset:ms], and enhanced <mm:ss.xx> word tags)."""
    if not lrc_text or not lrc_text.strip():
        return []
    lines: List[Dict[str, Any]] = []
    ts_re = re.compile(r"\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]")
    word_ts_re = re.compile(r"<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>")
    header_offset_sec = 0.0
    om = re.search(r"\[offset\s*:\s*([+-]?\d+)\]", lrc_text, flags=re.IGNORECASE)
    if om:
        try:
            header_offset_sec = int(om.group(1)) / 1000.0
        except Exception:
            header_offset_sec = 0.0
    has_any_ts = False

    for raw in lrc_text.splitlines():
        matches = list(ts_re.finditer(raw))
        if not matches:
            continue
        has_any_ts = True
        lyric = word_ts_re.sub("", ts_re.sub("", raw)).strip()
        for m in matches:
            mins = int(m.group(1))
            secs = int(m.group(2))
            frac = m.group(3) or "0"
            if len(frac) == 1:
                ms = int(frac) * 100
            elif len(frac) == 2:
                ms = int(frac) * 10
            else:
                ms = int(frac[:3])
            t = max(0.0, mins * 60.0 + secs + ms / 1000.0 - header_offset_sec)
            if lyric:
                lines.append({"time": round(t, 3), "text": lyric})

    if has_any_ts:
        lines.sort(key=lambda x: x["time"])
        # Merge bilingual dual lines sharing identical (or <= 0.12s) timestamps into {time, text, trans}
        merged: List[Dict[str, Any]] = []
        for item in lines:
            if merged and abs(item["time"] - merged[-1]["time"]) <= 0.12 and not merged[-1].get("trans"):
                if item["text"].strip().lower() != merged[-1]["text"].strip().lower():
                    merged[-1]["trans"] = item["text"]
                continue
            merged.append({"time": item["time"], "text": item["text"], "trans": ""})
        return merged

    # Plain unsynced lyrics fallback
    plain = [ln.strip() for ln in lrc_text.splitlines() if ln.strip()]
    return [{"time": -1, "text": ln, "trans": ""} for ln in plain]


def is_mostly_chinese(text: str) -> bool:
    """Return True if lyrics are already primarily Chinese (no translation needed)."""
    if not text:
        return True
    cjk = len(re.findall(r"[\u4e00-\u9fff]", text))
    hangul_kana = len(re.findall(r"[\uac00-\ud7a3\u3040-\u30ff]", text))
    latin = len(re.findall(r"[A-Za-z]", text))
    total = cjk + hangul_kana + latin
    if total == 0:
        return True
    if hangul_kana >= 6 and (hangul_kana / total) >= 0.08:
        return False
    return (cjk / total) >= 0.42


def _format_lrc_ts(seconds: float) -> str:
    sec = max(0.0, float(seconds))
    mins = int(sec // 60)
    rem = sec - mins * 60
    whole = int(rem)
    cs = int(round((rem - whole) * 100))
    if cs >= 100:
        whole += 1
        cs = 0
    if whole >= 60:
        mins += 1
        whole -= 60
    return f"[{mins:02d}:{whole:02d}.{cs:02d}]"


def _translate_lines_zh(texts: List[str]) -> List[str]:
    """Translate a list of lyric lines into natural Simplified Chinese while preserving 1-to-1 line alignment."""
    if not texts:
        return []

    def _call_batch(batch: List[str]) -> Optional[List[str]]:
        payload = "\n".join(t.replace("\n", " ").strip() for t in batch)
        try:
            resp = requests.get(
                "https://translate.googleapis.com/translate_a/single",
                params={"client": "gtx", "sl": "auto", "tl": "zh-CN", "dt": "t", "q": payload},
                headers=HEADERS,
                timeout=10,
            )
            if resp.status_code != 200:
                return None
            data = resp.json()
            joined = "".join(seg[0] for seg in (data[0] or []) if seg and seg[0])
            out = [ln.strip() for ln in joined.splitlines()]
            if len(out) == len(batch):
                return out
        except Exception:
            return None
        return None

    result: List[str] = []
    idx = 0
    while idx < len(texts):
        chunk: List[str] = []
        char_len = 0
        while idx < len(texts) and len(chunk) < 28 and char_len + len(texts[idx]) < 1400:
            chunk.append(texts[idx])
            char_len += len(texts[idx]) + 1
            idx += 1
        translated = _call_batch(chunk)
        if translated is None:
            # Fallback to smaller sub-chunks for strict 1-to-1 alignment
            translated = []
            for j in range(0, len(chunk), 6):
                sub = chunk[j : j + 6]
                sub_tr = _call_batch(sub)
                if sub_tr is not None:
                    translated.extend(sub_tr)
                else:
                    for single in sub:
                        one = _call_batch([single])
                        translated.append(one[0] if one else "")
        result.extend(translated)
    return result


def make_bilingual_lrc(lrc_text: str) -> Tuple[str, bool]:
    """
    Convert foreign-language synced LRC into standard dual-line bilingual LRC (original + Chinese translation
    sharing identical timestamps). Returns (new_lrc, did_translate).
    """
    if not lrc_text or not lrc_text.strip():
        return lrc_text, False
    parsed = parse_lrc_lines(lrc_text)
    if not parsed:
        return lrc_text, False
    # Already bilingual?
    if any(p.get("trans") for p in parsed):
        return lrc_text, False
    combined_txt = "\n".join(p["text"] for p in parsed)
    if is_mostly_chinese(combined_txt):
        return lrc_text, False

    originals = [p["text"] for p in parsed]
    translations = _translate_lines_zh(originals)
    if not translations or len(translations) != len(parsed):
        return lrc_text, False

    out_lines: List[str] = []
    did_any = False
    for entry, tr in zip(parsed, translations):
        orig = entry["text"].strip()
        tr_clean = (tr or "").strip()
        t_val = entry["time"]
        ts = _format_lrc_ts(t_val) if t_val >= 0 else ""
        out_lines.append(f"{ts}{orig}")
        # Skip redundant translation when identical (e.g. "Oh yeah", "La la la") or empty
        if tr_clean and tr_clean.lower() != orig.lower() and re.search(r"[\u4e00-\u9fff]", tr_clean):
            out_lines.append(f"{ts}{tr_clean}")
            did_any = True
    if not did_any:
        return lrc_text, False
    return "\n".join(out_lines) + "\n", True


def write_sidecar_lrc(audio_file_name: str, lrc_text: str, track_id: Optional[int] = None) -> None:
    """Save LRC next to audio file in Library/ and in Library/lyrics/."""
    text = (lrc_text or "").strip()
    if not text:
        return
    try:
        stem = Path(audio_file_name).stem
        sidecar = LIBRARY_DIR / f"{stem}.lrc"
        sidecar.write_text(text + "\n", encoding="utf-8")
        if track_id is not None:
            (LYRICS_DIR / f"{track_id}.lrc").write_text(text + "\n", encoding="utf-8")
    except Exception:
        pass


def merge_bilingual_lrc(orig_lrc: str, trans_lrc: str) -> str:
    """Merge original LRC and official human translation LRC (tlyric) by matching timestamps (<= 0.35s)."""
    orig_lines = parse_lrc_lines(orig_lrc)
    trans_lines = parse_lrc_lines(trans_lrc)
    if not orig_lines or not trans_lines:
        return orig_lrc

    out: List[str] = []
    t_idx = 0
    for o in orig_lines:
        ot = o["time"]
        ts = _format_lrc_ts(ot) if ot >= 0 else ""
        out.append(f"{ts}{o['text']}")
        if ot < 0:
            continue
        # Advance pointer to closest translation timestamp
        while t_idx + 1 < len(trans_lines) and trans_lines[t_idx + 1]["time"] <= ot + 0.35:
            if abs(trans_lines[t_idx + 1]["time"] - ot) <= abs(trans_lines[t_idx]["time"] - ot):
                t_idx += 1
            else:
                break
        if t_idx < len(trans_lines) and abs(trans_lines[t_idx]["time"] - ot) <= 0.35:
            tr = trans_lines[t_idx]["text"].strip()
            if tr and tr.lower() != o["text"].strip().lower() and not tr.startswith("作词") and not tr.startswith("作曲"):
                out.append(f"{ts}{tr}")
    return "\n".join(out) + "\n"


def search_netease_lyrics(
    title: str,
    artist: str = "",
    duration: float = 0.0,
    limit: int = 5,
) -> List[Dict[str, Any]]:
    """Search synced lyrics + official human Chinese translations (tlyric) via NetEase public API."""
    clean_title = clean_search_term(title)
    clean_artist = clean_search_term(artist)
    if clean_artist in ("未知歌手", "Unknown", "Various Artists", "群星"):
        clean_artist = ""
    if not clean_title:
        return []

    hdr = {"User-Agent": HEADERS["User-Agent"], "Referer": "https://music.163.com/"}
    queries = _extract_query_variants(clean_title, clean_artist)

    seen_sids = set()
    candidates: List[Dict[str, Any]] = []

    for q in queries:
        try:
            resp = requests.post(
                "https://music.163.com/api/cloudsearch/pc",
                data={"s": q, "type": 1, "limit": 6},
                headers=hdr,
                timeout=7,
            )
            if resp.status_code != 200:
                continue
            songs = (resp.json().get("result") or {}).get("songs") or []
            for s in songs[:4]:
                sid = s.get("id")
                if not sid or sid in seen_sids:
                    continue
                seen_sids.add(sid)
                s_name = (s.get("name") or "").strip()
                s_artist = "/".join((a.get("name") or "").strip() for a in (s.get("ar") or []) if a.get("name"))
                s_album = ((s.get("al") or {}).get("name") or "").strip()
                s_dur = float(s.get("dt") or 0) / 1000.0

                lr = requests.get(
                    "https://music.163.com/api/song/lyric",
                    params={"id": sid, "lv": 1, "tv": 1},
                    headers=hdr,
                    timeout=6,
                )
                if lr.status_code != 200:
                    continue
                lj = lr.json()
                raw_lrc = ((lj.get("lrc") or {}).get("lyric") or "").strip()
                raw_tlyric = ((lj.get("tlyric") or {}).get("lyric") or "").strip()
                if not raw_lrc or "[" not in raw_lrc:
                    continue

                has_official_trans = bool(raw_tlyric and "[" in raw_tlyric)
                final_lrc = merge_bilingual_lrc(raw_lrc, raw_tlyric) if has_official_trans else raw_lrc

                fake_item = {"trackName": s_name, "artistName": s_artist, "duration": s_dur}
                score = _score_lyrics_candidate(fake_item, clean_title, clean_artist, duration, True) + 12.0
                if has_official_trans:
                    score += 22.0
                candidates.append(
                    {
                        "id": f"ne_{sid}",
                        "title": s_name,
                        "artist": s_artist + (" · 官方双语" if has_official_trans else " · 网易云"),
                        "album": s_album,
                        "duration": s_dur,
                        "has_synced": True,
                        "has_bilingual": has_official_trans,
                        "lrc": final_lrc,
                        "score": score,
                    }
                )
            if any(c["score"] >= 165 for c in candidates):
                break
        except Exception:
            continue

    candidates.sort(key=lambda x: x["score"], reverse=True)
    return candidates[:limit]


def search_lrclib(
    title: str,
    artist: str = "",
    duration: float = 0.0,
    limit: int = 8,
) -> List[Dict[str, Any]]:
    """Search synced/plain lyrics from NetEase public catalog + LRCLIB open API (dual engine)."""
    clean_title = clean_search_term(title)
    clean_artist = clean_search_term(artist)
    if clean_artist in ("未知歌手", "Unknown", "Various Artists", "群星"):
        clean_artist = ""

    if not clean_title:
        return []

    candidates: List[Dict[str, Any]] = []
    # Engine 1: NetEase public lyrics (excels at Chinese hits & official human bilingual tlyric)
    try:
        candidates.extend(search_netease_lyrics(clean_title, clean_artist, duration, limit=4))
    except Exception:
        pass

    queries: List[Dict[str, str]] = []
    if clean_artist:
        queries.append({"track_name": clean_title, "artist_name": clean_artist})
        queries.append({"track_name": clean_artist, "artist_name": clean_title})
        queries.append({"q": f"{clean_title} {clean_artist}"})
    queries.append({"q": clean_title})

    seen_ids = set()
    for params in queries:
        try:
            resp = requests.get(
                "https://lrclib.net/api/search",
                params=params,
                headers=HEADERS,
                timeout=7,
            )
            if resp.status_code != 200:
                continue
            items = resp.json()
            if not isinstance(items, list):
                continue
            for item in items:
                lid = item.get("id")
                if lid in seen_ids:
                    continue
                synced = (item.get("syncedLyrics") or "").strip()
                plain = (item.get("plainLyrics") or "").strip()
                if not synced and not plain:
                    continue
                seen_ids.add(lid)
                cand_dur = float(item.get("duration") or 0)
                score = _score_lyrics_candidate(
                    item, clean_title, clean_artist, duration, bool(synced)
                )
                candidates.append(
                    {
                        "id": lid,
                        "title": item.get("trackName") or "",
                        "artist": item.get("artistName") or "",
                        "album": item.get("albumName") or "",
                        "duration": cand_dur,
                        "has_synced": bool(synced),
                        "lrc": synced or plain,
                        "score": score,
                    }
                )
            if any(c["has_synced"] and c["score"] >= 165 for c in candidates):
                break
        except Exception:
            continue

    candidates.sort(key=lambda x: x["score"], reverse=True)
    return candidates[:limit]


def _score_lyrics_candidate(
    item: Dict[str, Any],
    clean_title: str,
    clean_artist: str,
    duration: float,
    has_synced: bool,
) -> float:
    score = 100.0 if has_synced else 20.0
    t_cand = (item.get("trackName") or "").lower().strip()
    a_cand = (item.get("artistName") or "").lower().strip()
    t_q = clean_title.lower().strip()
    a_q = clean_artist.lower().strip()

    if t_cand == t_q:
        score += 35.0
    elif t_q in t_cand or t_cand in t_q:
        score += 18.0

    if a_q:
        if a_cand == a_q:
            score += 25.0
        elif a_q in a_cand or a_cand in a_q:
            score += 14.0

    cand_dur = float(item.get("duration") or 0)
    if duration > 10 and cand_dur > 10:
        diff = abs(cand_dur - duration)
        if diff <= 3:
            score += 45.0
        elif diff <= 8:
            score += 28.0
        elif diff <= 18:
            score += 12.0
        elif diff > 60:
            score -= 25.0

    return score


def auto_fetch_best_lyrics(
    title: str, artist: str = "", duration: float = 0.0, require_synced: bool = False
) -> Tuple[str, Optional[Dict[str, Any]]]:
    cands = search_lrclib(title, artist, duration, limit=5)
    if require_synced:
        cands = [c for c in cands if c.get("has_synced") and has_synced_timestamps(c.get("lrc") or "")]
    if not cands:
        return "", None
    best = cands[0]
    lrc = best["lrc"]
    # Automatically attach Chinese bilingual translation for foreign-language songs!
    try:
        bilingual_lrc, _ = make_bilingual_lrc(lrc)
        lrc = bilingual_lrc
    except Exception:
        pass
    return lrc, best


def search_covers(query: str, limit: int = 8) -> List[Dict[str, Any]]:
    """Search public album cover metadata via iTunes Search API."""
    q = clean_search_term(query)
    if not q:
        return []

    results: List[Dict[str, Any]] = []
    seen_urls = set()

    for country, lang in (("CN", "zh_cn"), ("TW", "zh_tw"), ("US", "en_us")):
        try:
            resp = requests.get(
                "https://itunes.apple.com/search",
                params={"term": q, "entity": "song", "limit": limit, "country": country, "lang": lang},
                headers=HEADERS,
                timeout=6,
            )
            if resp.status_code != 200:
                continue
            data = resp.json()
            for item in data.get("results", []):
                art = item.get("artworkUrl100") or item.get("artworkUrl60") or ""
                if not art:
                    continue
                hi_res = re.sub(r"\d+x\d+bb\.", "600x600bb.", art)
                if hi_res in seen_urls:
                    continue
                seen_urls.add(hi_res)
                results.append(
                    {
                        "title": item.get("trackName") or "",
                        "artist": item.get("artistName") or "",
                        "album": item.get("collectionName") or "",
                        "cover_url": hi_res,
                        "thumb_url": art,
                    }
                )
            if len(results) >= 4:
                break
        except Exception:
            continue

    return results[:limit]


def extract_theme_color(image_path: Path) -> str:
    """Extract a rich, pleasant ambient accent color from a cover image."""
    try:
        with Image.open(image_path) as img:
            rgb = img.convert("RGB").resize((48, 48))
            pixels = list(rgb.getdata())
            # Prefer vivid mid-tone pixels over near-black or near-white
            scored = []
            for r, g, b in pixels:
                mx = max(r, g, b)
                mn = min(r, g, b)
                sat = (mx - mn) / (mx + 1.0)
                lum = 0.299 * r + 0.587 * g + 0.114 * b
                if 35 < lum < 215 and sat > 0.22:
                    scored.append((sat * (1 - abs(lum - 115) / 140), r, g, b))
            if scored:
                scored.sort(reverse=True)
                top = scored[: max(1, len(scored) // 5)]
                r = int(sum(x[1] for x in top) / len(top))
                g = int(sum(x[2] for x in top) / len(top))
                b = int(sum(x[3] for x in top) / len(top))
            else:
                r = int(sum(p[0] for p in pixels) / len(pixels))
                g = int(sum(p[1] for p in pixels) / len(pixels))
                b = int(sum(p[2] for p in pixels) / len(pixels))
                r, g, b = max(48, min(195, r)), max(48, min(195, g)), max(48, min(195, b))
            return f"#{r:02x}{g:02x}{b:02x}"
    except Exception:
        return "#c20c0c"


def save_cover_bytes(raw_bytes: bytes, seed_name: str = "cover") -> Tuple[str, str]:
    """Validate and save cover bytes as JPEG in COVERS_DIR; return (filename, theme_color)."""
    COVERS_DIR.mkdir(parents=True, exist_ok=True)
    digest = hashlib.sha1(raw_bytes[:65536] + seed_name.encode("utf-8", errors="ignore")).hexdigest()[:16]
    file_name = f"cov_{digest}.jpg"
    dest = COVERS_DIR / file_name

    with Image.open(io.BytesIO(raw_bytes)) as img:
        img = img.convert("RGB")
        img.thumbnail((800, 800), Image.Resampling.LANCZOS)
        img.save(dest, format="JPEG", quality=88, optimize=True)

    color = extract_theme_color(dest)
    return file_name, color


def download_cover_from_url(url: str, seed_name: str = "cover") -> Tuple[str, str]:
    resp = requests.get(url, headers=HEADERS, timeout=8)
    resp.raise_for_status()
    return save_cover_bytes(resp.content, seed_name=seed_name)


def smart_disambiguate_pair(part_a: str, part_b: str) -> Tuple[str, str]:
    """
    Given two parts from 'A - B' filename (when no embedded tags exist),
    query iTunes public catalog to automatically decide whether it is 'Title - Artist' or 'Artist - Title'.
    Defaults to (part_a as title, part_b as artist) which matches Chinese download sites (歌名 - 歌手).
    """
    a = clean_search_term(part_a)
    b = clean_search_term(part_b)
    if not a or not b:
        return (a or part_a, b or part_b or "未知歌手")

    def _norm(s: str) -> str:
        return re.sub(r"[\s\-_·•()（）\[\]【】《》'\".,!?，。！？]", "", (s or "").lower())

    na, nb = _norm(a), _norm(b)
    score_ab = 0  # A=title, B=artist
    score_ba = 0  # B=title, A=artist

    cands = search_covers(f"{a} {b}", limit=8)
    for c in cands:
        nt = _norm(c.get("title") or "")
        nar = _norm(c.get("artist") or "")
        if not nt or not nar:
            continue
        # Check A=title, B=artist
        if na == nt:
            score_ab += 40
        elif na and (na in nt or nt in na):
            score_ab += 20
        if nb == nar:
            score_ab += 40
        elif nb and (nb in nar or nar in nb):
            score_ab += 20

        # Check B=title, A=artist
        if nb == nt:
            score_ba += 40
        elif nb and (nb in nt or nt in nb):
            score_ba += 20
        if na == nar:
            score_ba += 40
        elif na and (na in nar or nar in na):
            score_ba += 20

    # Cross-check with LRCLIB (rich Chinese track/artist database) if iTunes was inconclusive
    if abs(score_ba - score_ab) < 25:
        for lc in search_lrclib(b, a, limit=4) + search_lrclib(a, b, limit=4):
            nt = _norm(lc.get("title") or "")
            nar = _norm(lc.get("artist") or "")
            if not nt:
                continue
            if na == nt:
                score_ab += 35
            elif na and (na in nt or nt in na):
                score_ab += 15
            if nb and nar and (nb == nar or nb in nar or nar in nb):
                score_ab += 25
            if nb == nt:
                score_ba += 35
            elif nb and (nb in nt or nt in nb):
                score_ba += 15
            if na and nar and (na == nar or na in nar or nar in na):
                score_ba += 25

    if score_ba > score_ab + 15:
        return (part_b.strip(), part_a.strip())
    return (part_a.strip(), part_b.strip())


def auto_fetch_best_cover(title: str, artist: str = "") -> Tuple[str, str, str]:
    """Fetch best cover from iTunes; returns (cover_file, theme_color, album_name)."""
    clean_artist = "" if artist in ("未知歌手", "Unknown", "") else artist
    query = f"{title} {clean_artist}".strip()
    cands = search_covers(query, limit=6)
    if not cands and clean_artist:
        cands = search_covers(title, limit=4)

    # Prefer original studio releases over live/variety-show covers
    tl = clean_search_term(title).lower()
    al = clean_search_term(clean_artist).lower()
    bad_kw = ("live", "现场", "偶像练习生", "好声音", "歌手", "翻唱", "伴奏", "karaoke", "instrumental", "remix", "dj", "cover", "表演曲目")
    title_wants_live = any(k in title.lower() for k in ("live", "现场", "remix", "dj"))

    def _cov_score(c: Dict[str, Any]) -> int:
        s = 0
        raw_t = (c.get("title") or "").lower()
        raw_alb = (c.get("album") or "").lower()
        ct = clean_search_term(raw_t).lower()
        ca = clean_search_term(c.get("artist") or "").lower()
        if ct == tl:
            s += 55
        elif tl and (tl in ct or ct in tl):
            s += 25
        if al and (al == ca or al in ca or ca in al):
            s += 35
        if not title_wants_live:
            if any(k in raw_t or k in raw_alb for k in bad_kw):
                s -= 65
        if "精选" not in raw_alb and "greatest" not in raw_alb and "collection" not in raw_alb:
            s += 10
        return s

    cands.sort(key=_cov_score, reverse=True)
    for cand in cands:
        try:
            cov_file, color = download_cover_from_url(cand["cover_url"], seed_name=query)
            return cov_file, color, cand.get("album") or ""
        except Exception:
            continue
    return "", "#c20c0c", ""
