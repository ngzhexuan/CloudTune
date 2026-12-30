package com.cloudtune.musichub;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class SyncManager {

    public interface ProgressListener {
        void onProgress(int done, int total, String message);
    }

    public static class SyncResult {
        public int totalRemote;
        public int downloaded;
        public int boundLocal;
        public int skipped;
        public int removed;
        public int playlists;
        public boolean passthroughActive;
    }

    public static class UploadResult {
        public int totalFiles;
        public int added;
        public int replaced;
        public int skippedDup;
        public int skippedLower;
        public int failed;
        public final List<String> details = new ArrayList<>();
    }

    /**
     * Quick online connectivity probe to PC CloudTune server (/api/info).
     * Returns server display name / version string if reachable, or null if offline.
     */
    public static String pingPcServer(String rawBaseUrl, int timeoutMs) {
        if (rawBaseUrl == null || rawBaseUrl.trim().isEmpty()) return null;
        String baseUrl = rawBaseUrl.trim();
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            baseUrl = "http://" + baseUrl;
        }
        while (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + "/api/info").openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() == 200) {
                try (InputStream is = conn.getInputStream(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                    JSONObject obj = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                    String ver = obj.optString("version", "");
                    String app = obj.optString("app_name", "云韵音乐");
                    return ver.isEmpty() ? app : (app + " v" + ver);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    /**
     * Broadcast UDP discovery packet on LAN to automatically find PC CloudTune server IP.
     */
    public static String discoverPcServer(int timeoutMs) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(timeoutMs);
            byte[] req = "CLOUDTUNE_DISCOVER".getBytes(StandardCharsets.UTF_8);

            // Global broadcast
            try {
                socket.send(new DatagramPacket(req, req.length, InetAddress.getByName("255.255.255.255"), 18765));
            } catch (Exception ignored) {}

            // Interface-specific subnet broadcasts
            try {
                Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
                while (ifaces != null && ifaces.hasMoreElements()) {
                    NetworkInterface iface = ifaces.nextElement();
                    if (iface.isLoopback() || !iface.isUp()) continue;
                    for (InterfaceAddress ia : iface.getInterfaceAddresses()) {
                        InetAddress bcast = ia.getBroadcast();
                        if (bcast != null) {
                            try {
                                socket.send(new DatagramPacket(req, req.length, bcast, 18765));
                            } catch (Exception ignored) {}
                        }
                    }
                }
            } catch (Exception ignored) {}

            byte[] buf = new byte[1024];
            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            socket.receive(resp);
            String jsonStr = new String(resp.getData(), 0, resp.getLength(), StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(jsonStr);
            int port = obj.optInt("port", 8765);
            String ip = resp.getAddress().getHostAddress();
            return "http://" + ip + ":" + port;
        } catch (Exception e) {
            return null;
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (Exception ignored) {}
            }
        }
    }

    public static SyncResult syncFromServer(
            LocalStore store,
            String rawBaseUrl,
            boolean pruneDeleted,
            ProgressListener listener
    ) throws Exception {
        return syncFromServer(store, rawBaseUrl, pruneDeleted, store.isAudiophilePassthrough(), listener);
    }

    public static SyncResult syncFromServer(
            LocalStore store,
            String rawBaseUrl,
            boolean pruneDeleted,
            boolean audiophilePassthrough,
            ProgressListener listener
    ) throws Exception {
        String baseUrl = rawBaseUrl.trim();
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            baseUrl = "http://" + baseUrl;
        }
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        if (listener != null) listener.onProgress(0, 1, "正在连接电脑端获取曲库清单...");
        String manifestUrl = baseUrl + "/api/sync/manifest" + (audiophilePassthrough ? "?passthrough=1" : "");
        String manifestRaw = httpGetText(manifestUrl);
        JSONObject manifest = new JSONObject(manifestRaw);
        boolean serverPassthrough = manifest.optBoolean("audiophile_passthrough", audiophilePassthrough);

        LocalStore.LibraryData existingLib = store.loadLibrary();
        Map<Integer, Models.Track> existingById = new HashMap<>();
        Map<String, Models.Track> localRefByRawHash = new HashMap<>();
        Map<String, Models.Track> localRefByRelSize = new HashMap<>();
        Map<String, Models.Track> localRefByNameSize = new HashMap<>();
        Map<String, Models.Track> cachedByRawHash = new HashMap<>();

        for (Models.Track ex : existingLib.tracks) {
            existingById.put(ex.id, ex);
            String rHash = ex.rawFileHash != null ? ex.rawFileHash : "";
            String nKey = (ex.fileName == null ? "" : ex.fileName.toLowerCase(Locale.ROOT)) + "|" + ex.fileSize;
            String relKey = (ex.relativePath == null ? "" : ex.relativePath.toLowerCase(Locale.ROOT)) + "|" + ex.fileSize;
            if (ex.isLocalRef || (ex.localAudioPath != null && ex.localAudioPath.startsWith("content://"))) {
                if (!rHash.isEmpty()) localRefByRawHash.put(rHash, ex);
                if (ex.relativePath != null && !ex.relativePath.isEmpty() && ex.fileSize > 0) localRefByRelSize.put(relKey, ex);
                if (ex.fileSize > 0) localRefByNameSize.put(nKey, ex);
            } else if (!rHash.isEmpty() && ex.localAudioPath != null && new File(ex.localAudioPath).exists()) {
                cachedByRawHash.put(rHash, ex);
            }
        }

        LocalStore.LibraryData newLib = new LocalStore.LibraryData();
        Set<Integer> remotePlaylistIds = new HashSet<>();

        JSONArray pls = manifest.optJSONArray("playlists");
        if (pls != null) {
            for (int i = 0; i < pls.length(); i++) {
                JSONObject o = pls.getJSONObject(i);
                Models.Playlist p = new Models.Playlist();
                p.id = o.optInt("id");
                p.name = o.optString("name", "歌单");
                p.description = o.optString("description", "");
                p.icon = o.optString("icon", "🎵");
                p.isSystem = o.optBoolean("is_system", false);
                newLib.playlists.add(p);
                remotePlaylistIds.add(p.id);
            }
        }

        JSONArray trs = manifest.optJSONArray("tracks");
        int total = trs == null ? 0 : trs.length();
        SyncResult res = new SyncResult();
        res.totalRemote = total;
        res.playlists = newLib.playlists.size();
        res.passthroughActive = serverPassthrough;

        Set<String> activeAudioNames = new HashSet<>();
        Set<String> activeCoverNames = new HashSet<>();
        Set<String> consumedLocalRefs = new HashSet<>();

        for (int i = 0; i < total; i++) {
            JSONObject o = trs.getJSONObject(i);
            Models.Track t = new Models.Track();
            t.id = o.optInt("id");
            t.title = o.optString("title", "未命名");
            t.artist = o.optString("artist", "未知歌手");
            t.album = o.optString("album", "");
            t.duration = o.optDouble("duration", 0);
            t.fileName = o.optString("file_name", t.id + ".mp3");
            t.relativePath = o.optString("relative_path", t.fileName);
            t.fileSize = o.optLong("file_size", 0);
            t.fileHash = o.optString("file_hash", "");
            t.rawFileHash = o.optString("raw_file_hash", "");
            if (t.rawFileHash.isEmpty() && (t.fileHash.endsWith("_m1") || t.fileHash.endsWith("_raw"))) {
                t.rawFileHash = t.fileHash.substring(0, t.fileHash.lastIndexOf('_'));
            }
            t.coverFile = o.optString("cover_file", "");
            t.themeColor = o.optString("theme_color", "#C20C0C");
            t.lyricsLrc = o.optString("lyrics_lrc", "");
            t.lyricsOffset = o.optDouble("lyrics_offset", 0);
            t.liked = o.optBoolean("liked", false);

            JSONArray pids = o.optJSONArray("playlist_ids");
            if (pids != null) {
                for (int j = 0; j < pids.length(); j++) t.playlistIds.add(pids.optInt(j));
            }

            // 1) Zero-duplicate fingerprint match against user's original in-place phone files!
            Models.Track localMatch = null;
            if (!t.rawFileHash.isEmpty()) localMatch = localRefByRawHash.get(t.rawFileHash);
            if (localMatch == null && t.fileSize > 0 && !t.relativePath.isEmpty()) {
                localMatch = localRefByRelSize.get(t.relativePath.toLowerCase(Locale.ROOT) + "|" + t.fileSize);
            }
            if (localMatch == null && t.fileSize > 0) {
                localMatch = localRefByNameSize.get(t.fileName.toLowerCase(Locale.ROOT) + "|" + t.fileSize);
            }

            if (localMatch != null) {
                // Bind PC metadata directly onto user's original phone file -> ZERO duplicate copy!
                t.localAudioPath = localMatch.localAudioPath;
                t.isLocalRef = true;
                if (localMatch.rawFileHash != null && !localMatch.rawFileHash.isEmpty()) {
                    t.rawFileHash = localMatch.rawFileHash;
                }
                if (localMatch.relativePath != null && !localMatch.relativePath.isEmpty()) {
                    t.relativePath = localMatch.relativePath;
                }
                consumedLocalRefs.add(localMatch.localAudioPath);
                res.boundLocal++;
                res.skipped++;
                if (listener != null) {
                    listener.onProgress(i + 1, total, "已直连本机原文件 (" + (i + 1) + "/" + total + ")：" + t.title);
                }
            } else {
                // 2) Check existing App-cached file by id or rawFileHash
                File audioTarget = store.getAudioFile(t.id, t.fileName);
                Models.Track prev = existingById.get(t.id);
                Models.Track hashCached = !t.rawFileHash.isEmpty() ? cachedByRawHash.get(t.rawFileHash) : null;

                boolean hashCachedMatchesMode = hashCached != null
                        && hashCached.localAudioPath != null
                        && new File(hashCached.localAudioPath).exists()
                        && (t.fileHash.isEmpty() || t.fileHash.equals(hashCached.fileHash));
                if (hashCachedMatchesMode) {
                    File existingF = new File(hashCached.localAudioPath);
                    t.localAudioPath = existingF.getAbsolutePath();
                    t.isLocalRef = false;
                    activeAudioNames.add(existingF.getName());
                    res.skipped++;
                    if (listener != null) {
                        listener.onProgress(i + 1, total, "指纹命中跳过 (" + (i + 1) + "/" + total + ")：" + t.title);
                    }
                } else {
                    t.localAudioPath = audioTarget.getAbsolutePath();
                    t.isLocalRef = false;
                    activeAudioNames.add(audioTarget.getName());

                    boolean needDownload = !audioTarget.exists() || audioTarget.length() == 0;
                    if (!needDownload && prev != null && !t.fileHash.isEmpty() && !t.fileHash.equals(prev.fileHash)) {
                        needDownload = true;
                    }

                    if (needDownload) {
                        if (listener != null) {
                            listener.onProgress(i, total, "正在下载 (" + (i + 1) + "/" + total + ")：" + t.title);
                        }
                        String dlPath = o.optString("download_path", "/api/tracks/" + t.id + "/stream");
                        httpDownloadFile(baseUrl + dlPath, audioTarget);
                        res.downloaded++;
                    } else {
                        res.skipped++;
                        if (listener != null) {
                            listener.onProgress(i + 1, total, "已存在跳过 (" + (i + 1) + "/" + total + ")：" + t.title);
                        }
                    }
                }
            }

            if (t.coverFile != null && !t.coverFile.isEmpty()) {
                File covTarget = store.getCoverFile(t.coverFile);
                if (covTarget != null) {
                    activeCoverNames.add(covTarget.getName());
                    t.localCoverPath = covTarget.getAbsolutePath();
                    if (!covTarget.exists() || covTarget.length() == 0) {
                        String covPath = o.optString("cover_path", "/api/covers/" + t.coverFile);
                        try {
                            httpDownloadFile(baseUrl + covPath, covTarget);
                        } catch (Exception ignored) {}
                    }
                }
            }

            newLib.tracks.add(t);
        }

        // Preserve any phone-only in-place local tracks (and their local playlists) that aren't on PC yet!
        Set<Integer> neededLocalPids = new HashSet<>();
        for (Models.Track ex : existingLib.tracks) {
            boolean isOrig = ex.isLocalRef || (ex.localAudioPath != null && ex.localAudioPath.startsWith("content://"));
            if (isOrig && !consumedLocalRefs.contains(ex.localAudioPath)) {
                newLib.tracks.add(ex);
                if (ex.localCoverPath != null && !ex.localCoverPath.isEmpty()) {
                    activeCoverNames.add(new File(ex.localCoverPath).getName());
                }
                neededLocalPids.addAll(ex.playlistIds);
            }
        }
        for (Models.Playlist exPl : existingLib.playlists) {
            if (!remotePlaylistIds.contains(exPl.id) && neededLocalPids.contains(exPl.id)) {
                newLib.playlists.add(exPl);
                res.playlists = newLib.playlists.size();
            }
        }

        if (pruneDeleted) {
            File[] audioFiles = store.getAudioDir().listFiles();
            if (audioFiles != null) {
                for (File f : audioFiles) {
                    if (f.isFile() && !activeAudioNames.contains(f.getName())) {
                        if (f.delete()) res.removed++;
                    }
                }
            }
            File[] covFiles = store.getCoverDir().listFiles();
            if (covFiles != null) {
                for (File f : covFiles) {
                    if (f.isFile() && !activeCoverNames.contains(f.getName())) {
                        f.delete();
                    }
                }
            }
        }

        store.saveLibrary(newLib);
        store.setServerUrl(baseUrl);
        String nowStr = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date());
        store.setLastSyncTime(nowStr);
        if (listener != null) listener.onProgress(total, Math.max(1, total), "同步完成！");
        return res;
    }

    private static String httpGetText(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(20000);
        conn.setRequestMethod("GET");
        int code = conn.getResponseCode();
        if (code != 200) throw new Exception("服务器返回错误码 " + code);
        try (InputStream is = conn.getInputStream(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    private static void httpDownloadFile(String urlStr, File dest) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(60000);
        conn.setRequestMethod("GET");
        int code = conn.getResponseCode();
        if (code != 200) throw new Exception("下载失败 HTTP " + code);
        File tmp = new File(dest.getParentFile(), dest.getName() + ".part");
        try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(tmp)) {
            byte[] buf = new byte[32768];
            int n;
            while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
        } finally {
            conn.disconnect();
        }
        if (dest.exists()) dest.delete();
        if (!tmp.renameTo(dest)) {
            throw new Exception("保存文件失败: " + dest.getName());
        }
    }

    public static String queryDisplayName(Context ctx, Uri uri) {
        String name = null;
        try (Cursor cur = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = cur.getString(idx);
            }
        } catch (Exception ignored) {}
        if (name == null || name.trim().isEmpty()) {
            String lp = uri.getLastPathSegment();
            name = (lp != null && !lp.trim().isEmpty()) ? lp : "upload_track.flac";
            int slash = name.lastIndexOf('/');
            if (slash >= 0) name = name.substring(slash + 1);
        }
        return name.trim();
    }

    public static long queryFileSize(Context ctx, Uri uri) {
        try (Cursor cur = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int idx = cur.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0 && !cur.isNull(idx)) return cur.getLong(idx);
            }
        } catch (Exception ignored) {}
        return -1L;
    }

    /**
     * Stream selected phone audio files (FLAC/WAV/MP3/M4A) one by one to PC CloudTune server
     * with automatic higher-quality upgrade support (zero OOM via chunked streaming).
     */
    public static UploadResult uploadAudioUris(
            Context ctx,
            String rawBaseUrl,
            List<Uri> uris,
            String folderName,
            boolean replaceLower,
            String replaceStrategy,
            ProgressListener listener
    ) throws Exception {
        String baseUrl = rawBaseUrl.trim();
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            baseUrl = "http://" + baseUrl;
        }
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        UploadResult out = new UploadResult();
        out.totalFiles = uris.size();
        String encFolder = URLEncoder.encode(folderName == null ? "" : folderName, "UTF-8");
        String strat = "keep_hide".equals(replaceStrategy) ? "keep_hide" : "archive";
        String endpoint = baseUrl + "/api/library/upload?folder=" + encFolder
                + "&replace_lower=" + (replaceLower ? "true" : "false")
                + "&replace_strategy=" + strat;
        LocalStore localStore = new LocalStore(ctx);

        for (int i = 0; i < uris.size(); i++) {
            Uri uri = uris.get(i);
            String fileName = queryDisplayName(ctx, uri);
            long sz = queryFileSize(ctx, uri);
            if (listener != null) {
                listener.onProgress(i, uris.size(), "正在上传 (" + (i + 1) + "/" + uris.size() + ")：" + fileName);
            }
            try {
                // Compute fast hash BEFORE uploading so follow-up Sync binds straight to this original phone file!
                String rawHash = EmbeddedTagReader.computeFastHash(ctx, uri, sz);
                JSONObject resp = httpUploadSingleMultipart(ctx, endpoint, uri, fileName);
                JSONArray arr = resp.optJSONArray("results");
                if (arr != null && arr.length() > 0) {
                    JSONObject item = arr.getJSONObject(0);
                    String st = item.optString("status", "");
                    String title = item.optString("title", fileName);
                    String msg = item.optString("message", "");
                    if ("added".equals(st)) {
                        out.added++;
                        out.details.add("＋ " + title + "：" + msg);
                        LocalImporter.registerUploadedLocalRef(ctx, localStore, uri, rawHash, sz, fileName, folderName);
                    } else if ("replaced".equals(st)) {
                        out.replaced++;
                        out.details.add("⬆ " + title + "：" + msg);
                        LocalImporter.registerUploadedLocalRef(ctx, localStore, uri, rawHash, sz, fileName, folderName);
                    } else if ("skipped_dup".equals(st)) {
                        out.skippedDup++;
                        out.details.add("＝ " + title + "：曲库已有相同文件");
                        LocalImporter.registerUploadedLocalRef(ctx, localStore, uri, rawHash, sz, fileName, folderName);
                    } else if ("skipped_lower".equals(st)) {
                        out.skippedLower++;
                        out.details.add("🛡 " + title + "：" + msg);
                    } else {
                        out.failed++;
                        out.details.add("✕ " + fileName + "：" + msg);
                    }
                } else {
                    out.added += resp.optInt("count", 0);
                    out.replaced += resp.optInt("replaced_count", 0);
                }
            } catch (Exception ex) {
                out.failed++;
                out.details.add("✕ " + fileName + "：" + ex.getMessage());
            }
        }
        if (listener != null) {
            listener.onProgress(uris.size(), Math.max(1, uris.size()), "上传处理完成！");
        }
        return out;
    }

    private static JSONObject httpUploadSingleMultipart(Context ctx, String endpoint, Uri uri, String fileName) throws Exception {
        String boundary = "----CloudTuneBoundary" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(180000);
        conn.setDoOutput(true);
        conn.setDoInput(true);
        conn.setUseCaches(false);
        conn.setChunkedStreamingMode(65536);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

        String safeHeaderName = fileName.replace("\"", "_").replace("\r", "").replace("\n", "");
        String utf8HeaderName = URLEncoder.encode(safeHeaderName, "UTF-8").replace("+", "%20");
        String header = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"files\"; filename=\"" + safeHeaderName
                + "\"; filename*=UTF-8''" + utf8HeaderName + "\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n";
        String footer = "\r\n--" + boundary + "--\r\n";

        try (OutputStream os = conn.getOutputStream();
             InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new Exception("无法读取手机文件");
            os.write(header.getBytes(StandardCharsets.UTF_8));
            byte[] buf = new byte[65536];
            int n;
            while ((n = is.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
            os.write(footer.getBytes(StandardCharsets.UTF_8));
            os.flush();
        }

        int code = conn.getResponseCode();
        InputStream respStream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        String body = "";
        if (respStream != null) {
            try (InputStream rs = respStream; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = rs.read(buf)) > 0) bos.write(buf, 0, n);
                body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            }
        }
        conn.disconnect();
        if (code < 200 || code >= 300) {
            throw new Exception("HTTP " + code + " " + body);
        }
        return new JSONObject(body);
    }

    /** Best-effort quiet push of a track's lyric timing offset back to PC server when on home Wi-Fi. */
    public static void pushLyricsOffsetQuietly(String rawBaseUrl, int trackId, double offsetSec) {
        if (rawBaseUrl == null || rawBaseUrl.trim().isEmpty()) return;
        String baseUrl = rawBaseUrl.trim();
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) baseUrl = "http://" + baseUrl;
        while (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + "/api/tracks/" + trackId).openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(3000);
            conn.setDoOutput(true);
            conn.setRequestMethod("PATCH");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            byte[] payload = ("{\"lyrics_offset\":" + offsetSec + "}").getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
