package com.cloudtune.musichub;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/**
 * Zero-dependency binary audio metadata reader & fast fingerprint engine.
 * Supports BOTH File and zero-copy Android content:// Uri (via FileChannel on ParcelFileDescriptor):
 * - FLAC (Vorbis Comment: LYRICS / SYNCEDLYRICS / UNSYNCEDLYRICS / LRC)
 * - MP3 / ID3v2.2, v2.3 & v2.4 (USLT / ULT / SYLT / TXXX:LYRICS, UTF-8 / UTF-16 / GB18030)
 * - M4A / MP4 / AAC (moov -> udta -> meta -> ilst -> ©lyr & ---- freeform)
 * - OGG / Opus (Vorbis Comment / OpusTags)
 * - computeFastHash(): exact 16-char SHA-1(str(size) + first_64KB + last_64KB) bit-identical to PC Python!
 */
public class EmbeddedTagReader {

    public static class TagInfo {
        public String lyrics = "";
        public String title = "";
        public String artist = "";
        public String album = "";
        public String albumArtist = "";
        public int discNumber = 0;
        public int trackNumber = 0;
        public int year = 0;
        public String genre = "";
        public boolean isCompilation = false;
        // Phase 2: ReplayGain tags (nullable when absent)
        public Float rgTrackGainDb = null;
        public Float rgAlbumGainDb = null;
        public Float rgTrackPeak = null;
        public Float rgAlbumPeak = null;
        // Phase 2: Real audio stream technical parameters from container header
        public String codec = "";
        public int sampleRate = 0;
        public int bitsPerSample = 0;
        public int channels = 0;
        public int bitrateKbps = 0;
        public double durationSec = 0.0;
    }

    public static int parseLeadingPositiveInt(String raw) {
        if (raw == null) return 0;
        Matcher m = Pattern.compile("(\\d{1,4})").matcher(raw.trim());
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        return 0;
    }

    public static int parseYearInt(String raw) {
        if (raw == null) return 0;
        Matcher m = Pattern.compile("((?:19|20)\\d{2})").matcher(raw.trim());
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        return 0;
    }

    private static Float parseReplayGainDb(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toUpperCase(Locale.ROOT).replace("DB", "").trim();
        if (s.isEmpty()) return null;
        try {
            float v = Float.parseFloat(s);
            if (!Float.isNaN(v) && !Float.isInfinite(v) && v >= -30f && v <= 30f) return v;
        } catch (Exception ignored) {}
        return null;
    }

    private static Float parseReplayGainPeak(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        try {
            float v = Float.parseFloat(s);
            if (!Float.isNaN(v) && !Float.isInfinite(v) && v > 0f && v <= 10f) return v;
        } catch (Exception ignored) {}
        return null;
    }

    private static void handleReplayGainTag(String keyUpper, String val, TagInfo info) {
        if (keyUpper == null || val == null || val.isEmpty()) return;
        if ("REPLAYGAIN_TRACK_GAIN".equals(keyUpper) || "R128_TRACK_GAIN".equals(keyUpper)) {
            Float v = parseReplayGainDb(val);
            if (v != null) {
                if ("R128_TRACK_GAIN".equals(keyUpper) && Math.abs(v) > 30f) v = v / 256f;
                info.rgTrackGainDb = v;
            }
        } else if ("REPLAYGAIN_ALBUM_GAIN".equals(keyUpper) || "R128_ALBUM_GAIN".equals(keyUpper)) {
            Float v = parseReplayGainDb(val);
            if (v != null) {
                if ("R128_ALBUM_GAIN".equals(keyUpper) && Math.abs(v) > 30f) v = v / 256f;
                info.rgAlbumGainDb = v;
            }
        } else if ("REPLAYGAIN_TRACK_PEAK".equals(keyUpper)) {
            Float v = parseReplayGainPeak(val);
            if (v != null) info.rgTrackPeak = v;
        } else if ("REPLAYGAIN_ALBUM_PEAK".equals(keyUpper)) {
            Float v = parseReplayGainPeak(val);
            if (v != null) info.rgAlbumPeak = v;
        }
    }

    private static final Pattern SYNCED_TS_RE = Pattern.compile("\\[\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?\\]");

    public static String cleanLyricsText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = raw.replace("\u0000", "").replace("\uFEFF", "");
        s = s.replace("\r\n", "\n").replace("\r", "\n");
        return s.trim();
    }

    private static boolean isLyricsTagKey(String keyUpper) {
        if (keyUpper == null) return false;
        String k = keyUpper.replace("\u0000", "").trim().toUpperCase(Locale.ROOT);
        if (k.isEmpty()) return false;
        if (k.equals("LYRICIST") || k.equals("LYRICISTS") || k.startsWith("LYRICIST")
                || k.equals("LYRICWRITER") || k.equals("LYRIC WRITER") || k.equals("LYRIC_WRITER")) {
            return false;
        }
        return k.equals("LYRICS")
                || k.equals("UNSYNCEDLYRICS")
                || k.equals("UNSYNCED LYRICS")
                || k.equals("UNSYNCED_LYRICS")
                || k.equals("SYNCEDLYRICS")
                || k.equals("SYNCED LYRICS")
                || k.equals("SYNCED_LYRICS")
                || k.equals("LYRIC")
                || k.equals("LRC")
                || k.equals("USLT")
                || k.equals("SYLT")
                || k.startsWith("LYRICS:")
                || k.startsWith("LYRICS-")
                || k.startsWith("UNSYNCEDLYRICS:")
                || k.startsWith("UNSYNCEDLYRICS-")
                || k.startsWith("SYNCEDLYRICS:")
                || k.startsWith("SYNCEDLYRICS-")
                || k.startsWith("LYRIC:");
    }

    public static boolean hasSyncedTimestamps(String text) {
        if (text == null || text.indexOf('[') < 0) return false;
        Matcher m = SYNCED_TS_RE.matcher(text);
        int count = 0;
        while (m.find()) {
            if (++count >= 3) return true;
        }
        return false;
    }

    public static TagInfo read(File file) {
        TagInfo info = new TagInfo();
        if (file == null || !file.exists() || file.length() < 16) return info;
        try (RandomAccessFile raf = new RandomAccessFile(file, "r");
             FileChannel ch = raf.getChannel()) {
            readFromChannel(ch, info);
        } catch (Throwable ignored) {
        }
        info.lyrics = cleanLyricsText(info.lyrics);
        return info;
    }

    public static TagInfo read(Context ctx, Uri uri) {
        TagInfo info = new TagInfo();
        if (ctx == null || uri == null) return info;
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) return info;
            try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
                 FileChannel ch = fis.getChannel()) {
                readFromChannel(ch, info);
            }
        } catch (Throwable ignored) {
        }
        info.lyrics = cleanLyricsText(info.lyrics);
        return info;
    }

    /**
     * Exact bit-for-bit match with PC Python app/media.py:compute_fast_hash(path):
     * SHA-1(ascii(file_size) + first_65536_bytes + (last_65536_bytes if size > 131072))[:16]
     */
    public static String computeFastHash(File file) {
        if (file == null || !file.exists() || file.length() <= 0) return "";
        try (RandomAccessFile raf = new RandomAccessFile(file, "r");
             FileChannel ch = raf.getChannel()) {
            return computeFastHashFromChannel(ch, file.length());
        } catch (Exception e) {
            return "";
        }
    }

    public static String computeFastHash(Context ctx, Uri uri, long knownSize) {
        if (ctx == null || uri == null) return "";
        // Fast seekable path via FileChannel (zero copy, ~1ms even on 150MB FLAC!)
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd != null) {
                long sz = pfd.getStatSize();
                if (sz <= 0) sz = knownSize;
                try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
                     FileChannel ch = fis.getChannel()) {
                    long chSz = ch.size();
                    if (chSz > 0) sz = chSz;
                    if (sz > 0) {
                        return computeFastHashFromChannel(ch, sz);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        // Fallback streaming path if a custom provider returns a non-seekable pipe
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return "";
            byte[] first = new byte[65536];
            int firstLen = 0;
            byte[] ring = new byte[65536];
            int ringPos = 0;
            long total = 0;
            byte[] buf = new byte[32768];
            int n;
            while ((n = is.read(buf)) > 0) {
                if (firstLen < 65536) {
                    int take = Math.min(65536 - firstLen, n);
                    System.arraycopy(buf, 0, first, firstLen, take);
                    firstLen += take;
                }
                for (int i = 0; i < n; i++) {
                    ring[ringPos] = buf[i];
                    ringPos = (ringPos + 1) & 65535;
                }
                total += n;
            }
            if (total <= 0) return "";
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            md.update(Long.toString(total).getBytes(StandardCharsets.US_ASCII));
            md.update(first, 0, firstLen);
            if (total > 131072L) {
                md.update(ring, ringPos, 65536 - ringPos);
                if (ringPos > 0) md.update(ring, 0, ringPos);
            }
            return toHex16(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    private static String computeFastHashFromChannel(FileChannel ch, long size) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        md.update(Long.toString(size).getBytes(StandardCharsets.US_ASCII));
        int firstLen = (int) Math.min(65536L, size);
        byte[] first = readBytesAt(ch, 0L, firstLen);
        md.update(first, 0, first.length);
        if (size > 131072L) {
            byte[] last = readBytesAt(ch, Math.max(0L, size - 65536L), 65536);
            md.update(last, 0, last.length);
        }
        return toHex16(md.digest());
    }

    private static String toHex16(byte[] digest) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[16];
        for (int i = 0; i < 8 && i < digest.length; i++) {
            int v = digest[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    private static void readFromChannel(FileChannel ch, TagInfo info) throws Exception {
        long fileLen = ch.size();
        if (fileLen < 16) return;
        byte[] head = readBytesAt(ch, 0L, 12);
        if (head.length < 4) return;

        long flacOffset = 0;
        // 1) ID3v2 header (MP3, or ID3v2-prepended FLAC/WAV; tolerate up to 2 consecutive ID3v2 tags)
        if (head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
            long curOff = 0L;
            for (int pass = 0; pass < 2 && curOff + 10 <= fileLen; pass++) {
                byte[] probe = (pass == 0) ? head : readBytesAt(ch, curOff, 4);
                if (probe.length < 3 || probe[0] != 'I' || probe[1] != 'D' || probe[2] != '3') break;
                long nextOff = parseId3v2At(ch, curOff, fileLen, info);
                if (nextOff <= curOff) break;
                curOff = nextOff;
            }
            if (curOff > 0 && curOff + 4 <= fileLen) {
                int probeLen = (int) Math.min(64L, fileLen - curOff);
                byte[] probe = readBytesAt(ch, curOff, probeLen);
                for (int i = 0; i + 4 <= probe.length; i++) {
                    if (probe[i] == 'f' && probe[i + 1] == 'L' && probe[i + 2] == 'a' && probe[i + 3] == 'C') {
                        flacOffset = curOff + i;
                        break;
                    }
                    if (probe[i] != 0) break;
                }
            }
        }

        // 2) FLAC stream
        if ((head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') || flacOffset > 0) {
            info.codec = "FLAC";
            parseFlac(ch, fileLen, flacOffset, info);
        }
        // 3) WAV / RIFF container
        else if (head.length >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'A' && head[10] == 'V' && head[11] == 'E') {
            info.codec = "WAV";
            parseWavHeader(ch, fileLen, info);
        }
        // 4) MP4 / M4A container (ftyp box)
        else if (head.length >= 8 && head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p') {
            info.codec = "M4A";
            parseMp4Atoms(ch, 0L, fileLen, 0, info);
        }
        // 5) OGG / Opus container
        else if (head[0] == 'O' && head[1] == 'g' && head[2] == 'g' && head[3] == 'S') {
            info.codec = "OGG";
            parseOgg(ch, fileLen, info);
        } else if (head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
            info.codec = "MP3";
        }
    }

    private static void parseWavHeader(FileChannel ch, long fileLen, TagInfo info) throws Exception {
        long pos = 12L;
        int guard = 0;
        while (pos + 8 <= fileLen && guard++ < 32) {
            byte[] hdr = readBytesAt(ch, pos, 8);
            if (hdr.length < 8) break;
            String chunkId = new String(hdr, 0, 4, StandardCharsets.ISO_8859_1);
            long chunkSize = readLE32(hdr, 4) & 0xFFFFFFFFL;
            pos += 8;
            if ("fmt ".equals(chunkId) && chunkSize >= 16 && pos + 16 <= fileLen) {
                byte[] fmt = readBytesAt(ch, pos, 16);
                if (fmt.length >= 16) {
                    info.channels = (fmt[2] & 0xFF) | ((fmt[3] & 0xFF) << 8);
                    info.sampleRate = readLE32(fmt, 4);
                    int byteRate = readLE32(fmt, 8);
                    info.bitsPerSample = (fmt[14] & 0xFF) | ((fmt[15] & 0xFF) << 8);
                    if (byteRate > 0) {
                        info.bitrateKbps = (byteRate * 8) / 1000;
                    }
                }
                break;
            }
            pos += chunkSize + (chunkSize & 1L);
        }
    }

    private static byte[] readBytesAt(FileChannel ch, long pos, int len) throws Exception {
        if (len <= 0) return new byte[0];
        byte[] buf = new byte[len];
        ByteBuffer bb = ByteBuffer.wrap(buf);
        long cur = pos;
        while (bb.hasRemaining()) {
            int n = ch.read(bb, cur);
            if (n <= 0) break;
            cur += n;
        }
        int got = bb.position();
        if (got == len) return buf;
        byte[] exact = new byte[got];
        System.arraycopy(buf, 0, exact, 0, got);
        return exact;
    }

    private static String pickBetterLyrics(String cur, String cand) {
        String c = cleanLyricsText(cand);
        if (c.isEmpty()) return cur;
        if (cur == null || cur.isEmpty()) return c;
        boolean curSynced = hasSyncedTimestamps(cur);
        boolean candSynced = hasSyncedTimestamps(c);
        if (candSynced && !curSynced) return c;
        if (!candSynced && curSynced) return cur;
        return c.length() > cur.length() ? c : cur;
    }

    // ==================== FLAC ====================

    private static void parseFlac(FileChannel ch, long fileLen, long startOffset, TagInfo info) throws Exception {
        long pos = startOffset + 4; // skip "fLaC"
        int guard = 0;
        while (pos + 4 <= fileLen && guard++ < 64) {
            byte[] bh = readBytesAt(ch, pos, 4);
            if (bh.length < 4) break;
            int b0 = bh[0] & 0xFF;
            boolean isLast = (b0 & 0x80) != 0;
            int blockType = b0 & 0x7F;
            int blockLen = ((bh[1] & 0xFF) << 16) | ((bh[2] & 0xFF) << 8) | (bh[3] & 0xFF);
            pos += 4;
            if (blockLen < 0 || pos + blockLen > fileLen) break;

            if (blockType == 0 && blockLen >= 34) {
                // FLAC STREAMINFO: exact sample rate, channels, bit depth, total samples -> real bitrate!
                byte[] si = readBytesAt(ch, pos, 34);
                if (si.length >= 18) {
                    int sr = ((si[10] & 0xFF) << 12) | ((si[11] & 0xFF) << 4) | ((si[12] & 0xF0) >>> 4);
                    int chCnt = ((si[12] & 0x0E) >>> 1) + 1;
                    int bps = (((si[12] & 0x01) << 4) | ((si[13] & 0xF0) >>> 4)) + 1;
                    long totalSamples = (((long) (si[13] & 0x0F)) << 32)
                            | (((long) (si[14] & 0xFF)) << 24)
                            | (((long) (si[15] & 0xFF)) << 16)
                            | (((long) (si[16] & 0xFF)) << 8)
                            | ((long) (si[17] & 0xFF));
                    if (sr > 0) info.sampleRate = sr;
                    if (chCnt > 0) info.channels = chCnt;
                    if (bps > 0) info.bitsPerSample = bps;
                    if (sr > 0 && totalSamples > 0) {
                        info.durationSec = (double) totalSamples / (double) sr;
                        if (info.durationSec > 0.5 && fileLen > 0) {
                            info.bitrateKbps = (int) Math.round((fileLen * 8.0) / (info.durationSec * 1000.0));
                        }
                    }
                }
            } else if (blockType == 4 && blockLen > 8 && blockLen <= 4 * 1024 * 1024) {
                byte[] buf = readBytesAt(ch, pos, blockLen);
                parseVorbisComments(buf, 0, buf.length, info);
            }
            pos += blockLen;
            if (isLast) break;
        }
    }

    private static void parseVorbisComments(byte[] data, int offset, int length, TagInfo info) {
        int end = offset + length;
        if (offset + 8 > end) return;
        int vendorLen = readLE32(data, offset);
        int p = offset + 4;
        if (vendorLen < 0 || p + vendorLen + 4 > end) return;
        p += vendorLen;
        int count = readLE32(data, p);
        p += 4;
        if (count < 0 || count > 2000) return;

        for (int i = 0; i < count && p + 4 <= end; i++) {
            int clen = readLE32(data, p);
            p += 4;
            if (clen < 0 || p + clen > end) break;
            String entry = new String(data, p, clen, StandardCharsets.UTF_8);
            p += clen;
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String key = entry.substring(0, eq).replace("\u0000", "").trim().toUpperCase(Locale.ROOT);
            String val = entry.substring(eq + 1).replace("\u0000", "").replace("\uFEFF", "").trim();
            if (val.isEmpty()) continue;

            if (isLyricsTagKey(key)) {
                info.lyrics = pickBetterLyrics(info.lyrics, val);
            } else if (key.startsWith("REPLAYGAIN_") || key.startsWith("R128_")) {
                handleReplayGainTag(key, val, info);
            } else if (key.equals("TITLE") && info.title.isEmpty()) {
                info.title = val;
            } else if (key.equals("ARTIST") && info.artist.isEmpty()) {
                info.artist = val;
            } else if (key.equals("ALBUM") && info.album.isEmpty()) {
                info.album = val;
            } else if ((key.equals("ALBUMARTIST") || key.equals("ALBUM ARTIST") || key.equals("ALBUM_ARTIST")) && info.albumArtist.isEmpty()) {
                info.albumArtist = val;
            } else if (key.equals("COMPILATION")) {
                if ("1".equals(val) || "true".equalsIgnoreCase(val) || "yes".equalsIgnoreCase(val)) {
                    info.isCompilation = true;
                }
            } else if ((key.equals("DISCNUMBER") || key.equals("DISC") || key.equals("TPOS")) && info.discNumber <= 0) {
                info.discNumber = parseLeadingPositiveInt(val);
            } else if ((key.equals("TRACKNUMBER") || key.equals("TRACK") || key.equals("TRCK")) && info.trackNumber <= 0) {
                info.trackNumber = parseLeadingPositiveInt(val);
            } else if ((key.equals("YEAR") || key.equals("DATE") || key.equals("ORIGINALDATE")) && info.year <= 0) {
                info.year = parseYearInt(val);
            } else if (key.equals("GENRE") && info.genre.isEmpty()) {
                info.genre = val;
            }
        }
    }

    // ==================== ID3v2 (MP3) ====================

    private static boolean isWantedId3Frame(String frameId) {
        return "USLT".equals(frameId) || "ULT".equals(frameId) || "TXXX".equals(frameId) || "SYLT".equals(frameId)
                || "TIT2".equals(frameId) || "TPE1".equals(frameId) || "TALB".equals(frameId) || "TPE2".equals(frameId)
                || "TPOS".equals(frameId) || "TRCK".equals(frameId) || "TDRC".equals(frameId) || "TYER".equals(frameId)
                || "TCON".equals(frameId) || "TCMP".equals(frameId);
    }

    private static boolean looksLikeId3v24FrameId(byte[] buf, int off) {
        if (buf == null || off < 0 || off + 4 > buf.length) return false;
        for (int i = 0; i < 4; i++) {
            int c = buf[off + i] & 0xFF;
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
            if (!ok) return false;
        }
        return true;
    }

    private static boolean looksLikeId3v24FrameHeaderOrPadding(byte[] buf, int off) {
        if (off >= buf.length) return true;
        if (looksLikeId3v24FrameId(buf, off)) return true;
        if (buf[off] == 0) {
            for (int i = off; i < buf.length; i++) {
                if (buf[i] != 0) return false;
            }
            return true;
        }
        return false;
    }

    private static int resolveId3v4FrameSizeInMem(byte[] raw, int pos) {
        boolean anyHighBit = ((raw[pos + 4] | raw[pos + 5] | raw[pos + 6] | raw[pos + 7]) & 0x80) != 0;
        int be32 = readBE32(raw, pos + 4);
        if (anyHighBit) return be32;
        int synch = readSynchsafe(raw, pos + 4);
        if (synch == be32) return synch;
        int payloadStart = pos + 10;
        boolean synchValid = synch > 0 && payloadStart + synch <= raw.length
                && looksLikeId3v24FrameHeaderOrPadding(raw, payloadStart + synch);
        if (synchValid) return synch;
        boolean beValid = be32 > 0 && payloadStart + be32 <= raw.length
                && looksLikeId3v24FrameHeaderOrPadding(raw, payloadStart + be32);
        if (beValid) return be32;
        return synch;
    }

    private static int resolveId3v4FrameSizeStream(FileChannel ch, byte[] fh, long payloadStart, long tagEnd) throws Exception {
        boolean anyHighBit = ((fh[4] | fh[5] | fh[6] | fh[7]) & 0x80) != 0;
        int be32 = readBE32(fh, 4);
        if (anyHighBit) return be32;
        int synch = readSynchsafe(fh, 4);
        if (synch == be32) return synch;
        boolean synchNextId = false;
        boolean synchPadding = false;
        if (synch > 0 && payloadStart + synch <= tagEnd) {
            if (payloadStart + synch == tagEnd) {
                synchNextId = true;
            } else {
                byte[] next = readBytesAt(ch, payloadStart + synch, (int) Math.min(16L, tagEnd - (payloadStart + synch)));
                synchNextId = looksLikeId3v24FrameId(next, 0);
                if (!synchNextId && next.length > 0 && next[0] == 0) {
                    synchPadding = true;
                    for (byte b : next) { if (b != 0) { synchPadding = false; break; } }
                }
            }
        }
        if (synchNextId) return synch;
        if (be32 > 0 && payloadStart + be32 <= tagEnd) {
            if (payloadStart + be32 == tagEnd) return be32;
            byte[] next = readBytesAt(ch, payloadStart + be32, (int) Math.min(16L, tagEnd - (payloadStart + be32)));
            if (looksLikeId3v24FrameId(next, 0)) return be32;
            if (!synchPadding && next.length > 0 && next[0] == 0) {
                boolean bePad = true;
                for (byte b : next) { if (b != 0) { bePad = false; break; } }
                if (bePad) return be32;
            }
        }
        return synch;
    }

    private static byte[] prepareId3FramePayload(int major, int frameFlags, boolean globalUnsync, byte[] data) {
        if (data == null || data.length == 0) return null;
        int off = 0;
        int len = data.length;
        boolean compressed = false;
        boolean encrypted = false;
        boolean frameUnsync = false;

        if (major == 3) {
            compressed = (frameFlags & 0x0080) != 0;
            encrypted = (frameFlags & 0x0040) != 0;
            boolean hasGroup = (frameFlags & 0x0020) != 0;
            if (encrypted) return null;
            if (compressed) {
                if (len <= 4) return null;
                off += 4;
                len -= 4;
            }
            if (hasGroup) {
                if (len <= 1) return null;
                off += 1;
                len -= 1;
            }
        } else if (major == 4) {
            boolean hasGroup = (frameFlags & 0x0040) != 0;
            compressed = (frameFlags & 0x0008) != 0;
            encrypted = (frameFlags & 0x0004) != 0;
            frameUnsync = (frameFlags & 0x0002) != 0;
            boolean hasDataLen = (frameFlags & 0x0001) != 0;
            if (encrypted) return null;
            if (hasGroup) {
                if (len <= 1) return null;
                off += 1;
                len -= 1;
            }
            if (hasDataLen) {
                if (len <= 4) return null;
                off += 4;
                len -= 4;
            }
        }

        byte[] out;
        if (off == 0 && len == data.length) {
            out = data;
        } else {
            out = new byte[len];
            System.arraycopy(data, off, out, 0, len);
        }

        if (major == 4 && (frameUnsync || globalUnsync)) {
            out = deunsync(out);
        }
        if (compressed) {
            out = inflateZlib(out);
        }
        return out;
    }

    private static byte[] inflateZlib(byte[] compressed) {
        if (compressed == null || compressed.length == 0) return null;
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.min(compressed.length * 2, 65536));
            byte[] buf = new byte[4096];
            int total = 0;
            while (!inflater.finished() && total < 2 * 1024 * 1024) {
                int n = inflater.inflate(buf);
                if (n <= 0) break;
                bos.write(buf, 0, n);
                total += n;
            }
            return bos.size() > 0 ? bos.toByteArray() : null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            inflater.end();
        }
    }

    private static long parseId3v2At(FileChannel ch, long startOffset, long fileLen, TagInfo info) throws Exception {
        byte[] hdr = readBytesAt(ch, startOffset, 10);
        if (hdr.length != 10) return startOffset;
        int major = hdr[3] & 0xFF;
        int flags = hdr[5] & 0xFF;
        boolean globalUnsync = (flags & 0x80) != 0;
        boolean hasExt = (flags & 0x40) != 0;
        boolean hasFooter = (major == 4) && ((flags & 0x10) != 0);
        int tagSize = readSynchsafe(hdr, 6);
        long tagBodyEnd = Math.min(fileLen, startOffset + 10L + tagSize);
        long tagEnd = Math.min(fileLen, tagBodyEnd + (hasFooter ? 10L : 0L));
        if (tagSize <= 0 || major < 2 || major > 4) return tagEnd;

        // Stream large tags (> 128 KB) directly so huge embedded APIC covers are skipped in O(1) I/O!
        if ((!globalUnsync || major == 4) && tagSize > 128 * 1024) {
            parseId3v2StreamingAt(ch, startOffset, major, globalUnsync, hasExt, tagBodyEnd, info);
            return tagEnd;
        }
        if (tagSize > 16 * 1024 * 1024) {
            parseId3v2StreamingAt(ch, startOffset, major, globalUnsync, hasExt, tagBodyEnd, info);
            return tagEnd;
        }

        byte[] raw = readBytesAt(ch, startOffset + 10L, tagSize);
        if (globalUnsync && major == 3) {
            raw = deunsync(raw);
        }

        int pos = 0;
        if (hasExt && raw.length >= 6) {
            int extSize = (major == 4) ? readSynchsafe(raw, 0) : readBE32(raw, 0);
            if (major == 3) extSize += 4;
            if (extSize > 0 && extSize < raw.length) pos = extSize;
        }

        int headerSize = (major == 2) ? 6 : 10;
        while (pos + headerSize <= raw.length) {
            if (raw[pos] == 0) break;
            String frameId;
            int frameSize;
            int frameFlags = 0;
            if (major == 2) {
                frameId = new String(raw, pos, 3, StandardCharsets.ISO_8859_1);
                frameSize = ((raw[pos + 3] & 0xFF) << 16) | ((raw[pos + 4] & 0xFF) << 8) | (raw[pos + 5] & 0xFF);
            } else {
                frameId = new String(raw, pos, 4, StandardCharsets.ISO_8859_1);
                frameSize = (major == 4) ? resolveId3v4FrameSizeInMem(raw, pos) : readBE32(raw, pos + 4);
                frameFlags = ((raw[pos + 8] & 0xFF) << 8) | (raw[pos + 9] & 0xFF);
            }
            pos += headerSize;
            if (frameSize <= 0 || pos + frameSize > raw.length) break;

            if (isWantedId3Frame(frameId)) {
                byte[] frameBytes = new byte[frameSize];
                System.arraycopy(raw, pos, frameBytes, 0, frameSize);
                byte[] prepared = prepareId3FramePayload(major, frameFlags, globalUnsync, frameBytes);
                if (prepared != null) {
                    handleId3Frame(frameId, prepared, info);
                }
            }
            pos += frameSize;
        }
        return tagEnd;
    }

    private static void parseId3v2StreamingAt(
            FileChannel ch, long startOffset, int major, boolean globalUnsync, boolean hasExt, long tagEnd, TagInfo info
    ) throws Exception {
        long pos = startOffset + 10L;
        if (hasExt && pos + 4 <= tagEnd) {
            byte[] eb = readBytesAt(ch, pos, 4);
            if (eb.length == 4) {
                int extSize = (major == 4) ? readSynchsafe(eb, 0) : (readBE32(eb, 0) + 4);
                if (extSize > 0 && pos + extSize <= tagEnd) pos += extSize;
            }
        }
        int headerSize = (major == 2) ? 6 : 10;
        int guard = 0;
        while (pos + headerSize <= tagEnd && guard++ < 512) {
            byte[] fh = readBytesAt(ch, pos, headerSize);
            if (fh.length < headerSize || fh[0] == 0) break;
            String frameId;
            int frameSize;
            int frameFlags = 0;
            if (major == 2) {
                frameId = new String(fh, 0, 3, StandardCharsets.ISO_8859_1);
                frameSize = ((fh[3] & 0xFF) << 16) | ((fh[4] & 0xFF) << 8) | (fh[5] & 0xFF);
            } else {
                frameId = new String(fh, 0, 4, StandardCharsets.ISO_8859_1);
                frameSize = (major == 4)
                        ? resolveId3v4FrameSizeStream(ch, fh, pos + headerSize, tagEnd)
                        : readBE32(fh, 4);
                frameFlags = ((fh[8] & 0xFF) << 8) | (fh[9] & 0xFF);
            }
            pos += headerSize;
            if (frameSize <= 0 || pos + frameSize > tagEnd) break;
            if (isWantedId3Frame(frameId) && frameSize <= 2 * 1024 * 1024) {
                byte[] fb = readBytesAt(ch, pos, frameSize);
                byte[] prepared = prepareId3FramePayload(major, frameFlags, globalUnsync, fb);
                if (prepared != null) {
                    handleId3Frame(frameId, prepared, info);
                }
            }
            pos += frameSize;
        }
    }

    private static int skipId3Description(byte[] fb, int descStart, int enc) {
        if (descStart >= fb.length) return fb.length;
        // Tolerate buggy taggers writing a single 0x00 byte before UTF-16 BOM on empty USLT/SYLT descriptions
        if (enc == 1 && fb[descStart] == 0 && descStart + 2 < fb.length) {
            int b1 = fb[descStart + 1] & 0xFF;
            int b2 = fb[descStart + 2] & 0xFF;
            if ((b1 == 0xFF && b2 == 0xFE) || (b1 == 0xFE && b2 == 0xFF)) {
                return descStart + 1;
            }
        }
        int descEnd = findTerminator(fb, descStart, fb.length, enc);
        if (descEnd >= fb.length) {
            return -1; // No terminator found
        }
        return descEnd + ((enc == 1 || enc == 2) ? 2 : 1);
    }

    private static void handleId3Frame(String frameId, byte[] fb, TagInfo info) {
        if (fb == null || fb.length < 2) return;
        int enc = fb[0] & 0xFF;
        if ("USLT".equals(frameId) || "ULT".equals(frameId)) {
            if (fb.length < 5) return;
            // Frame layout: [1B encoding][3B language][desc + terminator][lyrics body]
            int textStart = skipId3Description(fb, 4, enc);
            if (textStart >= 0 && textStart < fb.length) {
                String txt = decodeId3String(fb, textStart, fb.length - textStart, enc);
                info.lyrics = pickBetterLyrics(info.lyrics, txt);
            } else if (textStart < 0 && fb.length > 4) {
                // Fallback for malformed USLT missing descriptor null terminator
                String fallback = decodeId3String(fb, 4, fb.length - 4, enc);
                if (fallback.indexOf('\n') >= 0 || fallback.indexOf('\r') >= 0 || hasSyncedTimestamps(fallback)) {
                    info.lyrics = pickBetterLyrics(info.lyrics, fallback);
                }
            }
        } else if ("TXXX".equals(frameId)) {
            int descEnd = findTerminator(fb, 1, fb.length, enc);
            String desc = decodeId3String(fb, 1, Math.max(0, descEnd - 1), enc)
                    .replace("\u0000", "").replace("\uFEFF", "").trim().toUpperCase(Locale.ROOT);
            int valStart = descEnd + ((enc == 1 || enc == 2) ? 2 : 1);
            if (valStart < fb.length) {
                if (isLyricsTagKey(desc)) {
                    String val = decodeId3String(fb, valStart, fb.length - valStart, enc);
                    info.lyrics = pickBetterLyrics(info.lyrics, val);
                } else if (desc.startsWith("REPLAYGAIN_") || desc.startsWith("R128_")) {
                    String val = decodeId3String(fb, valStart, fb.length - valStart, enc);
                    handleReplayGainTag(desc, val, info);
                }
            }
        } else if ("SYLT".equals(frameId)) {
            if (fb.length < 7) return;
            // Frame layout: [1B encoding][3B language][1B tsFormat][1B contentType][desc + term][entries...]
            int tsFormat = fb[4] & 0xFF;
            int p = skipId3Description(fb, 6, enc);
            if (tsFormat != 2 || p < 0 || p >= fb.length) return;
            StringBuilder sb = new StringBuilder();
            int termLen = (enc == 1 || enc == 2) ? 2 : 1;
            while (p < fb.length) {
                int te = findTerminator(fb, p, fb.length, enc);
                if (te + termLen + 4 > fb.length) break;
                String chunk = decodeId3String(fb, p, te - p, enc)
                        .replace("\u0000", "").replace("\uFEFF", "")
                        .replace("\r", "").replace("\n", " ").trim();
                long ms = readBE32Unsigned(fb, te + termLen);
                if (!chunk.isEmpty()) {
                    long cs = (ms / 10) % 100;
                    long totalSec = ms / 1000;
                    sb.append(String.format(Locale.US, "[%02d:%02d.%02d]%s\n", totalSec / 60, totalSec % 60, cs, chunk));
                }
                p = te + termLen + 4;
            }
            if (sb.length() > 0) {
                info.lyrics = pickBetterLyrics(info.lyrics, sb.toString());
            }
        } else if ("TIT2".equals(frameId) && info.title.isEmpty()) {
            info.title = decodeId3String(fb, 1, fb.length - 1, enc).replace("\u0000", "").replace("\uFEFF", "").trim();
        } else if ("TPE1".equals(frameId) && info.artist.isEmpty()) {
            info.artist = decodeId3String(fb, 1, fb.length - 1, enc).replace("\u0000", "").replace("\uFEFF", "").trim();
        } else if ("TALB".equals(frameId) && info.album.isEmpty()) {
            info.album = decodeId3String(fb, 1, fb.length - 1, enc).replace("\u0000", "").replace("\uFEFF", "").trim();
        } else if ("TPE2".equals(frameId) && info.albumArtist.isEmpty()) {
            info.albumArtist = decodeId3String(fb, 1, fb.length - 1, enc).replace("\u0000", "").replace("\uFEFF", "").trim();
        } else if ("TCMP".equals(frameId)) {
            String v = decodeId3String(fb, 1, fb.length - 1, enc).replace("\u0000", "").trim();
            if ("1".equals(v)) info.isCompilation = true;
        } else if ("TPOS".equals(frameId) && info.discNumber <= 0) {
            info.discNumber = parseLeadingPositiveInt(decodeId3String(fb, 1, fb.length - 1, enc));
        } else if ("TRCK".equals(frameId) && info.trackNumber <= 0) {
            info.trackNumber = parseLeadingPositiveInt(decodeId3String(fb, 1, fb.length - 1, enc));
        } else if (("TDRC".equals(frameId) || "TYER".equals(frameId)) && info.year <= 0) {
            info.year = parseYearInt(decodeId3String(fb, 1, fb.length - 1, enc));
        } else if ("TCON".equals(frameId) && info.genre.isEmpty()) {
            info.genre = decodeId3String(fb, 1, fb.length - 1, enc).replace("\u0000", "").replace("\uFEFF", "").replaceAll("^\\(\\d+\\)", "").trim();
        }
    }

    private static int findTerminator(byte[] b, int start, int end, int enc) {
        if (enc == 1 || enc == 2) {
            for (int i = start; i + 1 < end; i += 2) {
                if (b[i] == 0 && b[i + 1] == 0) return i;
            }
            return end;
        }
        for (int i = start; i < end; i++) {
            if (b[i] == 0) return i;
        }
        return end;
    }

    private static String decodeId3String(byte[] b, int off, int len, int enc) {
        if (len <= 0) return "";
        try {
            if (enc == 3) {
                return new String(b, off, len, StandardCharsets.UTF_8);
            } else if (enc == 2) {
                int evenLen = len & ~1;
                if (evenLen <= 0) return "";
                return new String(b, off, evenLen, StandardCharsets.UTF_16BE);
            } else if (enc == 1) {
                if (len >= 2) {
                    int b0 = b[off] & 0xFF, b1 = b[off + 1] & 0xFF;
                    if (b0 == 0xFE && b1 == 0xFF) {
                        int evenLen = (len - 2) & ~1;
                        return evenLen > 0 ? new String(b, off + 2, evenLen, StandardCharsets.UTF_16BE) : "";
                    }
                    if (b0 == 0xFF && b1 == 0xFE) {
                        int evenLen = (len - 2) & ~1;
                        return evenLen > 0 ? new String(b, off + 2, evenLen, StandardCharsets.UTF_16LE) : "";
                    }
                }
                // Missing BOM on enc==1: infer UTF-16BE vs UTF-16LE from zero-byte alignment on ASCII chars
                int evenLen = len & ~1;
                if (evenLen <= 0) return "";
                int evenZeros = 0, oddZeros = 0;
                int probeEnd = off + Math.min(evenLen, 128);
                for (int i = off; i + 1 < probeEnd; i += 2) {
                    if (b[i] == 0 && b[i + 1] != 0) evenZeros++;
                    else if (b[i] != 0 && b[i + 1] == 0) oddZeros++;
                }
                Charset cs = (evenZeros > oddZeros) ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_16LE;
                return new String(b, off, evenLen, cs);
            } else {
                boolean hasHigh = false;
                for (int i = off; i < off + len; i++) {
                    if ((b[i] & 0x80) != 0) { hasHigh = true; break; }
                }
                if (!hasHigh) return new String(b, off, len, StandardCharsets.ISO_8859_1);
                try {
                    return StandardCharsets.UTF_8.newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(b, off, len))
                            .toString();
                } catch (CharacterCodingException e) {
                    try {
                        return new String(b, off, len, Charset.forName("GB18030"));
                    } catch (Exception ignored) {
                        return new String(b, off, len, StandardCharsets.ISO_8859_1);
                    }
                }
            }
        } catch (Exception e) {
            return new String(b, off, len, StandardCharsets.UTF_8);
        }
    }

    private static byte[] deunsync(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        for (int i = 0; i < data.length; i++) {
            out.write(data[i]);
            if ((data[i] & 0xFF) == 0xFF && i + 1 < data.length && data[i + 1] == 0x00) {
                i++;
            }
        }
        return out.toByteArray();
    }

    // ==================== MP4 / M4A ====================

    private static void parseMp4Atoms(FileChannel ch, long start, long end, int depth, TagInfo info) throws Exception {
        if (depth > 8) return;
        long pos = start;
        int guard = 0;
        while (pos + 8 <= end && guard++ < 512) {
            byte[] hdr = readBytesAt(ch, pos, 8);
            if (hdr.length != 8) break;
            long size = readBE32Unsigned(hdr, 0);
            int hlen = 8;
            if (size == 1 && pos + 16 <= end) {
                byte[] ext = readBytesAt(ch, pos + 8, 8);
                size = ByteBuffer.wrap(ext).getLong();
                hlen = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < hlen || pos + size > end) break;

            boolean isLyr = (hdr[4] == (byte) 0xA9 && hdr[5] == 'l' && hdr[6] == 'y' && hdr[7] == 'r');
            boolean isNam = (hdr[4] == (byte) 0xA9 && hdr[5] == 'n' && hdr[6] == 'a' && hdr[7] == 'm');
            boolean isArt = (hdr[4] == (byte) 0xA9 && hdr[5] == 'A' && hdr[6] == 'R' && hdr[7] == 'T');
            boolean isAlb = (hdr[4] == (byte) 0xA9 && hdr[5] == 'a' && hdr[6] == 'l' && hdr[7] == 'b');
            boolean isDay = (hdr[4] == (byte) 0xA9 && hdr[5] == 'd' && hdr[6] == 'a' && hdr[7] == 'y');
            boolean isGen = (hdr[4] == (byte) 0xA9 && hdr[5] == 'g' && hdr[6] == 'e' && hdr[7] == 'n');
            String type = new String(hdr, 4, 4, StandardCharsets.ISO_8859_1);
            long payloadStart = pos + hlen;
            long payloadEnd = pos + size;

            if (isLyr) {
                String lyr = readMp4DataBox(ch, payloadStart, payloadEnd);
                info.lyrics = pickBetterLyrics(info.lyrics, lyr);
            } else if (isNam && info.title.isEmpty()) {
                info.title = readMp4DataBox(ch, payloadStart, payloadEnd).trim();
            } else if (isArt && info.artist.isEmpty()) {
                info.artist = readMp4DataBox(ch, payloadStart, payloadEnd).trim();
            } else if (isAlb && info.album.isEmpty()) {
                info.album = readMp4DataBox(ch, payloadStart, payloadEnd).trim();
            } else if ("aART".equals(type) && info.albumArtist.isEmpty()) {
                info.albumArtist = readMp4DataBox(ch, payloadStart, payloadEnd).trim();
            } else if ("cpil".equals(type)) {
                if (readMp4BoolFlag(ch, payloadStart, payloadEnd)) info.isCompilation = true;
            } else if (isDay && info.year <= 0) {
                info.year = parseYearInt(readMp4DataBox(ch, payloadStart, payloadEnd));
            } else if (isGen && info.genre.isEmpty()) {
                info.genre = readMp4DataBox(ch, payloadStart, payloadEnd).trim();
            } else if ("disk".equals(type) && info.discNumber <= 0) {
                info.discNumber = readMp4BinaryPairFirst(ch, payloadStart, payloadEnd);
            } else if ("trkn".equals(type) && info.trackNumber <= 0) {
                info.trackNumber = readMp4BinaryPairFirst(ch, payloadStart, payloadEnd);
            } else if ("----".equals(type)) {
                readMp4FreeformBox(ch, payloadStart, payloadEnd, info);
            } else if ("moov".equals(type) || "udta".equals(type) || "ilst".equals(type)) {
                parseMp4Atoms(ch, payloadStart, payloadEnd, depth + 1, info);
            } else if ("meta".equals(type) && payloadStart + 4 <= payloadEnd) {
                long childStart = payloadStart + 4;
                // Handle non-standard headerless QuickTime "meta" boxes (no 4-byte version/flags)
                if (payloadStart + 8 <= payloadEnd) {
                    byte[] peek = readBytesAt(ch, payloadStart, 8);
                    if (peek.length == 8) {
                        String pType = new String(peek, 4, 4, StandardCharsets.ISO_8859_1);
                        if ("hdlr".equals(pType) || "ilst".equals(pType)) {
                            childStart = payloadStart;
                        }
                    }
                }
                parseMp4Atoms(ch, childStart, payloadEnd, depth + 1, info);
            }
            pos = payloadEnd;
        }
    }

    private static boolean readMp4BoolFlag(FileChannel ch, long start, long end) throws Exception {
        long pos = start;
        while (pos + 8 <= end) {
            byte[] hdr = readBytesAt(ch, pos, 8);
            if (hdr.length != 8) break;
            long sz = readBE32Unsigned(hdr, 0);
            if (sz < 8 || pos + sz > end) break;
            String type = new String(hdr, 4, 4, StandardCharsets.ISO_8859_1);
            if ("data".equals(type) && sz >= 17) {
                byte[] b = readBytesAt(ch, pos + 16, 1);
                return b.length >= 1 && b[0] != 0;
            }
            pos += sz;
        }
        return false;
    }

    private static int readMp4BinaryPairFirst(FileChannel ch, long start, long end) throws Exception {
        long pos = start;
        while (pos + 8 <= end) {
            byte[] hdr = readBytesAt(ch, pos, 8);
            if (hdr.length != 8) break;
            long sz = readBE32Unsigned(hdr, 0);
            if (sz < 8 || pos + sz > end) break;
            String type = new String(hdr, 4, 4, StandardCharsets.ISO_8859_1);
            if ("data".equals(type) && sz >= 20) {
                byte[] b = readBytesAt(ch, pos + 16, 4);
                if (b.length >= 4) {
                    return ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
                }
            }
            pos += sz;
        }
        return 0;
    }

    private static String decodeMp4DataPayload(FileChannel ch, long dataBoxPos, long dataBoxSize) throws Exception {
        if (dataBoxSize <= 16 || dataBoxSize > 2 * 1024 * 1024) return "";
        byte[] meta = readBytesAt(ch, dataBoxPos + 8, 8);
        int typeInd = (meta.length >= 4) ? (readBE32(meta, 0) & 0x00FFFFFF) : 1;
        byte[] buf = readBytesAt(ch, dataBoxPos + 16, (int) (dataBoxSize - 16));
        Charset cs = (typeInd == 2) ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_8;
        return new String(buf, cs).replace("\u0000", "").replace("\uFEFF", "");
    }

    private static String readMp4DataBox(FileChannel ch, long start, long end) throws Exception {
        long pos = start;
        while (pos + 8 <= end) {
            byte[] hdr = readBytesAt(ch, pos, 8);
            if (hdr.length != 8) break;
            long sz = readBE32Unsigned(hdr, 0);
            if (sz < 8 || pos + sz > end) break;
            String type = new String(hdr, 4, 4, StandardCharsets.ISO_8859_1);
            if ("data".equals(type) && sz > 16 && sz <= 2 * 1024 * 1024) {
                return decodeMp4DataPayload(ch, pos, sz);
            }
            pos += sz;
        }
        return "";
    }

    private static void readMp4FreeformBox(FileChannel ch, long start, long end, TagInfo info) throws Exception {
        long pos = start;
        String name = "";
        String val = "";
        while (pos + 8 <= end) {
            byte[] hdr = readBytesAt(ch, pos, 8);
            if (hdr.length != 8) break;
            long sz = readBE32Unsigned(hdr, 0);
            if (sz < 8 || pos + sz > end) break;
            String type = new String(hdr, 4, 4, StandardCharsets.ISO_8859_1);
            if ("name".equals(type) && sz > 12 && sz < 4096) {
                byte[] b = readBytesAt(ch, pos + 12, (int) (sz - 12));
                name = new String(b, StandardCharsets.UTF_8).replace("\u0000", "").trim().toUpperCase(Locale.ROOT);
            } else if ("data".equals(type) && sz > 16 && sz <= 2 * 1024 * 1024) {
                val = decodeMp4DataPayload(ch, pos, sz);
            }
            pos += sz;
        }
        if (isLyricsTagKey(name)) {
            info.lyrics = pickBetterLyrics(info.lyrics, val);
        } else if (name.startsWith("REPLAYGAIN_") || name.startsWith("R128_")) {
            handleReplayGainTag(name, val, info);
        }
    }

    // ==================== OGG / Opus ====================

    private static void parseOgg(FileChannel ch, long fileLen, TagInfo info) throws Exception {
        // Properly reassemble Ogg packets across OggS pages so large Vorbis/Opus comment headers
        // (e.g. with embedded cover art or long lyrics spanning multiple 4KB-65KB Ogg pages) parse intact.
        if (parseOggPagedPackets(ch, fileLen, info)) {
            return;
        }
        // Fallback raw scan if page headers are non-standard
        int cap = (int) Math.min(fileLen, 512 * 1024);
        byte[] buf = readBytesAt(ch, 0L, cap);
        byte[] vorbisSig = new byte[]{0x03, 'v', 'o', 'r', 'b', 'i', 's'};
        byte[] opusSig = new byte[]{'O', 'p', 'u', 's', 'T', 'a', 'g', 's'};
        int idx = indexOf(buf, vorbisSig);
        if (idx >= 0) {
            parseVorbisComments(buf, idx + vorbisSig.length, buf.length - (idx + vorbisSig.length), info);
            return;
        }
        idx = indexOf(buf, opusSig);
        if (idx >= 0) {
            info.codec = "OPUS";
            info.sampleRate = 48000;
            parseVorbisComments(buf, idx + opusSig.length, buf.length - (idx + opusSig.length), info);
        }
    }

    private static boolean parseOggPagedPackets(FileChannel ch, long fileLen, TagInfo info) throws Exception {
        long pos = 0L;
        int pagesRead = 0;
        int packetsFinished = 0;
        final int maxPacketBytes = 4 * 1024 * 1024;
        ByteArrayOutputStream packetBuf = new ByteArrayOutputStream(4096);
        boolean foundComment = false;

        while (pos + 27 <= fileLen && pagesRead < 128 && packetsFinished < 4) {
            byte[] hdr = readBytesAt(ch, pos, 27);
            if (hdr.length < 27 || hdr[0] != 'O' || hdr[1] != 'g' || hdr[2] != 'g' || hdr[3] != 'S') {
                break;
            }
            int segCount = hdr[26] & 0xFF;
            if (pos + 27 + segCount > fileLen) break;
            byte[] lacing = readBytesAt(ch, pos + 27, segCount);
            if (lacing.length < segCount) break;
            long dataPos = pos + 27 + segCount;
            int pageBodyLen = 0;
            for (int i = 0; i < segCount; i++) pageBodyLen += (lacing[i] & 0xFF);
            if (dataPos + pageBodyLen > fileLen) break;

            byte[] body = readBytesAt(ch, dataPos, pageBodyLen);
            int bodyOff = 0;
            for (int i = 0; i < segCount; i++) {
                int segLen = lacing[i] & 0xFF;
                if (segLen > 0 && bodyOff + segLen <= body.length && packetBuf.size() + segLen <= maxPacketBytes) {
                    packetBuf.write(body, bodyOff, segLen);
                }
                bodyOff += segLen;
                if (segLen < 255) {
                    byte[] pkt = packetBuf.toByteArray();
                    packetBuf.reset();
                    packetsFinished++;
                    if (handleOggHeaderPacket(pkt, info)) {
                        foundComment = true;
                        break;
                    }
                }
            }
            if (foundComment) break;
            pos = dataPos + pageBodyLen;
            pagesRead++;
        }
        return foundComment;
    }

    private static boolean handleOggHeaderPacket(byte[] pkt, TagInfo info) {
        if (pkt == null || pkt.length < 8) return false;
        // 1) Vorbis identification packet (\x01vorbis) -> extract channels & sample rate
        if (pkt.length >= 16 && pkt[0] == 0x01 && pkt[1] == 'v' && pkt[2] == 'o'
                && pkt[3] == 'r' && pkt[4] == 'b' && pkt[5] == 'i' && pkt[6] == 's') {
            info.channels = pkt[11] & 0xFF;
            info.sampleRate = readLE32(pkt, 12);
            return false;
        }
        // 2) Vorbis comment packet (\x03vorbis)
        if (pkt[0] == 0x03 && pkt[1] == 'v' && pkt[2] == 'o'
                && pkt[3] == 'r' && pkt[4] == 'b' && pkt[5] == 'i' && pkt[6] == 's') {
            parseVorbisComments(pkt, 7, pkt.length - 7, info);
            return true;
        }
        // 3) Opus identification packet (OpusHead)
        if (pkt.length >= 10 && pkt[0] == 'O' && pkt[1] == 'p' && pkt[2] == 'u' && pkt[3] == 's'
                && pkt[4] == 'H' && pkt[5] == 'e' && pkt[6] == 'a' && pkt[7] == 'd') {
            info.codec = "OPUS";
            info.channels = pkt[9] & 0xFF;
            info.sampleRate = 48000;
            return false;
        }
        // 4) Opus comment packet (OpusTags)
        if (pkt[0] == 'O' && pkt[1] == 'p' && pkt[2] == 'u' && pkt[3] == 's'
                && pkt[4] == 'T' && pkt[5] == 'a' && pkt[6] == 'g' && pkt[7] == 's') {
            info.codec = "OPUS";
            if (info.sampleRate <= 0) info.sampleRate = 48000;
            parseVorbisComments(pkt, 8, pkt.length - 8, info);
            return true;
        }
        // 5) Ogg FLAC comment metadata packet (blockType == 4)
        if (pkt.length > 12 && (pkt[0] & 0x7F) == 4) {
            int bLen = ((pkt[1] & 0xFF) << 16) | ((pkt[2] & 0xFF) << 8) | (pkt[3] & 0xFF);
            if (bLen > 8 && 4 + bLen <= pkt.length) {
                parseVorbisComments(pkt, 4, bLen, info);
                return true;
            }
        }
        return false;
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    // ==================== Byte helpers ====================

    private static int readLE32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static int readBE32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static long readBE32Unsigned(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 24) | ((long) (b[o + 1] & 0xFF) << 16) | ((long) (b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static int readSynchsafe(byte[] b, int o) {
        return ((b[o] & 0x7F) << 21) | ((b[o + 1] & 0x7F) << 14) | ((b[o + 2] & 0x7F) << 7) | (b[o + 3] & 0x7F);
    }
}
