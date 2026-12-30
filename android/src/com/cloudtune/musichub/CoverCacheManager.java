package com.cloudtune.musichub;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * High-speed two-level Cover Cache Engine designed for massive Hi-Res libraries & obscure tracks:
 * 1. L1 Memory LRU (KB-sized) + L2 Disk 240x240 JPEG thumbnail cache (~10-18 KB per cover).
 * 2. Shared Album / Folder cache key: 12 tracks in one album folder share ONE disk thumbnail & HD cover,
 *    preventing redundant extraction from 12 huge FLAC files.
 * 3. External cover priority: checks cover.jpg / folder.jpg / front.jpg (plus .png/.jpeg/.webp)
 *    in the track's directory (both local File and Android SAF content:// tree URIs) BEFORE parsing audio!
 * 4. 7-day persistent negative cache for obscure tracks with no online/local cover so list scroll never stalls.
 * 5. Manual gallery cover replacement (single track or whole album) with instant cache invalidation.
 */
public class CoverCacheManager {

    public interface CoverCallback {
        void onCoverReady(String cacheKey, Bitmap thumbBmp, String hdPath);
    }

    public static final int THUMB_DIM = 240;
    public static final int HD_DIM = 600;
    private static final long NEG_CACHE_TTL_MS = 7L * 24L * 3600L * 1000L; // 7 days
    private static final String NEG_PREFS = "cloudtune_cover_neg_v2";

    private static final String[] EXTERNAL_COVER_NAMES = new String[]{
            "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
            "folder.jpg", "folder.jpeg", "folder.png", "folder.webp",
            "front.jpg", "front.jpeg", "front.png", "front.webp"
    };

    private static volatile CoverCacheManager instance;

    public static CoverCacheManager getInstance(Context ctx) {
        if (instance == null) {
            synchronized (CoverCacheManager.class) {
                if (instance == null) {
                    instance = new CoverCacheManager(ctx.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private final Context appCtx;
    private final LocalStore store;
    private final SharedPreferences negPrefs;
    private final LruCache<String, Bitmap> memCache;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final ExecutorService diskDecodeExec = Executors.newFixedThreadPool(2, new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread th = new Thread(r, "CloudTune-CoverIO");
            th.setDaemon(true);
            th.setPriority(Thread.NORM_PRIORITY - 1);
            return th;
        }
    });

    private final ExecutorService onlineExec = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread th = new Thread(r, "CloudTune-CoverNet");
            th.setDaemon(true);
            th.setPriority(Thread.MIN_PRIORITY + 1);
            return th;
        }
    });

    private final Set<String> inFlightKeys = Collections.synchronizedSet(new HashSet<String>());
    private final Set<String> inFlightNetKeys = Collections.synchronizedSet(new HashSet<String>());
    // folderKey -> Uri string (or "" if checked & absent) to avoid repeated DocumentsContract queries
    private final Map<String, String> safFolderCoverMemo = Collections.synchronizedMap(new HashMap<String, String>());

    private CoverCacheManager(Context ctx) {
        this.appCtx = ctx;
        this.store = new LocalStore(ctx);
        this.negPrefs = ctx.getSharedPreferences(NEG_PREFS, Context.MODE_PRIVATE);

        int maxKb = (int) Math.min(18 * 1024L, (Runtime.getRuntime().maxMemory() / 1024L) / 8L);
        if (maxKb < 4096) maxKb = 4096;
        this.memCache = new LruCache<String, Bitmap>(maxKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value == null ? 1 : Math.max(1, value.getByteCount() / 1024);
            }
        };
    }

    /**
     * Compute shared cover cache key by Album or Folder path so tracks in the same album/folder
     * share ONE thumbnail + HD cover without re-decoding every FLAC!
     */
    public static String computeGroupKey(Models.Track t) {
        if (t == null) return "none";
        // If track already has an explicit track-specific custom cover, key by that cover file
        if (t.localCoverPath != null && !t.localCoverPath.isEmpty()) {
            String name = new File(t.localCoverPath).getName();
            if (name.startsWith("custom_cov_") || !name.startsWith("local_cov_")) {
                return "file:" + t.localCoverPath;
            }
        }
        String dir = extractParentDir(t.relativePath);
        String alb = (t.album == null) ? "" : t.album.trim();
        String albLow = alb.toLowerCase(Locale.ROOT);
        boolean validAlbum = !albLow.isEmpty()
                && !albLow.equals("未知专辑")
                && !albLow.equals("unknown")
                && !albLow.equals("unknown album")
                && !albLow.equals("music")
                && !albLow.equals("singles")
                && !albLow.equals("单曲");
        if (validAlbum) {
            String art = (t.artist == null) ? "" : t.artist.trim().toLowerCase(Locale.ROOT);
            if (!dir.isEmpty()) {
                return "albdir:" + dir.toLowerCase(Locale.ROOT) + "|" + albLow;
            }
            return "alb:" + albLow + "|" + art;
        }
        if (!dir.isEmpty()) {
            return "dir:" + dir.toLowerCase(Locale.ROOT);
        }
        if (t.localCoverPath != null && !t.localCoverPath.isEmpty()) {
            return "file:" + t.localCoverPath;
        }
        return "trk:" + t.id;
    }

    public static String computePathKey(String path) {
        if (path == null || path.isEmpty()) return "";
        return "file:" + path;
    }

    private static String extractParentDir(String relPath) {
        if (relPath == null || relPath.isEmpty()) return "";
        String norm = relPath.replace('\\', '/');
        while (norm.startsWith("/")) norm = norm.substring(1);
        int slash = norm.lastIndexOf('/');
        return slash > 0 ? norm.substring(0, slash) : "";
    }

    public File getThumbFileForKey(String key) {
        return new File(store.getThumbCacheDir(), "th_" + sha1Short(key) + ".jpg");
    }

    public File getSharedHdFileForKey(String key) {
        return new File(store.getCoverDir(), "grp_" + sha1Short(key) + ".jpg");
    }

    /** Instant L1 memory hit (0ms, safe on UI thread). */
    public Bitmap getFromMemory(String key) {
        if (key == null || key.isEmpty()) return null;
        Bitmap b = memCache.get(key);
        if (b != null && b.isRecycled()) {
            memCache.remove(key);
            return null;
        }
        return b;
    }

    public void putInMemory(String key, Bitmap bmp) {
        if (key != null && !key.isEmpty() && bmp != null && !bmp.isRecycled()) {
            memCache.put(key, bmp);
        }
    }

    public void evictKey(String key) {
        if (key == null || key.isEmpty()) return;
        memCache.remove(key);
        clearNegativeCache(key);
    }

    public boolean isNegativelyCached(String key) {
        if (key == null || key.isEmpty()) return false;
        long ts = negPrefs.getLong(sha1Short(key), 0L);
        if (ts <= 0L) return false;
        if (System.currentTimeMillis() - ts > NEG_CACHE_TTL_MS) {
            negPrefs.edit().remove(sha1Short(key)).apply();
            return false;
        }
        return true;
    }

    public void markNegativeCache(String key) {
        if (key == null || key.isEmpty()) return;
        negPrefs.edit().putLong(sha1Short(key), System.currentTimeMillis()).apply();
    }

    public void clearNegativeCache(String key) {
        if (key == null || key.isEmpty()) return;
        negPrefs.edit().remove(sha1Short(key)).apply();
    }

    public int clearAllCaches() {
        memCache.evictAll();
        safFolderCoverMemo.clear();
        int negCount = negPrefs.getAll().size();
        negPrefs.edit().clear().apply();
        int deleted = 0;
        File[] thumbs = store.getThumbCacheDir().listFiles();
        if (thumbs != null) {
            for (File f : thumbs) {
                if (f.isFile() && f.delete()) deleted++;
            }
        }
        return deleted + negCount;
    }

    public long getThumbCacheBytes() {
        long sum = 0;
        File[] thumbs = store.getThumbCacheDir().listFiles();
        if (thumbs != null) {
            for (File f : thumbs) if (f.isFile()) sum += f.length();
        }
        return sum;
    }

    /**
     * Async load thumbnail for a known file path (e.g. album/artist/playlist coverPath).
     * Decodes from 240x240 disk cache (creating it if missing) strictly off the UI thread.
     */
    public void loadPathThumbAsync(final String coverPath, final CoverCallback cb) {
        if (coverPath == null || coverPath.isEmpty()) return;
        final String key = computePathKey(coverPath);
        Bitmap hit = getFromMemory(key);
        if (hit != null) {
            if (cb != null) cb.onCoverReady(key, hit, coverPath);
            return;
        }
        if (!inFlightKeys.add(key)) return;
        diskDecodeExec.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bmp = null;
                try {
                    File thumbFile = getThumbFileForKey(key);
                    if (thumbFile.exists() && thumbFile.length() > 100) {
                        bmp = decodeSampledFile(thumbFile, THUMB_DIM);
                    }
                    if (bmp == null) {
                        File src = new File(coverPath);
                        if (src.exists() && src.length() > 100) {
                            bmp = generateThumbFromFile(src, thumbFile);
                        }
                    }
                    if (bmp != null) putInMemory(key, bmp);
                } catch (Throwable ignored) {
                } finally {
                    inFlightKeys.remove(key);
                }
                if (bmp != null && cb != null) {
                    final Bitmap finalBmp = bmp;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onCoverReady(key, finalBmp, coverPath);
                        }
                    });
                }
            }
        });
    }

    /**
     * Async two-level + shared-album/folder + external-file-first cover loader for any Track.
     */
    public void loadTrackThumbAsync(final Models.Track track, final boolean allowOnlineFallback, final CoverCallback cb) {
        if (track == null) return;
        final String groupKey = computeGroupKey(track);

        // 1) Instant L1 memory hit
        Bitmap mem = getFromMemory(groupKey);
        if (mem != null) {
            if (cb != null) cb.onCoverReady(groupKey, mem, track.localCoverPath);
            return;
        }
        if (!inFlightKeys.add(groupKey)) return;

        diskDecodeExec.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bmp = null;
                String resolvedHdPath = track.localCoverPath;
                try {
                    File thumbFile = getThumbFileForKey(groupKey);
                    File sharedHd = getSharedHdFileForKey(groupKey);

                    // 2) Instant L2 disk thumbnail hit (~12 KB)
                    if (thumbFile.exists() && thumbFile.length() > 100) {
                        bmp = decodeSampledFile(thumbFile, THUMB_DIM);
                        if (sharedHd.exists() && sharedHd.length() > 100 && (resolvedHdPath == null || resolvedHdPath.isEmpty())) {
                            resolvedHdPath = sharedHd.getAbsolutePath();
                            track.coverFile = sharedHd.getName();
                            track.localCoverPath = resolvedHdPath;
                        }
                    }

                    // 3) Existing track cover file -> generate 240x240 thumb
                    if (bmp == null && resolvedHdPath != null && !resolvedHdPath.isEmpty()) {
                        File src = new File(resolvedHdPath);
                        if (src.exists() && src.length() > 100) {
                            bmp = generateThumbFromFile(src, thumbFile);
                        }
                    }

                    // 4) Shared HD cover already extracted by a sibling track in the same album/folder!
                    if (bmp == null && sharedHd.exists() && sharedHd.length() > 100) {
                        resolvedHdPath = sharedHd.getAbsolutePath();
                        track.coverFile = sharedHd.getName();
                        track.localCoverPath = resolvedHdPath;
                        bmp = generateThumbFromFile(sharedHd, thumbFile);
                    }

                    // 5) External cover.jpg / folder.jpg / front.jpg priority (fast, skips decoding FLAC!)
                    if (bmp == null && track.localAudioPath != null && !track.localAudioPath.isEmpty()) {
                        byte[] extBytes = findExternalCoverBytes(track.localAudioPath);
                        if (extBytes != null && extBytes.length > 300) {
                            if (saveScaledJpeg(extBytes, sharedHd, HD_DIM, 86)) {
                                resolvedHdPath = sharedHd.getAbsolutePath();
                                track.coverFile = sharedHd.getName();
                                track.localCoverPath = resolvedHdPath;
                                bmp = generateThumbFromBytes(extBytes, thumbFile);
                            }
                        }
                    }

                    // 6) Embedded artwork extraction (ONLY once per shared album/folder group!)
                    if (bmp == null && track.localAudioPath != null && !track.localAudioPath.isEmpty()) {
                        byte[] emb = extractEmbeddedPicture(track.localAudioPath);
                        if (emb != null && emb.length > 300) {
                            if (saveScaledJpeg(emb, sharedHd, HD_DIM, 86)) {
                                resolvedHdPath = sharedHd.getAbsolutePath();
                                track.coverFile = sharedHd.getName();
                                track.localCoverPath = resolvedHdPath;
                                bmp = generateThumbFromBytes(emb, thumbFile);
                            }
                        }
                    }

                    if (bmp != null) {
                        putInMemory(groupKey, bmp);
                        clearNegativeCache(groupKey);
                    } else if (allowOnlineFallback && store.isOnlineEnrich() && !isNegativelyCached(groupKey)) {
                        // 7) Short-timeout async online fallback (never blocks local IO or list scroll)
                        scheduleOnlineCoverFetch(track, groupKey, thumbFile, sharedHd, cb);
                    }
                } catch (Throwable ignored) {
                } finally {
                    inFlightKeys.remove(groupKey);
                }

                if (bmp != null && cb != null) {
                    final Bitmap finalBmp = bmp;
                    final String finalHd = resolvedHdPath;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onCoverReady(groupKey, finalBmp, finalHd);
                        }
                    });
                }
            }
        });
    }

    /**
     * Synchronous helper called by LocalImporter/MusicService when playing a track that needs HD cover.
     * Reuses external cover priority + shared album/folder disk cache.
     */
    public boolean resolveCoverSyncForTrack(Models.Track track) {
        if (track == null) return false;
        String groupKey = computeGroupKey(track);
        File sharedHd = getSharedHdFileForKey(groupKey);
        File thumbFile = getThumbFileForKey(groupKey);

        if (track.localCoverPath != null && !track.localCoverPath.isEmpty()) {
            File f = new File(track.localCoverPath);
            if (f.exists() && f.length() > 100) {
                if (!thumbFile.exists()) generateThumbFromFile(f, thumbFile);
                return true;
            }
        }
        if (sharedHd.exists() && sharedHd.length() > 100) {
            track.coverFile = sharedHd.getName();
            track.localCoverPath = sharedHd.getAbsolutePath();
            if (!thumbFile.exists()) generateThumbFromFile(sharedHd, thumbFile);
            return true;
        }
        if (track.localAudioPath != null && !track.localAudioPath.isEmpty()) {
            byte[] extBytes = findExternalCoverBytes(track.localAudioPath);
            if (extBytes != null && extBytes.length > 300 && saveScaledJpeg(extBytes, sharedHd, HD_DIM, 86)) {
                track.coverFile = sharedHd.getName();
                track.localCoverPath = sharedHd.getAbsolutePath();
                Bitmap th = generateThumbFromBytes(extBytes, thumbFile);
                if (th != null) putInMemory(groupKey, th);
                clearNegativeCache(groupKey);
                return true;
            }
            byte[] emb = extractEmbeddedPicture(track.localAudioPath);
            if (emb != null && emb.length > 300 && saveScaledJpeg(emb, sharedHd, HD_DIM, 86)) {
                track.coverFile = sharedHd.getName();
                track.localCoverPath = sharedHd.getAbsolutePath();
                Bitmap th = generateThumbFromBytes(emb, thumbFile);
                if (th != null) putInMemory(groupKey, th);
                clearNegativeCache(groupKey);
                return true;
            }
        }
        return false;
    }

    private void scheduleOnlineCoverFetch(
            final Models.Track track,
            final String groupKey,
            final File thumbFile,
            final File sharedHd,
            final CoverCallback cb
    ) {
        if (!inFlightNetKeys.add(groupKey)) return;
        onlineExec.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bmp = null;
                String hdPath = null;
                try {
                    if (isNegativelyCached(groupKey)) return;
                    byte[] imgBytes = LocalImporter.fetchOnlineCoverFast(track.title, track.artist, track.duration);
                    if (imgBytes != null && imgBytes.length > 500) {
                        if (saveScaledJpeg(imgBytes, sharedHd, HD_DIM, 86)) {
                            hdPath = sharedHd.getAbsolutePath();
                            track.coverFile = sharedHd.getName();
                            track.localCoverPath = hdPath;
                            bmp = generateThumbFromBytes(imgBytes, thumbFile);
                            if (bmp != null) {
                                putInMemory(groupKey, bmp);
                                clearNegativeCache(groupKey);
                            }
                        }
                    } else {
                        // Obscure track: record 7-day negative cache so we never re-query repeatedly!
                        markNegativeCache(groupKey);
                    }
                } catch (Throwable ignored) {
                    // Timeout / network error: still mark negative cache to prevent scroll thrashing
                    markNegativeCache(groupKey);
                } finally {
                    inFlightNetKeys.remove(groupKey);
                }
                if (bmp != null && cb != null) {
                    final Bitmap finalBmp = bmp;
                    final String finalHd = hdPath;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onCoverReady(groupKey, finalBmp, finalHd);
                        }
                    });
                }
            }
        });
    }

    /**
     * Save a user-picked image from phone gallery as custom HD + 240x240 cover for a track or album.
     * Clears any negative cache and refreshes L1/L2 caches immediately.
     */
    public File saveCustomCoverFromUri(Uri imageUri, String targetKey) {
        if (imageUri == null || targetKey == null || targetKey.isEmpty()) return null;
        try {
            byte[] raw = readUriBytesBounded(imageUri, 12 * 1024 * 1024);
            if (raw == null || raw.length < 200) return null;
            File hdFile = new File(store.getCoverDir(), "custom_cov_" + sha1Short(targetKey) + "_" + System.currentTimeMillis() + ".jpg");
            if (!saveScaledJpeg(raw, hdFile, HD_DIM, 88)) return null;

            // Update both custom file key & group key caches
            String fileKey = computePathKey(hdFile.getAbsolutePath());
            File thumbByFile = getThumbFileForKey(fileKey);
            Bitmap th = generateThumbFromBytes(raw, thumbByFile);
            if (th != null) {
                putInMemory(fileKey, th);
                putInMemory(targetKey, th);
                File thumbByGroup = getThumbFileForKey(targetKey);
                generateThumbFromBytes(raw, thumbByGroup);
            }
            clearNegativeCache(targetKey);
            return hdFile;
        } catch (Throwable e) {
            return null;
        }
    }

    // ==================== External Cover Detection (Local File + SAF Tree) ====================

    private byte[] findExternalCoverBytes(String audioPath) {
        if (audioPath == null || audioPath.isEmpty()) return null;
        if (!audioPath.startsWith("content://")) {
            try {
                File af = new File(audioPath);
                File parent = af.getParentFile();
                if (parent == null || !parent.isDirectory()) return null;
                File[] files = parent.listFiles();
                if (files == null) return null;
                for (String target : EXTERNAL_COVER_NAMES) {
                    for (File cand : files) {
                        if (cand.isFile() && cand.getName().equalsIgnoreCase(target) && cand.length() > 300 && cand.length() < 15 * 1024 * 1024) {
                            return readFileBytes(cand);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        // SAF content:// tree URI -> derive parent directory docId & check ONCE per folder!
        try {
            Uri docUri = Uri.parse(audioPath);
            if (!audioPath.contains("/tree/")) return null;
            String docId = DocumentsContract.getDocumentId(docUri);
            if (docId == null || docId.isEmpty()) return null;
            int slash = docId.lastIndexOf('/');
            if (slash <= 0) return null;
            String parentDocId = docId.substring(0, slash);
            String treeId = DocumentsContract.getTreeDocumentId(docUri);
            String folderMemoKey = docUri.getAuthority() + "|" + treeId + "|" + parentDocId;

            String cachedCoverUri = safFolderCoverMemo.get(folderMemoKey);
            if (cachedCoverUri == null) {
                cachedCoverUri = "";
                Uri treeUri = DocumentsContract.buildTreeDocumentUri(docUri.getAuthority(), treeId);
                Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
                String[] proj = new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                };
                String foundId = null;
                int bestPriority = Integer.MAX_VALUE;
                Cursor c = null;
                try {
                    c = appCtx.getContentResolver().query(childrenUri, proj, null, null, null);
                    if (c != null) {
                        while (c.moveToNext()) {
                            String cid = c.getString(0);
                            String cname = c.getString(1);
                            if (cid == null || cname == null) continue;
                            String low = cname.toLowerCase(Locale.ROOT);
                            for (int p = 0; p < EXTERNAL_COVER_NAMES.length; p++) {
                                if (EXTERNAL_COVER_NAMES[p].equals(low) && p < bestPriority) {
                                    bestPriority = p;
                                    foundId = cid;
                                    break;
                                }
                            }
                        }
                    }
                } finally {
                    if (c != null) try { c.close(); } catch (Throwable ignored) {}
                }
                if (foundId != null) {
                    cachedCoverUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, foundId).toString();
                }
                safFolderCoverMemo.put(folderMemoKey, cachedCoverUri);
            }
            if (!cachedCoverUri.isEmpty()) {
                return readUriBytesBounded(Uri.parse(cachedCoverUri), 10 * 1024 * 1024);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private byte[] extractEmbeddedPicture(String audioPath) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            if (audioPath.startsWith("content://")) {
                mmr.setDataSource(appCtx, Uri.parse(audioPath));
            } else {
                mmr.setDataSource(audioPath);
            }
            return mmr.getEmbeddedPicture();
        } catch (Throwable ignored) {
            return null;
        } finally {
            try { mmr.release(); } catch (Throwable ignored) {}
        }
    }

    // ==================== Safe Downsampled Image I/O ====================

    private static Bitmap decodeSampledFile(File file, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= maxDim && bounds.outHeight / (sample * 2) >= maxDim) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Bitmap generateThumbFromFile(File src, File thumbOut) {
        try {
            Bitmap bmp = decodeSampledFile(src, THUMB_DIM);
            if (bmp == null) return null;
            Bitmap scaled = scaleDown(bmp, THUMB_DIM);
            saveBitmapJpeg(scaled, thumbOut, 80);
            return scaled;
        } catch (Throwable e) {
            return null;
        }
    }

    private static Bitmap generateThumbFromBytes(byte[] raw, File thumbOut) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= THUMB_DIM && bounds.outHeight / (sample * 2) >= THUMB_DIM) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (bmp == null) return null;
            Bitmap scaled = scaleDown(bmp, THUMB_DIM);
            saveBitmapJpeg(scaled, thumbOut, 80);
            return scaled;
        } catch (Throwable e) {
            return null;
        }
    }

    public static boolean saveScaledJpeg(byte[] raw, File dest, int maxDim, int quality) {
        Bitmap bmp = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= maxDim && bounds.outHeight / (sample * 2) >= maxDim) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (bmp == null) return false;
            bmp = scaleDown(bmp, maxDim);
            saveBitmapJpeg(bmp, dest, quality);
            return dest.exists() && dest.length() > 100;
        } catch (Throwable e) {
            return false;
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

    private static Bitmap scaleDown(Bitmap bmp, int maxDim) {
        if (bmp.getWidth() <= maxDim && bmp.getHeight() <= maxDim) return bmp;
        float sc = Math.min((float) maxDim / bmp.getWidth(), (float) maxDim / bmp.getHeight());
        Bitmap scaled = Bitmap.createScaledBitmap(
                bmp,
                Math.max(1, Math.round(bmp.getWidth() * sc)),
                Math.max(1, Math.round(bmp.getHeight() * sc)),
                true
        );
        if (scaled != bmp) bmp.recycle();
        return scaled;
    }

    private static void saveBitmapJpeg(Bitmap bmp, File dest, int quality) {
        try {
            File dir = dest.getParentFile();
            if (dir != null) dir.mkdirs();
            File tmp = new File(dest.getAbsolutePath() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, fos);
            }
            if (dest.exists()) dest.delete();
            tmp.renameTo(dest);
        } catch (Throwable ignored) {
        }
    }

    private byte[] readUriBytesBounded(Uri uri, int maxBytes) {
        try (InputStream is = appCtx.getContentResolver().openInputStream(uri);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            if (is == null) return null;
            byte[] buf = new byte[16384];
            int total = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) return null;
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Throwable e) {
            return null;
        }
    }

    private static byte[] readFileBytes(File f) {
        try (java.io.FileInputStream fis = new java.io.FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } catch (Throwable e) {
            return null;
        }
    }

    public static String sha1Short(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            char[] hex = "0123456789abcdef".toCharArray();
            char[] out = new char[16];
            for (int i = 0; i < 8; i++) {
                int v = d[i] & 0xFF;
                out[i * 2] = hex[v >>> 4];
                out[i * 2 + 1] = hex[v & 0x0F];
            }
            return new String(out);
        } catch (Exception e) {
            return Integer.toHexString(text == null ? 0 : text.hashCode());
        }
    }
}
