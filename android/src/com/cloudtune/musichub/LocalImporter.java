package com.cloudtune.musichub;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Standalone local phone music importer (ZERO PC required!).
 * Copies selected FLAC/WAV/MP3/M4A files from phone storage into CloudTune offline library,
 * reads embedded ID3/Vorbis tags & cover art via MediaMetadataRetriever, and optionally fetches
 * synced lyrics (+ official NetEase bilingual tlyric) and HD cover art directly on the phone!
 */
public class LocalImporter {

    public static class FolderScanResult {
        public String folderName = "";
        public List<Uri> audioUris = new ArrayList<>();
        public Map<String, String> relativePaths = new HashMap<>();
        /** uri -> unique playlist name (direct audio-holding sub-folder). */
        public Map<String, String> subfolderNames = new HashMap<>();
        /** uri -> 1-based index among folders that directly contain audio. */
        public Map<String, Integer> folderIndex = new HashMap<>();
        public int audioFolderCount = 0;
        public int dirsScanned = 0;
        public int dirsFailed = 0;
        public boolean truncated = false;
        public boolean cancelled = false;
    }

    public interface ScanListener {
        void onScan(int dirsDone, int dirsKnown, int audioFound, String currentDir);
    }

    /** DocumentsContract-backed single-level lister. Cursor is always closed; no recursion. */
    private static class ResolverSource implements TreeScanner.Source {
        private final Context ctx;
        private final Uri treeUri;
        private final String rootId;
        private final String rootName;

        ResolverSource(Context ctx, Uri treeUri) {
            this.ctx = ctx;
            this.treeUri = treeUri;
            String rid = DocumentsContract.getTreeDocumentId(treeUri);
            this.rootId = rid == null ? "" : rid;

            String guessed = this.rootId;
            int colon = guessed.lastIndexOf(':');
            if (colon >= 0) guessed = guessed.substring(colon + 1);
            int slash = guessed.lastIndexOf('/');
            if (slash >= 0) guessed = guessed.substring(slash + 1);
            String name = guessed.trim();

            Cursor rc = null;
            try {
                Uri rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, this.rootId);
                rc = ctx.getContentResolver().query(
                        rootDocUri,
                        new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                        null, null, null);
                if (rc != null && rc.moveToFirst()) {
                    String dn = rc.getString(0);
                    if (dn != null && !dn.trim().isEmpty()) name = dn.trim();
                }
            } catch (Throwable ignored) {
            } finally {
                if (rc != null) {
                    try { rc.close(); } catch (Throwable ignored) {}
                }
            }
            this.rootName = name.isEmpty() ? "音乐" : name;
        }

        @Override public String rootId() { return rootId; }

        @Override public String rootName() { return rootName; }

        @Override
        public List<TreeScanner.Entry> list(String dirId) throws Exception {
            List<TreeScanner.Entry> out = new ArrayList<>();
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId);
            String[] proj = new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
            };
            Cursor c = null;
            try {
                c = ctx.getContentResolver().query(childrenUri, proj, null, null, null);
                if (c == null) return out;
                while (c.moveToNext()) {
                    String id = c.getString(0);
                    String name = c.getString(1);
                    String mime = c.getString(2);
                    if (id == null || name == null) continue;
                    boolean dir = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                    if (!dir && !TreeScanner.isAudioName(name)) continue; // keep only light, relevant entries
                    out.add(new TreeScanner.Entry(id, name, dir));
                }
            } finally {
                if (c != null) {
                    try { c.close(); } catch (Throwable ignored) {}
                }
            }
            return out;
        }
    }

    /**
     * Non-recursive BFS scan of a picked tree. Holds only (uri, name, folder) strings; never touches
     * covers or lyrics. Safe to call on a background thread; honours cancel.
     */
    public static FolderScanResult collectAudioUrisFromTree(
            Context ctx, Uri treeUri, final ScanListener listener, AtomicBoolean cancel) {
        FolderScanResult out = new FolderScanResult();
        if (treeUri == null) return out;
        try {
            ResolverSource src = new ResolverSource(ctx, treeUri);
            if (src.rootId().isEmpty()) return out;
            TreeScanner.Result r = TreeScanner.scan(src, new TreeScanner.Progress() {
                @Override
                public void onScan(int dirsDone, int dirsKnown, int audioFound, String currentDir) {
                    if (listener != null) listener.onScan(dirsDone, dirsKnown, audioFound, currentDir);
                }
            }, cancel);
            out.folderName = r.rootName;
            out.audioFolderCount = r.audioFolderCount;
            out.dirsScanned = r.dirsScanned;
            out.dirsFailed = r.dirsFailed;
            out.truncated = r.truncated;
            out.cancelled = r.cancelled;
            for (TreeScanner.Audio a : r.audio) {
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, a.id);
                String key = docUri.toString();
                out.audioUris.add(docUri);
                out.relativePaths.put(key, a.relativePath());
                if (a.playlist != null) out.subfolderNames.put(key, a.playlist);
                out.folderIndex.put(key, a.folderIndex);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static FolderScanResult collectAudioUrisFromTree(Context ctx, Uri treeUri) {
        return collectAudioUrisFromTree(ctx, treeUri, null, null);
    }

    public static class ImportResult {
        public int total;
        public int added;
        public int zeroCopyIndexed;
        public int skippedDup;
        public int failed;
        public int embeddedLyricsUsed;
        public int lyricsFetched;
        public int coversFetched;
        public int playlistsTouched;
    }

    private static int ensurePlaylist(LocalStore.LibraryData lib, String plName) {
        String cleanPl = (plName == null || plName.trim().isEmpty()) ? "本机音乐" : plName.trim();
        int maxPid = 1000;
        for (Models.Playlist p : lib.playlists) {
            if (p.id > maxPid) maxPid = p.id;
            if (cleanPl.equals(p.name)) return p.id;
        }
        Models.Playlist np = new Models.Playlist();
        np.id = maxPid + 1;
        np.name = cleanPl;
        np.description = "原目录零副本直读";
        np.icon = "🎵";
        np.isSystem = false;
        lib.playlists.add(np);
        return np.id;
    }

    public static ImportResult importLocalUris(
            Context ctx,
            LocalStore store,
            List<Uri> uris,
            String playlistName,
            boolean fetchOnlineMeta,
            SyncManager.ProgressListener listener
    ) throws Exception {
        return importLocalUris(ctx, store, uris, null, playlistName, fetchOnlineMeta, listener);
    }

    public static final int IMPORT_BATCH = 40;

    /**
     * Lightweight zero-copy indexer. For every file only cheap metadata is read (name, size, fast hash,
     * title/artist/album/duration); embedded cover art and lyrics are NOT decoded here -- they are lazy
     * loaded when a row becomes visible / a track starts playing (see requestLazyMeta). Tracks are
     * persisted every {@link #IMPORT_BATCH} files so progress survives and memory stays flat.
     */
    public static ImportResult importLocalUris(
            final Context ctx,
            final LocalStore store,
            List<Uri> uris,
            FolderScanResult scan,
            String playlistName,
            boolean fetchOnlineMeta,
            SyncManager.ProgressListener listener
    ) throws Exception {
        return importLocalUris(ctx, store, uris, scan, playlistName, fetchOnlineMeta, listener, null);
    }

    public static ImportResult importLocalUris(
            final Context ctx,
            final LocalStore store,
            List<Uri> uris,
            FolderScanResult scan,
            String playlistName,
            boolean fetchOnlineMeta,
            SyncManager.ProgressListener listener,
            AtomicBoolean cancel
    ) throws Exception {
        store.setOnlineEnrich(fetchOnlineMeta);
        final LocalStore.LibraryData lib = store.loadLibrary();
        ImportResult res = new ImportResult();
        res.total = uris.size();

        final Map<String, Integer> plIdByName = new HashMap<>();

        Set<String> existingHashes = new HashSet<>();
        Set<String> existingUris = new HashSet<>();
        Set<String> existingNameSizes = new HashSet<>();
        int nextTrackId = 100000;
        for (Models.Track t : lib.tracks) {
            if (t.id > nextTrackId) nextTrackId = t.id;
            if (t.rawFileHash != null && !t.rawFileHash.isEmpty()) existingHashes.add(t.rawFileHash);
            if (t.fileHash != null && !t.fileHash.isEmpty()) existingHashes.add(t.fileHash);
            if (t.localAudioPath != null && !t.localAudioPath.isEmpty()) existingUris.add(t.localAudioPath);
            existingNameSizes.add((t.fileName == null ? "" : t.fileName.toLowerCase(Locale.ROOT)) + "|" + t.fileSize);
        }

        TreeScanner.BatchBuffer<Models.Track> buffer = new TreeScanner.BatchBuffer<>(
                IMPORT_BATCH,
                new TreeScanner.BatchBuffer.Flusher<Models.Track>() {
                    @Override
                    public void flush(List<Models.Track> batch) throws Exception {
                        lib.tracks.addAll(0, batch);
                        store.saveLibrary(lib);
                    }
                });

        long lastEmit = 0L;
        int lastFolder = -1;
        for (int i = 0; i < uris.size(); i++) {
            if (cancel != null && cancel.get()) break;
            Uri uri = uris.get(i);
            String uriStr = uri.toString();
            Integer fiObj = (scan != null) ? scan.folderIndex.get(uriStr) : null;
            int folderIdx = fiObj == null ? -1 : fiObj;
            long now = System.nanoTime();
            if (listener != null && (folderIdx != lastFolder || now - lastEmit > 150_000_000L)) {
                lastEmit = now;
                lastFolder = folderIdx;
                String msg = (folderIdx > 0 && scan != null && scan.audioFolderCount > 0)
                        ? ("第 " + folderIdx + "/" + scan.audioFolderCount + " 个文件夹 · 已导入 " + res.added + " 首（" + (i + 1) + "/" + uris.size() + "）")
                        : ("正在原地索引 (" + (i + 1) + "/" + uris.size() + ")，已导入 " + res.added + " 首");
                listener.onProgress(i, uris.size(), msg);
            }

            Models.Track t = null;
            try {
                if (existingUris.contains(uriStr)) {
                    res.skippedDup++;
                    continue;
                }
                String fileName = SyncManager.queryDisplayName(ctx, uri);
                long sz = SyncManager.queryFileSize(ctx, uri);
                String nameSizeKey = fileName.toLowerCase(Locale.ROOT) + "|" + sz;
                if (sz > 0 && existingNameSizes.contains(nameSizeKey)) {
                    res.skippedDup++;
                    continue;
                }
                String rawHash = EmbeddedTagReader.computeFastHash(ctx, uri, sz);
                if (!rawHash.isEmpty() && existingHashes.contains(rawHash)) {
                    res.skippedDup++;
                    continue;
                }

                boolean canZeroCopy = true;
                if (!uriStr.contains("/tree/")) {
                    try {
                        ctx.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Throwable noPersist) {
                        canZeroCopy = false;
                    }
                }

                int tid = nextTrackId + 1;
                t = new Models.Track();
                t.id = tid;
                t.fileName = fileName;
                t.fileSize = Math.max(0L, sz);
                t.rawFileHash = rawHash;
                t.fileHash = !rawHash.isEmpty() ? rawHash : ("loc_" + sz + "_" + Math.abs(fileName.hashCode()));

                String rel = (scan != null && scan.relativePaths.containsKey(uriStr))
                        ? scan.relativePaths.get(uriStr)
                        : (((playlistName != null && !playlistName.trim().isEmpty()) ? playlistName.trim() + "/" : "") + fileName);
                t.relativePath = rel == null ? fileName : rel;

                String plName = (scan != null) ? scan.subfolderNames.get(uriStr) : null;
                if (plName == null || plName.trim().isEmpty()) plName = playlistName;
                String plKey = (plName == null || plName.trim().isEmpty()) ? "本机音乐" : plName.trim();
                Integer pid = plIdByName.get(plKey);
                if (pid == null) {
                    pid = ensurePlaylist(lib, plKey);
                    plIdByName.put(plKey, pid);
                }
                t.playlistIds.add(pid);

                File copiedFallback = null;
                if (canZeroCopy) {
                    t.localAudioPath = uriStr;
                    t.isLocalRef = true;
                    res.zeroCopyIndexed++;
                } else {
                    copiedFallback = store.getAudioFile(tid, fileName);
                    long copiedBytes = copyUriToFile(ctx, uri, copiedFallback);
                    if (copiedBytes <= 0) {
                        copiedFallback.delete();
                        res.failed++;
                        t = null;
                        continue;
                    }
                    t.fileSize = copiedBytes;
                    t.localAudioPath = copiedFallback.getAbsolutePath();
                    t.isLocalRef = false;
                }

                // Cheap metadata only (NO embedded picture, NO lyrics here).
                MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                try {
                    if (t.isLocalRef) mmr.setDataSource(ctx, uri);
                    else mmr.setDataSource(t.localAudioPath);
                    t.title = safeTrim(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
                    t.artist = safeTrim(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
                    t.album = safeTrim(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM));
                    t.albumArtist = safeTrim(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST));
                    t.discNumber = EmbeddedTagReader.parseLeadingPositiveInt(
                            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER));
                    t.trackNumber = EmbeddedTagReader.parseLeadingPositiveInt(
                            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER));
                    String yrStr = safeTrim(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR));
                    if (yrStr.isEmpty()) yrStr = safeTrim(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE));
                    t.year = EmbeddedTagReader.parseYearInt(yrStr);
                    t.genre = safeTrim(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE));
                    String mDur = safeTrim(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                    if (!mDur.isEmpty()) {
                        try { t.duration = Long.parseLong(mDur) / 1000.0; } catch (Throwable ignored) {}
                    }
                } catch (Throwable ignored) {
                } finally {
                    try { mmr.release(); } catch (Throwable ignored) {}
                }
                // Fast header fallback when MediaMetadataRetriever misses ALBUMARTIST/TPE2/aART or basic tags
                if (t.albumArtist.isEmpty() || t.album.isEmpty() || t.artist.isEmpty()
                        || t.title.isEmpty() || t.year <= 0 || t.discNumber <= 0 || t.trackNumber <= 0) {
                    try {
                        EmbeddedTagReader.TagInfo ti = t.isLocalRef
                                ? EmbeddedTagReader.read(ctx, uri)
                                : EmbeddedTagReader.read(new File(t.localAudioPath));
                        if (ti != null) {
                            if (t.title.isEmpty() && !ti.title.isEmpty()) t.title = safeTrim(ti.title);
                            if (t.artist.isEmpty() && !ti.artist.isEmpty()) t.artist = safeTrim(ti.artist);
                            if (t.album.isEmpty() && !ti.album.isEmpty()) t.album = safeTrim(ti.album);
                            if (t.albumArtist.isEmpty() && !ti.albumArtist.isEmpty()) {
                                t.albumArtist = safeTrim(ti.albumArtist);
                            } else if (t.albumArtist.isEmpty() && ti.isCompilation) {
                                t.albumArtist = LibraryEngine.VARIOUS_ARTISTS_DISPLAY;
                            }
                            if (t.discNumber <= 0 && ti.discNumber > 0) t.discNumber = ti.discNumber;
                            if (t.trackNumber <= 0 && ti.trackNumber > 0) t.trackNumber = ti.trackNumber;
                            if (t.year <= 0 && ti.year > 0) t.year = ti.year;
                            if (t.genre.isEmpty() && !ti.genre.isEmpty()) t.genre = safeTrim(ti.genre);
                        }
                    } catch (Throwable ignored) {
                    }
                }
                t.addedAtMs = System.currentTimeMillis();
                LibraryEngine.enrichTrackFallbacks(t);

                nextTrackId = tid;
                existingUris.add(t.localAudioPath);
                if (!t.rawFileHash.isEmpty()) existingHashes.add(t.rawFileHash);
                existingHashes.add(t.fileHash);
                existingNameSizes.add(fileName.toLowerCase(Locale.ROOT) + "|" + t.fileSize);
            } catch (Throwable bad) {
                // Corrupt / unreadable file: skip it, never abort the batch.
                res.failed++;
                t = null;
            }
            if (t != null) {
                buffer.add(t);
                res.added++;
            }
        }
        buffer.flush();
        res.playlistsTouched = plIdByName.size();
        if (listener != null) {
            listener.onProgress(uris.size(), Math.max(1, uris.size()), "零副本索引完成：新增 " + res.added + " 首");
        }
        return res;
    }

    // ==================== Lazy cover / lyrics loading ====================

    public interface LazyCallback {
        void onLoaded(Models.Track t);
    }

    private static final ExecutorService LAZY_EXEC = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread th = new Thread(r, "CloudTune-LazyMeta");
            th.setDaemon(true);
            return th;
        }
    });
    private static final Set<Integer> COVER_PENDING = Collections.synchronizedSet(new HashSet<Integer>());
    private static final Set<Integer> LYRICS_PENDING = Collections.synchronizedSet(new HashSet<Integer>());

    /**
     * Load embedded cover (bounded, downsampled) and/or lyrics for a local track (both content://
     * SAF URIs and filesystem paths) on a single background worker.
     */
    public static void requestLazyMeta(
            final Context appCtx,
            final LocalStore store,
            final Models.Track t,
            final boolean needLyrics,
            final LazyCallback cb
    ) {
        if (t == null || t.localAudioPath == null || t.localAudioPath.trim().isEmpty()) return;
        final boolean isContentUri = t.localAudioPath.startsWith("content://");
        final boolean wantCover = isContentUri && (t.localCoverPath == null || t.localCoverPath.isEmpty()) && !t.lazyCoverTried;
        final String curLyricsClean = EmbeddedTagReader.cleanLyricsText(t.lyricsLrc);
        final boolean wantLyrics = needLyrics && curLyricsClean.isEmpty() && !t.lazyLyricsTried;
        if (!wantCover && !wantLyrics) return;
        final boolean doCover = wantCover && COVER_PENDING.add(t.id);
        final boolean doLyrics = wantLyrics && LYRICS_PENDING.add(t.id);
        if (!doCover && !doLyrics) return;

        try {
            LAZY_EXEC.execute(new Runnable() {
                @Override
                public void run() {
                    boolean changed = false;
                    try {
                        Uri uri = isContentUri ? Uri.parse(t.localAudioPath) : null;
                        if (doCover) {
                            t.lazyCoverTried = true;
                            changed |= lazyLoadCover(appCtx, store, t, uri);
                        }
                        if (doLyrics) {
                            t.lazyLyricsTried = true;
                            changed |= lazyLoadLyrics(appCtx, store, t, uri);
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (doCover) COVER_PENDING.remove(t.id);
                        if (doLyrics) LYRICS_PENDING.remove(t.id);
                    }
                    if (changed && cb != null) {
                        try { cb.onLoaded(t); } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable rejected) {
            if (doCover) COVER_PENDING.remove(t.id);
            if (doLyrics) LYRICS_PENDING.remove(t.id);
        }
    }

    private static boolean lazyLoadCover(Context ctx, LocalStore store, Models.Track t, Uri uri) {
        CoverCacheManager ccm = CoverCacheManager.getInstance(ctx);
        if (ccm.resolveCoverSyncForTrack(t)) {
            if (t.localCoverPath != null && !t.localCoverPath.isEmpty()) {
                t.themeColor = extractThemeHex(t.localCoverPath);
            }
            return true;
        }
        return false;
    }

    /**
     * Load lyrics with strict priority:
     * 1) Same-folder same-name .lrc sidecar file
     * 2) Audio embedded lyrics (synced [mm:ss.xx] or plain-text static lyrics)
     * 3) Locally cached online lyrics (lyrics_cache/<id>.lrc)
     * 4) Optional online NetEase enrichment when all local sources are absent
     */
    private static boolean lazyLoadLyrics(Context ctx, LocalStore store, Models.Track t, Uri uri) {
        File cache = store.getLyricsCacheFile(t.id);
        String lrc = "";
        boolean saveToOnlineCache = false;

        // 1) Top priority: same-folder same-name .lrc file
        String sidecarLrc = EmbeddedTagReader.cleanLyricsText(
                LyricsManagerDialogs.readSameFolderSidecarLrc(ctx, t));
        if (!sidecarLrc.isEmpty()) {
            lrc = sidecarLrc;
        }

        // 2) Second priority: audio embedded lyrics (FLAC/OGG Vorbis, MP3 ID3v2 USLT/SYLT, M4A ©lyr)
        if (lrc.isEmpty() && t.localAudioPath != null && !t.localAudioPath.isEmpty()) {
            EmbeddedTagReader.TagInfo ti = (uri != null)
                    ? EmbeddedTagReader.read(ctx, uri)
                    : EmbeddedTagReader.read(new File(t.localAudioPath));
            if (ti != null) {
                lrc = EmbeddedTagReader.cleanLyricsText(ti.lyrics);
                if (!ti.title.isEmpty() && (t.title == null || t.title.isEmpty())) t.title = safeTrim(ti.title);
                if (!ti.albumArtist.isEmpty() && (t.albumArtist == null || t.albumArtist.isEmpty())) {
                    t.albumArtist = safeTrim(ti.albumArtist);
                }
                if (ti.discNumber > 0 && t.discNumber <= 0) t.discNumber = ti.discNumber;
                if (ti.trackNumber > 0 && t.trackNumber <= 0) t.trackNumber = ti.trackNumber;
                if (ti.year > 0 && t.year <= 0) t.year = ti.year;
                if (!ti.genre.isEmpty() && (t.genre == null || t.genre.isEmpty())) t.genre = safeTrim(ti.genre);
            }
        }

        // 3) Third priority: locally cached online lyrics
        if (lrc.isEmpty()) {
            try {
                if (cache.exists() && cache.length() > 0) {
                    java.io.FileInputStream fis = new java.io.FileInputStream(cache);
                    try {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
                        lrc = EmbeddedTagReader.cleanLyricsText(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                    } finally {
                        try { fis.close(); } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        // 4) Fallback: online fetch only when all local & cached sources are empty
        if (lrc.isEmpty() && store.isOnlineEnrich()) {
            try {
                boolean coverMissing = (t.localCoverPath == null || t.localCoverPath.isEmpty());
                String before = t.lyricsLrc == null ? "" : t.lyricsLrc;
                t.lyricsLrc = "";
                enrichFromNetEase(store, t, new ImportResult(), coverMissing, true);
                String fetched = EmbeddedTagReader.cleanLyricsText(t.lyricsLrc);
                if (!fetched.isEmpty()) {
                    lrc = fetched;
                    saveToOnlineCache = true;
                } else {
                    t.lyricsLrc = before;
                }
            } catch (Throwable ignored) {
            }
        }

        lrc = EmbeddedTagReader.cleanLyricsText(lrc);
        if (lrc.isEmpty()) return false;
        t.lyricsLrc = lrc;
        if (saveToOnlineCache) {
            try {
                File dir = cache.getParentFile();
                if (dir != null) dir.mkdirs();
                FileOutputStream fos = new FileOutputStream(cache);
                try {
                    fos.write(lrc.getBytes(StandardCharsets.UTF_8));
                } finally {
                    try { fos.close(); } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    /**
     * Register a phone original URI + fast hash in LocalStore right after uploading to PC,
     * so subsequent Wi-Fi Sync binds straight to the original file instead of downloading a duplicate copy!
     */
    public static void registerUploadedLocalRef(
            Context ctx,
            LocalStore store,
            Uri uri,
            String rawHash,
            long fileSize,
            String fileName,
            String folderName
    ) {
        if (ctx == null || store == null || uri == null || rawHash == null || rawHash.isEmpty()) return;
        String uriStr = uri.toString();
        if (!uriStr.contains("/tree/")) {
            try {
                ctx.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception noPersist) {
                return; // Only register zero-copy ref when persistent access is guaranteed!
            }
        }
        try {
            LocalStore.LibraryData lib = store.loadLibrary();
            for (Models.Track t : lib.tracks) {
                if (rawHash.equals(t.rawFileHash) || uriStr.equals(t.localAudioPath)) {
                    return; // Already tracked!
                }
            }
            int nextId = 100000;
            for (Models.Track t : lib.tracks) if (t.id > nextId) nextId = t.id;

            Models.Track t = new Models.Track();
            t.id = nextId + 1;
            t.fileName = fileName;
            t.fileSize = Math.max(0L, fileSize);
            t.rawFileHash = rawHash;
            t.fileHash = rawHash;
            t.relativePath = (folderName != null && !folderName.isEmpty()) ? (folderName + "/" + fileName) : fileName;
            t.localAudioPath = uriStr;
            t.isLocalRef = true;
            String[] parsed = parseTitleArtistFromFilename(fileName);
            t.title = parsed[0];
            t.artist = parsed[1];
            int pid = ensurePlaylist(lib, folderName);
            t.playlistIds.add(pid);
            lib.tracks.add(0, t);
            store.saveLibrary(lib);
        } catch (Exception ignored) {
        }
    }

    private static void enrichFromNetEase(
            LocalStore store,
            Models.Track t,
            ImportResult res,
            boolean needCover,
            boolean needSyncedLyrics
    ) throws Exception {
        String artistQ = ("未知歌手".equals(t.artist) ? "" : t.artist);
        String q1 = (t.title + " " + artistQ).trim();
        if (q1.isEmpty()) return;

        JSONArray songs = queryNetEaseSongs(q1);
        if ((songs == null || songs.length() == 0) && !t.title.isEmpty()) {
            String spaced = t.title.replaceAll("([\\u4e00-\\u9fff])([A-Za-z0-9])", "$1 $2")
                    .replaceAll("([A-Za-z0-9])([\\u4e00-\\u9fff])", "$1 $2").trim();
            songs = queryNetEaseSongs(spaced);
        }
        if (songs == null || songs.length() == 0) return;

        // Pick closest duration match among top 3 hits
        JSONObject best = songs.getJSONObject(0);
        if (t.duration > 10) {
            double bestDiff = 1e9;
            for (int k = 0; k < Math.min(3, songs.length()); k++) {
                JSONObject cand = songs.getJSONObject(k);
                double cd = cand.optLong("dt", 0) / 1000.0;
                double diff = cd > 10 ? Math.abs(cd - t.duration) : 9999.0;
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = cand;
                }
            }
        }
        long sid = best.optLong("id", 0);
        if (sid <= 0) return;

        if (t.album.isEmpty()) {
            JSONObject al = best.optJSONObject("al");
            if (al != null) t.album = safeTrim(al.optString("name", ""));
        }

        // Download HD cover from NetEase ONLY if song has no embedded cover
        if (needCover && (t.localCoverPath == null || t.localCoverPath.isEmpty())) {
            JSONObject al = best.optJSONObject("al");
            String picUrl = al != null ? safeTrim(al.optString("picUrl", "")) : "";
            if (!picUrl.isEmpty()) {
                byte[] imgBytes = httpGetBytes(picUrl + "?param=500y500");
                if (imgBytes != null && imgBytes.length > 500) {
                    String covName = "local_cov_" + t.id + ".jpg";
                    File covFile = store.getCoverFile(covName);
                    if (covFile != null && saveCompressedCover(imgBytes, covFile)) {
                        t.coverFile = covName;
                        t.localCoverPath = covFile.getAbsolutePath();
                        t.themeColor = extractThemeHex(covFile.getAbsolutePath());
                        res.coversFetched++;
                    }
                }
            }
        }

        // Fetch synced lyrics + official human bilingual tlyric ONLY when embedded synced lyrics are absent!
        if (needSyncedLyrics) {
            JSONObject lrcObj = httpGetJson("https://music.163.com/api/song/lyric?id=" + sid + "&lv=1&tv=1");
            JSONObject lrcNode = lrcObj.optJSONObject("lrc");
            JSONObject tNode = lrcObj.optJSONObject("tlyric");
            String rawLrc = lrcNode != null ? safeTrim(lrcNode.optString("lyric", "")) : "";
            String rawTrans = tNode != null ? safeTrim(tNode.optString("lyric", "")) : "";
            if (EmbeddedTagReader.hasSyncedTimestamps(rawLrc)) {
                if (!rawTrans.isEmpty() && rawTrans.contains("[")) {
                    t.lyricsLrc = mergeBilingualLrc(rawLrc, rawTrans);
                } else {
                    t.lyricsLrc = rawLrc;
                }
                res.lyricsFetched++;
            }
        }
    }

    private static JSONArray queryNetEaseSongs(String q) throws Exception {
        JSONObject searchObj = httpPostFormJson(
                "https://music.163.com/api/cloudsearch/pc",
                "s=" + URLEncoder.encode(q, "UTF-8") + "&type=1&limit=3"
        );
        JSONObject result = searchObj.optJSONObject("result");
        return result != null ? result.optJSONArray("songs") : null;
    }

    private static String mergeBilingualLrc(String origLrc, String transLrc) {
        List<Models.LyricLine> orig = Models.parseLrc(origLrc);
        List<Models.LyricLine> trans = Models.parseLrc(transLrc);
        if (orig.isEmpty() || trans.isEmpty()) return origLrc;

        StringBuilder sb = new StringBuilder();
        int ti = 0;
        for (Models.LyricLine o : orig) {
            String ts = formatLrcTs(o.timeMs);
            sb.append(ts).append(o.text).append('\n');
            if (o.timeMs < 0) continue;
            while (ti + 1 < trans.size() && trans.get(ti + 1).timeMs <= o.timeMs + 350) {
                if (Math.abs(trans.get(ti + 1).timeMs - o.timeMs) <= Math.abs(trans.get(ti).timeMs - o.timeMs)) {
                    ti++;
                } else {
                    break;
                }
            }
            if (ti < trans.size() && Math.abs(trans.get(ti).timeMs - o.timeMs) <= 350) {
                String tr = trans.get(ti).text.trim();
                if (!tr.isEmpty() && !tr.equalsIgnoreCase(o.text.trim())
                        && !tr.startsWith("作词") && !tr.startsWith("作曲")) {
                    sb.append(ts).append(tr).append('\n');
                }
            }
        }
        return sb.toString();
    }

    private static String formatLrcTs(long ms) {
        if (ms < 0) return "";
        long totalCs = ms / 10;
        long cs = totalCs % 100;
        long totalSec = totalCs / 100;
        long sec = totalSec % 60;
        long min = totalSec / 60;
        return String.format(Locale.US, "[%02d:%02d.%02d]", min, sec, cs);
    }

    private static String[] parseTitleArtistFromFilename(String fileName) {
        String stem = fileName;
        int dot = stem.lastIndexOf('.');
        if (dot > 0) stem = stem.substring(0, dot);
        stem = stem.trim();
        int sep = stem.indexOf(" - ");
        if (sep < 0) sep = stem.indexOf('-');
        if (sep > 0 && sep < stem.length() - 1) {
            String left = stem.substring(0, sep).trim();
            String right = stem.substring(sep + (stem.substring(sep).startsWith(" - ") ? 3 : 1)).trim();
            if (!left.isEmpty() && !right.isEmpty()) {
                return new String[]{left, right};
            }
        }
        return new String[]{stem.isEmpty() ? "未命名歌曲" : stem, "未知歌手"};
    }

    private static long copyUriToFile(Context ctx, Uri uri, File dest) throws Exception {
        long total = 0;
        try (InputStream is = ctx.getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(dest)) {
            if (is == null) return -1;
            byte[] buf = new byte[65536];
            int n;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
                total += n;
            }
        }
        return total;
    }

    private static boolean saveCompressedCover(byte[] raw, File dest) {
        Bitmap bmp = null;
        try {
            // Bounds-only pass first: embedded art can be 4000x4000 (64 MB decoded) -> always downsample!
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= 600 && bounds.outHeight / (sample * 2) >= 600) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (bmp == null) return false;
            int maxDim = 600;
            if (bmp.getWidth() > maxDim || bmp.getHeight() > maxDim) {
                float sc = Math.min((float) maxDim / bmp.getWidth(), (float) maxDim / bmp.getHeight());
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(bmp.getWidth() * sc)),
                        Math.max(1, Math.round(bmp.getHeight() * sc)), true);
                if (scaled != bmp) bmp.recycle();
                bmp = scaled;
            }
            FileOutputStream fos = new FileOutputStream(dest);
            try {
                bmp.compress(Bitmap.CompressFormat.JPEG, 86, fos);
            } finally {
                try { fos.close(); } catch (Throwable ignored) {}
            }
            return dest.exists() && dest.length() > 100;
        } catch (Throwable e) {
            return false;
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

    private static String extractThemeHex(String path) {
        try {
            Bitmap b = LocalStore.decodeCover(path, 32);
            if (b == null) return "#C20C0C";
            long rs = 0, gs = 0, bs = 0, cnt = 0;
            for (int y = 0; y < b.getHeight(); y += 2) {
                for (int x = 0; x < b.getWidth(); x += 2) {
                    int c = b.getPixel(x, y);
                    int r = Color.red(c), g = Color.green(c), bl = Color.blue(c);
                    int mx = Math.max(r, Math.max(g, bl));
                    int mn = Math.min(r, Math.min(g, bl));
                    if (mx - mn > 28 && mx > 50 && mn < 210) {
                        rs += r; gs += g; bs += bl; cnt++;
                    }
                }
            }
            b.recycle();
            if (cnt == 0) return "#C20C0C";
            return String.format(Locale.US, "#%02x%02x%02x", (int) (rs / cnt), (int) (gs / cnt), (int) (bs / cnt));
        } catch (Exception e) {
            return "#C20C0C";
        }
    }

    /**
     * Strict short-timeout online cover lookup for obscure/missing-cover tracks (called strictly off UI thread).
     * Returns null on miss or timeout so CoverCacheManager can record a 7-day negative cache.
     */
    public static byte[] fetchOnlineCoverFast(String title, String artist, double durationSec) {
        try {
            String artistQ = ("未知歌手".equals(artist) || artist == null) ? "" : artist.trim();
            String q = ((title == null ? "" : title.trim()) + " " + artistQ).trim();
            if (q.isEmpty()) return null;
            JSONObject searchObj = httpPostFormJsonTimeout(
                    "https://music.163.com/api/cloudsearch/pc",
                    "s=" + URLEncoder.encode(q, "UTF-8") + "&type=1&limit=3",
                    2500, 3500
            );
            JSONObject result = searchObj.optJSONObject("result");
            JSONArray songs = result != null ? result.optJSONArray("songs") : null;
            if (songs == null || songs.length() == 0) return null;
            JSONObject best = songs.getJSONObject(0);
            if (durationSec > 10) {
                double bestDiff = 1e9;
                for (int k = 0; k < Math.min(3, songs.length()); k++) {
                    JSONObject cand = songs.getJSONObject(k);
                    double cd = cand.optLong("dt", 0) / 1000.0;
                    double diff = cd > 10 ? Math.abs(cd - durationSec) : 9999.0;
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        best = cand;
                    }
                }
            }
            JSONObject al = best.optJSONObject("al");
            String picUrl = al != null ? safeTrim(al.optString("picUrl", "")) : "";
            if (picUrl.isEmpty()) return null;
            return httpGetBytesTimeout(picUrl + "?param=400y400", 2500, 3500);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static JSONObject httpPostFormJsonTimeout(String urlStr, String formBody, int connMs, int readMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(connMs);
        conn.setReadTimeout(readMs);
        conn.setDoOutput(true);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setRequestProperty("Referer", "https://music.163.com/");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(formBody.getBytes(StandardCharsets.UTF_8));
        }
        try (InputStream is = conn.getInputStream(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] httpGetBytesTimeout(String urlStr, int connMs, int readMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(connMs);
        conn.setReadTimeout(readMs);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setRequestProperty("Referer", "https://music.163.com/");
        if (conn.getResponseCode() != 200) {
            conn.disconnect();
            return null;
        }
        try (InputStream is = conn.getInputStream(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private static JSONObject httpPostFormJson(String urlStr, String formBody) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(10000);
        conn.setDoOutput(true);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setRequestProperty("Referer", "https://music.163.com/");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(formBody.getBytes(StandardCharsets.UTF_8));
        }
        try (InputStream is = conn.getInputStream(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            conn.disconnect();
        }
    }

    private static JSONObject httpGetJson(String urlStr) throws Exception {
        byte[] data = httpGetBytes(urlStr);
        if (data == null) return new JSONObject();
        return new JSONObject(new String(data, StandardCharsets.UTF_8));
    }

    private static byte[] httpGetBytes(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(10000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setRequestProperty("Referer", "https://music.163.com/");
        if (conn.getResponseCode() != 200) {
            conn.disconnect();
            return null;
        }
        try (InputStream is = conn.getInputStream(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.replace("\u0000", "").replace("\uFEFF", "").trim();
    }
}
