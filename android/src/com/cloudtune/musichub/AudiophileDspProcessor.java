package com.cloudtune.musichub;

import androidx.annotation.NonNull;
import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;

import java.nio.ByteBuffer;

/**
 * Custom Media3 floating-point (64-bit internal double) audiophile DSP processor:
 * - 10-band cascaded RBJ Peaking EQ Biquad filters (31Hz ~ 16kHz, +-12dB, Direct Form II Transposed)
 * - Preamp gain (+-12dB)
 * - ReplayGain automatic loudness leveling (with peak anti-clipping protection)
 * - Left / Right channel balance
 * - Smooth tanh Soft-Clipping Limiter (zero distortion below -1.1 dBFS, strictly bounded < 0 dBFS)
 * - Hard-Bypass lock: when USB Bit-Perfect direct output is active, ALL DSP is completely bypassed
 *   so raw PCM passes untouched to the USB DAC.
 *
 * Strictly does NOT use Android's legacy 5-band android.media.audiofx.Equalizer.
 */
@UnstableApi
public class AudiophileDspProcessor extends BaseAudioProcessor {

    public static final int NUM_BANDS = 10;
    private static final double PEAKING_Q = 1.4142135623730951; // 1-octave Q for 10-band ISO EQ
    private static final double LIMITER_THRESHOLD = 0.88;       // ~ -1.1 dBFS
    private static final double LIMITER_CEILING = 0.995;

    private static final double INV_INT16 = 1.0 / 32768.0;
    private static final double INV_INT24 = 1.0 / 8388608.0;
    private static final double INV_INT32 = 1.0 / 2147483648.0;

    private static final class DspParams {
        final boolean dspEnabled;
        final float[] bandGainsDb;
        final float preampDb;
        final float balance;
        final boolean limiterEnabled;
        final double replayGainLinear;
        final double replayGainDb;
        final boolean replayGainApplied;
        final long version;

        DspParams(boolean dspEnabled, float[] bandGainsDb, float preampDb, float balance,
                  boolean limiterEnabled, double replayGainLinear, double replayGainDb,
                  boolean replayGainApplied, long version) {
            this.dspEnabled = dspEnabled;
            this.bandGainsDb = bandGainsDb;
            this.preampDb = preampDb;
            this.balance = balance;
            this.limiterEnabled = limiterEnabled;
            this.replayGainLinear = replayGainLinear;
            this.replayGainDb = replayGainDb;
            this.replayGainApplied = replayGainApplied;
            this.version = version;
        }
    }

    private volatile boolean hardBypass = false;
    private volatile DspParams activeParams = new DspParams(
            false, new float[NUM_BANDS], 0f, 0f, true, 1.0, 0.0, false, 1L
    );
    private final Object paramLock = new Object();
    private long paramSeq = 1L;

    // Audio-thread-only biquad coefficients & filter delay states (zero allocations in queueInput)
    private long appliedVersion = -1L;
    private int appliedSampleRate = 0;
    private int appliedChannels = 0;

    private final double[] b0 = new double[NUM_BANDS];
    private final double[] b1 = new double[NUM_BANDS];
    private final double[] b2 = new double[NUM_BANDS];
    private final double[] a1 = new double[NUM_BANDS];
    private final double[] a2 = new double[NUM_BANDS];
    private final boolean[] bandActive = new boolean[NUM_BANDS];

    // Delay states: [band * maxCh + ch]
    private double[] z1 = new double[NUM_BANDS * 8];
    private double[] z2 = new double[NUM_BANDS * 8];
    private int maxChannels = 8;

    private double cachedLinearGain = 1.0;
    private double cachedGainL = 1.0;
    private double cachedGainR = 1.0;
    private boolean cachedNeedProcessing = false;
    private boolean cachedLimiter = true;

    public AudiophileDspProcessor() {
        resetCoefficientsToIdentity();
    }

    public void setHardBypass(boolean bypass) {
        this.hardBypass = bypass;
    }

    public boolean isHardBypass() {
        return hardBypass;
    }

    public void updateDspConfig(boolean dspEnabled, float[] bandGainsDb, float preampDb,
                                float balance, boolean limiterEnabled) {
        synchronized (paramLock) {
            DspParams cur = activeParams;
            float[] copy = new float[NUM_BANDS];
            if (bandGainsDb != null) {
                for (int i = 0; i < Math.min(NUM_BANDS, bandGainsDb.length); i++) {
                    copy[i] = AudioConfigStore.clamp(bandGainsDb[i], -12.0f, 12.0f);
                }
            }
            activeParams = new DspParams(
                    dspEnabled,
                    copy,
                    AudioConfigStore.clamp(preampDb, -12.0f, 12.0f),
                    AudioConfigStore.clamp(balance, -1.0f, 1.0f),
                    limiterEnabled,
                    cur.replayGainLinear,
                    cur.replayGainDb,
                    cur.replayGainApplied,
                    ++paramSeq
            );
        }
    }

    public void updateReplayGain(boolean enabled, Float gainDb, Float peak) {
        synchronized (paramLock) {
            DspParams cur = activeParams;
            double lin = 1.0;
            double appliedDb = 0.0;
            boolean applied = false;
            if (enabled && gainDb != null && !Float.isNaN(gainDb) && !Float.isInfinite(gainDb)) {
                double clampedDb = Math.max(-24.0, Math.min(18.0, gainDb));
                lin = Math.pow(10.0, clampedDb / 20.0);
                // Prevent clipping based on track/album peak tag
                if (peak != null && peak > 0.01f && !Float.isNaN(peak)) {
                    if (lin * peak > 0.99) {
                        lin = 0.99 / peak;
                        clampedDb = 20.0 * Math.log10(Math.max(1e-6, lin));
                    }
                }
                appliedDb = clampedDb;
                applied = Math.abs(clampedDb) >= 0.05;
            }
            activeParams = new DspParams(
                    cur.dspEnabled,
                    cur.bandGainsDb,
                    cur.preampDb,
                    cur.balance,
                    cur.limiterEnabled,
                    lin,
                    appliedDb,
                    applied,
                    ++paramSeq
            );
        }
    }

    public boolean isEffectivelyProcessing() {
        if (hardBypass) return false;
        DspParams p = activeParams;
        if (p.replayGainApplied) return true;
        if (!p.dspEnabled) return false;
        if (Math.abs(p.preampDb) >= 0.05f || Math.abs(p.balance) >= 0.01f) return true;
        for (int i = 0; i < NUM_BANDS; i++) {
            if (Math.abs(p.bandGainsDb[i]) >= 0.05f) return true;
        }
        return false;
    }

    public double getAppliedReplayGainDb() {
        if (hardBypass) return 0.0;
        DspParams p = activeParams;
        return p.replayGainApplied ? p.replayGainDb : 0.0;
    }

    public boolean isReplayGainEffectivelyActive() {
        return !hardBypass && activeParams.replayGainApplied;
    }

    public boolean isDspToggleOn() {
        return !hardBypass && activeParams.dspEnabled;
    }

    @NonNull
    @Override
    protected AudioFormat onConfigure(@NonNull AudioFormat inputAudioFormat) throws UnhandledAudioFormatException {
        if (hardBypass) {
            // Completely step out of Media3's audio sink chain in USB Bit-Perfect mode!
            return AudioFormat.NOT_SET;
        }
        int enc = inputAudioFormat.encoding;
        if (enc != C.ENCODING_PCM_16BIT
                && enc != C.ENCODING_PCM_24BIT
                && enc != C.ENCODING_PCM_32BIT
                && enc != C.ENCODING_PCM_FLOAT) {
            return AudioFormat.NOT_SET;
        }
        // Preserve exact PCM encoding & sample rate to avoid forcing unwanted resampling/downconversion
        return inputAudioFormat;
    }

    @Override
    protected void onFlush() {
        clearFilterStates();
        appliedVersion = -1L;
    }

    @Override
    protected void onReset() {
        clearFilterStates();
        appliedVersion = -1L;
        appliedSampleRate = 0;
        appliedChannels = 0;
    }

    @Override
    public void queueInput(@NonNull ByteBuffer inputBuffer) {
        int remaining = inputBuffer.remaining();
        if (remaining == 0) return;

        // Hard-bypass safety net (even if flipped mid-track before next reconfigure)
        if (hardBypass) {
            ByteBuffer out = replaceOutputBuffer(remaining);
            out.put(inputBuffer);
            out.flip();
            return;
        }

        int sr = inputAudioFormat.sampleRate;
        int ch = inputAudioFormat.channelCount;
        int enc = inputAudioFormat.encoding;
        if (sr <= 0 || ch <= 0) {
            ByteBuffer out = replaceOutputBuffer(remaining);
            out.put(inputBuffer);
            out.flip();
            return;
        }

        DspParams p = activeParams;
        if (p.version != appliedVersion || sr != appliedSampleRate || ch != appliedChannels) {
            recomputeCoefficients(p, sr, ch);
        }

        if (!cachedNeedProcessing) {
            // Fast bit-transparent pass-through when DSP & ReplayGain are inactive
            ByteBuffer out = replaceOutputBuffer(remaining);
            out.put(inputBuffer);
            out.flip();
            return;
        }

        ByteBuffer out = replaceOutputBuffer(remaining);
        int bytesPerSample = getBytesPerSample(enc);
        int frameBytes = bytesPerSample * ch;
        int frameCount = remaining / frameBytes;

        for (int f = 0; f < frameCount; f++) {
            for (int c = 0; c < ch; c++) {
                double s = readSample(inputBuffer, enc);
                s = processSampleDouble(s, c);
                writeSample(out, enc, s);
            }
        }
        // Copy any trailing partial bytes if present
        while (inputBuffer.hasRemaining()) {
            out.put(inputBuffer.get());
        }
        out.flip();
    }

    /**
     * Exposed package-private helper for automated DSP mathematical verification tests!
     */
    double processSampleDouble(double sample, int channelIdx) {
        double x = sample * cachedLinearGain;
        if (channelIdx == 0) x *= cachedGainL;
        else if (channelIdx == 1) x *= cachedGainR;

        int chSlot = Math.min(channelIdx, maxChannels - 1);
        for (int k = 0; k < NUM_BANDS; k++) {
            if (!bandActive[k]) continue;
            int idx = k * maxChannels + chSlot;
            double y = b0[k] * x + z1[idx];
            z1[idx] = b1[k] * x - a1[k] * y + z2[idx];
            z2[idx] = b2[k] * x - a2[k] * y;
            x = y;
        }

        if (cachedLimiter) {
            x = applySoftClipLimiter(x);
        } else {
            if (x > 1.0) x = 1.0;
            else if (x < -1.0) x = -1.0;
        }
        return x;
    }

    public static double applySoftClipLimiter(double x) {
        double ax = Math.abs(x);
        if (ax <= LIMITER_THRESHOLD) return x;
        double span = LIMITER_CEILING - LIMITER_THRESHOLD;
        double excess = (ax - LIMITER_THRESHOLD) / span;
        double limited = LIMITER_THRESHOLD + span * Math.tanh(excess);
        return x >= 0.0 ? limited : -limited;
    }

    /**
     * Configure filter math for a given sample rate & channel count (also callable from unit tests).
     */
    void configureForTest(int sampleRate, int channels) {
        recomputeCoefficients(activeParams, sampleRate, channels);
    }

    private void recomputeCoefficients(DspParams p, int sampleRate, int channels) {
        if (channels > maxChannels) {
            maxChannels = channels;
            z1 = new double[NUM_BANDS * maxChannels];
            z2 = new double[NUM_BANDS * maxChannels];
        } else if (sampleRate != appliedSampleRate || channels != appliedChannels) {
            clearFilterStates();
        }

        appliedSampleRate = sampleRate;
        appliedChannels = channels;
        appliedVersion = p.version;

        double totalGain = 1.0;
        if (p.replayGainApplied) {
            totalGain *= p.replayGainLinear;
        }
        boolean anyBand = false;
        if (p.dspEnabled) {
            totalGain *= Math.pow(10.0, p.preampDb / 20.0);
            cachedGainL = (p.balance > 0f) ? (1.0 - p.balance) : 1.0;
            cachedGainR = (p.balance < 0f) ? (1.0 + p.balance) : 1.0;

            for (int k = 0; k < NUM_BANDS; k++) {
                double f0 = AudioConfigStore.BAND_FREQS_HZ[k];
                double gDb = p.bandGainsDb[k];
                if (Math.abs(gDb) < 0.02 || f0 >= sampleRate * 0.45) {
                    b0[k] = 1.0; b1[k] = 0.0; b2[k] = 0.0;
                    a1[k] = 0.0; a2[k] = 0.0;
                    bandActive[k] = false;
                } else {
                    // RBJ Audio EQ Cookbook Peaking EQ
                    double A = Math.pow(10.0, gDb / 40.0);
                    double w0 = 2.0 * Math.PI * f0 / sampleRate;
                    double cosW0 = Math.cos(w0);
                    double sinW0 = Math.sin(w0);
                    double alpha = sinW0 / (2.0 * PEAKING_Q);

                    double a0 = 1.0 + alpha / A;
                    b0[k] = (1.0 + alpha * A) / a0;
                    b1[k] = (-2.0 * cosW0) / a0;
                    b2[k] = (1.0 - alpha * A) / a0;
                    a1[k] = (-2.0 * cosW0) / a0;
                    a2[k] = (1.0 - alpha / A) / a0;
                    bandActive[k] = true;
                    anyBand = true;
                }
            }
        } else {
            cachedGainL = 1.0;
            cachedGainR = 1.0;
            resetCoefficientsToIdentity();
        }

        cachedLinearGain = totalGain;
        cachedLimiter = p.limiterEnabled;
        cachedNeedProcessing = anyBand
                || p.replayGainApplied
                || Math.abs(totalGain - 1.0) > 1e-4
                || Math.abs(cachedGainL - 1.0) > 1e-4
                || Math.abs(cachedGainR - 1.0) > 1e-4;
    }

    private void resetCoefficientsToIdentity() {
        for (int k = 0; k < NUM_BANDS; k++) {
            b0[k] = 1.0; b1[k] = 0.0; b2[k] = 0.0;
            a1[k] = 0.0; a2[k] = 0.0;
            bandActive[k] = false;
        }
    }

    private void clearFilterStates() {
        for (int i = 0; i < z1.length; i++) {
            z1[i] = 0.0;
            z2[i] = 0.0;
        }
    }

    private static int getBytesPerSample(int enc) {
        if (enc == C.ENCODING_PCM_16BIT) return 2;
        if (enc == C.ENCODING_PCM_24BIT) return 3;
        return 4; // PCM_32BIT or PCM_FLOAT
    }

    private static double readSample(ByteBuffer buf, int enc) {
        if (enc == C.ENCODING_PCM_16BIT) {
            return buf.getShort() * INV_INT16;
        } else if (enc == C.ENCODING_PCM_24BIT) {
            int b0 = buf.get() & 0xFF;
            int b1 = buf.get() & 0xFF;
            int b2 = buf.get(); // sign-extended MSB
            int v = b0 | (b1 << 8) | (b2 << 16);
            return v * INV_INT24;
        } else if (enc == C.ENCODING_PCM_32BIT) {
            return buf.getInt() * INV_INT32;
        } else {
            return buf.getFloat();
        }
    }

    private static void writeSample(ByteBuffer out, int enc, double s) {
        if (enc == C.ENCODING_PCM_16BIT) {
            int v = (int) Math.round(s * 32767.0);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            out.putShort((short) v);
        } else if (enc == C.ENCODING_PCM_24BIT) {
            int v = (int) Math.round(s * 8388607.0);
            if (v > 8388607) v = 8388607;
            else if (v < -8388608) v = -8388608;
            out.put((byte) (v & 0xFF));
            out.put((byte) ((v >> 8) & 0xFF));
            out.put((byte) ((v >> 16) & 0xFF));
        } else if (enc == C.ENCODING_PCM_32BIT) {
            long v = Math.round(s * 2147483647.0);
            if (v > Integer.MAX_VALUE) v = Integer.MAX_VALUE;
            else if (v < Integer.MIN_VALUE) v = Integer.MIN_VALUE;
            out.putInt((int) v);
        } else {
            out.putFloat((float) s);
        }
    }
}
