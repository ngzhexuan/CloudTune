package com.cloudtune.musichub;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.widget.NestedScrollView;
import androidx.media3.common.util.UnstableApi;

import java.util.Locale;

/**
 * Navigation facade for the decoupled full-screen Equalizer & Audio Output pages,
 * plus the restrained dark BottomSheet for inspecting the live audio signal chain.
 */
@UnstableApi
public class AudioConsoleDialogs {

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /** Launch Page A: Full-screen Equalizer page. */
    public static void showAudiophileConsole(final Activity act, final MusicService svc) {
        openEqualizer(act);
    }

    public static void openEqualizer(final Activity act) {
        if (act == null) return;
        act.startActivity(new Intent(act, EqualizerActivity.class));
    }

    /** Launch Page B: Full-screen Audio & Output Settings page. */
    public static void openAudioOutput(final Activity act) {
        if (act == null) return;
        act.startActivity(new Intent(act, AudioOutputActivity.class));
    }

    /** Restrained dark BottomSheet displaying the truthful 4-stage live audio signal chain. */
    public static void showAudioChainSheet(final Activity act, final MusicService svc) {
        if (act == null || svc == null) return;
        final MusicService.AudioChainSnapshot snap = svc.getAudioChainSnapshot();

        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout sheetRoot = new LinearLayout(act);
        sheetRoot.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(0xFF131722);
        float r = dp(act, 24);
        sheetBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheetBg.setStroke(dp(act, 1), 0x20FFFFFF);
        sheetRoot.setBackground(sheetBg);

        // Sticky top header with clear close button
        LinearLayout headerRow = new LinearLayout(act);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(act, 18), dp(act, 14), dp(act, 14), dp(act, 12));

        TextView headTv = new TextView(act);
        headTv.setText("音频链路详情");
        headTv.setTextColor(Color.WHITE);
        headTv.setTextSize(17.5f);
        headTv.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(headTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = new TextView(act);
        closeBtn.setText("×");
        closeBtn.setTextColor(0xCCFFFFFF);
        closeBtn.setTextSize(22f);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setIncludeFontPadding(false);
        closeBtn.setBackground(UiKit.roundedBg(0x16FFFFFF, dp(act, 18), 0, 0));
        UiKit.attachBounce(closeBtn);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
            }
        });
        headerRow.addView(closeBtn, new LinearLayout.LayoutParams(dp(act, 34), dp(act, 34)));
        sheetRoot.addView(headerRow);

        View sep = new View(act);
        sep.setBackgroundColor(0x16FFFFFF);
        sheetRoot.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 1)));

        NestedScrollView sv = new NestedScrollView(act);
        sv.setNestedScrollingEnabled(true);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 12), dp(act, 18), dp(act, 22));
        sv.addView(box);
        sheetRoot.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Compact live summary pill
        TextView topPill = new TextView(act);
        topPill.setText(snap.buildCompactBadge());
        topPill.setTextColor(snap.bitPerfectActive ? 0xFF6EE7B7 : 0xFFFDE68A);
        topPill.setTextSize(12.5f);
        topPill.setTypeface(Typeface.DEFAULT_BOLD);
        topPill.setGravity(Gravity.CENTER);
        topPill.setPadding(dp(act, 12), dp(act, 9), dp(act, 12), dp(act, 9));
        topPill.setBackground(UiKit.roundedBg(
                snap.bitPerfectActive ? 0x1E10B981 : 0x1EF59E0B,
                dp(act, 12),
                snap.bitPerfectActive ? 0x6634D399 : 0x55F59E0B,
                dp(act, 1)
        ));
        LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tpLp.bottomMargin = dp(act, 12);
        box.addView(topPill, tpLp);

        // Stage 1: Source
        String srStr = snap.sampleRate > 0 ? AudioOutputController.formatSampleRateKhz(snap.sampleRate) : "等待解码";
        String bitStr = snap.bitsPerSample > 0 ? (snap.bitsPerSample + " bit") : (snap.isLossless ? "无损 PCM" : "有损压缩");
        String chStr = snap.channels > 0 ? (snap.channels + " 声道") : "立体声";
        String kbpsStr = snap.bitrateKbps > 0 ? (snap.bitrateKbps + " kbps") : "动态码率";
        String stage1Body = "格式：" + (snap.codec.isEmpty() ? "未知" : snap.codec)
                + " · " + bitStr + " / " + srStr + " · " + chStr + "\n"
                + "码率：" + kbpsStr + "\n"
                + "衔接：无缝播放"
                + (snap.crossfadeSec > 0.05f
                ? String.format(Locale.US, " · 淡入淡出 %.1fs", snap.crossfadeSec)
                : " · 淡入淡出已关");
        box.addView(makeStageCard(act, "1. 音源解码", stage1Body, 0xFF93C5FD));
        box.addView(makeDownArrow(act));

        // Stage 2: ReplayGain
        String stage2Body;
        int stage2Color;
        if (snap.dspHardBypassed) {
            stage2Body = "已自动旁路（USB 源码直通模式）";
            stage2Color = 0xFF6EE7B7;
        } else if (!snap.replayGainEnabled) {
            stage2Body = "已关闭，按原始电平输出";
            stage2Color = 0xFF94A3B8;
        } else if (snap.replayGainApplied) {
            stage2Body = String.format(Locale.US, "已生效（%s）：%+.2f dB", snap.replayGainModeLabel, snap.replayGainDb);
            stage2Color = 0xFF6EE7B7;
        } else if (snap.hasReplayGainTag) {
            stage2Body = "已读取标签（" + snap.replayGainModeLabel + "），增益约 0.0 dB";
            stage2Color = 0xFF93C5FD;
        } else {
            stage2Body = "已开启（" + snap.replayGainModeLabel + "），当前曲目未包含增益标签";
            stage2Color = 0xFF94A3B8;
        }
        box.addView(makeStageCard(act, "2. 回放增益", stage2Body, stage2Color));
        box.addView(makeDownArrow(act));

        // Stage 3: Equalizer
        String stage3Body;
        int stage3Color;
        if (snap.dspHardBypassed) {
            stage3Body = "USB 源码直通中，均衡器、预放、平衡与限幅器已自动旁路";
            stage3Color = 0xFF6EE7B7;
        } else if (!snap.dspEnabled) {
            stage3Body = "均衡器已关闭（直通输出）";
            stage3Color = 0xFF94A3B8;
        } else {
            stage3Body = String.format(Locale.US,
                    "预设：%s · 预放 %+.1f dB · 平衡 %s\n防破音限幅器：%s",
                    snap.presetName,
                    snap.preampDb,
                    formatBalance(snap.balance),
                    snap.limiterEnabled ? "已开启" : "已关闭"
            );
            stage3Color = 0xFFFDE68A;
        }
        box.addView(makeStageCard(act, "3. 均衡器与电平", stage3Body, stage3Color));
        box.addView(makeDownArrow(act));

        // Stage 4: Output Sink
        StringBuilder s4 = new StringBuilder();
        s4.append("通路：").append(snap.outputTitle).append("\n");
        s4.append("设备：").append(snap.outputDeviceName);
        if (snap.negotiatedSampleRate > 0) {
            s4.append("\n规格：").append(AudioOutputController.formatSampleRateKhz(snap.negotiatedSampleRate));
            if (snap.negotiatedEncoding != null && !snap.negotiatedEncoding.isEmpty()) {
                s4.append(" · ").append(snap.negotiatedEncoding);
            }
        }
        if (snap.fallbackReason != null && !snap.fallbackReason.isEmpty()) {
            s4.append("\n说明：").append(snap.fallbackReason);
        }
        int stage4Color = snap.bitPerfectActive ? 0xFF6EE7B7 : (snap.aaudioActive ? 0xFF93C5FD : 0xFFCBD5E1);
        box.addView(makeStageCard(act, "4. 硬件输出", s4.toString(), stage4Color));

        // Bottom quick buttons
        LinearLayout actRow = new LinearLayout(act);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = dp(act, 14);

        TextView eqBtn = makeSheetBtn(act, "均衡器", 0xFF1C2233, 0x26FFFFFF, Color.WHITE);
        eqBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                openEqualizer(act);
            }
        });

        TextView outBtn = makeSheetBtn(act, "音质与输出", 0xFFEC4141, 0x44FF8080, Color.WHITE);
        outBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                openAudioOutput(act);
            }
        });

        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b1.rightMargin = dp(act, 10);
        actRow.addView(eqBtn, b1);
        actRow.addView(outBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(actRow, arLp);

        AppI18n.init(act);
        AppI18n.applyTree(sheetRoot);
        Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(sheetRoot);
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int swDp = act.getResources().getConfiguration().screenWidthDp;
            int wPx = swDp >= 640 ? dp(act, 520) : WindowManager.LayoutParams.MATCH_PARENT;
            int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.78f);
            win.setLayout(wPx, maxH);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.dimAmount = 0.62f;
            win.setAttributes(lp);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private static View makeStageCard(Context ctx, String title, String body, int accentColor) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(ctx, 13), dp(ctx, 10), dp(ctx, 13), dp(ctx, 10));
        card.setBackground(UiKit.roundedBg(0xFF1A1F2E, dp(ctx, 13), (accentColor & 0x00FFFFFF) | 0x36000000, dp(ctx, 1)));

        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(accentColor);
        t.setTextSize(12.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(t);

        TextView b = new TextView(ctx);
        b.setText(body);
        b.setTextColor(0xFFE2E8F0);
        b.setTextSize(12f);
        b.setLineSpacing(dp(ctx, 2), 1.12f);
        b.setPadding(0, dp(ctx, 4), 0, 0);
        card.addView(b);
        return card;
    }

    private static View makeDownArrow(Context ctx) {
        TextView arr = new TextView(ctx);
        arr.setText("↓");
        arr.setTextColor(0xFF525B72);
        arr.setTextSize(12f);
        arr.setGravity(Gravity.CENTER);
        arr.setPadding(0, dp(ctx, 2), 0, dp(ctx, 2));
        return arr;
    }

    private static TextView makeSheetBtn(Context ctx, String text, int fill, int stroke, int txtColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(txtColor);
        tv.setTextSize(13.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 12), dp(ctx, 11), dp(ctx, 12), dp(ctx, 11));
        tv.setBackground(UiKit.roundedBg(fill, dp(ctx, 13), stroke, dp(ctx, 1)));
        UiKit.attachBounce(tv);
        return tv;
    }

    private static String formatBalance(float bal) {
        if (Math.abs(bal) < 0.03f) return "居中";
        int pct = Math.round(Math.abs(bal) * 100f);
        return (bal < 0 ? "L " : "R ") + pct + "%";
    }
}
