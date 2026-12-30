package com.cloudtune.musichub;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.widget.NestedScrollView;
import androidx.media3.common.util.UnstableApi;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Phone-side Lyrics Management suite:
 * 1. Same-folder sidecar .lrc auto-discovery (supports both local File paths & Android SAF tree URIs)
 * 2. Editable-keyword online lyrics search (NetEase bilingual + LRCLIB) with 5-10 candidates,
 *    duration comparison vs current track, preview & 1-tap persist
 * 3. Direct on-phone lyrics text editor (supports synced LRC & plain static scrollable lyrics + ad-line stripper)
 * 4. Manual local .lrc file picker integration (UTF-8 / UTF-16 / GB18030 auto-decoding)
 */
@UnstableApi
public class LyricsManagerDialogs {

    public interface LyricsHost {
        void onLyricsApplied(Models.Track track, String newLyrics);
        void onPickLocalLrcFile(Models.Track track);
    }

    private static final ExecutorService LYRIC_EXEC = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int MAX_LRC_BYTES = 512 * 1024;

    private static class LyricCandidate {
        String source;      // "netease" or "lrclib"
        long neteaseId;
        String title;
        String artist;
        String album;
        double durationSec;
        String preloadedLrc; // populated immediately for lrclib
        boolean isSynced;
        boolean mayHaveBilingual;
    }

    // ==================== 1. Same-Folder Sidecar .lrc & Encoding Reader ====================

    /**
     * Checks if a same-name .lrc file exists right next to the audio file in its original folder.
     * Supports both plain filesystem paths and Android SAF document tree URIs without copying anything.
     */
    public static String readSameFolderSidecarLrc(Context ctx, Models.Track t) {
        if (ctx == null || t == null || t.localAudioPath == null || t.localAudioPath.isEmpty()) return "";
        String fileName = t.fileName;
        if (fileName == null || fileName.isEmpty()) {
            String p = t.relativePath != null && !t.relativePath.isEmpty() ? t.relativePath : t.localAudioPath;
            int slash = Math.max(p.lastIndexOf('/'), p.lastIndexOf('\\'));
            fileName = slash >= 0 ? p.substring(slash + 1) : p;
        }
        String stem = stripExtension(fileName);
        if (stem.isEmpty()) return "";
        String targetLrcName = stem + ".lrc";

        try {
            if (!t.localAudioPath.startsWith("content://")) {
                File audioFile = new File(t.localAudioPath);
                File parent = audioFile.getParentFile();
                if (parent == null || !parent.isDirectory()) return "";
                File exact = new File(parent, targetLrcName);
                if (exact.isFile() && exact.length() > 0 && exact.length() <= MAX_LRC_BYTES) {
                    return readTextFromFile(exact);
                }
                File[] sibs = parent.listFiles();
                if (sibs != null) {
                    for (File f : sibs) {
                        if (f != null && f.isFile() && f.getName().equalsIgnoreCase(targetLrcName)) {
                            return readTextFromFile(f);
                        }
                    }
                }
                return "";
            }

            // Android SAF content://.../tree/.../document/...
            Uri audioUri = Uri.parse(t.localAudioPath);
            String uriStr = t.localAudioPath;
            if (!uriStr.contains("/tree/")) return "";

            String treeDocId = DocumentsContract.getTreeDocumentId(audioUri);
            String audioDocId = DocumentsContract.getDocumentId(audioUri);
            if (treeDocId == null || audioDocId == null) return "";

            String parentDocId = deriveParentDocId(audioDocId);
            if (parentDocId == null || parentDocId.isEmpty()) parentDocId = treeDocId;

            Uri treeUri = DocumentsContract.buildTreeDocumentUri(audioUri.getAuthority(), treeDocId);
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
            String[] proj = new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
            };
            Cursor c = ctx.getContentResolver().query(childrenUri, proj, null, null, null);
            if (c != null) {
                try {
                    while (c.moveToNext()) {
                        String name = c.getString(1);
                        String mime = c.getString(2);
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) continue;
                        if (name != null && name.equalsIgnoreCase(targetLrcName)) {
                            String lrcDocId = c.getString(0);
                            Uri lrcUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, lrcDocId);
                            return readTextFromUri(ctx, lrcUri);
                        }
                    }
                } finally {
                    try { c.close(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String deriveParentDocId(String docId) {
        if (docId == null) return null;
        int slash = docId.lastIndexOf('/');
        if (slash > 0) return docId.substring(0, slash);
        int colon = docId.lastIndexOf(':');
        if (colon >= 0) return docId.substring(0, colon + 1);
        return null;
    }

    private static String stripExtension(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return (dot > 0 ? name.substring(0, dot) : name).trim();
    }

    public static String readTextFromFile(File f) {
        if (f == null || !f.isFile() || f.length() <= 0 || f.length() > MAX_LRC_BYTES) return "";
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            return decodeSmartText(readBoundedBytes(fis, MAX_LRC_BYTES));
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (fis != null) try { fis.close(); } catch (Throwable ignored) {}
        }
    }

    public static String readTextFromUri(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return "";
        InputStream is = null;
        try {
            is = ctx.getContentResolver().openInputStream(uri);
            if (is == null) return "";
            return decodeSmartText(readBoundedBytes(is, MAX_LRC_BYTES));
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (is != null) try { is.close(); } catch (Throwable ignored) {}
        }
    }

    private static byte[] readBoundedBytes(InputStream is, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = is.read(buf)) > 0) {
            int take = Math.min(n, maxBytes - total);
            if (take > 0) {
                bos.write(buf, 0, take);
                total += take;
            }
            if (total >= maxBytes) break;
        }
        return bos.toByteArray();
    }

    private static String decodeSmartText(byte[] raw) {
        if (raw == null || raw.length == 0) return "";
        // UTF-8 BOM
        if (raw.length >= 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF) {
            return new String(raw, 3, raw.length - 3, StandardCharsets.UTF_8).trim();
        }
        // UTF-16 LE / BE BOM
        if (raw.length >= 2 && (raw[0] & 0xFF) == 0xFF && (raw[1] & 0xFF) == 0xFE) {
            return new String(raw, 2, raw.length - 2, StandardCharsets.UTF_16LE).trim();
        }
        if (raw.length >= 2 && (raw[0] & 0xFF) == 0xFE && (raw[1] & 0xFF) == 0xFF) {
            return new String(raw, 2, raw.length - 2, StandardCharsets.UTF_16BE).trim();
        }
        // Strict UTF-8 check first; fallback to GB18030 for legacy Chinese .lrc files
        try {
            CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return dec.decode(ByteBuffer.wrap(raw)).toString().trim();
        } catch (CharacterCodingException e) {
            try {
                return new String(raw, Charset.forName("GB18030")).trim();
            } catch (Throwable ignored) {
                return new String(raw, StandardCharsets.UTF_8).trim();
            }
        }
    }

    // ==================== 2. Main Lyrics Management BottomSheet ====================

    public static void showLyricsManagerMenu(
            final Activity act,
            final Models.Track track,
            final LocalStore store,
            final LyricsHost host
    ) {
        if (act == null || track == null || store == null) return;

        LinearLayout sheet = new LinearLayout(act);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(act, 18), dp(act, 12), dp(act, 18), dp(act, 24));
        sheet.setBackground(topRoundedSheetBg(act, 0xFF141824));

        sheet.addView(makeSheetHandle(act));

        TextView headTv = new TextView(act);
        headTv.setText("歌词管理");
        headTv.setTextColor(Color.WHITE);
        headTv.setTextSize(17.5f);
        headTv.setTypeface(Typeface.DEFAULT_BOLD);
        sheet.addView(headTv);

        boolean hasLrc = track.lyricsLrc != null && !track.lyricsLrc.trim().isEmpty();
        boolean isSynced = hasLrc && EmbeddedTagReader.hasSyncedTimestamps(track.lyricsLrc);
        String stateStr = !hasLrc ? "当前暂无歌词" : (isSynced ? "当前已绑定同步滚动歌词" : "当前已绑定纯文本静态歌词");

        TextView subTv = new TextView(act);
        subTv.setText(track.title + " · " + track.artist + "\n" + stateStr);
        subTv.setTextColor(0xFF94A3B8);
        subTv.setTextSize(12f);
        subTv.setLineSpacing(dp(act, 2), 1.08f);
        subTv.setPadding(0, dp(act, 4), 0, dp(act, 14));
        sheet.addView(subTv);

        final Dialog[] dlgRef = new Dialog[1];

        View cardSearch = makeActionCard(
                act,
                "在线搜歌词",
                "修改关键词搜索并预览多条候选歌词",
                0xFF60A5FA,
                0x223B82F6
        );
        cardSearch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                showOnlineLyricsSearchDialog(act, track, store, host);
            }
        });
        sheet.addView(cardSearch, marginLp(act, 10));

        View cardEdit = makeActionCard(
                act,
                "编辑歌词",
                "修改错字、清理广告行或直接粘贴文本",
                0xFFFBBF24,
                0x22F59E0B
        );
        cardEdit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                showLyricsEditorDialog(act, track, store, host);
            }
        });
        sheet.addView(cardEdit, marginLp(act, 10));

        View cardImport = makeActionCard(
                act,
                "导入本地歌词",
                "选择手机里的 .lrc 或 .txt 歌词文件",
                0xFF34D399,
                0x2210B981
        );
        cardImport.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (host != null) host.onPickLocalLrcFile(track);
            }
        });
        sheet.addView(cardImport, marginLp(act, 10));

        View cardRescan = makeActionCard(
                act,
                "重新扫描本地歌词",
                "自动读取同文件夹或歌曲内嵌歌词",
                0xFFA78BFA,
                0x228B5CF6
        );
        cardRescan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                rescanLocalLyrics(act, track, store, host);
            }
        });
        sheet.addView(cardRescan, marginLp(act, 4));

        dlgRef[0] = createBottomSheetDialog(act, sheet);
        dlgRef[0].show();
    }

    private static void rescanLocalLyrics(
            final Activity act,
            final Models.Track track,
            final LocalStore store,
            final LyricsHost host
    ) {
        Toast.makeText(act, "正在扫描同目录 .lrc 与内嵌歌词...", Toast.LENGTH_SHORT).show();
        LYRIC_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                String found = readSameFolderSidecarLrc(act, track);
                String sourceLabel = "同目录同名 .lrc";
                if (found.isEmpty() && track.localAudioPath != null && !track.localAudioPath.isEmpty()) {
                    EmbeddedTagReader.TagInfo ti = track.localAudioPath.startsWith("content://")
                            ? EmbeddedTagReader.read(act, Uri.parse(track.localAudioPath))
                            : EmbeddedTagReader.read(new File(track.localAudioPath));
                    if (ti != null && ti.lyrics != null && !ti.lyrics.trim().isEmpty()) {
                        found = ti.lyrics.trim();
                        sourceLabel = "音频内嵌歌词";
                    }
                }
                final String finalLrc = found;
                final String finalSrc = sourceLabel;
                if (!finalLrc.isEmpty()) {
                    store.saveTrackLyrics(track.id, finalLrc);
                }
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (finalLrc.isEmpty()) {
                            Toast.makeText(act, "同目录未找到同名 .lrc，且文件无内嵌歌词，可尝试在线搜词", Toast.LENGTH_LONG).show();
                        } else {
                            track.lyricsLrc = finalLrc;
                            if (host != null) host.onLyricsApplied(track, finalLrc);
                            Toast.makeText(act, "已应用" + finalSrc, Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        });
    }

    // ==================== 3. Online Editable-Keyword Search Dialog ====================

    public static void showOnlineLyricsSearchDialog(
            final Activity act,
            final Models.Track track,
            final LocalStore store,
            final LyricsHost host
    ) {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 18));
        root.setBackground(topRoundedSheetBg(act, 0xFF141824));

        root.addView(makeSheetHandle(act));

        TextView titleTv = new TextView(act);
        titleTv.setText("在线搜歌词");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(17f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(titleTv);

        final double trackDur = getTrackDurationSec(track);
        TextView metaTv = new TextView(act);
        metaTv.setText("当前曲目：" + track.title + " · 时长 " + (trackDur > 0 ? formatSec(trackDur) : "未知"));
        metaTv.setTextColor(0xFF94A3B8);
        metaTv.setTextSize(12f);
        metaTv.setPadding(0, dp(act, 4), 0, dp(act, 10));
        root.addView(metaTv);

        // Search box + Go button
        LinearLayout searchRow = new LinearLayout(act);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);

        final EditText queryEt = new EditText(act);
        String defaultArtist = ("未知歌手".equals(track.artist) || track.artist == null) ? "" : track.artist;
        queryEt.setText((track.title + " " + defaultArtist).trim());
        queryEt.setHint("输入歌名或歌手关键词");
        queryEt.setHintTextColor(0xFF64748B);
        queryEt.setTextColor(Color.WHITE);
        queryEt.setTextSize(14f);
        queryEt.setSingleLine(true);
        queryEt.setPadding(dp(act, 12), dp(act, 9), dp(act, 12), dp(act, 9));
        queryEt.setBackground(UiKit.roundedBg(0xFF1E2436, dp(act, 12), 0x33FFFFFF, dp(act, 1)));
        searchRow.addView(queryEt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView goBtn = makeChip(act, "搜索", 0xFFEC4141, 0x66FF8080, Color.WHITE);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        goLp.leftMargin = dp(act, 8);
        searchRow.addView(goBtn, goLp);
        root.addView(searchRow);

        // Quick helper chips
        LinearLayout chipsRow = new LinearLayout(act);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = dp(act, 8);
        crLp.bottomMargin = dp(act, 10);

        TextView stripBtn = makeChip(act, "精简版本词", 0xFF1F273B, 0x2AFFFFFF, 0xFFCBD5E1);
        TextView onlyTitleBtn = makeChip(act, "仅搜歌名", 0xFF1F273B, 0x2AFFFFFF, 0xFFCBD5E1);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.rightMargin = dp(act, 8);
        chipsRow.addView(stripBtn, cLp);
        chipsRow.addView(onlyTitleBtn);
        root.addView(chipsRow, crLp);

        // Loading bar + status
        final ProgressBar pb = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        pb.setIndeterminate(true);
        pb.setVisibility(View.GONE);
        root.addView(pb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 4)));

        final TextView statusTv = new TextView(act);
        statusTv.setTextColor(0xFF94A3B8);
        statusTv.setTextSize(12f);
        statusTv.setPadding(dp(act, 2), dp(act, 4), dp(act, 2), dp(act, 8));
        root.addView(statusTv);

        // Results container inside bounded NestedScrollView
        NestedScrollView resScroll = new NestedScrollView(act);
        resScroll.setNestedScrollingEnabled(true);
        resScroll.setVerticalScrollBarEnabled(false);
        final LinearLayout resBox = new LinearLayout(act);
        resBox.setOrientation(LinearLayout.VERTICAL);
        resScroll.addView(resBox);
        int maxListH = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.44f);
        root.addView(resScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH));

        final Dialog dlg = createBottomSheetDialog(act, root);
        dlg.show();

        final Runnable runSearch = new Runnable() {
            @Override
            public void run() {
                final String q = queryEt.getText().toString().trim();
                if (q.isEmpty()) {
                    Toast.makeText(act, "请先输入搜索关键词", Toast.LENGTH_SHORT).show();
                    return;
                }
                pb.setVisibility(View.VISIBLE);
                statusTv.setText("正在检索网易云双语词库与 LRCLIB 全球词库...");
                resBox.removeAllViews();

                LYRIC_EXEC.execute(new Runnable() {
                    @Override
                    public void run() {
                        final List<LyricCandidate> cands = searchOnlineCandidates(q);
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                if (act.isFinishing()) return;
                                pb.setVisibility(View.GONE);
                                resBox.removeAllViews();
                                if (cands.isEmpty()) {
                                    statusTv.setText("未搜到匹配歌词，试试删掉括号/版本词或只搜歌名");
                                    return;
                                }
                                statusTv.setText("找到 " + cands.size() + " 条候选，绿色表示时长最匹配，点击预览");
                                for (final LyricCandidate cand : cands) {
                                    View row = buildCandidateCard(act, cand, trackDur);
                                    row.setOnClickListener(new View.OnClickListener() {
                                        @Override
                                        public void onClick(View v) {
                                            previewAndApplyCandidate(act, track, cand, store, host, dlg);
                                        }
                                    });
                                    resBox.addView(row, marginLp(act, 8));
                                }
                            }
                        });
                    }
                });
            }
        };

        stripBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String cleaned = stripNoiseSuffixes(queryEt.getText().toString());
                queryEt.setText(cleaned);
                queryEt.setSelection(cleaned.length());
                runSearch.run();
            }
        });
        onlyTitleBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String cleaned = stripNoiseSuffixes(track.title != null ? track.title : "");
                queryEt.setText(cleaned);
                queryEt.setSelection(cleaned.length());
                runSearch.run();
            }
        });
        goBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runSearch.run(); }
        });

        // Auto-search immediately on open
        runSearch.run();
    }

    private static View buildCandidateCard(Context ctx, LyricCandidate c, double trackDurSec) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(ctx, 13), dp(ctx, 10), dp(ctx, 13), dp(ctx, 10));
        card.setBackground(UiKit.roundedBg(0xFF1B2030, dp(ctx, 14), 0x22FFFFFF, dp(ctx, 1)));
        UiKit.attachBounce(card);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView tTv = new TextView(ctx);
        tTv.setText(c.title);
        tTv.setTextColor(Color.WHITE);
        tTv.setTextSize(14f);
        tTv.setTypeface(Typeface.DEFAULT_BOLD);
        tTv.setSingleLine(true);
        tTv.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(tTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String srcTag = "netease".equals(c.source) ? "网易云" : (c.isSynced ? "LRCLIB 同步" : "LRCLIB 纯词");
        int tagColor = "netease".equals(c.source) ? 0xFFFF7A7A : (c.isSynced ? 0xFF60A5FA : 0xFF94A3B8);
        TextView badge = new TextView(ctx);
        badge.setText(srcTag);
        badge.setTextColor(tagColor);
        badge.setTextSize(10.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2));
        badge.setBackground(UiKit.roundedBg((tagColor & 0x00FFFFFF) | 0x22000000, dp(ctx, 8), 0, 0));
        top.addView(badge);
        card.addView(top);

        String sub = c.artist;
        if (c.album != null && !c.album.isEmpty()) sub += " · " + c.album;
        TextView subTv = new TextView(ctx);
        subTv.setText(sub);
        subTv.setTextColor(0xFF94A3B8);
        subTv.setTextSize(12f);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setPadding(0, dp(ctx, 3), 0, dp(ctx, 4));
        card.addView(subTv);

        // Duration comparison line
        String durText;
        int durColor = 0xFF94A3B8;
        if (c.durationSec > 0 && trackDurSec > 0) {
            long diff = Math.round(c.durationSec - trackDurSec);
            long absDiff = Math.abs(diff);
            String sign = diff > 0 ? "+" : "";
            if (absDiff <= 3) {
                durText = "候选时长 " + formatSec(c.durationSec) + "  vs  当前 " + formatSec(trackDurSec) + "  (差 " + sign + diff + "s · 高度吻合 ✓)";
                durColor = 0xFF4ADE80;
            } else if (absDiff <= 10) {
                durText = "候选时长 " + formatSec(c.durationSec) + "  vs  当前 " + formatSec(trackDurSec) + "  (差 " + sign + diff + "s)";
                durColor = 0xFFFBBF24;
            } else {
                durText = "候选时长 " + formatSec(c.durationSec) + "  vs  当前 " + formatSec(trackDurSec) + "  (差 " + sign + diff + "s · 版本可能不同)";
                durColor = 0xFFF87171;
            }
        } else if (c.durationSec > 0) {
            durText = "候选时长 " + formatSec(c.durationSec);
        } else {
            durText = "候选时长未知";
        }
        TextView durTv = new TextView(ctx);
        durTv.setText(durText);
        durTv.setTextColor(durColor);
        durTv.setTextSize(11.5f);
        card.addView(durTv);

        return card;
    }

    private static void previewAndApplyCandidate(
            final Activity act,
            final Models.Track track,
            final LyricCandidate cand,
            final LocalStore store,
            final LyricsHost host,
            final Dialog searchDialog
    ) {
        Toast.makeText(act, "正在获取歌词预览...", Toast.LENGTH_SHORT).show();
        LYRIC_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                final String fetched = fetchCandidateLyrics(cand);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (act.isFinishing()) return;
                        if (fetched == null || fetched.trim().isEmpty()) {
                            Toast.makeText(act, "该候选暂无可用歌词内容，请换一条试试", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        showPreviewConfirmDialog(act, track, cand, fetched.trim(), store, host, searchDialog);
                    }
                });
            }
        });
    }

    private static void showPreviewConfirmDialog(
            final Activity act,
            final Models.Track track,
            final LyricCandidate cand,
            final String lrcText,
            final LocalStore store,
            final LyricsHost host,
            final Dialog searchDialog
    ) {
        NestedScrollView sv = new NestedScrollView(act);
        sv.setNestedScrollingEnabled(true);
        sv.setVerticalScrollBarEnabled(false);
        TextView tv = new TextView(act);
        tv.setText(lrcText);
        tv.setTextColor(0xFFE2E8F0);
        tv.setTextSize(12.5f);
        tv.setLineSpacing(dp(act, 3), 1.15f);
        tv.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        sv.addView(tv);

        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.VERTICAL);
        sv.setBackground(UiKit.roundedBg(0xFF1A1F2E, dp(act, 14), 0x1EFFFFFF, dp(act, 1)));
        int previewH = Math.min(dp(act, 320), (int) (act.getResources().getDisplayMetrics().heightPixels * 0.45f));
        wrap.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, previewH));

        LinearLayout btnRow = new LinearLayout(act);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(act, 12);

        TextView editBtn = new TextView(act);
        editBtn.setText("编辑后再保存");
        editBtn.setTextColor(0xFFCBD5E1);
        editBtn.setTextSize(13.5f);
        editBtn.setTypeface(Typeface.DEFAULT_BOLD);
        editBtn.setGravity(Gravity.CENTER);
        editBtn.setPadding(dp(act, 12), dp(act, 12), dp(act, 12), dp(act, 12));
        editBtn.setBackground(UiKit.roundedBg(0xFF202536, dp(act, 14), 0x22FFFFFF, dp(act, 1)));
        UiKit.attachBounce(editBtn);

        TextView applyBtn = new TextView(act);
        applyBtn.setText("应用并永久绑定");
        applyBtn.setTextColor(Color.WHITE);
        applyBtn.setTextSize(14f);
        applyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        applyBtn.setGravity(Gravity.CENTER);
        applyBtn.setPadding(dp(act, 12), dp(act, 12), dp(act, 12), dp(act, 12));
        applyBtn.setBackground(UiKit.gradientBg(0xFFFF5252, 0xFFCC1D1D, dp(act, 14),
                GradientDrawable.Orientation.TL_BR, 0x44FFFFFF, dp(act, 1)));
        UiKit.attachBounce(applyBtn);

        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lLp.rightMargin = dp(act, 8);
        btnRow.addView(editBtn, lLp);
        btnRow.addView(applyBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f));
        wrap.addView(btnRow, brLp);

        final Dialog previewDlg = HomeSheets.createCustomBottomSheet(act, "歌词预览", cand.title, wrap, null, null);
        editBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                previewDlg.dismiss();
                if (searchDialog != null && searchDialog.isShowing()) searchDialog.dismiss();
                track.lyricsLrc = lrcText;
                showLyricsEditorDialog(act, track, store, host);
            }
        });
        applyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                previewDlg.dismiss();
                store.saveTrackLyrics(track.id, lrcText);
                track.lyricsLrc = lrcText;
                if (host != null) host.onLyricsApplied(track, lrcText);
                if (searchDialog != null && searchDialog.isShowing()) searchDialog.dismiss();
                Toast.makeText(act, "已应用并保存歌词", Toast.LENGTH_SHORT).show();
            }
        });
        previewDlg.show();
    }

    // ==================== 4. Direct On-Phone Lyrics Text Editor ====================

    public static void showLyricsEditorDialog(
            final Activity act,
            final Models.Track track,
            final LocalStore store,
            final LyricsHost host
    ) {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 18));
        root.setBackground(topRoundedSheetBg(act, 0xFF141824));

        root.addView(makeSheetHandle(act));

        TextView headTv = new TextView(act);
        headTv.setText("编辑歌词 · " + track.title);
        headTv.setTextColor(Color.WHITE);
        headTv.setTextSize(16.5f);
        headTv.setTypeface(Typeface.DEFAULT_BOLD);
        headTv.setSingleLine(true);
        headTv.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(headTv);

        TextView tipTv = new TextView(act);
        tipTv.setText("支持直接修改、清理广告行，或粘贴纯文本歌词");
        tipTv.setTextColor(0xFF94A3B8);
        tipTv.setTextSize(11.5f);
        tipTv.setPadding(0, dp(act, 4), 0, dp(act, 10));
        root.addView(tipTv);

        final EditText editor = new EditText(act);
        editor.setText(track.lyricsLrc != null ? track.lyricsLrc : "");
        editor.setHint("在此输入或粘贴 LRC 同步歌词 / 纯文本歌词...");
        editor.setHintTextColor(0xFF64748B);
        editor.setTextColor(0xFFF1F5F9);
        editor.setTextSize(13f);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editor.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        editor.setBackground(UiKit.roundedBg(0xFF0E121D, dp(act, 12), 0x30FFFFFF, dp(act, 1)));
        int editorH = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.40f);
        root.addView(editor, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, editorH));

        LinearLayout toolsRow = new LinearLayout(act);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = dp(act, 10);
        trLp.bottomMargin = dp(act, 10);

        TextView cleanAdBtn = makeChip(act, "清除开头制作/广告行", 0xFF1F273B, 0x33F59E0B, 0xFFFDE68A);
        TextView clearBtn = makeChip(act, "清空", 0xFF1F273B, 0x26FFFFFF, 0xFF94A3B8);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.rightMargin = dp(act, 8);
        toolsRow.addView(cleanAdBtn, bLp);
        toolsRow.addView(clearBtn);
        root.addView(toolsRow, trLp);

        LinearLayout actRow = new LinearLayout(act);
        actRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView cancelBtn = makeChip(act, "取消", 0xFF1F2536, 0x26FFFFFF, 0xFFCBD5E1);
        TextView saveBtn = makeChip(act, "保存并应用歌词", 0xFFEC4141, 0x66FF8080, Color.WHITE);
        cancelBtn.setPadding(dp(act, 14), dp(act, 11), dp(act, 14), dp(act, 11));
        saveBtn.setPadding(dp(act, 14), dp(act, 11), dp(act, 14), dp(act, 11));

        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cancelLp.rightMargin = dp(act, 10);
        actRow.addView(cancelBtn, cancelLp);
        actRow.addView(saveBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f));
        root.addView(actRow);

        final Dialog dlg = createBottomSheetDialog(act, root);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        cleanAdBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String cleaned = stripCreditAndAdLines(editor.getText().toString());
                editor.setText(cleaned);
                Toast.makeText(act, "已清理开头制作信息与常见广告行", Toast.LENGTH_SHORT).show();
            }
        });
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { editor.setText(""); }
        });
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String newText = editor.getText().toString().trim();
                store.saveTrackLyrics(track.id, newText);
                track.lyricsLrc = newText;
                if (host != null) host.onLyricsApplied(track, newText);
                dlg.dismiss();
                Toast.makeText(act, newText.isEmpty() ? "已清空该曲歌词" : "已保存并立即应用歌词", Toast.LENGTH_SHORT).show();
            }
        });

        dlg.show();
    }

    // ==================== 5. Network Search & Helpers ====================

    private static List<LyricCandidate> searchOnlineCandidates(String query) {
        List<LyricCandidate> out = new ArrayList<>();
        // Source 1: NetEase CloudSearch (top 6)
        try {
            JSONObject obj = httpPostFormJson(
                    "https://music.163.com/api/cloudsearch/pc",
                    "s=" + URLEncoder.encode(query, "UTF-8") + "&type=1&limit=6"
            );
            JSONObject res = obj.optJSONObject("result");
            JSONArray songs = res != null ? res.optJSONArray("songs") : null;
            if (songs != null) {
                for (int i = 0; i < Math.min(6, songs.length()); i++) {
                    JSONObject s = songs.optJSONObject(i);
                    if (s == null) continue;
                    LyricCandidate c = new LyricCandidate();
                    c.source = "netease";
                    c.neteaseId = s.optLong("id", 0);
                    c.title = s.optString("name", "").trim();
                    JSONArray ars = s.optJSONArray("ar");
                    StringBuilder arSb = new StringBuilder();
                    if (ars != null) {
                        for (int j = 0; j < ars.length(); j++) {
                            JSONObject a = ars.optJSONObject(j);
                            if (a != null) {
                                String an = a.optString("name", "").trim();
                                if (!an.isEmpty()) {
                                    if (arSb.length() > 0) arSb.append(" / ");
                                    arSb.append(an);
                                }
                            }
                        }
                    }
                    c.artist = arSb.length() > 0 ? arSb.toString() : "未知歌手";
                    JSONObject al = s.optJSONObject("al");
                    c.album = al != null ? al.optString("name", "").trim() : "";
                    c.durationSec = s.optLong("dt", 0) / 1000.0;
                    c.isSynced = true;
                    c.mayHaveBilingual = true;
                    if (c.neteaseId > 0 && !c.title.isEmpty()) out.add(c);
                }
            }
        } catch (Throwable ignored) {
        }

        // Source 2: LRCLIB global lyrics API (top 4)
        try {
            String raw = httpGetString("https://lrclib.net/api/search?q=" + URLEncoder.encode(query, "UTF-8"));
            if (raw != null && raw.trim().startsWith("[")) {
                JSONArray arr = new JSONArray(raw);
                int added = 0;
                for (int i = 0; i < arr.length() && added < 4 && out.size() < 10; i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null) continue;
                    String synced = item.optString("syncedLyrics", "").trim();
                    String plain = item.optString("plainLyrics", "").trim();
                    if (synced.isEmpty() && plain.isEmpty()) continue;
                    LyricCandidate c = new LyricCandidate();
                    c.source = "lrclib";
                    c.title = item.optString("trackName", item.optString("name", "")).trim();
                    c.artist = item.optString("artistName", "未知歌手").trim();
                    c.album = item.optString("albumName", "").trim();
                    c.durationSec = item.optDouble("duration", 0.0);
                    c.isSynced = !synced.isEmpty();
                    c.preloadedLrc = !synced.isEmpty() ? synced : plain;
                    if (!c.title.isEmpty()) {
                        out.add(c);
                        added++;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String fetchCandidateLyrics(LyricCandidate c) {
        if (c == null) return "";
        if ("lrclib".equals(c.source)) {
            return c.preloadedLrc != null ? c.preloadedLrc : "";
        }
        try {
            String raw = httpGetString("https://music.163.com/api/song/lyric?id=" + c.neteaseId + "&lv=1&tv=1");
            if (raw == null || raw.isEmpty()) return "";
            JSONObject obj = new JSONObject(raw);
            JSONObject lrcNode = obj.optJSONObject("lrc");
            JSONObject tNode = obj.optJSONObject("tlyric");
            String orig = lrcNode != null ? lrcNode.optString("lyric", "").trim() : "";
            String trans = tNode != null ? tNode.optString("lyric", "").trim() : "";
            if (orig.isEmpty()) return "";
            if (!trans.isEmpty() && trans.contains("[")) {
                return mergeBilingualLrc(orig, trans);
            }
            return orig;
        } catch (Throwable ignored) {
            return "";
        }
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

    private static String stripNoiseSuffixes(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("(?i)[\\(\\[（【][^\\)\\]\\）】]*(live|remaster|deluxe|bonus|version|edit|acoustic|mono|stereo|现场|重制|伴奏|纯音乐)[^\\)\\]\\）】]*[\\)\\]\\）】]", " ");
        s = s.replaceAll("(?i)\\s*[-–—]\\s*(live|remastered|deluxe|bonus track|acoustic|现场版|重制版).*$", "");
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String stripCreditAndAdLines(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        String[] lines = raw.split("\\r?\\n");
        StringBuilder sb = new StringBuilder();
        int lyricLinesKept = 0;
        for (String line : lines) {
            String plain = line.replaceAll("\\[\\d{1,2}:\\d{2}(?:[.:]\\d{1,3})?\\]", "").trim();
            String low = plain.toLowerCase(Locale.ROOT);
            boolean isCredit = (lyricLinesKept < 8) && (
                    plain.startsWith("作词") || plain.startsWith("作曲") || plain.startsWith("编曲")
                            || plain.startsWith("制作人") || plain.startsWith("词：") || plain.startsWith("曲：")
                            || plain.startsWith("词:") || plain.startsWith("曲:")
                            || low.contains("qq音乐") || low.contains("网易云") || low.contains("酷狗")
                            || low.contains("酷我") || low.contains("未经著作权人许可") || low.contains("纯音乐，请欣赏")
                            || low.contains("lrc by") || low.contains("歌词由")
            );
            if (isCredit) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
            if (!plain.isEmpty()) lyricLinesKept++;
        }
        return sb.toString().trim();
    }

    private static double getTrackDurationSec(Models.Track t) {
        if (t != null && t.duration > 1.0) return t.duration;
        MusicService svc = MusicService.getInstance();
        if (svc != null && svc.getCurrentTrack() != null && t != null && svc.getCurrentTrack().id == t.id) {
            long durMs = svc.getDurationMs();
            if (durMs > 1000) return durMs / 1000.0;
        }
        return 0.0;
    }

    private static String formatSec(double sec) {
        int s = Math.max(0, (int) Math.round(sec));
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    private static JSONObject httpPostFormJson(String urlStr, String form) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(6000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setRequestProperty("Referer", "https://music.163.com/");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        OutputStream os = conn.getOutputStream();
        try {
            os.write(form.getBytes(StandardCharsets.UTF_8));
        } finally {
            try { os.close(); } catch (Throwable ignored) {}
        }
        InputStream is = conn.getResponseCode() < 400 ? conn.getInputStream() : conn.getErrorStream();
        try {
            byte[] data = readBoundedBytes(is, 1024 * 1024);
            return new JSONObject(new String(data, StandardCharsets.UTF_8));
        } finally {
            if (is != null) try { is.close(); } catch (Throwable ignored) {}
            conn.disconnect();
        }
    }

    private static String httpGetString(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(6000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "CloudTune/2.0 (Android)");
        conn.setRequestProperty("Referer", "https://music.163.com/");
        InputStream is = conn.getResponseCode() < 400 ? conn.getInputStream() : conn.getErrorStream();
        try {
            if (is == null) return "";
            byte[] data = readBoundedBytes(is, 1024 * 1024);
            return new String(data, StandardCharsets.UTF_8);
        } finally {
            if (is != null) try { is.close(); } catch (Throwable ignored) {}
            conn.disconnect();
        }
    }

    // ==================== UI Helpers ====================

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static Dialog createBottomSheetDialog(Activity act, View content) {
        Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(content);
        dlg.setCanceledOnTouchOutside(true);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.BOTTOM;
            lp.dimAmount = 0.64f;
            win.setAttributes(lp);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        return dlg;
    }

    private static GradientDrawable topRoundedSheetBg(Context ctx, int fillColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        float r = dp(ctx, 24);
        gd.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        gd.setStroke(dp(ctx, 1), 0x22FFFFFF);
        return gd;
    }

    private static View makeSheetHandle(Context ctx) {
        View h = new View(ctx);
        h.setBackground(UiKit.roundedBg(0x44FFFFFF, dp(ctx, 3), 0, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 4));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(ctx, 12);
        h.setLayoutParams(lp);
        return h;
    }

    private static View makeActionCard(Context ctx, String title, String subtitle, int accent, int bgTint) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        card.setBackground(UiKit.roundedBg(0xFF1B2030, dp(ctx, 15), (accent & 0x00FFFFFF) | 0x3A000000, dp(ctx, 1)));
        UiKit.attachBounce(card);

        TextView tTv = new TextView(ctx);
        tTv.setText(title);
        tTv.setTextColor(Color.WHITE);
        tTv.setTextSize(14.5f);
        tTv.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tTv);

        TextView sTv = new TextView(ctx);
        sTv.setText(subtitle);
        sTv.setTextColor(0xFF94A3B8);
        sTv.setTextSize(12f);
        sTv.setPadding(0, dp(ctx, 3), 0, 0);
        sTv.setLineSpacing(dp(ctx, 1.5f), 1.08f);
        card.addView(sTv);
        return card;
    }

    private static TextView makeChip(Context ctx, String text, int fill, int stroke, int txtColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(txtColor);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 11), dp(ctx, 7), dp(ctx, 11), dp(ctx, 7));
        tv.setBackground(UiKit.roundedBg(fill, dp(ctx, 10), stroke, dp(ctx, 1)));
        UiKit.attachBounce(tv);
        return tv;
    }

    private static LinearLayout.LayoutParams marginLp(Context ctx, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, bottomDp);
        return lp;
    }
}
