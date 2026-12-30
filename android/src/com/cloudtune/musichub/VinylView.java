package com.cloudtune.musichub;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.view.View;

/**
 * Audiophile rotating Vinyl Turntable view:
 * - Maximized vinyl presence (~72%~76% phone screen width when paired with adaptive container)
 * - Proportionally enlarged circular album cover (67.5% of disc radius) with crisp bevel ring
 * - Layered micro-grooves, subtle outer rim glossy sheen, and dark-silver brushed metallic tonearm
 * - Strictly bounded breathing ambient glow (zero edge clipping or lyric overlap)
 */
public class VinylView extends View {
    private final Paint auraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint groovePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coverBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coverInnerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint holePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armMetalPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armHeadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();

    private Bitmap coverBitmap = null;
    private BitmapShader coverShader = null;
    private boolean playing = false;
    private int themeColor = 0xFFEC4141;
    private float angle = 0f;
    private float armAngle = -26f;
    private float pulsePhase = 0f;
    private long lastFrameMs = 0L;

    private int cachedW = 0;
    private int cachedH = 0;
    private int cachedThemeColor = 0;
    private float cachedCx, cachedCy, cachedOuterR, cachedDiscR, cachedArtR, cachedAuraMaxR;
    private float cachedPivotX, cachedPivotY, cachedArmLen;

    public VinylView(Context ctx) {
        super(ctx);
        haloPaint.setColor(0x16FFFFFF);
        haloStrokePaint.setStyle(Paint.Style.STROKE);
        haloStrokePaint.setStrokeWidth(1.6f);
        haloStrokePaint.setColor(0x26FFFFFF);

        discPaint.setColor(0xFF0B0D12);

        rimGlowPaint.setStyle(Paint.Style.STROKE);
        rimGlowPaint.setStrokeWidth(2.2f);
        rimGlowPaint.setColor(0x26FFFFFF);

        groovePaint.setStyle(Paint.Style.STROKE);
        groovePaint.setStrokeWidth(1.05f);

        coverBorderPaint.setStyle(Paint.Style.STROKE);
        coverBorderPaint.setStrokeWidth(4.5f);
        coverBorderPaint.setColor(0xFF0A0B0F);

        coverInnerRingPaint.setStyle(Paint.Style.STROKE);
        coverInnerRingPaint.setStrokeWidth(1.2f);
        coverInnerRingPaint.setColor(0x28FFFFFF);

        labelPaint.setColor(0xFFEC4141);

        armShadowPaint.setColor(0x66000000);
        armShadowPaint.setStrokeCap(Paint.Cap.ROUND);

        armMetalPaint.setStrokeCap(Paint.Cap.ROUND);
        armHighlightPaint.setColor(0x4AD2DCEB);
        armHighlightPaint.setStrokeCap(Paint.Cap.ROUND);
        armHeadPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setThemeColor(int color) {
        if (this.themeColor == color) return;
        this.themeColor = color;
        rebuildShadersIfNeeded(getWidth(), getHeight());
        invalidate();
    }

    public void setCover(Bitmap bmp) {
        if (bmp == coverBitmap) return;
        coverBitmap = bmp;
        if (bmp != null) {
            coverShader = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            coverPaint.setShader(coverShader);
            updateCoverMatrix();
        } else {
            coverShader = null;
            coverPaint.setShader(null);
        }
        invalidate();
    }

    public void setPlaying(boolean isPlaying) {
        this.playing = isPlaying;
        lastFrameMs = System.nanoTime();
        invalidate();
    }

    private void rebuildShadersIfNeeded(int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (w == cachedW && h == cachedH && themeColor == cachedThemeColor) return;
        cachedW = w;
        cachedH = h;
        cachedThemeColor = themeColor;

        // Compact safe padding so the vinyl disc maximizes real presence (~72%~76% width) without clipping
        float glowPadding = dp(10f);
        float topTonearmExtra = dp(6f);
        float availW = Math.max(dp(72f), w - getPaddingLeft() - getPaddingRight());
        float availH = Math.max(dp(72f), h - getPaddingTop() - getPaddingBottom() - topTonearmExtra);

        float safeOuterR = Math.min(availW, availH) / 2f - glowPadding;
        cachedOuterR = Math.max(dp(40f), safeOuterR);
        cachedDiscR = cachedOuterR * 0.962f;
        // Enlarged center album art (67.5% of vinyl radius) for crisp cover visibility
        cachedArtR = cachedDiscR * 0.675f;
        cachedAuraMaxR = cachedOuterR + glowPadding;

        cachedCx = getPaddingLeft() + availW / 2f;
        cachedCy = getPaddingTop() + topTonearmExtra + availH / 2f;

        // Subtle off-center metallic turntable pivot safely tucked at top shoulder
        cachedPivotX = cachedCx + cachedOuterR * 0.14f;
        float pivotCapR = cachedOuterR * 0.082f;
        float desiredPivotY = cachedCy - cachedOuterR * 1.03f;
        cachedPivotY = Math.max(getPaddingTop() + pivotCapR + dp(2f), desiredPivotY);
        cachedArmLen = cachedOuterR * 0.56f;

        int c1 = Color.argb(128, Color.red(themeColor), Color.green(themeColor), Color.blue(themeColor));
        int c2 = Color.argb(42, Color.red(themeColor), Color.green(themeColor), Color.blue(themeColor));
        auraPaint.setShader(new RadialGradient(
                cachedCx, cachedCy, Math.max(1f, cachedAuraMaxR),
                new int[]{c1, c2, Color.TRANSPARENT},
                new float[]{0.44f, 0.78f, 1f},
                Shader.TileMode.CLAMP
        ));
        discPaint.setShader(new RadialGradient(
                cachedCx, cachedCy, Math.max(1f, cachedDiscR),
                new int[]{0xFF0A0B0F, 0xFF141720, 0xFF0A0C12, 0xFF191D28},
                new float[]{0.0f, 0.72f, 0.92f, 1.0f},
                Shader.TileMode.CLAMP
        ));
        sheenPaint.setShader(new SweepGradient(
                cachedCx, cachedCy,
                new int[]{0x00FFFFFF, 0x26FFFFFF, 0x06FFFFFF, 0x00FFFFFF, 0x1EFFFFFF, 0x00FFFFFF},
                new float[]{0.00f, 0.12f, 0.24f, 0.48f, 0.62f, 0.76f}
        ));
        armMetalPaint.setShader(new LinearGradient(
                cachedPivotX, cachedPivotY,
                cachedPivotX + cachedArmLen * 0.24f, cachedPivotY + cachedArmLen,
                new int[]{0xFF94A3B8, 0xFF64748B, 0xFF7C8B9E},
                null,
                Shader.TileMode.CLAMP
        ));
        updateCoverMatrix();
    }

    private void updateCoverMatrix() {
        if (coverBitmap == null || coverShader == null || cachedArtR <= 0f) return;
        float scale = Math.max((cachedArtR * 2f) / coverBitmap.getWidth(), (cachedArtR * 2f) / coverBitmap.getHeight());
        shaderMatrix.reset();
        shaderMatrix.setScale(scale, scale);
        shaderMatrix.postTranslate(
                cachedCx - coverBitmap.getWidth() * scale / 2f,
                cachedCy - coverBitmap.getHeight() * scale / 2f
        );
        coverShader.setLocalMatrix(shaderMatrix);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildShadersIfNeeded(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        rebuildShadersIfNeeded(w, h);

        long now = System.nanoTime();
        float dt = lastFrameMs > 0 ? Math.min(0.05f, (now - lastFrameMs) / 1_000_000_000f) : 0.016f;
        lastFrameMs = now;

        float targetArm = playing ? 6f : -26f;
        float armStep = 1f - (float) Math.exp(-9.0 * dt);
        armAngle += (targetArm - armAngle) * armStep;
        if (playing) {
            angle = (angle + dt * 14.5f) % 360f;
            pulsePhase = (pulsePhase + dt * 2.2f) % ((float) (Math.PI * 2.0));
        }

        float cx = cachedCx;
        float cy = cachedCy;
        float outerR = cachedOuterR;
        float discR = cachedDiscR;
        float artR = cachedArtR;

        // 1) Breathing ambient glow strictly within cachedAuraMaxR
        float breath = playing ? (0.58f + 0.42f * (float) Math.sin(pulsePhase)) : 0.28f;
        auraPaint.setAlpha((int) (235 * breath));
        canvas.save();
        float auraScale = 0.93f + 0.07f * breath;
        canvas.scale(auraScale, auraScale, cx, cy);
        canvas.drawCircle(cx, cy, cachedAuraMaxR, auraPaint);
        canvas.restore();

        // 2) Subtle translucent outer glass platter ring
        canvas.drawCircle(cx, cy, outerR, haloPaint);
        canvas.drawCircle(cx, cy, outerR, haloStrokePaint);

        // 3) Rotating vinyl disc + fine layered micro-grooves + enlarged center cover art
        canvas.save();
        canvas.rotate(angle, cx, cy);
        canvas.drawCircle(cx, cy, discR, discPaint);

        int idx = 0;
        for (float f = 0.70f; f <= 0.965f; f += 0.028f) {
            groovePaint.setColor((idx++ % 2 == 0) ? 0x16FFFFFF : 0x0BFFFFFF);
            canvas.drawCircle(cx, cy, discR * f, groovePaint);
        }
        canvas.drawCircle(cx, cy, discR - 1f, rimGlowPaint);

        if (coverBitmap != null && coverShader != null) {
            canvas.drawCircle(cx, cy, artR, coverPaint);
            canvas.drawCircle(cx, cy, artR, coverBorderPaint);
            canvas.drawCircle(cx, cy, artR - 2.2f, coverInnerRingPaint);
        } else {
            canvas.drawCircle(cx, cy, artR, labelPaint);
            holePaint.setColor(0xFF14151B);
            canvas.drawCircle(cx, cy, artR * 0.22f, holePaint);
            holePaint.setColor(0xFFCBD5E1);
            canvas.drawCircle(cx, cy, artR * 0.07f, holePaint);
        }
        canvas.restore();

        // 4) Static studio diagonal specular sheen across vinyl grooves
        canvas.drawCircle(cx, cy, discR, sheenPaint);

        // 5) Refined brushed dark-silver / gunmetal metallic tonearm
        float pivotX = cachedPivotX;
        float pivotY = cachedPivotY;
        float armLen = cachedArmLen;
        float elbowX = pivotX + armLen * 0.20f;
        float elbowY = pivotY + armLen * 0.86f;
        float tipX = pivotX + armLen * 0.11f;
        float tipY = pivotY + armLen * 1.03f;

        canvas.save();
        canvas.rotate(armAngle, pivotX, pivotY);

        // Soft drop shadow
        armShadowPaint.setStrokeWidth(Math.max(4.5f, outerR * 0.030f));
        canvas.drawLine(pivotX + 3f, pivotY + 5f, elbowX + 3f, elbowY + 5f, armShadowPaint);
        canvas.drawLine(elbowX + 3f, elbowY + 5f, tipX + 3f, tipY + 5f, armShadowPaint);

        // Brushed dark-silver metallic arm tube
        armMetalPaint.setStrokeWidth(Math.max(4f, outerR * 0.025f));
        canvas.drawLine(pivotX, pivotY, elbowX, elbowY, armMetalPaint);

        // Subtle cylindrical specular edge highlight
        armHighlightPaint.setStrokeWidth(Math.max(1.2f, outerR * 0.008f));
        canvas.drawLine(pivotX - 1f, pivotY, elbowX - 1f, elbowY, armHighlightPaint);

        // Angled dark gunmetal cartridge headshell
        armHeadPaint.setColor(0xFF475569);
        armHeadPaint.setStrokeWidth(Math.max(8.5f, outerR * 0.054f));
        canvas.drawLine(elbowX, elbowY, tipX, tipY, armHeadPaint);

        armHeadPaint.setColor(0xFF64748B);
        armHeadPaint.setStrokeWidth(Math.max(3.5f, outerR * 0.022f));
        canvas.drawLine(elbowX, elbowY, tipX, tipY, armHeadPaint);

        // Brushed dark gunmetal pivot assembly
        armHeadPaint.setColor(0xFF1E2433);
        canvas.drawCircle(pivotX, pivotY, outerR * 0.082f, armHeadPaint);
        armHeadPaint.setColor(0xFF64748B);
        canvas.drawCircle(pivotX, pivotY, outerR * 0.056f, armHeadPaint);
        armHeadPaint.setColor(0xFF94A3B8);
        canvas.drawCircle(pivotX, pivotY, outerR * 0.024f, armHeadPaint);
        canvas.restore();

        if (playing || Math.abs(targetArm - armAngle) > 0.2f) {
            postInvalidateOnAnimation();
        }
    }
}
