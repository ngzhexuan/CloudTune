package com.cloudtune.musichub;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioMixerAttributes;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.Locale;

/**
 * Official Android Audio Output & USB Bit-Perfect Direct Controller (NO libusb / NO native C hacks).
 *
 * Three selectable output modes:
 * 1. OUTPUT_STANDARD: Standard Android AudioTrack pipeline
 * 2. OUTPUT_AAUDIO: High-precision / low-latency AAudio path (API 27+)
 * 3. OUTPUT_USB_BIT_PERFECT: Official Android 14+ (API 34+) AudioManager.getSupportedMixerAttributes()
 *    + AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT negotiation on attached USB DAC.
 *
 * Truthfulness guarantee:
 * - Never fakes "USB Bit-Perfect". bitPerfectActive is ONLY true when API >= 34, a USB DAC is attached,
 *   MIXER_BEHAVIOR_BIT_PERFECT is advertised by the OS for that device, AND setPreferredMixerAttributes()
 *   returns true.
 * - On Android < 14 or when no Bit-Perfect USB DAC is attached, gracefully falls back to AAudio (API 27+)
 *   or Standard and populates an honest human-readable fallbackReason.
 */
public class AudioOutputController {

    public interface RouteChangeListener {
        void onAudioRouteChanged(RouteState newState);
    }

    public static class RouteState {
        public int requestedMode = AudioConfigStore.OUTPUT_AAUDIO;
        public boolean bitPerfectActive = false;
        public boolean aaudioActive = false;
        public boolean usbDeviceAttached = false;
        public AudioDeviceInfo usbDevice = null;
        public String deviceName = "本机扬声器";
        public String shortBadge = "AAudio";
        public String outputTitle = "AAudio 高精度通路";
        public int negotiatedSampleRate = 0;
        public String negotiatedEncoding = "";
        public String fallbackReason = "";
    }

    private final AudioManager audioManager;
    private final AudioAttributes mediaAttrs;
    private final RouteChangeListener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile RouteState currentState = new RouteState();
    private AudioDeviceInfo lastBitPerfectDevice = null;
    private int lastRequestedMode = AudioConfigStore.OUTPUT_AAUDIO;
    private int lastTrackSampleRate = 44100;
    private int lastTrackBits = 16;
    private int lastTrackChannels = 2;

    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
            renegotiateAsync();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
            renegotiateAsync();
        }
    };

    public AudioOutputController(Context context, RouteChangeListener listener) {
        this.audioManager = (AudioManager) context.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
        this.listener = listener;
        this.mediaAttrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        if (audioManager != null) {
            try {
                audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler);
            } catch (Exception ignored) {
            }
        }
    }

    public void release() {
        clearPreviousBitPerfect();
        if (audioManager != null) {
            try {
                audioManager.unregisterAudioDeviceCallback(deviceCallback);
            } catch (Exception ignored) {
            }
        }
    }

    public RouteState getCurrentState() {
        return currentState;
    }

    private void renegotiateAsync() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                RouteState st = negotiate(lastRequestedMode, lastTrackSampleRate, lastTrackBits, lastTrackChannels);
                if (listener != null) {
                    listener.onAudioRouteChanged(st);
                }
            }
        });
    }

    /**
     * Negotiate active output route for the requested mode and current track's native format.
     */
    public synchronized RouteState negotiate(int requestedMode, int trackSampleRate, int trackBits, int trackChannels) {
        this.lastRequestedMode = requestedMode;
        if (trackSampleRate > 0) this.lastTrackSampleRate = trackSampleRate;
        if (trackBits > 0) this.lastTrackBits = trackBits;
        if (trackChannels > 0) this.lastTrackChannels = trackChannels;

        RouteState st = new RouteState();
        st.requestedMode = requestedMode;

        AudioDeviceInfo usbDev = findUsbOutputDevice();
        st.usbDeviceAttached = (usbDev != null);
        st.usbDevice = usbDev;
        st.deviceName = describeActiveDevice(usbDev);

        if (requestedMode == AudioConfigStore.OUTPUT_USB_BIT_PERFECT) {
            if (Build.VERSION.SDK_INT < 34) {
                clearPreviousBitPerfect();
                applyAaudioOrStandardFallback(st, "当前安卓版本低于 Android 14 (API 34)，系统未开放官方 Bit-Perfect 混音直通接口，已平滑降级至 AAudio");
            } else if (usbDev == null) {
                clearPreviousBitPerfect();
                applyAaudioOrStandardFallback(st, "未检测到外接 USB DAC 音频设备，已平滑降级至 AAudio");
            } else {
                boolean negotiated = tryEnableAndroid14BitPerfect(usbDev, st);
                if (!negotiated) {
                    clearPreviousBitPerfect();
                    applyAaudioOrStandardFallback(st, st.fallbackReason.isEmpty()
                            ? "当前 USB 设备或系统 ROM 未返回 Bit-Perfect 混音属性，已平滑降级至 AAudio"
                            : st.fallbackReason);
                }
            }
        } else if (requestedMode == AudioConfigStore.OUTPUT_AAUDIO) {
            clearPreviousBitPerfect();
            if (Build.VERSION.SDK_INT >= 27) {
                st.bitPerfectActive = false;
                st.aaudioActive = true;
                st.shortBadge = "AAudio";
                st.outputTitle = "AAudio 高精度通路";
                st.negotiatedSampleRate = lastTrackSampleRate;
                st.negotiatedEncoding = formatBitsLabel(lastTrackBits);
            } else {
                st.bitPerfectActive = false;
                st.aaudioActive = false;
                st.shortBadge = "AudioTrack";
                st.outputTitle = "AudioTrack 标准兼容";
                st.fallbackReason = "系统版本低于 Android 8.1，已使用标准 AudioTrack";
            }
        } else {
            clearPreviousBitPerfect();
            st.bitPerfectActive = false;
            st.aaudioActive = false;
            st.shortBadge = "AudioTrack";
            st.outputTitle = "标准兼容 (AudioTrack)";
            st.negotiatedSampleRate = lastTrackSampleRate;
            st.negotiatedEncoding = formatBitsLabel(lastTrackBits);
        }

        this.currentState = st;
        return st;
    }

    private void applyAaudioOrStandardFallback(RouteState st, String reason) {
        st.bitPerfectActive = false;
        st.fallbackReason = reason;
        if (Build.VERSION.SDK_INT >= 27) {
            st.aaudioActive = true;
            st.shortBadge = "AAudio";
            st.outputTitle = "AAudio 高精度（USB 直通降级兜底）";
        } else {
            st.aaudioActive = false;
            st.shortBadge = "AudioTrack";
            st.outputTitle = "AudioTrack 标准（降级兜底）";
        }
        st.negotiatedSampleRate = lastTrackSampleRate;
        st.negotiatedEncoding = formatBitsLabel(lastTrackBits);
    }

    private boolean tryEnableAndroid14BitPerfect(AudioDeviceInfo usbDev, RouteState st) {
        if (audioManager == null || Build.VERSION.SDK_INT < 34) return false;
        try {
            List<AudioMixerAttributes> supported = audioManager.getSupportedMixerAttributes(usbDev);
            if (supported == null || supported.isEmpty()) {
                st.fallbackReason = "所连 USB 设备 (" + st.deviceName + ") 未上报支持的混音属性，已降级至 AAudio";
                return false;
            }
            AudioMixerAttributes best = null;
            int bestScore = Integer.MIN_VALUE;
            for (AudioMixerAttributes attr : supported) {
                if (attr == null) continue;
                if (attr.getMixerBehavior() != AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) continue;
                AudioFormat fmt = attr.getFormat();
                if (fmt == null) continue;
                int score = scoreFormatMatch(fmt, lastTrackSampleRate, lastTrackBits, lastTrackChannels);
                if (score > bestScore) {
                    bestScore = score;
                    best = attr;
                }
            }
            if (best == null) {
                st.fallbackReason = "所连 USB 设备 (" + st.deviceName + ") 不支持 Android 14 MIXER_BEHAVIOR_BIT_PERFECT，已降级至 AAudio";
                return false;
            }

            boolean ok = audioManager.setPreferredMixerAttributes(mediaAttrs, usbDev, best);
            if (!ok) {
                st.fallbackReason = "系统拒绝为 " + st.deviceName + " 启用 Bit-Perfect 混音直通，已降级至 AAudio";
                return false;
            }

            lastBitPerfectDevice = usbDev;
            AudioFormat chosenFmt = best.getFormat();
            st.bitPerfectActive = true;
            st.aaudioActive = false;
            st.shortBadge = "USB Bit-Perfect";
            st.outputTitle = "USB 独占源码直通 (Bit-Perfect)";
            st.negotiatedSampleRate = chosenFmt != null && chosenFmt.getSampleRate() > 0
                    ? chosenFmt.getSampleRate() : lastTrackSampleRate;
            st.negotiatedEncoding = chosenFmt != null
                    ? encodingToLabel(chosenFmt.getEncoding()) : formatBitsLabel(lastTrackBits);
            st.fallbackReason = "";
            return true;
        } catch (Throwable t) {
            st.fallbackReason = "协商 USB Bit-Perfect 失败 (" + t.getClass().getSimpleName() + ")，已平滑降级至 AAudio";
            return false;
        }
    }

    private void clearPreviousBitPerfect() {
        if (Build.VERSION.SDK_INT >= 34 && audioManager != null && lastBitPerfectDevice != null) {
            try {
                audioManager.clearPreferredMixerAttributes(mediaAttrs, lastBitPerfectDevice);
            } catch (Throwable ignored) {
            }
        }
        lastBitPerfectDevice = null;
    }

    private int scoreFormatMatch(AudioFormat fmt, int targetSr, int targetBits, int targetCh) {
        int score = 0;
        int sr = fmt.getSampleRate();
        if (sr == targetSr) score += 1000;
        else if (sr > targetSr && targetSr > 0 && sr % targetSr == 0) score += 650;
        else if (sr > 0) score += Math.max(0, 400 - Math.abs(sr - targetSr) / 500);

        int encBits = encodingToBits(fmt.getEncoding());
        if (encBits == targetBits) score += 450;
        else if (encBits > targetBits) score += 260;
        else if (encBits >= 16) score += 100;

        int ch = fmt.getChannelCount();
        if (ch == targetCh) score += 120;
        return score;
    }

    private AudioDeviceInfo findUsbOutputDevice() {
        if (audioManager == null) return null;
        try {
            AudioDeviceInfo[] devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            if (devices == null) return null;
            AudioDeviceInfo headsetFallback = null;
            for (AudioDeviceInfo dev : devices) {
                int type = dev.getType();
                if (type == AudioDeviceInfo.TYPE_USB_DEVICE) {
                    return dev;
                }
                if (type == AudioDeviceInfo.TYPE_USB_HEADSET) {
                    headsetFallback = dev;
                }
            }
            return headsetFallback;
        } catch (Exception e) {
            return null;
        }
    }

    private String describeActiveDevice(AudioDeviceInfo usbDev) {
        if (usbDev != null) {
            CharSequence prod = usbDev.getProductName();
            String name = prod != null ? prod.toString().trim() : "";
            return name.isEmpty() ? "USB DAC 音频设备" : name + " (USB)";
        }
        if (audioManager == null) return "本机音频输出";
        try {
            AudioDeviceInfo[] devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            if (devices != null) {
                // Prioritize external routes: Bluetooth A2DP / BLE / Wired Headphones / Car Aux
                for (AudioDeviceInfo dev : devices) {
                    int type = dev.getType();
                    if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                        String n = dev.getProductName() != null ? dev.getProductName().toString().trim() : "";
                        return n.isEmpty() ? "蓝牙音频设备" : n + " (蓝牙)";
                    }
                }
                for (AudioDeviceInfo dev : devices) {
                    int type = dev.getType();
                    if (type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) {
                        return "3.5mm 有线耳机 / AUX";
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "手机内置扬声器";
    }

    private static int encodingToBits(int enc) {
        if (enc == AudioFormat.ENCODING_PCM_16BIT) return 16;
        if (Build.VERSION.SDK_INT >= 31 && enc == AudioFormat.ENCODING_PCM_24BIT_PACKED) return 24;
        if (Build.VERSION.SDK_INT >= 31 && enc == AudioFormat.ENCODING_PCM_32BIT) return 32;
        if (enc == AudioFormat.ENCODING_PCM_FLOAT) return 32;
        return 16;
    }

    private static String encodingToLabel(int enc) {
        if (enc == AudioFormat.ENCODING_PCM_16BIT) return "PCM 16-bit";
        if (Build.VERSION.SDK_INT >= 31 && enc == AudioFormat.ENCODING_PCM_24BIT_PACKED) return "PCM 24-bit Packed";
        if (Build.VERSION.SDK_INT >= 31 && enc == AudioFormat.ENCODING_PCM_32BIT) return "PCM 32-bit";
        if (enc == AudioFormat.ENCODING_PCM_FLOAT) return "PCM 32-bit Float";
        return "PCM";
    }

    private static String formatBitsLabel(int bits) {
        if (bits == 24) return "24-bit PCM";
        if (bits == 32) return "32-bit Float/PCM";
        if (bits == 16) return "16-bit PCM";
        return "PCM";
    }

    public static String formatSampleRateKhz(int sr) {
        if (sr <= 0) return "";
        if (sr % 1000 == 0) {
            return (sr / 1000) + "kHz";
        }
        return String.format(Locale.US, "%.1fkHz", sr / 1000.0);
    }
}
