package com.cloudtune.musichub;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Real-time smooth frequency response curve view for the 10-band EQ.
 * Renders subtle grid lines (+12 / 0 / -12 dB), a softly glowing crimson-to-amber
 * cubic spline curve, delicate gradient fill underneath, and smooth preset animations.
 */
public class EqCurveView extends View {

    private final float[] displayed = new float[10];
    private final float[] animStart = new float[10];
    private final float[] animTarget = new float[10];
    private ValueAnimator animator;

    private int activeBandIndex = -1;
    private boolean eqEnabled = true;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint zeroLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeGuidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path curvePath = new Path();
    private final Path fillPath = new Path();
    private final float[] px = new float[10];
    private final float[] py = new float[10];

    private int lastW = 0;
    private int lastH = 0;

    public EqCurveView(Context ctx) {
        super(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;

        gridPaint.setColor(0x14FFFFFF);
        gridPaint.setStrokeWidth(1f * d);
        gridPaint.setStyle(Paint.Style.STROKE);

        zeroLinePaint.setColor(0x2EFFFFFF);
        zeroLinePaint.setStrokeWidth(1f * d);
        zeroLinePaint.setStyle(Paint.Style.STROKE);

        labelPaint.setColor(0x789CA3B8);
        labelPaint.setTextSize(9.5f * d);
        labelPaint.setTypeface(Typeface.MONOSPACE);

        fillPaint.setStyle(Paint.Style.FILL);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(7.5f * d);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);

        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeWidth(2.4f * d);
        curvePaint.setStrokeCap(Paint.Cap.ROUND);
        curvePaint.setStrokeJoin(Paint.Join.ROUND);

        dotPaint.setStyle(Paint.Style.FILL);

        activeGuidePaint.setColor(0x38F59E0B);
        activeGuidePaint.setStrokeWidth(1f * d);
        activeGuidePaint.setStyle(Paint.Style.STROKE);
    }

    public void setEqEnabled(boolean enabled) {
        if (this.eqEnabled != enabled) {
            this.eqEnabled = enabled;
            invalidate();
        }
    }

    public void setActiveBand(int bandIdx) {
        if (this.activeBandIndex != bandIdx) {
            this.activeBandIndex = bandIdx;
            invalidate();
        }
    }

    public void setBandGainsImmediate(float[] gains) {
        if (gains == null || gains.length < 10) return;
        if (animator != null) animator.cancel();
        for (int i = 0; i < 10; i++) {
            displayed[i] = AudioConfigStore.clamp(gains[i], -12f, 12f);
            animTarget[i] = displayed[i];
        }
        invalidate();
    }

    public void animateToBandGains(float[] gains) {
        if (gains == null || gains.length < 10) return;
        if (animator != null) animator.cancel();
        System.arraycopy(displayed, 0, animStart, 0, 10);
        for (int i = 0; i < 10; i++) {
            animTarget[i] = AudioConfigStore.clamp(gains[i], -12f, 12f);
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(240);
        animator.setInterpolator(new DecelerateInterpolator(2.0f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float f = (Float) animation.getAnimatedValue();
                for (int i = 0; i < 10; i++) {
                    displayed[i] = animStart[i] + (animTarget[i] - animStart[i]) * f;
                }
                invalidate();
            }
        });
        animator.start();
    }

    private void ensureShaders(int w, int h, float padL, float padR, float padT, float padB) {
        if (w == lastW && h == lastH) return;
        lastW = w;
        lastH = h;
        curvePaint.setShader(new LinearGradient(
                padL, 0f, w - padR, 0f,
                new int[]{0xFFFF4D5E, 0xFFEC4141, 0xFFF59E0B},
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP
        ));
        glowPaint.setShader(new LinearGradient(
                padL, 0f, w - padR, 0f,
                new int[]{0x38FF4D5E, 0x34EC4141, 0x38F59E0B},
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP
        ));
        fillPaint.setShader(new LinearGradient(
                0f, padT, 0f, h - padB,
                new int[]{0x34EC4141, 0x1AF59E0B, 0x000E111B},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP
        ));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 40 || h <= 40) return;

        float d = getResources().getDisplayMetrics().density;
        float padL = 34f * d;
        float padR = 16f * d;
        float padT = 16f * d;
        float padB = 16f * d;
        float plotW = Math.max(1f, w - padL - padR);
        float plotH = Math.max(1f, h - padT - padB);
        float zeroY = padT + plotH * 0.5f;

        ensureShaders(w, h, padL, padR, padT, padB);

        // Horizontal reference grid lines (+12, +6, 0, -6, -12)
        float[] dbLevels = new float[]{12f, 6f, 0f, -6f, -12f};
        Paint.FontMetrics fm = labelPaint.getFontMetrics();
        float textMid = -(fm.ascent + fm.descent) * 0.5f;

        for (float lvl : dbLevels) {
            float y = zeroY - (lvl / 12f) * (plotH * 0.5f);
            boolean isZero = (lvl == 0f);
            canvas.drawLine(padL, y, w - padR, y, isZero ? zeroLinePaint : gridPaint);
            if (lvl == 12f || lvl == 0f || lvl == -12f) {
                String lbl = lvl > 0 ? "+12" : (lvl < 0 ? "-12" : "  0");
                canvas.drawText(lbl, 8f * d, y + textMid, labelPaint);
            }
        }

        // Subtle vertical band grid guides & compute points
        for (int i = 0; i < 10; i++) {
            px[i] = padL + (plotW * i / 9f);
            float g = eqEnabled ? displayed[i] : 0f;
            py[i] = zeroY - (g / 12f) * (plotH * 0.5f);
            canvas.drawLine(px[i], padT, px[i], h - padB,
                    (i == activeBandIndex && eqEnabled) ? activeGuidePaint : gridPaint);
        }

        // Build smooth Catmull-Rom cubic spline through all 10 control points
        curvePath.reset();
        curvePath.moveTo(px[0], py[0]);
        for (int i = 0; i < 9; i++) {
            float x0 = i > 0 ? px[i - 1] : px[i];
            float y0 = i > 0 ? py[i - 1] : py[i];
            float x1 = px[i];
            float y1 = py[i];
            float x2 = px[i + 1];
            float y2 = py[i + 1];
            float x3 = i + 2 < 10 ? px[i + 2] : px[i + 1];
            float y3 = i + 2 < 10 ? py[i + 2] : py[i + 1];

            float cp1x = x1 + (x2 - x0) / 6f;
            float cp1y = clampY(y1 + (y2 - y0) / 6f, padT - 4f * d, h - padB + 4f * d);
            float cp2x = x2 - (x3 - x1) / 6f;
            float cp2y = clampY(y2 - (y3 - y1) / 6f, padT - 4f * d, h - padB + 4f * d);
            curvePath.cubicTo(cp1x, cp1y, cp2x, cp2y, x2, y2);
        }

        // Closed gradient fill under curve down to bottom of plot
        fillPath.reset();
        fillPath.addPath(curvePath);
        fillPath.lineTo(px[9], h - padB);
        fillPath.lineTo(px[0], h - padB);
        fillPath.close();

        int alphaScale = eqEnabled ? 255 : 90;
        fillPaint.setAlpha(alphaScale);
        glowPaint.setAlpha(eqEnabled ? 255 : 55);
        curvePaint.setAlpha(alphaScale);

        canvas.drawPath(fillPath, fillPaint);
        canvas.drawPath(curvePath, glowPaint);
        canvas.drawPath(curvePath, curvePaint);

        // Draw subtle node dots (highlight active band dot when dragging)
        for (int i = 0; i < 10; i++) {
            boolean act = (i == activeBandIndex && eqEnabled);
            if (act) {
                dotPaint.setColor(0x55F59E0B);
                canvas.drawCircle(px[i], py[i], 7.5f * d, dotPaint);
                dotPaint.setColor(0xFFFFFFFF);
                canvas.drawCircle(px[i], py[i], 3.8f * d, dotPaint);
            } else {
                dotPaint.setColor(eqEnabled ? 0xDDF1F5F9 : 0x5594A3B8);
                canvas.drawCircle(px[i], py[i], 2.2f * d, dotPaint);
            }
        }
    }

    private static float clampY(float y, float minY, float maxY) {
        return Math.max(minY, Math.min(maxY, y));
    }
}
