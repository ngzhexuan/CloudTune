package com.cloudtune.musichub;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CarModeActivity extends Activity implements MusicService.Listener {

    private LocalStore store;
    private LocalStore.LibraryData library = new LocalStore.LibraryData();

    private ImageView backdropIv;
    private ImageView coverIv;
    private TextView titleTv;
    private TextView artistTv;
    private TextView lyricPrevTv;
    private TextView lyricCurTv;
    private TextView lyricTransTv;
    private TextView lyricNextTv;
    private SeekBar seekBar;
    private TextView curTimeTv;
    private TextView totTimeTv;
    private UiKit.IconView playPauseIcon;
    private UiKit.IconView modeIcon;
    private TextView modeLbl;
    private TextView pickLbl;

    // Driving duration HUD timer state
    private TextView driveTimerTv;
    private boolean driveTimerRunning = true;
    private long driveTimerStartElapsedMs = 0L;
    private long driveTimerAccumulatedMs = 0L;

    // Unified Song Picker BottomSheet (shared component with MainActivity Queue Sheet)
    private Dialog activePickerDialog = null;

    private boolean seeking = false;
    private String activeKey = "";
    private int lastBackdropTrackId = -1;
    private Bitmap lastBackdropCover = null;
    private String lastLyricKey = "";
    private LinearLayout carRootCol;
    private View carScrimView;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateDrivingTimerUI();
            updateProgressAndLyrics();
            handler.postDelayed(this, 200);
        }
    };

    private interface ServiceAction {
        void run(MusicService svc);
    }

    private void withService(final ServiceAction action) {
        withServiceRetry(action, 0);
    }

    private void withServiceRetry(final ServiceAction action, final int attempt) {
        MusicService svc = MusicService.getInstance();
        if (svc != null) {
            action.run(svc);
            return;
        }
        if (attempt == 0) {
            try {
                startService(new Intent(this, MusicService.class));
            } catch (Exception ignored) {}
        }
        if (attempt < 8) {
            handler.postDelayed(new Runnable() {
                @Override public void run() { withServiceRetry(action, attempt + 1); }
            }, 120);
        } else {
            Toast.makeText(this, "播放服务启动较慢，请再点一次", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppI18n.init(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Ensure playback service is always running even when entering Car Mode directly!
        try {
            startService(new Intent(this, MusicService.class));
        } catch (Exception ignored) {}
        store = new LocalStore(this);
        library = store.loadLibrary();
        driveTimerAccumulatedMs = 0L;
        driveTimerStartElapsedMs = SystemClock.elapsedRealtime();
        driveTimerRunning = true;
        setContentView(buildCarUI());

        withService(new ServiceAction() {
            @Override
            public void run(MusicService svc) {
                if (svc.getCurrentTrack() == null && !library.tracks.isEmpty()) {
                    List<Models.Track> initial = library.tracks;
                    activeKey = "all";
                    for (Models.Playlist p : library.playlists) {
                        if (p.name.contains("驾车")) {
                            List<Models.Track> carList = filterByPlaylist(p.id);
                            if (!carList.isEmpty()) {
                                initial = carList;
                                activeKey = "pl:" + p.id;
                            }
                            break;
                        }
                    }
                    svc.setQueueIfEmpty(initial);
                } else {
                    activeKey = detectInitialActiveKey();
                }
                onStateChanged();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        library = store.loadLibrary();
        MusicService.addListener(this);
        onStateChanged();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        MusicService.removeListener(this);
        handler.removeCallbacks(ticker);
    }

    @Override
    protected void onDestroy() {
        driveTimerRunning = false;
        handler.removeCallbacks(ticker);
        if (activePickerDialog != null && activePickerDialog.isShowing()) {
            try { activePickerDialog.dismiss(); } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (activePickerDialog != null && activePickerDialog.isShowing()) {
            activePickerDialog.dismiss();
            return;
        }
        super.onBackPressed();
    }

    private String detectInitialActiveKey() {
        MusicService svc = MusicService.getInstance();
        if (svc == null || svc.getQueue().isEmpty()) return "all";
        List<Models.Track> q = svc.getQueue();
        if (q.size() == library.tracks.size()) return "all";
        for (Models.Playlist p : library.playlists) {
            List<Models.Track> pl = filterByPlaylist(p.id);
            if (!pl.isEmpty() && pl.size() == q.size() && pl.get(0).id == q.get(0).id) {
                return "pl:" + p.id;
            }
        }
        return "all";
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
    }

    private View buildCarUI() {
        FrameLayout outer = new FrameLayout(this);
        outer.setBackgroundColor(0xFF14151C);

        // Layer 1: High-intensity Gaussian blurred album art backdrop (never flat dead black)
        backdropIv = new ImageView(this);
        backdropIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdropIv.setAlpha(1f);
        outer.addView(backdropIv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer 2: Calm glare-free dark veil (adapts smoothly to Spotify pure dark vs Apple Music blur)
        carScrimView = new View(this);
        carScrimView.setBackgroundColor(0xCC0A0A0D);
        outer.addView(carScrimView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final LinearLayout root = new LinearLayout(this);
        carRootCol = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int topI, botI, leftI = 0, rightI = 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    topI = sys.top;
                    botI = sys.bottom;
                    leftI = sys.left;
                    rightI = sys.right;
                } else {
                    topI = insets.getSystemWindowInsetTop();
                    botI = insets.getSystemWindowInsetBottom();
                    leftI = insets.getSystemWindowInsetLeft();
                    rightI = insets.getSystemWindowInsetRight();
                }
                int swDp = getResources().getConfiguration().screenWidthDp;
                int extraH = swDp > 760 ? dp(Math.min(180, (swDp - 680) / 2f)) : 0;
                v.setPadding(dp(20) + Math.max(0, leftI) + extraH,
                        dp(12) + Math.max(0, topI),
                        dp(20) + Math.max(0, rightI) + extraH,
                        dp(18) + Math.max(0, botI));
                return insets;
            }
        });
        outer.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 1) Minimalist Single-Row Top Bar (ZERO borders, ZERO redundant playlist pill row)
        FrameLayout top = new FrameLayout(this);
        top.setMinimumHeight(dp(40));

        // Centered borderless driving timer pill: 14sp monospace #CCFFFFFF on #14FFFFFF
        driveTimerTv = new TextView(this);
        driveTimerTv.setText("本次驾驶 00:00:00");
        driveTimerTv.setTextColor(0xCCFFFFFF);
        driveTimerTv.setTextSize(14f);
        driveTimerTv.setTypeface(Typeface.MONOSPACE);
        driveTimerTv.setSingleLine(true);
        driveTimerTv.setGravity(Gravity.CENTER);
        driveTimerTv.setPadding(dp(14), dp(7), dp(14), dp(7));
        driveTimerTv.setBackground(UiKit.roundedBg(0x14FFFFFF, dp(16), 0, 0));
        UiKit.attachBounce(driveTimerTv);
        driveTimerTv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleDrivingTimer(); }
        });
        driveTimerTv.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                resetDrivingTimer();
                return true;
            }
        });
        top.addView(driveTimerTv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // Right borderless "退出" (14sp, no box, no border)
        TextView exitBtn = new TextView(this);
        exitBtn.setText("退出");
        exitBtn.setTextColor(0xCCFFFFFF);
        exitBtn.setTextSize(14f);
        exitBtn.setGravity(Gravity.CENTER);
        exitBtn.setPadding(dp(12), dp(8), dp(4), dp(8));
        UiKit.attachBounce(exitBtn);
        exitBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        top.addView(exitBtn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));
        root.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2) Compact Horizontal Track Info Bar (52dp rounded cover + 20sp bold title + 14sp artist)
        LinearLayout trackBar = new LinearLayout(this);
        trackBar.setOrientation(LinearLayout.HORIZONTAL);
        trackBar.setGravity(Gravity.CENTER_VERTICAL);
        trackBar.setPadding(dp(2), dp(14), dp(2), dp(8));
        UiKit.attachBounce(trackBar);
        trackBar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openBigSongPicker("queue"); }
        });

        coverIv = new ImageView(this);
        coverIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverIv.setBackground(UiKit.roundedBg(0x22FFFFFF, dp(10), 0, 0));
        coverIv.setClipToOutline(true);
        LinearLayout.LayoutParams covLp = new LinearLayout.LayoutParams(dp(52), dp(52));
        covLp.rightMargin = dp(12);
        trackBar.addView(coverIv, covLp);

        LinearLayout metaCol = new LinearLayout(this);
        metaCol.setOrientation(LinearLayout.VERTICAL);

        titleTv = new TextView(this);
        titleTv.setText("选择歌曲开始播放");
        titleTv.setTextColor(0xFFFFFFFF);
        titleTv.setTextSize(20f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);

        artistTv = new TextView(this);
        artistTv.setText("点此快速选歌");
        artistTv.setTextColor(0x8CFFFFFF);
        artistTv.setTextSize(14f);
        artistTv.setSingleLine(true);
        artistTv.setEllipsize(TextUtils.TruncateAt.END);
        artistTv.setPadding(0, dp(3), 0, 0);

        metaCol.addView(titleTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        metaCol.addView(artistTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        trackBar.addView(metaCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(trackBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 3) Bounded Center Lyrics Container (layout_weight=1, strict clipChildren/clipToPadding + >=16dp vertical safety margins)
        FrameLayout lyricsBounds = new FrameLayout(this);
        lyricsBounds.setClipChildren(true);
        lyricsBounds.setClipToPadding(true);
        lyricsBounds.setPadding(dp(20), dp(16), dp(20), dp(16));

        LinearLayout lyricsHero = new LinearLayout(this);
        lyricsHero.setOrientation(LinearLayout.VERTICAL);
        lyricsHero.setGravity(Gravity.CENTER);
        lyricsHero.setClipChildren(true);
        lyricsHero.setClipToPadding(true);

        lyricPrevTv = new TextView(this);
        lyricPrevTv.setText("");
        lyricPrevTv.setTextColor(0x4DFFFFFF);
        lyricPrevTv.setTextSize(15.5f);
        lyricPrevTv.setGravity(Gravity.CENTER);
        lyricPrevTv.setSingleLine(true);
        lyricPrevTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prevLp.bottomMargin = dp(14);
        lyricsHero.addView(lyricPrevTv, prevLp);

        lyricCurTv = new TextView(this);
        lyricCurTv.setText("专注驾驶 · 畅享音乐");
        lyricCurTv.setTextColor(0xFFFFFFFF);
        lyricCurTv.setTextSize(24f);
        lyricCurTv.setTypeface(Typeface.DEFAULT_BOLD);
        lyricCurTv.getPaint().setFakeBoldText(true);
        lyricCurTv.setShadowLayer(12f, 0f, 0f, 0x55FFFFFF);
        lyricCurTv.setLineSpacing(0f, 1.2f);
        lyricCurTv.setGravity(Gravity.CENTER);
        lyricCurTv.setMaxLines(2);
        lyricCurTv.setEllipsize(TextUtils.TruncateAt.END);
        lyricsHero.addView(lyricCurTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        lyricTransTv = new TextView(this);
        lyricTransTv.setText("");
        lyricTransTv.setTextColor(0xE8FFFFFF);
        lyricTransTv.setTextSize(18f);
        lyricTransTv.setTypeface(Typeface.DEFAULT_BOLD);
        lyricTransTv.getPaint().setFakeBoldText(true);
        lyricTransTv.setShadowLayer(8f, 0f, 0f, 0x44FFFFFF);
        lyricTransTv.setLineSpacing(0f, 1.18f);
        lyricTransTv.setGravity(Gravity.CENTER);
        lyricTransTv.setMaxLines(2);
        lyricTransTv.setEllipsize(TextUtils.TruncateAt.END);
        lyricTransTv.setPadding(0, dp(8), 0, 0);
        lyricTransTv.setVisibility(View.GONE);
        lyricsHero.addView(lyricTransTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        lyricNextTv = new TextView(this);
        lyricNextTv.setText("");
        lyricNextTv.setTextColor(0x4DFFFFFF);
        lyricNextTv.setTextSize(15.5f);
        lyricNextTv.setGravity(Gravity.CENTER);
        lyricNextTv.setSingleLine(true);
        lyricNextTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nextLp.topMargin = dp(14);
        lyricsHero.addView(lyricNextTv, nextLp);

        lyricsBounds.addView(lyricsHero, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lbLp.topMargin = dp(6);
        lbLp.bottomMargin = dp(6);
        root.addView(lyricsBounds, lbLp);

        // 4) Ultra-Slim 3dp Pure-White Progress Line + 12sp #73FFFFFF Timestamps
        LinearLayout progRow = new LinearLayout(this);
        progRow.setOrientation(LinearLayout.HORIZONTAL);
        progRow.setGravity(Gravity.CENTER_VERTICAL);
        progRow.setPadding(dp(2), dp(4), dp(2), dp(8));

        curTimeTv = new TextView(this);
        curTimeTv.setText("00:00");
        curTimeTv.setTextColor(0x73FFFFFF);
        curTimeTv.setTextSize(12f);
        curTimeTv.setTypeface(Typeface.MONOSPACE);

        totTimeTv = new TextView(this);
        totTimeTv.setText("00:00");
        totTimeTv.setTextColor(0x73FFFFFF);
        totTimeTv.setTextSize(12f);
        totTimeTv.setTypeface(Typeface.MONOSPACE);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        styleMinimalWhiteSeekBar(seekBar);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {}
            @Override public void onStartTrackingTouch(SeekBar sb) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                seeking = false;
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.seekTo((int) (svc.getDurationMs() * (sb.getProgress() / 1000.0)));
            }
        });
        progRow.addView(curTimeTv);
        LinearLayout.LayoutParams skLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        skLp.leftMargin = dp(8);
        skLp.rightMargin = dp(8);
        progRow.addView(seekBar, skLp);
        progRow.addView(totTimeTv);
        root.addView(progRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 5) Borderless Modern Transport Controls: 64dp Prev (32dp white) | 76dp Pure-White Circle Play (#111111 icon) | 64dp Next (32dp white)
        LinearLayout bigRow = new LinearLayout(this);
        bigRow.setOrientation(LinearLayout.HORIZONTAL);
        bigRow.setGravity(Gravity.CENTER);
        bigRow.setPadding(0, dp(10), 0, dp(14));

        FrameLayout prevBtn = new FrameLayout(this);
        UiKit.IconView prevIco = new UiKit.IconView(this, UiKit.IconView.PREV, 0xFFFFFFFF);
        prevBtn.addView(prevIco, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        UiKit.attachBounce(prevBtn);
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                withService(new ServiceAction() {
                    @Override public void run(MusicService svc) {
                        if (svc.getQueue().isEmpty() && !library.tracks.isEmpty()) svc.setQueueAndPlay(library.tracks, 0);
                        else svc.prev();
                    }
                });
            }
        });

        FrameLayout playCircle = new FrameLayout(this);
        playCircle.setBackground(UiKit.roundedBg(0xFFFFFFFF, dp(99), 0, 0));
        playCircle.setElevation(dp(8));
        playPauseIcon = new UiKit.IconView(this, UiKit.IconView.PLAY, 0xFF111111);
        playCircle.addView(playPauseIcon, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        UiKit.attachBounce(playCircle);
        playCircle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                withService(new ServiceAction() {
                    @Override public void run(MusicService svc) {
                        if (svc.getQueue().isEmpty() && !library.tracks.isEmpty()) svc.setQueueAndPlay(library.tracks, 0);
                        else svc.togglePlay();
                    }
                });
            }
        });

        FrameLayout nextBtn = new FrameLayout(this);
        UiKit.IconView nextIco = new UiKit.IconView(this, UiKit.IconView.NEXT, 0xFFFFFFFF);
        nextBtn.addView(nextIco, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        UiKit.attachBounce(nextBtn);
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                withService(new ServiceAction() {
                    @Override public void run(MusicService svc) {
                        if (svc.getQueue().isEmpty() && !library.tracks.isEmpty()) svc.setQueueAndPlay(library.tracks, 0);
                        else svc.next();
                    }
                });
            }
        });

        LinearLayout.LayoutParams prevBtnLp = new LinearLayout.LayoutParams(dp(64), dp(64));
        prevBtnLp.rightMargin = dp(28);
        LinearLayout.LayoutParams playBtnLp = new LinearLayout.LayoutParams(dp(76), dp(76));
        playBtnLp.rightMargin = dp(28);
        bigRow.addView(prevBtn, prevBtnLp);
        bigRow.addView(playCircle, playBtnLp);
        bigRow.addView(nextBtn, new LinearLayout.LayoutParams(dp(64), dp(64)));
        root.addView(bigRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 6) Bottom Borderless Minimalist Aux Row: Mode + Song Picker (ZERO boxes, ZERO borders!)
        LinearLayout secRow = new LinearLayout(this);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        secRow.setGravity(Gravity.CENTER);

        LinearLayout modeTile = new LinearLayout(this);
        modeTile.setOrientation(LinearLayout.HORIZONTAL);
        modeTile.setGravity(Gravity.CENTER);
        modeTile.setMinimumHeight(dp(48));
        modeTile.setPadding(dp(16), dp(10), dp(16), dp(10));
        modeIcon = new UiKit.IconView(this, UiKit.IconView.LOOP, 0xB3FFFFFF);
        modeLbl = new TextView(this);
        modeLbl.setText("顺序循环");
        modeLbl.setTextColor(0xB3FFFFFF);
        modeLbl.setTextSize(14f);
        modeLbl.setSingleLine(true);
        LinearLayout.LayoutParams mIcoLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        mIcoLp.rightMargin = dp(7);
        modeTile.addView(modeIcon, mIcoLp);
        modeTile.addView(modeLbl);
        UiKit.attachBounce(modeTile);
        modeTile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.cyclePlayMode();
            }
        });

        LinearLayout pickTile = new LinearLayout(this);
        pickTile.setOrientation(LinearLayout.HORIZONTAL);
        pickTile.setGravity(Gravity.CENTER);
        pickTile.setMinimumHeight(dp(48));
        pickTile.setPadding(dp(16), dp(10), dp(16), dp(10));
        UiKit.IconView qIco = new UiKit.IconView(this, UiKit.IconView.QUEUE, 0xB3FFFFFF);
        pickLbl = new TextView(this);
        pickLbl.setText("选歌列表");
        pickLbl.setTextColor(0xB3FFFFFF);
        pickLbl.setTextSize(14f);
        pickLbl.setSingleLine(true);
        LinearLayout.LayoutParams qIcoLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        qIcoLp.rightMargin = dp(7);
        pickTile.addView(qIco, qIcoLp);
        pickTile.addView(pickLbl);
        UiKit.attachBounce(pickTile);
        pickTile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openBigSongPicker("queue"); }
        });

        secRow.addView(modeTile, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        secRow.addView(pickTile, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(secRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AppI18n.applyTree(outer);
        return outer;
    }

    private void styleMinimalWhiteSeekBar(SeekBar sb) {
        int h = dp(3);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x26FFFFFF);
        bg.setCornerRadius(h);
        bg.setSize(-1, h);

        GradientDrawable prog = new GradientDrawable();
        prog.setColor(0xFFFFFFFF);
        prog.setCornerRadius(h);
        prog.setSize(-1, h);

        android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(
                prog, Gravity.LEFT, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{bg, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        ld.setLayerHeight(0, h);
        ld.setLayerGravity(0, Gravity.CENTER_VERTICAL);
        ld.setLayerHeight(1, h);
        ld.setLayerGravity(1, Gravity.CENTER_VERTICAL);
        sb.setProgressDrawable(ld);

        int th = dp(10);
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(0xFFFFFFFF);
        thumb.setSize(th, th);
        sb.setThumb(thumb);
        sb.setSplitTrack(false);
    }

    private void toggleDrivingTimer() {
        long now = SystemClock.elapsedRealtime();
        if (driveTimerRunning) {
            driveTimerAccumulatedMs += Math.max(0L, now - driveTimerStartElapsedMs);
            driveTimerRunning = false;
        } else {
            driveTimerStartElapsedMs = now;
            driveTimerRunning = true;
        }
        updateDrivingTimerUI();
    }

    private void resetDrivingTimer() {
        driveTimerAccumulatedMs = 0L;
        driveTimerStartElapsedMs = SystemClock.elapsedRealtime();
        driveTimerRunning = true;
        updateDrivingTimerUI();
        Toast.makeText(this, AppI18n.t("本次驾驶计时已归零"), Toast.LENGTH_SHORT).show();
    }

    private void updateDrivingTimerUI() {
        if (driveTimerTv == null) return;
        long totalMs = driveTimerAccumulatedMs;
        if (driveTimerRunning) {
            totalMs += Math.max(0L, SystemClock.elapsedRealtime() - driveTimerStartElapsedMs);
        }
        long totalSec = totalMs / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        String tStr = String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
        if (driveTimerRunning) {
            driveTimerTv.setText(AppI18n.t("本次驾驶 " + tStr));
            driveTimerTv.setTextColor(0xCCFFFFFF);
        } else {
            driveTimerTv.setText(AppI18n.t("已暂停 " + tStr));
            driveTimerTv.setTextColor(0xFFFDE68A);
        }
    }

    private void openBigSongPicker(String initialTab) {
        if (library.tracks.isEmpty()) {
            Toast.makeText(this, AppI18n.t("请先回到首页同步或导入歌曲"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (activePickerDialog != null && activePickerDialog.isShowing()) {
            activePickerDialog.dismiss();
        }
        activePickerDialog = UnifiedQueueSheet.show(
                this,
                library,
                (initialTab == null || initialTab.isEmpty()) ? "queue" : initialTab,
                true,
                new UnifiedQueueSheet.SelectionCallback() {
                    @Override public void onSourceChanged(String tabKey) {
                        activeKey = tabKey;
                    }
                }
        );
    }

    private List<Models.Track> getLikedTracks() {
        List<Models.Track> liked = new ArrayList<>();
        for (Models.Track t : library.tracks) {
            if (t.liked) liked.add(t);
        }
        return liked;
    }

    private List<Models.Track> filterByPlaylist(int pid) {
        List<Models.Track> out = new ArrayList<>();
        for (Models.Track t : library.tracks) {
            if (t.playlistIds.contains(pid)) out.add(t);
        }
        return out;
    }

    @Override
    public void onStateChanged() {
        MusicService svc = MusicService.getInstance();
        if (svc == null) return;
        Models.Track t = svc.getCurrentTrack();
        boolean playing = svc.isPlaying();
        playPauseIcon.setIcon(playing ? UiKit.IconView.PAUSE : UiKit.IconView.PLAY);

        int m = svc.getPlayMode();
        modeIcon.setIcon(m == MusicService.MODE_SHUFFLE
                ? UiKit.IconView.SHUFFLE
                : (m == MusicService.MODE_SINGLE ? UiKit.IconView.SINGLE : UiKit.IconView.LOOP));
        modeLbl.setText(AppI18n.t(m == MusicService.MODE_SHUFFLE ? "随机播放" : (m == MusicService.MODE_SINGLE ? "单曲循环" : "顺序循环")));

        int qSize = svc.getQueue().isEmpty() ? library.tracks.size() : svc.getQueue().size();
        if (pickLbl != null) {
            pickLbl.setText(AppI18n.t("选歌列表 " + qSize));
        }

        if (carScrimView != null && store != null) {
            carScrimView.setBackgroundColor(LocalStore.STYLE_SPOTIFY_DARK.equals(store.getUiStylePreset())
                    ? 0xF0121212 : 0xCC0A0A0D);
        }

        if (t != null) {
            titleTv.setText(t.title);
            artistTv.setText(t.artist);
            Bitmap cov = svc.getCurrentCoverBitmap();
            if (cov != null) coverIv.setImageBitmap(cov);
            else coverIv.setImageDrawable(null);

            if (lastBackdropTrackId != t.id || (cov != null && cov != lastBackdropCover)) {
                lastBackdropTrackId = t.id;
                lastBackdropCover = cov;
                // High-intensity Gaussian blur (full color beneath exact #CC0A0A0D 80% dark mask)
                Bitmap blurred = UiKit.makeDarkBlurredBackdrop(cov, 0.90f, 40, 6);
                if (blurred != null) {
                    backdropIv.setBackground(null);
                    backdropIv.setImageBitmap(blurred);
                    backdropIv.setAlpha(0f);
                    backdropIv.animate().alpha(1f).setDuration(420).start();
                } else {
                    backdropIv.setImageDrawable(null);
                    int tint = 0xFF3A2438;
                    try {
                        int parsed = Color.parseColor(t.themeColor);
                        tint = Color.rgb(
                                Math.max(36, (int) (Color.red(parsed) * 0.72f)),
                                Math.max(32, (int) (Color.green(parsed) * 0.72f)),
                                Math.max(42, (int) (Color.blue(parsed) * 0.72f))
                        );
                    } catch (Exception ignored) {}
                    backdropIv.setBackground(new GradientDrawable(
                            GradientDrawable.Orientation.TOP_BOTTOM,
                            new int[]{tint, 0xFF1F2233, 0xFF141620}
                    ));
                    backdropIv.setAlpha(1f);
                }
            }
        }
        updateProgressAndLyrics();
    }

    private void updateProgressAndLyrics() {
        MusicService svc = MusicService.getInstance();
        if (svc == null || svc.getCurrentTrack() == null) return;
        int pos = svc.getCurrentPositionMs();
        int dur = svc.getDurationMs();
        if (!seeking && dur > 0) {
            seekBar.setProgress((int) (pos * 1000L / dur));
            curTimeTv.setText(Models.formatMs(pos));
            totTimeTv.setText(Models.formatMs(dur));
        }

        List<Models.LyricLine> lrc = svc.getCurrentLyrics();
        String prevTxt = "";
        String curTxt;
        String transTxt = "";
        String nextTxt = "";
        if (lrc == null || lrc.isEmpty()) {
            curTxt = svc.getCurrentTrack().title;
            nextTxt = svc.getCurrentTrack().artist;
        } else if (lrc.get(0).timeMs < 0) {
            curTxt = lrc.get(0).text;
            nextTxt = lrc.size() > 1 ? lrc.get(1).text : "";
        } else {
            long adj = pos + (long) (svc.getCurrentTrack().lyricsOffset * 1000.0);
            int idx = -1;
            for (int i = 0; i < lrc.size(); i++) {
                long startMs = lrc.get(i).timeMs;
                long endMs = (i + 1 < lrc.size()) ? lrc.get(i + 1).timeMs : Long.MAX_VALUE;
                if (adj + 80 >= startMs && adj + 80 < endMs) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                idx = (adj + 80 >= lrc.get(lrc.size() - 1).timeMs) ? (lrc.size() - 1) : 0;
            }
            prevTxt = idx > 0 ? lrc.get(idx - 1).text : "";
            curTxt = lrc.get(idx).text;
            String tr = lrc.get(idx).trans;
            if (tr != null && !tr.isEmpty()) {
                transTxt = tr;
            }
            nextTxt = idx + 1 < lrc.size() ? lrc.get(idx + 1).text : "";
        }

        // Auto-adapt font size for long lines (> 18 chars) so lyrics NEVER overflow their bounded container
        int curLen = curTxt != null ? curTxt.trim().length() : 0;
        float targetCurSp;
        if (curLen > 28) targetCurSp = 18f;
        else if (curLen > 18) targetCurSp = 19.5f;
        else if (curLen > 14) targetCurSp = 22f;
        else targetCurSp = 24.5f;

        int transLen = transTxt.trim().length();
        float targetTransSp = transLen > 22 ? 15.5f : 17.5f;

        String lyricKey = curTxt + "\u0001" + transTxt;
        if (!lyricKey.equals(lastLyricKey)) {
            lastLyricKey = lyricKey;
            lyricCurTv.setTextSize(targetCurSp);
            lyricCurTv.setTextColor(0xFFFFFFFF);
            lyricCurTv.setTypeface(Typeface.DEFAULT_BOLD);
            lyricCurTv.getPaint().setFakeBoldText(true);
            lyricCurTv.setAlpha(0.42f);
            lyricCurTv.setText(curTxt);
            lyricCurTv.animate().alpha(1f).setDuration(200).start();

            if (!transTxt.isEmpty()) {
                lyricTransTv.setTextSize(targetTransSp);
                lyricTransTv.setTextColor(0xE8FFFFFF);
                lyricTransTv.setTypeface(Typeface.DEFAULT_BOLD);
                lyricTransTv.getPaint().setFakeBoldText(true);
                lyricTransTv.setAlpha(0.42f);
                lyricTransTv.setText(transTxt);
                lyricTransTv.setVisibility(View.VISIBLE);
                lyricTransTv.animate().alpha(1f).setDuration(200).start();
            } else {
                lyricTransTv.setVisibility(View.GONE);
            }
        }
        lyricPrevTv.setText(prevTxt);
        lyricPrevTv.setVisibility(prevTxt.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        lyricNextTv.setText(nextTxt);
        lyricNextTv.setVisibility(nextTxt.isEmpty() ? View.INVISIBLE : View.VISIBLE);
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
