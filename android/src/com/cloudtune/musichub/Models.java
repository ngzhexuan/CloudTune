package com.cloudtune.musichub;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Models {

    public static class Track {
        public int id;
        public String title = "";
        public String artist = "未知歌手";
        public String album = "";
        public String albumArtist = "";
        public int discNumber = 0;
        public int trackNumber = 0;
        public int year = 0;
        public String genre = "";
        public long addedAtMs = 0L;
        public long lastPlayedMs = 0L;
        public int playCount = 0;
        public double duration = 0;
        public String fileName = "";
        public long fileSize = 0;
        public String fileHash = "";
        public String rawFileHash = ""; // Exact 16-char SHA-1(size + first64K + last64K) matching PC!
        public String relativePath = ""; // e.g. "华语流行/晴天.flac"
        public boolean isLocalRef = false; // true => in-place zero-copy reference to user's original file!
        public boolean lazyCoverTried = false;  // runtime-only, not persisted
        public boolean lazyLyricsTried = false; // runtime-only, not persisted
        public String coverFile = "";
        public String themeColor = "#C20C0C";
        public String lyricsLrc = "";
        public double lyricsOffset = 0;
        public boolean liked = false;
        public List<Integer> playlistIds = new ArrayList<>();
        public String localAudioPath = "";
        public String localCoverPath = "";
    }

    public static class Playlist {
        public int id;
        public String name = "";
        public String description = "";
        public String icon = "🎵";
        public boolean isSystem = false;
        public List<Integer> trackOrderIds = new ArrayList<>();
    }

    public static class LyricLine {
        public final long timeMs; // -1 for unsynced plain lyrics
        public final String text;
        public String trans = "";

        public LyricLine(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    private static final Pattern TS_PATTERN = Pattern.compile("[\\[［](\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?[\\]］]");
    private static final Pattern WORD_TS_PATTERN = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>");
    private static final Pattern OFFSET_PATTERN = Pattern.compile("\\[offset\\s*:\\s*([+-]?\\d+)\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern META_TAG_PATTERN = Pattern.compile("^\\[(ti|ar|al|by|re|ve|length|offset)\\s*:.*\\]$", Pattern.CASE_INSENSITIVE);

    public static boolean containsCjk(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if ((ch >= 0x4E00 && ch <= 0x9FFF) || (ch >= 0x3400 && ch <= 0x4DBF)
                    || (ch >= 0xF900 && ch <= 0xFAFF)) {
                return true;
            }
        }
        return false;
    }

    public static List<LyricLine> parseLrc(String lrcText) {
        List<LyricLine> lines = new ArrayList<>();
        if (lrcText == null || lrcText.replace("\u0000", "").trim().isEmpty()) {
            return lines;
        }
        String cleaned = lrcText.replace("\u0000", "").replace("\uFEFF", "");
        long headerOffsetMs = 0L;
        Matcher om = OFFSET_PATTERN.matcher(cleaned);
        if (om.find()) {
            try { headerOffsetMs = Long.parseLong(om.group(1)); } catch (Exception ignored) {}
        }
        boolean hasTs = false;
        String[] rawLines = cleaned.split("\\r\\n|\\r|\\n");
        for (String raw : rawLines) {
            Matcher m = TS_PATTERN.matcher(raw);
            List<Long> times = new ArrayList<>();
            while (m.find()) {
                hasTs = true;
                long mins = Long.parseLong(m.group(1));
                long secs = Long.parseLong(m.group(2));
                String frac = m.group(3);
                long ms = 0;
                if (frac != null) {
                    if (frac.length() == 1) ms = Long.parseLong(frac) * 100;
                    else if (frac.length() == 2) ms = Long.parseLong(frac) * 10;
                    else ms = Long.parseLong(frac.substring(0, 3));
                }
                times.add(Math.max(0L, mins * 60000L + secs * 1000L + ms - headerOffsetMs));
            }
            if (!times.isEmpty()) {
                String text = TS_PATTERN.matcher(raw).replaceAll("");
                text = WORD_TS_PATTERN.matcher(text).replaceAll("").trim();
                if (!text.isEmpty()) {
                    for (Long t : times) {
                        lines.add(new LyricLine(t, text));
                    }
                }
            }
        }
        if (hasTs && !lines.isEmpty()) {
            Collections.sort(lines, new Comparator<LyricLine>() {
                @Override
                public int compare(LyricLine a, LyricLine b) {
                    return Long.compare(a.timeMs, b.timeMs);
                }
            });
            // Group lines sharing identical or close (< 50ms, or <= 120ms bilingual) timestamps so
            // primary lyrics and Chinese translations ALWAYS highlight simultaneously as one group.
            List<LyricLine> merged = new ArrayList<>();
            for (LyricLine item : lines) {
                if (!merged.isEmpty()) {
                    LyricLine prev = merged.get(merged.size() - 1);
                    long diff = Math.abs(item.timeMs - prev.timeMs);
                    boolean sameGroup = diff <= 50
                            || (diff <= 120 && prev.trans.isEmpty() && (containsCjk(item.text) != containsCjk(prev.text)));
                    if (sameGroup) {
                        if (!item.text.equalsIgnoreCase(prev.text) && !item.text.equalsIgnoreCase(prev.trans)) {
                            if (prev.trans.isEmpty()) {
                                prev.trans = item.text;
                            } else if (containsCjk(item.text) && !containsCjk(prev.trans)) {
                                // Prefer Chinese translation over intermediate romaji line
                                prev.trans = item.text;
                            } else if (diff <= 50 && prev.trans.length() + item.text.length() <= 60) {
                                prev.trans = prev.trans + " / " + item.text;
                            }
                        }
                        continue;
                    }
                }
                merged.add(item);
            }
            return merged;
        }
        for (String raw : rawLines) {
            String s = raw.trim();
            if (!s.isEmpty() && !META_TAG_PATTERN.matcher(s).matches()) {
                lines.add(new LyricLine(-1, s));
            }
        }
        return lines;
    }

    public static String formatMs(long ms) {
        long sec = Math.max(0, ms / 1000);
        long m = sec / 60;
        long r = sec % 60;
        return String.format("%02d:%02d", m, r);
    }
}
