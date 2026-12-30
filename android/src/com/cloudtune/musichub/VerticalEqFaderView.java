package com.cloudtune.musichub;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * Custom ultra-slim vertical EQ fader with center 0 dB anchored glowing fill,
 * delicate circular thumb, crisp frequency label, and 0.5 dB step magnetic zero snap.
 */
public class VerticalEqFaderView extends View {

    public interface OnBandChangeListener {
        void onBandChanging(int bandIndex, float db, boolean fromUser);
        void onBandTouchState(int bandIndex, boolean touching, float db);
    }

    private final int bandIndex;
    private final String freqLabel;
    private float valueDb = 0f;
    private boolean dragging = false;
    private boolean activeVisual = true;
    private OnBandChangeListener listener;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint zeroTickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();

    public VerticalEqFaderView(Context ctx, int bandIndex, String freqLabel) {
        super(ctx);
        this.bandIndex = bandIndex;
        this.freqLabel = freqLabel;
        float d = ctx.getResources().getDisplayMetrics().density;

        trackPaint.setColor(0xFF252B3D);
        trackPaint.setStyle(Paint.Style.FILL);

        zeroTickPaint.setColor(0x48FFFFFF);
        zeroTickPaint.setStrokeWidth(1.2f * d);
        zeroTickPaint.setStrokeCap(Paint.Cap.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);

        thumbGlowPaint.setColor(0x44EC4141);
        thumbGlowPaint.setStyle(Paint.Style.FILL);

        thumbPaint.setColor(0xFFFFFFFF);
        thumbPaint.setStyle(Paint.Style.FILL);

        thumbRingPaint.setStyle(Paint.Style.STROKE);
        thumbRingPaint.setStrokeWidth(1.8f * d);
        thumbRingPaint.setColor(0xFFEC4141);

        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTextSize(10f * d);
        labelPaint.setTypeface(Typeface.MONOSPACE);
    }

    public void setOnBandChangeListener(OnBandChangeListener l) {
        this.listener = l;
    }

    public void setValueDb(float db) {
        float clamped = AudioConfigStore.clamp(db, -12f, 12f);
        if (Math.abs(this.valueDb - clamped) > 0.001f) {
            this.valueDb = clamped;
            invalidate();
        }
    }

    public float getValueDb() {
        return valueDb;
    }

    public void setActiveVisual(boolean active) {
        if (this.activeVisual != active) {
            this.activeVisual = active;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        float cx = w * 0.5f;
        float topY = 12f * d;
        float labelH = 22f * d;
        float bottomY = Math.max(topY + 20f * d, h - labelH - 8f * d);
        float zeroY = (topY + bottomY) * 0.5f;
        float halfSpan = (bottomY - topY) * 0.5f;
        float trackW = 2.6f * d;

        // 1) Ultra-slim background track
        trackRect.set(cx - trackW * 0.5f, topY, cx + trackW * 0.5f, bottomY);
        canvas.drawRoundRect(trackRect, trackW, trackW, trackPaint);

        // 2) Subtle horizontal 0 dB center notch
        canvas.drawLine(cx - 5f * d, zeroY, cx + 5f * d, zeroY, zeroTickPaint);

        // 3) Center-anchored highlight fill from 0 dB toward thumb
        float norm = valueDb / 12f; // -1..+1
        float thumbY = zeroY - norm * halfSpan;
        if (Math.abs(valueDb) >= 0.05f) {
            float fTop = Math.min(zeroY, thumbY);
            float fBot = Math.max(zeroY, thumbY);
            if (activeVisual) {
                if (valueDb > 0f) {
                    fillPaint.setShader(new LinearGradient(0f, fTop, 0f, fBot,
                            0xFFF59E0B, 0xFFEC4141, Shader.TileMode.CLAMP));
                } else {
                    fillPaint.setShader(new LinearGradient(0f, fTop, 0f, fBot,
                            0xFFEC4141, 0xFFB81D3A, Shader.TileMode.CLAMP));
                }
            } else {
                fillPaint.setShader(null);
                fillPaint.setColor(0x557A8299);
            }
            fillRect.set(cx - trackW * 0.65f, fTop, cx + trackW * 0.65f, fBot);
            canvas.drawRoundRect(fillRect, trackW, trackW, fillPaint);
        }

        // 4) Refined circular thumb knob
        float knobR = (dragging ? 7.6f : 6.2f) * d;
        if (dragging && activeVisual) {
            thumbGlowPaint.setColor(valueDb >= 0f ? 0x48F59E0B : 0x48EC4141);
            canvas.drawCircle(cx, thumbY, knobR + 4.5f * d, thumbGlowPaint);
        }
        thumbPaint.setColor(activeVisual ? 0xFFF8FAFC : 0xFF8B93A8);
        canvas.drawCircle(cx, thumbY, knobR, thumbPaint);
        if (dragging || Math.abs(valueDb) >= 0.05f) {
            thumbRingPaint.setColor(activeVisual ? (valueDb > 0f ? 0xFFF59E0B : 0xFFEC4141) : 0xFF525B72);
            canvas.drawCircle(cx, thumbY, knobR, thumbRingPaint);
        }

        // 5) Crisp bottom frequency label
        labelPaint.setColor(dragging ? 0xFFFFFFFF : (activeVisual ? 0xAA9CA3B8 : 0x557A8299));
        labelPaint.setTypeface(dragging ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE);
        canvas.drawText(freqLabel, cx, h - 6f * d, labelPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int h = getHeight();
        if (h <= 0) return false;
        float d = getResources().getDisplayMetrics().density;
        float topY = 12f * d;
        float bottomY = Math.max(topY + 20f * d, h - 22f * d - 8f * d);
        float zeroY = (topY + bottomY) * 0.5f;
        float halfSpan = Math.max(1f, (bottomY - topY) * 0.5f);

        int act = event.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
            getParent().requestDisallowInterceptTouchEvent(true);
            boolean wasDragging = dragging;
            dragging = true;
            float clampedY = Math.max(topY, Math.min(bottomY, event.getY()));
            float rawDb = ((zeroY - clampedY) / halfSpan) * 12f;
            // Magnetic gentle snap near 0 dB, crisp 0.5 dB step elsewhere
            float snapped = Math.abs(rawDb) < 0.35f ? 0f : (Math.round(rawDb * 2f) / 2f);
            snapped = AudioConfigStore.clamp(snapped, -12f, 12f);
            boolean changed = Math.abs(snapped - valueDb) > 0.001f;
            valueDb = snapped;
            invalidate();
            if (!wasDragging && listener != null) {
                listener.onBandTouchState(bandIndex, true, valueDb);
            }
            if (changed && listener != null) {
                listener.onBandChanging(bandIndex, valueDb, true);
            }
            return true;
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            dragging = false;
            invalidate();
            if (listener != null) {
                listener.onBandTouchState(bandIndex, false, valueDb);
            }
            return true;
        }
        return super.onTouchEvent(event);
    }
}
