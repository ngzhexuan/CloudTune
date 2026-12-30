package com.cloudtune.musichub;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.widget.NestedScrollView;
import androidx.media3.common.util.UnstableApi;

import java.util.Locale;

/**
 * Full-screen dark Equalizer page (Page A):
 * - Minimalist top bar: Back, title, Master Switch, Reset, and Output Settings shortcut
 * - Subtle single-line USB Bit-Perfect bypass banner (dims & disables EQ when active)
 * - Real-time smooth glowing Bezier frequency response curve (EqCurveView)
 * - Scrollable preset capsules with generous padding (zero clipping)
 * - 10 custom ultra-slim vertical faders with 0 dB center-anchored fill & transient dB bubble
 * - Bottom card housing Preamp Gain & Left/Right Balance slim sliders
 */
@UnstableApi
public class EqualizerActivity extends Activity implements MusicService.Listener {

    private static final String[] SHORT_BAND_LABELS = new String[]{
            "31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
    };

    private AudioConfigStore cfg;
    private Switch masterSwitch;
    private TextView bypassBanner;
    private LinearLayout eqWorkspace;
    private EqCurveView curveView;
    private final TextView[] presetPills = new TextView[AudioConfigStore.PRESET_IDS.length];
    private final TextView[] bandValTvs = new TextView[10];
    private final VerticalEqFaderView[] faders = new VerticalEqFaderView[10];
    private TextView floatingDbBubble;
    private SlimCenterSliderView preampSlider;
    private TextView preampValTv;
    private SlimCenterSliderView balanceSlider;
    private TextView balanceValTv;

    private final float[] workingBands = new float[10];
    private boolean updatingUi = false;
    private boolean bypassActive = false;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideBubbleTask = new Runnable() {
        @Override
        public void run() {
            if (floatingDbBubble != null) {
                floatingDbBubble.animate().alpha(0f).setDuration(220).start();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppI18n.init(this);
        cfg = new AudioConfigStore(getApplicationContext());
        View root = buildContentView();
        setContentView(root);
        syncFromStore(false);
        refreshBypassState();
        AppI18n.applyTree(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        MusicService.addListener(this);
        syncFromStore(false);
        refreshBypassState();
    }

    @Override
    protected void onPause() {
        super.onPause();
        MusicService.removeListener(this);
        uiHandler.removeCallbacks(hideBubbleTask);
    }

    @Override
    public void onStateChanged() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                refreshBypassState();
            }
        });
    }

    private View buildContentView() {
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF0E111A, 0xFF0A0C12, 0xFF08090E}
        ));

        // System bars + tablet generous horizontal margin adaptation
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
                int extraH = swDp > 760 ? dp(Math.min(180, (swDp - 720) / 2f)) : 0;
                v.setPadding(Math.max(0, leftInset) + extraH, Math.max(0, topInset),
                        Math.max(0, rightInset) + extraH, Math.max(0, botInset));
                return insets;
            }
        });

        // 1) Minimalist Top Bar (56dp)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(6), dp(12), dp(6));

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
        titleTv.setText("均衡器");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(18f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        topBar.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Reset pill
        TextView resetBtn = new TextView(this);
        resetBtn.setText("重置");
        resetBtn.setTextColor(0xFFB4BCD2);
        resetBtn.setTextSize(12.5f);
        resetBtn.setTypeface(Typeface.DEFAULT_BOLD);
        resetBtn.setPadding(dp(11), dp(6), dp(11), dp(6));
        resetBtn.setBackground(UiKit.roundedBg(0xFF181C28, dp(12), 0x1EFFFFFF, dp(1)));
        UiKit.attachBounce(resetBtn);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (bypassActive) return;
                cfg.setPresetId(AudioConfigStore.PRESET_FLAT);
                cfg.setBandGainsDb(AudioConfigStore.getPresetBands(AudioConfigStore.PRESET_FLAT));
                cfg.setPreampDb(0f);
                cfg.setBalance(0f);
                syncFromStore(true);
                applyToService();
                Toast.makeText(EqualizerActivity.this, "已重置为原声", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rsLp.rightMargin = dp(8);
        topBar.addView(resetBtn, rsLp);

        // Master rounded Switch
        masterSwitch = new Switch(this);
        masterSwitch.setShowText(false);
        styleSwitch(masterSwitch, 0xFFEC4141);
        masterSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (updatingUi) return;
                cfg.setDspEnabled(isChecked);
                if (curveView != null) curveView.setEqEnabled(isChecked && !bypassActive);
                updateFadersActiveVisual();
                applyToService();
            }
        });
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.rightMargin = dp(8);
        topBar.addView(masterSwitch, swLp);

        // Minimal Output Settings shortcut icon
        FrameLayout outputBtn = new FrameLayout(this);
        outputBtn.setBackground(UiKit.roundedBg(0xFF181C28, dp(12), 0x1EFFFFFF, dp(1)));
        outputBtn.setContentDescription("音频与输出设置");
        UiKit.IconView outIco = new UiKit.IconView(this, UiKit.IconView.SETTINGS, 0xFFD6DCEB);
        outputBtn.addView(outIco, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        UiKit.attachBounce(outputBtn);
        outputBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(EqualizerActivity.this, AudioOutputActivity.class));
            }
        });
        topBar.addView(outputBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));
        root.addView(topBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        // 2) Single-line restrained USB Bit-Perfect status banner (hidden unless active)
        bypassBanner = new TextView(this);
        bypassBanner.setText("USB 源码直通中 · 音效已自动旁路");
        bypassBanner.setTextColor(0xFF6EE7B7);
        bypassBanner.setTextSize(12f);
        bypassBanner.setTypeface(Typeface.DEFAULT_BOLD);
        bypassBanner.setGravity(Gravity.CENTER);
        bypassBanner.setSingleLine(true);
        bypassBanner.setPadding(dp(14), dp(8), dp(14), dp(8));
        bypassBanner.setBackground(UiKit.roundedBg(0x1E10B981, dp(12), 0x5534D399, dp(1)));
        bypassBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams bbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bbLp.setMargins(dp(16), dp(2), dp(16), dp(8));
        root.addView(bypassBanner, bbLp);

        // 3) Scrollable Main Workspace
        NestedScrollView sv = new NestedScrollView(this);
        sv.setNestedScrollingEnabled(true);
        sv.setVerticalScrollBarEnabled(false);

        eqWorkspace = new LinearLayout(this) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                return bypassActive || super.onInterceptTouchEvent(ev);
            }
        };
        eqWorkspace.setOrientation(LinearLayout.VERTICAL);
        eqWorkspace.setPadding(0, dp(4), 0, dp(24));
        sv.addView(eqWorkspace);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 3.1) Real-time Frequency Response Curve Card
        FrameLayout curveCard = new FrameLayout(this);
        curveCard.setBackground(UiKit.roundedBg(0xE6141824, dp(18), 0x1FFFFFFF, dp(1)));
        curveCard.setClipToOutline(true);
        curveView = new EqCurveView(this);
        curveCard.addView(curveView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(146)));
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ccLp.setMargins(dp(16), dp(2), dp(16), dp(14));
        eqWorkspace.addView(curveCard, ccLp);

        // 3.2) Scrollable Preset Capsules Bar (ample left/right padding, zero clipping!)
        HorizontalScrollView presetScroll = new HorizontalScrollView(this);
        presetScroll.setHorizontalScrollBarEnabled(false);
        presetScroll.setClipToPadding(false);
        presetScroll.setPadding(dp(16), 0, dp(16), 0);

        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < AudioConfigStore.PRESET_IDS.length; i++) {
            final String pid = AudioConfigStore.PRESET_IDS[i];
            TextView pill = new TextView(this);
            pill.setText(AudioConfigStore.PRESET_NAMES[i]);
            pill.setTextSize(13f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setSingleLine(true);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(16), dp(8), dp(16), dp(8));
            UiKit.attachBounce(pill);
            pill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (bypassActive) return;
                    cfg.applyPreset(pid);
                    syncFromStore(true);
                    applyToService();
                }
            });
            presetPills[i] = pill;
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) pLp.leftMargin = dp(8);
            presetRow.addView(pill, pLp);
        }
        presetScroll.addView(presetRow);
        LinearLayout.LayoutParams psLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        psLp.bottomMargin = dp(14);
        eqWorkspace.addView(presetScroll, psLp);

        // 3.3) 10-Band Vertical Faders Card with Floating dB Value Bubble
        LinearLayout faderCard = new LinearLayout(this);
        faderCard.setOrientation(LinearLayout.VERTICAL);
        faderCard.setPadding(dp(8), dp(10), dp(8), dp(10));
        faderCard.setBackground(UiKit.roundedBg(0xE6141824, dp(18), 0x1FFFFFFF, dp(1)));

        // Floating dB pill bar (fixed height so faders never jump vertically!)
        FrameLayout bubbleBar = new FrameLayout(this);
        floatingDbBubble = new TextView(this);
        floatingDbBubble.setText("+0.0 dB");
        floatingDbBubble.setTextColor(0xFFFDE68A);
        floatingDbBubble.setTextSize(11.5f);
        floatingDbBubble.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        floatingDbBubble.setGravity(Gravity.CENTER);
        floatingDbBubble.setPadding(dp(12), dp(3.5f), dp(12), dp(3.5f));
        floatingDbBubble.setBackground(UiKit.roundedBg(0xFF212638, dp(12), 0x55F59E0B, dp(1)));
        floatingDbBubble.setAlpha(0f);
        bubbleBar.addView(floatingDbBubble, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        faderCard.addView(bubbleBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(28)));

        LinearLayout faderRow = new LinearLayout(this);
        faderRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 10; i++) {
            final int bandIdx = i;
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);

            TextView valTv = new TextView(this);
            valTv.setText("0.0");
            valTv.setTextColor(0x999CA3B8);
            valTv.setTextSize(9.5f);
            valTv.setTypeface(Typeface.MONOSPACE);
            valTv.setSingleLine(true);
            valTv.setIncludeFontPadding(false);
            valTv.setGravity(Gravity.CENTER);
            valTv.setPadding(0, dp(4), 0, dp(4));
            valTv.setClickable(true);
            valTv.setLongClickable(true);
            valTv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (bypassActive) return;
                    showDbInputDialog(bandIdx);
                }
            });
            valTv.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    if (bypassActive) return true;
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    applyManualBandGain(bandIdx, 0.0f);
                    Toast.makeText(EqualizerActivity.this,
                            AudioConfigStore.BAND_LABELS[bandIdx] + " 已重置为 0.0 dB",
                            Toast.LENGTH_SHORT).show();
                    return true;
                }
            });
            bandValTvs[i] = valTv;
            col.addView(valTv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26)));

            VerticalEqFaderView fv = new VerticalEqFaderView(this, i, SHORT_BAND_LABELS[i]);
            fv.setOnBandChangeListener(new VerticalEqFaderView.OnBandChangeListener() {
                @Override
                public void onBandChanging(int bandIndex, float db, boolean fromUser) {
                    if (!fromUser || updatingUi || bypassActive) return;
                    workingBands[bandIndex] = db;
                    updateBandValText(bandIndex, db);
                    showTransientDbBubble(bandIndex, db);
                    if (!cfg.isDspEnabled()) {
                        cfg.setDspEnabled(true);
                        updatingUi = true;
                        masterSwitch.setChecked(true);
                        updatingUi = false;
                        curveView.setEqEnabled(true);
                        updateFadersActiveVisual();
                    }
                    cfg.setPresetId(AudioConfigStore.PRESET_CUSTOM);
                    cfg.setBandGainsDb(workingBands);
                    cfg.saveCustomBandGainsDb(workingBands, cfg.getPreampDb());
                    curveView.setBandGainsImmediate(workingBands);
                    refreshPresetStyles();
                    applyToService();
                }

                @Override
                public void onBandTouchState(int bandIndex, boolean touching, float db) {
                    curveView.setActiveBand(touching ? bandIndex : -1);
                    if (touching) {
                        showTransientDbBubble(bandIndex, db);
                    } else {
                        scheduleHideBubble();
                    }
                }
            });
            faders[i] = fv;
            col.addView(fv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(196)));
            faderRow.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        faderCard.addView(faderRow);

        LinearLayout.LayoutParams fcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fcLp.setMargins(dp(16), 0, dp(16), dp(14));
        eqWorkspace.addView(faderCard, fcLp);

        // 3.4) Bottom Regulation Card: Preamp Gain + Left/Right Balance
        LinearLayout bottomCard = new LinearLayout(this);
        bottomCard.setOrientation(LinearLayout.VERTICAL);
        bottomCard.setPadding(dp(16), dp(12), dp(16), dp(12));
        bottomCard.setBackground(UiKit.roundedBg(0xE6141824, dp(18), 0x1FFFFFFF, dp(1)));

        // Preamp row
        LinearLayout paRow = new LinearLayout(this);
        paRow.setOrientation(LinearLayout.HORIZONTAL);
        paRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView paLbl = new TextView(this);
        paLbl.setText("预放增益");
        paLbl.setTextColor(0xFFE2E8F0);
        paLbl.setTextSize(13f);
        paLbl.setTypeface(Typeface.DEFAULT_BOLD);
        paRow.addView(paLbl, new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));

        preampSlider = new SlimCenterSliderView(this);
        preampSlider.configure(-12f, 12f, 0.5f, true, 0xFFEC4141, 0xFFF59E0B);
        paRow.addView(preampSlider, new LinearLayout.LayoutParams(0, dp(36), 1f));

        preampValTv = new TextView(this);
        preampValTv.setTextColor(0xFFFDE68A);
        preampValTv.setTextSize(12f);
        preampValTv.setTypeface(Typeface.MONOSPACE);
        preampValTv.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        preampValTv.setPadding(dp(4), dp(6), 0, dp(6));
        preampValTv.setClickable(true);
        preampValTv.setLongClickable(true);
        preampValTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (bypassActive) return;
                showDbInputDialog(-1);
            }
        });
        preampValTv.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                if (bypassActive) return true;
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                applyManualPreampGain(0.0f);
                Toast.makeText(EqualizerActivity.this, "预放增益已重置为 0.0 dB", Toast.LENGTH_SHORT).show();
                return true;
            }
        });
        paRow.addView(preampValTv, new LinearLayout.LayoutParams(dp(68), ViewGroup.LayoutParams.WRAP_CONTENT));
        bottomCard.addView(paRow);

        preampSlider.setOnValueChangeListener(new SlimCenterSliderView.OnValueChangeListener() {
            @Override
            public void onValueChanged(float value, boolean fromUser) {
                if (!fromUser || updatingUi || bypassActive) return;
                preampValTv.setText(String.format(Locale.US, "%+.1f dB", value));
                if (!cfg.isDspEnabled()) {
                    cfg.setDspEnabled(true);
                    updatingUi = true;
                    masterSwitch.setChecked(true);
                    updatingUi = false;
                    curveView.setEqEnabled(true);
                    updateFadersActiveVisual();
                }
                cfg.setPreampDb(value);
                if (AudioConfigStore.PRESET_CUSTOM.equals(cfg.getPresetId())) {
                    cfg.saveCustomBandGainsDb(workingBands, value);
                }
                applyToService();
            }
        });

        View sep = new View(this);
        sep.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        sepLp.topMargin = dp(8);
        sepLp.bottomMargin = dp(8);
        bottomCard.addView(sep, sepLp);

        // Balance row
        LinearLayout balRow = new LinearLayout(this);
        balRow.setOrientation(LinearLayout.HORIZONTAL);
        balRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView balLbl = new TextView(this);
        balLbl.setText("左右平衡");
        balLbl.setTextColor(0xFFE2E8F0);
        balLbl.setTextSize(13f);
        balLbl.setTypeface(Typeface.DEFAULT_BOLD);
        balRow.addView(balLbl, new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));

        balanceSlider = new SlimCenterSliderView(this);
        balanceSlider.configure(-1f, 1f, 0.05f, true, 0xFFEC4141, 0xFFF59E0B);
        balRow.addView(balanceSlider, new LinearLayout.LayoutParams(0, dp(36), 1f));

        balanceValTv = new TextView(this);
        balanceValTv.setTextColor(0xFFCBD5E1);
        balanceValTv.setTextSize(12f);
        balanceValTv.setTypeface(Typeface.MONOSPACE);
        balanceValTv.setGravity(Gravity.END);
        balRow.addView(balanceValTv, new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));
        bottomCard.addView(balRow);

        balanceSlider.setOnValueChangeListener(new SlimCenterSliderView.OnValueChangeListener() {
            @Override
            public void onValueChanged(float value, boolean fromUser) {
                if (!fromUser || updatingUi || bypassActive) return;
                float clean = Math.abs(value) < 0.04f ? 0f : value;
                balanceValTv.setText(formatBalance(clean));
                if (!cfg.isDspEnabled()) {
                    cfg.setDspEnabled(true);
                    updatingUi = true;
                    masterSwitch.setChecked(true);
                    updatingUi = false;
                    curveView.setEqEnabled(true);
                    updateFadersActiveVisual();
                }
                cfg.setBalance(clean);
                applyToService();
            }
        });

        LinearLayout.LayoutParams bcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bcLp.setMargins(dp(16), 0, dp(16), 0);
        eqWorkspace.addView(bottomCard, bcLp);

        return root;
    }

    private void applyManualBandGain(int bandIdx, float rawDb) {
        if (bandIdx < 0 || bandIdx >= 10 || bypassActive) return;
        float rounded = Math.round(AudioConfigStore.clamp(rawDb, -12.0f, 12.0f) * 10f) / 10f;
        if (Math.abs(rounded) < 0.05f) rounded = 0.0f;

        workingBands[bandIdx] = rounded;
        if (faders[bandIdx] != null) faders[bandIdx].setValueDb(rounded);
        updateBandValText(bandIdx, rounded);
        showTransientDbBubble(bandIdx, rounded);
        scheduleHideBubble();

        if (!cfg.isDspEnabled()) {
            cfg.setDspEnabled(true);
            updatingUi = true;
            if (masterSwitch != null) masterSwitch.setChecked(true);
            updatingUi = false;
            if (curveView != null) curveView.setEqEnabled(true);
            updateFadersActiveVisual();
        }
        cfg.setPresetId(AudioConfigStore.PRESET_CUSTOM);
        cfg.setBandGainsDb(workingBands);
        cfg.saveCustomBandGainsDb(workingBands, cfg.getPreampDb());
        if (curveView != null) curveView.animateToBandGains(workingBands);
        refreshPresetStyles();
        applyToService();
    }

    private void applyManualPreampGain(float rawDb) {
        if (bypassActive) return;
        float rounded = Math.round(AudioConfigStore.clamp(rawDb, -12.0f, 12.0f) * 10f) / 10f;
        if (Math.abs(rounded) < 0.05f) rounded = 0.0f;

        if (preampSlider != null) preampSlider.setValue(rounded);
        if (preampValTv != null) preampValTv.setText(String.format(Locale.US, "%+.1f dB", rounded));
        if (!cfg.isDspEnabled()) {
            cfg.setDspEnabled(true);
            updatingUi = true;
            if (masterSwitch != null) masterSwitch.setChecked(true);
            updatingUi = false;
            if (curveView != null) curveView.setEqEnabled(true);
            updateFadersActiveVisual();
        }
        cfg.setPreampDb(rounded);
        if (AudioConfigStore.PRESET_CUSTOM.equals(cfg.getPresetId())) {
            cfg.saveCustomBandGainsDb(workingBands, rounded);
        }
        applyToService();
    }

    private void showDbInputDialog(final int bandIdx) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(16));
        card.setBackground(UiKit.roundedBg(0xFF141824, dp(18), 0x26FFFFFF, dp(1)));

        TextView title = new TextView(this);
        title.setText(bandIdx >= 0 ? (AudioConfigStore.BAND_LABELS[bandIdx] + " 增益调节") : "预放增益调节");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        TextView hint = new TextView(this);
        hint.setText("范围 -12.0 ~ +12.0 dB（精确到 0.1 dB，长按数值可归零）");
        hint.setTextColor(0xFF94A3B8);
        hint.setTextSize(11.5f);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(4);
        hLp.bottomMargin = dp(14);
        card.addView(hint, hLp);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(12), dp(6), dp(14), dp(6));
        inputRow.setBackground(UiKit.roundedBg(0xFF1C2131, dp(12), 0x33FFFFFF, dp(1)));

        final EditText input = new EditText(this);
        float curVal = bandIdx >= 0 ? workingBands[bandIdx] : cfg.getPreampDb();
        if (Math.abs(curVal) < 0.05f) curVal = 0.0f;
        input.setText(String.format(Locale.US, "%.1f", curVal));
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(0xFF64748B);
        input.setHint("0.0");
        input.setTextSize(18f);
        input.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        input.setGravity(Gravity.CENTER);
        input.setBackground(null);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        input.setSelectAllOnFocus(true);
        inputRow.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView unitTv = new TextView(this);
        unitTv.setText("dB");
        unitTv.setTextColor(0xFFFDE68A);
        unitTv.setTextSize(14f);
        unitTv.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        inputRow.addView(unitTv);

        LinearLayout.LayoutParams irLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        irLp.bottomMargin = dp(16);
        card.addView(inputRow, irLp);

        final Runnable confirmAction = new Runnable() {
            @Override
            public void run() {
                String raw = input.getText() == null ? "" : input.getText().toString().trim();
                raw = raw.replace('＋', '+').replace('－', '-').replace('。', '.').replace('，', '.');
                raw = raw.replace("dB", "").replace("db", "").replace("DB", "").trim();
                if (raw.isEmpty() || "+".equals(raw) || "-".equals(raw) || ".".equals(raw)) {
                    Toast.makeText(EqualizerActivity.this, "请输入 -12.0 到 +12.0 之间的数值", Toast.LENGTH_SHORT).show();
                    return;
                }
                float parsed;
                try {
                    parsed = Float.parseFloat(raw);
                } catch (Exception e) {
                    Toast.makeText(EqualizerActivity.this, "格式无效，请输入数字（如 -3.5 或 2.4）", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (Float.isNaN(parsed) || Float.isInfinite(parsed)) {
                    Toast.makeText(EqualizerActivity.this, "请输入有效数值", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (parsed < -12.0f || parsed > 12.0f) {
                    parsed = AudioConfigStore.clamp(parsed, -12.0f, 12.0f);
                    Toast.makeText(EqualizerActivity.this, "已自动限制在 -12.0 ~ +12.0 dB 范围内", Toast.LENGTH_SHORT).show();
                }
                if (bandIdx >= 0) {
                    applyManualBandGain(bandIdx, parsed);
                } else {
                    applyManualPreampGain(parsed);
                }
                dlg.dismiss();
            }
        };

        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    confirmAction.run();
                    return true;
                }
                return false;
            }
        });

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

        TextView cancelBtn = new TextView(this);
        cancelBtn.setText("取消");
        cancelBtn.setTextColor(0xFFB4BCD2);
        cancelBtn.setTextSize(13.5f);
        cancelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setPadding(dp(18), dp(9), dp(18), dp(9));
        cancelBtn.setBackground(UiKit.roundedBg(0xFF1E2333, dp(12), 0x1EFFFFFF, dp(1)));
        UiKit.attachBounce(cancelBtn);
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.rightMargin = dp(10);
        btnRow.addView(cancelBtn, cLp);

        TextView okBtn = new TextView(this);
        okBtn.setText("确定");
        okBtn.setTextColor(Color.WHITE);
        okBtn.setTextSize(13.5f);
        okBtn.setTypeface(Typeface.DEFAULT_BOLD);
        okBtn.setGravity(Gravity.CENTER);
        okBtn.setPadding(dp(22), dp(9), dp(22), dp(9));
        okBtn.setBackground(UiKit.gradientBg(0xFFEC4141, 0xFFC82333, dp(12),
                GradientDrawable.Orientation.LEFT_RIGHT, 0x55F59E0B, dp(1)));
        UiKit.attachBounce(okBtn);
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmAction.run(); }
        });
        btnRow.addView(okBtn);
        card.addView(btnRow);

        dlg.setContentView(card);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dlg.show();
        input.requestFocus();
        input.selectAll();
    }

    private void updateBandValText(int idx, float db) {
        if (idx < 0 || idx >= bandValTvs.length || bandValTvs[idx] == null) return;
        float clean = Math.abs(db) < 0.05f ? 0.0f : db;
        bandValTvs[idx].setText(clean == 0.0f ? "0.0" : String.format(Locale.US, "%+.1f", clean));
        boolean on = cfg.isDspEnabled() && !bypassActive;
        if (!on) {
            bandValTvs[idx].setTextColor(0x557A8299);
        } else if (clean > 0.05f) {
            bandValTvs[idx].setTextColor(0xFFFDE68A);
        } else if (clean < -0.05f) {
            bandValTvs[idx].setTextColor(0xFFFCA5A5);
        } else {
            bandValTvs[idx].setTextColor(0x999CA3B8);
        }
    }

    private void showTransientDbBubble(int bandIdx, float db) {
        if (floatingDbBubble == null) return;
        uiHandler.removeCallbacks(hideBubbleTask);
        String freq = (bandIdx >= 0 && bandIdx < AudioConfigStore.BAND_LABELS.length)
                ? AudioConfigStore.BAND_LABELS[bandIdx] : "";
        floatingDbBubble.setText(String.format(Locale.US, "%s  %+.1f dB", freq, db));
        floatingDbBubble.animate().cancel();
        floatingDbBubble.setAlpha(1f);
    }

    private void scheduleHideBubble() {
        uiHandler.removeCallbacks(hideBubbleTask);
        uiHandler.postDelayed(hideBubbleTask, 650);
    }

    private void syncFromStore(boolean animateCurve) {
        updatingUi = true;
        float[] cur = cfg.getBandGainsDb();
        System.arraycopy(cur, 0, workingBands, 0, 10);
        for (int i = 0; i < 10; i++) {
            faders[i].setValueDb(workingBands[i]);
            updateBandValText(i, workingBands[i]);
        }
        boolean enabled = cfg.isDspEnabled();
        masterSwitch.setChecked(enabled);
        curveView.setEqEnabled(enabled && !bypassActive);
        if (animateCurve) curveView.animateToBandGains(workingBands);
        else curveView.setBandGainsImmediate(workingBands);

        float pa = cfg.getPreampDb();
        preampSlider.setValue(pa);
        preampValTv.setText(String.format(Locale.US, "%+.1f dB", pa));

        float bal = cfg.getBalance();
        balanceSlider.setValue(bal);
        balanceValTv.setText(formatBalance(bal));

        updateFadersActiveVisual();
        refreshPresetStyles();
        updatingUi = false;
    }

    private void refreshPresetStyles() {
        String curId = cfg.getPresetId();
        for (int i = 0; i < presetPills.length; i++) {
            boolean active = AudioConfigStore.PRESET_IDS[i].equals(curId);
            presetPills[i].setTextColor(active ? Color.WHITE : 0xFFA2AABF);
            presetPills[i].setBackground(active
                    ? UiKit.gradientBg(0xFFEC4141, 0xFFC82333, dp(16), GradientDrawable.Orientation.LEFT_RIGHT, 0x55F59E0B, dp(1))
                    : UiKit.roundedBg(0xFF171B27, dp(16), 0x1EFFFFFF, dp(1)));
        }
    }

    private void updateFadersActiveVisual() {
        boolean on = cfg.isDspEnabled() && !bypassActive;
        for (int i = 0; i < faders.length; i++) {
            if (faders[i] != null) faders[i].setActiveVisual(on);
            updateBandValText(i, workingBands[i]);
        }
    }

    private void refreshBypassState() {
        MusicService svc = MusicService.getInstance();
        boolean bp = svc != null && svc.getRouteState().bitPerfectActive;
        bypassActive = bp;
        if (bypassBanner != null) bypassBanner.setVisibility(bp ? View.VISIBLE : View.GONE);
        if (eqWorkspace != null) eqWorkspace.setAlpha(bp ? 0.38f : 1.0f);
        if (masterSwitch != null) masterSwitch.setEnabled(!bp);
        if (curveView != null) curveView.setEqEnabled(cfg.isDspEnabled() && !bp);
        updateFadersActiveVisual();
    }

    private void applyToService() {
        MusicService svc = MusicService.getInstance();
        if (svc != null) svc.applyDspConfigNow();
    }

    private static String formatBalance(float bal) {
        if (Math.abs(bal) < 0.03f) return "居中";
        int pct = Math.round(Math.abs(bal) * 100f);
        return (bal < 0 ? "L " : "R ") + pct + "%";
    }

    private static void styleSwitch(Switch sw, int activeColor) {
        if (Build.VERSION.SDK_INT >= 23) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{-android.R.attr.state_checked}
            };
            sw.setThumbTintList(new ColorStateList(states, new int[]{Color.WHITE, 0xFFE2E8F0}));
            sw.setTrackTintList(new ColorStateList(states, new int[]{activeColor, 0xFF31394F}));
        }
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
