package com.cloudtune.musichub;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * Sleek ultra-slim horizontal slider matching VerticalEqFaderView's visual language.
 * Supports center-anchored mode (Preamp / Balance) and left-anchored mode (Crossfade).
 */
public class SlimCenterSliderView extends View {

    public interface OnValueChangeListener {
        void onValueChanged(float value, boolean fromUser);
    }

    private float minVal = -12f;
    private float maxVal = 12f;
    private float step = 0.5f;
    private float value = 0f;
    private boolean centerAnchored = true;
    private int accentStart = 0xFFEC4141;
    private int accentEnd = 0xFFF59E0B;
    private boolean dragging = false;
    private OnValueChangeListener listener;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint centerTickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    public SlimCenterSliderView(Context ctx) {
        super(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;
        trackPaint.setColor(0xFF252B3D);
        centerTickPaint.setColor(0x4CFFFFFF);
        centerTickPaint.setStrokeWidth(1.2f * d);
        thumbPaint.setColor(0xFFF8FAFC);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(1.8f * d);
    }

    public void configure(float min, float max, float step, boolean centerAnchored, int accentStart, int accentEnd) {
        this.minVal = min;
        this.maxVal = max;
        this.step = step;
        this.centerAnchored = centerAnchored;
        this.accentStart = accentStart;
        this.accentEnd = accentEnd;
        invalidate();
    }

    public void setValue(float v) {
        float c = Math.max(minVal, Math.min(maxVal, v));
        if (Math.abs(this.value - c) > 0.0005f) {
            this.value = c;
            invalidate();
        }
    }

    public float getValue() {
        return value;
    }

    public void setOnValueChangeListener(OnValueChangeListener l) {
        this.listener = l;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        float padX = 10f * d;
        float cy = h * 0.5f;
        float trackH = 2.6f * d;
        float span = Math.max(1f, w - padX * 2f);
        float frac = (value - minVal) / Math.max(0.0001f, maxVal - minVal);
        float thumbX = padX + frac * span;

        // Track
        r.set(padX, cy - trackH * 0.5f, w - padX, cy + trackH * 0.5f);
        canvas.drawRoundRect(r, trackH, trackH, trackPaint);

        // Anchor fill
        float anchorX = centerAnchored ? (padX + span * 0.5f) : padX;
        if (centerAnchored) {
            canvas.drawLine(anchorX, cy - 5f * d, anchorX, cy + 5f * d, centerTickPaint);
        }
        float left = Math.min(anchorX, thumbX);
        float right = Math.max(anchorX, thumbX);
        if (right - left > 1f) {
            fillPaint.setShader(new LinearGradient(left, 0f, right, 0f, accentStart, accentEnd, Shader.TileMode.CLAMP));
            r.set(left, cy - trackH * 0.65f, right, cy + trackH * 0.65f);
            canvas.drawRoundRect(r, trackH, trackH, fillPaint);
        }

        // Thumb
        float knobR = (dragging ? 7.6f : 6.2f) * d;
        if (dragging) {
            glowPaint.setColor((accentEnd & 0x00FFFFFF) | 0x44000000);
            canvas.drawCircle(thumbX, cy, knobR + 4.5f * d, glowPaint);
        }
        canvas.drawCircle(thumbX, cy, knobR, thumbPaint);
        if (dragging || Math.abs(thumbX - anchorX) > 2f * d) {
            ringPaint.setColor(accentEnd);
            canvas.drawCircle(thumbX, cy, knobR, ringPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int w = getWidth();
        if (w <= 0) return false;
        float d = getResources().getDisplayMetrics().density;
        float padX = 10f * d;
        float span = Math.max(1f, w - padX * 2f);

        int act = event.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
            getParent().requestDisallowInterceptTouchEvent(true);
            dragging = true;
            float frac = Math.max(0f, Math.min(1f, (event.getX() - padX) / span));
            float raw = minVal + frac * (maxVal - minVal);
            float mid = (minVal + maxVal) * 0.5f;
            float snapped;
            if (centerAnchored && Math.abs(raw - mid) < (maxVal - minVal) * 0.025f) {
                snapped = mid;
            } else if (step > 0f) {
                snapped = Math.round(raw / step) * step;
            } else {
                snapped = raw;
            }
            snapped = Math.max(minVal, Math.min(maxVal, snapped));
            boolean changed = Math.abs(snapped - value) > 0.0005f;
            value = snapped;
            invalidate();
            if (changed && listener != null) {
                listener.onValueChanged(value, true);
            }
            return true;
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            dragging = false;
            invalidate();
            return true;
        }
        return super.onTouchEvent(event);
    }
}
