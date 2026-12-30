package com.cloudtune.musichub;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.widget.NestedScrollView;
import androidx.media3.common.util.UnstableApi;

import java.util.Locale;

/**
 * Full-screen dark Audio & Output Settings page (Page B):
 * Cleanly decoupled from the Equalizer UI, hosting low-frequency engine controls:
 * - Output strategy (Standard / AAudio High-Precision / USB Bit-Perfect Direct)
 * - Soft-Clipping Limiter toggle (modern Switch)
 * - Gapless Playback indicator
 * - Crossfade slider (0~5s)
 * - ReplayGain toggle + Track / Album mode selector
 * - Live Audio Signal Chain detail viewer
 */
@UnstableApi
public class AudioOutputActivity extends Activity implements MusicService.Listener {

    private AudioConfigStore cfg;
    private final LinearLayout[] outputRows = new LinearLayout[3];
    private final View[] outputDots = new View[3];
    private final TextView[] outputTitles = new TextView[3];
    private TextView routeInfoTv;
    private LinearLayout routeInfoCard;
    private TextView rgTrackBtn;
    private TextView rgAlbumBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppI18n.init(this);
        cfg = new AudioConfigStore(getApplicationContext());
        View root = buildContentView();
        setContentView(root);
        refreshOutputSelection();
        AppI18n.applyTree(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        MusicService.addListener(this);
        refreshOutputSelection();
    }

    @Override
    protected void onPause() {
        super.onPause();
        MusicService.removeListener(this);
    }

    @Override
    public void onStateChanged() {
        runOnUiThread(new Runnable() {
            @Override public void run() { refreshOutputSelection(); }
        });
    }

    private View buildContentView() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF0E111A, 0xFF0A0C12, 0xFF08090E}
        ));

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int topInset;
                int botInset;
                int leftInset = 0;
                int rightInset = 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    topInset = sys.top;
                    botInset = sys.bottom;
                    leftInset = sys.left;
                    rightInset = sys.right;
                } else {
                    topInset = insets.getSystemWindowInsetTop();
                    botInset = insets.getSystemWindowInsetBottom();
                    leftInset = insets.getSystemWindowInsetLeft();
                    rightInset = insets.getSystemWindowInsetRight();
                }
                int swDp = getResources().getConfiguration().screenWidthDp;
                int extraH = swDp > 740 ? dp(Math.min(180, (swDp - 680) / 2f)) : 0;
                v.setPadding(Math.max(0, leftInset) + extraH, Math.max(0, topInset),
                        Math.max(0, rightInset) + extraH, Math.max(0, botInset));
                return insets;
            }
        });

        // 1) Minimalist Top Bar (56dp)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(6), dp(14), dp(6));

        TextView backBtn = new TextView(this);
        backBtn.setText("←");
        backBtn.setTextColor(0xFFE5E9F4);
        backBtn.setTextSize(20f);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setBackground(UiKit.roundedBg(0x16FFFFFF, dp(12), 0x18FFFFFF, dp(1)));
        UiKit.attachBounce(backBtn);
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        LinearLayout.LayoutParams bkLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        bkLp.rightMargin = dp(12);
        topBar.addView(backBtn, bkLp);

        TextView titleTv = new TextView(this);
        titleTv.setText("音质与输出");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(18f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        topBar.addView(titleTv);
        root.addView(topBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        // 2) Scrollable Grouped Settings
        NestedScrollView sv = new NestedScrollView(this);
        sv.setNestedScrollingEnabled(true);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(6), dp(16), dp(28));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- Section 1: Output Route ----
        body.addView(makeGroupLabel("输出模式"));

        LinearLayout outCard = makeGroupCard();
        String[] modeNames = new String[]{"标准模式", "高清原生", "USB 独占直通"};
        String[] modeSubs = new String[]{
                "兼容所有耳机、蓝牙与扬声器",
                "低延迟高清播放，减少系统重采样",
                "外接 USB 声卡直通输出，自动关闭音效"
        };
        for (int i = 0; i < 3; i++) {
            final int modeIdx = i;
            if (i > 0) outCard.addView(makeHairline());
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(15), dp(13), dp(15), dp(13));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    MusicService svc = MusicService.getInstance();
                    if (svc != null) {
                        svc.applyOutputModeNow(modeIdx);
                        AudioOutputController.RouteState rs = svc.getRouteState();
                        if (modeIdx == AudioConfigStore.OUTPUT_USB_BIT_PERFECT && !rs.bitPerfectActive) {
                            String tip = (rs.fallbackReason != null && !rs.fallbackReason.isEmpty())
                                    ? rs.fallbackReason : "未检测到支持源码直通的 USB DAC，已回退至 AAudio";
                            Toast.makeText(AudioOutputActivity.this, tip, Toast.LENGTH_LONG).show();
                        }
                    } else {
                        cfg.setOutputMode(modeIdx);
                    }
                    refreshOutputSelection();
                }
            });

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView tTv = new TextView(this);
            tTv.setText(modeNames[i]);
            tTv.setTextColor(Color.WHITE);
            tTv.setTextSize(14.5f);
            tTv.setTypeface(Typeface.DEFAULT_BOLD);
            TextView sTv = new TextView(this);
            sTv.setText(modeSubs[i]);
            sTv.setTextColor(0xFF8C94AA);
            sTv.setTextSize(12f);
            sTv.setPadding(0, dp(3), dp(10), 0);
            sTv.setLineSpacing(dp(1.5f), 1.06f);
            col.addView(tTv);
            col.addView(sTv);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            View radioDot = new View(this);
            row.addView(radioDot, new LinearLayout.LayoutParams(dp(18), dp(18)));

            outputRows[i] = row;
            outputDots[i] = radioDot;
            outputTitles[i] = tTv;
            outCard.addView(row);
        }
        body.addView(outCard, sectionLp(10));

        // Live hardware route summary card
        routeInfoCard = new LinearLayout(this);
        routeInfoCard.setOrientation(LinearLayout.VERTICAL);
        routeInfoCard.setPadding(dp(14), dp(11), dp(14), dp(11));
        routeInfoCard.setBackground(UiKit.roundedBg(0xFF141824, dp(14), 0x1FFFFFFF, dp(1)));
        routeInfoTv = new TextView(this);
        routeInfoTv.setTextColor(0xFFCBD5E1);
        routeInfoTv.setTextSize(12f);
        routeInfoTv.setLineSpacing(dp(2.5f), 1.12f);
        routeInfoCard.addView(routeInfoTv);
        body.addView(routeInfoCard, sectionLp(18));

        // ---- Section 2: Playback & Level Processing ----
        body.addView(makeGroupLabel("播放与音量"));

        LinearLayout procCard = makeGroupCard();

        // 2.1 Soft-Clipping Limiter (modern Switch)
        procCard.addView(makeSwitchRow(
                "防破音保护",
                "音量增益过高时自动柔和防破音",
                cfg.isLimiterEnabled(),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean isChecked) {
                        cfg.setLimiterEnabled(isChecked);
                        applyToService();
                    }
                }
        ));
        procCard.addView(makeHairline());

        // 2.2 Gapless Playback status row
        LinearLayout gapRow = new LinearLayout(this);
        gapRow.setOrientation(LinearLayout.HORIZONTAL);
        gapRow.setGravity(Gravity.CENTER_VERTICAL);
        gapRow.setPadding(dp(15), dp(13), dp(15), dp(13));
        LinearLayout gapCol = new LinearLayout(this);
        gapCol.setOrientation(LinearLayout.VERTICAL);
        TextView gapT = new TextView(this);
        gapT.setText("无缝播放");
        gapT.setTextColor(Color.WHITE);
        gapT.setTextSize(14.5f);
        gapT.setTypeface(Typeface.DEFAULT_BOLD);
        TextView gapS = new TextView(this);
        gapS.setText("切歌平滑衔接，没有静音停顿");
        gapS.setTextColor(0xFF8C94AA);
        gapS.setTextSize(12f);
        gapS.setPadding(0, dp(2), 0, 0);
        gapCol.addView(gapT);
        gapCol.addView(gapS);
        gapRow.addView(gapCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView gapBadge = new TextView(this);
        gapBadge.setText("已开启");
        gapBadge.setTextColor(0xFF6EE7B7);
        gapBadge.setTextSize(12f);
        gapBadge.setTypeface(Typeface.DEFAULT_BOLD);
        gapRow.addView(gapBadge);
        procCard.addView(gapRow);
        procCard.addView(makeHairline());

        // 2.3 Crossfade slider (0~5s)
        LinearLayout cfWrap = new LinearLayout(this);
        cfWrap.setOrientation(LinearLayout.VERTICAL);
        cfWrap.setPadding(dp(15), dp(12), dp(15), dp(10));

        LinearLayout cfHead = new LinearLayout(this);
        cfHead.setOrientation(LinearLayout.HORIZONTAL);
        cfHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView cfTitle = new TextView(this);
        cfTitle.setText("切歌淡入淡出");
        cfTitle.setTextColor(Color.WHITE);
        cfTitle.setTextSize(14.5f);
        cfTitle.setTypeface(Typeface.DEFAULT_BOLD);
        cfHead.addView(cfTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView cfValTv = new TextView(this);
        cfValTv.setText(formatCrossfade(cfg.getCrossfadeSec()));
        cfValTv.setTextColor(0xFFFDE68A);
        cfValTv.setTextSize(12.5f);
        cfValTv.setTypeface(Typeface.MONOSPACE);
        cfHead.addView(cfValTv);
        cfWrap.addView(cfHead);

        SlimCenterSliderView cfSlider = new SlimCenterSliderView(this);
        cfSlider.configure(0f, 5f, 0.5f, false, 0xFFEC4141, 0xFFF59E0B);
        cfSlider.setValue(cfg.getCrossfadeSec());
        cfSlider.setOnValueChangeListener(new SlimCenterSliderView.OnValueChangeListener() {
            @Override public void onValueChanged(float value, boolean fromUser) {
                if (!fromUser) return;
                cfValTv.setText(formatCrossfade(value));
                cfg.setCrossfadeSec(value);
                applyToService();
            }
        });
        LinearLayout.LayoutParams cfsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        cfsLp.topMargin = dp(4);
        cfWrap.addView(cfSlider, cfsLp);
        procCard.addView(cfWrap);
        procCard.addView(makeHairline());

        // 2.4 ReplayGain toggle + Track / Album mode segment
        procCard.addView(makeSwitchRow(
                "音量均衡",
                "自动平衡不同歌曲之间的音量大小",
                cfg.isReplayGainEnabled(),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean isChecked) {
                        cfg.setReplayGainEnabled(isChecked);
                        applyToService();
                    }
                }
        ));

        LinearLayout rgModeRow = new LinearLayout(this);
        rgModeRow.setOrientation(LinearLayout.HORIZONTAL);
        rgModeRow.setGravity(Gravity.CENTER_VERTICAL);
        rgModeRow.setPadding(dp(15), 0, dp(15), dp(14));

        TextView rgModeLbl = new TextView(this);
        rgModeLbl.setText("增益策略");
        rgModeLbl.setTextColor(0xFF94A3B8);
        rgModeLbl.setTextSize(12.5f);
        rgModeRow.addView(rgModeLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout segWrap = new LinearLayout(this);
        segWrap.setOrientation(LinearLayout.HORIZONTAL);
        segWrap.setPadding(dp(3), dp(3), dp(3), dp(3));
        segWrap.setBackground(UiKit.roundedBg(0xFF0E111B, dp(11), 0x1EFFFFFF, dp(1)));

        rgTrackBtn = makeSegBtn("曲目增益", AudioConfigStore.RG_MODE_TRACK);
        rgAlbumBtn = makeSegBtn("专辑增益", AudioConfigStore.RG_MODE_ALBUM);
        segWrap.addView(rgTrackBtn);
        segWrap.addView(rgAlbumBtn);
        rgModeRow.addView(segWrap);
        procCard.addView(rgModeRow);
        refreshRgSegStyles();

        body.addView(procCard, sectionLp(18));

        // ---- Section 3: Signal Chain Details ----
        body.addView(makeGroupLabel("更多"));

        LinearLayout diagCard = makeGroupCard();
        LinearLayout chainRow = new LinearLayout(this);
        chainRow.setOrientation(LinearLayout.HORIZONTAL);
        chainRow.setGravity(Gravity.CENTER_VERTICAL);
        chainRow.setPadding(dp(15), dp(14), dp(15), dp(14));
        UiKit.attachBounce(chainRow);
        chainRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) {
                    AudioConsoleDialogs.showAudioChainSheet(AudioOutputActivity.this, svc);
                } else {
                    Toast.makeText(AudioOutputActivity.this, "播放服务尚未启动", Toast.LENGTH_SHORT).show();
                }
            }
        });

        LinearLayout chCol = new LinearLayout(this);
        chCol.setOrientation(LinearLayout.VERTICAL);
        TextView chT = new TextView(this);
        chT.setText("查看音质详情");
        chT.setTextColor(Color.WHITE);
        chT.setTextSize(14.5f);
        chT.setTypeface(Typeface.DEFAULT_BOLD);
        TextView chS = new TextView(this);
        chS.setText("查看当前歌曲格式、采样率与输出状态");
        chS.setTextColor(0xFF8C94AA);
        chS.setTextSize(12f);
        chS.setPadding(0, dp(2), 0, 0);
        chCol.addView(chT);
        chCol.addView(chS);
        chainRow.addView(chCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView chev = new TextView(this);
        chev.setText("›");
        chev.setTextColor(0xFF6B7388);
        chev.setTextSize(22f);
        chainRow.addView(chev);
        diagCard.addView(chainRow);
        body.addView(diagCard, sectionLp(8));

        return root;
    }

    private TextView makeSegBtn(String label, final int mode) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(5.5f), dp(12), dp(5.5f));
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                cfg.setReplayGainMode(mode);
                refreshRgSegStyles();
                applyToService();
            }
        });
        return tv;
    }

    private void refreshRgSegStyles() {
        boolean isAlbum = cfg.getReplayGainMode() == AudioConfigStore.RG_MODE_ALBUM;
        if (rgTrackBtn != null) {
            rgTrackBtn.setTextColor(!isAlbum ? Color.WHITE : 0xFF8C94AA);
            rgTrackBtn.setBackground(!isAlbum ? UiKit.roundedBg(0xFFEC4141, dp(8), 0, 0) : null);
        }
        if (rgAlbumBtn != null) {
            rgAlbumBtn.setTextColor(isAlbum ? Color.WHITE : 0xFF8C94AA);
            rgAlbumBtn.setBackground(isAlbum ? UiKit.roundedBg(0xFFEC4141, dp(8), 0, 0) : null);
        }
    }

    private void refreshOutputSelection() {
        int sel = cfg.getOutputMode();
        for (int i = 0; i < 3; i++) {
            boolean on = (i == sel);
            int accent = (i == 2) ? 0xFF10B981 : 0xFFEC4141;
            if (outputTitles[i] != null) {
                outputTitles[i].setTextColor(on ? Color.WHITE : 0xFFD0D6E4);
            }
            if (outputDots[i] != null) {
                GradientDrawable gd = new GradientDrawable();
                gd.setShape(GradientDrawable.OVAL);
                if (on) {
                    gd.setColor(accent);
                    gd.setStroke(dp(3), 0x44FFFFFF);
                } else {
                    gd.setColor(Color.TRANSPARENT);
                    gd.setStroke(dp(1.5f), 0xFF475068);
                }
                outputDots[i].setBackground(gd);
            }
        }

        MusicService svc = MusicService.getInstance();
        AudioOutputController.RouteState rs = svc != null ? svc.getRouteState() : null;
        StringBuilder sb = new StringBuilder();
        if (rs != null) {
            sb.append("当前通路：").append(rs.outputTitle);
            sb.append("\n输出设备：").append(rs.deviceName);
            if (rs.bitPerfectActive && rs.negotiatedSampleRate > 0) {
                sb.append("\n协商规格：").append(AudioOutputController.formatSampleRateKhz(rs.negotiatedSampleRate));
                if (rs.negotiatedEncoding != null && !rs.negotiatedEncoding.isEmpty()) {
                    sb.append(" · ").append(rs.negotiatedEncoding);
                }
            }
            if (rs.fallbackReason != null && !rs.fallbackReason.isEmpty()) {
                sb.append("\n状态说明：").append(rs.fallbackReason);
            }
            routeInfoTv.setTextColor(rs.bitPerfectActive ? 0xFF6EE7B7 : 0xFFCBD5E1);
            routeInfoCard.setBackground(UiKit.roundedBg(
                    rs.bitPerfectActive ? 0x1A10B981 : 0xFF141824,
                    dp(14),
                    rs.bitPerfectActive ? 0x5534D399 : 0x1FFFFFFF,
                    dp(1)));
        } else {
            sb.append("已选策略：").append(AudioConfigStore.getOutputModeLabel(sel))
                    .append("\n开始播放音乐后将自动协商硬件通路");
        }
        routeInfoTv.setText(sb.toString());
    }

    private View makeSwitchRow(String title, String sub, boolean checked, CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(15), dp(13), dp(15), dp(13));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView tTv = new TextView(this);
        tTv.setText(title);
        tTv.setTextColor(Color.WHITE);
        tTv.setTextSize(14.5f);
        tTv.setTypeface(Typeface.DEFAULT_BOLD);
        TextView sTv = new TextView(this);
        sTv.setText(sub);
        sTv.setTextColor(0xFF8C94AA);
        sTv.setTextSize(12f);
        sTv.setPadding(0, dp(2), dp(10), 0);
        col.addView(tTv);
        col.addView(sTv);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = new Switch(this);
        sw.setShowText(false);
        sw.setChecked(checked);
        if (Build.VERSION.SDK_INT >= 23) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{-android.R.attr.state_checked}
            };
            sw.setThumbTintList(new ColorStateList(states, new int[]{Color.WHITE, 0xFFE2E8F0}));
            sw.setTrackTintList(new ColorStateList(states, new int[]{0xFFEC4141, 0xFF31394F}));
        }
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.toggle(); }
        });
        return row;
    }

    private TextView makeGroupLabel(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(0xFF8C94AA);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(4), dp(2), dp(4), dp(8));
        return tv;
    }

    private LinearLayout makeGroupCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiKit.roundedBg(0xE6141824, dp(18), 0x1FFFFFFF, dp(1)));
        return card;
    }

    private View makeHairline() {
        View v = new View(this);
        v.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.leftMargin = dp(15);
        lp.rightMargin = dp(15);
        v.setLayoutParams(lp);
        return v;
    }

    private LinearLayout.LayoutParams sectionLp(int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(bottomDp);
        return lp;
    }

    private void applyToService() {
        MusicService svc = MusicService.getInstance();
        if (svc != null) svc.applyDspConfigNow();
    }

    private static String formatCrossfade(float sec) {
        if (sec <= 0.05f) return "关闭";
        return String.format(Locale.US, "%.1fs", sec);
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
