package com.cloudtune.musichub;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LocalStore {
    private static final String PREFS = "cloudtune_prefs";
    private static final String KEY_SERVER_URL = "server_url";
    private static final String KEY_LAST_SYNC = "last_sync";

    private final Context ctx;
    private final File rootDir;
    private final File audioDir;
    private final File coverDir;
    private final File thumbCacheDir;
    private final File libraryJson;

    public LocalStore(Context context) {
        this.ctx = context.getApplicationContext();
        File base = ctx.getExternalFilesDir("CloudTune");
        if (base == null) base = new File(ctx.getFilesDir(), "CloudTune");
        this.rootDir = base;
        this.audioDir = new File(rootDir, "audio");
        this.coverDir = new File(rootDir, "covers");
        this.thumbCacheDir = new File(rootDir, "thumb_cache");
        this.libraryJson = new File(rootDir, "library.json");
        audioDir.mkdirs();
        coverDir.mkdirs();
        thumbCacheDir.mkdirs();
    }

    public File getAudioDir() { return audioDir; }
    public File getCoverDir() { return coverDir; }
    public File getThumbCacheDir() { return thumbCacheDir; }

    public File getAudioFile(int trackId, String fileName) {
        String safe = fileName.replaceAll("[<>:\"/\\\\|?*]", "_");
        return new File(audioDir, trackId + "_" + safe);
    }

    public File getCoverFile(String coverName) {
        if (coverName == null || coverName.isEmpty()) return null;
        return new File(coverDir, new File(coverName).getName());
    }

    /** Disk cache for lazily extracted lyrics of zero-copy tracks (keeps library.json small). */
    public File getLyricsCacheFile(int trackId) {
        File dir = new File(rootDir, "lyrics_cache");
        dir.mkdirs();
        return new File(dir, trackId + ".lrc");
    }

    public boolean isOnlineEnrich() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("online_enrich", true);
    }

    public void setOnlineEnrich(boolean on) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("online_enrich", on).apply();
    }

    public boolean isAudiophilePassthrough() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("audiophile_passthrough", false);
    }

    public void setAudiophilePassthrough(boolean on) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("audiophile_passthrough", on).apply();
    }

    public static final String STYLE_FLUID_MINIMAL = "fluid_minimal";
    public static final String STYLE_SPOTIFY_DARK = "spotify_dark";
    public static final String STYLE_AUDIOPHILE_PRO = "audiophile_pro";

    public static final String THEME_CRIMSON = "crimson";
    public static final String THEME_BLACK_GOLD = "black_gold";
    public static final String THEME_OCEAN_BLUE = "ocean_blue";
    public static final String THEME_FOREST_GREEN = "forest_green";
    public static final String THEME_PURE_WHITE = "pure_white";
    public static final String THEME_DYNAMIC_COVER = "dynamic_cover";

    public static final String PLAYER_STYLE_VINYL = "vinyl";
    public static final String PLAYER_STYLE_COVER = "cover";
    public static final String PLAYER_STYLE_LYRICS = "lyrics";

    public static final String PLAYER_BG_BLUR = "blur";
    public static final String PLAYER_BG_DARK = "dark";
    public static final String PLAYER_BG_WALLPAPER = "wallpaper";

    public String getUiStylePreset() {
        String v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("ui_style_preset", STYLE_FLUID_MINIMAL);
        return (v == null || v.isEmpty()) ? STYLE_FLUID_MINIMAL : v;
    }

    /** Apply one of the 3 mainstream UI style templates with coordinated defaults. */
    public void applyUiStylePreset(String preset) {
        String safe = (preset == null || preset.isEmpty()) ? STYLE_FLUID_MINIMAL : preset;
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        ed.putString("ui_style_preset", safe);
        if (STYLE_SPOTIFY_DARK.equals(safe)) {
            ed.putString("player_bg_mode", PLAYER_BG_DARK);
            ed.putBoolean("dynamic_ambient_bg", false);
            ed.putString("theme_preset", THEME_FOREST_GREEN);
            ed.putBoolean("dynamic_cover_accent", false);
            ed.putString("player_style", PLAYER_STYLE_COVER);
            ed.putBoolean("show_list_badges", false);
        } else if (STYLE_AUDIOPHILE_PRO.equals(safe)) {
            ed.putString("player_bg_mode", PLAYER_BG_BLUR);
            ed.putBoolean("dynamic_ambient_bg", true);
            ed.putInt("player_bg_dim", 66);
            ed.putString("theme_preset", THEME_BLACK_GOLD);
            ed.putBoolean("dynamic_cover_accent", false);
            ed.putString("player_style", PLAYER_STYLE_VINYL);
            ed.putBoolean("show_list_badges", true);
        } else {
            // Default: Apple Music Fluid Minimal
            ed.putString("player_bg_mode", PLAYER_BG_BLUR);
            ed.putBoolean("dynamic_ambient_bg", true);
            ed.putInt("player_bg_dim", 56);
            ed.putString("theme_preset", THEME_CRIMSON);
            ed.putBoolean("dynamic_cover_accent", true);
            ed.putString("player_style", PLAYER_STYLE_COVER);
            ed.putBoolean("show_list_badges", false);
        }
        ed.apply();
    }

    public boolean isDynamicAmbientEnabled() {
        return !PLAYER_BG_DARK.equals(getPlayerBgMode());
    }

    public void setDynamicAmbientEnabled(boolean on) {
        setPlayerBgMode(on ? PLAYER_BG_BLUR : PLAYER_BG_DARK);
    }

    public String getThemePreset() {
        String v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("theme_preset", THEME_CRIMSON);
        if (v == null || v.isEmpty() || THEME_DYNAMIC_COVER.equals(v)) return THEME_CRIMSON;
        return v;
    }

    public void setThemePreset(String preset) {
        String safe = (preset == null || preset.isEmpty()) ? THEME_CRIMSON : preset;
        if (THEME_DYNAMIC_COVER.equals(safe)) {
            setDynamicCoverAccent(true);
            return;
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("theme_preset", safe)
                .putBoolean("dynamic_cover_accent", false)
                .apply();
    }

    public boolean isDynamicCoverAccent() {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.contains("dynamic_cover_accent")) {
            return sp.getBoolean("dynamic_cover_accent", false);
        }
        return THEME_DYNAMIC_COVER.equals(sp.getString("theme_preset", ""))
                || STYLE_FLUID_MINIMAL.equals(getUiStylePreset());
    }

    public void setDynamicCoverAccent(boolean on) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("dynamic_cover_accent", on)
                .apply();
    }

    /** Returns THEME_DYNAMIC_COVER when dynamic cover extraction is ON, else the fixed 5-color preset. */
    public String getEffectiveThemeKey() {
        return isDynamicCoverAccent() ? THEME_DYNAMIC_COVER : getThemePreset();
    }

    public String getPlayerStyle() {
        String v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("player_style", PLAYER_STYLE_COVER);
        return (v == null || v.isEmpty()) ? PLAYER_STYLE_COVER : v;
    }

    public void setPlayerStyle(String style) {
        String safe = (style == null || style.isEmpty()) ? PLAYER_STYLE_COVER : style;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("player_style", safe).apply();
    }

    public String getPlayerBgMode() {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.contains("player_bg_mode")) {
            String v = sp.getString("player_bg_mode", PLAYER_BG_BLUR);
            return (v == null || v.isEmpty()) ? PLAYER_BG_BLUR : v;
        }
        return sp.getBoolean("dynamic_ambient_bg", true) ? PLAYER_BG_BLUR : PLAYER_BG_DARK;
    }

    public void setPlayerBgMode(String mode) {
        String safe = (mode == null || mode.isEmpty()) ? PLAYER_BG_BLUR : mode;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("player_bg_mode", safe)
                .putBoolean("dynamic_ambient_bg", !PLAYER_BG_DARK.equals(safe))
                .apply();
    }

    /** Dark scrim opacity percentage (25..90, default 56) over blur or custom wallpaper. */
    public int getPlayerBgDim() {
        int v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("player_bg_dim", 56);
        return Math.max(25, Math.min(90, v));
    }

    public void setPlayerBgDim(int percent) {
        int clamped = Math.max(25, Math.min(90, percent));
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("player_bg_dim", clamped).apply();
    }

    /** Default false under Apple Music Fluid Minimal; enabled under Audiophile Pro or manually. */
    public boolean isShowListBadges() {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.contains("show_list_badges")) {
            return sp.getBoolean("show_list_badges", false);
        }
        return STYLE_AUDIOPHILE_PRO.equals(getUiStylePreset());
    }

    public void setShowListBadges(boolean show) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("show_list_badges", show).apply();
    }

    public File getCustomWallpaperFile() {
        return new File(rootDir, "player_wallpaper.jpg");
    }

    public boolean hasCustomWallpaper() {
        File f = getCustomWallpaperFile();
        return f.isFile() && f.length() > 0;
    }

    public int getPlayMode() {
        int saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("play_mode", 0);
        if (saved < 0 || saved > 2) return 0;
        return saved;
    }

    public void setPlayMode(int mode) {
        int clamped = (mode < 0 || mode > 2) ? 0 : mode;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("play_mode", clamped).apply();
    }

    public String getAppLanguage() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("app_lang", "zh");
    }

    public void setAppLanguage(String lang) {
        String norm = "en".equalsIgnoreCase(lang) ? "en" : "zh";
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("app_lang", norm).apply();
    }

    public java.util.Set<String> getHiddenCategories() {
        java.util.Set<String> def = new java.util.HashSet<>();
        java.util.Set<String> saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("hidden_categories", def);
        return saved == null ? new java.util.HashSet<String>() : new java.util.HashSet<String>(saved);
    }

    public void setHiddenCategories(java.util.Set<String> hidden) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putStringSet("hidden_categories", hidden == null ? new java.util.HashSet<String>() : new java.util.HashSet<String>(hidden))
                .apply();
    }

    public String getSortMode(String scope, String defaultMode) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("sort_" + scope, defaultMode);
    }

    public void setSortMode(String scope, String mode) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("sort_" + scope, mode).apply();
    }

    public String getServerUrl() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_SERVER_URL, "");
    }

    public void setServerUrl(String url) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_SERVER_URL, url.trim()).apply();
    }

    public String getLastSyncTime() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LAST_SYNC, "尚未同步");
    }

    public void setLastSyncTime(String ts) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_LAST_SYNC, ts).apply();
    }

    public static class LibraryData {
        public List<Models.Track> tracks = new ArrayList<>();
        public List<Models.Playlist> playlists = new ArrayList<>();
    }

    public synchronized LibraryData loadLibrary() {
        LibraryData data = new LibraryData();
        if (!libraryJson.exists()) return data;
        try (FileInputStream fis = new FileInputStream(libraryJson)) {
            byte[] buf = new byte[(int) libraryJson.length()];
            int read = 0;
            while (read < buf.length) {
                int r = fis.read(buf, read, buf.length - read);
                if (r < 0) break;
                read += r;
            }
            JSONObject root = new JSONObject(new String(buf, StandardCharsets.UTF_8));
            JSONArray pls = root.optJSONArray("playlists");
            if (pls != null) {
                for (int i = 0; i < pls.length(); i++) {
                    JSONObject o = pls.getJSONObject(i);
                    Models.Playlist p = new Models.Playlist();
                    p.id = o.optInt("id");
                    p.name = o.optString("name", "歌单");
                    p.description = o.optString("description", "");
                    p.icon = o.optString("icon", "🎵");
                    p.isSystem = o.optBoolean("is_system", false);
                    JSONArray ord = o.optJSONArray("track_order_ids");
                    if (ord != null) {
                        for (int j = 0; j < ord.length(); j++) {
                            int tid = ord.optInt(j);
                            if (!p.trackOrderIds.contains(tid)) p.trackOrderIds.add(tid);
                        }
                    }
                    data.playlists.add(p);
                }
            }
            // Cache granted persisted URI prefixes for fast O(1) readability validation of content:// refs
            List<String> persistedPrefixes = new ArrayList<>();
            try {
                for (UriPermission perm : ctx.getContentResolver().getPersistedUriPermissions()) {
                    if (perm.isReadPermission() && perm.getUri() != null) {
                        persistedPrefixes.add(perm.getUri().toString());
                    }
                }
            } catch (Exception ignored) {}

            JSONArray trs = root.optJSONArray("tracks");
            if (trs != null) {
                for (int i = 0; i < trs.length(); i++) {
                    JSONObject o = trs.getJSONObject(i);
                    Models.Track t = new Models.Track();
                    t.id = o.optInt("id");
                    t.title = o.optString("title", "未命名");
                    t.artist = o.optString("artist", "未知歌手");
                    t.album = o.optString("album", "");
                    t.albumArtist = o.optString("album_artist", "");
                    t.discNumber = o.optInt("disc_number", 0);
                    t.trackNumber = o.optInt("track_number", 0);
                    t.year = o.optInt("year", 0);
                    t.genre = o.optString("genre", "");
                    t.addedAtMs = o.optLong("added_at_ms", 0L);
                    t.lastPlayedMs = o.optLong("last_played_ms", 0L);
                    t.playCount = o.optInt("play_count", 0);
                    t.duration = o.optDouble("duration", 0);
                    t.fileName = o.optString("file_name", "");
                    t.fileSize = o.optLong("file_size", 0);
                    t.fileHash = o.optString("file_hash", "");
                    t.rawFileHash = o.optString("raw_file_hash", "");
                    t.relativePath = o.optString("relative_path", "");
                    t.isLocalRef = o.optBoolean("is_local_ref", false);
                    t.coverFile = o.optString("cover_file", "");
                    t.themeColor = o.optString("theme_color", "#C20C0C");
                    t.lyricsLrc = o.optString("lyrics_lrc", "");
                    t.lyricsOffset = o.optDouble("lyrics_offset", 0);
                    t.liked = o.optBoolean("liked", false);
                    t.localAudioPath = o.optString("local_audio_path", "");
                    t.localCoverPath = o.optString("local_cover_path", "");
                    JSONArray pids = o.optJSONArray("playlist_ids");
                    if (pids != null) {
                        for (int j = 0; j < pids.length(); j++) {
                            t.playlistIds.add(pids.optInt(j));
                        }
                    }
                    if (t.localAudioPath != null && t.localAudioPath.startsWith("content://")) {
                        // Zero-copy in-place reference to user's original phone folder!
                        boolean granted = persistedPrefixes.isEmpty();
                        for (String pref : persistedPrefixes) {
                            if (t.localAudioPath.equals(pref) || t.localAudioPath.startsWith(pref + "/")) {
                                granted = true;
                                break;
                            }
                        }
                        if (granted) {
                            t.isLocalRef = true;
                            if (t.localCoverPath == null || t.localCoverPath.isEmpty()) {
                                String grpKey = CoverCacheManager.computeGroupKey(t);
                                File sharedCov = new File(coverDir, "grp_" + CoverCacheManager.sha1Short(grpKey) + ".jpg");
                                if (sharedCov.exists() && sharedCov.length() > 100) {
                                    t.coverFile = sharedCov.getName();
                                    t.localCoverPath = sharedCov.getAbsolutePath();
                                } else {
                                    File lazyCov = new File(coverDir, "local_cov_" + t.id + ".jpg");
                                    if (lazyCov.exists() && lazyCov.length() > 100) {
                                        t.coverFile = lazyCov.getName();
                                        t.localCoverPath = lazyCov.getAbsolutePath();
                                    }
                                }
                            }
                            data.tracks.add(t);
                        }
                    } else if (t.localAudioPath != null && !t.localAudioPath.isEmpty()) {
                        File af = new File(t.localAudioPath);
                        if (af.exists() && af.length() > 0) {
                            data.tracks.add(t);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return data;
    }

    public synchronized void saveLibrary(LibraryData data) throws Exception {
        JSONObject root = new JSONObject();
        JSONArray pls = new JSONArray();
        for (Models.Playlist p : data.playlists) {
            JSONObject o = new JSONObject();
            o.put("id", p.id);
            o.put("name", p.name);
            o.put("description", p.description);
            o.put("icon", p.icon);
            o.put("is_system", p.isSystem);
            if (p.trackOrderIds != null && !p.trackOrderIds.isEmpty()) {
                JSONArray ord = new JSONArray();
                for (Integer tid : p.trackOrderIds) ord.put(tid);
                o.put("track_order_ids", ord);
            }
            pls.put(o);
        }
        root.put("playlists", pls);

        JSONArray trs = new JSONArray();
        for (Models.Track t : data.tracks) {
            JSONObject o = new JSONObject();
            o.put("id", t.id);
            o.put("title", t.title);
            o.put("artist", t.artist);
            o.put("album", t.album);
            o.put("album_artist", t.albumArtist);
            o.put("disc_number", t.discNumber);
            o.put("track_number", t.trackNumber);
            o.put("year", t.year);
            o.put("genre", t.genre);
            o.put("added_at_ms", t.addedAtMs);
            o.put("last_played_ms", t.lastPlayedMs);
            o.put("play_count", t.playCount);
            o.put("duration", t.duration);
            o.put("file_name", t.fileName);
            o.put("file_size", t.fileSize);
            o.put("file_hash", t.fileHash);
            o.put("raw_file_hash", t.rawFileHash);
            o.put("relative_path", t.relativePath);
            o.put("is_local_ref", t.isLocalRef);
            o.put("cover_file", t.coverFile);
            o.put("theme_color", t.themeColor);
            o.put("lyrics_lrc", t.lyricsLrc);
            o.put("lyrics_offset", t.lyricsOffset);
            o.put("liked", t.liked);
            o.put("local_audio_path", t.localAudioPath);
            o.put("local_cover_path", t.localCoverPath);
            JSONArray pids = new JSONArray();
            for (Integer pid : t.playlistIds) pids.put(pid);
            o.put("playlist_ids", pids);
            trs.put(o);
        }
        root.put("tracks", trs);

        File tmp = new File(rootDir, "library.json.tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (libraryJson.exists()) libraryJson.delete();
        tmp.renameTo(libraryJson);
    }

    public Map<Integer, Models.Track> loadTrackMap() {
        Map<Integer, Models.Track> map = new HashMap<>();
        for (Models.Track t : loadLibrary().tracks) {
            map.put(t.id, t);
        }
        return map;
    }

    public synchronized void updateTrackLyricsOffset(int trackId, double newOffset) {
        try {
            LibraryData data = loadLibrary();
            for (Models.Track t : data.tracks) {
                if (t.id == trackId) {
                    t.lyricsOffset = newOffset;
                    break;
                }
            }
            saveLibrary(data);
        } catch (Exception ignored) {}
    }

    public synchronized boolean toggleTrackLiked(int trackId) {
        boolean next = false;
        try {
            LibraryData data = loadLibrary();
            for (Models.Track t : data.tracks) {
                if (t.id == trackId) {
                    t.liked = !t.liked;
                    next = t.liked;
                    break;
                }
            }
            saveLibrary(data);
        } catch (Exception ignored) {}
        return next;
    }

    public synchronized void recordTrackPlayed(int trackId) {
        try {
            LibraryData data = loadLibrary();
            long now = System.currentTimeMillis();
            for (Models.Track t : data.tracks) {
                if (t.id == trackId) {
                    t.lastPlayedMs = now;
                    t.playCount++;
                    break;
                }
            }
            saveLibrary(data);
        } catch (Exception ignored) {}
    }

    public synchronized void saveTrackLyrics(int trackId, String lrcText) {
        String clean = lrcText == null ? "" : lrcText.trim();
        try {
            File cache = getLyricsCacheFile(trackId);
            if (!clean.isEmpty()) {
                try (FileOutputStream fos = new FileOutputStream(cache)) {
                    fos.write(clean.getBytes(StandardCharsets.UTF_8));
                }
            }
            LibraryData data = loadLibrary();
            for (Models.Track t : data.tracks) {
                if (t.id == trackId) {
                    t.lyricsLrc = clean;
                    t.lyricsOffset = 0.0;
                    break;
                }
            }
            saveLibrary(data);
        } catch (Exception ignored) {}
    }

    public synchronized int createOrAddTracksToPlaylist(List<Integer> trackIds, int existingPlaylistId, String newPlaylistName) {
        if (trackIds == null || trackIds.isEmpty()) return 0;
        int added = 0;
        try {
            LibraryData data = loadLibrary();
            Models.Playlist target = null;
            if (existingPlaylistId > 0) {
                for (Models.Playlist p : data.playlists) {
                    if (p.id == existingPlaylistId) { target = p; break; }
                }
            }
            if (target == null && newPlaylistName != null && !newPlaylistName.trim().isEmpty()) {
                String clean = newPlaylistName.trim();
                int maxId = 1000;
                for (Models.Playlist p : data.playlists) {
                    if (p.id > maxId) maxId = p.id;
                    if (clean.equalsIgnoreCase(p.name)) { target = p; break; }
                }
                if (target == null) {
                    target = new Models.Playlist();
                    target.id = maxId + 1;
                    target.name = clean;
                    target.description = "手机端创建歌单";
                    target.icon = "🎵";
                    data.playlists.add(target);
                }
            }
            if (target == null) return 0;
            java.util.HashMap<Integer, Models.Track> byId = new java.util.HashMap<>();
            for (Models.Track t : data.tracks) byId.put(t.id, t);
            for (Integer tid : trackIds) {
                Models.Track t = byId.get(tid);
                if (t == null) continue;
                if (!t.playlistIds.contains(target.id)) {
                    t.playlistIds.add(target.id);
                    added++;
                }
                if (!target.trackOrderIds.contains(tid)) {
                    target.trackOrderIds.add(tid);
                }
            }
            saveLibrary(data);
        } catch (Exception ignored) {}
        return added;
    }

    public synchronized void updatePlaylistTrackOrder(int playlistId, List<Integer> orderedTrackIds) {
        try {
            LibraryData data = loadLibrary();
            for (Models.Playlist p : data.playlists) {
                if (p.id == playlistId) {
                    p.trackOrderIds.clear();
                    if (orderedTrackIds != null) {
                        for (Integer tid : orderedTrackIds) {
                            if (!p.trackOrderIds.contains(tid)) p.trackOrderIds.add(tid);
                        }
                    }
                    break;
                }
            }
            saveLibrary(data);
        } catch (Exception ignored) {}
    }

    public synchronized int deduplicatePlaylist(int playlistId) {
        int removed = 0;
        try {
            LibraryData data = loadLibrary();
            Models.Playlist target = null;
            for (Models.Playlist p : data.playlists) {
                if (p.id == playlistId) { target = p; break; }
            }
            if (target == null) return 0;
            java.util.Set<String> seenKeys = new java.util.HashSet<>();
            List<Integer> keptIds = new ArrayList<>();
            for (Models.Track t : data.tracks) {
                if (!t.playlistIds.contains(playlistId)) continue;
                String key = (t.rawFileHash != null && !t.rawFileHash.isEmpty())
                        ? ("h:" + t.rawFileHash)
                        : ("n:" + (t.title == null ? "" : t.title.trim().toLowerCase(java.util.Locale.ROOT))
                        + "|" + (t.artist == null ? "" : t.artist.trim().toLowerCase(java.util.Locale.ROOT))
                        + "|" + Math.round(t.duration));
                if (seenKeys.add(key)) {
                    keptIds.add(t.id);
                } else {
                    t.playlistIds.remove(Integer.valueOf(playlistId));
                    removed++;
                }
            }
            if (!target.trackOrderIds.isEmpty()) {
                List<Integer> cleanedOrd = new ArrayList<>();
                for (Integer tid : target.trackOrderIds) {
                    if (keptIds.contains(tid) && !cleanedOrd.contains(tid)) cleanedOrd.add(tid);
                }
                target.trackOrderIds = cleanedOrd;
            }
            saveLibrary(data);
        } catch (Exception ignored) {}
        return removed;
    }

    public long getTotalAudioBytes() {
        long sum = 0;
        File[] files = audioDir.listFiles();
        if (files != null) {
            for (File f : files) if (f.isFile()) sum += f.length();
        }
        return sum;
    }

    public static Bitmap decodeCover(String path, int reqSize) {
        if (path == null || path.isEmpty()) return null;
        File f = new File(path);
        if (!f.exists()) return null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, opts);
            int sample = 1;
            while (opts.outWidth / sample > reqSize * 2 && opts.outHeight / sample > reqSize * 2) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Exception e) {
            return null;
        }
    }
}
