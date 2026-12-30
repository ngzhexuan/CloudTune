package com.cloudtune.musichub;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.util.UnstableApi;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared minimalist BottomSheet for BOTH:
 * - Normal Player Queue Sheet (drivingMode = false)
 * - Driving Mode Song Picker Sheet (drivingMode = true, ~15% larger row height & typography for blind-touch)
 *
 * 100% unified visual language:
 * - Borderless transparent rows + 0.5dp #12FFFFFF hairlines
 * - Active playing row: soft #1AE53935 highlight (zero hard border) + bouncing red equalizer + #FF4D4F title
 * - Unified row anatomy: 2-digit monospace index | rounded cover | Title + (low-saturation micro FLAC + Artist) | monospace duration
 * - Unified header: drag handle + Title/Subtitle + borderless "定位当前" + quick source tabs + play mode & order/shuffle triggers
 */
@UnstableApi
public class UnifiedQueueSheet {

    public interface SelectionCallback {
        void onSourceChanged(String tabKey);
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static int halfDp(Context ctx) {
        return Math.max(1, Math.round(0.5f * ctx.getResources().getDisplayMetrics().density));
    }

    public static Dialog show(
            final Activity act,
            final LocalStore.LibraryData library,
            final String initialTabKey,
            final boolean drivingMode,
            final SelectionCallback callback
    ) {
        if (act == null || library == null) return null;
        MusicService initSvc = MusicService.getInstance();
        List<Models.Track> liveQ = (initSvc != null && !initSvc.getQueue().isEmpty())
                ? initSvc.getQueue() : library.tracks;
        if (liveQ.isEmpty() && library.tracks.isEmpty()) {
            Toast.makeText(act, "当前曲库暂时没有歌曲", Toast.LENGTH_SHORT).show();
            return null;
        }

        final LocalStore prefStore = new LocalStore(act);
        final String uiPreset = prefStore.getUiStylePreset();
        final boolean audiophileDetailed = LocalStore.STYLE_AUDIOPHILE_PRO.equals(uiPreset);
        final boolean showBadges = prefStore.isShowListBadges() || audiophileDetailed;
        final boolean compactDensity = !drivingMode && LocalStore.STYLE_SPOTIFY_DARK.equals(uiPreset);
        Bitmap curCov = initSvc != null ? initSvc.getCurrentCoverBitmap() : null;
        String curHex = (initSvc != null && initSvc.getCurrentTrack() != null) ? initSvc.getCurrentTrack().themeColor : null;
        final UiKit.ThemeColors tc = UiKit.resolveTheme(prefStore.getEffectiveThemeKey(), curCov, curHex);

        // Exact ~15% driving-mode scale bump while sharing 100% identical visual language
        final float titleSp = drivingMode ? 17f : 14.5f;
        final float subSp = drivingMode ? 13.5f : 12f;
        final float idxSp = drivingMode ? 14f : 12f;
        final float durSp = drivingMode ? 13.5f : 12f;
        final float badgeSp = drivingMode ? 10f : 9f;
        final int rowMinH = dp(act, drivingMode ? 70 : (compactDensity ? 54 : 60));
        final int coverPx = dp(act, drivingMode ? 48 : (compactDensity ? 38 : 42));
        final int coverRad = dp(act, drivingMode ? 10 : 8);
        final int idxBoxW = dp(act, drivingMode ? 32 : 28);
        final int hairLeft = dp(act, 14) + idxBoxW + dp(act, 8) + coverPx + dp(act, 12);

        final String[] activeTab = new String[]{
                (initialTabKey == null || initialTabKey.isEmpty()) ? "queue" : initialTabKey
        };
        final List<Models.Track> displayedTracks = new ArrayList<>();

        // Outer sheet container (100% opaque dark surface #16171F, top 24dp corners, 0.5dp #1FFFFFFF hairline)
        final LinearLayout sheet = new LinearLayout(act);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(0xFF16171F);
        float topR = dp(act, 24);
        sheetBg.setCornerRadii(new float[]{topR, topR, topR, topR, 0, 0, 0, 0});
        sheetBg.setStroke(halfDp(act), 0x1FFFFFFF);
        sheet.setBackground(sheetBg);
        sheet.setPadding(0, dp(act, 10), 0, dp(act, 14));

        // 1) Top drag handle bar
        LinearLayout handleZone = new LinearLayout(act);
        handleZone.setOrientation(LinearLayout.VERTICAL);
        handleZone.setGravity(Gravity.CENTER_HORIZONTAL);
        handleZone.setPadding(0, 0, 0, dp(act, 8));
        View handle = new View(act);
        handle.setBackground(UiKit.roundedBg(0x40FFFFFF, dp(act, 3), 0, 0));
        handleZone.addView(handle, new LinearLayout.LayoutParams(dp(act, 40), dp(act, 4)));
        sheet.addView(handleZone, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2) Unified Header: Title + Single-Line Subtitle | Right Borderless Minimalist "定位当前"
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(act, 18), dp(act, 2), dp(act, 14), dp(act, 10));

        LinearLayout hLeft = new LinearLayout(act);
        hLeft.setOrientation(LinearLayout.VERTICAL);

        TextView hTitle = new TextView(act);
        hTitle.setText(drivingMode ? "驾车选歌" : "播放队列");
        hTitle.setTextColor(0xFFFFFFFF);
        hTitle.setTextSize(drivingMode ? 19.5f : 17.5f);
        hTitle.setTypeface(Typeface.DEFAULT_BOLD);
        hTitle.setSingleLine(true);

        final TextView hSub = new TextView(act);
        hSub.setTextColor(0x8CFFFFFF);
        hSub.setTextSize(drivingMode ? 13.5f : 12f);
        hSub.setSingleLine(true);
        hSub.setEllipsize(TextUtils.TruncateAt.END);
        hSub.setPadding(0, dp(act, 2), dp(act, 8), 0);

        hLeft.addView(hTitle);
        hLeft.addView(hSub);
        head.addView(hLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Borderless minimalist "定位当前" button
        TextView locateBtn = new TextView(act);
        locateBtn.setText("定位当前");
        locateBtn.setTextColor(tc.bright);
        locateBtn.setTextSize(drivingMode ? 14.5f : 13.5f);
        locateBtn.setTypeface(Typeface.DEFAULT_BOLD);
        locateBtn.setSingleLine(true);
        locateBtn.setPadding(dp(act, 12), dp(act, 8), dp(act, 6), dp(act, 8));
        UiKit.attachBounce(locateBtn);
        head.addView(locateBtn);
        sheet.addView(head);

        // 3) Compact Quick-Switch Source Pills (当前队列 / 全部歌曲 / 我喜欢 / 用户歌单)
        HorizontalScrollView tabScroll = new HorizontalScrollView(act);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setClipToPadding(false);
        tabScroll.setPadding(dp(act, 16), 0, dp(act, 16), dp(act, 10));
        final LinearLayout tabStrip = new LinearLayout(act);
        tabStrip.setOrientation(LinearLayout.HORIZONTAL);
        tabScroll.addView(tabStrip);
        sheet.addView(tabScroll);

        // 4) Compact Mode & Play Action Bar (Mode toggle + Order Play + Shuffle Play — zero boxes/borders!)
        LinearLayout controlStrip = new LinearLayout(act);
        controlStrip.setOrientation(LinearLayout.HORIZONTAL);
        controlStrip.setGravity(Gravity.CENTER_VERTICAL);
        controlStrip.setPadding(dp(act, 16), dp(act, 2), dp(act, 16), dp(act, 10));

        LinearLayout modeBtn = new LinearLayout(act);
        modeBtn.setOrientation(LinearLayout.HORIZONTAL);
        modeBtn.setGravity(Gravity.CENTER_VERTICAL);
        modeBtn.setPadding(dp(act, 11), dp(act, 7), dp(act, 12), dp(act, 7));
        modeBtn.setBackground(UiKit.roundedBg(0x14FFFFFF, dp(act, 14), 0, 0));
        final UiKit.IconView modeIco = new UiKit.IconView(act, UiKit.IconView.LOOP, 0xCCFFFFFF);
        final TextView modeTv = new TextView(act);
        modeTv.setText("顺序循环");
        modeTv.setTextColor(0xCCFFFFFF);
        modeTv.setTextSize(drivingMode ? 13.5f : 12.5f);
        modeTv.setTypeface(Typeface.DEFAULT_BOLD);
        modeTv.setSingleLine(true);
        LinearLayout.LayoutParams miLp = new LinearLayout.LayoutParams(dp(act, 16), dp(act, 16));
        miLp.rightMargin = dp(act, 6);
        modeBtn.addView(modeIco, miLp);
        modeBtn.addView(modeTv);
        UiKit.attachBounce(modeBtn);
        controlStrip.addView(modeBtn);

        controlStrip.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout orderPlayBtn = makeCompactVectorAction(act, UiKit.IconView.PLAY, "顺序播放", 0xCCFFFFFF, drivingMode);
        LinearLayout shufflePlayBtn = makeCompactVectorAction(act, UiKit.IconView.SHUFFLE, "随机畅听", tc.bright, drivingMode);
        LinearLayout.LayoutParams opLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        opLp.rightMargin = dp(act, 6);
        controlStrip.addView(orderPlayBtn, opLp);
        controlStrip.addView(shufflePlayBtn);
        sheet.addView(controlStrip);

        // Ultra-thin 0.5dp header bottom hairline
        View topHairline = new View(act);
        topHairline.setBackgroundColor(0x12FFFFFF);
        sheet.addView(topHairline, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, halfDp(act)));

        // 5) Unified Borderless Track ListView
        final ListView listView = new ListView(act);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setVerticalScrollBarEnabled(false);
        listView.setClipToPadding(false);
        listView.setPadding(0, dp(act, 2), 0, dp(act, 12));

        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return displayedTracks.size(); }
            @Override public Object getItem(int pos) { return displayedTracks.get(pos); }
            @Override public long getItemId(int pos) { return displayedTracks.get(pos).id; }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                RowHolder vh;
                if (convertView == null) {
                    vh = new RowHolder();
                    LinearLayout outer = new LinearLayout(act);
                    outer.setOrientation(LinearLayout.VERTICAL);

                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(rowMinH);
                    row.setPadding(dp(act, 14), dp(act, 8), dp(act, 16), dp(act, 8));
                    vh.row = row;

                    // 2-digit monospace index / bouncing crimson equalizer slot
                    FrameLayout idxBox = new FrameLayout(act);
                    vh.numTv = new TextView(act);
                    vh.numTv.setTextColor(0x73FFFFFF);
                    vh.numTv.setTextSize(idxSp);
                    vh.numTv.setTypeface(Typeface.MONOSPACE);
                    vh.numTv.setGravity(Gravity.CENTER);
                    idxBox.addView(vh.numTv, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                    vh.eqView = new UiKit.EqualizerBarsView(act);
                    vh.eqView.setVisibility(View.GONE);
                    idxBox.addView(vh.eqView, new FrameLayout.LayoutParams(
                            dp(act, drivingMode ? 18 : 16), dp(act, drivingMode ? 17 : 15), Gravity.CENTER));

                    LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(idxBoxW, dp(act, 28));
                    iLp.rightMargin = dp(act, 8);
                    row.addView(idxBox, iLp);

                    // Rounded album cover (zero hard border)
                    vh.thumbIv = new ImageView(act);
                    vh.thumbIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    vh.thumbIv.setBackground(UiKit.roundedBg(0xFF222531, coverRad, 0, 0));
                    vh.thumbIv.setClipToOutline(true);
                    LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(coverPx, coverPx);
                    cLp.rightMargin = dp(act, 12);
                    row.addView(vh.thumbIv, cLp);

                    // Title + Second Line (low-saturation borderless FLAC micro-badge + Artist)
                    LinearLayout col = new LinearLayout(act);
                    col.setOrientation(LinearLayout.VERTICAL);

                    vh.titleTv = new TextView(act);
                    vh.titleTv.setTextSize(titleSp);
                    vh.titleTv.setSingleLine(true);
                    vh.titleTv.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(vh.titleTv, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                    LinearLayout subRow = new LinearLayout(act);
                    subRow.setOrientation(LinearLayout.HORIZONTAL);
                    subRow.setGravity(Gravity.CENTER_VERTICAL);
                    subRow.setPadding(0, dp(act, 3), 0, 0);

                    vh.hqBadge = new TextView(act);
                    vh.hqBadge.setTextColor(0xFFC8A86B);
                    vh.hqBadge.setTextSize(badgeSp);
                    vh.hqBadge.setTypeface(Typeface.DEFAULT_BOLD);
                    vh.hqBadge.setIncludeFontPadding(false);
                    vh.hqBadge.setSingleLine(true);
                    vh.hqBadge.setPadding(dp(act, 4), dp(act, 1), dp(act, 4), dp(act, 1));
                    vh.hqBadge.setBackground(UiKit.roundedBg(0x1AC8A86B, dp(act, 3), 0, 0));
                    LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    bLp.rightMargin = dp(act, 5);
                    subRow.addView(vh.hqBadge, bLp);

                    vh.artistTv = new TextView(act);
                    vh.artistTv.setTextColor(0x8CFFFFFF);
                    vh.artistTv.setTextSize(subSp);
                    vh.artistTv.setSingleLine(true);
                    vh.artistTv.setEllipsize(TextUtils.TruncateAt.END);
                    subRow.addView(vh.artistTv, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    col.addView(subRow, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    // Monospace duration at row end (e.g. 03:53)
                    vh.durTv = new TextView(act);
                    vh.durTv.setTextColor(0x73FFFFFF);
                    vh.durTv.setTextSize(durSp);
                    vh.durTv.setTypeface(Typeface.MONOSPACE);
                    vh.durTv.setSingleLine(true);
                    vh.durTv.setPadding(dp(act, 10), 0, 0, 0);
                    row.addView(vh.durTv);

                    outer.addView(row, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                    // Ultra-thin 0.5dp #12FFFFFF right-indented hairline
                    vh.hairline = new View(act);
                    vh.hairline.setBackgroundColor(0x12FFFFFF);
                    LinearLayout.LayoutParams hlLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, halfDp(act));
                    hlLp.leftMargin = hairLeft;
                    hlLp.rightMargin = dp(act, 16);
                    outer.addView(vh.hairline, hlLp);

                    outer.setTag(vh);
                    convertView = outer;
                } else {
                    vh = (RowHolder) convertView.getTag();
                }

                Models.Track t = displayedTracks.get(position);
                MusicService svc = MusicService.getInstance();
                Models.Track cur = svc != null ? svc.getCurrentTrack() : null;
                boolean isCur = (cur != null && cur.id == t.id);
                boolean isPlayingNow = (svc != null && svc.isPlaying());

                // Borderless transparent row; active row gets soft theme highlight (zero hard border)
                if (isCur) {
                    vh.row.setBackgroundColor(tc.softFill);
                    vh.numTv.setVisibility(View.GONE);
                    vh.eqView.setVisibility(View.VISIBLE);
                    vh.eqView.setBarColor(tc.bright);
                    vh.eqView.setPlaying(isPlayingNow);
                } else {
                    vh.row.setBackground(null);
                    vh.eqView.setVisibility(View.GONE);
                    vh.numTv.setVisibility(View.VISIBLE);
                    vh.numTv.setText(String.format(Locale.US, "%02d", position + 1));
                }

                boolean isLast = (position == displayedTracks.size() - 1);
                vh.hairline.setVisibility((isCur || isLast) ? View.INVISIBLE : View.VISIBLE);

                vh.titleTv.setText(t.title != null ? t.title : "未命名");
                vh.titleTv.setTextColor(isCur ? tc.bright : 0xFFFFFFFF);
                vh.titleTv.setTypeface(isCur ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);

                String qTag = showBadges ? UiKit.formatTrackQualityBadge(t, audiophileDetailed) : "";
                if (!qTag.isEmpty()) {
                    vh.hqBadge.setText(qTag);
                    vh.hqBadge.setVisibility(View.VISIBLE);
                } else {
                    vh.hqBadge.setVisibility(View.GONE);
                }

                vh.artistTv.setText(t.artist != null && !t.artist.isEmpty() ? t.artist : "未知歌手");
                vh.durTv.setText(t.duration > 0 ? Models.formatMs((long) (t.duration * 1000.0)) : "--:--");
                vh.durTv.setTextColor(isCur ? ((tc.bright & 0x00FFFFFF) | 0xCC000000) : 0x73FFFFFF);

                // Fast 2-level CoverCacheManager thumbnail loading
                CoverCacheManager ccm = CoverCacheManager.getInstance(act);
                final String gKey = CoverCacheManager.computeGroupKey(t);
                vh.thumbIv.setTag(gKey);
                Bitmap mem = ccm.getFromMemory(gKey);
                if (mem != null) {
                    vh.thumbIv.setImageBitmap(mem);
                } else {
                    vh.thumbIv.setImageDrawable(null);
                    final ImageView ivRef = vh.thumbIv;
                    ccm.loadTrackThumbAsync(t, false, new CoverCacheManager.CoverCallback() {
                        @Override
                        public void onCoverReady(String ck, Bitmap thumbBmp, String hdPath) {
                            if (ck.equals(ivRef.getTag()) && thumbBmp != null) {
                                ivRef.setImageBitmap(thumbBmp);
                            }
                        }
                    });
                }

                return convertView;
            }
        };
        listView.setAdapter(adapter);
        sheet.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Create height-fitted bottom sheet dialog (78% normal / 84% driving, tablet width capped)
        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(sheet);
        dlg.setCanceledOnTouchOutside(true);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int swDp = act.getResources().getConfiguration().screenWidthDp;
            int wPx = swDp >= 640 ? dp(act, 560) : WindowManager.LayoutParams.MATCH_PARENT;
            int hPx = (int) (act.getResources().getDisplayMetrics().heightPixels * (drivingMode ? 0.84f : 0.78f));
            win.setLayout(wPx, hPx);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.dimAmount = 0.64f;
            win.setAttributes(lp);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }

        // Smooth slide-up entry + swipe-down on drag handle to close
        sheet.setTranslationY(dp(act, 240));
        sheet.setAlpha(0f);
        sheet.post(new Runnable() {
            @Override public void run() {
                sheet.animate()
                        .translationY(0f)
                        .alpha(1f)
                        .setDuration(230)
                        .setInterpolator(new DecelerateInterpolator(2.1f))
                        .start();
            }
        });
        attachHandleSwipeDismiss(act, handleZone, sheet, dlg);

        final Runnable syncModeUi = new Runnable() {
            @Override public void run() {
                MusicService svc = MusicService.getInstance();
                int m = svc != null ? svc.getPlayMode() : MusicService.MODE_LOOP;
                modeIco.setIcon(m == MusicService.MODE_SHUFFLE
                        ? UiKit.IconView.SHUFFLE
                        : (m == MusicService.MODE_SINGLE ? UiKit.IconView.SINGLE : UiKit.IconView.LOOP));
                modeTv.setText(m == MusicService.MODE_SHUFFLE ? "随机播放" : (m == MusicService.MODE_SINGLE ? "单曲循环" : "顺序循环"));
            }
        };

        final Runnable[] scrollToCurrentRef = new Runnable[1];
        scrollToCurrentRef[0] = new Runnable() {
            @Override public void run() {
                scrollToCurrent(act, listView, displayedTracks, false);
            }
        };

        final Runnable[] refreshTabsAndList = new Runnable[1];
        refreshTabsAndList[0] = new Runnable() {
            @Override public void run() {
                tabStrip.removeAllViews();
                MusicService svc = MusicService.getInstance();
                List<Models.Track> curQ = (svc != null && !svc.getQueue().isEmpty())
                        ? svc.getQueue() : library.tracks;
                List<Models.Track> liked = getLikedTracks(library);

                addSourcePill(act, tabStrip, "queue", "当前队列 " + curQ.size(), activeTab, drivingMode, tc, refreshTabsAndList[0], scrollToCurrentRef[0]);
                addSourcePill(act, tabStrip, "all", "全部歌曲 " + library.tracks.size(), activeTab, drivingMode, tc, refreshTabsAndList[0], scrollToCurrentRef[0]);
                if (!liked.isEmpty()) {
                    addSourcePill(act, tabStrip, "liked", "我喜欢 " + liked.size(), activeTab, drivingMode, tc, refreshTabsAndList[0], scrollToCurrentRef[0]);
                }
                for (Models.Playlist p : library.playlists) {
                    List<Models.Track> pl = filterByPlaylist(library, p.id);
                    if (!pl.isEmpty()) {
                        addSourcePill(act, tabStrip, "pl:" + p.id, p.name + " " + pl.size(), activeTab, drivingMode, tc, refreshTabsAndList[0], scrollToCurrentRef[0]);
                    }
                }

                String tabName = "当前队列";
                displayedTracks.clear();
                if ("queue".equals(activeTab[0])) {
                    displayedTracks.addAll(curQ);
                    tabName = "当前队列";
                } else if ("all".equals(activeTab[0])) {
                    displayedTracks.addAll(library.tracks);
                    tabName = "全部歌曲";
                } else if ("liked".equals(activeTab[0])) {
                    displayedTracks.addAll(liked);
                    tabName = "我喜欢";
                } else if (activeTab[0].startsWith("pl:")) {
                    try {
                        int pid = Integer.parseInt(activeTab[0].substring(3));
                        displayedTracks.addAll(filterByPlaylist(library, pid));
                        for (Models.Playlist p : library.playlists) {
                            if (p.id == pid) { tabName = p.name; break; }
                        }
                    } catch (Exception ignored) {
                        displayedTracks.addAll(curQ);
                    }
                } else {
                    displayedTracks.addAll(curQ);
                }

                hSub.setText(tabName + " · " + displayedTracks.size() + " 首");
                adapter.notifyDataSetChanged();
            }
        };

        locateBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                scrollToCurrent(act, listView, displayedTracks, true);
            }
        });

        modeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) {
                    svc.cyclePlayMode();
                    syncModeUi.run();
                    if ("queue".equals(activeTab[0])) {
                        refreshTabsAndList[0].run();
                    }
                }
            }
        });

        orderPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (displayedTracks.isEmpty()) return;
                MusicService svc = MusicService.getInstance();
                if (svc != null) {
                    svc.setPlayMode(MusicService.MODE_LOOP);
                    svc.setQueueAndPlay(new ArrayList<>(displayedTracks), 0);
                    if (callback != null && !"queue".equals(activeTab[0])) callback.onSourceChanged(activeTab[0]);
                    dlg.dismiss();
                }
            }
        });

        shufflePlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (displayedTracks.isEmpty()) return;
                MusicService svc = MusicService.getInstance();
                if (svc != null) {
                    svc.setQueueAndPlayShuffled(new ArrayList<>(displayedTracks));
                    if (callback != null && !"queue".equals(activeTab[0])) callback.onSourceChanged(activeTab[0]);
                    dlg.dismiss();
                }
            }
        });

        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= displayedTracks.size()) return;
                MusicService svc = MusicService.getInstance();
                if (svc != null) {
                    boolean sameLiveQueue = "queue".equals(activeTab[0])
                            && !svc.getQueue().isEmpty()
                            && svc.getQueue().size() == displayedTracks.size();
                    if (sameLiveQueue) {
                        svc.playIndex(position);
                    } else {
                        svc.setQueueAndPlay(new ArrayList<>(displayedTracks), position);
                        if (callback != null && !"queue".equals(activeTab[0])) callback.onSourceChanged(activeTab[0]);
                    }
                }
                dlg.dismiss();
            }
        });

        // Live state sync while open
        final MusicService.Listener liveListener = new MusicService.Listener() {
            @Override public void onStateChanged() {
                if (act.isFinishing() || !dlg.isShowing()) return;
                syncModeUi.run();
                if ("queue".equals(activeTab[0])) {
                    MusicService svc = MusicService.getInstance();
                    if (svc != null && !svc.getQueue().isEmpty()) {
                        displayedTracks.clear();
                        displayedTracks.addAll(svc.getQueue());
                        hSub.setText(AppI18n.t("当前队列 · " + displayedTracks.size() + " 首"));
                    }
                }
                adapter.notifyDataSetChanged();
                AppI18n.applyTree(sheet);
            }
        };
        MusicService.addListener(liveListener);
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface dialog) {
                MusicService.removeListener(liveListener);
            }
        });

        syncModeUi.run();
        refreshTabsAndList[0].run();
        AppI18n.init(act);
        AppI18n.applyTree(sheet);
        dlg.show();

        listView.post(new Runnable() {
            @Override public void run() {
                scrollToCurrent(act, listView, displayedTracks, false);
            }
        });
        return dlg;
    }

    private static LinearLayout makeCompactVectorAction(
            Context ctx, int iconType, String label, int color, boolean drivingMode
    ) {
        LinearLayout btn = new LinearLayout(ctx);
        btn.setOrientation(LinearLayout.HORIZONTAL);
        btn.setGravity(Gravity.CENTER_VERTICAL);
        btn.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));

        UiKit.IconView ico = new UiKit.IconView(ctx, iconType, color);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15));
        iLp.rightMargin = dp(ctx, 5);
        btn.addView(ico, iLp);

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(color);
        tv.setTextSize(drivingMode ? 13.5f : 12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setSingleLine(true);
        btn.addView(tv);
        UiKit.attachBounce(btn);
        return btn;
    }

    private static void addSourcePill(
            Context ctx,
            LinearLayout strip,
            final String key,
            String label,
            final String[] activeTab,
            boolean drivingMode,
            UiKit.ThemeColors tc,
            final Runnable onRefresh,
            final Runnable onScrollCur
    ) {
        boolean on = key.equals(activeTab[0]);
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(drivingMode ? 13.5f : 12.5f);
        tv.setTextColor(on ? tc.onAccentText : 0xB3FFFFFF);
        tv.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tv.setSingleLine(true);
        tv.setPadding(dp(ctx, 13), dp(ctx, 7), dp(ctx, 13), dp(ctx, 7));
        tv.setBackground(on
                ? UiKit.roundedBg(tc.accent, dp(ctx, 15), 0, 0)
                : UiKit.roundedBg(0x14FFFFFF, dp(ctx, 15), 0, 0));
        UiKit.attachBounce(tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(ctx, 8);
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (key.equals(activeTab[0])) return;
                activeTab[0] = key;
                onRefresh.run();
                onScrollCur.run();
            }
        });
        strip.addView(tv, lp);
    }

    private static void scrollToCurrent(Context ctx, ListView lv, List<Models.Track> list, boolean toastIfMissing) {
        MusicService svc = MusicService.getInstance();
        Models.Track cur = svc != null ? svc.getCurrentTrack() : null;
        if (cur == null || list.isEmpty()) return;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == cur.id) {
                int target = Math.max(0, i - 1);
                lv.smoothScrollToPositionFromTop(target, dp(ctx, 12), 220);
                return;
            }
        }
        if (toastIfMissing) {
            Toast.makeText(ctx, "当前播放歌曲不在此列表中", Toast.LENGTH_SHORT).show();
        }
    }

    private static void attachHandleSwipeDismiss(final Context ctx, View handleZone, final View sheet, final Dialog dlg) {
        final float threshold = dp(ctx, 76);
        handleZone.setOnTouchListener(new View.OnTouchListener() {
            private float startY = 0f;
            private boolean dragging = false;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startY = ev.getRawY();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dy = ev.getRawY() - startY;
                        if (dy > dp(ctx, 4)) {
                            dragging = true;
                            sheet.setTranslationY(dy);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        float totalDy = ev.getRawY() - startY;
                        if (dragging && totalDy >= threshold) {
                            sheet.animate().translationY(dp(ctx, 320)).alpha(0f).setDuration(150)
                                    .withEndAction(new Runnable() {
                                        @Override public void run() {
                                            try { dlg.dismiss(); } catch (Throwable ignored) {}
                                        }
                                    }).start();
                        } else {
                            sheet.animate().translationY(0f).setDuration(160).start();
                        }
                        dragging = false;
                        return true;
                }
                return false;
            }
        });
    }

    private static List<Models.Track> getLikedTracks(LocalStore.LibraryData library) {
        List<Models.Track> liked = new ArrayList<>();
        for (Models.Track t : library.tracks) {
            if (t.liked) liked.add(t);
        }
        return liked;
    }

    private static List<Models.Track> filterByPlaylist(LocalStore.LibraryData library, int pid) {
        List<Models.Track> out = new ArrayList<>();
        for (Models.Track t : library.tracks) {
            if (t.playlistIds.contains(pid)) out.add(t);
        }
        return out;
    }

    private static class RowHolder {
        LinearLayout row;
        TextView numTv;
        UiKit.EqualizerBarsView eqView;
        ImageView thumbIv;
        TextView titleTv;
        TextView hqBadge;
        TextView artistTv;
        TextView durTv;
        View hairline;
    }
}
