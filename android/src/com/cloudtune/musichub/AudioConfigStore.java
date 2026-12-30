package com.cloudtune.musichub;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Arrays;

/**
 * Persistent configuration store for Phase 2 audiophile audio engine:
 * - Audio output mode (Standard / AAudio High-Precision / USB Bit-Perfect Direct)
 * - Custom 10-band floating-point Biquad EQ (31Hz ~ 16kHz, +-12dB) + Preamp + Balance + Soft-Limiter
 * - Built-in car/audiophile presets + custom preset persistence
 * - Gapless playback, Crossfade (0~5s, default OFF), ReplayGain (Track/Album)
 */
public class AudioConfigStore {
    private static final String PREFS = "cloudtune_audio_v2";

    public static final int OUTPUT_STANDARD = 0;
    public static final int OUTPUT_AAUDIO = 1;
    public static final int OUTPUT_USB_BIT_PERFECT = 2;

    public static final int RG_MODE_TRACK = 0;
    public static final int RG_MODE_ALBUM = 1;

    public static final String PRESET_FLAT = "flat";
    public static final String PRESET_CAR_BASS = "car_bass";
    public static final String PRESET_VOCAL = "vocal";
    public static final String PRESET_WARM = "warm";
    public static final String PRESET_CUSTOM = "custom";

    public static final double[] BAND_FREQS_HZ = new double[]{
            31.0, 62.0, 125.0, 250.0, 500.0,
            1000.0, 2000.0, 4000.0, 8000.0, 16000.0
    };

    public static final String[] BAND_LABELS = new String[]{
            "31Hz", "62Hz", "125Hz", "250Hz", "500Hz",
            "1kHz", "2kHz", "4kHz", "8kHz", "16kHz"
    };

    public static final String[] PRESET_IDS = new String[]{
            PRESET_FLAT, PRESET_CAR_BASS, PRESET_VOCAL, PRESET_WARM, PRESET_CUSTOM
    };

    public static final String[] PRESET_NAMES = new String[]{
            "原声", "车载低音", "人声", "柔和", "自定义"
    };

    public static float[] getPresetBands(String presetId) {
        if (PRESET_CAR_BASS.equals(presetId)) {
            return new float[]{5.5f, 6.0f, 4.0f, 1.5f, -1.0f, 0.0f, 1.5f, 2.5f, 2.0f, 1.0f};
        } else if (PRESET_VOCAL.equals(presetId)) {
            return new float[]{-1.5f, -1.0f, -0.5f, 1.0f, 2.5f, 3.5f, 4.0f, 2.5f, 1.0f, 0.0f};
        } else if (PRESET_WARM.equals(presetId)) {
            return new float[]{2.5f, 2.0f, 1.5f, 0.5f, 0.0f, -0.5f, -1.5f, -2.5f, -3.0f, -3.5f};
        }
        return new float[]{0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f};
    }

    public static float getPresetPreamp(String presetId) {
        if (PRESET_CAR_BASS.equals(presetId)) return -2.0f;
        if (PRESET_VOCAL.equals(presetId)) return -1.0f;
        if (PRESET_WARM.equals(presetId)) return -0.5f;
        return 0.0f;
    }

    public static String getPresetDisplayName(String presetId) {
        for (int i = 0; i < PRESET_IDS.length; i++) {
            if (PRESET_IDS[i].equals(presetId)) return PRESET_NAMES[i];
        }
        return "原声";
    }

    public static String getOutputModeLabel(int mode) {
        if (mode == OUTPUT_USB_BIT_PERFECT) return "USB 源码直通";
        if (mode == OUTPUT_AAUDIO) return "AAudio 高精度";
        return "标准兼容";
    }

    private final SharedPreferences sp;

    public AudioConfigStore(Context context) {
        this.sp = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public int getOutputMode() {
        int def = (Build.VERSION.SDK_INT >= 27) ? OUTPUT_AAUDIO : OUTPUT_STANDARD;
        return sp.getInt("output_mode", def);
    }

    public void setOutputMode(int mode) {
        int clamped = Math.max(OUTPUT_STANDARD, Math.min(OUTPUT_USB_BIT_PERFECT, mode));
        sp.edit().putInt("output_mode", clamped).apply();
    }

    public boolean isDspEnabled() {
        return sp.getBoolean("dsp_enabled", false);
    }

    public void setDspEnabled(boolean enabled) {
        sp.edit().putBoolean("dsp_enabled", enabled).apply();
    }

    public String getPresetId() {
        return sp.getString("preset_id", PRESET_FLAT);
    }

    public void setPresetId(String presetId) {
        sp.edit().putString("preset_id", presetId).apply();
    }

    public float[] getBandGainsDb() {
        float[] out = new float[10];
        String raw = sp.getString("band_gains", "");
        if (raw != null && !raw.isEmpty()) {
            String[] parts = raw.split(",");
            for (int i = 0; i < Math.min(10, parts.length); i++) {
                try {
                    out[i] = clamp(Float.parseFloat(parts[i].trim()), -12.0f, 12.0f);
                } catch (Exception ignored) {
                }
            }
        }
        return out;
    }

    public void setBandGainsDb(float[] gains) {
        if (gains == null || gains.length < 10) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i > 0) sb.append(',');
            sb.append(clamp(gains[i], -12.0f, 12.0f));
        }
        sp.edit().putString("band_gains", sb.toString()).apply();
    }

    public float[] getCustomBandGainsDb() {
        float[] out = new float[10];
        String raw = sp.getString("custom_band_gains", "");
        if (raw != null && !raw.isEmpty()) {
            String[] parts = raw.split(",");
            for (int i = 0; i < Math.min(10, parts.length); i++) {
                try {
                    out[i] = clamp(Float.parseFloat(parts[i].trim()), -12.0f, 12.0f);
                } catch (Exception ignored) {
                }
            }
        }
        return out;
    }

    public void saveCustomBandGainsDb(float[] gains, float preamp) {
        if (gains == null || gains.length < 10) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i > 0) sb.append(',');
            sb.append(clamp(gains[i], -12.0f, 12.0f));
        }
        sp.edit()
                .putString("custom_band_gains", sb.toString())
                .putFloat("custom_preamp_db", clamp(preamp, -12.0f, 12.0f))
                .apply();
    }

    public float getCustomPreampDb() {
        return clamp(sp.getFloat("custom_preamp_db", 0.0f), -12.0f, 12.0f);
    }

    public float getPreampDb() {
        return clamp(sp.getFloat("preamp_db", 0.0f), -12.0f, 12.0f);
    }

    public void setPreampDb(float db) {
        sp.edit().putFloat("preamp_db", clamp(db, -12.0f, 12.0f)).apply();
    }

    public float getBalance() {
        return clamp(sp.getFloat("balance", 0.0f), -1.0f, 1.0f);
    }

    public void setBalance(float bal) {
        sp.edit().putFloat("balance", clamp(bal, -1.0f, 1.0f)).apply();
    }

    public boolean isLimiterEnabled() {
        return sp.getBoolean("limiter_enabled", true);
    }

    public void setLimiterEnabled(boolean on) {
        sp.edit().putBoolean("limiter_enabled", on).apply();
    }

    /** Crossfade duration in seconds (0.0 = OFF default, up to 5.0s). */
    public float getCrossfadeSec() {
        return clamp(sp.getFloat("crossfade_sec", 0.0f), 0.0f, 5.0f);
    }

    public void setCrossfadeSec(float sec) {
        sp.edit().putFloat("crossfade_sec", clamp(sec, 0.0f, 5.0f)).apply();
    }

    public boolean isReplayGainEnabled() {
        return sp.getBoolean("replay_gain_enabled", true);
    }

    public void setReplayGainEnabled(boolean on) {
        sp.edit().putBoolean("replay_gain_enabled", on).apply();
    }

    public int getReplayGainMode() {
        return sp.getInt("replay_gain_mode", RG_MODE_TRACK);
    }

    public void setReplayGainMode(int mode) {
        sp.edit().putInt("replay_gain_mode", mode == RG_MODE_ALBUM ? RG_MODE_ALBUM : RG_MODE_TRACK).apply();
    }

    public void applyPreset(String presetId) {
        setPresetId(presetId);
        if (PRESET_CUSTOM.equals(presetId)) {
            setBandGainsDb(getCustomBandGainsDb());
            setPreampDb(getCustomPreampDb());
            setDspEnabled(true);
        } else if (PRESET_FLAT.equals(presetId)) {
            setBandGainsDb(getPresetBands(PRESET_FLAT));
            setPreampDb(0.0f);
        } else {
            setBandGainsDb(getPresetBands(presetId));
            setPreampDb(getPresetPreamp(presetId));
            setDspEnabled(true);
        }
    }

    public static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static float[] copyBands(float[] src) {
        return src == null ? new float[10] : Arrays.copyOf(src, 10);
    }
}
