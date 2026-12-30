package com.cloudtune.musichub;

import android.content.Context;
import android.net.Uri;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Poweramp-grade library intelligence engine:
 * - Missing-tag fallback inference from filename & folder structure (no wall of "Unknown Artist/Album")
 * - Multi-version album disambiguation (Standard / Deluxe / Live / Remastered / Year / Distinct Folder)
 * - Automatic multi-disc detection (DISCNUMBER tag + path/filename CD1/CD2, Disc 1/Disc 2, D1/D2, 1-01/2-01)
 *   producing ordered Disc 1 -> tracks (1,2,3...) -> Disc 2 -> tracks (1,2,3...) sections (hidden for single-disc)
 * - Album Artists grouping (keeps collaborations on one album unified)
 * - Smart playlists (Liked / Recently Added / Recently Played), sorting, Pinyin A-Z quick index
 * - .m3u / .m3u8 playlist import & export
 */
public class LibraryEngine {

    public static final String SORT_TRACK = "track";
    public static final String SORT_TITLE = "title";
    public static final String SORT_ADDED = "added";
    public static final String SORT_FORMAT = "format";

    private static final Pattern DISC_FOLDER_RE = Pattern.compile(
            "(?i)^(?:cd|disc|disk|d)\\s*0?(\\d{1,2})(?:\\b|\\s*[-_:].*|$)"
    );
    private static final Pattern DISC_IN_TEXT_RE = Pattern.compile(
            "(?i)(?:^|[\\s(\\[【_\\-/])(?:cd|disc|disk)\\s*0?(\\d{1,2})(?:$|[\\s)\\]】_\\-/\\.])"
    );
    private static final Pattern DISC_TRACK_PREFIX_RE = Pattern.compile(
            "^\\s*([1-9])\\s*[-._]\\s*0?(\\d{1,2})(?:\\s*[\\s.\\-_、]|$)"
    );
    private static final Pattern TRACK_PREFIX_RE = Pattern.compile(
            "^\\s*0?(\\d{1,3})\\s*[.\\-_、\\s]+(.+)$"
    );
    private static final Pattern VERSION_KEYWORDS_RE = Pattern.compile(
            "(?i)(deluxe|remaster(?:ed)?|live|special\\s*edition|expanded|anniversary|acoustic|unplugged|"
                    + "bonus|collector|limited|sacd|hi[- ]?res|24\\s*bit|mqa|japan(?:ese)?|ost|soundtrack|"
                    + "豪华版|典藏版|重制版|纪念版|现场版|演唱会|限定版|精选|原声带)"
    );
    private static final Pattern BRACKET_EDITION_RE = Pattern.compile(
            "[(\\[【]([^)\\]】]{2,32})[)\\]】]"
    );

    public static class AlbumGroup {
        public String groupKey;
        public String albumName;
        public String albumArtist;
        public String editionLabel; // e.g. "Deluxe · 2021" or "2019"
        public int year;
        public String coverPath;
        public boolean hasMultiDisc;
        public final List<Models.Track> tracks = new ArrayList<>();
    }

    public static class AlbumDetailRow {
        public final boolean isHeader;
        public final String headerTitle; // e.g. "Disc 1 · 12 首"
        public final Models.Track track;

        public static AlbumDetailRow header(String title) {
            return new AlbumDetailRow(true, title, null);
        }

        public static AlbumDetailRow track(Models.Track t) {
            return new AlbumDetailRow(false, "", t);
        }

        private AlbumDetailRow(boolean isHeader, String headerTitle, Models.Track track) {
            this.isHeader = isHeader;
            this.headerTitle = headerTitle;
            this.track = track;
        }
    }

    public static class FlatFolder {
        public String dirPath;     // relative directory path
        public String displayName; // leaf folder name (or "Parent / Leaf" if duplicated)
        public String coverPath;
        public final List<Models.Track> tracks = new ArrayList<>();
    }

    // ==================== 1. Smart Tag Fallbacks & Multi-Disc Resolution ====================

    public static String getDirPath(Models.Track t) {
        if (t == null || t.relativePath == null) return "";
        String norm = t.relativePath.replace('\\', '/').trim();
        while (norm.startsWith("/")) norm = norm.substring(1);
        int sl = norm.lastIndexOf('/');
        return sl > 0 ? norm.substring(0, sl) : "";
    }

    /** Strip trailing CD1 / Disc 2 directory segment so multi-disc subfolders unify into one parent album dir. */
    public static String getCanonicalAlbumDir(Models.Track t) {
        String dir = getDirPath(t);
        if (dir.isEmpty()) return "";
        String[] segs = dir.split("/");
        int end = segs.length;
        while (end > 0 && isDiscSubfolderName(segs[end - 1])) {
            end--;
        }
        if (end <= 0) return dir;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < end; i++) {
            if (i > 0) sb.append('/');
            sb.append(segs[i]);
        }
        return sb.toString();
    }

    public static boolean isDiscSubfolderName(String seg) {
        if (seg == null) return false;
        return DISC_FOLDER_RE.matcher(seg.trim()).matches();
    }

    public static int resolveDiscNumber(Models.Track t) {
        if (t == null) return 0;
        if (t.discNumber > 0) return t.discNumber;
        // 1) Check directory segments (bottom-up) for CD1 / Disc 2 / D2
        String dir = getDirPath(t);
        if (!dir.isEmpty()) {
            String[] segs = dir.split("/");
            for (int i = segs.length - 1; i >= 0; i--) {
                String seg = segs[i].trim();
                Matcher fm = DISC_FOLDER_RE.matcher(seg);
                if (fm.matches()) {
                    try {
                        int d = Integer.parseInt(fm.group(1));
                        if (d > 0 && d <= 50) return d;
                    } catch (Exception ignored) {}
                }
                Matcher im = DISC_IN_TEXT_RE.matcher(seg);
                if (im.find()) {
                    try {
                        int d = Integer.parseInt(im.group(1));
                        if (d > 0 && d <= 50) return d;
                    } catch (Exception ignored) {}
                }
            }
        }
        // 2) Check filename for CD1/Disc 2 OR leading "1-01" / "2-03" disc-track pattern
        String fn = t.fileName == null ? "" : t.fileName.trim();
        if (!fn.isEmpty()) {
            Matcher fm = DISC_IN_TEXT_RE.matcher(fn);
            if (fm.find()) {
                try {
                    int d = Integer.parseInt(fm.group(1));
                    if (d > 0 && d <= 50) return d;
                } catch (Exception ignored) {}
            }
            Matcher dt = DISC_TRACK_PREFIX_RE.matcher(fn);
            if (dt.find()) {
                try {
                    int d = Integer.parseInt(dt.group(1));
                    int tr = Integer.parseInt(dt.group(2));
                    if (d >= 1 && d <= 9 && tr >= 1 && tr <= 99) return d;
                } catch (Exception ignored) {}
            }
        }
        return 0;
    }

    public static int resolveTrackNumber(Models.Track t) {
        if (t == null) return 0;
        if (t.trackNumber > 0) return t.trackNumber;
        String fn = t.fileName == null ? "" : t.fileName.trim();
        if (fn.isEmpty()) return 0;
        // Remove extension
        int dot = fn.lastIndexOf('.');
        String stem = dot > 0 ? fn.substring(0, dot) : fn;
        // 1) "1-01 Song" -> track 1
        Matcher dt = DISC_TRACK_PREFIX_RE.matcher(stem);
        if (dt.find()) {
            try { return Integer.parseInt(dt.group(2)); } catch (Exception ignored) {}
        }
        // 2) "01. Song" or "03 - Song" -> track 1 / 3 (skip 4-digit years)
        Matcher tp = TRACK_PREFIX_RE.matcher(stem);
        if (tp.matches()) {
            try {
                int n = Integer.parseInt(tp.group(1));
                if (n > 0 && n <= 300) return n;
            } catch (Exception ignored) {}
        }
        return 0;
    }

    public static final String VARIOUS_ARTISTS_DISPLAY = "群星 / Various Artists";

    private static String cleanMetaText(String s) {
        if (s == null) return "";
        return s.replace("\u0000", "").replace("\uFEFF", "").trim();
    }

    public static String normalizeGroupText(String s) {
        String cleaned = cleanMetaText(s).replace('\u3000', ' ');
        if (cleaned.isEmpty()) return "";
        return cleaned.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public static boolean isVariousArtistsMarker(String s) {
        String n = normalizeGroupText(s);
        return n.equals("various artists") || n.equals("various") || n.equals("va")
                || n.equals("v.a.") || n.equals("v/a") || n.equals("群星")
                || n.equals("群星 / various artists") || n.equals("群星/various artists")
                || n.equals("various artists / 群星") || n.equals("合辑");
    }

    private static boolean isUnknownArtistText(String s) {
        String n = normalizeGroupText(s);
        return n.isEmpty() || n.equals("未知歌手") || n.equals("unknown") || n.equals("unknown artist");
    }

    private static String extractPrimaryArtist(String artist) {
        String a = cleanMetaText(artist);
        if (isUnknownArtistText(a)) return "";
        // Normalize collaborations ("A / B", "A & B", "A feat. B", "A、B") to primary artist
        String[] split = a.split("(?i)\\s*(?:/|&|,|、|feat\\.?|ft\\.?|with|x|×)\\s*");
        if (split.length > 0 && !split[0].trim().isEmpty()) {
            return split[0].trim();
        }
        return a;
    }

    public static String getEffectiveAlbumArtist(Models.Track t) {
        if (t == null) return "未知歌手";
        String aa = cleanMetaText(t.albumArtist);
        if (!isUnknownArtistText(aa)) {
            return isVariousArtistsMarker(aa) ? VARIOUS_ARTISTS_DISPLAY : aa;
        }
        String primary = extractPrimaryArtist(t.artist);
        return primary.isEmpty() ? "未知歌手" : primary;
    }

    public static String getEffectiveAlbumName(Models.Track t) {
        if (t == null) return "未分类专辑";
        String alb = cleanMetaText(t.album);
        if (!alb.isEmpty()
                && !"未知专辑".equals(alb)
                && !"unknown".equalsIgnoreCase(alb)
                && !"unknown album".equalsIgnoreCase(alb)) {
            return alb;
        }
        String cdir = getCanonicalAlbumDir(t);
        if (!cdir.isEmpty()) {
            int sl = cdir.lastIndexOf('/');
            String leaf = sl >= 0 ? cdir.substring(sl + 1).trim() : cdir.trim();
            if (!isGenericRootFolder(leaf)) {
                return leaf;
            }
        }
        return "单曲精选";
    }

    private static boolean isGenericRootFolder(String name) {
        if (name == null || name.isEmpty()) return true;
        String low = name.trim().toLowerCase(Locale.ROOT);
        return low.equals("music") || low.equals("download") || low.equals("downloads")
                || low.equals("library") || low.equals("cloudtune_music")
                || low.equals("音频") || low.equals("音乐") || low.equals("本机音乐");
    }

    private static boolean isGenericContainerFolder(String name) {
        if (isGenericRootFolder(name)) return true;
        String low = name.trim().toLowerCase(Locale.ROOT);
        return low.equals("audio") || low.equals("song") || low.equals("songs")
                || low.equals("flac") || low.equals("mp3") || low.equals("lossless")
                || low.equals("qqmusic") || low.equals("netease") || low.equals("cloudmusic")
                || low.equals("kugou") || low.equals("kuwo")
                || low.equals("无损") || low.equals("下载") || low.equals("默认");
    }

    /**
     * Populate missing Title, Artist, Album, AlbumArtist, DiscNumber, TrackNumber from filename & directory
     * so obscure tracks lacking tags stay clean and organized.
     */
    public static void enrichTrackFallbacks(Models.Track t) {
        if (t == null) return;
        String fn = t.fileName == null ? "" : t.fileName.trim();
        int dot = fn.lastIndexOf('.');
        String stem = (dot > 0 ? fn.substring(0, dot) : fn).trim();

        // Strip leading track/disc prefix like "1-01 " or "01. " before parsing "Artist - Title"
        String cleanedStem = stem;
        Matcher dt = DISC_TRACK_PREFIX_RE.matcher(cleanedStem);
        if (dt.find()) {
            if (t.discNumber <= 0) {
                try { t.discNumber = Integer.parseInt(dt.group(1)); } catch (Exception ignored) {}
            }
            if (t.trackNumber <= 0) {
                try { t.trackNumber = Integer.parseInt(dt.group(2)); } catch (Exception ignored) {}
            }
            cleanedStem = cleanedStem.substring(dt.end()).trim();
        } else {
            Matcher tp = TRACK_PREFIX_RE.matcher(cleanedStem);
            if (tp.matches()) {
                if (t.trackNumber <= 0) {
                    try { t.trackNumber = Integer.parseInt(tp.group(1)); } catch (Exception ignored) {}
                }
                cleanedStem = tp.group(2).trim();
            }
        }

        boolean missingArtist = (t.artist == null || t.artist.trim().isEmpty() || "未知歌手".equals(t.artist.trim()));
        boolean missingTitle = (t.title == null || t.title.trim().isEmpty());

        if (missingTitle || missingArtist) {
            int sep = cleanedStem.indexOf(" - ");
            if (sep < 0) sep = cleanedStem.indexOf('-');
            if (sep > 0 && sep < cleanedStem.length() - 1) {
                String left = cleanedStem.substring(0, sep).trim();
                String right = cleanedStem.substring(sep + (cleanedStem.substring(sep).startsWith(" - ") ? 3 : 1)).trim();
                if (!left.isEmpty() && !right.isEmpty()) {
                    if (missingArtist) t.artist = left;
                    if (missingTitle) t.title = right;
                }
            }
        }
        if (t.title == null || t.title.trim().isEmpty()) {
            t.title = cleanedStem.isEmpty() ? (stem.isEmpty() ? "未命名歌曲" : stem) : cleanedStem;
        }
        if (t.artist == null || t.artist.trim().isEmpty()) {
            t.artist = "未知歌手";
        }
        if (t.album == null || t.album.trim().isEmpty() || "未知专辑".equals(t.album.trim())) {
            String cdir = getCanonicalAlbumDir(t);
            if (!cdir.isEmpty()) {
                int sl = cdir.lastIndexOf('/');
                String leaf = sl >= 0 ? cdir.substring(sl + 1).trim() : cdir.trim();
                if (!isGenericRootFolder(leaf)) {
                    t.album = leaf;
                }
            }
        }
        if (t.discNumber <= 0) t.discNumber = resolveDiscNumber(t);
        if (t.trackNumber <= 0) t.trackNumber = resolveTrackNumber(t);
        if (t.year <= 0) {
            String dir = getCanonicalAlbumDir(t);
            if (!dir.isEmpty()) t.year = EmbeddedTagReader.parseYearInt(dir);
        }
    }

    // ==================== 2. Multi-Version Album Grouping & Disc 1/Disc 2 Sections ====================

    private static String extractEditionHint(Models.Track t) {
        String cdir = getCanonicalAlbumDir(t);
        int sl = cdir.lastIndexOf('/');
        String folderLeaf = sl >= 0 ? cdir.substring(sl + 1).trim() : cdir.trim();
        String album = t.album == null ? "" : t.album.trim();

        StringBuilder hints = new StringBuilder();
        // Check explicit version keywords in folder name or album title
        Matcher mDir = VERSION_KEYWORDS_RE.matcher(folderLeaf);
        if (mDir.find()) {
            hints.append(mDir.group(1).trim());
        } else {
            Matcher mAlb = VERSION_KEYWORDS_RE.matcher(album);
            if (mAlb.find()) {
                hints.append(mAlb.group(1).trim());
            } else {
                // Check bracketed descriptor in folderLeaf (e.g. "Fantasy (2001 台版)")
                Matcher bm = BRACKET_EDITION_RE.matcher(folderLeaf);
                if (bm.find()) {
                    String inner = bm.group(1).trim();
                    if (!isDiscSubfolderName(inner)) hints.append(inner);
                }
            }
        }
        return hints.toString().trim();
    }

    private static final class TrackAlbumInfo {
        final Models.Track track;
        final String albName;
        final String normAlb;
        final String cdir;
        final String normDir;
        final String dirLeaf;
        final String normDirLeaf;
        final String edition;
        final String normEd;
        final String rawAa;
        final String normAa;
        final String rawArt;
        final String normArt;
        final String primArt;
        final String normPrimArt;
        final boolean aaIsVa;
        final boolean aaEmptyOrSameAsArtist;
        final int year;

        String artistGroupKey;
        String displayAlbumArtist;
        String baseKey;

        TrackAlbumInfo(Models.Track t) {
            this.track = t;
            this.albName = getEffectiveAlbumName(t);
            this.normAlb = normalizeGroupText(this.albName);
            this.cdir = getCanonicalAlbumDir(t);
            this.normDir = normalizeGroupText(this.cdir);
            int sl = this.cdir.lastIndexOf('/');
            this.dirLeaf = this.cdir.isEmpty() ? "" : (sl >= 0 ? this.cdir.substring(sl + 1).trim() : this.cdir.trim());
            this.normDirLeaf = normalizeGroupText(this.dirLeaf);
            this.edition = extractEditionHint(t);
            this.normEd = normalizeGroupText(this.edition);

            String cleanedAa = cleanMetaText(t.albumArtist);
            this.rawAa = isUnknownArtistText(cleanedAa) ? "" : cleanedAa;
            this.normAa = normalizeGroupText(this.rawAa);

            String cleanedArt = cleanMetaText(t.artist);
            this.rawArt = isUnknownArtistText(cleanedArt) ? "" : cleanedArt;
            this.normArt = normalizeGroupText(this.rawArt);
            this.primArt = extractPrimaryArtist(this.rawArt);
            this.normPrimArt = normalizeGroupText(this.primArt);

            this.aaIsVa = isVariousArtistsMarker(this.rawAa);
            this.aaEmptyOrSameAsArtist = this.rawAa.isEmpty()
                    || (!this.normArt.isEmpty() && this.normAa.equals(this.normArt))
                    || (!this.normPrimArt.isEmpty() && this.normAa.equals(this.normPrimArt));
            this.year = Math.max(0, t.year);
        }
    }

    private static void addToStringSetMap(Map<String, Set<String>> map, String key, String val) {
        if (val == null || val.isEmpty()) return;
        Set<String> set = map.get(key);
        if (set == null) {
            set = new HashSet<>();
            map.put(key, set);
        }
        set.add(val);
    }

    private static void addToIntSetMap(Map<String, Set<Integer>> map, String key, int val) {
        if (val <= 0) return;
        Set<Integer> set = map.get(key);
        if (set == null) {
            set = new HashSet<>();
            map.put(key, set);
        }
        set.add(val);
    }

    /**
     * Build compilation-aware and multi-version-aware AlbumGroups:
     * - Prioritizes normalized(album) + normalized(albumArtist) instead of album + track artist.
     * - When albumArtist is empty or equals the track artist, inspects same directory (and same release year)
     *   for multiple distinct artists sharing the same album name and merges them into one album shown as
     *   "群星 / Various Artists" while keeping every track's own artist intact.
     * - Splits into multiple albums only for genuinely distinct editions (different release years,
     *   explicit edition keywords, or explicit distinct release directories), unifying CD1/CD2 subfolders.
     */
    public static List<AlbumGroup> buildAlbumGroups(List<Models.Track> tracks, String queryLower) {
        if (tracks == null || tracks.isEmpty()) return new ArrayList<>();

        List<TrackAlbumInfo> infos = new ArrayList<>(tracks.size());
        Map<String, Set<String>> explicitSharedAaByAlbDir = new HashMap<>();
        Map<String, Set<String>> explicitSharedAaByAlbYear = new HashMap<>();
        Map<String, Set<String>> artistsByAlbDir = new HashMap<>();
        Map<String, Integer> countByAlbDir = new HashMap<>();
        Set<String> hasVaByAlbDir = new HashSet<>();
        Map<String, Set<String>> artistsByAlbYear = new HashMap<>();
        Set<String> hasVaByAlbYear = new HashSet<>();

        // Pass 1: gather per-directory and per-year album artist / compilation signals
        for (Models.Track t : tracks) {
            if (t == null) continue;
            TrackAlbumInfo info = new TrackAlbumInfo(t);
            infos.add(info);

            String dirKey = info.normAlb + "|dir:" + info.normDir;
            Integer dc = countByAlbDir.get(dirKey);
            countByAlbDir.put(dirKey, dc == null ? 1 : dc + 1);

            String yrKey = info.year > 0 ? (info.normAlb + "|yr:" + info.year) : "";

            if (!info.rawAa.isEmpty() && !info.aaIsVa && !info.aaEmptyOrSameAsArtist) {
                addToStringSetMap(explicitSharedAaByAlbDir, dirKey, info.normAa);
                if (!yrKey.isEmpty()) addToStringSetMap(explicitSharedAaByAlbYear, yrKey, info.normAa);
            } else {
                if (info.aaIsVa) {
                    hasVaByAlbDir.add(dirKey);
                    if (!yrKey.isEmpty()) hasVaByAlbYear.add(yrKey);
                }
                if (!info.normPrimArt.isEmpty()) {
                    addToStringSetMap(artistsByAlbDir, dirKey, info.normPrimArt);
                    if (!yrKey.isEmpty()) addToStringSetMap(artistsByAlbYear, yrKey, info.normPrimArt);
                }
            }
        }

        // Pass 2: resolve album artist grouping key & collect version dimensions per album base
        Map<String, Set<String>> distinctNonGenericLeafsByBase = new HashMap<>();
        Map<String, Set<String>> editionsByBase = new HashMap<>();
        Map<String, Set<Integer>> yearsByBase = new HashMap<>();
        Map<String, Set<Integer>> yearsByBaseDir = new HashMap<>();

        for (TrackAlbumInfo info : infos) {
            String dirKey = info.normAlb + "|dir:" + info.normDir;
            String yrKey = info.year > 0 ? (info.normAlb + "|yr:" + info.year) : "";

            boolean useExplicitAa = false;
            if (!info.rawAa.isEmpty() && !info.aaIsVa) {
                if (!info.aaEmptyOrSameAsArtist) {
                    useExplicitAa = true;
                } else {
                    Set<String> sharedDir = explicitSharedAaByAlbDir.get(dirKey);
                    Set<String> sharedYr = yrKey.isEmpty() ? null : explicitSharedAaByAlbYear.get(yrKey);
                    if ((sharedDir != null && sharedDir.contains(info.normAa))
                            || (sharedYr != null && sharedYr.contains(info.normAa))) {
                        useExplicitAa = true;
                    }
                }
            }

            if (useExplicitAa) {
                info.artistGroupKey = info.normAa;
                info.displayAlbumArtist = info.rawAa;
            } else {
                boolean isCompilation = info.aaIsVa;
                if (!isCompilation) {
                    Set<String> dirArtists = artistsByAlbDir.get(dirKey);
                    if (hasVaByAlbDir.contains(dirKey) || (dirArtists != null && dirArtists.size() >= 2)) {
                        isCompilation = true;
                    }
                }
                if (!isCompilation && !yrKey.isEmpty()) {
                    Set<String> yrArtists = artistsByAlbYear.get(yrKey);
                    if (hasVaByAlbYear.contains(yrKey) || (yrArtists != null && yrArtists.size() >= 2)) {
                        Integer dirCntObj = countByAlbDir.get(dirKey);
                        int dirCnt = dirCntObj == null ? 0 : dirCntObj;
                        boolean dedicatedArtistFolder = !info.normDir.isEmpty()
                                && !isGenericContainerFolder(info.dirLeaf)
                                && dirCnt >= 2
                                && !info.normPrimArt.isEmpty()
                                && info.normDir.contains(info.normPrimArt);
                        if (!dedicatedArtistFolder) {
                            isCompilation = true;
                        }
                    }
                }

                if (isCompilation) {
                    info.artistGroupKey = "__va__";
                    info.displayAlbumArtist = VARIOUS_ARTISTS_DISPLAY;
                } else {
                    info.artistGroupKey = info.normPrimArt.isEmpty() ? "未知歌手" : info.normPrimArt;
                    info.displayAlbumArtist = !info.rawAa.isEmpty()
                            ? info.rawAa
                            : (!info.primArt.isEmpty() ? info.primArt : "未知歌手");
                }
            }

            info.baseKey = info.normAlb + "|" + info.artistGroupKey;

            if (!info.normDirLeaf.isEmpty() && !isGenericContainerFolder(info.dirLeaf)) {
                addToStringSetMap(distinctNonGenericLeafsByBase, info.baseKey, info.normDirLeaf);
            }
            Set<String> edSet = editionsByBase.get(info.baseKey);
            if (edSet == null) {
                edSet = new HashSet<>();
                editionsByBase.put(info.baseKey, edSet);
            }
            edSet.add(info.normEd);

            if (info.year > 0) {
                addToIntSetMap(yearsByBase, info.baseKey, info.year);
                addToIntSetMap(yearsByBaseDir, info.baseKey + "|dir:" + info.normDir, info.year);
            }
        }

        // Pass 3: assemble AlbumGroups, splitting only on explicit edition/year/release-dir differences
        Map<String, AlbumGroup> map = new LinkedHashMap<>();
        for (TrackAlbumInfo info : infos) {
            Models.Track t = info.track;
            Set<String> nonGenLeafs = distinctNonGenericLeafsByBase.get(info.baseKey);
            Set<String> edSet = editionsByBase.get(info.baseKey);
            Set<Integer> yrSet = yearsByBase.get(info.baseKey);

            boolean hasDistinctEditionDirs = (nonGenLeafs != null && nonGenLeafs.size() > 1);
            boolean hasMultiEdition = (edSet != null && edSet.size() > 1);
            boolean hasMultiYear = (yrSet != null && yrSet.size() > 1);

            int effectiveYear = info.year;
            if (effectiveYear <= 0) {
                Set<Integer> dirYrs = yearsByBaseDir.get(info.baseKey + "|dir:" + info.normDir);
                if (dirYrs != null && dirYrs.size() == 1) {
                    effectiveYear = dirYrs.iterator().next();
                } else if (yrSet != null && yrSet.size() == 1 && !hasMultiEdition) {
                    effectiveYear = yrSet.iterator().next();
                }
            }

            String versionKey;
            if (hasDistinctEditionDirs && !info.normDirLeaf.isEmpty() && !isGenericContainerFolder(info.dirLeaf)) {
                versionKey = "dir:" + info.normDirLeaf;
            } else {
                StringBuilder vk = new StringBuilder();
                if (hasMultiEdition) {
                    vk.append("ed:").append(info.normEd.isEmpty() ? "std" : info.normEd);
                }
                if (hasMultiYear) {
                    if (vk.length() > 0) vk.append('|');
                    vk.append("yr:").append(effectiveYear);
                }
                versionKey = vk.length() > 0 ? vk.toString() : "std";
            }

            String gKey = info.baseKey + "|" + versionKey;
            AlbumGroup grp = map.get(gKey);
            if (grp == null) {
                grp = new AlbumGroup();
                grp.groupKey = gKey;
                grp.albumName = info.albName;
                grp.albumArtist = info.displayAlbumArtist;
                grp.year = effectiveYear;
                String edLbl = info.edition;
                if (edLbl.isEmpty() && hasDistinctEditionDirs && !info.dirLeaf.isEmpty()
                        && !isGenericContainerFolder(info.dirLeaf)
                        && !info.dirLeaf.equalsIgnoreCase(info.albName)) {
                    edLbl = info.dirLeaf;
                }
                if (effectiveYear > 0) {
                    grp.editionLabel = edLbl.isEmpty() ? String.valueOf(effectiveYear) : (edLbl + " · " + effectiveYear);
                } else {
                    grp.editionLabel = edLbl;
                }
                map.put(gKey, grp);
            }
            grp.tracks.add(t);
            if (grp.year <= 0 && effectiveYear > 0) {
                grp.year = effectiveYear;
                if (grp.editionLabel.isEmpty()) grp.editionLabel = String.valueOf(effectiveYear);
                else if (!grp.editionLabel.contains(String.valueOf(effectiveYear))) grp.editionLabel += " · " + effectiveYear;
            }
            if ((grp.coverPath == null || grp.coverPath.isEmpty()) && t.localCoverPath != null && !t.localCoverPath.isEmpty()) {
                grp.coverPath = t.localCoverPath;
            }
        }

        List<AlbumGroup> out = new ArrayList<>();
        String q = queryLower == null ? "" : queryLower.trim().toLowerCase(Locale.ROOT);
        for (AlbumGroup grp : map.values()) {
            if (!q.isEmpty()) {
                String hay = (grp.albumName + " " + grp.albumArtist + " " + grp.editionLabel).toLowerCase(Locale.ROOT);
                if (!hay.contains(q)) continue;
            }
            // Check distinct discs & sort by Disc ASC -> Track ASC -> Filename ASC
            Set<Integer> discSet = new HashSet<>();
            for (Models.Track t : grp.tracks) {
                int d = resolveDiscNumber(t);
                if (d > 0) discSet.add(d);
            }
            grp.hasMultiDisc = discSet.size() >= 2;
            sortTracks(grp.tracks, SORT_TRACK);
            out.add(grp);
        }

        Collections.sort(out, new Comparator<AlbumGroup>() {
            @Override public int compare(AlbumGroup a, AlbumGroup b) {
                int c = a.albumName.compareToIgnoreCase(b.albumName);
                if (c != 0) return c;
                return a.editionLabel.compareToIgnoreCase(b.editionLabel);
            }
        });
        return out;
    }

    /**
     * Build ordered rows for Album Detail view:
     * - Multi-disc album: inserts clear "Disc 1", "Disc 2"... section headers with tracks sorted by Track# ASC.
     * - Single-disc album: returns clean track rows without Disc headers.
     */
    public static List<AlbumDetailRow> buildAlbumDetailRows(List<Models.Track> albumTracks) {
        List<Models.Track> sorted = new ArrayList<>(albumTracks);
        sortTracks(sorted, SORT_TRACK);

        // Count distinct disc numbers
        LinkedHashMap<Integer, List<Models.Track>> byDisc = new LinkedHashMap<>();
        for (Models.Track t : sorted) {
            int d = resolveDiscNumber(t);
            int bucket = d > 0 ? d : 1;
            List<Models.Track> list = byDisc.get(bucket);
            if (list == null) {
                list = new ArrayList<>();
                byDisc.put(bucket, list);
            }
            list.add(t);
        }

        List<AlbumDetailRow> rows = new ArrayList<>();
        boolean showDiscHeaders = byDisc.size() >= 2;
        if (!showDiscHeaders) {
            for (Models.Track t : sorted) rows.add(AlbumDetailRow.track(t));
            return rows;
        }

        List<Integer> discNums = new ArrayList<>(byDisc.keySet());
        Collections.sort(discNums);
        for (Integer dn : discNums) {
            List<Models.Track> discTracks = byDisc.get(dn);
            if (discTracks == null || discTracks.isEmpty()) continue;
            rows.add(AlbumDetailRow.header("Disc " + dn + "  ·  " + discTracks.size() + " 首"));
            for (Models.Track t : discTracks) {
                rows.add(AlbumDetailRow.track(t));
            }
        }
        return rows;
    }

    // ==================== 3. Flat Folders, Album Artists, Years, Genres & Smart Playlists ====================

    public static List<FlatFolder> buildFlatFolders(List<Models.Track> tracks, String queryLower) {
        Map<String, FlatFolder> map = new LinkedHashMap<>();
        Map<String, Integer> leafCounts = new HashMap<>();

        for (Models.Track t : tracks) {
            String dir = getDirPath(t);
            String key = dir.isEmpty() ? "(根目录)" : dir;
            FlatFolder ff = map.get(key);
            if (ff == null) {
                ff = new FlatFolder();
                ff.dirPath = dir;
                int sl = dir.lastIndexOf('/');
                String leaf = dir.isEmpty() ? "未分类目录" : (sl >= 0 ? dir.substring(sl + 1) : dir);
                ff.displayName = leaf;
                map.put(key, ff);
                Integer c = leafCounts.get(leaf.toLowerCase(Locale.ROOT));
                leafCounts.put(leaf.toLowerCase(Locale.ROOT), c == null ? 1 : c + 1);
            }
            ff.tracks.add(t);
            if ((ff.coverPath == null || ff.coverPath.isEmpty()) && t.localCoverPath != null && !t.localCoverPath.isEmpty()) {
                ff.coverPath = t.localCoverPath;
            }
        }

        String q = queryLower == null ? "" : queryLower.trim().toLowerCase(Locale.ROOT);
        List<FlatFolder> out = new ArrayList<>();
        for (FlatFolder ff : map.values()) {
            Integer dup = leafCounts.get(ff.displayName.toLowerCase(Locale.ROOT));
            if (dup != null && dup > 1 && ff.dirPath.contains("/")) {
                String[] parts = ff.dirPath.split("/");
                if (parts.length >= 2) {
                    ff.displayName = parts[parts.length - 2] + " / " + parts[parts.length - 1];
                }
            }
            if (!q.isEmpty() && !(ff.displayName + " " + ff.dirPath).toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            out.add(ff);
        }
        Collections.sort(out, new Comparator<FlatFolder>() {
            @Override public int compare(FlatFolder a, FlatFolder b) {
                return a.displayName.compareToIgnoreCase(b.displayName);
            }
        });
        return out;
    }

    public static List<Models.Track> getSmartPlaylistTracks(List<Models.Track> all, String smartKey) {
        List<Models.Track> out = new ArrayList<>();
        if (all == null) return out;
        if ("liked".equals(smartKey)) {
            for (Models.Track t : all) if (t.liked) out.add(t);
        } else if ("recent_added".equals(smartKey)) {
            out.addAll(all);
            Collections.sort(out, new Comparator<Models.Track>() {
                @Override public int compare(Models.Track a, Models.Track b) {
                    int c = Long.compare(b.addedAtMs, a.addedAtMs);
                    return c != 0 ? c : Integer.compare(b.id, a.id);
                }
            });
            if (out.size() > 100) out = new ArrayList<>(out.subList(0, 100));
        } else if ("recent_played".equals(smartKey)) {
            for (Models.Track t : all) if (t.lastPlayedMs > 0) out.add(t);
            Collections.sort(out, new Comparator<Models.Track>() {
                @Override public int compare(Models.Track a, Models.Track b) {
                    return Long.compare(b.lastPlayedMs, a.lastPlayedMs);
                }
            });
            if (out.size() > 100) out = new ArrayList<>(out.subList(0, 100));
        }
        return out;
    }

    public static List<Models.Track> getOrderedPlaylistTracks(List<Models.Track> all, Models.Playlist pl) {
        List<Models.Track> matched = new ArrayList<>();
        if (all == null || pl == null) return matched;
        Map<Integer, Models.Track> byId = new HashMap<>();
        for (Models.Track t : all) {
            if (t.playlistIds.contains(pl.id)) {
                matched.add(t);
                byId.put(t.id, t);
            }
        }
        if (pl.trackOrderIds == null || pl.trackOrderIds.isEmpty()) return matched;
        List<Models.Track> ordered = new ArrayList<>();
        Set<Integer> added = new HashSet<>();
        for (Integer tid : pl.trackOrderIds) {
            Models.Track t = byId.get(tid);
            if (t != null && added.add(tid)) ordered.add(t);
        }
        for (Models.Track t : matched) {
            if (added.add(t.id)) ordered.add(t);
        }
        return ordered;
    }

    // ==================== 4. Sorting & Chinese Pinyin A-Z Index ====================

    public static void sortTracks(List<Models.Track> tracks, final String mode) {
        if (tracks == null || tracks.size() <= 1) return;
        Collections.sort(tracks, new Comparator<Models.Track>() {
            @Override
            public int compare(Models.Track a, Models.Track b) {
                if (SORT_ADDED.equals(mode)) {
                    int c = Long.compare(b.addedAtMs, a.addedAtMs);
                    return c != 0 ? c : Integer.compare(b.id, a.id);
                } else if (SORT_FORMAT.equals(mode)) {
                    int c = formatRank(b.fileName) - formatRank(a.fileName);
                    if (c != 0) return c;
                    return safeStr(a.title).compareToIgnoreCase(safeStr(b.title));
                } else if (SORT_TITLE.equals(mode)) {
                    char ia = getSortInitial(a.title);
                    char ib = getSortInitial(b.title);
                    if (ia != ib) return Character.compare(ia, ib);
                    return safeStr(a.title).compareToIgnoreCase(safeStr(b.title));
                } else {
                    // SORT_TRACK: Disc ASC -> Track# ASC -> FileName ASC -> Title ASC
                    int da = resolveDiscNumber(a);
                    int db = resolveDiscNumber(b);
                    if (da <= 0) da = 1;
                    if (db <= 0) db = 1;
                    if (da != db) return Integer.compare(da, db);
                    int ta = resolveTrackNumber(a);
                    int tb = resolveTrackNumber(b);
                    if (ta > 0 && tb > 0 && ta != tb) return Integer.compare(ta, tb);
                    if (ta > 0 && tb <= 0) return -1;
                    if (ta <= 0 && tb > 0) return 1;
                    int fn = safeStr(a.fileName).compareToIgnoreCase(safeStr(b.fileName));
                    return fn != 0 ? fn : safeStr(a.title).compareToIgnoreCase(safeStr(b.title));
                }
            }
        });
    }

    private static int formatRank(String fn) {
        String low = fn == null ? "" : fn.toLowerCase(Locale.ROOT);
        if (low.endsWith(".wav")) return 6;
        if (low.endsWith(".flac")) return 5;
        if (low.endsWith(".alac") || low.endsWith(".ape")) return 4;
        if (low.endsWith(".m4a") || low.endsWith(".aac")) return 3;
        if (low.endsWith(".opus") || low.endsWith(".ogg")) return 2;
        if (low.endsWith(".mp3")) return 1;
        return 0;
    }

    // Standard GB2312 first-level Hanzi Pinyin boundary table (23 initials; I, U, V unused in Pinyin)
    private static final int[] GB_BOUNDS = new int[]{
            45217, 45253, 45761, 46318, 46826, 47010, 47297, 47614,
            48119, 49062, 49324, 49896, 50371, 50614, 50622, 50906,
            51387, 51446, 52218, 52698, 52980, 53689, 54481
    };
    private static final char[] GB_LETTERS = "ABCDEFGHJKLMNOPQRSTWXYZ".toCharArray();

    public static char getSortInitial(String text) {
        if (text == null) return '#';
        String s = text.trim();
        if (s.isEmpty()) return '#';
        char ch = s.charAt(0);
        if (ch >= 'a' && ch <= 'z') return Character.toUpperCase(ch);
        if (ch >= 'A' && ch <= 'Z') return ch;
        if (ch >= '\u4E00' && ch <= '\u9FA5') {
            try {
                byte[] gb = String.valueOf(ch).getBytes(Charset.forName("GBK"));
                if (gb.length >= 2) {
                    int code = ((gb[0] & 0xFF) << 8) + (gb[1] & 0xFF);
                    if (code >= 45217 && code <= 55289) {
                        for (int i = GB_BOUNDS.length - 1; i >= 0; i--) {
                            if (code >= GB_BOUNDS[i]) return GB_LETTERS[i];
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return '#';
    }

    // ==================== 5. M3U / M3U8 Playlist Import & Export ====================

    public static int exportPlaylistToM3u8(Context ctx, Uri destUri, String playlistName, List<Models.Track> tracks) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("#EXTM3U\n");
        sb.append("#PLAYLIST:").append(playlistName == null ? "CloudTune" : playlistName).append("\n");
        int count = 0;
        for (Models.Track t : tracks) {
            sb.append("#EXTINF:").append((int) Math.round(t.duration)).append(",")
                    .append(safeStr(t.artist)).append(" - ").append(safeStr(t.title)).append("\n");
            String pathOut = (t.relativePath != null && !t.relativePath.isEmpty()) ? t.relativePath : t.fileName;
            sb.append(pathOut == null ? "" : pathOut).append("\n");
            count++;
        }
        try (OutputStream os = ctx.getContentResolver().openOutputStream(destUri)) {
            if (os == null) throw new Exception("无法写入目标 M3U8 文件");
            os.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            os.flush();
        }
        return count;
    }

    public static class M3uImportResult {
        public String playlistName;
        public int totalEntries;
        public int matchedTracks;
    }

    public static M3uImportResult importM3u8IntoLibrary(
            Context ctx,
            LocalStore store,
            Uri srcUri,
            String fallbackName
    ) throws Exception {
        LocalStore.LibraryData lib = store.loadLibrary();
        Map<String, Models.Track> byRel = new HashMap<>();
        Map<String, Models.Track> byFile = new HashMap<>();
        Map<String, Models.Track> byTitle = new HashMap<>();
        for (Models.Track t : lib.tracks) {
            if (t.relativePath != null && !t.relativePath.isEmpty()) {
                byRel.put(t.relativePath.replace('\\', '/').toLowerCase(Locale.ROOT), t);
            }
            if (t.fileName != null && !t.fileName.isEmpty()) {
                byFile.put(t.fileName.toLowerCase(Locale.ROOT), t);
            }
            if (t.title != null && !t.title.isEmpty()) {
                byTitle.put(t.title.trim().toLowerCase(Locale.ROOT), t);
            }
        }

        String plName = (fallbackName == null || fallbackName.trim().isEmpty()) ? "导入歌单" : fallbackName.trim();
        List<Integer> matchedIds = new ArrayList<>();
        int totalEntries = 0;

        try (InputStream is = ctx.getContentResolver().openInputStream(srcUri);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String s = line.replace("\uFEFF", "").trim();
                if (s.isEmpty()) continue;
                if (s.startsWith("#PLAYLIST:")) {
                    String n = s.substring("#PLAYLIST:".length()).trim();
                    if (!n.isEmpty()) plName = n;
                    continue;
                }
                if (s.startsWith("#")) continue;
                totalEntries++;
                String norm = s.replace('\\', '/');
                Models.Track hit = byRel.get(norm.toLowerCase(Locale.ROOT));
                if (hit == null) {
                    int sl = norm.lastIndexOf('/');
                    String fname = sl >= 0 ? norm.substring(sl + 1) : norm;
                    hit = byFile.get(fname.toLowerCase(Locale.ROOT));
                    if (hit == null) {
                        int dot = fname.lastIndexOf('.');
                        String stem = dot > 0 ? fname.substring(0, dot) : fname;
                        hit = byTitle.get(stem.trim().toLowerCase(Locale.ROOT));
                    }
                }
                if (hit != null && !matchedIds.contains(hit.id)) {
                    matchedIds.add(hit.id);
                }
            }
        }

        if (!matchedIds.isEmpty()) {
            store.createOrAddTracksToPlaylist(matchedIds, -1, plName);
        }
        M3uImportResult out = new M3uImportResult();
        out.playlistName = plName;
        out.totalEntries = totalEntries;
        out.matchedTracks = matchedIds.size();
        return out;
    }

    private static String safeStr(String s) {
        return s == null ? "" : s;
    }
}
