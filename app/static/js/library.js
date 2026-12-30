/**
 * CloudTune Desktop LibraryEngine (aligned with Android LibraryEngine.java):
 * - A-Z Chinese Pinyin & Latin initial indexing
 * - Multi-version albums & Disc 1 / Disc 2 multi-disc grouping
 * - Flat folders & hierarchical folder tree
 * - Artists, Album Artists, Years, Genres, Smart Playlists & Custom Categories
 */

// Standard Chinese pinyin boundary characters for A-Z initial lookup (zero external dependencies)
const PY_BOUNDARIES = [
  ["A", "阿"], ["B", "芭"], ["C", "擦"], ["D", "搭"], ["E", "蛾"], ["F", "发"], ["G", "噶"],
  ["H", "哈"], ["J", "击"], ["K", "喀"], ["L", "垃"], ["M", "妈"], ["N", "拿"], ["O", "哦"],
  ["P", "啪"], ["Q", "期"], ["R", "然"], ["S", "撒"], ["T", "塌"], ["W", "挖"], ["X", "昔"],
  ["Y", "压"], ["Z", "匝"],
];

let _zhCollator = null;
try {
  _zhCollator = new Intl.Collator("zh-Hans-CN", { sensitivity: "base" });
} catch (_) {
  _zhCollator = null;
}

export function getInitialLetter(text) {
  const s = String(text || "").trim();
  if (!s) return "#";
  const ch = s[0];
  if (/[A-Za-z]/.test(ch)) return ch.toUpperCase();
  if (/[0-9]/.test(ch)) return "#";
  if (/[\u4e00-\u9fff]/.test(ch) && _zhCollator) {
    if (_zhCollator.compare(ch, PY_BOUNDARIES[0][1]) < 0) return "#";
    for (let i = PY_BOUNDARIES.length - 1; i >= 0; i--) {
      if (_zhCollator.compare(ch, PY_BOUNDARIES[i][1]) >= 0) {
        return PY_BOUNDARIES[i][0];
      }
    }
  }
  return "#";
}

export function splitArtistNames(artistStr) {
  const raw = (artistStr || "").trim();
  if (!raw) return ["未知歌手"];
  const hasCjk = /[\u4e00-\u9fff]/.test(raw);
  const sep = hasCjk
    ? /\s*(?:、|;|；|\/|\s+&\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*/i
    : /\s*(?:、|;|；|\s+\/\s+|\s+&\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*/i;
  const parts = raw
    .split(sep)
    .map((s) => s.trim())
    .filter(Boolean);
  return parts.length ? [...new Set(parts)] : [raw];
}

export function normalizePathSegs(pathStr) {
  return String(pathStr || "")
    .replace(/\\/g, "/")
    .split("/")
    .map((s) => s.trim())
    .filter(Boolean);
}

export function buildFlatFolders(tracks) {
  const map = new Map();
  for (const t of tracks) {
    const pathStr = (t.folder_path || "Library").trim();
    const name = (t.folder_name || "Library").trim();
    const key = pathStr.toLowerCase();
    if (!map.has(key)) {
      map.set(key, { key, name, path: pathStr, tracks: [], coverUrl: "" });
    }
    const e = map.get(key);
    e.tracks.push(t);
    if (!e.coverUrl && t.cover_url) e.coverUrl = t.cover_url;
  }
  return [...map.values()].sort((a, b) => b.tracks.length - a.tracks.length || a.name.localeCompare(b.name, "zh-CN"));
}

export function buildFolderTree(tracks) {
  const root = { name: "根目录", path: "", children: new Map(), tracks: [], totalCount: 0, coverUrl: "" };
  for (const t of tracks) {
    const segs = normalizePathSegs(t.folder_path || t.folder_name || "Library");
    // Trim common leading drive/cloud prefix for cleaner hierarchy when possible
    let startIdx = 0;
    const lowerSegs = segs.map((s) => s.toLowerCase());
    const ctIdx = lowerSegs.lastIndexOf("cloudtune_music");
    const libIdx = lowerSegs.lastIndexOf("library");
    if (ctIdx >= 0) startIdx = ctIdx;
    else if (libIdx >= 0) startIdx = libIdx;
    const relSegs = segs.slice(startIdx);
    const effective = relSegs.length ? relSegs : ["Library"];

    let node = root;
    node.totalCount += 1;
    if (!node.coverUrl && t.cover_url) node.coverUrl = t.cover_url;
    let accPath = "";
    for (const seg of effective) {
      accPath = accPath ? `${accPath}/${seg}` : seg;
      if (!node.children.has(seg)) {
        node.children.set(seg, { name: seg, path: accPath, children: new Map(), tracks: [], totalCount: 0, coverUrl: "" });
      }
      node = node.children.get(seg);
      node.totalCount += 1;
      if (!node.coverUrl && t.cover_url) node.coverUrl = t.cover_url;
    }
    node.tracks.push(t);
  }
  return root;
}

export function getTreeNodeByPath(root, relPath) {
  if (!relPath) return root;
  const segs = normalizePathSegs(relPath);
  let node = root;
  for (const s of segs) {
    if (!node.children.has(s)) return root;
    node = node.children.get(s);
  }
  return node;
}

export function collectAllNodeTracks(node) {
  const out = [...node.tracks];
  for (const child of node.children.values()) {
    out.push(...collectAllNodeTracks(child));
  }
  return out;
}

/**
 * Multi-version Album Index:
 * Distinguishes editions/versions (e.g. "范特西" vs "范特西 [24bit Remastered]")
 * and tracks multi-disc count (Disc 1 / Disc 2 ...).
 */
export function buildAlbumsIndex(tracks) {
  const map = new Map();
  for (const t of tracks) {
    const rawAlbum = (t.album || "").trim() || "单曲 / 未知专辑";
    const version = (t.album_version || "").trim();
    const key = `${rawAlbum.toLowerCase()}||${version.toLowerCase()}`;
    if (!map.has(key)) {
      map.set(key, {
        key,
        name: rawAlbum,
        version,
        displayName: version ? `${rawAlbum} · ${version}` : rawAlbum,
        artists: new Set(),
        years: new Set(),
        discs: new Set(),
        tracks: [],
        coverUrl: "",
      });
    }
    const e = map.get(key);
    e.tracks.push(t);
    const artistDisp = (t.album_artist || t.artist || "").trim();
    if (artistDisp) e.artists.add(artistDisp);
    if (t.year) e.years.add(t.year);
    e.discs.add(Math.max(1, Number(t.disc_number || 1)));
    if (!e.coverUrl && t.cover_url) e.coverUrl = t.cover_url;
  }

  return [...map.values()]
    .map((e) => {
      const sortedTracks = [...e.tracks].sort((a, b) => {
        const da = Math.max(1, Number(a.disc_number || 1));
        const db = Math.max(1, Number(b.disc_number || 1));
        if (da !== db) return da - db;
        const ta = Number(a.track_number || 0);
        const tb = Number(b.track_number || 0);
        if (ta !== tb) return (ta || 9999) - (tb || 9999);
        return (a.title || "").localeCompare(b.title || "", "zh-CN");
      });
      return {
        key: e.key,
        name: e.name,
        version: e.version,
        displayName: e.displayName,
        artist: [...e.artists].slice(0, 2).join(" / ") || "群星",
        year: [...e.years][0] || "",
        discCount: e.discs.size,
        tracks: sortedTracks,
        coverUrl: e.coverUrl,
      };
    })
    .sort((a, b) => b.tracks.length - a.tracks.length || a.displayName.localeCompare(b.displayName, "zh-CN"));
}

export function groupAlbumTracksByDisc(tracks) {
  const discMap = new Map();
  for (const t of tracks) {
    const d = Math.max(1, Number(t.disc_number || 1));
    if (!discMap.has(d)) discMap.set(d, []);
    discMap.get(d).push(t);
  }
  return [...discMap.entries()]
    .sort((a, b) => a[0] - b[0])
    .map(([disc, list]) => ({ disc, tracks: list }));
}

export function buildArtistsIndex(tracks) {
  const map = new Map();
  for (const t of tracks) {
    for (const name of splitArtistNames(t.artist)) {
      const key = name.toLowerCase();
      if (!map.has(key)) {
        map.set(key, { key, name, tracks: [], albums: new Set(), coverUrl: "" });
      }
      const e = map.get(key);
      e.tracks.push(t);
      if (t.album && t.album.trim()) e.albums.add(t.album.trim());
      if (!e.coverUrl && t.cover_url) e.coverUrl = t.cover_url;
    }
  }
  return [...map.values()].sort((a, b) => b.tracks.length - a.tracks.length || a.name.localeCompare(b.name, "zh-CN"));
}

export function buildAlbumArtistsIndex(tracks) {
  const map = new Map();
  for (const t of tracks) {
    const primary = (t.album_artist || "").trim() || splitArtistNames(t.artist)[0] || "未知专辑歌手";
    const key = primary.toLowerCase();
    if (!map.has(key)) {
      map.set(key, { key, name: primary, tracks: [], albums: new Set(), coverUrl: "" });
    }
    const e = map.get(key);
    e.tracks.push(t);
    if (t.album && t.album.trim()) e.albums.add(t.album.trim());
    if (!e.coverUrl && t.cover_url) e.coverUrl = t.cover_url;
  }
  return [...map.values()].sort((a, b) => b.tracks.length - a.tracks.length || a.name.localeCompare(b.name, "zh-CN"));
}

export function buildYearsIndex(tracks) {
  const map = new Map();
  for (const t of tracks) {
    const yr = (t.year || "").trim() || "未知年份";
    if (!map.has(yr)) map.set(yr, { key: yr, name: yr, tracks: [], coverUrl: "" });
    const e = map.get(yr);
    e.tracks.push(t);
    if (!e.coverUrl && t.cover_url) e.coverUrl = t.cover_url;
  }
  return [...map.values()].sort((a, b) => {
    if (a.name === "未知年份") return 1;
    if (b.name === "未知年份") return -1;
    return b.name.localeCompare(a.name);
  });
}

export function buildGenresIndex(tracks) {
  const map = new Map();
  for (const t of tracks) {
    const raw = (t.genre || "").trim();
    const list = raw ? raw.split(/[;,/、]+/).map((s) => s.trim()).filter(Boolean) : ["未分类流派"];
    for (const g of list) {
      const key = g.toLowerCase();
      if (!map.has(key)) map.set(key, { key, name: g, tracks: [], coverUrl: "" });
      const e = map.get(key);
      e.tracks.push(t);
      if (!e.coverUrl && t.cover_url) e.coverUrl = t.cover_url;
    }
  }
  return [...map.values()].sort((a, b) => {
    if (a.name === "未分类流派") return 1;
    if (b.name === "未分类流派") return -1;
    return b.tracks.length - a.tracks.length || a.name.localeCompare(b.name, "zh-CN");
  });
}

export function buildSmartPlaylists(tracks) {
  const liked = tracks.filter((t) => t.liked);
  const recentAdded = [...tracks]
    .sort((a, b) => String(b.created_at || "").localeCompare(String(a.created_at || "")) || b.id - a.id)
    .slice(0, 80);
  const recentPlayed = tracks
    .filter((t) => (t.last_played_at || "").trim() || Number(t.play_count || 0) > 0)
    .sort((a, b) => String(b.last_played_at || "").localeCompare(String(a.last_played_at || "")) || (b.play_count || 0) - (a.play_count || 0))
    .slice(0, 80);
  return [
    { id: "smart:liked", name: "我喜欢的音乐", desc: "红心收藏精选", icon: "♥", tracks: liked, coverUrl: liked.find((t) => t.cover_url)?.cover_url || "" },
    { id: "smart:recent_added", name: "最近添加", desc: "最新入库曲目", icon: "✦", tracks: recentAdded, coverUrl: recentAdded.find((t) => t.cover_url)?.cover_url || "" },
    { id: "smart:recent_played", name: "最近播放", desc: "常听与历史回味", icon: "◷", tracks: recentPlayed, coverUrl: recentPlayed.find((t) => t.cover_url)?.cover_url || "" },
  ];
}

export function matchCustomCategoryTracks(tracks, customRule) {
  if (!customRule) return [];
  const kw = (customRule.keyword || "").trim().toLowerCase();
  const onlyLossless = Boolean(customRule.only_lossless);
  const onlyHires = Boolean(customRule.only_hires);
  const onlyLiked = Boolean(customRule.only_liked);
  return tracks.filter((t) => {
    if (onlyHires && t.quality_tier !== "hires") return false;
    if (onlyLossless && !t.is_lossless) return false;
    if (onlyLiked && !t.liked) return false;
    if (!kw) return true;
    return (
      (t.title || "").toLowerCase().includes(kw) ||
      (t.artist || "").toLowerCase().includes(kw) ||
      (t.album || "").toLowerCase().includes(kw) ||
      (t.genre || "").toLowerCase().includes(kw) ||
      (t.year || "").toLowerCase().includes(kw) ||
      (t.folder_name || "").toLowerCase().includes(kw) ||
      (t.format_label || "").toLowerCase().includes(kw)
    );
  });
}

export const BUILTIN_CATEGORIES = [
  { id: "folders", title: "文件夹", sub: "按本地与云盘目录平铺", icon: "folder" },
  { id: "folder_tree", title: "分层文件夹", sub: "多级目录树层级浏览", icon: "tree" },
  { id: "albums", title: "专辑", sub: "多版本区分 · 多碟分段", icon: "album" },
  { id: "artists", title: "歌手", sub: "按演唱者聚合全部作品", icon: "artist" },
  { id: "album_artists", title: "专辑歌手", sub: "按主专辑艺术家规整", icon: "album_artist" },
  { id: "playlists", title: "歌单", sub: "智能歌单 · M3U8 导入导出", icon: "playlist" },
  { id: "years", title: "年份", sub: "按发行年代回顾音乐", icon: "year" },
  { id: "genres", title: "流派", sub: "按风格流派筛选聆听", icon: "genre" },
];
