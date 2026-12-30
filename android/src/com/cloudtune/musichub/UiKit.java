package com.cloudtune.musichub;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.SeekBar;

public class UiKit {

    public static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable roundedBg(int fill, float radiusPx, int strokeColor, int strokeW) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokeW > 0) gd.setStroke(strokeW, strokeColor);
        return gd;
    }

    public static GradientDrawable gradientBg(int startColor, int endColor, float radiusPx,
                                              GradientDrawable.Orientation orient, int strokeColor, int strokeW) {
        GradientDrawable gd = new GradientDrawable(orient, new int[]{startColor, endColor});
        gd.setCornerRadius(radiusPx);
        if (strokeW > 0) gd.setStroke(strokeW, strokeColor);
        return gd;
    }

    public static void attachBounce(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                int act = event.getAction();
                if (act == MotionEvent.ACTION_DOWN) {
                    view.animate().scaleX(0.91f).scaleY(0.91f).setDuration(90).start();
                } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(190)
                            .setInterpolator(new OvershootInterpolator(1.6f)).start();
                }
                return false;
            }
        });
    }

    /**
     * Fast pure-Java downscale + separable box blur for atmospheric album-art backdrops.
     */
    public static Bitmap makeBlurredBackdrop(Bitmap src) {
        return makeDarkBlurredBackdrop(src, 0.56f, 48, 4);
    }

    /**
     * High-smoothness dark Gaussian-like blurred backdrop for atmospheric night-safe screens (e.g. Driving Mode).
     * brightnessFactor controls final luminance (e.g. 0.34f for ultra-dark subtle cover glow).
     */
    public static Bitmap makeDarkBlurredBackdrop(Bitmap src, float brightnessFactor, int dim, int radius) {
        if (src == null || src.isRecycled()) return null;
        int w = Math.max(24, dim);
        int h = Math.max(24, dim);
        Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
        int[] pix = new int[w * h];
        small.getPixels(pix, 0, w, 0, 0, w, h);
        small.recycle();

        int[] tmp = new int[w * h];
        for (int pass = 0; pass < 3; pass++) {
            // Horizontal pass
            for (int y = 0; y < h; y++) {
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    int r = 0, g = 0, b = 0, cnt = 0;
                    for (int dx = -radius; dx <= radius; dx++) {
                        int nx = Math.max(0, Math.min(w - 1, x + dx));
                        int c = pix[row + nx];
                        r += (c >> 16) & 0xFF;
                        g += (c >> 8) & 0xFF;
                        b += c & 0xFF;
                        cnt++;
                    }
                    tmp[row + x] = Color.rgb(r / cnt, g / cnt, b / cnt);
                }
            }
            // Vertical pass
            float scale = (pass == 2) ? brightnessFactor : 1.0f;
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < h; y++) {
                    int r = 0, g = 0, b = 0, cnt = 0;
                    for (int dy = -radius; dy <= radius; dy++) {
                        int ny = Math.max(0, Math.min(h - 1, y + dy));
                        int c = tmp[ny * w + x];
                        r += (c >> 16) & 0xFF;
                        g += (c >> 8) & 0xFF;
                        b += c & 0xFF;
                        cnt++;
                    }
                    int fr = Math.min(255, Math.max(0, Math.round((r / cnt) * scale)));
                    int fg = Math.min(255, Math.max(0, Math.round((g / cnt) * scale)));
                    int fb = Math.min(255, Math.max(0, Math.round((b / cnt) * scale)));
                    pix[y * w + x] = Color.rgb(fr, fg, fb);
                }
            }
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(pix, 0, w, 0, 0, w, h);
        return out;
    }

    /**
     * Lift a track's theme color to a bright, legible accent color suitable for dark backdrops.
     */
    public static int resolveBrightAccent(String hexColor, int fallbackColor) {
        if (hexColor == null || hexColor.trim().isEmpty()) return fallbackColor;
        try {
            int parsed = Color.parseColor(hexColor.trim());
            float[] hsv = new float[3];
            Color.colorToHSV(parsed, hsv);
            // If saturation is very low (grayscale cover), fall back to warm crimson accent
            if (hsv[1] < 0.14f) return fallbackColor;
            // Ensure vivid yet eye-comfortable highlight on dark OLED/blurred backgrounds
            hsv[1] = Math.max(0.45f, Math.min(0.82f, hsv[1]));
            hsv[2] = Math.max(0.92f, hsv[2]);
            int vivid = Color.HSVToColor(hsv);
            // Blend 22% toward white for luminous legibility
            int r = Math.min(255, (int) (Color.red(vivid) * 0.78f + 255 * 0.22f));
            int g = Math.min(255, (int) (Color.green(vivid) * 0.78f + 255 * 0.22f));
            int b = Math.min(255, (int) (Color.blue(vivid) * 0.78f + 255 * 0.22f));
            return Color.rgb(r, g, b);
        } catch (Exception ignored) {
            return fallbackColor;
        }
    }

    public static void styleSeekBar(Context ctx, SeekBar sb, int startColor, int endColor, int trackHeightDp, int thumbDp) {
        int h = dp(ctx, trackHeightDp);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x36FFFFFF);
        bg.setCornerRadius(h);
        bg.setSize(-1, h);

        GradientDrawable prog = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{startColor, endColor}
        );
        prog.setCornerRadius(h);
        prog.setSize(-1, h);

        ClipDrawable clip = new ClipDrawable(prog, Gravity.LEFT, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{bg, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        ld.setLayerHeight(0, h);
        ld.setLayerGravity(0, Gravity.CENTER_VERTICAL);
        ld.setLayerHeight(1, h);
        ld.setLayerGravity(1, Gravity.CENTER_VERTICAL);
        sb.setProgressDrawable(ld);

        int th = dp(ctx, thumbDp);
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(Color.WHITE);
        thumb.setStroke(dp(ctx, 2), (startColor & 0x00FFFFFF) | 0x55000000);
        thumb.setSize(th, th);
        sb.setThumb(thumb);
        sb.setSplitTrack(false);
    }

    /**
     * Crisp custom vector icon view rendered via anti-aliased Canvas paths (zero emoji inconsistency).
     */
    public static class IconView extends View {
        public static final int PLAY = 1;
        public static final int PAUSE = 2;
        public static final int PREV = 3;
        public static final int NEXT = 4;
        public static final int CHEVRON_DOWN = 5;
        public static final int CAR = 6;
        public static final int SYNC = 7;
        public static final int SEARCH = 8;
        public static final int LOOP = 9;
        public static final int SHUFFLE = 10;
        public static final int SINGLE = 11;
        public static final int QUEUE = 12;
        public static final int HEART = 13;
        public static final int HEART_FILLED = 14;
        public static final int MUSIC = 15;
        public static final int UPLOAD = 16;
        public static final int PLUS = 17;
        public static final int SETTINGS = 18;
        public static final int EQUALIZER = 19;
        public static final int SLIDERS = 20;
        public static final int MORE = 21;
        public static final int FOLDER = 22;
        public static final int IMAGE = 23;
        public static final int DISC = 24;
        public static final int ARTIST = 25;
        public static final int ALBUM_ARTIST = 26;
        public static final int FOLDER_TREE = 27;
        public static final int CALENDAR = 28;
        public static final int TAG = 29;
        public static final int CLOCK = 30;

        private int iconType;
        private int color;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        public IconView(Context ctx, int iconType, int color) {
            super(ctx);
            this.iconType = iconType;
            this.color = color;
            fillPaint.setStyle(Paint.Style.FILL);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
        }

        public void setIcon(int type) {
            if (this.iconType != type) {
                this.iconType = type;
                invalidate();
            }
        }

        public void setIconColor(int color) {
            if (this.color != color) {
                this.color = color;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float pad = Math.min(w, h) * 0.22f;
            float size = Math.min(w, h) - pad * 2f;
            float ox = (w - size) / 2f;
            float oy = (h - size) / 2f;
            float sw = Math.max(2f, size * 0.11f);

            fillPaint.setColor(color);
            strokePaint.setColor(color);
            strokePaint.setStrokeWidth(sw);
            path.reset();

            switch (iconType) {
                case PLAY: {
                    path.moveTo(ox + size * 0.26f, oy + size * 0.14f);
                    path.lineTo(ox + size * 0.86f, oy + size * 0.50f);
                    path.lineTo(ox + size * 0.26f, oy + size * 0.86f);
                    path.close();
                    c.drawPath(path, fillPaint);
                    break;
                }
                case PAUSE: {
                    float bw = size * 0.24f;
                    float r = bw * 0.35f;
                    rect.set(ox + size * 0.20f, oy + size * 0.16f, ox + size * 0.20f + bw, oy + size * 0.84f);
                    c.drawRoundRect(rect, r, r, fillPaint);
                    rect.set(ox + size * 0.56f, oy + size * 0.16f, ox + size * 0.56f + bw, oy + size * 0.84f);
                    c.drawRoundRect(rect, r, r, fillPaint);
                    break;
                }
                case PREV: {
                    float bw = size * 0.13f;
                    rect.set(ox + size * 0.16f, oy + size * 0.20f, ox + size * 0.16f + bw, oy + size * 0.80f);
                    c.drawRoundRect(rect, bw * 0.4f, bw * 0.4f, fillPaint);
                    path.moveTo(ox + size * 0.84f, oy + size * 0.20f);
                    path.lineTo(ox + size * 0.34f, oy + size * 0.50f);
                    path.lineTo(ox + size * 0.84f, oy + size * 0.80f);
                    path.close();
                    c.drawPath(path, fillPaint);
                    break;
                }
                case NEXT: {
                    float bw = size * 0.13f;
                    path.moveTo(ox + size * 0.16f, oy + size * 0.20f);
                    path.lineTo(ox + size * 0.66f, oy + size * 0.50f);
                    path.lineTo(ox + size * 0.16f, oy + size * 0.80f);
                    path.close();
                    c.drawPath(path, fillPaint);
                    rect.set(ox + size * 0.71f, oy + size * 0.20f, ox + size * 0.71f + bw, oy + size * 0.80f);
                    c.drawRoundRect(rect, bw * 0.4f, bw * 0.4f, fillPaint);
                    break;
                }
                case CHEVRON_DOWN: {
                    path.moveTo(ox + size * 0.16f, oy + size * 0.34f);
                    path.lineTo(ox + size * 0.50f, oy + size * 0.68f);
                    path.lineTo(ox + size * 0.84f, oy + size * 0.34f);
                    c.drawPath(path, strokePaint);
                    break;
                }
                case CAR: {
                    // Sleek steering wheel / car silhouette
                    rect.set(ox + size * 0.10f, oy + size * 0.44f, ox + size * 0.90f, oy + size * 0.74f);
                    c.drawRoundRect(rect, size * 0.10f, size * 0.10f, strokePaint);
                    path.moveTo(ox + size * 0.22f, oy + size * 0.44f);
                    path.lineTo(ox + size * 0.32f, oy + size * 0.22f);
                    path.lineTo(ox + size * 0.68f, oy + size * 0.22f);
                    path.lineTo(ox + size * 0.78f, oy + size * 0.44f);
                    c.drawPath(path, strokePaint);
                    c.drawCircle(ox + size * 0.28f, oy + size * 0.78f, size * 0.08f, fillPaint);
                    c.drawCircle(ox + size * 0.72f, oy + size * 0.78f, size * 0.08f, fillPaint);
                    break;
                }
                case SYNC: {
                    rect.set(ox + size * 0.16f, oy + size * 0.16f, ox + size * 0.84f, oy + size * 0.84f);
                    c.drawArc(rect, -60f, 160f, false, strokePaint);
                    c.drawArc(rect, 120f, 160f, false, strokePaint);
                    // Small arrowheads
                    path.moveTo(ox + size * 0.68f, oy + size * 0.14f);
                    path.lineTo(ox + size * 0.84f, oy + size * 0.26f);
                    path.lineTo(ox + size * 0.66f, oy + size * 0.34f);
                    c.drawPath(path, strokePaint);
                    path.reset();
                    path.moveTo(ox + size * 0.32f, oy + size * 0.86f);
                    path.lineTo(ox + size * 0.16f, oy + size * 0.74f);
                    path.lineTo(ox + size * 0.34f, oy + size * 0.66f);
                    c.drawPath(path, strokePaint);
                    break;
                }
                case SEARCH: {
                    float r = size * 0.30f;
                    float cx = ox + size * 0.44f;
                    float cy = oy + size * 0.44f;
                    c.drawCircle(cx, cy, r, strokePaint);
                    c.drawLine(cx + r * 0.72f, cy + r * 0.72f, ox + size * 0.86f, oy + size * 0.86f, strokePaint);
                    break;
                }
                case LOOP:
                case SINGLE: {
                    rect.set(ox + size * 0.14f, oy + size * 0.26f, ox + size * 0.86f, oy + size * 0.74f);
                    c.drawRoundRect(rect, size * 0.16f, size * 0.16f, strokePaint);
                    path.moveTo(ox + size * 0.68f, oy + size * 0.15f);
                    path.lineTo(ox + size * 0.80f, oy + size * 0.26f);
                    path.lineTo(ox + size * 0.68f, oy + size * 0.37f);
                    c.drawPath(path, strokePaint);
                    if (iconType == SINGLE) {
                        fillPaint.setTextSize(size * 0.34f);
                        fillPaint.setTextAlign(Paint.Align.CENTER);
                        fillPaint.setFakeBoldText(true);
                        c.drawText("1", ox + size * 0.50f, oy + size * 0.62f, fillPaint);
                    }
                    break;
                }
                case SHUFFLE: {
                    c.drawLine(ox + size * 0.15f, oy + size * 0.28f, ox + size * 0.84f, oy + size * 0.72f, strokePaint);
                    c.drawLine(ox + size * 0.15f, oy + size * 0.72f, ox + size * 0.84f, oy + size * 0.28f, strokePaint);
                    path.moveTo(ox + size * 0.72f, oy + size * 0.18f);
                    path.lineTo(ox + size * 0.86f, oy + size * 0.28f);
                    path.lineTo(ox + size * 0.72f, oy + size * 0.39f);
                    c.drawPath(path, strokePaint);
                    break;
                }
                case QUEUE: {
                    c.drawLine(ox + size * 0.24f, oy + size * 0.26f, ox + size * 0.86f, oy + size * 0.26f, strokePaint);
                    c.drawLine(ox + size * 0.24f, oy + size * 0.50f, ox + size * 0.86f, oy + size * 0.50f, strokePaint);
                    c.drawLine(ox + size * 0.24f, oy + size * 0.74f, ox + size * 0.86f, oy + size * 0.74f, strokePaint);
                    c.drawCircle(ox + size * 0.12f, oy + size * 0.26f, sw * 0.55f, fillPaint);
                    c.drawCircle(ox + size * 0.12f, oy + size * 0.50f, sw * 0.55f, fillPaint);
                    c.drawCircle(ox + size * 0.12f, oy + size * 0.74f, sw * 0.55f, fillPaint);
                    break;
                }
                case HEART:
                case HEART_FILLED: {
                    float cx = ox + size * 0.50f;
                    path.moveTo(cx, oy + size * 0.84f);
                    path.cubicTo(ox + size * 0.08f, oy + size * 0.54f, ox + size * 0.08f, oy + size * 0.20f, ox + size * 0.32f, oy + size * 0.20f);
                    path.cubicTo(ox + size * 0.43f, oy + size * 0.20f, cx, oy + size * 0.30f, cx, oy + size * 0.36f);
                    path.cubicTo(cx, oy + size * 0.30f, ox + size * 0.57f, oy + size * 0.20f, ox + size * 0.68f, oy + size * 0.20f);
                    path.cubicTo(ox + size * 0.92f, oy + size * 0.20f, ox + size * 0.92f, oy + size * 0.54f, cx, oy + size * 0.84f);
                    path.close();
                    c.drawPath(path, iconType == HEART_FILLED ? fillPaint : strokePaint);
                    break;
                }
                case MUSIC: {
                    c.drawLine(ox + size * 0.38f, oy + size * 0.72f, ox + size * 0.38f, oy + size * 0.24f, strokePaint);
                    c.drawLine(ox + size * 0.78f, oy + size * 0.64f, ox + size * 0.78f, oy + size * 0.16f, strokePaint);
                    c.drawLine(ox + size * 0.38f, oy + size * 0.24f, ox + size * 0.78f, oy + size * 0.16f, strokePaint);
                    c.drawCircle(ox + size * 0.28f, oy + size * 0.74f, size * 0.12f, fillPaint);
                    c.drawCircle(ox + size * 0.68f, oy + size * 0.66f, size * 0.12f, fillPaint);
                    break;
                }
                case UPLOAD: {
                    // Sleek upward arrow out of rounded tray
                    c.drawLine(ox + size * 0.50f, oy + size * 0.66f, ox + size * 0.50f, oy + size * 0.18f, strokePaint);
                    path.moveTo(ox + size * 0.28f, oy + size * 0.38f);
                    path.lineTo(ox + size * 0.50f, oy + size * 0.16f);
                    path.lineTo(ox + size * 0.72f, oy + size * 0.38f);
                    c.drawPath(path, strokePaint);
                    path.reset();
                    path.moveTo(ox + size * 0.16f, oy + size * 0.66f);
                    path.lineTo(ox + size * 0.16f, oy + size * 0.80f);
                    path.lineTo(ox + size * 0.84f, oy + size * 0.80f);
                    path.lineTo(ox + size * 0.84f, oy + size * 0.66f);
                    c.drawPath(path, strokePaint);
                    break;
                }
                case PLUS: {
                    c.drawLine(ox + size * 0.50f, oy + size * 0.18f, ox + size * 0.50f, oy + size * 0.82f, strokePaint);
                    c.drawLine(ox + size * 0.18f, oy + size * 0.50f, ox + size * 0.82f, oy + size * 0.50f, strokePaint);
                    break;
                }
                case SETTINGS: {
                    float cx = ox + size * 0.50f;
                    float cy = oy + size * 0.50f;
                    float rInner = size * 0.17f;
                    float rOuter = size * 0.31f;
                    float rTooth = size * 0.43f;
                    c.drawCircle(cx, cy, rInner, strokePaint);
                    c.drawCircle(cx, cy, rOuter, strokePaint);
                    for (int k = 0; k < 8; k++) {
                        double ang = k * Math.PI / 4.0;
                        float x1 = cx + (float) (Math.cos(ang) * rOuter);
                        float y1 = cy + (float) (Math.sin(ang) * rOuter);
                        float x2 = cx + (float) (Math.cos(ang) * rTooth);
                        float y2 = cy + (float) (Math.sin(ang) * rTooth);
                        c.drawLine(x1, y1, x2, y2, strokePaint);
                    }
                    break;
                }
                case EQUALIZER: {
                    float x1 = ox + size * 0.22f;
                    float x2 = ox + size * 0.50f;
                    float x3 = ox + size * 0.78f;
                    c.drawLine(x1, oy + size * 0.16f, x1, oy + size * 0.84f, strokePaint);
                    c.drawLine(x2, oy + size * 0.16f, x2, oy + size * 0.84f, strokePaint);
                    c.drawLine(x3, oy + size * 0.16f, x3, oy + size * 0.84f, strokePaint);
                    float kr = size * 0.095f;
                    c.drawCircle(x1, oy + size * 0.62f, kr, fillPaint);
                    c.drawCircle(x2, oy + size * 0.34f, kr, fillPaint);
                    c.drawCircle(x3, oy + size * 0.54f, kr, fillPaint);
                    break;
                }
                case SLIDERS: {
                    float y1 = oy + size * 0.26f;
                    float y2 = oy + size * 0.50f;
                    float y3 = oy + size * 0.74f;
                    c.drawLine(ox + size * 0.14f, y1, ox + size * 0.86f, y1, strokePaint);
                    c.drawLine(ox + size * 0.14f, y2, ox + size * 0.86f, y2, strokePaint);
                    c.drawLine(ox + size * 0.14f, y3, ox + size * 0.86f, y3, strokePaint);
                    float kr = size * 0.09f;
                    c.drawCircle(ox + size * 0.36f, y1, kr, fillPaint);
                    c.drawCircle(ox + size * 0.66f, y2, kr, fillPaint);
                    c.drawCircle(ox + size * 0.44f, y3, kr, fillPaint);
                    break;
                }
                case MORE: {
                    float cx = ox + size * 0.50f;
                    float dr = size * 0.085f;
                    c.drawCircle(cx, oy + size * 0.22f, dr, fillPaint);
                    c.drawCircle(cx, oy + size * 0.50f, dr, fillPaint);
                    c.drawCircle(cx, oy + size * 0.78f, dr, fillPaint);
                    break;
                }
                case FOLDER: {
                    path.moveTo(ox + size * 0.12f, oy + size * 0.24f);
                    path.lineTo(ox + size * 0.40f, oy + size * 0.24f);
                    path.lineTo(ox + size * 0.48f, oy + size * 0.34f);
                    path.lineTo(ox + size * 0.88f, oy + size * 0.34f);
                    path.lineTo(ox + size * 0.88f, oy + size * 0.78f);
                    path.lineTo(ox + size * 0.12f, oy + size * 0.78f);
                    path.close();
                    c.drawPath(path, strokePaint);
                    break;
                }
                case IMAGE: {
                    rect.set(ox + size * 0.14f, oy + size * 0.18f, ox + size * 0.86f, oy + size * 0.82f);
                    c.drawRoundRect(rect, size * 0.10f, size * 0.10f, strokePaint);
                    c.drawCircle(ox + size * 0.34f, oy + size * 0.38f, size * 0.075f, fillPaint);
                    path.moveTo(ox + size * 0.18f, oy + size * 0.74f);
                    path.lineTo(ox + size * 0.42f, oy + size * 0.50f);
                    path.lineTo(ox + size * 0.58f, oy + size * 0.64f);
                    path.lineTo(ox + size * 0.70f, oy + size * 0.52f);
                    path.lineTo(ox + size * 0.82f, oy + size * 0.74f);
                    c.drawPath(path, strokePaint);
                    break;
                }
                case DISC: {
                    float cx = ox + size * 0.50f;
                    float cy = oy + size * 0.50f;
                    c.drawCircle(cx, cy, size * 0.37f, strokePaint);
                    c.drawCircle(cx, cy, size * 0.11f, strokePaint);
                    break;
                }
                case ARTIST: {
                    float cx = ox + size * 0.50f;
                    c.drawCircle(cx, oy + size * 0.32f, size * 0.15f, strokePaint);
                    rect.set(ox + size * 0.20f, oy + size * 0.54f, ox + size * 0.80f, oy + size * 0.96f);
                    c.drawArc(rect, 195, 150, false, strokePaint);
                    break;
                }
                case ALBUM_ARTIST: {
                    c.drawCircle(ox + size * 0.40f, oy + size * 0.33f, size * 0.13f, strokePaint);
                    rect.set(ox + size * 0.14f, oy + size * 0.54f, ox + size * 0.66f, oy + size * 0.94f);
                    c.drawArc(rect, 195, 150, false, strokePaint);
                    c.drawCircle(ox + size * 0.69f, oy + size * 0.37f, size * 0.10f, strokePaint);
                    rect.set(ox + size * 0.52f, oy + size * 0.56f, ox + size * 0.88f, oy + size * 0.90f);
                    c.drawArc(rect, 215, 120, false, strokePaint);
                    break;
                }
                case FOLDER_TREE: {
                    c.drawLine(ox + size * 0.24f, oy + size * 0.18f, ox + size * 0.24f, oy + size * 0.76f, strokePaint);
                    c.drawLine(ox + size * 0.24f, oy + size * 0.42f, ox + size * 0.44f, oy + size * 0.42f, strokePaint);
                    c.drawLine(ox + size * 0.24f, oy + size * 0.76f, ox + size * 0.44f, oy + size * 0.76f, strokePaint);
                    rect.set(ox + size * 0.46f, oy + size * 0.28f, ox + size * 0.86f, oy + size * 0.52f);
                    c.drawRoundRect(rect, size * 0.06f, size * 0.06f, strokePaint);
                    rect.set(ox + size * 0.46f, oy + size * 0.62f, ox + size * 0.86f, oy + size * 0.86f);
                    c.drawRoundRect(rect, size * 0.06f, size * 0.06f, strokePaint);
                    break;
                }
                case CALENDAR: {
                    rect.set(ox + size * 0.16f, oy + size * 0.24f, ox + size * 0.84f, oy + size * 0.84f);
                    c.drawRoundRect(rect, size * 0.10f, size * 0.10f, strokePaint);
                    c.drawLine(ox + size * 0.16f, oy + size * 0.42f, ox + size * 0.84f, oy + size * 0.42f, strokePaint);
                    c.drawLine(ox + size * 0.34f, oy + size * 0.14f, ox + size * 0.34f, oy + size * 0.30f, strokePaint);
                    c.drawLine(ox + size * 0.66f, oy + size * 0.14f, ox + size * 0.66f, oy + size * 0.30f, strokePaint);
                    break;
                }
                case TAG: {
                    path.moveTo(ox + size * 0.18f, oy + size * 0.52f);
                    path.lineTo(ox + size * 0.52f, oy + size * 0.18f);
                    path.lineTo(ox + size * 0.82f, oy + size * 0.18f);
                    path.lineTo(ox + size * 0.82f, oy + size * 0.48f);
                    path.lineTo(ox + size * 0.48f, oy + size * 0.82f);
                    path.close();
                    c.drawPath(path, strokePaint);
                    c.drawCircle(ox + size * 0.67f, oy + size * 0.33f, size * 0.06f, fillPaint);
                    break;
                }
                case CLOCK: {
                    float cx = ox + size * 0.50f;
                    float cy = oy + size * 0.50f;
                    c.drawCircle(cx, cy, size * 0.36f, strokePaint);
                    c.drawLine(cx, cy, cx, cy - size * 0.20f, strokePaint);
                    c.drawLine(cx, cy, cx + size * 0.16f, cy + size * 0.10f, strokePaint);
                    break;
                }
            }
        }
    }

    /**
     * Smooth 3-bar crimson equalizer animation for active playing rows.
     */
    public static class EqualizerBarsView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private boolean playing = true;

        public EqualizerBarsView(Context ctx) {
            super(ctx);
            paint.setColor(0xFFFF5C5C);
        }

        public void setBarColor(int color) {
            if (paint.getColor() != color) {
                paint.setColor(color);
                invalidate();
            }
        }

        public void setPlaying(boolean isPlaying) {
            this.playing = isPlaying;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float bw = w / 5f;
            float gap = bw * 0.8f;
            float startX = (w - (bw * 3 + gap * 2)) / 2f;
            double t = System.currentTimeMillis() / 160.0;
            float[] heights = playing
                    ? new float[]{
                            0.35f + 0.55f * (float) Math.abs(Math.sin(t)),
                            0.35f + 0.62f * (float) Math.abs(Math.sin(t + 1.4)),
                            0.35f + 0.52f * (float) Math.abs(Math.sin(t + 2.7))
                    }
                    : new float[]{0.32f, 0.52f, 0.38f};

            for (int i = 0; i < 3; i++) {
                float bh = Math.max(bw, h * heights[i]);
                float x = startX + i * (bw + gap);
                r.set(x, h - bh, x + bw, h);
                canvas.drawRoundRect(r, bw / 2f, bw / 2f, paint);
            }

            if (playing) {
                postInvalidateOnAnimation();
            }
        }
    }

    /**
     * Resolved theme color palette for the entire Android UI.
     */
    public static class ThemeColors {
        public final String preset;
        public final int accent;       // Primary brand/active tint
        public final int accentEnd;    // Deeper gradient pair for buttons
        public final int bright;       // Luminous highlight for active titles & icons
        public final int softFill;     // Subtle ~12% row highlight fill
        public final int pillFill;     // Subtle ~20% pill/nav active fill
        public final int softBorder;   // Subtle ~35% accent hairline
        public final int bgTop;        // Subtle top tint for main root background
        public final int onAccentText; // Contrasting text/icon color on solid accent surfaces

        public ThemeColors(String preset, int accent, int accentEnd, int bright,
                           int softFill, int pillFill, int softBorder, int bgTop, int onAccentText) {
            this.preset = preset;
            this.accent = accent;
            this.accentEnd = accentEnd;
            this.bright = bright;
            this.softFill = softFill;
            this.pillFill = pillFill;
            this.softBorder = softBorder;
            this.bgTop = bgTop;
            this.onAccentText = onAccentText;
        }
    }

    /** Extract a vivid, dark-UI-friendly accent color from an album cover bitmap or hex fallback. */
    public static int extractCoverAccent(Bitmap cover, String hexFallback, int defaultColor) {
        if (cover != null && !cover.isRecycled()) {
            try {
                int w = cover.getWidth();
                int h = cover.getHeight();
                if (w > 0 && h > 0) {
                    int sw = Math.min(24, w);
                    int sh = Math.min(24, h);
                    Bitmap small = Bitmap.createScaledBitmap(cover, sw, sh, true);
                    int bestColor = 0;
                    float bestScore = -1f;
                    long sumR = 0, sumG = 0, sumB = 0, cnt = 0;
                    float[] hsv = new float[3];
                    for (int y = 0; y < sh; y++) {
                        for (int x = 0; x < sw; x++) {
                            int c = small.getPixel(x, y);
                            int r = Color.red(c);
                            int g = Color.green(c);
                            int b = Color.blue(c);
                            sumR += r; sumG += g; sumB += b; cnt++;
                            Color.colorToHSV(c, hsv);
                            float sat = hsv[1];
                            float val = hsv[2];
                            if (val < 0.16f || val > 0.96f) continue;
                            float score = sat * (0.45f + 0.55f * (1f - Math.abs(val - 0.62f)));
                            if (score > bestScore) {
                                bestScore = score;
                                bestColor = c;
                            }
                        }
                    }
                    if (small != cover) small.recycle();
                    if (bestScore >= 0.18f && bestColor != 0) {
                        Color.colorToHSV(bestColor, hsv);
                        hsv[1] = Math.max(0.45f, Math.min(0.84f, hsv[1]));
                        hsv[2] = Math.max(0.78f, Math.min(0.95f, hsv[2]));
                        return Color.HSVToColor(hsv);
                    }
                    if (cnt > 0) {
                        int avg = Color.rgb((int) (sumR / cnt), (int) (sumG / cnt), (int) (sumB / cnt));
                        Color.colorToHSV(avg, hsv);
                        if (hsv[1] >= 0.14f) {
                            hsv[1] = Math.max(0.42f, Math.min(0.80f, hsv[1]));
                            hsv[2] = Math.max(0.76f, Math.min(0.92f, hsv[2]));
                            return Color.HSVToColor(hsv);
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        return resolveBrightAccent(hexFallback, defaultColor);
    }

    public static ThemeColors resolveTheme(String preset, Bitmap cover, String hexFallback) {
        if (LocalStore.THEME_BLACK_GOLD.equals(preset)) {
            return new ThemeColors(preset,
                    0xFFD4AF37, 0xFFA6811E, 0xFFE8CA6A,
                    0x1ED4AF37, 0x2BD4AF37, 0x55E8CA6A,
                    0xFF19150C, 0xFF111216);
        }
        if (LocalStore.THEME_OCEAN_BLUE.equals(preset)) {
            return new ThemeColors(preset,
                    0xFF3B82F6, 0xFF1D4ED8, 0xFF60A5FA,
                    0x1E3B82F6, 0x2B3B82F6, 0x5560A5FA,
                    0xFF0D1524, 0xFFFFFFFF);
        }
        if (LocalStore.THEME_FOREST_GREEN.equals(preset)) {
            return new ThemeColors(preset,
                    0xFF1DB954, 0xFF15803D, 0xFF34D399,
                    0x1E1DB954, 0x2B1DB954, 0x5534D399,
                    0xFF0C1812, 0xFF0A0D0B);
        }
        if (LocalStore.THEME_PURE_WHITE.equals(preset)) {
            return new ThemeColors(preset,
                    0xFFF1F5F9, 0xFFCBD5E1, 0xFFFFFFFF,
                    0x1CFFFFFF, 0x26FFFFFF, 0x48FFFFFF,
                    0xFF14151A, 0xFF111216);
        }
        if (LocalStore.THEME_DYNAMIC_COVER.equals(preset)) {
            int base = extractCoverAccent(cover, hexFallback, 0xFFEC4141);
            int r = Color.red(base), g = Color.green(base), b = Color.blue(base);
            int end = Color.rgb((int) (r * 0.72f), (int) (g * 0.72f), (int) (b * 0.72f));
            int bright = Color.rgb(
                    Math.min(255, (int) (r * 0.80f + 255 * 0.20f)),
                    Math.min(255, (int) (g * 0.80f + 255 * 0.20f)),
                    Math.min(255, (int) (b * 0.80f + 255 * 0.20f)));
            int bgTop = Color.rgb(
                    Math.min(36, 12 + (int) (r * 0.11f)),
                    Math.min(36, 12 + (int) (g * 0.11f)),
                    Math.min(40, 16 + (int) (b * 0.11f)));
            int softFill = (base & 0x00FFFFFF) | 0x1E000000;
            int pillFill = (base & 0x00FFFFFF) | 0x2C000000;
            int softBorder = (bright & 0x00FFFFFF) | 0x55000000;
            double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
            int onText = lum > 0.68 ? 0xFF111216 : 0xFFFFFFFF;
            return new ThemeColors(preset, base, end, bright, softFill, pillFill, softBorder, bgTop, onText);
        }
        // Default: Crimson Night (暗夜红)
        return new ThemeColors(LocalStore.THEME_CRIMSON,
                0xFFEC4141, 0xFFC81E1E, 0xFFFF4D4F,
                0x1AE53935, 0x28EC4141, 0x55FF6B6B,
                0xFF1A1016, 0xFFFFFFFF);
    }

    public static String getUiStylePresetLabel(String preset) {
        if (LocalStore.STYLE_SPOTIFY_DARK.equals(preset)) return "暗黑效率";
        if (LocalStore.STYLE_AUDIOPHILE_PRO.equals(preset)) return "发烧专业";
        return "流体极简";
    }

    public static String getThemePresetLabel(String preset) {
        if (LocalStore.THEME_BLACK_GOLD.equals(preset)) return "黑金";
        if (LocalStore.THEME_OCEAN_BLUE.equals(preset)) return "深海蓝";
        if (LocalStore.THEME_FOREST_GREEN.equals(preset)) return "森林绿";
        if (LocalStore.THEME_PURE_WHITE.equals(preset)) return "极简白";
        if (LocalStore.THEME_DYNAMIC_COVER.equals(preset)) return "跟随封面";
        return "暗夜红";
    }

    public static String getPlayerStyleLabel(String style) {
        if (LocalStore.PLAYER_STYLE_VINYL.equals(style)) return "经典黑胶";
        if (LocalStore.PLAYER_STYLE_LYRICS.equals(style)) return "纯粹歌词";
        return "大气封面";
    }

    public static String getPlayerBgLabel(String mode) {
        if (LocalStore.PLAYER_BG_DARK.equals(mode)) return "纯净深黑";
        if (LocalStore.PLAYER_BG_WALLPAPER.equals(mode)) return "相册壁纸";
        return "封面模糊";
    }

    /** Formats compact or audiophile-detailed track quality badge (format + bitrate). */
    public static String formatTrackQualityBadge(Models.Track t, boolean detailed) {
        if (t == null || t.fileName == null) return "";
        String fn = t.fileName.toLowerCase(java.util.Locale.ROOT);
        String fmt = "";
        boolean lossless = false;
        if (fn.endsWith(".flac")) { fmt = "FLAC"; lossless = true; }
        else if (fn.endsWith(".wav")) { fmt = "WAV"; lossless = true; }
        else if (fn.endsWith(".alac")) { fmt = "ALAC"; lossless = true; }
        else if (fn.endsWith(".ape")) { fmt = "APE"; lossless = true; }
        else if (fn.endsWith(".dsf") || fn.endsWith(".dff")) { fmt = "DSD"; lossless = true; }
        else if (detailed) {
            if (fn.endsWith(".mp3")) fmt = "MP3";
            else if (fn.endsWith(".m4a") || fn.endsWith(".aac")) fmt = "AAC";
            else if (fn.endsWith(".opus")) fmt = "OPUS";
            else if (fn.endsWith(".ogg")) fmt = "OGG";
        }
        if (fmt.isEmpty()) return "";
        if (!detailed) return lossless ? fmt : "";
        if (t.fileSize > 0 && t.duration > 1.0) {
            int kbps = (int) Math.round((t.fileSize * 8.0) / (t.duration * 1000.0));
            if (kbps >= 64 && kbps <= 12000) {
                if (lossless && kbps >= 1600) {
                    return fmt + " · Hi-Res " + kbps + "k";
                }
                return fmt + " · " + kbps + "k";
            }
        }
        return fmt;
    }
}
