package com.cloudtune.musichub;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaStyleNotificationHelper;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * CloudTune v2.0 Phase 2 Core Playback Service powered by Jetpack Media3 (ExoPlayer + MediaSession).
 *
 * Features:
 * - Native Hi-Res FLAC / WAV / ALAC / APE / OGG / Opus / MP3 decoding via Media3 ExoPlayer
 * - Standard Foreground Service + Media3 MediaSession for rock-solid background playback, lockscreen,
 *   Bluetooth AVRCP controls, and audio focus ducking/becoming-noisy handling
 * - Native Gapless Playback via Media3 playlist timeline
 * - Adjustable Crossfade (0~5s, default OFF, auto-disabled in USB Bit-Perfect)
 * - ReplayGain automatic loudness leveling (Track/Album + peak protection, auto-bypassed in Bit-Perfect)
 * - Custom 10-band 64-bit floating-point Biquad DSP processor (AudiophileDspProcessor)
 * - Android 14+ official USB Bit-Perfect Direct + AAudio fallback (AudioOutputController)
 * - Real-time Audio Signal Chain introspection (AudioChainSnapshot)
 */
@UnstableApi
public class MusicService extends MediaLibraryService {
    public static final String ACTION_PLAY_PAUSE = "com.cloudtune.ACTION_PLAY_PAUSE";
    public static final String ACTION_NEXT = "com.cloudtune.ACTION_NEXT";
    public static final String ACTION_PREV = "com.cloudtune.ACTION_PREV";
    public static final String ACTION_STOP = "com.cloudtune.ACTION_STOP";

    public static final int MODE_LOOP = 0;
    public static final int MODE_SHUFFLE = 1;
    public static final int MODE_SINGLE = 2;

    private static final String CHANNEL_ID = "cloudtune_playback";
    private static final String CHANNEL_SYNC = "cloudtune_sync";
    private static final int NOTIF_ID = 1001;
    private static final int SYNC_NOTIF_ID = 1002;

    public interface Listener {
        void onStateChanged();
    }

    public interface TransferListener {
        void onTransferUpdated(boolean isUpload, boolean running, int percent, String status, String details, boolean hasChanges);
    }

    public interface DriveUploadListener {
        void onDriveUploadUpdated(boolean running, int percent, int doneCount, int totalCount,
                                  String currentFile, String speedText, String statusText,
                                  String details, int failedCount);
    }

    /**
     * Truthful snapshot of the currently active audio signal chain, rendered in both the compact
     * player badge (e.g. "FLAC · 24bit/96kHz · 2840kbps · USB Bit-Perfect") and the detail sheet.
     */
    public static class AudioChainSnapshot {
        public String codec = "";
        public int sampleRate = 0;
        public int bitsPerSample = 0;
        public int channels = 0;
        public int bitrateKbps = 0;
        public boolean isLossless = false;

        public boolean replayGainEnabled = false;
        public boolean replayGainApplied = false;
        public double replayGainDb = 0.0;
        public String replayGainModeLabel = "曲目增益";
        public boolean hasReplayGainTag = false;

        public boolean dspEnabled = false;
        public boolean dspHardBypassed = false;
        public String presetName = "纯净原声";
        public float preampDb = 0f;
        public float balance = 0f;
        public boolean limiterEnabled = true;

        public boolean gaplessEnabled = true;
        public float crossfadeSec = 0f;

        public boolean bitPerfectActive = false;
        public boolean aaudioActive = false;
        public String outputShortBadge = "AAudio";
        public String outputTitle = "AAudio 高精度通路";
        public String outputDeviceName = "本机音频输出";
        public int negotiatedSampleRate = 0;
        public String negotiatedEncoding = "";
        public String fallbackReason = "";

        public String buildCompactBadge() {
            StringBuilder sb = new StringBuilder();
            if (!codec.isEmpty()) sb.append(codec);
            String srStr = AudioOutputController.formatSampleRateKhz(sampleRate);
            if (bitsPerSample > 0 && !srStr.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(bitsPerSample).append("bit/").append(srStr);
            } else if (!srStr.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(srStr);
            }
            if (bitrateKbps > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(bitrateKbps).append("kbps");
            }
            if (!outputShortBadge.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(outputShortBadge);
            }
            return sb.length() > 0 ? sb.toString() : outputShortBadge;
        }
    }

    private static volatile MusicService instance;
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<TransferListener> transferListeners = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<DriveUploadListener> driveListeners = new CopyOnWriteArrayList<>();

    public static MusicService getInstance() { return instance; }
    public static void addListener(Listener l) { listeners.addIfAbsent(l); }
    public static void removeListener(Listener l) { listeners.remove(l); }
    public static void addTransferListener(TransferListener l) { transferListeners.addIfAbsent(l); }
    public static void removeTransferListener(TransferListener l) { transferListeners.remove(l); }
    public static void addDriveUploadListener(DriveUploadListener l) { driveListeners.addIfAbsent(l); }
    public static void removeDriveUploadListener(DriveUploadListener l) { driveListeners.remove(l); }

    private volatile boolean syncRunning = false;
    private volatile int syncPercent = 0;
    private volatile String syncStatus = "";

    private volatile boolean uploadRunning = false;
    private volatile int uploadPercent = 0;
    private volatile String uploadStatus = "";
    private volatile String uploadDetails = "";
    private volatile boolean uploadHasChanges = false;

    private volatile boolean driveRunning = false;
    private volatile int drivePercent = 0;
    private volatile int driveDoneCount = 0;
    private volatile int driveTotalCount = 0;
    private volatile String driveCurrentFile = "";
    private volatile String driveSpeedText = "";
    private volatile String driveStatus = "";
    private volatile String driveDetails = "";
    private volatile boolean driveLastOverwrite = false;
    private final List<GoogleDriveClient.DriveUploadItem> driveFailedItems = new ArrayList<>();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService probeExec = Executors.newSingleThreadExecutor();

    private AudioConfigStore audioConfig;
    private AudiophileDspProcessor dspProcessor;
    private AudioOutputController outputController;
    private ExoPlayer exoPlayer;
    private MediaLibrarySession media3Session;
    private boolean sinkBuiltForBitPerfect = false;
    private boolean sinkBuiltForAaudio = false;

    // Independent original order vs active playback queue (Fisher-Yates shuffled when MODE_SHUFFLE)
    private final List<Models.Track> originalQueue = new ArrayList<>();
    private final List<Models.Track> queue = new ArrayList<>();
    private final Random shuffleRng = new SecureRandom();
    private boolean reshufflingRound = false;
    private int currentIndex = -1;
    private Models.Track currentTrack = null;
    private Bitmap currentCoverBitmap = null;
    private List<Models.LyricLine> currentLyrics = new ArrayList<>();
    private int playMode = MODE_LOOP;

    // Live track audio format & tag info (truthfully merged from container header + Media3 decoder)
    private EmbeddedTagReader.TagInfo currentTechTags = null;
    private Format currentDecodedFormat = null;
    private int techProbeSeq = 0;

    // Crossfade smooth volume envelope state
    private long fadeInStartMs = 0L;
    private long fadeInDurationMs = 0L;
    private boolean crossfadeTickerRunning = false;

    private LocalStore lazyStore;

    private final Runnable crossfadeTicker = new Runnable() {
        @Override
        public void run() {
            updateCrossfadeVolume();
            if (crossfadeTickerRunning) {
                mainHandler.postDelayed(this, 50);
            }
        }
    };

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
            if (exoPlayer == null) return;
            int idx = exoPlayer.getCurrentMediaItemIndex();
            onTrackIndexChangedFromPlayer(idx, reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO);
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            updateNotification();
            notifyListeners();
            syncCrossfadeTickerState();
        }

        @Override
        public void onPlaybackStateChanged(int playbackState) {
            if (playbackState == Player.STATE_READY && exoPlayer != null) {
                Format af = exoPlayer.getAudioFormat();
                if (af != null) {
                    currentDecodedFormat = af;
                    renegotiateRouteForCurrentTrack(false);
                }
            } else if (playbackState == Player.STATE_ENDED
                    && playMode == MODE_SHUFFLE
                    && !originalQueue.isEmpty()
                    && !reshufflingRound) {
                startNextShuffleRound();
                return;
            }
            updateNotification();
            notifyListeners();
        }

        @Override
        public void onTracksChanged(@NonNull Tracks tracks) {
            if (exoPlayer != null) {
                Format af = exoPlayer.getAudioFormat();
                if (af != null) {
                    currentDecodedFormat = af;
                    renegotiateRouteForCurrentTrack(false);
                    notifyListeners();
                }
            }
        }

        @Override
        public void onPlayerError(@NonNull PlaybackException error) {
            String msg = error.getMessage() != null ? error.getMessage() : "解码异常";
            showToastSafe("解码失败 (" + error.getErrorCodeName() + ")：" + msg);
            notifyListeners();
        }
    };

    private final AnalyticsListener analyticsListener = new AnalyticsListener() {
        @Override
        public void onAudioInputFormatChanged(@NonNull EventTime eventTime, @NonNull Format format,
                                              @Nullable androidx.media3.exoplayer.DecoderReuseEvaluation decoderReuseEvaluation) {
            currentDecodedFormat = format;
            renegotiateRouteForCurrentTrack(false);
            notifyListeners();
        }
    };

    private final MediaLibrarySession.Callback librarySessionCallback = new MediaLibrarySession.Callback() {
        @NonNull
        @Override
        public ListenableFuture<LibraryResult<MediaItem>> onGetLibraryRoot(
                @NonNull MediaLibrarySession session,
                @NonNull MediaSession.ControllerInfo browser,
                @Nullable LibraryParams params) {
            return Futures.immediateFuture(LibraryResult.ofItem(AutoLibraryTree.buildRootItem(), params));
        }

        @NonNull
        @Override
        public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetChildren(
                @NonNull MediaLibrarySession session,
                @NonNull MediaSession.ControllerInfo browser,
                @NonNull String parentId,
                int page,
                int pageSize,
                @Nullable LibraryParams params) {
            try {
                if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
                List<MediaItem> children = AutoLibraryTree.getChildren(lazyStore, parentId, page, pageSize);
                return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(children), params));
            } catch (Throwable t) {
                return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_UNKNOWN));
            }
        }

        @NonNull
        @Override
        public ListenableFuture<LibraryResult<MediaItem>> onGetItem(
                @NonNull MediaLibrarySession session,
                @NonNull MediaSession.ControllerInfo browser,
                @NonNull String mediaId) {
            if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
            MediaItem item = AutoLibraryTree.getItem(lazyStore, mediaId);
            if (item == null) {
                return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE));
            }
            return Futures.immediateFuture(LibraryResult.ofItem(item, null));
        }

        @NonNull
        @Override
        public ListenableFuture<LibraryResult<Void>> onSearch(
                @NonNull MediaLibrarySession session,
                @NonNull MediaSession.ControllerInfo browser,
                @NonNull String query,
                @Nullable LibraryParams params) {
            if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
            List<MediaItem> found = AutoLibraryTree.search(lazyStore, query, 0, 50);
            session.notifySearchResultChanged(browser, query, found.size(), params);
            return Futures.immediateFuture(LibraryResult.ofVoid(params));
        }

        @NonNull
        @Override
        public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetSearchResult(
                @NonNull MediaLibrarySession session,
                @NonNull MediaSession.ControllerInfo browser,
                @NonNull String query,
                int page,
                int pageSize,
                @Nullable LibraryParams params) {
            if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
            List<MediaItem> found = AutoLibraryTree.search(lazyStore, query, page, pageSize);
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(found), params));
        }

        @NonNull
        @Override
        public ListenableFuture<List<MediaItem>> onAddMediaItems(
                @NonNull MediaSession mediaSession,
                @NonNull MediaSession.ControllerInfo controller,
                @NonNull List<MediaItem> mediaItems) {
            if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
            List<MediaItem> resolved = new ArrayList<>();
            for (MediaItem mi : mediaItems) {
                if (mi.localConfiguration != null && mi.localConfiguration.uri != null) {
                    resolved.add(mi);
                } else {
                    MediaItem found = AutoLibraryTree.getItem(lazyStore, mi.mediaId);
                    if (found != null) resolved.add(found);
                }
            }
            return Futures.immediateFuture(resolved);
        }

        @NonNull
        @Override
        public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onSetMediaItems(
                @NonNull MediaSession mediaSession,
                @NonNull MediaSession.ControllerInfo controller,
                @NonNull List<MediaItem> mediaItems,
                int startIndex,
                long startPositionMs) {
            if (mediaItems.isEmpty()) {
                return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                        Collections.<MediaItem>emptyList(), C.INDEX_UNSET, C.TIME_UNSET));
            }
            if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
            int safeStart = (startIndex >= 0 && startIndex < mediaItems.size()) ? startIndex : 0;
            String clickedId = mediaItems.get(safeStart).mediaId;
            AutoLibraryTree.PlaybackSelection sel = AutoLibraryTree.resolveSelection(lazyStore, clickedId);
            if (sel != null && !sel.tracks.isEmpty()) {
                int targetIdx = applySelectionToInternalQueue(sel.tracks, sel.startIndex);
                List<MediaItem> built = buildMediaItems(queue);
                applyPlayModeToPlayer();
                onTrackIndexChangedFromPlayer(targetIdx, false);
                return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                        built, targetIdx, Math.max(0L, startPositionMs)));
            }
            List<MediaItem> fallback = new ArrayList<>();
            for (MediaItem mi : mediaItems) {
                if (mi.localConfiguration != null && mi.localConfiguration.uri != null) {
                    fallback.add(mi);
                }
            }
            return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                    fallback, 0, Math.max(0L, startPositionMs)));
        }

        @NonNull
        @Override
        public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(
                @NonNull MediaSession mediaSession,
                @NonNull MediaSession.ControllerInfo controller) {
            if (!queue.isEmpty()) {
                int idx = Math.max(0, Math.min(currentIndex, queue.size() - 1));
                return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                        buildMediaItems(queue), idx, Math.max(0L, getCurrentPositionMs())));
            }
            if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
            LocalStore.LibraryData lib = lazyStore.loadLibrary();
            if (!lib.tracks.isEmpty()) {
                int targetIdx = applySelectionToInternalQueue(lib.tracks, 0);
                applyPlayModeToPlayer();
                onTrackIndexChangedFromPlayer(targetIdx, false);
                return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                        buildMediaItems(queue), targetIdx, 0L));
            }
            return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                    Collections.<MediaItem>emptyList(), C.INDEX_UNSET, C.TIME_UNSET));
        }
    };

    @Nullable
    @Override
    public MediaLibrarySession onGetSession(@NonNull MediaSession.ControllerInfo controllerInfo) {
        return media3Session;
    }

    @Override
    public void onUpdateNotification(@NonNull MediaSession session, boolean startInForegroundRequired) {
        updateNotification();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        lazyStore = new LocalStore(getApplicationContext());
        playMode = lazyStore.getPlayMode();
        audioConfig = new AudioConfigStore(getApplicationContext());
        dspProcessor = new AudiophileDspProcessor();
        outputController = new AudioOutputController(getApplicationContext(), new AudioOutputController.RouteChangeListener() {
            @Override
            public void onAudioRouteChanged(AudioOutputController.RouteState newState) {
                onRouteNegotiated(newState, true);
            }
        });

        createNotificationChannel();
        syncDspProcessorFromConfig();

        AudioOutputController.RouteState initialRoute = outputController.negotiate(
                audioConfig.getOutputMode(), 44100, 16, 2
        );
        dspProcessor.setHardBypass(initialRoute.bitPerfectActive);
        buildExoPlayer(initialRoute);
    }

    private void buildExoPlayer(final AudioOutputController.RouteState route) {
        releaseExoPlayerOnly();

        final boolean forBitPerfect = route != null && route.bitPerfectActive;
        final boolean forAaudio = route != null && route.aaudioActive;
        sinkBuiltForBitPerfect = forBitPerfect;
        sinkBuiltForAaudio = forAaudio;

        // Enforce Hard Rule: USB Bit-Perfect => bypass ALL software DSP!
        dspProcessor.setHardBypass(forBitPerfect);

        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(getApplicationContext()) {
            @Nullable
            @Override
            protected AudioSink buildAudioSink(@NonNull Context context, boolean enableFloatOutput,
                                               boolean enableAudioTrackPlaybackParams) {
                return new DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(!forBitPerfect)
                        .setEnableAudioTrackPlaybackParams(false)
                        .setAudioProcessors(new AudioProcessor[]{dspProcessor})
                        .build();
            }
        };
        renderersFactory.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);

        AudioAttributes media3Attrs = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();

        exoPlayer = new ExoPlayer.Builder(getApplicationContext(), renderersFactory)
                .setLooper(Looper.getMainLooper())
                .setAudioAttributes(media3Attrs, true) // native Audio Focus & GPS ducking
                .setHandleAudioBecomingNoisy(true)      // native headphone/BT unplug pause
                .setWakeMode(C.WAKE_MODE_LOCAL)         // keep CPU awake during background playback
                .build();

        exoPlayer.addListener(playerListener);
        exoPlayer.addAnalyticsListener(analyticsListener);
        applyPlayModeToPlayer();

        if (forBitPerfect && route.usbDevice != null && Build.VERSION.SDK_INT >= 28) {
            try {
                exoPlayer.setPreferredAudioDevice(route.usbDevice);
            } catch (Throwable ignored) {
            }
            exoPlayer.setVolume(1.0f);
        }

        if (media3Session != null) {
            try { removeSession(media3Session); } catch (Exception ignored) {}
            try { media3Session.release(); } catch (Exception ignored) {}
            media3Session = null;
        }
        try {
            Intent openIntent = new Intent(this, MainActivity.class);
            PendingIntent sessionPi = PendingIntent.getActivity(
                    this, 0, openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
            media3Session = new MediaLibrarySession.Builder(this, exoPlayer, librarySessionCallback)
                    .setId("CloudTuneMedia3_" + System.currentTimeMillis())
                    .setSessionActivity(sessionPi)
                    .build();
            addSession(media3Session);
        } catch (Throwable ignored) {
        }
    }

    private void releaseExoPlayerOnly() {
        if (media3Session != null) {
            try { removeSession(media3Session); } catch (Exception ignored) {}
            try { media3Session.release(); } catch (Exception ignored) {}
            media3Session = null;
        }
        if (exoPlayer != null) {
            try {
                exoPlayer.removeListener(playerListener);
                exoPlayer.removeAnalyticsListener(analyticsListener);
                exoPlayer.release();
            } catch (Exception ignored) {}
            exoPlayer = null;
        }
    }

    private void runOnMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            mainHandler.post(r);
        }
    }

    private void createNotificationChannel() {
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                "云韵音乐后台播放",
                NotificationManager.IMPORTANCE_LOW
        );
        ch.setDescription("显示播放控制与车载蓝牙状态");
        ch.setShowBadge(false);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.createNotificationChannel(ch);
            NotificationChannel syncCh = new NotificationChannel(
                    CHANNEL_SYNC,
                    "云韵音乐后台同步与上传",
                    NotificationManager.IMPORTANCE_LOW
            );
            syncCh.setDescription("显示 Wi-Fi 后台同步与无损上传实时进度");
            syncCh.setShowBadge(false);
            nm.createNotificationChannel(syncCh);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String act = intent.getAction();
            if (ACTION_PLAY_PAUSE.equals(act)) togglePlay();
            else if (ACTION_NEXT.equals(act)) next();
            else if (ACTION_PREV.equals(act)) prev();
            else if (ACTION_STOP.equals(act)) {
                pause();
                stopForeground(true);
            }
        }
        super.onStartCommand(intent, flags, startId);
        return START_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(@Nullable Intent intent) {
        return super.onBind(intent);
    }

    // ==================== Audio Config, DSP, Output Routing ====================

    public AudioConfigStore getAudioConfig() { return audioConfig; }
    public AudiophileDspProcessor getDspProcessor() { return dspProcessor; }

    public AudioOutputController.RouteState getRouteState() {
        return outputController != null ? outputController.getCurrentState() : new AudioOutputController.RouteState();
    }

    public void applyDspConfigNow() {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                syncDspProcessorFromConfig();
                applyReplayGainForCurrentTrack();
                AudioOutputController.RouteState st = getRouteState();
                if (st.bitPerfectActive && exoPlayer != null) {
                    exoPlayer.setVolume(1.0f);
                }
                syncCrossfadeTickerState();
                notifyListeners();
            }
        });
    }

    public void applyOutputModeNow(final int mode) {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                audioConfig.setOutputMode(mode);
                int sr = getCurrentSampleRate();
                int bits = getCurrentBitsPerSample();
                int ch = getCurrentChannels();
                AudioOutputController.RouteState st = outputController.negotiate(mode, sr, bits, ch);
                onRouteNegotiated(st, true);
            }
        });
    }

    private void syncDspProcessorFromConfig() {
        if (audioConfig == null || dspProcessor == null) return;
        dspProcessor.updateDspConfig(
                audioConfig.isDspEnabled(),
                audioConfig.getBandGainsDb(),
                audioConfig.getPreampDb(),
                audioConfig.getBalance(),
                audioConfig.isLimiterEnabled()
        );
    }

    private void onRouteNegotiated(AudioOutputController.RouteState newState, boolean allowRebuildSink) {
        if (newState == null) return;
        // HARD RULE: USB Bit-Perfect => automatically bypass ALL software DSP (EQ, Preamp, Limiter, Balance, ReplayGain, Crossfade)
        dspProcessor.setHardBypass(newState.bitPerfectActive);
        if (newState.bitPerfectActive && exoPlayer != null) {
            exoPlayer.setVolume(1.0f);
        }

        boolean needSinkRebuild = allowRebuildSink
                && (newState.bitPerfectActive != sinkBuiltForBitPerfect || newState.aaudioActive != sinkBuiltForAaudio);
        if (needSinkRebuild) {
            rebuildPlayerPreservingPosition(newState);
        } else if (exoPlayer != null && Build.VERSION.SDK_INT >= 28) {
            try {
                exoPlayer.setPreferredAudioDevice(newState.bitPerfectActive ? newState.usbDevice : null);
            } catch (Throwable ignored) {
            }
        }
        syncCrossfadeTickerState();
        notifyListeners();
    }

    private void rebuildPlayerPreservingPosition(AudioOutputController.RouteState route) {
        boolean wasPlaying = isPlaying();
        long posMs = Math.max(0L, getCurrentPositionMs());
        int savedIdx = currentIndex;
        List<Models.Track> savedQueue = new ArrayList<>(queue);

        buildExoPlayer(route);
        if (!savedQueue.isEmpty() && savedIdx >= 0 && savedIdx < savedQueue.size()) {
            List<MediaItem> items = buildMediaItems(savedQueue);
            exoPlayer.setMediaItems(items, savedIdx, posMs);
            exoPlayer.prepare();
            if (wasPlaying) exoPlayer.play();
        }
        updateNotification();
    }

    private void renegotiateRouteForCurrentTrack(boolean allowRebuild) {
        if (outputController == null || audioConfig == null) return;
        int mode = audioConfig.getOutputMode();
        int sr = getCurrentSampleRate();
        int bits = getCurrentBitsPerSample();
        int ch = getCurrentChannels();
        AudioOutputController.RouteState st = outputController.negotiate(mode, sr, bits, ch);
        onRouteNegotiated(st, allowRebuild);
    }

    private int getCurrentSampleRate() {
        if (currentDecodedFormat != null && currentDecodedFormat.sampleRate > 0) {
            return currentDecodedFormat.sampleRate;
        }
        if (currentTechTags != null && currentTechTags.sampleRate > 0) {
            return currentTechTags.sampleRate;
        }
        return 44100;
    }

    private int getCurrentBitsPerSample() {
        if (currentTechTags != null && currentTechTags.bitsPerSample > 0) {
            return currentTechTags.bitsPerSample;
        }
        if (currentDecodedFormat != null) {
            int enc = currentDecodedFormat.pcmEncoding;
            if (enc == C.ENCODING_PCM_24BIT || enc == C.ENCODING_PCM_24BIT_BIG_ENDIAN) return 24;
            if (enc == C.ENCODING_PCM_32BIT || enc == C.ENCODING_PCM_32BIT_BIG_ENDIAN || enc == C.ENCODING_PCM_FLOAT) return 32;
            if (enc == C.ENCODING_PCM_16BIT) return 16;
        }
        return 0;
    }

    private int getCurrentChannels() {
        if (currentDecodedFormat != null && currentDecodedFormat.channelCount > 0) {
            return currentDecodedFormat.channelCount;
        }
        if (currentTechTags != null && currentTechTags.channels > 0) {
            return currentTechTags.channels;
        }
        return 2;
    }

    public AudioChainSnapshot getAudioChainSnapshot() {
        AudioChainSnapshot snap = new AudioChainSnapshot();
        Models.Track t = currentTrack;
        EmbeddedTagReader.TagInfo tags = currentTechTags;
        Format df = currentDecodedFormat;

        // 1) Source codec
        String codec = (tags != null && !tags.codec.isEmpty()) ? tags.codec : "";
        if (codec.isEmpty() && df != null && df.sampleMimeType != null) {
            codec = mimeToCodecName(df.sampleMimeType);
        }
        if (codec.isEmpty() && t != null && t.fileName != null) {
            int dot = t.fileName.lastIndexOf('.');
            if (dot >= 0 && dot + 1 < t.fileName.length()) {
                codec = t.fileName.substring(dot + 1).toUpperCase(Locale.ROOT);
            }
        }
        snap.codec = codec;
        snap.isLossless = "FLAC".equals(codec) || "WAV".equals(codec) || "ALAC".equals(codec) || "APE".equals(codec);

        // 2) Sample rate, bit depth, channels, bitrate (100% real data, never fabricated)
        snap.sampleRate = (df != null && df.sampleRate > 0) ? df.sampleRate
                : (tags != null ? tags.sampleRate : 0);
        snap.channels = (df != null && df.channelCount > 0) ? df.channelCount
                : (tags != null ? tags.channels : 0);

        int bps = (tags != null && tags.bitsPerSample > 0) ? tags.bitsPerSample : 0;
        if (bps == 0 && snap.isLossless && df != null) {
            if (df.pcmEncoding == C.ENCODING_PCM_24BIT || df.pcmEncoding == C.ENCODING_PCM_24BIT_BIG_ENDIAN) bps = 24;
            else if (df.pcmEncoding == C.ENCODING_PCM_32BIT || df.pcmEncoding == C.ENCODING_PCM_32BIT_BIG_ENDIAN) bps = 32;
            else if (df.pcmEncoding == C.ENCODING_PCM_16BIT) bps = 16;
        }
        snap.bitsPerSample = bps;

        int kbps = (tags != null && tags.bitrateKbps > 0) ? tags.bitrateKbps : 0;
        if (kbps <= 0 && df != null && df.bitrate > 0) {
            kbps = Math.round(df.bitrate / 1000f);
        }
        if (kbps <= 0 && t != null && t.fileSize > 0) {
            double durSec = getDurationMs() / 1000.0;
            if (durSec > 1.0) {
                kbps = (int) Math.round((t.fileSize * 8.0) / (durSec * 1000.0));
            }
        }
        snap.bitrateKbps = kbps;

        // 3) ReplayGain
        snap.replayGainEnabled = audioConfig != null && audioConfig.isReplayGainEnabled();
        snap.replayGainModeLabel = (audioConfig != null && audioConfig.getReplayGainMode() == AudioConfigStore.RG_MODE_ALBUM)
                ? "专辑增益" : "曲目增益";
        snap.hasReplayGainTag = tags != null && (tags.rgTrackGainDb != null || tags.rgAlbumGainDb != null);
        snap.replayGainApplied = dspProcessor != null && dspProcessor.isReplayGainEffectivelyActive();
        snap.replayGainDb = dspProcessor != null ? dspProcessor.getAppliedReplayGainDb() : 0.0;

        // 4) 10-band DSP
        snap.dspEnabled = audioConfig != null && audioConfig.isDspEnabled();
        snap.dspHardBypassed = dspProcessor != null && dspProcessor.isHardBypass();
        snap.presetName = audioConfig != null ? AudioConfigStore.getPresetDisplayName(audioConfig.getPresetId()) : "纯净原声";
        snap.preampDb = audioConfig != null ? audioConfig.getPreampDb() : 0f;
        snap.balance = audioConfig != null ? audioConfig.getBalance() : 0f;
        snap.limiterEnabled = audioConfig == null || audioConfig.isLimiterEnabled();

        // 5) Gapless & Crossfade
        snap.gaplessEnabled = true;
        snap.crossfadeSec = (audioConfig != null && !snap.dspHardBypassed) ? audioConfig.getCrossfadeSec() : 0f;

        // 6) Output route
        AudioOutputController.RouteState rs = getRouteState();
        snap.bitPerfectActive = rs.bitPerfectActive;
        snap.aaudioActive = rs.aaudioActive;
        snap.outputShortBadge = rs.shortBadge;
        snap.outputTitle = rs.outputTitle;
        snap.outputDeviceName = rs.deviceName;
        snap.negotiatedSampleRate = rs.negotiatedSampleRate;
        snap.negotiatedEncoding = rs.negotiatedEncoding;
        snap.fallbackReason = rs.fallbackReason;
        return snap;
    }

    private static String mimeToCodecName(String mime) {
        if (mime == null) return "";
        String m = mime.toLowerCase(Locale.ROOT);
        if (m.contains("flac")) return "FLAC";
        if (m.contains("alac")) return "ALAC";
        if (m.contains("opus")) return "OPUS";
        if (m.contains("vorbis")) return "OGG";
        if (m.contains("mpeg")) return "MP3";
        if (m.contains("mp4a") || m.contains("aac")) return "AAC";
        if (m.contains("raw") || m.contains("wav")) return "WAV";
        return "";
    }

    // ==================== Queue & True Fisher-Yates Shuffle Control ====================

    /**
     * Build a true Fisher-Yates shuffled order from {@code source}.
     * - If {@code pinFirst} is non-null, it is pinned at index 0 and the remaining tracks are Fisher-Yates shuffled.
     * - Otherwise all tracks are Fisher-Yates shuffled, avoiding {@code avoidFirstTrackId} at index 0 when size > 1.
     */
    private List<Models.Track> buildFisherYatesQueue(List<Models.Track> source,
                                                     @Nullable Models.Track pinFirst,
                                                     int avoidFirstTrackId) {
        List<Models.Track> pool = new ArrayList<>();
        boolean pinnedFound = false;
        for (Models.Track t : source) {
            if (pinFirst != null && !pinnedFound && t.id == pinFirst.id) {
                pinnedFound = true;
                continue;
            }
            pool.add(t);
        }
        // Standard unbiased Fisher-Yates shuffle
        for (int i = pool.size() - 1; i > 0; i--) {
            int j = shuffleRng.nextInt(i + 1);
            Models.Track tmp = pool.get(i);
            pool.set(i, pool.get(j));
            pool.set(j, tmp);
        }
        if (pinFirst != null) {
            List<Models.Track> out = new ArrayList<>(pool.size() + 1);
            out.add(pinFirst);
            out.addAll(pool);
            return out;
        }
        if (pool.size() > 1 && avoidFirstTrackId > 0 && pool.get(0).id == avoidFirstTrackId) {
            int swapIdx = 1 + shuffleRng.nextInt(pool.size() - 1);
            Models.Track tmp = pool.get(0);
            pool.set(0, pool.get(swapIdx));
            pool.set(swapIdx, tmp);
        }
        return pool;
    }

    /** Populate originalQueue & active queue (applying Fisher-Yates if MODE_SHUFFLE) and return active start index. */
    private int applySelectionToInternalQueue(List<Models.Track> tracks, int startIdx) {
        originalQueue.clear();
        queue.clear();
        if (tracks == null || tracks.isEmpty()) return 0;
        originalQueue.addAll(tracks);
        int idx = Math.max(0, Math.min(startIdx, originalQueue.size() - 1));
        if (playMode == MODE_SHUFFLE) {
            Models.Track chosen = originalQueue.get(idx);
            queue.addAll(buildFisherYatesQueue(originalQueue, chosen, -1));
            return 0;
        }
        queue.addAll(originalQueue);
        return idx;
    }

    public void setQueueAndPlay(final List<Models.Track> tracks, final int startIdx) {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (tracks == null || tracks.isEmpty()) return;
                int activeStart = applySelectionToInternalQueue(tracks, startIdx);
                loadQueueIntoExoPlayer(activeStart, true);
            }
        });
    }

    /** Switch into persisted Shuffle mode and play a freshly Fisher-Yates shuffled round from the list. */
    public void setQueueAndPlayShuffled(final List<Models.Track> tracks) {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (tracks == null || tracks.isEmpty()) return;
                playMode = MODE_SHUFFLE;
                persistPlayMode();
                originalQueue.clear();
                originalQueue.addAll(tracks);
                queue.clear();
                queue.addAll(buildFisherYatesQueue(originalQueue, null, -1));
                loadQueueIntoExoPlayer(0, true);
            }
        });
    }

    /** Start a brand-new Fisher-Yates shuffle round after finishing all tracks in the current round. */
    private void startNextShuffleRound() {
        if (originalQueue.isEmpty()) return;
        reshufflingRound = true;
        try {
            int avoidId = currentTrack != null ? currentTrack.id : -1;
            List<Models.Track> nextRound = buildFisherYatesQueue(originalQueue, null, avoidId);
            queue.clear();
            queue.addAll(nextRound);
            loadQueueIntoExoPlayer(0, true);
        } finally {
            reshufflingRound = false;
        }
    }

    /** Insert a track immediately after the currently playing track without interrupting playback. */
    public void playNext(final Models.Track track) {
        if (track == null) return;
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (!isTrackReadable(track)) {
                    showToastSafe("音频文件缺失，无法插队播放");
                    return;
                }
                if (queue.isEmpty() || exoPlayer == null || exoPlayer.getMediaItemCount() == 0) {
                    List<Models.Track> single = new ArrayList<>();
                    single.add(track);
                    setQueueAndPlay(single, 0);
                    return;
                }
                int insertPos = Math.min(queue.size(), Math.max(0, currentIndex + 1));
                queue.add(insertPos, track);
                boolean inOrig = false;
                for (Models.Track ot : originalQueue) {
                    if (ot.id == track.id) { inOrig = true; break; }
                }
                if (!inOrig) originalQueue.add(track);
                exoPlayer.addMediaItem(insertPos, buildSingleMediaItem(track));
                showToastSafe("已插队到下一首播放：" + track.title);
                notifyListeners();
            }
        });
    }

    /** Immediately apply updated lyrics for a track without restarting audio playback. */
    public void updateTrackLyricsNow(final int trackId, final String newLrc) {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                String safeLrc = newLrc == null ? "" : newLrc;
                for (Models.Track qt : queue) {
                    if (qt.id == trackId) qt.lyricsLrc = safeLrc;
                }
                for (Models.Track ot : originalQueue) {
                    if (ot.id == trackId) ot.lyricsLrc = safeLrc;
                }
                if (currentTrack != null && currentTrack.id == trackId) {
                    currentTrack.lyricsLrc = safeLrc;
                    currentLyrics = Models.parseLrc(safeLrc);
                    notifyListeners();
                }
            }
        });
    }

    /** Immediately reflect favorite/heart state inside the active queue and player UI. */
    public void updateTrackLikedNow(final int trackId, final boolean liked) {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                for (Models.Track qt : queue) {
                    if (qt.id == trackId) qt.liked = liked;
                }
                for (Models.Track ot : originalQueue) {
                    if (ot.id == trackId) ot.liked = liked;
                }
                if (currentTrack != null && currentTrack.id == trackId) {
                    currentTrack.liked = liked;
                    notifyListeners();
                }
            }
        });
    }

    public void setQueueIfEmpty(final List<Models.Track> tracks) {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (queue.isEmpty() && tracks != null && !tracks.isEmpty()) {
                    int activeIdx = applySelectionToInternalQueue(tracks, 0);
                    currentIndex = activeIdx;
                    currentTrack = queue.get(activeIdx);
                    currentTrack.lyricsLrc = EmbeddedTagReader.cleanLyricsText(currentTrack.lyricsLrc);
                    currentLyrics = Models.parseLrc(currentTrack.lyricsLrc);
                    currentCoverBitmap = LocalStore.decodeCover(currentTrack.localCoverPath, 380);
                    scheduleLazyMeta(currentTrack);
                    probeTrackTechAndReplayGain(currentTrack);
                    notifyListeners();
                }
            }
        });
    }

    public void syncMetadataFromLibrary(final List<Models.Track> latest) {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (latest == null || latest.isEmpty()) return;
                java.util.HashMap<Integer, Models.Track> byId = new java.util.HashMap<>();
                for (Models.Track t : latest) byId.put(t.id, t);

                boolean changed = false;
                for (Models.Track qt : queue) {
                    Models.Track fresh = byId.get(qt.id);
                    if (fresh != null) {
                        qt.title = fresh.title;
                        qt.artist = fresh.artist;
                        qt.album = fresh.album;
                        qt.fileName = fresh.fileName;
                        qt.fileHash = fresh.fileHash;
                        qt.lyricsLrc = fresh.lyricsLrc;
                        qt.lyricsOffset = fresh.lyricsOffset;
                        qt.coverFile = fresh.coverFile;
                        qt.localCoverPath = fresh.localCoverPath;
                        qt.localAudioPath = fresh.localAudioPath;
                        qt.themeColor = fresh.themeColor;
                        qt.liked = fresh.liked;
                        qt.playlistIds = fresh.playlistIds;
                        changed = true;
                    }
                }
                if (currentTrack != null) {
                    Models.Track freshCur = byId.get(currentTrack.id);
                    if (freshCur != null) {
                        String oldCov = currentTrack.localCoverPath != null ? currentTrack.localCoverPath : "";
                        String newCov = freshCur.localCoverPath != null ? freshCur.localCoverPath : "";
                        currentTrack.lyricsLrc = freshCur.lyricsLrc;
                        currentTrack.lyricsOffset = freshCur.lyricsOffset;
                        currentTrack.title = freshCur.title;
                        currentTrack.artist = freshCur.artist;
                        currentTrack.album = freshCur.album;
                        currentTrack.coverFile = freshCur.coverFile;
                        currentTrack.localCoverPath = newCov;
                        currentLyrics = Models.parseLrc(currentTrack.lyricsLrc);
                        if (!newCov.isEmpty() && (currentCoverBitmap == null || !newCov.equals(oldCov))) {
                            currentCoverBitmap = LocalStore.decodeCover(newCov, 480);
                            updateCurrentMediaItemArtwork(currentTrack);
                        }
                        changed = true;
                    }
                }
                if (changed) {
                    updateNotification();
                    notifyListeners();
                }
            }
        });
    }

    private void loadQueueIntoExoPlayer(int startIdx, boolean autoPlay) {
        if (exoPlayer == null) {
            buildExoPlayer(getRouteState());
        }
        Models.Track target = queue.get(startIdx);
        if (!isTrackReadable(target)) {
            showToastSafe("音频文件缺失，请先在右上角点击「同步」重新下载");
            notifyListeners();
            return;
        }
        List<MediaItem> items = buildMediaItems(queue);
        exoPlayer.setMediaItems(items, startIdx, 0L);
        applyPlayModeToPlayer();
        exoPlayer.prepare();
        onTrackIndexChangedFromPlayer(startIdx, false);
        triggerFadeInIfNeeded();
        if (autoPlay) {
            exoPlayer.play();
        }
        updateNotification();
        notifyListeners();
    }

    private boolean isTrackReadable(Models.Track t) {
        if (t == null || t.localAudioPath == null || t.localAudioPath.isEmpty()) return false;
        if (t.localAudioPath.startsWith("content://")) return true;
        File f = new File(t.localAudioPath);
        return f.exists() && f.length() > 0;
    }

    private MediaItem buildSingleMediaItem(Models.Track t) {
        Uri uri;
        if (t.localAudioPath != null && t.localAudioPath.startsWith("content://")) {
            uri = Uri.parse(t.localAudioPath);
        } else {
            uri = Uri.fromFile(new File(t.localAudioPath == null ? "" : t.localAudioPath));
        }
        MediaMetadata.Builder mb = new MediaMetadata.Builder()
                .setTitle(t.title != null ? t.title : "未命名")
                .setArtist(t.artist != null ? t.artist : "未知歌手")
                .setAlbumTitle((t.album != null && !t.album.isEmpty()) ? t.album : "云韵音乐");
        if (t.localCoverPath != null && !t.localCoverPath.isEmpty()) {
            File cf = new File(t.localCoverPath);
            if (cf.exists()) {
                mb.setArtworkUri(Uri.fromFile(cf));
            }
        }
        return new MediaItem.Builder()
                .setMediaId(String.valueOf(t.id))
                .setUri(uri)
                .setMediaMetadata(mb.build())
                .build();
    }

    private List<MediaItem> buildMediaItems(List<Models.Track> tracks) {
        List<MediaItem> items = new ArrayList<>(tracks.size());
        for (Models.Track t : tracks) {
            items.add(buildSingleMediaItem(t));
        }
        return items;
    }

    private void onTrackIndexChangedFromPlayer(int idx, boolean wasAutoTransition) {
        if (idx < 0 || idx >= queue.size()) return;
        currentIndex = idx;
        currentTrack = queue.get(idx);
        currentTrack.lyricsLrc = EmbeddedTagReader.cleanLyricsText(currentTrack.lyricsLrc);
        currentLyrics = Models.parseLrc(currentTrack.lyricsLrc);
        currentCoverBitmap = LocalStore.decodeCover(currentTrack.localCoverPath, 380);
        currentDecodedFormat = exoPlayer != null ? exoPlayer.getAudioFormat() : null;
        currentTechTags = null;

        // Auto-maintain "最近播放" smart playlist
        final int playedId = currentTrack.id;
        currentTrack.lastPlayedMs = System.currentTimeMillis();
        currentTrack.playCount++;
        probeExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
                    lazyStore.recordTrackPlayed(playedId);
                } catch (Throwable ignored) {
                }
            }
        });

        scheduleLazyMeta(currentTrack);
        probeTrackTechAndReplayGain(currentTrack);
        if (wasAutoTransition) {
            triggerFadeInIfNeeded();
        }
        updateNotification();
        notifyListeners();
    }

    private void probeTrackTechAndReplayGain(final Models.Track track) {
        if (track == null || track.localAudioPath == null || track.localAudioPath.isEmpty()) return;
        final int seq = ++techProbeSeq;
        final String path = track.localAudioPath;
        probeExec.execute(new Runnable() {
            @Override
            public void run() {
                final EmbeddedTagReader.TagInfo tags;
                if (path.startsWith("content://")) {
                    tags = EmbeddedTagReader.read(getApplicationContext(), Uri.parse(path));
                } else {
                    tags = EmbeddedTagReader.read(new File(path));
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (seq != techProbeSeq) return;
                        currentTechTags = tags;
                        applyReplayGainForCurrentTrack();
                        // Re-negotiate USB Bit-Perfect mixer sample rate / bit depth if track's native rate changed!
                        renegotiateRouteForCurrentTrack(false);
                        notifyListeners();
                    }
                });
            }
        });
    }

    private void applyReplayGainForCurrentTrack() {
        if (dspProcessor == null || audioConfig == null) return;
        if (!audioConfig.isReplayGainEnabled() || currentTechTags == null) {
            dspProcessor.updateReplayGain(false, null, null);
            return;
        }
        int mode = audioConfig.getReplayGainMode();
        Float gain;
        Float peak;
        if (mode == AudioConfigStore.RG_MODE_ALBUM && currentTechTags.rgAlbumGainDb != null) {
            gain = currentTechTags.rgAlbumGainDb;
            peak = currentTechTags.rgAlbumPeak != null ? currentTechTags.rgAlbumPeak : currentTechTags.rgTrackPeak;
        } else {
            gain = currentTechTags.rgTrackGainDb != null ? currentTechTags.rgTrackGainDb : currentTechTags.rgAlbumGainDb;
            peak = currentTechTags.rgTrackPeak != null ? currentTechTags.rgTrackPeak : currentTechTags.rgAlbumPeak;
        }
        dspProcessor.updateReplayGain(gain != null, gain, peak);
    }

    private void scheduleLazyMeta(final Models.Track t) {
        if (t == null || t.localAudioPath == null || t.localAudioPath.trim().isEmpty()) return;
        if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
        LocalImporter.requestLazyMeta(getApplicationContext(), lazyStore, t, true, new LocalImporter.LazyCallback() {
            @Override
            public void onLoaded(final Models.Track loaded) {
                runOnMain(new Runnable() {
                    @Override
                    public void run() {
                        if (currentTrack == null || currentTrack.id != loaded.id) return;
                        String cleanLrc = EmbeddedTagReader.cleanLyricsText(loaded.lyricsLrc);
                        if (!cleanLrc.isEmpty()) {
                            currentTrack.lyricsLrc = cleanLrc;
                            currentLyrics = Models.parseLrc(cleanLrc);
                        }
                        if (loaded.localCoverPath != null && !loaded.localCoverPath.isEmpty()) {
                            currentCoverBitmap = LocalStore.decodeCover(loaded.localCoverPath, 380);
                            updateCurrentMediaItemArtwork(loaded);
                            updateNotification();
                        }
                        notifyListeners();
                    }
                });
            }
        });
    }

    private void updateCurrentMediaItemArtwork(Models.Track loaded) {
        if (exoPlayer == null || currentCoverBitmap == null) return;
        try {
            int idx = exoPlayer.getCurrentMediaItemIndex();
            if (idx < 0 || idx >= exoPlayer.getMediaItemCount()) return;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            currentCoverBitmap.compress(Bitmap.CompressFormat.JPEG, 85, bos);
            MediaItem cur = exoPlayer.getMediaItemAt(idx);
            MediaMetadata updatedMeta = cur.mediaMetadata.buildUpon()
                    .setArtworkData(bos.toByteArray(), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    .build();
            exoPlayer.replaceMediaItem(idx, cur.buildUpon().setMediaMetadata(updatedMeta).build());
        } catch (Throwable ignored) {
        }
    }

    // ==================== Crossfade Smooth Volume Envelope ====================

    private void triggerFadeInIfNeeded() {
        if (exoPlayer == null || audioConfig == null) return;
        AudioOutputController.RouteState rs = getRouteState();
        float cf = audioConfig.getCrossfadeSec();
        if (rs.bitPerfectActive || cf <= 0.05f) {
            fadeInDurationMs = 0L;
            exoPlayer.setVolume(1.0f);
            return;
        }
        fadeInDurationMs = Math.min((long) (cf * 1000f), 2500L);
        fadeInStartMs = System.currentTimeMillis();
        exoPlayer.setVolume(0.08f);
        syncCrossfadeTickerState();
    }

    private void syncCrossfadeTickerState() {
        boolean shouldRun = exoPlayer != null
                && exoPlayer.isPlaying()
                && audioConfig != null
                && audioConfig.getCrossfadeSec() > 0.05f
                && !getRouteState().bitPerfectActive;
        if (shouldRun && !crossfadeTickerRunning) {
            crossfadeTickerRunning = true;
            mainHandler.post(crossfadeTicker);
        } else if (!shouldRun) {
            crossfadeTickerRunning = false;
            mainHandler.removeCallbacks(crossfadeTicker);
            if (exoPlayer != null) {
                exoPlayer.setVolume(1.0f);
            }
        }
    }

    private void updateCrossfadeVolume() {
        if (exoPlayer == null || audioConfig == null) return;
        if (getRouteState().bitPerfectActive) {
            exoPlayer.setVolume(1.0f);
            return;
        }
        float cfSec = audioConfig.getCrossfadeSec();
        if (cfSec <= 0.05f) {
            exoPlayer.setVolume(1.0f);
            return;
        }
        float vol = 1.0f;
        // 1) Fade-in envelope on track entry
        if (fadeInDurationMs > 0) {
            long elapsed = System.currentTimeMillis() - fadeInStartMs;
            if (elapsed < fadeInDurationMs) {
                double t = Math.max(0.0, Math.min(1.0, (double) elapsed / (double) fadeInDurationMs));
                vol = (float) Math.max(0.08, Math.sin(t * Math.PI * 0.5));
            } else {
                fadeInDurationMs = 0L;
            }
        }
        // 2) Fade-out envelope approaching track end
        long dur = exoPlayer.getDuration();
        long pos = exoPlayer.getCurrentPosition();
        long fadeMs = (long) (cfSec * 1000f);
        if (playMode != MODE_SINGLE && dur > fadeMs * 2 + 2000L && pos > 0) {
            long rem = dur - pos;
            if (rem > 0 && rem < fadeMs) {
                double t = Math.max(0.0, Math.min(1.0, (double) rem / (double) fadeMs));
                float outVol = (float) Math.max(0.05, Math.sin(t * Math.PI * 0.5));
                vol = Math.min(vol, outVol);
            }
        }
        exoPlayer.setVolume(vol);
    }

    public void playIndex(final int index) {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (queue.isEmpty()) return;
                int safeIdx = ((index % queue.size()) + queue.size()) % queue.size();
                if (exoPlayer == null || exoPlayer.getMediaItemCount() != queue.size()) {
                    loadQueueIntoExoPlayer(safeIdx, true);
                    return;
                }
                if (!isTrackReadable(queue.get(safeIdx))) {
                    showToastSafe("音频文件缺失，请先在右上角点击「同步」重新下载");
                    return;
                }
                exoPlayer.seekTo(safeIdx, 0L);
                triggerFadeInIfNeeded();
                exoPlayer.play();
                onTrackIndexChangedFromPlayer(safeIdx, false);
            }
        });
    }

    public void play() {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (currentTrack == null) {
                    if (!queue.isEmpty()) loadQueueIntoExoPlayer(0, true);
                    return;
                }
                if (exoPlayer == null || exoPlayer.getMediaItemCount() == 0) {
                    loadQueueIntoExoPlayer(Math.max(0, currentIndex), true);
                    return;
                }
                if (exoPlayer.getPlaybackState() == Player.STATE_IDLE || exoPlayer.getPlaybackState() == Player.STATE_ENDED) {
                    exoPlayer.prepare();
                }
                exoPlayer.play();
                updateNotification();
                notifyListeners();
            }
        });
    }

    public void pause() {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (exoPlayer != null) {
                    exoPlayer.pause();
                }
                updateNotification();
                notifyListeners();
            }
        });
    }

    public void togglePlay() {
        if (isPlaying()) pause();
        else play();
    }

    public void next() {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (queue.isEmpty()) return;
                if (exoPlayer == null || exoPlayer.getMediaItemCount() != queue.size()) {
                    loadQueueIntoExoPlayer((currentIndex + 1) % queue.size(), true);
                    return;
                }
                if (playMode == MODE_SHUFFLE && queue.size() > 1 && currentIndex >= queue.size() - 1) {
                    startNextShuffleRound();
                    return;
                }
                if (exoPlayer.hasNextMediaItem()) {
                    triggerFadeInIfNeeded();
                    exoPlayer.seekToNextMediaItem();
                    exoPlayer.play();
                } else if (playMode == MODE_SHUFFLE && queue.size() > 1) {
                    startNextShuffleRound();
                } else {
                    playIndex(0);
                }
            }
        });
    }

    public void prev() {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (queue.isEmpty()) return;
                if (getCurrentPositionMs() > 4000) {
                    seekTo(0);
                    return;
                }
                if (exoPlayer == null || exoPlayer.getMediaItemCount() != queue.size()) {
                    playIndex(currentIndex - 1);
                    return;
                }
                if (exoPlayer.hasPreviousMediaItem()) {
                    triggerFadeInIfNeeded();
                    exoPlayer.seekToPreviousMediaItem();
                    exoPlayer.play();
                } else {
                    playIndex(queue.size() - 1);
                }
            }
        });
    }

    public void seekTo(final int ms) {
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (exoPlayer != null) {
                    int dur = getDurationMs();
                    long clamped = Math.max(0L, Math.min((long) ms, dur > 0 ? dur : ms));
                    exoPlayer.seekTo(clamped);
                }
            }
        });
    }

    private void persistPlayMode() {
        try {
            if (lazyStore == null) lazyStore = new LocalStore(getApplicationContext());
            lazyStore.setPlayMode(playMode);
        } catch (Throwable ignored) {
        }
    }

    public int setPlayMode(final int newMode) {
        final int clamped = (newMode < 0 || newMode > 2) ? MODE_LOOP : newMode;
        final int prevMode = playMode;
        playMode = clamped;
        persistPlayMode();
        runOnMain(new Runnable() {
            @Override
            public void run() {
                if (prevMode != clamped) {
                    reconcileQueueForPlayModeChange(prevMode == MODE_SHUFFLE, clamped == MODE_SHUFFLE);
                }
                applyPlayModeToPlayer();
                notifyListeners();
            }
        });
        return playMode;
    }

    public int cyclePlayMode() {
        return setPlayMode((playMode + 1) % 3);
    }

    /**
     * Reorder active queue seamlessly around the currently playing track when toggling Shuffle ON/OFF
     * without interrupting or restarting audio playback!
     */
    private void reconcileQueueForPlayModeChange(boolean wasShuffle, boolean nowShuffle) {
        if (wasShuffle == nowShuffle) return;
        if (originalQueue.isEmpty()) {
            originalQueue.addAll(queue);
        }
        if (originalQueue.size() <= 1) return;

        Models.Track cur = currentTrack;
        if (cur == null && currentIndex >= 0 && currentIndex < queue.size()) {
            cur = queue.get(currentIndex);
        }

        List<Models.Track> newOrder;
        int newIdx;
        if (nowShuffle) {
            newOrder = buildFisherYatesQueue(originalQueue, cur, -1);
            newIdx = 0;
        } else {
            newOrder = new ArrayList<>(originalQueue);
            newIdx = 0;
            if (cur != null) {
                for (int i = 0; i < newOrder.size(); i++) {
                    if (newOrder.get(i).id == cur.id) {
                        newIdx = i;
                        break;
                    }
                }
            }
        }

        queue.clear();
        queue.addAll(newOrder);
        currentIndex = newIdx;

        // Live-mutate ExoPlayer items around the active item so audio never glitches or restarts!
        if (exoPlayer != null && exoPlayer.getMediaItemCount() > 0 && cur != null) {
            int exoCur = exoPlayer.getCurrentMediaItemIndex();
            if (exoCur >= 0 && exoCur < exoPlayer.getMediaItemCount()) {
                if (exoCur + 1 < exoPlayer.getMediaItemCount()) {
                    exoPlayer.removeMediaItems(exoCur + 1, exoPlayer.getMediaItemCount());
                }
                if (exoCur > 0) {
                    exoPlayer.removeMediaItems(0, exoCur);
                }
                if (newIdx > 0) {
                    exoPlayer.addMediaItems(0, buildMediaItems(queue.subList(0, newIdx)));
                }
                if (newIdx + 1 < queue.size()) {
                    exoPlayer.addMediaItems(buildMediaItems(queue.subList(newIdx + 1, queue.size())));
                }
            }
        }
    }

    private void applyPlayModeToPlayer() {
        if (exoPlayer == null) return;
        // Disable ExoPlayer's internal shuffle; we manage the true Fisher-Yates order directly in `queue`
        exoPlayer.setShuffleModeEnabled(false);
        if (playMode == MODE_SINGLE) {
            exoPlayer.setRepeatMode(Player.REPEAT_MODE_ONE);
        } else if (playMode == MODE_SHUFFLE) {
            // Let round finish cleanly into STATE_ENDED so startNextShuffleRound() reshuffles a fresh round!
            exoPlayer.setRepeatMode(queue.size() > 1 ? Player.REPEAT_MODE_OFF : Player.REPEAT_MODE_ALL);
        } else {
            exoPlayer.setRepeatMode(Player.REPEAT_MODE_ALL);
        }
    }

    public int getPlayMode() { return playMode; }
    public Models.Track getCurrentTrack() { return currentTrack; }
    public Bitmap getCurrentCoverBitmap() { return currentCoverBitmap; }
    public List<Models.LyricLine> getCurrentLyrics() { return currentLyrics; }
    public List<Models.Track> getQueue() { return new ArrayList<>(queue); }

    public boolean isPlaying() {
        try {
            return exoPlayer != null && exoPlayer.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    public int getCurrentPositionMs() {
        try {
            if (exoPlayer != null) {
                long p = exoPlayer.getCurrentPosition();
                return p > 0 ? (int) p : 0;
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    public int getDurationMs() {
        try {
            if (exoPlayer != null) {
                long d = exoPlayer.getDuration();
                if (d > 0 && d != C.TIME_UNSET) return (int) d;
            }
        } catch (Exception ignored) {
        }
        return currentTrack != null ? (int) (currentTrack.duration * 1000) : 0;
    }

    private void updateNotification() {
        if (currentTrack == null) return;
        Notification notif = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Exception ignored) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, notif);
        }
    }

    private Notification buildNotification() {
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent contentPi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        PendingIntent prevPi = PendingIntent.getService(this, 1,
                new Intent(this, MusicService.class).setAction(ACTION_PREV), piFlags);
        PendingIntent playPi = PendingIntent.getService(this, 2,
                new Intent(this, MusicService.class).setAction(ACTION_PLAY_PAUSE), piFlags);
        PendingIntent nextPi = PendingIntent.getService(this, 3,
                new Intent(this, MusicService.class).setAction(ACTION_NEXT), piFlags);

        String subInfo = currentTrack != null ? currentTrack.artist : "";
        AudioOutputController.RouteState rs = getRouteState();
        if (rs != null && rs.bitPerfectActive) {
            subInfo = subInfo + " · USB Bit-Perfect";
        }

        NotificationCompat.Builder nb = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_music_note)
                .setContentTitle(currentTrack != null ? currentTrack.title : "云韵音乐")
                .setContentText(subInfo)
                .setContentIntent(contentPi)
                .setOngoing(isPlaying())
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_media_previous, "上一首", prevPi)
                .addAction(isPlaying() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        isPlaying() ? "暂停" : "播放", playPi)
                .addAction(android.R.drawable.ic_media_next, "下一首", nextPi);

        if (media3Session != null) {
            nb.setStyle(new MediaStyleNotificationHelper.MediaStyle(media3Session)
                    .setShowActionsInCompactView(0, 1, 2));
        }
        if (currentCoverBitmap != null) {
            nb.setLargeIcon(currentCoverBitmap);
        }
        return nb.build();
    }

    private void showToastSafe(final String msg) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    // ==================== Background Wi-Fi Sync & Upload ====================

    public boolean isSyncRunning() { return syncRunning; }
    public int getSyncPercent() { return syncPercent; }
    public String getSyncStatus() { return syncStatus; }

    public boolean isUploadRunning() { return uploadRunning; }
    public int getUploadPercent() { return uploadPercent; }
    public String getUploadStatus() { return uploadStatus; }
    public String getUploadDetails() { return uploadDetails; }
    public boolean isUploadHasChanges() { return uploadHasChanges; }

    public void startBackgroundSync(final String url, final boolean pruneDeleted) {
        LocalStore tmpStore = new LocalStore(getApplicationContext());
        startBackgroundSync(url, pruneDeleted, tmpStore.isAudiophilePassthrough());
    }

    public void startBackgroundSync(final String url, final boolean pruneDeleted, final boolean audiophilePassthrough) {
        if (syncRunning) {
            showToastSafe("已在后台同步中，可在通知栏查看实时进度");
            return;
        }
        syncRunning = true;
        syncPercent = 0;
        syncStatus = "正在连接电脑后台同步...";
        emitTransfer(false, true, 0, syncStatus, "", false);
        postTransferNotification("正在后台同步曲库", syncStatus, 0, true, true);

        new Thread(new Runnable() {
            @Override
            public void run() {
                PowerManager.WakeLock wl = acquireTransferWakeLock("CloudTune:BgSync");
                WifiManager.WifiLock wifiLock = acquireWifiLock("CloudTune:BgSyncWifi");
                try {
                    LocalStore store = new LocalStore(getApplicationContext());
                    final SyncManager.SyncResult res = SyncManager.syncFromServer(
                            store,
                            url,
                            pruneDeleted,
                            audiophilePassthrough,
                            new SyncManager.ProgressListener() {
                                @Override
                                public void onProgress(int done, int total, String msg) {
                                    int pct = total > 0 ? Math.min(100, done * 100 / total) : 0;
                                    syncPercent = pct;
                                    syncStatus = msg;
                                    emitTransfer(false, true, pct, msg, "", false);
                                    postTransferNotification("后台同步曲库 (" + pct + "%)", msg, pct, true, false);
                                }
                            }
                    );
                    syncRunning = false;
                    syncPercent = 100;
                    syncStatus = "同步完成！新下载 " + res.downloaded + " 首"
                            + (res.passthroughActive ? "（母带原文件直传）" : "")
                            + (res.boundLocal > 0 ? " · 直连本机原文件 " + res.boundLocal + " 首（零副本）" : "")
                            + " · 跳过 " + res.skipped + " 首（" + res.playlists + " 个歌单）";
                    syncMetadataFromLibrary(store.loadLibrary().tracks);
                    emitTransfer(false, false, 100, syncStatus, "", true);
                    finishTransferNotification("云韵音乐 · 曲库同步完成", syncStatus);
                    showToastSafe(syncStatus);
                } catch (Exception ex) {
                    syncRunning = false;
                    syncStatus = "同步失败：" + ex.getMessage();
                    emitTransfer(false, false, syncPercent, syncStatus, "", false);
                    finishTransferNotification("云韵音乐 · 后台同步失败", syncStatus);
                } finally {
                    releaseLocks(wl, wifiLock);
                }
            }
        }, "CloudTune-BgSync").start();
    }

    public void startBackgroundUpload(final String url, final List<Uri> uris, final String folderName, final boolean replaceLower) {
        startBackgroundUpload(url, uris, folderName, replaceLower, "keep_hide");
    }

    public void startBackgroundUpload(final String url, final List<Uri> uris, final String folderName, final boolean replaceLower, final String replaceStrategy) {
        if (uploadRunning) {
            showToastSafe("已在后台上传中，可在通知栏查看实时进度");
            return;
        }
        final List<Uri> copyUris = new ArrayList<>(uris);
        uploadRunning = true;
        uploadPercent = 0;
        uploadStatus = "准备后台上传 " + copyUris.size() + " 个音频文件...";
        uploadDetails = "";
        uploadHasChanges = false;
        emitTransfer(true, true, 0, uploadStatus, "", false);
        postTransferNotification("正在后台上传无损音乐", uploadStatus, 0, true, true);

        new Thread(new Runnable() {
            @Override
            public void run() {
                PowerManager.WakeLock wl = acquireTransferWakeLock("CloudTune:BgUpload");
                WifiManager.WifiLock wifiLock = acquireWifiLock("CloudTune:BgUploadWifi");
                try {
                    final SyncManager.UploadResult res = SyncManager.uploadAudioUris(
                            getApplicationContext(),
                            url,
                            copyUris,
                            folderName,
                            replaceLower,
                            replaceStrategy,
                            new SyncManager.ProgressListener() {
                                @Override
                                public void onProgress(int done, int total, String msg) {
                                    int pct = total > 0 ? Math.min(100, done * 100 / total) : 0;
                                    uploadPercent = pct;
                                    uploadStatus = msg;
                                    emitTransfer(true, true, pct, msg, "", false);
                                    postTransferNotification("后台上传音乐 (" + pct + "%)", msg, pct, true, false);
                                }
                            }
                    );
                    StringBuilder sb = new StringBuilder();
                    for (String line : res.details) sb.append(line).append("\n");
                    uploadDetails = sb.toString().trim();
                    uploadHasChanges = (res.added > 0 || res.replaced > 0);
                    uploadRunning = false;
                    uploadPercent = 100;
                    uploadStatus = "上传完成！新增 " + res.added + " 首 · 高音质替换 " + res.replaced
                            + " 首 · 重复跳过 " + res.skippedDup + " 首"
                            + (res.skippedLower > 0 ? " · 已有高音质保护 " + res.skippedLower + " 首" : "")
                            + (res.failed > 0 ? " · 失败 " + res.failed + " 首" : "");
                    emitTransfer(true, false, 100, uploadStatus, uploadDetails, uploadHasChanges);
                    finishTransferNotification("云韵音乐 · 后台上传完成", uploadStatus);
                    showToastSafe(uploadStatus);
                } catch (Exception ex) {
                    uploadRunning = false;
                    uploadStatus = "上传失败：" + ex.getMessage();
                    emitTransfer(true, false, uploadPercent, uploadStatus, uploadDetails, false);
                    finishTransferNotification("云韵音乐 · 后台上传失败", uploadStatus);
                } finally {
                    releaseLocks(wl, wifiLock);
                }
            }
        }, "CloudTune-BgUpload").start();
    }

    public boolean isDriveUploadRunning() { return driveRunning; }
    public int getDrivePercent() { return drivePercent; }
    public int getDriveDoneCount() { return driveDoneCount; }
    public int getDriveTotalCount() { return driveTotalCount; }
    public String getDriveCurrentFile() { return driveCurrentFile; }
    public String getDriveSpeedText() { return driveSpeedText; }
    public String getDriveStatus() { return driveStatus; }
    public String getDriveDetails() { return driveDetails; }
    public synchronized int getDriveFailedCount() { return driveFailedItems.size(); }

    public void retryFailedDriveUploads() {
        final List<GoogleDriveClient.DriveUploadItem> retryCopy;
        synchronized (this) {
            if (driveFailedItems.isEmpty()) return;
            retryCopy = new ArrayList<>(driveFailedItems);
        }
        startBackgroundDriveUpload(retryCopy, driveLastOverwrite);
    }

    public void startBackgroundDriveUpload(final List<GoogleDriveClient.DriveUploadItem> items, final boolean overwriteExisting) {
        if (items == null || items.isEmpty()) return;
        if (driveRunning) {
            showToastSafe("已在后台直传 Google Drive 中，可在通知栏或上传面板查看进度");
            return;
        }
        final List<GoogleDriveClient.DriveUploadItem> copyItems = new ArrayList<>(items);
        synchronized (this) {
            driveFailedItems.clear();
        }
        driveLastOverwrite = overwriteExisting;
        driveRunning = true;
        drivePercent = 0;
        driveDoneCount = 0;
        driveTotalCount = copyItems.size();
        driveCurrentFile = copyItems.get(0).fileName;
        driveSpeedText = "";
        driveStatus = "准备分块直传 " + copyItems.size() + " 首音频至 Google Drive...";
        driveDetails = "";
        emitDriveUpload();
        emitTransfer(true, true, 0, "☁ Google Drive " + driveStatus, "", false);
        postTransferNotification("正在直传 Google Drive", driveStatus, 0, true, true);

        new Thread(new Runnable() {
            @Override
            public void run() {
                PowerManager.WakeLock wl = acquireTransferWakeLock("CloudTune:BgGDrive");
                WifiManager.WifiLock wifiLock = acquireWifiLock("CloudTune:BgGDriveWifi");
                try {
                    GoogleDriveClient client = new GoogleDriveClient(getApplicationContext());
                    GoogleDriveClient.DriveUploadResult res = client.uploadItemsResumable(
                            copyItems,
                            overwriteExisting,
                            new GoogleDriveClient.DriveProgressListener() {
                                @Override
                                public void onProgress(int doneCount, int totalCount, int overallPercent,
                                                       String currentFile, String speedText, String statusText) {
                                    driveDoneCount = doneCount;
                                    driveTotalCount = totalCount;
                                    drivePercent = overallPercent;
                                    driveCurrentFile = currentFile;
                                    driveSpeedText = speedText;
                                    driveStatus = statusText;
                                    emitDriveUpload();
                                    emitTransfer(true, true, overallPercent, "☁ " + statusText, "", false);
                                    postTransferNotification("直传 Google Drive (" + overallPercent + "%)",
                                            currentFile + " · " + statusText, overallPercent, true, false);
                                }
                            }
                    );
                    synchronized (MusicService.this) {
                        driveFailedItems.clear();
                        driveFailedItems.addAll(res.failedItems);
                    }
                    StringBuilder sb = new StringBuilder();
                    for (String line : res.logs) sb.append(line).append("\n");
                    driveDetails = sb.toString().trim();
                    driveDoneCount = res.total - res.failed;
                    driveTotalCount = res.total;
                    drivePercent = 100;
                    driveSpeedText = "";
                    driveRunning = false;
                    driveStatus = "Google Drive 直传完成！新增 " + res.uploaded + " 首"
                            + (res.overwritten > 0 ? " · 覆盖 " + res.overwritten + " 首" : "")
                            + (res.skipped > 0 ? " · 跳过同名 " + res.skipped + " 首" : "")
                            + (res.failed > 0 ? " · 失败 " + res.failed + " 首（可点重试）" : "");
                    emitDriveUpload();
                    emitTransfer(true, false, 100, "☁ " + driveStatus, driveDetails, false);
                    finishTransferNotification("云韵音乐 · Google Drive 直传完成", driveStatus);
                    showToastSafe(driveStatus);
                } catch (Exception ex) {
                    synchronized (MusicService.this) {
                        driveFailedItems.clear();
                        driveFailedItems.addAll(copyItems);
                    }
                    driveRunning = false;
                    driveSpeedText = "";
                    driveStatus = "Google Drive 直传失败：" + (ex.getMessage() != null ? ex.getMessage() : "网络异常");
                    emitDriveUpload();
                    emitTransfer(true, false, drivePercent, "☁ " + driveStatus, driveDetails, false);
                    finishTransferNotification("云韵音乐 · Google Drive 直传失败", driveStatus);
                } finally {
                    releaseLocks(wl, wifiLock);
                }
            }
        }, "CloudTune-BgGDrive").start();
    }

    private void emitDriveUpload() {
        final boolean r = driveRunning;
        final int pct = drivePercent;
        final int done = driveDoneCount;
        final int total = driveTotalCount;
        final String cur = driveCurrentFile;
        final String spd = driveSpeedText;
        final String st = driveStatus;
        final String det = driveDetails;
        final int failCnt = getDriveFailedCount();
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (DriveUploadListener l : driveListeners) {
                    try {
                        l.onDriveUploadUpdated(r, pct, done, total, cur, spd, st, det, failCnt);
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }

    private PowerManager.WakeLock acquireTransferWakeLock(String tag) {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag);
                wl.acquire(15 * 60 * 1000L);
                return wl;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private WifiManager.WifiLock acquireWifiLock(String tag) {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm != null) {
                WifiManager.WifiLock lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, tag);
                lock.acquire();
                return lock;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void releaseLocks(PowerManager.WakeLock wl, WifiManager.WifiLock wifiLock) {
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Exception ignored) {}
        try { if (wifiLock != null && wifiLock.isHeld()) wifiLock.release(); } catch (Exception ignored) {}
    }

    private void postTransferNotification(String title, String text, int pct, boolean ongoing, boolean promoteForeground) {
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(this, 10, new Intent(this, MainActivity.class), piFlags);
        Notification notif = new NotificationCompat.Builder(this, CHANNEL_SYNC)
                .setSmallIcon(R.drawable.ic_music_note)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(contentPi)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .setProgress(100, pct, pct == 0)
                .build();
        if (promoteForeground && !isPlaying()) {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(SYNC_NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } else {
                    startForeground(SYNC_NOTIF_ID, notif);
                }
                return;
            } catch (Exception ignored) {}
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(SYNC_NOTIF_ID, notif);
    }

    private void finishTransferNotification(String title, String text) {
        if (!isPlaying() && !syncRunning && !uploadRunning && !driveRunning) {
            try { stopForeground(false); } catch (Exception ignored) {}
        }
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(this, 11, new Intent(this, MainActivity.class), piFlags);
        Notification notif = new NotificationCompat.Builder(this, CHANNEL_SYNC)
                .setSmallIcon(R.drawable.ic_music_note)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(contentPi)
                .setOngoing(false)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(SYNC_NOTIF_ID, notif);
    }

    private void emitTransfer(final boolean isUpload, final boolean running, final int pct,
                              final String status, final String details, final boolean hasChanges) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (TransferListener l : transferListeners) {
                    try { l.onTransferUpdated(isUpload, running, pct, status, details, hasChanges); } catch (Exception ignored) {}
                }
            }
        });
    }

    private void notifyListeners() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : listeners) {
                    try { l.onStateChanged(); } catch (Exception ignored) {}
                }
            }
        });
    }

    @Override
    public void onDestroy() {
        crossfadeTickerRunning = false;
        mainHandler.removeCallbacks(crossfadeTicker);
        if (outputController != null) {
            outputController.release();
        }
        releaseExoPlayerOnly();
        probeExec.shutdownNow();
        instance = null;
        super.onDestroy();
    }
}
