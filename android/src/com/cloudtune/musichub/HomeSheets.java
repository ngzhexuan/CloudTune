package com.cloudtune.musichub;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.widget.NestedScrollView;
import androidx.media3.common.util.UnstableApi;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Clean dark-glass BottomSheets & dialogs for:
 * 1. Unified "导入与传输" BottomSheet (Local Folder Import / Upload & Cloud Backup / Wireless Sync)
 * 2. Dual-Tab "上传与云盘备份" BottomSheet:
 *    - Tab 1: "直传 Google Drive" (standalone mobile OAuth + LAN token sync, Drive folder picker,
 *             3 equal upload cards, Resumable Upload progress/speed/retry, rounded Switch toggle)
 *    - Tab 2: "上传到电脑" (live PC online status, 3 equal upload cards, rounded Switch toggle)
 * 3. "设置与曲库管理" BottomSheet (library stats, ambient toggle, cache cleanup, audiophile shortcuts)
 */
@UnstableApi
public class HomeSheets {

    public interface TransferHost {
        void onImportLocalFolder();
        void onImportLocalFiles();
        void onUploadToPc();
        void onWirelessSync();
    }

    public interface UploadHost {
        void onPickFilesForPcUpload(String url, String folder, boolean replaceLower);
        void onPickFolderForPcUpload(String url, String folder, boolean replaceLower);
        void onUploadPlaylistToPc(String url, Models.Playlist pl, List<Uri> uris, boolean replaceLower);
        void onPickFilesForDriveUpload(boolean overwriteExisting);
        void onPickFolderForDriveUpload(boolean overwriteExisting);
        void onUploadPlaylistToDrive(Models.Playlist pl, List<GoogleDriveClient.DriveUploadItem> items, boolean overwriteExisting);
        void onOpenSyncAfterUpload();
        void bindUploadProgressViews(ProgressBar pb, TextView statusTv, TextView logTv, View actionBtn, View resyncBtn);
    }

    public interface SettingsHost {
        void onAmbientBgToggled(boolean enabled);
        void onAppearanceChanged();
        void onPickCustomWallpaper();
        void onImportLocalFolder();
        void onOpenUploadSheet();
        void onOpenSyncSheet();
        void onCachesCleared();
        void onOpenCarMode();
        void onOpenEqualizer();
        void onOpenAudioOutput();
        void onCategoriesVisibilityChanged();
    }

    public interface PlayerMoreHost {
        void onLyricsManager();
        void onAddToPlaylist();
        void onChangeCover();
        void onOpenAppearance();
        void onAudioChain();
        void onOpenEqualizer();
        void onOpenAudioOutput();
    }

    public interface TrackOptionsHost {
        void onPlayNext();
        void onToggleLike();
        void onAddToPlaylist();
        void onBatchAddToPlaylist();
        void onLyricsManager();
        void onChangeTrackCover();
        void onChangeAlbumCover();
        void onUploadToPc();
    }

    public interface InputCallback {
        void onSubmit(String text);
    }

    public static class SheetAction {
        public final int iconType;
        public final int iconTint;
        public final String label;
        public final String hintRight;
        public final Runnable onClick;

        public SheetAction(int iconType, int iconTint, String label, String hintRight, Runnable onClick) {
            this.iconType = iconType;
            this.iconTint = iconTint;
            this.label = label;
            this.hintRight = hintRight;
            this.onClick = onClick;
        }
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    public static Dialog createBottomSheetDialog(Activity act, final View content) {
        AppI18n.init(act);
        AppI18n.applyTree(content);
        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(content);
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int swDp = act.getResources().getConfiguration().screenWidthDp;
            int dialogW = swDp >= 640 ? dp(act, 520) : WindowManager.LayoutParams.MATCH_PARENT;
            win.setLayout(dialogW, WindowManager.LayoutParams.WRAP_CONTENT);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.dimAmount = 0.64f;
            win.setAttributes(lp);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        content.setTranslationY(dp(act, 140));
        content.setAlpha(0f);
        content.post(new Runnable() {
            @Override public void run() {
                content.animate()
                        .translationY(0f)
                        .alpha(1f)
                        .setDuration(220)
                        .setInterpolator(new DecelerateInterpolator(2.1f))
                        .start();
            }
        });
        return dlg;
    }

    private static TextView makeSheetCloseBtn(Context ctx, final Runnable onClose) {
        TextView closeBtn = new TextView(ctx);
        closeBtn.setText("×");
        closeBtn.setTextColor(0xCCFFFFFF);
        closeBtn.setTextSize(22f);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setIncludeFontPadding(false);
        closeBtn.setBackground(UiKit.roundedBg(0x16FFFFFF, dp(ctx, 18), 0, 0));
        UiKit.attachBounce(closeBtn);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (onClose != null) onClose.run();
            }
        });
        return closeBtn;
    }

    private static LinearLayout makeStickySheetHeader(Context ctx, String title, String subtitle, final Runnable onClose) {
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(ctx, 18), dp(ctx, 14), dp(ctx, 14), dp(ctx, 12));

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView headTv = new TextView(ctx);
        headTv.setText(title);
        headTv.setTextColor(Color.WHITE);
        headTv.setTextSize(18f);
        headTv.setTypeface(Typeface.DEFAULT_BOLD);
        headTv.setSingleLine(true);
        headTv.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(headTv);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subTv = new TextView(ctx);
            subTv.setText(subtitle);
            subTv.setTextColor(0xFF8E96AD);
            subTv.setTextSize(12f);
            subTv.setSingleLine(true);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            subTv.setPadding(0, dp(ctx, 2), 0, 0);
            col.addView(subTv);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = makeSheetCloseBtn(ctx, onClose);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34));
        cLp.leftMargin = dp(ctx, 10);
        row.addView(closeBtn, cLp);
        wrap.addView(row);

        View sep = new View(ctx);
        sep.setBackgroundColor(0x16FFFFFF);
        wrap.addView(sep, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(0.5f * ctx.getResources().getDisplayMetrics().density))));
        return wrap;
    }

    private static NestedScrollView makeNestedScroll(Context ctx) {
        NestedScrollView nsv = new NestedScrollView(ctx);
        nsv.setNestedScrollingEnabled(true);
        nsv.setVerticalScrollBarEnabled(false);
        return nsv;
    }

    public static LinearLayout createSheetContainer(Context ctx) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(topRoundedSheetBg(ctx, 0xFA131722));
        box.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 22));
        box.addView(makeSheetHandle(ctx));
        return box;
    }

    /** Unified dark rounded BottomSheet for any action menu (zero redundant Cancel text). */
    public static void showActionMenuBottomSheet(
            final Activity act,
            final String title,
            final String subtitle,
            final List<SheetAction> actions
    ) {
        if (act == null || actions == null || actions.isEmpty()) return;
        LinearLayout sheet = createSheetContainer(act);

        if (title != null && !title.isEmpty()) {
            TextView tTv = new TextView(act);
            tTv.setText(title);
            tTv.setTextColor(Color.WHITE);
            tTv.setTextSize(16.5f);
            tTv.setTypeface(Typeface.DEFAULT_BOLD);
            tTv.setSingleLine(true);
            tTv.setEllipsize(TextUtils.TruncateAt.END);
            tTv.setPadding(dp(act, 4), dp(act, 2), dp(act, 4), (subtitle != null && !subtitle.isEmpty()) ? dp(act, 2) : dp(act, 10));
            sheet.addView(tTv);
        }
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sTv = new TextView(act);
            sTv.setText(subtitle);
            sTv.setTextColor(0xFF8C94AA);
            sTv.setTextSize(12f);
            sTv.setSingleLine(true);
            sTv.setEllipsize(TextUtils.TruncateAt.END);
            sTv.setPadding(dp(act, 4), 0, dp(act, 4), dp(act, 10));
            sheet.addView(sTv);
        }

        View sep = new View(act);
        sep.setBackgroundColor(0x16FFFFFF);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(act, 0.8f)));
        sepLp.bottomMargin = dp(act, 6);
        sheet.addView(sep, sepLp);

        NestedScrollView sv = makeNestedScroll(act);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

        int maxH = Math.min(dp(act, 420), (int) (act.getResources().getDisplayMetrics().heightPixels * 0.62f));
        sheet.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                actions.size() > 7 ? maxH : ViewGroup.LayoutParams.WRAP_CONTENT));

        final Dialog dlg = createBottomSheetDialog(act, sheet);
        for (final SheetAction a : actions) {
            list.addView(makePlayerMoreRow(act, a.iconType, a.iconTint, a.label, a.hintRight, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    if (a.onClick != null) a.onClick.run();
                }
            }));
        }
        dlg.show();
    }

    /** Unified dark rounded BottomSheet for single text input (e.g., Create Playlist). */
    public static void showInputBottomSheet(
            final Activity act,
            final String title,
            final String hint,
            final String confirmText,
            final InputCallback cb
    ) {
        if (act == null) return;
        LinearLayout sheet = createSheetContainer(act);

        TextView tTv = new TextView(act);
        tTv.setText(title);
        tTv.setTextColor(Color.WHITE);
        tTv.setTextSize(17f);
        tTv.setTypeface(Typeface.DEFAULT_BOLD);
        tTv.setPadding(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 12));
        sheet.addView(tTv);

        final EditText et = new EditText(act);
        et.setHint(hint);
        et.setHintTextColor(0xFF6B7388);
        et.setTextColor(Color.WHITE);
        et.setTextSize(14.5f);
        et.setSingleLine(true);
        et.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
        et.setBackground(UiKit.roundedBg(0xFF1A1F2E, dp(act, 14), 0x26FFFFFF, dp(act, 1)));
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.bottomMargin = dp(act, 14);
        sheet.addView(et, etLp);

        TextView okBtn = new TextView(act);
        okBtn.setText(confirmText);
        okBtn.setTextColor(Color.WHITE);
        okBtn.setTextSize(14.5f);
        okBtn.setTypeface(Typeface.DEFAULT_BOLD);
        okBtn.setGravity(Gravity.CENTER);
        okBtn.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 12));
        okBtn.setBackground(UiKit.gradientBg(0xFFFF5252, 0xFFCC1D1D, dp(act, 16),
                GradientDrawable.Orientation.TL_BR, 0x44FFFFFF, dp(act, 1)));
        UiKit.attachBounce(okBtn);
        sheet.addView(okBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Dialog dlg = createBottomSheetDialog(act, sheet);
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String txt = et.getText().toString().trim();
                if (txt.isEmpty()) {
                    Toast.makeText(act, "请输入名称", Toast.LENGTH_SHORT).show();
                    return;
                }
                dlg.dismiss();
                if (cb != null) cb.onSubmit(txt);
            }
        });
        dlg.show();
    }

    /** Unified dark rounded BottomSheet wrapping any custom content view + optional primary CTA button. */
    public static Dialog createCustomBottomSheet(
            final Activity act,
            final String title,
            final String subtitle,
            final View bodyView,
            final String primaryBtnText,
            final Runnable onPrimary
    ) {
        LinearLayout sheet = createSheetContainer(act);
        final Dialog[] dlgRef = new Dialog[1];

        if ((title != null && !title.isEmpty()) || (subtitle != null && !subtitle.isEmpty())) {
            LinearLayout headRow = new LinearLayout(act);
            headRow.setOrientation(LinearLayout.HORIZONTAL);
            headRow.setGravity(Gravity.CENTER_VERTICAL);
            headRow.setPadding(dp(act, 4), dp(act, 2), 0, dp(act, 10));

            LinearLayout hCol = new LinearLayout(act);
            hCol.setOrientation(LinearLayout.VERTICAL);
            if (title != null && !title.isEmpty()) {
                TextView tTv = new TextView(act);
                tTv.setText(title);
                tTv.setTextColor(Color.WHITE);
                tTv.setTextSize(17f);
                tTv.setTypeface(Typeface.DEFAULT_BOLD);
                tTv.setSingleLine(true);
                tTv.setEllipsize(TextUtils.TruncateAt.END);
                hCol.addView(tTv);
            }
            if (subtitle != null && !subtitle.isEmpty()) {
                TextView sTv = new TextView(act);
                sTv.setText(subtitle);
                sTv.setTextColor(0xFF8C94AA);
                sTv.setTextSize(12f);
                sTv.setSingleLine(true);
                sTv.setEllipsize(TextUtils.TruncateAt.END);
                sTv.setPadding(0, dp(act, 2), 0, 0);
                hCol.addView(sTv);
            }
            headRow.addView(hCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView closeBtn = makeSheetCloseBtn(act, new Runnable() {
                @Override public void run() {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(act, 32), dp(act, 32));
            clp.leftMargin = dp(act, 8);
            headRow.addView(closeBtn, clp);
            sheet.addView(headRow);
        }

        if (bodyView != null) {
            sheet.addView(bodyView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        final Dialog dlg = createBottomSheetDialog(act, sheet);
        dlgRef[0] = dlg;

        if (primaryBtnText != null && !primaryBtnText.isEmpty()) {
            TextView okBtn = new TextView(act);
            okBtn.setText(primaryBtnText);
            okBtn.setTextColor(Color.WHITE);
            okBtn.setTextSize(14.5f);
            okBtn.setTypeface(Typeface.DEFAULT_BOLD);
            okBtn.setGravity(Gravity.CENTER);
            okBtn.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 12));
            okBtn.setBackground(UiKit.gradientBg(0xFFFF5252, 0xFFCC1D1D, dp(act, 16),
                    GradientDrawable.Orientation.TL_BR, 0x44FFFFFF, dp(act, 1)));
            UiKit.attachBounce(okBtn);
            okBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    if (onPrimary != null) onPrimary.run();
                }
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pLp.topMargin = dp(act, 12);
            sheet.addView(okBtn, pLp);
        }
        return dlg;
    }

    /**
     * Unified dark rounded BottomSheet for any song's "⋮" menu:
     * - Top drag handle bar
     * - Mini album art + Track title + Artist + concise audio quality badge
     * - Single-line linear vector-icon rows (ZERO wrapping, ZERO redundant "Cancel" text)
     */
    public static void showTrackOptionsBottomSheet(
            final Activity act,
            final Models.Track track,
            final Bitmap coverBitmap,
            final String qualityBadge,
            final boolean hasAlbum,
            final TrackOptionsHost host
    ) {
        if (act == null || track == null) return;
        LinearLayout sheet = createSheetContainer(act);

        // Mini track header
        LinearLayout header = new LinearLayout(act);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 12));

        FrameLayout covWrap = new FrameLayout(act);
        covWrap.setBackground(UiKit.roundedBg(0xFF202536, dp(act, 11), 0x22FFFFFF, dp(act, 1)));
        covWrap.setClipToOutline(true);
        UiKit.IconView fallbackIco = new UiKit.IconView(act, UiKit.IconView.MUSIC, 0xFFFF7A7A);
        covWrap.addView(fallbackIco, new FrameLayout.LayoutParams(dp(act, 20), dp(act, 20), Gravity.CENTER));
        ImageView covIv = new ImageView(act);
        covIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap cov = coverBitmap;
        if (cov == null && track.localCoverPath != null && !track.localCoverPath.isEmpty()) {
            cov = LocalStore.decodeCover(track.localCoverPath, 128);
        }
        if (cov != null && !cov.isRecycled()) {
            covIv.setImageBitmap(cov);
            fallbackIco.setVisibility(View.GONE);
        }
        covWrap.addView(covIv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(dp(act, 46), dp(act, 46));
        cLp.rightMargin = dp(act, 12);
        header.addView(covWrap, cLp);

        LinearLayout metaCol = new LinearLayout(act);
        metaCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(act);
        titleTv.setText(track.title != null && !track.title.isEmpty() ? track.title : "未命名");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(15.5f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        metaCol.addView(titleTv);

        LinearLayout subRow = new LinearLayout(act);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(0, dp(act, 4), 0, 0);

        if (qualityBadge != null && !qualityBadge.isEmpty()) {
            TextView qTv = new TextView(act);
            qTv.setText(qualityBadge);
            qTv.setTextColor(0xFFD4B56A);
            qTv.setTextSize(9.5f);
            qTv.setTypeface(Typeface.DEFAULT_BOLD);
            qTv.setIncludeFontPadding(false);
            qTv.setSingleLine(true);
            qTv.setPadding(dp(act, 5), dp(act, 1.5f), dp(act, 5), dp(act, 1.5f));
            qTv.setBackground(UiKit.roundedBg(0x1CD4B56A, dp(act, 5), 0x38D4B56A, Math.max(1, dp(act, 0.7f))));
            LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qLp.rightMargin = dp(act, 6);
            subRow.addView(qTv, qLp);
        }

        TextView artTv = new TextView(act);
        artTv.setText(track.artist != null ? track.artist : "未知歌手");
        artTv.setTextColor(0xFF94A3B8);
        artTv.setTextSize(12f);
        artTv.setSingleLine(true);
        artTv.setEllipsize(TextUtils.TruncateAt.END);
        subRow.addView(artTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        metaCol.addView(subRow);
        header.addView(metaCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sheet.addView(header);

        View sep = new View(act);
        sep.setBackgroundColor(0x18FFFFFF);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(act, 0.8f)));
        sepLp.bottomMargin = dp(act, 6);
        sheet.addView(sep, sepLp);

        NestedScrollView sv = makeNestedScroll(act);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        sheet.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Dialog dlg = createBottomSheetDialog(act, sheet);

        list.addView(makePlayerMoreRow(act, UiKit.IconView.NEXT, 0xFF93C5FD, "下一首播放", null, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); if (host != null) host.onPlayNext(); }
        }));
        list.addView(makePlayerMoreRow(act,
                track.liked ? UiKit.IconView.HEART_FILLED : UiKit.IconView.HEART,
                track.liked ? 0xFFFF5A5A : 0xFFE2E8F0,
                track.liked ? "取消喜欢" : "加入我喜欢", null, new View.OnClickListener() {
                    @Override public void onClick(View v) { dlg.dismiss(); if (host != null) host.onToggleLike(); }
                }));
        list.addView(makePlayerMoreRow(act, UiKit.IconView.PLUS, 0xFF34D399, "加入歌单", null, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); if (host != null) host.onAddToPlaylist(); }
        }));
        list.addView(makePlayerMoreRow(act, UiKit.IconView.QUEUE, 0xFFA78BFA, "批量加入歌单", null, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); if (host != null) host.onBatchAddToPlaylist(); }
        }));
        list.addView(makePlayerMoreRow(act, UiKit.IconView.SLIDERS, 0xFF60A5FA, "歌词管理", null, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); if (host != null) host.onLyricsManager(); }
        }));
        list.addView(makePlayerMoreRow(act, UiKit.IconView.IMAGE, 0xFFF472B6, "更换封面", null, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); if (host != null) host.onChangeTrackCover(); }
        }));
        if (hasAlbum) {
            list.addView(makePlayerMoreRow(act, UiKit.IconView.DISC, 0xFFFBBF24, "更换专辑封面", null, new View.OnClickListener() {
                @Override public void onClick(View v) { dlg.dismiss(); if (host != null) host.onChangeAlbumCover(); }
            }));
        }
        list.addView(makePlayerMoreRow(act, UiKit.IconView.UPLOAD, 0xFFCBD5E1, "传到电脑", null, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); if (host != null) host.onUploadToPc(); }
        }));

        dlg.show();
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
        View handle = new View(ctx);
        handle.setBackground(UiKit.roundedBg(0x44FFFFFF, dp(ctx, 3), 0, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 4));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(ctx, 14);
        handle.setLayoutParams(lp);
        return handle;
    }

    /** Sleek rounded Switch row (replaces legacy red square CheckBox). */
    private static LinearLayout makeSwitchRow(
            Context ctx,
            String title,
            String subtitle,
            boolean initialChecked,
            int activeTrackColor,
            CompoundButton.OnCheckedChangeListener onChange
    ) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(ctx, 13), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        row.setBackground(UiKit.roundedBg(0xFF1A1F2E, dp(ctx, 14), 0x1EFFFFFF, dp(ctx, 1)));

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tTv = new TextView(ctx);
        tTv.setText(title);
        tTv.setTextColor(Color.WHITE);
        tTv.setTextSize(13f);
        tTv.setTypeface(Typeface.DEFAULT_BOLD);
        textCol.addView(tTv);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sTv = new TextView(ctx);
            sTv.setText(subtitle);
            sTv.setTextColor(0xFF8E96AD);
            sTv.setTextSize(11.5f);
            sTv.setPadding(0, dp(ctx, 2), dp(ctx, 8), 0);
            textCol.addView(sTv);
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = new Switch(ctx);
        sw.setChecked(initialChecked);
        sw.setShowText(false);
        styleRoundedSwitch(sw, activeTrackColor);
        sw.setOnCheckedChangeListener(onChange);
        row.addView(sw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.toggle(); }
        });
        row.setTag(sw);
        return row;
    }

    private static void styleRoundedSwitch(Switch sw, int activeColor) {
        if (Build.VERSION.SDK_INT >= 23) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{-android.R.attr.state_checked}
            };
            sw.setThumbTintList(new ColorStateList(states, new int[]{Color.WHITE, 0xFFE2E8F0}));
            sw.setTrackTintList(new ColorStateList(states, new int[]{activeColor, 0xFF333B52}));
        }
    }

    // ==================== 1. Unified Import & Transfer BottomSheet ====================

    public static void showTransferBottomSheet(final Activity act, final TransferHost host) {
        if (act == null || host == null) return;
        LinearLayout sheet = new LinearLayout(act);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(act, 18), dp(act, 12), dp(act, 18), dp(act, 24));
        sheet.setBackground(topRoundedSheetBg(act, 0xFF141824));

        sheet.addView(makeSheetHandle(act));

        TextView titleTv = new TextView(act);
        titleTv.setText("导入与传输");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(17.5f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setPadding(dp(act, 2), 0, 0, dp(act, 4));
        sheet.addView(titleTv);

        TextView subTv = new TextView(act);
        subTv.setText("导入本地音乐、备份至云盘或同步电脑曲库");
        subTv.setTextColor(0xFF8E96AD);
        subTv.setTextSize(12f);
        subTv.setPadding(dp(act, 2), 0, 0, dp(act, 14));
        sheet.addView(subTv);

        final Dialog[] dlgRef = new Dialog[1];

        View itemLocal = makeSheetActionCard(
                act,
                UiKit.IconView.FOLDER,
                0xFF10B981,
                0x2410B981,
                "导入手机文件夹",
                "直接读取本地目录并自动分组"
        );
        itemLocal.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                host.onImportLocalFolder();
            }
        });
        sheet.addView(itemLocal, cardMarginLp(act, 10));

        View itemUpload = makeSheetActionCard(
                act,
                UiKit.IconView.UPLOAD,
                0xFFFF5A5A,
                0x26EC4141,
                "云盘备份与传歌",
                "直传 Google Drive 或上传至电脑"
        );
        itemUpload.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                host.onUploadToPc();
            }
        });
        sheet.addView(itemUpload, cardMarginLp(act, 10));

        View itemSync = makeSheetActionCard(
                act,
                UiKit.IconView.SYNC,
                0xFF60A5FA,
                0x243B82F6,
                "无线同步曲库",
                "同一 Wi-Fi 与电脑同步歌曲和歌词"
        );
        itemSync.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                host.onWirelessSync();
            }
        });
        sheet.addView(itemSync, cardMarginLp(act, 10));

        TextView singleFilesLink = new TextView(act);
        singleFilesLink.setText("选择单个音频文件导入 →");
        singleFilesLink.setTextColor(0xFF9CA3B8);
        singleFilesLink.setTextSize(12f);
        singleFilesLink.setGravity(Gravity.CENTER);
        singleFilesLink.setPadding(dp(act, 8), dp(act, 10), dp(act, 8), dp(act, 4));
        singleFilesLink.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                host.onImportLocalFiles();
            }
        });
        sheet.addView(singleFilesLink);

        dlgRef[0] = createBottomSheetDialog(act, sheet);
        dlgRef[0].show();
    }

    private static View makeSheetActionCard(Context ctx, int iconType, int iconTint, int orbFill,
                                            String title, String subtitle) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(ctx, 14), dp(ctx, 13), dp(ctx, 14), dp(ctx, 13));
        card.setBackground(UiKit.roundedBg(0xFF1B2030, dp(ctx, 16), 0x1EFFFFFF, dp(ctx, 1)));
        UiKit.attachBounce(card);

        FrameLayout orb = new FrameLayout(ctx);
        orb.setBackground(UiKit.roundedBg(orbFill, dp(ctx, 13), (iconTint & 0x00FFFFFF) | 0x44000000, dp(ctx, 1)));
        UiKit.IconView ico = new UiKit.IconView(ctx, iconType, iconTint);
        orb.addView(ico, new FrameLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22), Gravity.CENTER));
        LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44));
        oLp.rightMargin = dp(ctx, 13);
        card.addView(orb, oLp);

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tTv = new TextView(ctx);
        tTv.setText(title);
        tTv.setTextColor(Color.WHITE);
        tTv.setTextSize(15f);
        tTv.setTypeface(Typeface.DEFAULT_BOLD);
        tTv.setSingleLine(true);

        TextView sTv = new TextView(ctx);
        sTv.setText(subtitle);
        sTv.setTextColor(0xFF949CB2);
        sTv.setTextSize(12f);
        sTv.setPadding(0, dp(ctx, 3), 0, 0);
        sTv.setLineSpacing(dp(ctx, 1.5f), 1.05f);

        textCol.addView(tTv);
        textCol.addView(sTv);
        card.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView chev = new TextView(ctx);
        chev.setText("›");
        chev.setTextColor(0xFF6B7388);
        chev.setTextSize(22f);
        chev.setPadding(dp(ctx, 8), 0, 0, 0);
        card.addView(chev);

        return card;
    }

    private static LinearLayout.LayoutParams cardMarginLp(Context ctx, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, bottomDp);
        return lp;
    }

    private static TextView makeMiniPillBtn(Context ctx, String text, int fill, int stroke, int txtColor) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextColor(txtColor);
        btn.setTextSize(11.5f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(ctx, 11), dp(ctx, 7), dp(ctx, 11), dp(ctx, 7));
        btn.setBackground(UiKit.roundedBg(fill, dp(ctx, 10), stroke, dp(ctx, 1)));
        UiKit.attachBounce(btn);
        return btn;
    }

    // ==================== 2. Dual-Tab "上传与云盘备份" BottomSheet ====================

    public static void showSmartUploadToPcDialog(
            final Activity act,
            final LocalStore store,
            final LocalStore.LibraryData library,
            final UploadHost host
    ) {
        if (act == null || store == null || host == null) return;
        final GoogleDriveClient driveClient = new GoogleDriveClient(act);

        LinearLayout uploadRoot = new LinearLayout(act);
        uploadRoot.setOrientation(LinearLayout.VERTICAL);
        uploadRoot.setBackground(topRoundedSheetBg(act, 0xFF141824));

        final Dialog[] uploadDlgRef = new Dialog[1];
        uploadRoot.addView(makeStickySheetHeader(act, "上传与云盘备份", null, new Runnable() {
            @Override public void run() {
                if (uploadDlgRef[0] != null) uploadDlgRef[0].dismiss();
            }
        }));

        NestedScrollView sv = makeNestedScroll(act);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 22));
        sv.addView(box);
        uploadRoot.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Top Segmented Dual-Tab Switcher: 「直传 Google Drive」 | 「上传到电脑」
        LinearLayout tabBar = new LinearLayout(act);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setPadding(dp(act, 4), dp(act, 4), dp(act, 4), dp(act, 4));
        tabBar.setBackground(UiKit.roundedBg(0xFF0E111B, dp(act, 14), 0x1EFFFFFF, dp(act, 1)));
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tbLp.topMargin = dp(act, 11);
        tbLp.bottomMargin = dp(act, 12);
        box.addView(tabBar, tbLp);

        final TextView tabDrive = new TextView(act);
        tabDrive.setText("直传 Google Drive");
        tabDrive.setTextSize(13f);
        tabDrive.setTypeface(Typeface.DEFAULT_BOLD);
        tabDrive.setGravity(Gravity.CENTER);
        tabDrive.setPadding(dp(act, 8), dp(act, 9), dp(act, 8), dp(act, 9));

        final TextView tabPc = new TextView(act);
        tabPc.setText("上传到电脑");
        tabPc.setTextSize(13f);
        tabPc.setTypeface(Typeface.DEFAULT_BOLD);
        tabPc.setGravity(Gravity.CENTER);
        tabPc.setPadding(dp(act, 8), dp(act, 9), dp(act, 8), dp(act, 9));

        LinearLayout.LayoutParams segLp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        segLp1.rightMargin = dp(act, 4);
        tabBar.addView(tabDrive, segLp1);
        tabBar.addView(tabPc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final LinearLayout drivePane = new LinearLayout(act);
        drivePane.setOrientation(LinearLayout.VERTICAL);
        box.addView(drivePane);

        final LinearLayout pcPane = new LinearLayout(act);
        pcPane.setOrientation(LinearLayout.VERTICAL);
        box.addView(pcPane);

        final Dialog[] dlgRef = new Dialog[1];

        // ==================== TAB 1: Direct Google Drive Pane ====================

        final LinearLayout driveStatusCard = new LinearLayout(act);
        driveStatusCard.setOrientation(LinearLayout.VERTICAL);
        driveStatusCard.setPadding(dp(act, 13), dp(act, 11), dp(act, 13), dp(act, 11));
        driveStatusCard.setBackground(UiKit.roundedBg(0xFF1B2030, dp(act, 15), 0x26FFFFFF, dp(act, 1)));
        drivePane.addView(driveStatusCard, cardMarginLp(act, 10));

        final TextView driveAccountTv = new TextView(act);
        driveAccountTv.setTextSize(13f);
        driveAccountTv.setTypeface(Typeface.DEFAULT_BOLD);
        driveStatusCard.addView(driveAccountTv);

        final TextView driveFolderTv = new TextView(act);
        driveFolderTv.setTextSize(12f);
        driveFolderTv.setPadding(0, dp(act, 4), 0, dp(act, 9));
        driveFolderTv.setLineSpacing(dp(act, 1.5f), 1.08f);
        driveStatusCard.addView(driveFolderTv);

        final LinearLayout driveAuthBtnRow = new LinearLayout(act);
        driveAuthBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        driveStatusCard.addView(driveAuthBtnRow);

        final Runnable[] refreshDriveCard = new Runnable[1];
        refreshDriveCard[0] = new Runnable() {
            @Override
            public void run() {
                driveAuthBtnRow.removeAllViews();
                boolean authed = driveClient.isAuthorized();
                if (authed) {
                    String email = driveClient.getAccountEmail().isEmpty() ? "Google 账号已授权" : driveClient.getAccountEmail();
                    driveAccountTv.setText("● 已直连 Google Drive · " + email);
                    driveAccountTv.setTextColor(0xFF4ADE80);
                    driveFolderTv.setText("目标目录：" + driveClient.getTargetFolderName()
                            + "\n手机可独立直传，无需连接电脑");
                    driveFolderTv.setTextColor(0xFFCBD5E1);
                    driveStatusCard.setBackground(UiKit.roundedBg(0x1810B981, dp(act, 15), 0x5534D399, dp(act, 1)));

                    TextView pickDirBtn = makeMiniPillBtn(act, "切换云盘目录", 0xFF23304A, 0x4460A5FA, 0xFF93C5FD);
                    pickDirBtn.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            showDriveFolderPickerDialog(act, driveClient, refreshDriveCard[0]);
                        }
                    });
                    TextView logoutBtn = makeMiniPillBtn(act, "退出登录", 0x26EF4444, 0x44F87171, 0xFFFCA5A5);
                    logoutBtn.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            driveClient.logoutAsync();
                            Toast.makeText(act, "已退出 Google Drive 授权", Toast.LENGTH_SHORT).show();
                            refreshDriveCard[0].run();
                        }
                    });
                    LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    lp1.rightMargin = dp(act, 8);
                    driveAuthBtnRow.addView(pickDirBtn, lp1);
                    driveAuthBtnRow.addView(logoutBtn, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                } else {
                    driveAccountTv.setText("尚未登录 Google Drive");
                    driveAccountTv.setTextColor(0xFFFDE68A);
                    driveFolderTv.setText("点击下方按钮授权 Google 账号，歌曲将上传至 CloudTune_Music 目录");
                    driveFolderTv.setTextColor(0xFF9CA3B8);
                    driveStatusCard.setBackground(UiKit.roundedBg(0x1AF59E0B, dp(act, 15), 0x44FBBF24, dp(act, 1)));

                    TextView oneTapLoginBtn = makeMiniPillBtn(act, "一键登录 Google 账号", 0xFF2563EB, 0x5593C5FD, Color.WHITE);
                    oneTapLoginBtn.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 10));
                    oneTapLoginBtn.setTextSize(13f);
                    oneTapLoginBtn.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            launchBrowserOAuthNow(act, driveClient, refreshDriveCard[0]);
                        }
                    });
                    driveAuthBtnRow.addView(oneTapLoginBtn, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            }
        };
        refreshDriveCard[0].run();

        // Rounded Switch: Conflict handling (Skip vs Overwrite)
        final boolean[] driveOverwrite = new boolean[]{driveClient.isOverwriteExisting()};
        LinearLayout driveConflictRow = makeSwitchRow(
                act,
                "云盘存在同名文件时覆盖",
                "关闭时自动跳过同名文件，开启后覆盖更新",
                driveOverwrite[0],
                0xFF2563EB,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        driveOverwrite[0] = isChecked;
                        driveClient.setOverwriteExisting(isChecked);
                    }
                }
        );
        drivePane.addView(driveConflictRow, cardMarginLp(act, 10));

        // Live Google Drive Resumable Progress Card (filename, completed/total, transfer speed & retry button)
        final LinearLayout driveProgCard = new LinearLayout(act);
        driveProgCard.setOrientation(LinearLayout.VERTICAL);
        driveProgCard.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        driveProgCard.setBackground(UiKit.roundedBg(0xFF182034, dp(act, 14), 0x4460A5FA, dp(act, 1)));
        driveProgCard.setVisibility(View.GONE);

        final TextView driveProgFileTv = new TextView(act);
        driveProgFileTv.setTextColor(Color.WHITE);
        driveProgFileTv.setTextSize(12.5f);
        driveProgFileTv.setTypeface(Typeface.DEFAULT_BOLD);
        driveProgFileTv.setSingleLine(true);
        driveProgFileTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        driveProgCard.addView(driveProgFileTv);

        final TextView driveProgMetaTv = new TextView(act);
        driveProgMetaTv.setTextColor(0xFF93C5FD);
        driveProgMetaTv.setTextSize(11.5f);
        driveProgMetaTv.setPadding(0, dp(act, 3), 0, dp(act, 6));
        driveProgCard.addView(driveProgMetaTv);

        final ProgressBar drivePb = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        drivePb.setMax(100);
        driveProgCard.addView(drivePb);

        final TextView driveLogTv = new TextView(act);
        driveLogTv.setTextColor(0xFFCBD5E1);
        driveLogTv.setTextSize(11f);
        driveLogTv.setPadding(0, dp(act, 6), 0, 0);
        driveLogTv.setVisibility(View.GONE);
        driveProgCard.addView(driveLogTv);

        final TextView driveRetryBtn = makeMiniPillBtn(act, "重试失败曲目", 0xFFEC4141, 0x55FF8A8A, Color.WHITE);
        driveRetryBtn.setVisibility(View.GONE);
        driveRetryBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.retryFailedDriveUploads();
            }
        });
        LinearLayout.LayoutParams drbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        drbLp.topMargin = dp(act, 8);
        driveProgCard.addView(driveRetryBtn, drbLp);
        drivePane.addView(driveProgCard, cardMarginLp(act, 10));

        // 3 Equal Full-Size Cards for Google Drive Direct Upload
        View driveByPlaylistCard = makeSheetActionCard(
                act, UiKit.IconView.MUSIC, 0xFFFBBF24, 0x24F59E0B,
                "按手机歌单批量直传 Google Drive",
                "挑选本机曲库里的任意歌单，整批流式分块直传至云盘对应子目录"
        );
        View driveByFilesCard = makeSheetActionCard(
                act, UiKit.IconView.UPLOAD, 0xFF60A5FA, 0x243B82F6,
                "选择音频文件上传云盘",
                "支持 FLAC / WAV / MP3 原文件断点续传"
        );
        View driveByFolderCard = makeSheetActionCard(
                act, UiKit.IconView.FOLDER, 0xFF34D399, 0x2410B981,
                "选择整个文件夹上传云盘",
                "保留原有目录结构，后台持续上传"
        );
        drivePane.addView(driveByPlaylistCard, cardMarginLp(act, 9));
        drivePane.addView(driveByFilesCard, cardMarginLp(act, 9));
        drivePane.addView(driveByFolderCard, cardMarginLp(act, 4));

        final Runnable warnNeedDriveAuth = new Runnable() {
            @Override public void run() {
                Toast.makeText(act, "请先点击上方「一键登录 Google 账号」完成授权", Toast.LENGTH_LONG).show();
            }
        };

        driveByPlaylistCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!driveClient.isAuthorized()) {
                    warnNeedDriveAuth.run();
                    return;
                }
                showDrivePlaylistPicker(act, library, driveOverwrite[0], host);
            }
        });
        driveByFilesCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!driveClient.isAuthorized()) {
                    warnNeedDriveAuth.run();
                    return;
                }
                host.onPickFilesForDriveUpload(driveOverwrite[0]);
            }
        });
        driveByFolderCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!driveClient.isAuthorized()) {
                    warnNeedDriveAuth.run();
                    return;
                }
                host.onPickFolderForDriveUpload(driveOverwrite[0]);
            }
        });

        // Live Drive progress binding
        final MusicService.DriveUploadListener driveListener = new MusicService.DriveUploadListener() {
            @Override
            public void onDriveUploadUpdated(boolean running, int percent, int doneCount, int totalCount,
                                             String currentFile, String speedText, String statusText,
                                             String details, int failedCount) {
                if (!running && (statusText == null || statusText.isEmpty())) return;
                driveProgCard.setVisibility(View.VISIBLE);
                driveProgFileTv.setText(running
                        ? ("当前：" + (currentFile == null || currentFile.isEmpty() ? "准备中..." : currentFile))
                        : "☁ Google Drive 传输结果");
                String meta = (totalCount > 0 ? ("已完成 " + doneCount + "/" + totalCount + " 首 · ") : "")
                        + statusText
                        + ((running && speedText != null && !speedText.isEmpty() && !statusText.contains(speedText))
                        ? (" · " + speedText) : "");
                driveProgMetaTv.setText(meta);
                driveProgMetaTv.setTextColor(running ? 0xFF93C5FD : (failedCount > 0 ? 0xFFFCA5A5 : 0xFF4ADE80));
                drivePb.setVisibility(running ? View.VISIBLE : View.GONE);
                drivePb.setProgress(percent);
                if (!running && details != null && !details.isEmpty()) {
                    driveLogTv.setText(details);
                    driveLogTv.setVisibility(View.VISIBLE);
                } else {
                    driveLogTv.setVisibility(View.GONE);
                }
                if (!running && failedCount > 0) {
                    driveRetryBtn.setText("重试失败曲目 (" + failedCount + " 首)");
                    driveRetryBtn.setVisibility(View.VISIBLE);
                } else {
                    driveRetryBtn.setVisibility(View.GONE);
                }
            }
        };
        MusicService.addDriveUploadListener(driveListener);
        MusicService curSvc = MusicService.getInstance();
        if (curSvc != null && (curSvc.isDriveUploadRunning() || !curSvc.getDriveStatus().isEmpty())) {
            driveListener.onDriveUploadUpdated(
                    curSvc.isDriveUploadRunning(), curSvc.getDrivePercent(),
                    curSvc.getDriveDoneCount(), curSvc.getDriveTotalCount(),
                    curSvc.getDriveCurrentFile(), curSvc.getDriveSpeedText(),
                    curSvc.getDriveStatus(), curSvc.getDriveDetails(), curSvc.getDriveFailedCount()
            );
        }

        // ==================== TAB 2: Upload to PC Pane ====================

        final LinearLayout connCard = new LinearLayout(act);
        connCard.setOrientation(LinearLayout.VERTICAL);
        connCard.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        connCard.setBackground(UiKit.roundedBg(0xFF1B2030, dp(act, 14), 0x26FFFFFF, dp(act, 1)));
        pcPane.addView(connCard, cardMarginLp(act, 10));

        final TextView connTitleTv = new TextView(act);
        connTitleTv.setText("正在检测电脑端在线状态...");
        connTitleTv.setTextColor(0xFF93C5FD);
        connTitleTv.setTextSize(13f);
        connTitleTv.setTypeface(Typeface.DEFAULT_BOLD);
        connCard.addView(connTitleTv);

        final TextView connHintTv = new TextView(act);
        connHintTv.setText("自动检测已保存地址与局域网电脑端");
        connHintTv.setTextColor(0xFF949CB2);
        connHintTv.setTextSize(11.5f);
        connHintTv.setPadding(0, dp(act, 3), 0, dp(act, 8));
        connCard.addView(connHintTv);

        LinearLayout urlRow = new LinearLayout(act);
        urlRow.setOrientation(LinearLayout.HORIZONTAL);
        urlRow.setGravity(Gravity.CENTER_VERTICAL);

        final EditText urlEt = new EditText(act);
        urlEt.setText(store.getServerUrl());
        urlEt.setTextColor(Color.WHITE);
        urlEt.setHint("http://192.168.x.x:8765");
        urlEt.setHintTextColor(0xFF6B7388);
        urlEt.setTextSize(12.5f);
        urlEt.setSingleLine(true);
        urlEt.setPadding(dp(act, 10), dp(act, 7), dp(act, 10), dp(act, 7));
        urlEt.setBackground(UiKit.roundedBg(0xFF111521, dp(act, 10), 0x22FFFFFF, dp(act, 1)));
        urlRow.addView(urlEt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView recheckBtn = makeMiniPillBtn(act, "重新检测", 0xFF283044, 0x2AFFFFFF, Color.WHITE);
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rcLp.leftMargin = dp(act, 8);
        urlRow.addView(recheckBtn, rcLp);
        connCard.addView(urlRow);

        final boolean[] pcOnline = new boolean[]{false};
        final Runnable probePcStatus = new Runnable() {
            @Override
            public void run() {
                final String savedUrl = urlEt.getText().toString().trim();
                connTitleTv.setText("正在检测电脑端连接...");
                connTitleTv.setTextColor(0xFF93C5FD);
                recheckBtn.setEnabled(false);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        String foundUrl = savedUrl;
                        String serverLabel = SyncManager.pingPcServer(savedUrl, 1800);
                        if (serverLabel == null) {
                            String discovered = SyncManager.discoverPcServer(2200);
                            if (discovered != null && !discovered.isEmpty()) {
                                String label2 = SyncManager.pingPcServer(discovered, 1800);
                                if (label2 != null) {
                                    foundUrl = discovered;
                                    serverLabel = label2;
                                }
                            }
                        }
                        final String finalUrl = foundUrl;
                        final String finalLabel = serverLabel;
                        act.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                recheckBtn.setEnabled(true);
                                if (finalLabel != null) {
                                    pcOnline[0] = true;
                                    urlEt.setText(finalUrl);
                                    store.setServerUrl(finalUrl);
                                    connTitleTv.setText("● 电脑已在线 · " + finalLabel);
                                    connTitleTv.setTextColor(0xFF4ADE80);
                                    connHintTv.setText("连接正常，可直接批量上传手机里的歌单、音频或整个文件夹");
                                    connCard.setBackground(UiKit.roundedBg(0x1810B981, dp(act, 14), 0x5534D399, dp(act, 1)));
                                } else {
                                    pcOnline[0] = false;
                                    connTitleTv.setText("● 电脑端暂未在线");
                                    connTitleTv.setTextColor(0xFFFBBF24);
                                    connHintTv.setText("引导：① 请在电脑启动「云韵音乐」；② 确认手机与电脑连接同一 Wi-Fi；③ 核对上方地址后点「重新检测」");
                                    connCard.setBackground(UiKit.roundedBg(0x1AF59E0B, dp(act, 14), 0x55FBBF24, dp(act, 1)));
                                }
                            }
                        });
                    }
                }, "CloudTune-PcProbe").start();
            }
        };
        recheckBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { probePcStatus.run(); }
        });

        // Rounded Switch replacing legacy red square CheckBox
        final boolean[] pcReplaceLower = new boolean[]{true};
        LinearLayout replaceSwitchRow = makeSwitchRow(
                act,
                "同名低音质自动升级",
                "上传无损版本时自动替换电脑端旧音质",
                true,
                0xFFEC4141,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        pcReplaceLower[0] = isChecked;
                    }
                }
        );
        pcPane.addView(replaceSwitchRow, cardMarginLp(act, 10));

        final ProgressBar pb = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setVisibility(View.GONE);
        pcPane.addView(pb);

        final TextView statusTv = new TextView(act);
        statusTv.setTextColor(0xFF60A5FA);
        statusTv.setTextSize(12.5f);
        statusTv.setPadding(0, dp(act, 4), 0, dp(act, 4));
        statusTv.setVisibility(View.GONE);
        pcPane.addView(statusTv);

        final TextView logTv = new TextView(act);
        logTv.setTextColor(0xFFD1D5DB);
        logTv.setTextSize(11.5f);
        logTv.setPadding(0, 0, 0, dp(act, 8));
        logTv.setVisibility(View.GONE);
        pcPane.addView(logTv);

        View byPlaylistCard = makeSheetActionCard(
                act, UiKit.IconView.MUSIC, 0xFFFBBF24, 0x24F59E0B,
                "按手机歌单批量上传",
                "直接挑选本机曲库里的一个歌单，整批推送到电脑曲库"
        );
        View byFilesCard = makeSheetActionCard(
                act, UiKit.IconView.UPLOAD, 0xFFFF5A5A, 0x26EC4141,
                "多选手机音频文件上传",
                "手动勾选 FLAC / WAV / MP3 / M4A，可预览大小并指定电脑歌单"
        );
        View byFolderCard = makeSheetActionCard(
                act, UiKit.IconView.FOLDER, 0xFF60A5FA, 0x243B82F6,
                "选择整个文件夹上传到电脑",
                "一次扫描整个目录的音频文件，批量流式传输不卡内存"
        );
        pcPane.addView(byPlaylistCard, cardMarginLp(act, 9));
        pcPane.addView(byFilesCard, cardMarginLp(act, 9));
        pcPane.addView(byFolderCard, cardMarginLp(act, 9));

        final TextView resyncBtn = new TextView(act);
        resyncBtn.setText("立即把升级后的曲库同步回手机");
        resyncBtn.setTextColor(Color.WHITE);
        resyncBtn.setTextSize(13.5f);
        resyncBtn.setTypeface(Typeface.DEFAULT_BOLD);
        resyncBtn.setGravity(Gravity.CENTER);
        resyncBtn.setPadding(dp(act, 14), dp(act, 11), dp(act, 14), dp(act, 11));
        resyncBtn.setBackground(UiKit.gradientBg(0xFF1F7A4C, 0xFF155E3A, dp(act, 14), GradientDrawable.Orientation.TL_BR, 0x444ADE80, dp(act, 1)));
        resyncBtn.setVisibility(View.GONE);
        resyncBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                host.onOpenSyncAfterUpload();
            }
        });
        pcPane.addView(resyncBtn, cardMarginLp(act, 4));

        host.bindUploadProgressViews(pb, statusTv, logTv, byFilesCard, resyncBtn);

        MusicService upSvc = MusicService.getInstance();
        if (upSvc != null && upSvc.isUploadRunning()) {
            pb.setVisibility(View.VISIBLE);
            pb.setProgress(upSvc.getUploadPercent());
            statusTv.setVisibility(View.VISIBLE);
            statusTv.setText(upSvc.getUploadStatus());
        } else if (upSvc != null && !upSvc.getUploadDetails().isEmpty()) {
            statusTv.setVisibility(View.VISIBLE);
            statusTv.setText(upSvc.getUploadStatus());
            logTv.setText(upSvc.getUploadDetails());
            logTv.setVisibility(View.VISIBLE);
            if (upSvc.isUploadHasChanges()) resyncBtn.setVisibility(View.VISIBLE);
        }

        final Runnable warnIfOffline = new Runnable() {
            @Override public void run() {
                Toast.makeText(act, "电脑端当前未在线，请先在电脑打开云韵音乐并确保同一 Wi-Fi，再点「重新检测」", Toast.LENGTH_LONG).show();
            }
        };

        byPlaylistCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String url = urlEt.getText().toString().trim();
                if (url.isEmpty() || !pcOnline[0]) {
                    warnIfOffline.run();
                    return;
                }
                store.setServerUrl(url);
                showPlaylistUploadPicker(act, library, url, pcReplaceLower[0], dlgRef[0], host);
            }
        });
        byFilesCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = urlEt.getText().toString().trim();
                if (url.isEmpty() || !pcOnline[0]) {
                    warnIfOffline.run();
                    return;
                }
                store.setServerUrl(url);
                host.onPickFilesForPcUpload(url, "本机上传", pcReplaceLower[0]);
            }
        });
        byFolderCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = urlEt.getText().toString().trim();
                if (url.isEmpty() || !pcOnline[0]) {
                    warnIfOffline.run();
                    return;
                }
                store.setServerUrl(url);
                host.onPickFolderForPcUpload(url, "本机上传", pcReplaceLower[0]);
            }
        });

        // Dual-Tab switching logic
        final boolean[] pcProbed = new boolean[]{false};
        final Runnable[] selectTab = new Runnable[1];
        final boolean[] isDriveTab = new boolean[]{true};
        selectTab[0] = new Runnable() {
            @Override
            public void run() {
                boolean d = isDriveTab[0];
                drivePane.setVisibility(d ? View.VISIBLE : View.GONE);
                pcPane.setVisibility(d ? View.GONE : View.VISIBLE);

                tabDrive.setTextColor(d ? Color.WHITE : 0xFF8C94AA);
                tabDrive.setBackground(d
                        ? UiKit.gradientBg(0xFF2563EB, 0xFF1D4ED8, dp(act, 11), GradientDrawable.Orientation.TL_BR, 0x5593C5FD, dp(act, 1))
                        : null);
                tabPc.setTextColor(!d ? Color.WHITE : 0xFF8C94AA);
                tabPc.setBackground(!d
                        ? UiKit.gradientBg(0xFFEC4141, 0xFFB81919, dp(act, 11), GradientDrawable.Orientation.TL_BR, 0x55FF8A8A, dp(act, 1))
                        : null);

                if (!d && !pcProbed[0]) {
                    pcProbed[0] = true;
                    probePcStatus.run();
                }
            }
        };

        tabDrive.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                isDriveTab[0] = true;
                selectTab[0].run();
            }
        });
        tabPc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                isDriveTab[0] = false;
                selectTab[0].run();
            }
        });
        selectTab[0].run();

        GoogleDriveClient.setAuthStateListener(new GoogleDriveClient.AuthStateListener() {
            @Override public void onAuthSuccess(String accountEmail) {
                refreshDriveCard[0].run();
            }
            @Override public void onAuthError(String message) {
                refreshDriveCard[0].run();
            }
        });

        dlgRef[0] = createBottomSheetDialog(act, uploadRoot);
        uploadDlgRef[0] = dlgRef[0];
        Window upWin = dlgRef[0].getWindow();
        if (upWin != null) {
            int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.86f);
            int swDp = act.getResources().getConfiguration().screenWidthDp;
            int dialogW = swDp >= 640 ? dp(act, 520) : WindowManager.LayoutParams.MATCH_PARENT;
            upWin.setLayout(dialogW, maxH);
        }
        dlgRef[0].setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface dialog) {
                MusicService.removeDriveUploadListener(driveListener);
                GoogleDriveClient.setAuthStateListener(null);
            }
        });
        dlgRef[0].show();
    }

    // ==================== Google Drive Zero-Config PKCE Auth & Folder Picker ====================

    private static void launchBrowserOAuthNow(
            final Activity act,
            final GoogleDriveClient client,
            final Runnable onUpdated
    ) {
        Toast.makeText(act, "正在打开系统浏览器登录 Google 账号，授权后自动返回...", Toast.LENGTH_LONG).show();
        client.startMobileBrowserOAuth(act, new GoogleDriveClient.OAuthCallback() {
            @Override
            public void onSuccess(String accountEmail) {
                if (onUpdated != null) onUpdated.run();
            }

            @Override
            public void onError(String message) {
                Toast.makeText(act, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private static void showDriveFolderPickerDialog(
            final Activity act,
            final GoogleDriveClient client,
            final Runnable onPicked
    ) {
        final String[] curParentId = new String[]{"root"};
        final String[] curParentName = new String[]{"我的云端硬盘"};

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 8));
        box.setBackgroundColor(0xFF141824);

        final TextView pathTv = new TextView(act);
        pathTv.setText("当前位置：我的云端硬盘");
        pathTv.setTextColor(0xFF93C5FD);
        pathTv.setTextSize(12.5f);
        pathTv.setTypeface(Typeface.DEFAULT_BOLD);
        pathTv.setPadding(0, 0, 0, dp(act, 8));
        box.addView(pathTv);

        NestedScrollView listScroll = makeNestedScroll(act);
        final LinearLayout listBox = new LinearLayout(act);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listBox);
        box.addView(listScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 240)));

        final Dialog dlg = createCustomBottomSheet(act, "选择 Google Drive 目标目录", null, box, "选定当前目录", new Runnable() {
            @Override public void run() {
                client.setTargetFolder("root".equals(curParentId[0]) ? "" : curParentId[0], curParentName[0]);
                Toast.makeText(act, "已设置上传目标目录：" + curParentName[0], Toast.LENGTH_SHORT).show();
                if (onPicked != null) onPicked.run();
            }
        });

        final Runnable[] loadFolders = new Runnable[1];
        loadFolders[0] = new Runnable() {
            @Override
            public void run() {
                listBox.removeAllViews();
                TextView loading = new TextView(act);
                loading.setText("正在加载 Google Drive 文件夹...");
                loading.setTextColor(0xFF949CB2);
                loading.setPadding(dp(act, 6), dp(act, 12), dp(act, 6), dp(act, 12));
                listBox.addView(loading);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final List<GoogleDriveClient.DriveFolder> folders = client.listFoldersInParent(curParentId[0]);
                            act.runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    listBox.removeAllViews();
                                    if (!"root".equals(curParentId[0])) {
                                        TextView upBtn = makeMiniPillBtn(act, "← 返回我的云端硬盘根目录", 0xFF1F2638, 0x26FFFFFF, 0xFF93C5FD);
                                        upBtn.setOnClickListener(new View.OnClickListener() {
                                            @Override public void onClick(View v) {
                                                curParentId[0] = "root";
                                                curParentName[0] = "我的云端硬盘";
                                                pathTv.setText("当前位置：" + curParentName[0]);
                                                loadFolders[0].run();
                                            }
                                        });
                                        listBox.addView(upBtn, cardMarginLp(act, 6));
                                    }
                                    if (folders.isEmpty()) {
                                        TextView emp = new TextView(act);
                                        emp.setText("此目录下没有子文件夹，可直接点下方「选定当前目录」");
                                        emp.setTextColor(0xFF949CB2);
                                        emp.setTextSize(12f);
                                        emp.setPadding(dp(act, 4), dp(act, 12), dp(act, 4), dp(act, 12));
                                        listBox.addView(emp);
                                    }
                                    for (final GoogleDriveClient.DriveFolder f : folders) {
                                        LinearLayout row = new LinearLayout(act);
                                        row.setOrientation(LinearLayout.HORIZONTAL);
                                        row.setGravity(Gravity.CENTER_VERTICAL);
                                        row.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
                                        row.setBackground(UiKit.roundedBg(0xFF1B2030, dp(act, 11), 0x1EFFFFFF, dp(act, 1)));

                                        TextView tv = new TextView(act);
                                        tv.setText("📁  " + f.name);
                                        tv.setTextColor(Color.WHITE);
                                        tv.setTextSize(13.5f);
                                        tv.setSingleLine(true);
                                        tv.setEllipsize(TextUtils.TruncateAt.END);
                                        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                                        TextView useBtn = makeMiniPillBtn(act, "选择", 0xFF2563EB, 0x4493C5FD, Color.WHITE);
                                        useBtn.setOnClickListener(new View.OnClickListener() {
                                            @Override public void onClick(View v) {
                                                client.setTargetFolder(f.id, f.name);
                                                Toast.makeText(act, "已切换云盘目标目录：" + f.name, Toast.LENGTH_SHORT).show();
                                                dlg.dismiss();
                                                if (onPicked != null) onPicked.run();
                                            }
                                        });
                                        row.addView(useBtn);

                                        row.setOnClickListener(new View.OnClickListener() {
                                            @Override public void onClick(View v) {
                                                curParentId[0] = f.id;
                                                curParentName[0] = f.name;
                                                pathTv.setText("当前位置：" + curParentName[0]);
                                                loadFolders[0].run();
                                            }
                                        });
                                        listBox.addView(row, cardMarginLp(act, 6));
                                    }
                                }
                            });
                        } catch (final Exception ex) {
                            act.runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    listBox.removeAllViews();
                                    TextView err = new TextView(act);
                                    err.setText("加载目录失败：" + ex.getMessage());
                                    err.setTextColor(0xFFFCA5A5);
                                    listBox.addView(err);
                                }
                            });
                        }
                    }
                }, "CloudTune-ListDriveDirs").start();
            }
        };

        dlg.show();
        loadFolders[0].run();
    }

    private static void showDrivePlaylistPicker(
            final Activity act,
            final LocalStore.LibraryData library,
            final boolean overwriteExisting,
            final UploadHost host
    ) {
        if (library == null || library.playlists.isEmpty()) {
            Toast.makeText(act, "当前还没有歌单，请先导入本地音乐或使用「多选手机音频文件直传」", Toast.LENGTH_LONG).show();
            return;
        }
        final List<Models.Playlist> candidates = new ArrayList<>();
        final List<List<GoogleDriveClient.DriveUploadItem>> itemsPerPl = new ArrayList<>();
        final List<String> labels = new ArrayList<>();

        for (Models.Playlist pl : library.playlists) {
            List<GoogleDriveClient.DriveUploadItem> list = new ArrayList<>();
            for (Models.Track t : library.tracks) {
                if (t.playlistIds.contains(pl.id) && t.localAudioPath != null && !t.localAudioPath.isEmpty()) {
                    Uri u = t.localAudioPath.startsWith("content://")
                            ? Uri.parse(t.localAudioPath)
                            : Uri.fromFile(new File(t.localAudioPath));
                    if (!t.localAudioPath.startsWith("content://")) {
                        File f = new File(t.localAudioPath);
                        if (!f.exists() || f.length() <= 0) continue;
                    }
                    String fname = (t.fileName != null && !t.fileName.isEmpty()) ? t.fileName : (t.title + ".flac");
                    list.add(new GoogleDriveClient.DriveUploadItem(u, fname, pl.name, t.fileSize));
                }
            }
            if (!list.isEmpty()) {
                candidates.add(pl);
                itemsPerPl.add(list);
                labels.add(pl.name + "  (" + list.size() + " 首)");
            }
        }
        if (candidates.isEmpty()) {
            Toast.makeText(act, "歌单内暂无可上传的本地音频文件", Toast.LENGTH_SHORT).show();
            return;
        }
        List<SheetAction> acts = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            final Models.Playlist pl = candidates.get(i);
            final List<GoogleDriveClient.DriveUploadItem> upItems = itemsPerPl.get(i);
            acts.add(new SheetAction(UiKit.IconView.QUEUE, 0xFF60A5FA, pl.name, upItems.size() + " 首", new Runnable() {
                @Override public void run() {
                    host.onUploadPlaylistToDrive(pl, upItems, overwriteExisting);
                }
            }));
        }
        showActionMenuBottomSheet(act, "选择直传 Google Drive 的歌单", null, acts);
    }

    private static void showPlaylistUploadPicker(
            final Activity act,
            final LocalStore.LibraryData library,
            final String url,
            final boolean replaceLower,
            final Dialog parentSheet,
            final UploadHost host
    ) {
        if (library == null || library.playlists.isEmpty()) {
            Toast.makeText(act, "当前还没有可上传的歌单，请先导入本地音乐或改用「多选音频文件上传」", Toast.LENGTH_LONG).show();
            return;
        }
        final List<Models.Playlist> candidates = new ArrayList<>();
        final List<List<Uri>> urisPerPl = new ArrayList<>();
        final List<String> labels = new ArrayList<>();

        for (Models.Playlist pl : library.playlists) {
            List<Uri> uris = new ArrayList<>();
            for (Models.Track t : library.tracks) {
                if (t.playlistIds.contains(pl.id) && t.localAudioPath != null && !t.localAudioPath.isEmpty()) {
                    if (t.localAudioPath.startsWith("content://")) {
                        uris.add(Uri.parse(t.localAudioPath));
                    } else {
                        File f = new File(t.localAudioPath);
                        if (f.exists() && f.length() > 0) uris.add(Uri.fromFile(f));
                    }
                }
            }
            if (!uris.isEmpty()) {
                candidates.add(pl);
                urisPerPl.add(uris);
                labels.add(pl.name + "  (" + uris.size() + " 首)");
            }
        }
        if (candidates.isEmpty()) {
            Toast.makeText(act, "歌单内暂无可上传的本地音频文件", Toast.LENGTH_SHORT).show();
            return;
        }
        List<SheetAction> acts = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            final Models.Playlist pl = candidates.get(i);
            final List<Uri> upUris = urisPerPl.get(i);
            acts.add(new SheetAction(UiKit.IconView.QUEUE, 0xFFFF7A7A, pl.name, upUris.size() + " 首", new Runnable() {
                @Override public void run() {
                    if (parentSheet != null) parentSheet.dismiss();
                    host.onUploadPlaylistToPc(url, pl, upUris, replaceLower);
                }
            }));
        }
        showActionMenuBottomSheet(act, "选择要上传到电脑的歌单", null, acts);
    }

    // ==================== 3. Settings & Personalization Sheet ====================

    private static TextView makeSettingsGroupHeader(Context ctx, String label, int topMarginDp) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(0xFF94A3B8);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(ctx, 4), dp(ctx, topMarginDp), dp(ctx, 4), dp(ctx, 8));
        return tv;
    }

    public static void showSettingsAndLibrarySheet(
            final Activity act,
            final LocalStore store,
            final LocalStore.LibraryData library,
            final SettingsHost host
    ) {
        if (act == null || store == null) return;

        final UiKit.ThemeColors tc = UiKit.resolveTheme(store.getEffectiveThemeKey(), null, null);
        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout sheetRoot = new LinearLayout(act);
        sheetRoot.setOrientation(LinearLayout.VERTICAL);
        sheetRoot.setBackground(topRoundedSheetBg(act, 0xFF141824));

        // Pinned sticky header bar with clear top-right close button (never scrolls out of view)
        sheetRoot.addView(makeStickySheetHeader(act, "设置", null, new Runnable() {
            @Override public void run() {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
            }
        }));

        NestedScrollView sv = makeNestedScroll(act);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 8), dp(act, 18), dp(act, 24));
        sv.addView(box);
        sheetRoot.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- Language / 语言 Switch ----
        LinearLayout langCard = new LinearLayout(act);
        langCard.setOrientation(LinearLayout.HORIZONTAL);
        langCard.setGravity(Gravity.CENTER_VERTICAL);
        langCard.setPadding(dp(act, 14), dp(act, 11), dp(act, 14), dp(act, 11));
        langCard.setBackground(UiKit.roundedBg(0xFF1B2030, dp(act, 14), 0x1EFFFFFF, dp(act, 1)));

        TextView langTitle = new TextView(act);
        langTitle.setText("语言 / Language");
        langTitle.setTextColor(0xFFFFFFFF);
        langTitle.setTextSize(14f);
        langTitle.setTypeface(Typeface.DEFAULT_BOLD);
        langCard.addView(langTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final boolean isEnNow = AppI18n.isEnglish();
        TextView zhBtn = new TextView(act);
        zhBtn.setText("中文");
        zhBtn.setTextSize(12.5f);
        zhBtn.setTypeface(Typeface.DEFAULT_BOLD);
        zhBtn.setTextColor(!isEnNow ? 0xFFFFFFFF : 0xFF94A3B8);
        zhBtn.setPadding(dp(act, 14), dp(act, 6), dp(act, 14), dp(act, 6));
        zhBtn.setBackground(UiKit.roundedBg(!isEnNow ? tc.accent : 0x18FFFFFF, dp(act, 10), 0, 0));
        UiKit.attachBounce(zhBtn);
        zhBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!AppI18n.isEnglish()) return;
                store.setAppLanguage("zh");
                AppI18n.setLang(act, "zh");
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                act.recreate();
            }
        });

        TextView enBtn = new TextView(act);
        enBtn.setText("English");
        enBtn.setTextSize(12.5f);
        enBtn.setTypeface(Typeface.DEFAULT_BOLD);
        enBtn.setTextColor(isEnNow ? 0xFFFFFFFF : 0xFF94A3B8);
        enBtn.setPadding(dp(act, 14), dp(act, 6), dp(act, 14), dp(act, 6));
        enBtn.setBackground(UiKit.roundedBg(isEnNow ? tc.accent : 0x18FFFFFF, dp(act, 10), 0, 0));
        UiKit.attachBounce(enBtn);
        enBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (AppI18n.isEnglish()) return;
                store.setAppLanguage("en");
                AppI18n.setLang(act, "en");
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                act.recreate();
            }
        });

        LinearLayout.LayoutParams zhLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        zhLp.rightMargin = dp(act, 6);
        langCard.addView(zhBtn, zhLp);
        langCard.addView(enBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(langCard, cardMarginLp(act, 10));

        // ---- Group 1: 外观与个性化 ----
        box.addView(makeSettingsGroupHeader(act, "外观与个性化", 6));

        String appearanceSummary = UiKit.getUiStylePresetLabel(store.getUiStylePreset())
                + " · " + UiKit.getThemePresetLabel(store.getEffectiveThemeKey())
                + " · " + UiKit.getPlayerStyleLabel(store.getPlayerStyle());
        View appearanceCard = makeSheetActionCard(
                act, UiKit.IconView.IMAGE, tc.bright, tc.pillFill,
                "风格模板与个性化外观",
                appearanceSummary
        );
        appearanceCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                showAppearanceSheet(act, store, host);
            }
        });
        box.addView(appearanceCard, cardMarginLp(act, 8));

        box.addView(makeSwitchRow(
                act,
                "列表显示音质与词标",
                "关闭后歌曲列表仅显示封面、歌名与歌手",
                store.isShowListBadges(),
                tc.accent,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        store.setShowListBadges(isChecked);
                        if (host != null) host.onAppearanceChanged();
                    }
                }
        ), cardMarginLp(act, 6));

        // ---- Group 2: 播放与音质 ----
        box.addView(makeSettingsGroupHeader(act, "播放与音质", 12));

        View eqItem = makeSheetActionCard(
                act, UiKit.IconView.EQUALIZER, 0xFFFDE047, 0x24EAB308,
                "均衡器",
                "音效预设与十段频响微调"
        );
        eqItem.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (host != null) host.onOpenEqualizer();
            }
        });
        box.addView(eqItem, cardMarginLp(act, 8));

        View audioOutItem = makeSheetActionCard(
                act, UiKit.IconView.SETTINGS, 0xFF60A5FA, 0x243B82F6,
                "音质与输出",
                "输出模式、淡入淡出与音量均衡"
        );
        audioOutItem.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (host != null) host.onOpenAudioOutput();
            }
        });
        box.addView(audioOutItem, cardMarginLp(act, 8));

        View carItem = makeSheetActionCard(
                act, UiKit.IconView.CAR, 0xFFFF5A5A, 0x26EC4141,
                "驾车模式",
                "超大歌词与大按钮盲操"
        );
        carItem.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (host != null) host.onOpenCarMode();
            }
        });
        box.addView(carItem, cardMarginLp(act, 8));

        box.addView(makeSwitchRow(
                act,
                "无损原文件直传",
                "同步高解析音乐时不压缩转码",
                store.isAudiophilePassthrough(),
                0xFFF59E0B,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        store.setAudiophilePassthrough(isChecked);
                    }
                }
        ), cardMarginLp(act, 6));

        // ---- Group 3: 云盘与传歌 ----
        box.addView(makeSettingsGroupHeader(act, "云盘与传歌", 12));

        View uploadItem = makeSheetActionCard(
                act, UiKit.IconView.UPLOAD, 0xFFFF5A5A, 0x26EC4141,
                "云盘备份与传歌",
                "上传歌曲至 Google Drive 或电脑"
        );
        uploadItem.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (host != null) host.onOpenUploadSheet();
            }
        });
        box.addView(uploadItem, cardMarginLp(act, 8));

        View syncItem = makeSheetActionCard(
                act, UiKit.IconView.SYNC, 0xFF60A5FA, 0x243B82F6,
                "无线同步曲库",
                "上次同步：" + store.getLastSyncTime()
        );
        syncItem.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (host != null) host.onOpenSyncSheet();
            }
        });
        box.addView(syncItem, cardMarginLp(act, 6));

        // ---- Group 4: 曲库整理 ----
        box.addView(makeSettingsGroupHeader(act, "曲库整理", 12));

        int totalTracks = library != null ? library.tracks.size() : 0;
        Set<String> artists = new HashSet<>();
        Set<String> albums = new HashSet<>();
        if (library != null) {
            for (Models.Track t : library.tracks) {
                if (t.artist != null && !t.artist.trim().isEmpty()) artists.add(t.artist.trim().toLowerCase(Locale.ROOT));
                if (t.album != null && !t.album.trim().isEmpty()) albums.add(t.album.trim().toLowerCase(Locale.ROOT));
            }
        }
        long thumbBytes = CoverCacheManager.getInstance(act).getThumbCacheBytes();
        String thumbSizeStr = String.format(Locale.US, "%.1f MB", thumbBytes / (1024.0 * 1024.0));

        LinearLayout statsCard = new LinearLayout(act);
        statsCard.setOrientation(LinearLayout.VERTICAL);
        statsCard.setPadding(dp(act, 14), dp(act, 11), dp(act, 14), dp(act, 11));
        statsCard.setBackground(UiKit.roundedBg(0xFF1B2030, dp(act, 14), 0x1EFFFFFF, dp(act, 1)));

        TextView stBody = new TextView(act);
        stBody.setText(String.format(Locale.US,
                "共 %d 首歌曲 · %d 个歌单 · %d 位歌手 · %d 张专辑\n封面缓存：%s",
                totalTracks,
                library != null ? library.playlists.size() : 0,
                artists.size(), albums.size(),
                thumbSizeStr
        ));
        stBody.setTextColor(0xFFCBD5E1);
        stBody.setTextSize(12.5f);
        stBody.setLineSpacing(dp(act, 2.5f), 1.12f);
        statsCard.addView(stBody);
        box.addView(statsCard, cardMarginLp(act, 8));

        View importFolderItem = makeSheetActionCard(
                act, UiKit.IconView.FOLDER, 0xFF10B981, 0x2410B981,
                "导入手机文件夹",
                "扫描本地文件夹加入曲库"
        );
        importFolderItem.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (host != null) host.onImportLocalFolder();
            }
        });
        box.addView(importFolderItem, cardMarginLp(act, 8));

        box.addView(makeSwitchRow(
                act,
                "自动补全封面与歌词",
                "后台静默匹配缺失的封面和歌词",
                store.isOnlineEnrich(),
                0xFF10B981,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        store.setOnlineEnrich(isChecked);
                    }
                }
        ), cardMarginLp(act, 8));

        View catVisItem = makeSheetActionCard(
                act, UiKit.IconView.SLIDERS, 0xFFA78BFA, 0x248B5CF6,
                "首页分类显示",
                "自由勾选想看的曲库分类"
        );
        catVisItem.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showCategoryVisibilityDialog(act, store, host);
            }
        });
        box.addView(catVisItem, cardMarginLp(act, 8));

        View clearCacheItem = makeSheetActionCard(
                act, UiKit.IconView.IMAGE, 0xFF60A5FA, 0x243B82F6,
                "清理封面缓存",
                "重新加载本地专辑封面"
        );
        clearCacheItem.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int cleared = CoverCacheManager.getInstance(act).clearAllCaches();
                Toast.makeText(act, AppI18n.t("已清理 " + cleared + " 条封面缓存"), Toast.LENGTH_SHORT).show();
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (host != null) host.onCachesCleared();
            }
        });
        box.addView(clearCacheItem, cardMarginLp(act, 4));

        dlgRef[0] = createBottomSheetDialog(act, sheetRoot);
        Window win = dlgRef[0].getWindow();
        if (win != null) {
            int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.84f);
            int swDp = act.getResources().getConfiguration().screenWidthDp;
            int dialogW = swDp >= 640 ? dp(act, 520) : WindowManager.LayoutParams.MATCH_PARENT;
            win.setLayout(dialogW, maxH);
        }
        dlgRef[0].show();
    }

    /**
     * Interactive "外观与个性化" BottomSheet:
     * - 3 Mainstream Style Presets (流体极简 Apple Music / 暗黑效率 Spotify / 发烧专业)
     * - 5 Theme color swatches + independent "跟随封面自动取色" Switch
     * - 3 Player page styles (大气圆角封面 / 经典黑胶 / 纯粹歌词)
     * - 3 Player background modes (封面模糊 / 纯净深黑 / 自定义壁纸 + dimness slider)
     * - Clean song list badge toggle
     */
    public static void showAppearanceSheet(
            final Activity act,
            final LocalStore store,
            final SettingsHost host
    ) {
        if (act == null || store == null) return;

        final Dialog[] dlgRef = new Dialog[1];
        final boolean[] syncingUi = new boolean[]{false};

        LinearLayout sheetRoot = new LinearLayout(act);
        sheetRoot.setOrientation(LinearLayout.VERTICAL);
        sheetRoot.setBackground(topRoundedSheetBg(act, 0xFF141824));

        // Pinned sticky header bar with clear top-right close button (never scrolls away)
        sheetRoot.addView(makeStickySheetHeader(
                act,
                "外观与个性化",
                "一键切换整套风格，也能自由微调配色与播放页",
                new Runnable() {
                    @Override public void run() {
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                    }
                }
        ));

        NestedScrollView sv = makeNestedScroll(act);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 26));
        sv.addView(box);
        sheetRoot.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- 0. 风格模板一键切 (3 mainstream presets) ----
        final String[] presetKeys = new String[]{
                LocalStore.STYLE_FLUID_MINIMAL,
                LocalStore.STYLE_SPOTIFY_DARK,
                LocalStore.STYLE_AUDIOPHILE_PRO
        };
        final String[] presetTitles = new String[]{
                "流体极简",
                "暗黑效率",
                "发烧专业"
        };
        final String[] presetSubs = new String[]{
                "封面氛围光 · 通透无框 · 极简列表",
                "纯深灰黑底 · 高对比强调 · 紧凑列表",
                "黑胶唱片 · 展开无损码率与音频链路"
        };
        final LinearLayout[] presetCards = new LinearLayout[presetKeys.length];
        final TextView[] presetTitleTvs = new TextView[presetKeys.length];
        final TextView[] presetBadgeTvs = new TextView[presetKeys.length];

        // ---- 1. 5 套主题色 + 独立「跟随封面自动取色」开关 ----
        final String[] themeKeys = new String[]{
                LocalStore.THEME_CRIMSON, LocalStore.THEME_BLACK_GOLD, LocalStore.THEME_OCEAN_BLUE,
                LocalStore.THEME_FOREST_GREEN, LocalStore.THEME_PURE_WHITE
        };
        final String[] themeNames = new String[]{
                "暗夜红", "黑金", "深海蓝", "森林绿", "极简白"
        };
        final int[] swatchColors = new int[]{
                0xFFEC4141, 0xFFD4AF37, 0xFF3B82F6, 0xFF1DB954, 0xFFF1F5F9
        };
        final LinearLayout[] themeCells = new LinearLayout[themeKeys.length];
        final TextView[] themeTexts = new TextView[themeKeys.length];
        final Switch[] dynamicSwitchRef = new Switch[1];

        // ---- 2. 播放页样式 (3 pills) ----
        final String[] styleKeys = new String[]{
                LocalStore.PLAYER_STYLE_COVER, LocalStore.PLAYER_STYLE_VINYL, LocalStore.PLAYER_STYLE_LYRICS
        };
        final String[] styleNames = new String[]{"大气封面", "经典黑胶", "纯粹歌词"};
        final TextView[] stylePills = new TextView[styleKeys.length];

        // ---- 3. 播放页背景 (3 pills + wallpaper button + dim slider) ----
        final String[] bgKeys = new String[]{
                LocalStore.PLAYER_BG_BLUR, LocalStore.PLAYER_BG_DARK, LocalStore.PLAYER_BG_WALLPAPER
        };
        final String[] bgNames = new String[]{"封面模糊", "纯净深黑", "相册壁纸"};
        final TextView[] bgPills = new TextView[bgKeys.length];
        final LinearLayout[] wallpaperRowRef = new LinearLayout[1];
        final LinearLayout[] dimCardRef = new LinearLayout[1];
        final SeekBar[] dimSeekRef = new SeekBar[1];
        final TextView[] dimValRef = new TextView[1];
        final Switch[] badgeSwitchRef = new Switch[1];

        final Runnable refreshVisuals = new Runnable() {
            @Override
            public void run() {
                syncingUi[0] = true;
                String curPreset = store.getUiStylePreset();
                String curTheme = store.getThemePreset();
                boolean dynOn = store.isDynamicCoverAccent();
                UiKit.ThemeColors tc = UiKit.resolveTheme(store.getEffectiveThemeKey(), null, null);
                int hiStroke = tc.softBorder;
                int hiFill = tc.pillFill;

                for (int i = 0; i < presetKeys.length; i++) {
                    boolean on = presetKeys[i].equals(curPreset);
                    if (presetCards[i] != null) {
                        presetCards[i].setBackground(on
                                ? UiKit.roundedBg(hiFill, dp(act, 14), hiStroke, dp(act, 1.3f))
                                : UiKit.roundedBg(0xFF1B2030, dp(act, 14), 0x1AFFFFFF, dp(act, 1)));
                    }
                    if (presetTitleTvs[i] != null) {
                        presetTitleTvs[i].setTextColor(on ? Color.WHITE : 0xFFE2E8F0);
                    }
                    if (presetBadgeTvs[i] != null) {
                        presetBadgeTvs[i].setText(on ? "使用中" : "切换");
                        presetBadgeTvs[i].setTextColor(on ? tc.onAccentText : 0xFF94A3B8);
                        presetBadgeTvs[i].setBackground(on
                                ? UiKit.roundedBg(tc.accent, dp(act, 10), 0, 0)
                                : UiKit.roundedBg(0x16FFFFFF, dp(act, 10), 0, 0));
                    }
                }

                for (int i = 0; i < themeKeys.length; i++) {
                    boolean on = !dynOn && themeKeys[i].equals(curTheme);
                    if (themeCells[i] != null) {
                        themeCells[i].setBackground(on
                                ? UiKit.roundedBg(hiFill, dp(act, 12), hiStroke, dp(act, 1.3f))
                                : UiKit.roundedBg(0xFF1B2030, dp(act, 12), 0x1AFFFFFF, dp(act, 1)));
                        themeCells[i].setAlpha(dynOn ? 0.55f : 1f);
                    }
                    if (themeTexts[i] != null) {
                        themeTexts[i].setTextColor(on ? Color.WHITE : 0xFFCBD5E1);
                        themeTexts[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    }
                }
                if (dynamicSwitchRef[0] != null) {
                    dynamicSwitchRef[0].setChecked(dynOn);
                    styleRoundedSwitch(dynamicSwitchRef[0], tc.accent);
                }

                String curStyle = store.getPlayerStyle();
                for (int i = 0; i < styleKeys.length; i++) {
                    boolean on = styleKeys[i].equals(curStyle);
                    if (stylePills[i] != null) {
                        stylePills[i].setBackground(on
                                ? UiKit.roundedBg(tc.accent, dp(act, 12), 0, 0)
                                : UiKit.roundedBg(0xFF1B2030, dp(act, 12), 0x1AFFFFFF, dp(act, 1)));
                        stylePills[i].setTextColor(on ? tc.onAccentText : 0xFFCBD5E1);
                    }
                }

                String curBg = store.getPlayerBgMode();
                for (int i = 0; i < bgKeys.length; i++) {
                    boolean on = bgKeys[i].equals(curBg);
                    if (bgPills[i] != null) {
                        bgPills[i].setBackground(on
                                ? UiKit.roundedBg(tc.accent, dp(act, 12), 0, 0)
                                : UiKit.roundedBg(0xFF1B2030, dp(act, 12), 0x1AFFFFFF, dp(act, 1)));
                        bgPills[i].setTextColor(on ? tc.onAccentText : 0xFFCBD5E1);
                    }
                }

                if (wallpaperRowRef[0] != null) {
                    wallpaperRowRef[0].setVisibility(LocalStore.PLAYER_BG_WALLPAPER.equals(curBg) ? View.VISIBLE : View.GONE);
                }
                if (dimCardRef[0] != null) {
                    dimCardRef[0].setVisibility(LocalStore.PLAYER_BG_DARK.equals(curBg) ? View.GONE : View.VISIBLE);
                }
                if (dimSeekRef[0] != null) {
                    dimSeekRef[0].setProgress(store.getPlayerBgDim() - 25);
                    UiKit.styleSeekBar(act, dimSeekRef[0], tc.accent, tc.bright, 4, 14);
                }
                if (dimValRef[0] != null) {
                    dimValRef[0].setText(store.getPlayerBgDim() + "%");
                }
                if (badgeSwitchRef[0] != null) {
                    badgeSwitchRef[0].setChecked(store.isShowListBadges());
                    styleRoundedSwitch(badgeSwitchRef[0], tc.accent);
                }
                syncingUi[0] = false;
            }
        };

        // Build 3 Mainstream Style Preset Cards
        box.addView(makeSettingsGroupHeader(act, "风格模板", 2));
        for (int i = 0; i < presetKeys.length; i++) {
            final int idx = i;
            LinearLayout card = new LinearLayout(act);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(act, 14), dp(act, 11), dp(act, 12), dp(act, 11));
            UiKit.attachBounce(card);

            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView tTv = new TextView(act);
            tTv.setText(presetTitles[i]);
            tTv.setTextSize(14.5f);
            tTv.setTypeface(Typeface.DEFAULT_BOLD);
            TextView sTv = new TextView(act);
            sTv.setText(presetSubs[i]);
            sTv.setTextColor(0xFF94A3B8);
            sTv.setTextSize(11.5f);
            sTv.setPadding(0, dp(act, 2), dp(act, 8), 0);
            col.addView(tTv);
            col.addView(sTv);
            card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView badge = new TextView(act);
            badge.setTextSize(11.5f);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setPadding(dp(act, 10), dp(act, 5), dp(act, 10), dp(act, 5));
            card.addView(badge);

            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    store.applyUiStylePreset(presetKeys[idx]);
                    refreshVisuals.run();
                    if (host != null) host.onAppearanceChanged();
                }
            });

            presetCards[i] = card;
            presetTitleTvs[i] = tTv;
            presetBadgeTvs[i] = badge;
            box.addView(card, cardMarginLp(act, 7));
        }

        // ---- 1. 主题配色 (5 swatches + independent Dynamic Cover Accent switch) ----
        box.addView(makeSettingsGroupHeader(act, "主题配色", 8));

        LinearLayout swRow1 = new LinearLayout(act);
        swRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout swRow2 = new LinearLayout(act);
        swRow2.setOrientation(LinearLayout.HORIZONTAL);

        for (int i = 0; i < themeKeys.length; i++) {
            final int idx = i;
            LinearLayout cell = new LinearLayout(act);
            cell.setOrientation(LinearLayout.HORIZONTAL);
            cell.setGravity(Gravity.CENTER_VERTICAL);
            cell.setPadding(dp(act, 10), dp(act, 10), dp(act, 10), dp(act, 10));
            UiKit.attachBounce(cell);

            View dot = new View(act);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(swatchColors[idx]);
            gd.setStroke(dp(act, 1), 0x44FFFFFF);
            dot.setBackground(gd);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(act, 14), dp(act, 14));
            dLp.rightMargin = dp(act, 7);
            cell.addView(dot, dLp);

            TextView lbl = new TextView(act);
            lbl.setText(themeNames[idx]);
            lbl.setTextSize(12.5f);
            lbl.setSingleLine(true);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            cell.addView(lbl);

            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    store.setThemePreset(themeKeys[idx]);
                    refreshVisuals.run();
                    if (host != null) host.onAppearanceChanged();
                }
            });

            themeCells[idx] = cell;
            themeTexts[idx] = lbl;

            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < 3) {
                if (i < 2) cLp.rightMargin = dp(act, 8);
                swRow1.addView(cell, cLp);
            } else {
                if (i < 4) cLp.rightMargin = dp(act, 8);
                swRow2.addView(cell, cLp);
            }
        }
        swRow2.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));
        box.addView(swRow1, cardMarginLp(act, 7));
        box.addView(swRow2, cardMarginLp(act, 8));

        UiKit.ThemeColors initTc = UiKit.resolveTheme(store.getEffectiveThemeKey(), null, null);
        LinearLayout dynRow = makeSwitchRow(
                act,
                "跟随封面自动取色",
                "播放页与按钮配色随当前专辑封面自然变化",
                store.isDynamicCoverAccent(),
                initTc.accent,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        if (syncingUi[0]) return;
                        store.setDynamicCoverAccent(isChecked);
                        refreshVisuals.run();
                        if (host != null) host.onAppearanceChanged();
                    }
                }
        );
        dynamicSwitchRef[0] = (Switch) dynRow.getTag();
        box.addView(dynRow, cardMarginLp(act, 8));

        // ---- 2. 播放页样式 ----
        box.addView(makeSettingsGroupHeader(act, "播放页样式", 6));
        LinearLayout styleRow = new LinearLayout(act);
        styleRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < styleKeys.length; i++) {
            final int idx = i;
            TextView pill = new TextView(act);
            pill.setText(styleNames[i]);
            pill.setTextSize(13f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setSingleLine(true);
            pill.setPadding(dp(act, 8), dp(act, 11), dp(act, 8), dp(act, 11));
            UiKit.attachBounce(pill);
            pill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    store.setPlayerStyle(styleKeys[idx]);
                    refreshVisuals.run();
                    if (host != null) host.onAppearanceChanged();
                }
            });
            stylePills[i] = pill;
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < styleKeys.length - 1) pLp.rightMargin = dp(act, 8);
            styleRow.addView(pill, pLp);
        }
        box.addView(styleRow, cardMarginLp(act, 8));

        // ---- 3. 播放页背景 ----
        box.addView(makeSettingsGroupHeader(act, "播放页背景", 6));
        LinearLayout bgRow = new LinearLayout(act);
        bgRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < bgKeys.length; i++) {
            final int idx = i;
            TextView pill = new TextView(act);
            pill.setText(bgNames[i]);
            pill.setTextSize(13f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setSingleLine(true);
            pill.setPadding(dp(act, 8), dp(act, 11), dp(act, 8), dp(act, 11));
            UiKit.attachBounce(pill);
            pill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (LocalStore.PLAYER_BG_WALLPAPER.equals(bgKeys[idx]) && !store.hasCustomWallpaper()) {
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                        if (host != null) host.onPickCustomWallpaper();
                        return;
                    }
                    store.setPlayerBgMode(bgKeys[idx]);
                    refreshVisuals.run();
                    if (host != null) host.onAppearanceChanged();
                }
            });
            bgPills[i] = pill;
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < bgKeys.length - 1) pLp.rightMargin = dp(act, 8);
            bgRow.addView(pill, pLp);
        }
        box.addView(bgRow, cardMarginLp(act, 8));

        // Custom wallpaper picker row
        LinearLayout wallRow = new LinearLayout(act);
        wallRow.setOrientation(LinearLayout.HORIZONTAL);
        wallRow.setGravity(Gravity.CENTER_VERTICAL);
        wallRow.setPadding(dp(act, 14), dp(act, 11), dp(act, 14), dp(act, 11));
        wallRow.setBackground(UiKit.roundedBg(0xFF1B2030, dp(act, 14), 0x1EFFFFFF, dp(act, 1)));
        UiKit.attachBounce(wallRow);
        TextView wallLbl = new TextView(act);
        wallLbl.setText(store.hasCustomWallpaper() ? "更换相册壁纸" : "从相册选择壁纸");
        wallLbl.setTextColor(Color.WHITE);
        wallLbl.setTextSize(13.5f);
        wallLbl.setTypeface(Typeface.DEFAULT_BOLD);
        wallRow.addView(wallLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView wallStatus = new TextView(act);
        wallStatus.setText(store.hasCustomWallpaper() ? "已设置 ›" : "去选择 ›");
        wallStatus.setTextColor(0xFF94A3B8);
        wallStatus.setTextSize(12f);
        wallRow.addView(wallStatus);
        wallRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (host != null) host.onPickCustomWallpaper();
            }
        });
        wallpaperRowRef[0] = wallRow;
        box.addView(wallRow, cardMarginLp(act, 8));

        // Dimness mask opacity slider
        LinearLayout dimCard = new LinearLayout(act);
        dimCard.setOrientation(LinearLayout.VERTICAL);
        dimCard.setPadding(dp(act, 14), dp(act, 11), dp(act, 14), dp(act, 10));
        dimCard.setBackground(UiKit.roundedBg(0xFF1B2030, dp(act, 14), 0x1EFFFFFF, dp(act, 1)));

        LinearLayout dimHead = new LinearLayout(act);
        dimHead.setOrientation(LinearLayout.HORIZONTAL);
        dimHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView dimTitle = new TextView(act);
        dimTitle.setText("背景暗度遮罩");
        dimTitle.setTextColor(Color.WHITE);
        dimTitle.setTextSize(13f);
        dimTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dimHead.addView(dimTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView dimValTv = new TextView(act);
        dimValTv.setText(store.getPlayerBgDim() + "%");
        dimValTv.setTextColor(0xFFCBD5E1);
        dimValTv.setTextSize(12.5f);
        dimValTv.setTypeface(Typeface.MONOSPACE);
        dimHead.addView(dimValTv);
        dimCard.addView(dimHead);
        dimValRef[0] = dimValTv;

        SeekBar dimSeek = new SeekBar(act);
        dimSeek.setMax(65); // 25..90
        dimSeek.setProgress(store.getPlayerBgDim() - 25);
        // Prevent parent NestedScrollView from stealing horizontal slider drags
        dimSeek.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) {
                int actCode = event.getActionMasked();
                if (actCode == MotionEvent.ACTION_DOWN || actCode == MotionEvent.ACTION_MOVE) {
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                } else if (actCode == MotionEvent.ACTION_UP || actCode == MotionEvent.ACTION_CANCEL) {
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                }
                return false;
            }
        });
        dimSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int pct = 25 + progress;
                dimValTv.setText(pct + "%");
                if (fromUser && !syncingUi[0]) {
                    store.setPlayerBgDim(pct);
                    if (host != null) host.onAppearanceChanged();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        dimSeekRef[0] = dimSeek;
        LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dsLp.topMargin = dp(act, 8);
        dimCard.addView(dimSeek, dsLp);
        dimCardRef[0] = dimCard;
        box.addView(dimCard, cardMarginLp(act, 10));

        // ---- 4. 界面清爽开关 ----
        box.addView(makeSettingsGroupHeader(act, "列表显示", 4));
        LinearLayout badgeRow = makeSwitchRow(
                act,
                "列表显示音质与词标",
                "关闭后只保留封面、歌名与歌手",
                store.isShowListBadges(),
                initTc.accent,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        if (syncingUi[0]) return;
                        store.setShowListBadges(isChecked);
                        if (host != null) host.onAppearanceChanged();
                    }
                }
        );
        badgeSwitchRef[0] = (Switch) badgeRow.getTag();
        box.addView(badgeRow, cardMarginLp(act, 4));

        refreshVisuals.run();

        dlgRef[0] = createBottomSheetDialog(act, sheetRoot);
        Window win = dlgRef[0].getWindow();
        if (win != null) {
            int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.86f);
            int swDp = act.getResources().getConfiguration().screenWidthDp;
            int dialogW = swDp >= 640 ? dp(act, 520) : WindowManager.LayoutParams.MATCH_PARENT;
            win.setLayout(dialogW, maxH);
        }
        dlgRef[0].show();
    }

    public static void showCategoryVisibilityDialog(
            final Activity act,
            final LocalStore store,
            final SettingsHost host
    ) {
        final String[] keys = new String[]{
                "all_songs", "flat_folders", "folder_tree",
                "albums", "artists", "album_artists",
                "playlists", "years_genres"
        };
        final String[] labels = new String[]{
                "全部歌曲",
                "文件夹",
                "分层文件夹",
                "专辑",
                "歌手",
                "专辑歌手",
                "歌单",
                "年份 / 流派"
        };
        final Set<String> hidden = new HashSet<>(store.getHiddenCategories());
        final boolean[] checked = new boolean[keys.length];
        for (int i = 0; i < keys.length; i++) {
            checked[i] = !hidden.contains(keys[i]);
        }

        NestedScrollView sv = makeNestedScroll(act);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        UiKit.ThemeColors tc = UiKit.resolveTheme(store.getThemePreset(), null, null);
        for (int i = 0; i < keys.length; i++) {
            final int idx = i;
            LinearLayout row = makeSwitchRow(act, labels[i], null, checked[i], tc.accent,
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                            checked[idx] = isChecked;
                        }
                    });
            box.addView(row, cardMarginLp(act, 6));
        }

        Dialog dlg = createCustomBottomSheet(act, "首页分类显示", "开启后在曲库首页显示对应分类", sv, "保存", new Runnable() {
            @Override public void run() {
                Set<String> nextHidden = new HashSet<>();
                int visibleCount = 0;
                for (int i = 0; i < keys.length; i++) {
                    if (checked[i]) visibleCount++;
                    else nextHidden.add(keys[i]);
                }
                if (visibleCount == 0) {
                    nextHidden.remove("all_songs");
                    Toast.makeText(act, "至少保留「全部歌曲」分类", Toast.LENGTH_SHORT).show();
                }
                store.setHiddenCategories(nextHidden);
                if (host != null) host.onCategoriesVisibilityChanged();
            }
        });
        dlg.show();
    }

    /**
     * Sleek dark rounded BottomSheet for the Immersive Player "More" menu:
     * - Top drag handle bar
     * - Mini album art + Track Title + Artist & Audio Quality info header
     * - Uniform single-line vector-icon action rows (zero redundant "Cancel" text)
     */
    public static void showPlayerMoreBottomSheet(
            final Activity act,
            final Models.Track track,
            final Bitmap coverBitmap,
            final MusicService.AudioChainSnapshot audioSnap,
            final PlayerMoreHost host
    ) {
        if (act == null || track == null) return;

        LinearLayout sheet = new LinearLayout(act);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(topRoundedSheetBg(act, 0xF8131722));
        sheet.setPadding(dp(act, 16), dp(act, 10), dp(act, 16), dp(act, 22));

        // 1) Top drag handle bar
        sheet.addView(makeSheetHandle(act));

        // 2) Mini Cover + Title / Artist + Audio Quality Info Header
        LinearLayout header = new LinearLayout(act);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 14));

        FrameLayout covWrap = new FrameLayout(act);
        covWrap.setBackground(UiKit.roundedBg(0xFF202536, dp(act, 12), 0x26FFFFFF, dp(act, 1)));
        covWrap.setClipToOutline(true);
        UiKit.IconView fallbackIco = new UiKit.IconView(act, UiKit.IconView.MUSIC, 0xFFFF7A7A);
        covWrap.addView(fallbackIco, new FrameLayout.LayoutParams(dp(act, 22), dp(act, 22), Gravity.CENTER));
        ImageView covIv = new ImageView(act);
        covIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap cov = coverBitmap;
        if (cov == null && track.localCoverPath != null && !track.localCoverPath.isEmpty()) {
            cov = LocalStore.decodeCover(track.localCoverPath, 128);
        }
        if (cov != null && !cov.isRecycled()) {
            covIv.setImageBitmap(cov);
            fallbackIco.setVisibility(View.GONE);
        }
        covWrap.addView(covIv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(dp(act, 48), dp(act, 48));
        cLp.rightMargin = dp(act, 12);
        header.addView(covWrap, cLp);

        LinearLayout metaCol = new LinearLayout(act);
        metaCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(act);
        titleTv.setText(track.title != null && !track.title.isEmpty() ? track.title : "未命名");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(15.5f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        metaCol.addView(titleTv);

        LinearLayout subRow = new LinearLayout(act);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(0, dp(act, 4), 0, 0);

        String badgeText = audioSnap != null ? audioSnap.buildCompactBadge() : "";
        if (!badgeText.isEmpty()) {
            TextView qBadge = new TextView(act);
            qBadge.setText(badgeText);
            boolean isBp = audioSnap.dspHardBypassed;
            boolean isLossless = audioSnap.isLossless;
            qBadge.setTextColor(isBp ? 0xFF6EE7B7 : (isLossless ? 0xFFFDE047 : 0xFFCBD5E1));
            qBadge.setTextSize(10.5f);
            qBadge.setTypeface(Typeface.DEFAULT_BOLD);
            qBadge.setSingleLine(true);
            qBadge.setEllipsize(TextUtils.TruncateAt.END);
            qBadge.setPadding(dp(act, 7), dp(act, 2), dp(act, 7), dp(act, 2));
            qBadge.setBackground(UiKit.roundedBg(
                    isBp ? 0x2410B981 : (isLossless ? 0x24EAB308 : 0x20FFFFFF),
                    dp(act, 8),
                    isBp ? 0x6634D399 : (isLossless ? 0x55FACC15 : 0x33FFFFFF),
                    dp(act, 1)
            ));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.rightMargin = dp(act, 8);
            subRow.addView(qBadge, bLp);
        }

        TextView artistTv = new TextView(act);
        artistTv.setText(track.artist != null ? track.artist : "未知歌手");
        artistTv.setTextColor(0xFF94A3B8);
        artistTv.setTextSize(12f);
        artistTv.setSingleLine(true);
        artistTv.setEllipsize(TextUtils.TruncateAt.END);
        subRow.addView(artistTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        metaCol.addView(subRow);
        header.addView(metaCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sheet.addView(header);

        // Thin hairline separator
        View sep = new View(act);
        sep.setBackgroundColor(0x1AFFFFFF);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 1));
        sepLp.bottomMargin = dp(act, 8);
        sheet.addView(sep, sepLp);

        final Dialog dlg = createBottomSheetDialog(act, sheet);

        // 3) Uniform Single-Line Vector Icon Action Rows (NO redundant Cancel button)
        sheet.addView(makePlayerMoreRow(act, UiKit.IconView.SLIDERS, 0xFF93C5FD,
                "歌词管理", null, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        if (host != null) host.onLyricsManager();
                    }
                }));

        sheet.addView(makePlayerMoreRow(act, UiKit.IconView.PLUS, 0xFF34D399,
                "加入歌单", null, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        if (host != null) host.onAddToPlaylist();
                    }
                }));

        sheet.addView(makePlayerMoreRow(act, UiKit.IconView.IMAGE, 0xFFF472B6,
                "更换封面", null, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        if (host != null) host.onChangeCover();
                    }
                }));

        sheet.addView(makePlayerMoreRow(act, UiKit.IconView.TAG, 0xFFA78BFA,
                "外观与样式", null, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        if (host != null) host.onOpenAppearance();
                    }
                }));

        sheet.addView(makePlayerMoreRow(act, UiKit.IconView.DISC, 0xFFFBBF24,
                "音质详情", null, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        if (host != null) host.onAudioChain();
                    }
                }));

        sheet.addView(makePlayerMoreRow(act, UiKit.IconView.EQUALIZER, 0xFFFDE047,
                "均衡器", null, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        if (host != null) host.onOpenEqualizer();
                    }
                }));

        sheet.addView(makePlayerMoreRow(act, UiKit.IconView.SETTINGS, 0xFFCBD5E1,
                "音质与输出", null, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        if (host != null) host.onOpenAudioOutput();
                    }
                }));

        dlg.show();
    }

    private static View makePlayerMoreRow(
            Context ctx,
            int iconType,
            int iconTint,
            String label,
            String hintRight,
            View.OnClickListener onClick
    ) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 50));
        row.setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10));
        row.setBackground(UiKit.roundedBg(0x00000000, dp(ctx, 14), 0, 0));
        UiKit.attachBounce(row);
        row.setOnClickListener(onClick);

        FrameLayout icoOrb = new FrameLayout(ctx);
        icoOrb.setBackground(UiKit.roundedBg((iconTint & 0x00FFFFFF) | 0x20000000, dp(ctx, 11), 0, 0));
        UiKit.IconView iv = new UiKit.IconView(ctx, iconType, iconTint);
        icoOrb.addView(iv, new FrameLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18), Gravity.CENTER));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34));
        iLp.rightMargin = dp(ctx, 13);
        row.addView(icoOrb, iLp);

        TextView labelTv = new TextView(ctx);
        labelTv.setText(label);
        labelTv.setTextColor(0xFFF1F5F9);
        labelTv.setTextSize(14.5f);
        labelTv.setTypeface(Typeface.DEFAULT_BOLD);
        labelTv.setSingleLine(true);
        labelTv.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(labelTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (hintRight != null && !hintRight.isEmpty()) {
            TextView hTv = new TextView(ctx);
            hTv.setText(hintRight);
            hTv.setTextColor(0xFF7B859E);
            hTv.setTextSize(11.5f);
            hTv.setSingleLine(true);
            hTv.setPadding(dp(ctx, 8), 0, dp(ctx, 4), 0);
            row.addView(hTv);
        }

        TextView chev = new TextView(ctx);
        chev.setText("›");
        chev.setTextColor(0xFF5D657A);
        chev.setTextSize(19f);
        chev.setPadding(dp(ctx, 4), 0, 0, 0);
        row.addView(chev);

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(ctx, 2);
        row.setLayoutParams(rowLp);
        return row;
    }
}
