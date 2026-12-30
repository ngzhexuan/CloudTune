package com.cloudtune.musichub;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * Right-edge A-Z / Pinyin fast-scroll sidebar (Poweramp / iOS style).
 */
public class AlphabetIndexBar extends View {

    public interface OnLetterListener {
        void onLetterSelected(char letter);
        void onTouchEnd();
    }

    private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#";
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int activeIdx = -1;
    private OnLetterListener listener;

    public AlphabetIndexBar(Context ctx) {
        super(ctx);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        activeBgPaint.setColor(0xFFEC4141);
    }

    public void setOnLetterListener(OnLetterListener l) {
        this.listener = l;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float padY = h * 0.03f;
        float usableH = h - padY * 2f;
        float step = usableH / LETTERS.length();
        float fontSize = Math.max(8f * getResources().getDisplayMetrics().density,
                Math.min(11f * getResources().getDisplayMetrics().density, step * 0.72f));
        textPaint.setTextSize(fontSize);

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textCenterOff = -(fm.ascent + fm.descent) / 2f;

        for (int i = 0; i < LETTERS.length(); i++) {
            float cy = padY + step * (i + 0.5f);
            boolean active = (i == activeIdx);
            if (active) {
                canvas.drawCircle(w / 2f, cy, Math.min(w * 0.44f, step * 0.48f), activeBgPaint);
                textPaint.setColor(Color.WHITE);
            } else {
                textPaint.setColor(0xAA9CA3B8);
            }
            canvas.drawText(String.valueOf(LETTERS.charAt(i)), w / 2f, cy + textCenterOff, textPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int h = getHeight();
        if (h <= 0) return false;
        int act = event.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
            getParent().requestDisallowInterceptTouchEvent(true);
            float padY = h * 0.03f;
            float usableH = Math.max(1f, h - padY * 2f);
            int idx = (int) ((event.getY() - padY) / usableH * LETTERS.length());
            idx = Math.max(0, Math.min(LETTERS.length() - 1, idx));
            if (idx != activeIdx) {
                activeIdx = idx;
                invalidate();
                if (listener != null) listener.onLetterSelected(LETTERS.charAt(idx));
            }
            return true;
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            activeIdx = -1;
            invalidate();
            if (listener != null) listener.onTouchEnd();
            return true;
        }
        return super.onTouchEvent(event);
    }
}
