package com.cloudtune.musichub;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure-Java (no Android imports) non-recursive BFS folder scanner + sub-playlist planner.
 * The Android side plugs in a ContentResolver/DocumentsContract based {@link Source};
 * unit/stress tests plug in a synthetic in-memory source.
 *
 * Safety properties:
 *  - Iterative BFS queue (no recursion => no StackOverflow on deep trees).
 *  - A failing directory (exception / Throwable) is skipped, never aborts the whole scan.
 *  - Only light entries (id + name) are held in memory, never covers or lyrics.
 */
public class TreeScanner {

    public static final int MAX_AUDIO = 30000;
    public static final int MAX_DIRS = 8000;
    public static final int MAX_DEPTH = 16;

    public static class Entry {
        public final String id;
        public final String name;
        public final boolean dir;

        public Entry(String id, String name, boolean dir) {
            this.id = id;
            this.name = name;
            this.dir = dir;
        }
    }

    /** One directory's direct children. Implementations must close their own cursors/streams. */
    public interface Source {
        String rootId();

        String rootName();

        List<Entry> list(String dirId) throws Exception;
    }

    public interface Progress {
        void onScan(int dirsDone, int dirsKnown, int audioFound, String currentDir);
    }

    public static class Audio {
        public final String id;
        public final String name;
        public final String relDir;   // e.g. "Root/A/B"
        public int folderIndex;       // 1-based among folders that directly contain audio
        public String playlist;       // resolved unique playlist name

        Audio(String id, String name, String relDir) {
            this.id = id;
            this.name = name;
            this.relDir = relDir;
        }

        public String relativePath() {
            return relDir.isEmpty() ? name : relDir + "/" + name;
        }
    }

    public static class Result {
        public String rootName = "";
        public final List<Audio> audio = new ArrayList<>();
        public int audioFolderCount = 0;
        public int dirsScanned = 0;
        public int dirsFailed = 0;
        public boolean truncated = false;
        public boolean cancelled = false;
        /** relDir -> playlist name, only for dirs that directly hold audio (in discovery order). */
        public final Map<String, String> playlistByDir = new LinkedHashMap<>();
    }

    private static class Node {
        final String id;
        final String relDir;
        final int depth;

        Node(String id, String relDir, int depth) {
            this.id = id;
            this.relDir = relDir;
            this.depth = depth;
        }
    }

    public static boolean isAudioName(String name) {
        if (name == null) return false;
        String low = name.toLowerCase(Locale.ROOT);
        return low.endsWith(".flac") || low.endsWith(".wav") || low.endsWith(".mp3")
                || low.endsWith(".m4a") || low.endsWith(".aac") || low.endsWith(".ogg")
                || low.endsWith(".opus") || low.endsWith(".wma") || low.endsWith(".ape")
                || low.endsWith(".alac") || low.endsWith(".aiff") || low.endsWith(".aif");
    }

    public static Result scan(Source src, Progress progress, AtomicBoolean cancel) {
        Result res = new Result();
        res.rootName = safe(src.rootName(), "音乐");
        ArrayDeque<Node> queue = new ArrayDeque<>();
        queue.add(new Node(src.rootId(), res.rootName, 0));

        Map<String, List<Audio>> byDir = new LinkedHashMap<>();
        int dirsDone = 0;
        long lastEmit = 0L;

        while (!queue.isEmpty()) {
            if (cancel != null && cancel.get()) {
                res.cancelled = true;
                break;
            }
            if (dirsDone >= MAX_DIRS || res.audio.size() >= MAX_AUDIO) {
                res.truncated = true;
                break;
            }
            Node node = queue.poll();
            List<Entry> children;
            try {
                children = src.list(node.id);
            } catch (Throwable t) {
                res.dirsFailed++;
                dirsDone++;
                continue; // bad folder: skip, keep scanning the rest
            }
            dirsDone++;
            if (children != null) {
                for (Entry e : children) {
                    if (e == null || e.name == null || e.name.startsWith(".")) continue;
                    if (e.dir) {
                        if (node.depth + 1 <= MAX_DEPTH) {
                            queue.add(new Node(e.id, node.relDir + "/" + e.name, node.depth + 1));
                        }
                    } else if (isAudioName(e.name) && res.audio.size() < MAX_AUDIO) {
                        Audio a = new Audio(e.id, e.name, node.relDir);
                        res.audio.add(a);
                        List<Audio> bucket = byDir.get(node.relDir);
                        if (bucket == null) {
                            bucket = new ArrayList<>();
                            byDir.put(node.relDir, bucket);
                        }
                        bucket.add(a);
                    }
                }
            }
            res.dirsScanned = dirsDone;
            if (progress != null) {
                long now = System.nanoTime();
                if (now - lastEmit > 90_000_000L || queue.isEmpty()) {
                    lastEmit = now;
                    progress.onScan(dirsDone, dirsDone + queue.size(), res.audio.size(), lastName(node.relDir));
                }
            }
        }

        Map<String, String> names = planPlaylistNames(byDir.keySet());
        res.playlistByDir.putAll(names);
        int idx = 0;
        for (Map.Entry<String, List<Audio>> en : byDir.entrySet()) {
            idx++;
            String pl = names.get(en.getKey());
            for (Audio a : en.getValue()) {
                a.folderIndex = idx;
                a.playlist = pl;
            }
        }
        res.audioFolderCount = byDir.size();
        return res;
    }

    /**
     * Unique playlist names for dirs that hold audio.
     * leaf name when unique; else "parent / leaf"; else the full path joined with " / ".
     */
    public static Map<String, String> planPlaylistNames(Iterable<String> relDirs) {
        List<String> dirs = new ArrayList<>();
        for (String d : relDirs) dirs.add(d);
        Map<String, Integer> leafCount = new HashMap<>();
        for (String d : dirs) leafCount.merge(lastName(d), 1, Integer::sum);

        Map<String, String> out = new LinkedHashMap<>();
        Map<String, Integer> pairCount = new HashMap<>();
        for (String d : dirs) {
            if (leafCount.get(lastName(d)) > 1) pairCount.merge(parentLeaf(d), 1, Integer::sum);
        }
        for (String d : dirs) {
            String leaf = lastName(d);
            if (leafCount.get(leaf) == 1) {
                out.put(d, leaf);
            } else {
                String pl = parentLeaf(d);
                if (pairCount.get(pl) != null && pairCount.get(pl) > 1) {
                    pl = d.replace("/", " / ");
                }
                out.put(d, pl);
            }
        }
        return out;
    }

    static String lastName(String relDir) {
        int i = relDir.lastIndexOf('/');
        return i >= 0 ? relDir.substring(i + 1) : relDir;
    }

    static String parentLeaf(String relDir) {
        String[] parts = relDir.split("/");
        if (parts.length >= 2) return parts[parts.length - 2] + " / " + parts[parts.length - 1];
        return relDir;
    }

    private static String safe(String s, String def) {
        return (s == null || s.trim().isEmpty()) ? def : s.trim();
    }

    /** Collects items and hands them over in fixed-size batches (bounded memory + incremental persistence). */
    public static class BatchBuffer<T> {
        public interface Flusher<T> {
            void flush(List<T> batch) throws Exception;
        }

        private final int size;
        private final Flusher<T> flusher;
        private List<T> cur = new ArrayList<>();
        public int flushCount = 0;

        public BatchBuffer(int size, Flusher<T> flusher) {
            this.size = Math.max(1, size);
            this.flusher = flusher;
        }

        public void add(T item) throws Exception {
            cur.add(item);
            if (cur.size() >= size) flush();
        }

        public void flush() throws Exception {
            if (cur.isEmpty()) return;
            List<T> toWrite = cur;
            cur = new ArrayList<>();
            flushCount++;
            flusher.flush(toWrite);
        }
    }
}
