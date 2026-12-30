package com.cloudtune.musichub;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

public class SyncedLyricView extends View {

    public interface OnLineTapListener {
        void onSeekRequested(long timeMs);
    }

    private final TextPaint normalPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint activePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint normalTransPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint activeTransPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgeFadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int edgeFadeHeight = 0;

    private List<Models.LyricLine> lines = new ArrayList<>();
    private final List<StaticLayout> normalLayouts = new ArrayList<>();
    private final List<StaticLayout> activeLayouts = new ArrayList<>();
    private final List<StaticLayout> normalTransLayouts = new ArrayList<>();
    private final List<StaticLayout> activeTransLayouts = new ArrayList<>();
    private final List<Float> lineCentersY = new ArrayList<>();

    private int activeIndex = -1;
    private float currentScrollY = 0f;
    private float targetScrollY = 0f;
    private float activePop = 1f;
    private float contentHeight = 0f;
    private int lastLayoutWidth = 0;
    private long lastDrawNano = 0L;

    private boolean userDragging = false;
    private long userScrollUntilMs = 0L;
    private float downY = 0f;
    private float lastTouchY = 0f;
    private boolean movedEnough = false;
    private boolean showTranslation = true;
    private boolean serifMode = true;
    private boolean largeScreenMode = false;
    private OnLineTapListener tapListener = null;

    public SyncedLyricView(Context ctx) {
        super(ctx);
        edgeFadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        applyTypography();
        applyFontStyle();
    }

    private void applyTypography() {
        float sp = getResources().getDisplayMetrics().scaledDensity;
        normalPaint.setColor(0x4DFFFFFF);
        normalPaint.setTextSize((largeScreenMode ? 18f : 15.5f) * sp);
        normalPaint.setFakeBoldText(false);

        activePaint.setColor(Color.WHITE);
        activePaint.setTextSize((largeScreenMode ? 26.5f : 21.5f) * sp);
        activePaint.setFakeBoldText(true);
        activePaint.setShadowLayer(largeScreenMode ? 20f : 16f, 0f, 0f, 0x99FFFFFF);

        normalTransPaint.setColor(0x4DFFFFFF);
        normalTransPaint.setTextSize((largeScreenMode ? 14.5f : 13f) * sp);
        normalTransPaint.setTypeface(Typeface.SANS_SERIF);
        normalTransPaint.setFakeBoldText(false);

        activeTransPaint.setColor(0xE8FFFFFF);
        activeTransPaint.setTextSize((largeScreenMode ? 17.5f : 15.5f) * sp);
        activeTransPaint.setTypeface(Typeface.DEFAULT_BOLD);
        activeTransPaint.setFakeBoldText(true);
        activeTransPaint.setShadowLayer(10f, 0f, 0f, 0x70FFFFFF);
    }

    public void setLargeScreenMode(boolean large) {
        if (this.largeScreenMode != large) {
            this.largeScreenMode = large;
            applyTypography();
            this.lastLayoutWidth = 0;
            rebuildLayouts();
            invalidate();
        }
    }

    private void applyFontStyle() {
        if (serifMode) {
            normalPaint.setTypeface(Typeface.SERIF);
            activePaint.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
            normalPaint.setLetterSpacing(0.05f);
            activePaint.setLetterSpacing(0.05f);
        } else {
            normalPaint.setTypeface(Typeface.SANS_SERIF);
            activePaint.setTypeface(Typeface.DEFAULT_BOLD);
            normalPaint.setLetterSpacing(0.02f);
            activePaint.setLetterSpacing(0.02f);
        }
    }

    public boolean toggleSerifFont() {
        serifMode = !serifMode;
        applyFontStyle();
        rebuildLayouts();
        invalidate();
        return serifMode;
    }

    public boolean isSerifMode() { return serifMode; }

    public void setShowTranslation(boolean show) {
        if (this.showTranslation != show) {
            this.showTranslation = show;
            rebuildLayouts();
            invalidate();
        }
    }

    public boolean isShowTranslation() {
        return showTranslation;
    }

    public boolean hasAnyTranslation() {
        for (Models.LyricLine ln : lines) {
            if (ln.trans != null && !ln.trans.isEmpty()) return true;
        }
        return false;
    }

    public void setOnLineTapListener(OnLineTapListener l) {
        this.tapListener = l;
    }

    public void setLyrics(List<Models.LyricLine> newLines) {
        this.lines = newLines == null ? new ArrayList<Models.LyricLine>() : new ArrayList<>(newLines);
        this.activeIndex = -1;
        this.currentScrollY = 0f;
        this.targetScrollY = 0f;
        this.activePop = 1f;
        this.lastLayoutWidth = 0;
        rebuildLayouts();
        invalidate();
    }

    public void updateTimeMs(long posMs, double offsetSec) {
        if (lines.isEmpty() || lines.get(0).timeMs < 0) return;
        long adj = posMs + (long) (offsetSec * 1000.0);
        int idx = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).timeMs <= adj + 80) idx = i;
            else break;
        }
        if (idx != activeIndex) {
            activeIndex = idx;
            activePop = 0.90f;
            if (activeIndex >= 0 && activeIndex < lineCentersY.size()
                    && !userDragging && System.currentTimeMillis() > userScrollUntilMs) {
                targetScrollY = lineCentersY.get(activeIndex);
            }
            invalidate();
        }
    }

    private void rebuildLayouts() {
        int w = getWidth();
        if (w <= 40) return;
        int availW = Math.max(100, w - (int) dp(34));
        normalLayouts.clear();
        activeLayouts.clear();
        normalTransLayouts.clear();
        activeTransLayouts.clear();
        lineCentersY.clear();

        float y = 0f;
        float gap = dp(18);
        float transGap = dp(4);
        for (Models.LyricLine ln : lines) {
            StaticLayout nl = StaticLayout.Builder.obtain(ln.text, 0, ln.text.length(), normalPaint, availW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(dp(3), 1f)
                    .build();
            StaticLayout al = StaticLayout.Builder.obtain(ln.text, 0, ln.text.length(), activePaint, availW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(dp(4), 1f)
                    .build();
            normalLayouts.add(nl);
            activeLayouts.add(al);

            StaticLayout ntl = null;
            StaticLayout atl = null;
            float transH = 0f;
            if (showTranslation && ln.trans != null && !ln.trans.isEmpty()) {
                ntl = StaticLayout.Builder.obtain(ln.trans, 0, ln.trans.length(), normalTransPaint, availW)
                        .setAlignment(Layout.Alignment.ALIGN_CENTER)
                        .setLineSpacing(dp(2), 1f)
                        .build();
                atl = StaticLayout.Builder.obtain(ln.trans, 0, ln.trans.length(), activeTransPaint, availW)
                        .setAlignment(Layout.Alignment.ALIGN_CENTER)
                        .setLineSpacing(dp(2.5f), 1f)
                        .build();
                transH = transGap + Math.max(ntl.getHeight(), atl.getHeight());
            }
            normalTransLayouts.add(ntl);
            activeTransLayouts.add(atl);

            float h = Math.max(nl.getHeight(), al.getHeight()) + transH;
            lineCentersY.add(y + h / 2f);
            y += h + gap;
        }
        contentHeight = y;
        lastLayoutWidth = w;
        if (activeIndex >= 0 && activeIndex < lineCentersY.size()) {
            targetScrollY = lineCentersY.get(activeIndex);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != lastLayoutWidth) rebuildLayouts();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (lines.isEmpty()) {
            normalPaint.setTextAlign(Paint.Align.CENTER);
            normalPaint.setAlpha(155);
            canvas.drawText("暂无歌词 · 点击下方「词」搜索或添加", w / 2f, h / 2f, normalPaint);
            normalPaint.setTextAlign(Paint.Align.LEFT);
            return;
        }

        if (lastLayoutWidth != w || normalLayouts.size() != lines.size()) {
            rebuildLayouts();
        }

        long nowNano = System.nanoTime();
        float dt = lastDrawNano > 0 ? Math.min(0.05f, (nowNano - lastDrawNano) / 1_000_000_000f) : 0.016f;
        lastDrawNano = nowNano;

        boolean needsAnim = false;
        if (!userDragging) {
            float diff = targetScrollY - currentScrollY;
            if (Math.abs(diff) > 0.5f) {
                currentScrollY += diff * (1f - (float) Math.exp(-10.5 * dt));
                needsAnim = true;
            } else {
                currentScrollY = targetScrollY;
            }
        }
        if (Math.abs(1.03f - activePop) > 0.004f) {
            activePop += (1.03f - activePop) * (1f - (float) Math.exp(-13.0 * dt));
            needsAnim = true;
        } else {
            activePop = 1.03f;
        }

        float centerY = h * 0.50f;
        float padX = dp(17);
        float transGap = dp(4);

        // Save offscreen alpha layer so top & bottom edges smoothly fade out without touching the backdrop
        int layerId = canvas.saveLayer(0f, 0f, w, h, null);

        boolean isStaticPlain = !lines.isEmpty() && lines.get(0).timeMs < 0;
        for (int i = 0; i < lines.size(); i++) {
            float lineMid = lineCentersY.get(i);
            float drawMid = centerY + (lineMid - currentScrollY);
            boolean isAct = (!isStaticPlain && i == activeIndex);
            StaticLayout mainL = isAct ? activeLayouts.get(i) : normalLayouts.get(i);
            StaticLayout transL = isAct ? activeTransLayouts.get(i) : normalTransLayouts.get(i);

            float totalH = mainL.getHeight() + (transL != null ? transGap + transL.getHeight() : 0f);
            float top = drawMid - totalH / 2f;
            if (top + totalH < -28 || top > h + 28) continue;

            float distNorm = Math.abs(drawMid - centerY) / (h * 0.50f);
            int alpha;
            if (isAct) {
                alpha = 255;
            } else if (isStaticPlain) {
                alpha = (int) Math.max(48, 225 * Math.pow(1f - Math.min(1f, distNorm), 0.75));
            } else {
                alpha = (int) Math.max(16, 150 * Math.pow(1f - Math.min(1f, distNorm), 1.35));
            }
            mainL.getPaint().setAlpha(alpha);
            if (transL != null) {
                int tAlpha = isAct ? 236 : (int) Math.max(12, alpha * 0.78f);
                transL.getPaint().setAlpha(tAlpha);
            }

            canvas.save();
            if (isAct) {
                canvas.scale(activePop, activePop, w / 2f, drawMid);
            }
            canvas.translate(padX, top);
            mainL.draw(canvas);
            if (transL != null) {
                canvas.translate(0, mainL.getHeight() + transGap);
                transL.draw(canvas);
            }
            canvas.restore();
        }

        // Apply soft top & bottom gradient alpha fade mask
        if (edgeFadeHeight != h) {
            edgeFadeHeight = h;
            float fadeFrac = Math.min(0.24f, dp(26) / Math.max(1f, (float) h));
            edgeFadePaint.setShader(new LinearGradient(
                    0f, 0f, 0f, h,
                    new int[]{0x00FFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0x00FFFFFF},
                    new float[]{0f, fadeFrac, 1f - fadeFrac, 1f},
                    Shader.TileMode.CLAMP
            ));
        }
        canvas.drawRect(0f, 0f, w, h, edgeFadePaint);
        canvas.restoreToCount(layerId);

        if (needsAnim) {
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (lines.isEmpty()) return false;
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                userDragging = true;
                movedEnough = false;
                downY = event.getY();
                lastTouchY = downY;
                return true;
            case MotionEvent.ACTION_MOVE:
                float dy = event.getY() - lastTouchY;
                if (Math.abs(event.getY() - downY) > dp(6)) movedEnough = true;
                currentScrollY = Math.max(0f, Math.min(contentHeight, currentScrollY - dy));
                targetScrollY = currentScrollY;
                lastTouchY = event.getY();
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                userDragging = false;
                userScrollUntilMs = System.currentTimeMillis() + 3000;
                if (!movedEnough && tapListener != null) {
                    float centerY = getHeight() * 0.50f;
                    float tapContentY = currentScrollY + (event.getY() - centerY);
                    int bestIdx = -1;
                    float bestDist = dp(40);
                    for (int i = 0; i < lineCentersY.size(); i++) {
                        float d = Math.abs(lineCentersY.get(i) - tapContentY);
                        if (d < bestDist) {
                            bestDist = d;
                            bestIdx = i;
                        }
                    }
                    if (bestIdx >= 0 && lines.get(bestIdx).timeMs >= 0) {
                        userScrollUntilMs = 0;
                        tapListener.onSeekRequested(lines.get(bestIdx).timeMs);
                    }
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
