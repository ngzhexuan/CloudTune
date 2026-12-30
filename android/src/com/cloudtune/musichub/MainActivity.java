package com.cloudtune.musichub;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity implements MusicService.Listener, MusicService.TransferListener {

    private LocalStore store;
    private LocalStore.LibraryData library = new LocalStore.LibraryData();
    private List<Models.Track> visibleTracks = new ArrayList<>();
    private List<LibraryEngine.AlbumDetailRow> visibleRows = new ArrayList<>();
    private final Map<String, LibraryEngine.AlbumGroup> albumGroupIndex = new LinkedHashMap<>();

    private String browseMode = "all_songs"; // all_songs (Tab 0 default) | home (Tab 1 categories) | flat_folders | folder_tree | albums | artists | album_artists | playlists | years | genres
    private String folderBrowsePath = "";   // current directory level in folder hierarchy view
    private boolean yearsGenresExpanded = false;
    private boolean lazyRefreshPosted = false;
    private String activeFilter = "all"; // all | "" | smart:liked|recent_added|recent_played | pl:<id> | artist:<name> | albartist:<name> | albumgrp:<key> | dir:<path> | year:<y> | genre:<g>
    private String searchQuery = "";

    private EditText topSearchEt;
    private TextView topSearchClearBtn;
    private FrameLayout appRootView;
    private LinearLayout mainShell;
    private LinearLayout navRailBar;
    private LinearLayout topBarView;
    private LinearLayout transferBannerCard;
    private ProgressBar transferBannerPb;
    private TextView transferBannerTextTv;
    private LinearLayout bottomNavBar;
    private final ImageView[] bottomNavIcons = new ImageView[4];
    private final TextView[] bottomNavLabels = new TextView[4];
    private final LinearLayout[] railNavItems = new LinearLayout[4];
    private final ImageView[] railNavIcons = new ImageView[4];
    private final TextView[] railNavLabels = new TextView[4];
    private int activeBottomTabIndex = 0;

    // Tablet Master-Detail Split Containers
    private LinearLayout splitRow;
    private FrameLayout splitLeftPane;
    private View splitDivider;
    private FrameLayout splitRightPane;
    private boolean pendingDriveOverwrite = false;
    private LinearLayout sectionHeaderBar;
    private LinearLayout listToolsBar;
    private TextView sortPillBtn;
    private TextView playlistToolsBtn;
    private View shuffleAllBtnView;
    private ScrollView libraryHomeScroll;
    private LinearLayout libraryHomeBox;
    private ScrollView playlistsHomeScroll;
    private LinearLayout playlistsHomeBox;
    private AlphabetIndexBar alphabetBar;
    private TextView alphabetBubbleTv;
    private View floatingMiniPlayerDock;
    private LinearLayout multiSelectBar;
    private TextView multiSelectCountTv;
    private boolean multiSelectMode = false;
    private final Set<Integer> selectedTrackIds = new LinkedHashSet<>();

    private TextView catBackBtn;
    private TextView activePlaylistTitleTv;
    private TextView activePlaylistCountTv;
    private View playAllBtnView;
    private ListView trackListView;
    private GridView categoryGridView;
    private CategoryAdapter categoryAdapter;
    private List<CategoryItem> visibleCategories = new ArrayList<>();
    private LinearLayout emptyStateBox;
    private TrackAdapter trackAdapter;

    // Floating glass mini player
    private ImageView miniCoverIv;
    private TextView miniTitleTv;
    private TextView miniArtistTv;
    private FrameLayout miniPlayBtnView;
    private UiKit.IconView miniPlayIcon;
    private ProgressBar miniProgressBar;
    private ObjectAnimator miniSpinAnim;
    private UiKit.ThemeColors activeTheme;

    // Full-screen immersive overlay
    private FrameLayout immersiveOverlay;
    private LinearLayout immRootBox;
    private LinearLayout immTopBar;
    private LinearLayout immChainWrap;
    private LinearLayout immMiddleStage;
    private FrameLayout immVinylContainer;
    private HorizontalScrollView immBubbleScroll;
    private LinearLayout immMiniToolBar;
    private LinearLayout immProgRow;
    private LinearLayout immCtrlRow;
    private boolean immTwoColActive = false;
    private int immInsetTop = 0;
    private int immInsetBottom = 0;
    private int immInsetLeft = 0;
    private int immInsetRight = 0;
    private ImageView immBackdropIv;
    private View immScrimView;
    private TextView immTitleTv;
    private TextView immArtistTv;
    private TextView immAudioChainBadge;
    private TextView immOffsetLabelTv;
    private TextView immBilingualBtn;
    private LinearLayout immToolsBubble;
    private View immToolsToggleBtn;
    private UiKit.IconView immHeartIcon;
    private TextView immHeartLabel;
    private boolean immToolsOpen = false;
    private VinylView vinylView;
    private ImageView immBigCoverIv;
    private SyncedLyricView lyricView;
    private SeekBar immSeekBar;
    private TextView immCurTimeTv;
    private TextView immTotTimeTv;
    private UiKit.IconView immPlayIcon;
    private UiKit.IconView immModeIcon;
    private boolean immSeeking = false;
    private boolean immVisible = false;
    private int lastRenderedTrackId = -1;
    private int lastRenderedLyricsHash = 0;
    private Bitmap lastBackdropCover = null;
    private Bitmap cachedCustomWallpaper = null;

    public static final String EXTRA_OAUTH_DONE = "com.cloudtune.EXTRA_OAUTH_DONE";
    public static final String EXTRA_OAUTH_OK = "com.cloudtune.EXTRA_OAUTH_OK";
    public static final String EXTRA_OAUTH_MSG = "com.cloudtune.EXTRA_OAUTH_MSG";

    private static final int REQ_PICK_UPLOAD_AUDIO = 201;
    private static final int REQ_PICK_LOCAL_IMPORT = 202;
    private static final int REQ_PICK_GDRIVE_SHARE = 203;
    private static final int REQ_PICK_LOCAL_FOLDER = 204;
    private static final int REQ_PICK_UPLOAD_FOLDER = 205;
    private static final int REQ_PICK_GDRIVE_FOLDER = 206;
    private static final int REQ_PICK_CUSTOM_COVER = 207;
    private static final int REQ_PICK_LOCAL_LRC = 210;
    private static final int REQ_IMPORT_M3U = 211;
    private static final int REQ_EXPORT_M3U = 212;
    private static final int REQ_PICK_PLAYER_WALLPAPER = 213;
    private Models.Track pendingCoverTargetTrack = null;
    private String pendingCoverTargetAlbum = null;
    private Models.Track pendingLrcTargetTrack = null;
    private Models.Playlist pendingExportPlaylist = null;
    private String pendingUploadUrl = "";
    private String pendingUploadFolder = "华语流行";
    private boolean pendingReplaceLower = true;
    private ProgressBar activeSyncPb = null;
    private TextView activeSyncStatusTv = null;
    private View activeSyncStartBtn = null;
    private View activeSyncDiscoverBtn = null;

    private ProgressBar activeUploadPb = null;
    private TextView activeUploadStatusTv = null;
    private TextView activeUploadLogTv = null;
    private View activeUploadPickBtn = null;
    private View activeUploadResyncBtn = null;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            updateProgressUI();
            uiHandler.postDelayed(this, 180);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppI18n.init(this);
        store = new LocalStore(this);

        if (savedInstanceState != null) {
            browseMode = savedInstanceState.getString("browseMode", "all_songs");
            activeFilter = savedInstanceState.getString("activeFilter", "all");
            folderBrowsePath = savedInstanceState.getString("folderBrowsePath", "");
            searchQuery = savedInstanceState.getString("searchQuery", "");
            immVisible = savedInstanceState.getBoolean("immVisible", false);
        }

        // Start playback service early so it is ready immediately
        startService(new Intent(this, MusicService.class));

        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            }
        }

        setContentView(buildRootView());
        AppI18n.applyTree(appRootView);
        if (!searchQuery.isEmpty() && topSearchEt != null) {
            topSearchEt.setText(searchQuery);
        }
        applyResponsiveLayout();
        applyActiveTheme();
        reloadLibrary();
        if (immVisible && immersiveOverlay != null) {
            immersiveOverlay.setVisibility(View.VISIBLE);
            immersiveOverlay.setAlpha(1f);
            immersiveOverlay.setTranslationY(0f);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("browseMode", browseMode);
        outState.putString("activeFilter", activeFilter);
        outState.putString("folderBrowsePath", folderBrowsePath);
        outState.putString("searchQuery", searchQuery);
        outState.putBoolean("immVisible", immVisible);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyResponsiveLayout();
        rebuildLibraryHome();
        rebuildPlaylistsHome();
        applyFilter();
        onStateChanged();
    }

    // ==================== Tablet & Wide-Screen Responsive Helpers ====================

    private int getScreenWidthDp() {
        Configuration cfg = getResources().getConfiguration();
        if (cfg.screenWidthDp > 0) return cfg.screenWidthDp;
        return Math.round(getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density);
    }

    private int getSmallestWidthDp() {
        Configuration cfg = getResources().getConfiguration();
        if (cfg.smallestScreenWidthDp > 0) return cfg.smallestScreenWidthDp;
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        return Math.round(Math.min(w, h) / getResources().getDisplayMetrics().density);
    }

    private boolean isLandscapeMode() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    /** True on tablets (sw600dp+), foldables, or landscape mode -> switches bottom nav to left Navigation Rail. */
    private boolean isWideNavLayout() {
        return getSmallestWidthDp() >= 600 || getScreenWidthDp() >= 600 || isLandscapeMode();
    }

    /** True on 11~13" tablets (portrait & landscape) and wide windows -> enables Master-Detail left-category + right-songs split. */
    private boolean isSplitMasterDetail() {
        return getScreenWidthDp() >= 760;
    }

    /** True when tablet/wide screen is in landscape -> switches Immersive Player to Left Vinyl/Controls + Right Lyrics. */
    private boolean isImmersiveTwoColumn() {
        return isLandscapeMode() && getScreenWidthDp() >= 600;
    }

    private int computeCategoryColumns(boolean inSplitLeftPane) {
        int sw = getScreenWidthDp();
        if (inSplitLeftPane) {
            return sw >= 1120 ? 2 : 1;
        }
        int avail = sw - (isWideNavLayout() ? 92 : 0);
        if (avail >= 960) return 5;
        if (avail >= 720) return 4;
        if (avail >= 500) return 3;
        return 2;
    }

    private void applyResponsiveLayout() {
        boolean wideNav = isWideNavLayout();
        boolean tabletPad = getScreenWidthDp() >= 720;
        int hPad = dp(tabletPad ? 22 : 14);

        if (navRailBar != null) {
            navRailBar.setVisibility(wideNav ? View.VISIBLE : View.GONE);
            ViewGroup.LayoutParams rlp = navRailBar.getLayoutParams();
            int targetW = dp(getScreenWidthDp() >= 960 ? 92 : 82);
            if (rlp != null && rlp.width != targetW) {
                rlp.width = targetW;
                navRailBar.setLayoutParams(rlp);
            }
        }
        if (bottomNavBar != null) {
            bottomNavBar.setVisibility(wideNav ? View.GONE : View.VISIBLE);
        }
        if (topBarView != null) {
            topBarView.setPadding(hPad, dp(10), hPad, dp(6));
        }
        if (sectionHeaderBar != null) {
            sectionHeaderBar.setPadding(hPad, dp(4), hPad, dp(4));
        }
        if (listToolsBar != null) {
            listToolsBar.setPadding(hPad, dp(2), hPad, dp(6));
        }
        if (libraryHomeBox != null) {
            libraryHomeBox.setPadding(hPad, dp(6), hPad, dp(124));
        }
        if (playlistsHomeBox != null) {
            playlistsHomeBox.setPadding(hPad, dp(6), hPad, dp(124));
        }
        if (floatingMiniPlayerDock != null) {
            ViewGroup.LayoutParams dlp = floatingMiniPlayerDock.getLayoutParams();
            if (dlp instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) dlp;
                int sideM = dp(tabletPad ? 24 : 12);
                int botM = dp(wideNav ? 14 : 10);
                flp.setMargins(sideM, 0, sideM, botM);
                floatingMiniPlayerDock.setLayoutParams(flp);
            }
        }
        if (multiSelectBar != null) {
            ViewGroup.LayoutParams mlp = multiSelectBar.getLayoutParams();
            if (mlp instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) mlp;
                int sideM = dp(tabletPad ? 24 : 12);
                int botM = dp(wideNav ? 14 : 10);
                flp.setMargins(sideM, 0, sideM, botM);
                multiSelectBar.setLayoutParams(flp);
            }
        }
        if (immRootBox != null) {
            applyImmersiveLayoutMode(isImmersiveTwoColumn());
        }
        setActiveBottomTab(activeBottomTabIndex);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_OAUTH_DONE, false)) {
            boolean ok = intent.getBooleanExtra(EXTRA_OAUTH_OK, false);
            String msg = intent.getStringExtra(EXTRA_OAUTH_MSG);
            GoogleDriveClient.dispatchAuthStateNow(ok, msg == null ? "" : msg);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        MusicService.addListener(this);
        MusicService.addTransferListener(this);
        reloadLibrary();
        onStateChanged();
        syncBottomTabHighlight();
        refreshHeaderTransferBadge();
        uiHandler.removeCallbacks(progressTicker);
        uiHandler.post(progressTicker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        MusicService.removeListener(this);
        MusicService.removeTransferListener(this);
        uiHandler.removeCallbacks(progressTicker);
    }

    @Override
    public void onBackPressed() {
        if (immVisible) {
            closeImmersiveAnimated();
            return;
        }
        if (multiSelectMode) {
            exitMultiSelect();
            return;
        }
        if (handleBrowseBack()) return;
        super.onBackPressed();
    }

    private View buildRootView() {
        FrameLayout root = new FrameLayout(this);
        appRootView = root;
        activeTheme = UiKit.resolveTheme(store != null ? store.getEffectiveThemeKey() : LocalStore.THEME_CRIMSON, null, null);
        GradientDrawable rootGrad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{activeTheme.bgTop, 0xFF0E1017, 0xFF0A0B10}
        );
        root.setBackground(rootGrad);

        // Responsive outer shell: Left Navigation Rail (sw600dp / landscape) + Main Content Column
        mainShell = new LinearLayout(this);
        mainShell.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(mainShell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        navRailBar = buildNavigationRail();
        navRailBar.setVisibility(View.GONE);
        mainShell.addView(navRailBar, new LinearLayout.LayoutParams(
                dp(84), ViewGroup.LayoutParams.MATCH_PARENT));

        final LinearLayout mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                int topI = 0, rightI = 0, botI = 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                    topI = sys.top;
                    rightI = sys.right;
                    botI = sys.bottom;
                } else {
                    topI = insets.getSystemWindowInsetTop();
                    rightI = insets.getSystemWindowInsetRight();
                    botI = insets.getSystemWindowInsetBottom();
                }
                // In wide-nav mode, bottomNavBar is GONE so mainCol absorbs bottom safe area;
                // in phone portrait mode, bottomNavBar handles bottom inset itself.
                v.setPadding(0, Math.max(0, topI), Math.max(0, rightI), isWideNavLayout() ? Math.max(0, botI) : 0);
                return insets;
            }
        });
        mainShell.addView(mainCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // 1) Minimalist Single-Row Top Bar: Full-width rounded search box + 2 pure icon buttons (+ Transfer, Drive)
        LinearLayout topBar = new LinearLayout(this);
        topBarView = topBar;
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(14), dp(10), dp(14), dp(6));

        LinearLayout searchContainer = new LinearLayout(this);
        searchContainer.setOrientation(LinearLayout.HORIZONTAL);
        searchContainer.setGravity(Gravity.CENTER_VERTICAL);
        searchContainer.setPadding(dp(13), 0, dp(10), 0);
        searchContainer.setBackground(UiKit.roundedBg(0xFF171B27, dp(21), 0x22FFFFFF, dp(1)));

        UiKit.IconView searchIco = new UiKit.IconView(this, UiKit.IconView.SEARCH, 0xFF8B93A8);
        LinearLayout.LayoutParams sIcoLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        sIcoLp.rightMargin = dp(8);
        searchContainer.addView(searchIco, sIcoLp);

        topSearchEt = new EditText(this);
        topSearchEt.setHint("搜索歌名、歌手或专辑...");
        topSearchEt.setHintTextColor(0xFF6B7388);
        topSearchEt.setTextColor(Color.WHITE);
        topSearchEt.setTextSize(14f);
        topSearchEt.setSingleLine(true);
        topSearchEt.setBackgroundColor(Color.TRANSPARENT);
        topSearchEt.setPadding(0, dp(8), 0, dp(8));
        searchContainer.addView(topSearchEt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topSearchClearBtn = new TextView(this);
        topSearchClearBtn.setText("✕");
        topSearchClearBtn.setTextColor(0xFF8E96AD);
        topSearchClearBtn.setTextSize(13f);
        topSearchClearBtn.setPadding(dp(6), dp(4), dp(4), dp(4));
        topSearchClearBtn.setVisibility(View.GONE);
        topSearchClearBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                topSearchEt.setText("");
            }
        });
        searchContainer.addView(topSearchClearBtn);

        topSearchEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s.toString();
                topSearchClearBtn.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                applyFilter();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        scLp.rightMargin = dp(8);
        topBar.addView(searchContainer, scLp);

        View transferIconBtn = makeTopIconButton(UiKit.IconView.PLUS, 0xFFFF6B6B);
        transferIconBtn.setContentDescription("导入与传输");
        transferIconBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openTransferBottomSheet();
            }
        });
        LinearLayout.LayoutParams tiLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        tiLp.rightMargin = dp(8);
        topBar.addView(transferIconBtn, tiLp);

        View driveIconBtn = makeTopIconButton(UiKit.IconView.CAR, 0xFFFF7A7A);
        driveIconBtn.setContentDescription("驾驶模式");
        driveIconBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, CarModeActivity.class));
            }
        });
        topBar.addView(driveIconBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        mainCol.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1.5) Compact Floating Transfer Progress Card (visible ONLY when uploading/syncing or showing completion)
        transferBannerCard = new LinearLayout(this);
        transferBannerCard.setOrientation(LinearLayout.VERTICAL);
        transferBannerCard.setPadding(dp(12), dp(8), dp(12), dp(8));
        transferBannerCard.setBackground(UiKit.roundedBg(0xFF181E2E, dp(14), 0x3360A5FA, dp(1)));
        transferBannerCard.setVisibility(View.GONE);

        LinearLayout tbTop = new LinearLayout(this);
        tbTop.setOrientation(LinearLayout.HORIZONTAL);
        tbTop.setGravity(Gravity.CENTER_VERTICAL);
        transferBannerTextTv = new TextView(this);
        transferBannerTextTv.setTextColor(0xFF93C5FD);
        transferBannerTextTv.setTextSize(12f);
        transferBannerTextTv.setSingleLine(true);
        transferBannerTextTv.setEllipsize(TextUtils.TruncateAt.END);
        tbTop.addView(transferBannerTextTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tbClose = new TextView(this);
        tbClose.setText("✕");
        tbClose.setTextColor(0xFF949CB2);
        tbClose.setTextSize(12f);
        tbClose.setPadding(dp(8), dp(2), dp(2), dp(2));
        tbClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                transferBannerCard.setVisibility(View.GONE);
            }
        });
        tbTop.addView(tbClose);
        transferBannerCard.addView(tbTop);

        transferBannerPb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        transferBannerPb.setMax(100);
        LinearLayout.LayoutParams tbpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        tbpLp.topMargin = dp(6);
        transferBannerCard.addView(transferBannerPb, tbpLp);

        LinearLayout.LayoutParams tbcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tbcLp.setMargins(dp(14), 0, dp(14), dp(6));
        mainCol.addView(transferBannerCard, tbcLp);

        // 2.5) Active Category / Playlist Section Header + Back Pill + Sort Switcher (hidden on Poweramp Home)
        sectionHeaderBar = new LinearLayout(this);
        sectionHeaderBar.setOrientation(LinearLayout.HORIZONTAL);
        sectionHeaderBar.setGravity(Gravity.CENTER_VERTICAL);
        sectionHeaderBar.setPadding(dp(14), dp(4), dp(14), dp(4));

        catBackBtn = new TextView(this);
        catBackBtn.setText("← 曲库");
        catBackBtn.setTextColor(0xFFFF8A8A);
        catBackBtn.setTextSize(12.5f);
        catBackBtn.setTypeface(Typeface.DEFAULT_BOLD);
        catBackBtn.setPadding(dp(10), dp(4.5f), dp(10), dp(4.5f));
        catBackBtn.setBackground(UiKit.roundedBg(0x28EC4141, dp(12), 0x44FF6B6B, dp(1)));
        catBackBtn.setVisibility(View.GONE);
        UiKit.attachBounce(catBackBtn);
        catBackBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                handleBrowseBack();
            }
        });
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.rightMargin = dp(8);
        sectionHeaderBar.addView(catBackBtn, cbLp);

        activePlaylistTitleTv = new TextView(this);
        activePlaylistTitleTv.setText("曲库");
        activePlaylistTitleTv.setTextColor(Color.WHITE);
        activePlaylistTitleTv.setTextSize(16f);
        activePlaylistTitleTv.setTypeface(Typeface.DEFAULT_BOLD);
        activePlaylistTitleTv.setSingleLine(true);
        activePlaylistTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        sectionHeaderBar.addView(activePlaylistTitleTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        activePlaylistCountTv = new TextView(this);
        activePlaylistCountTv.setText("");
        activePlaylistCountTv.setTextColor(0xFF949CB2);
        activePlaylistCountTv.setTextSize(12f);
        activePlaylistCountTv.setSingleLine(true);
        activePlaylistCountTv.setPadding(dp(6), 0, dp(6), 0);
        sectionHeaderBar.addView(activePlaylistCountTv);

        sortPillBtn = new TextView(this);
        sortPillBtn.setText("⇅ 排序");
        sortPillBtn.setTextColor(0xFFD6DCEB);
        sortPillBtn.setTextSize(11.5f);
        sortPillBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sortPillBtn.setPadding(dp(9), dp(4.5f), dp(9), dp(4.5f));
        sortPillBtn.setBackground(UiKit.roundedBg(0xFF1A1F2E, dp(11), 0x26FFFFFF, dp(1)));
        sortPillBtn.setVisibility(View.GONE);
        UiKit.attachBounce(sortPillBtn);
        sortPillBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showSortPickerDialog();
            }
        });
        sectionHeaderBar.addView(sortPillBtn);
        mainCol.addView(sectionHeaderBar);

        // 2.6) Compact List Action Bar: Play All | Shuffle | Playlist Tools (shown on track lists & flat folders)
        listToolsBar = new LinearLayout(this);
        listToolsBar.setOrientation(LinearLayout.HORIZONTAL);
        listToolsBar.setGravity(Gravity.CENTER_VERTICAL);
        listToolsBar.setPadding(dp(14), dp(2), dp(14), dp(6));
        listToolsBar.setVisibility(View.GONE);

        playAllBtnView = makeCompactVectorPill(UiKit.IconView.PLAY, "播放全部", 0x44EC4141, 0x28EC4141, 0x66FF6B6B, 0xFFFF9A9A);
        playAllBtnView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playCurrentScope(false);
            }
        });
        LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        paLp.rightMargin = dp(8);
        listToolsBar.addView(playAllBtnView, paLp);

        shuffleAllBtnView = makeCompactVectorPill(UiKit.IconView.SHUFFLE, "随机播放", 0xFF1E2436, 0xFF171B28, 0x26FFFFFF, 0xFFE2E8F0);
        shuffleAllBtnView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playCurrentScope(true);
            }
        });
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shLp.rightMargin = dp(8);
        listToolsBar.addView(shuffleAllBtnView, shLp);

        View spacer = new View(this);
        listToolsBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        playlistToolsBtn = new TextView(this);
        playlistToolsBtn.setText("歌单管理 ⋮");
        playlistToolsBtn.setTextColor(0xFF93C5FD);
        playlistToolsBtn.setTextSize(12f);
        playlistToolsBtn.setTypeface(Typeface.DEFAULT_BOLD);
        playlistToolsBtn.setPadding(dp(10), dp(5.5f), dp(10), dp(5.5f));
        playlistToolsBtn.setBackground(UiKit.roundedBg(0x223B82F6, dp(12), 0x4460A5FA, dp(1)));
        playlistToolsBtn.setVisibility(View.GONE);
        UiKit.attachBounce(playlistToolsBtn);
        playlistToolsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Models.Playlist pl = findActiveUserPlaylist();
                if (pl != null) showPlaylistToolsMenu(pl);
            }
        });
        listToolsBar.addView(playlistToolsBtn);
        mainCol.addView(listToolsBar);

        // 4) Content Host: Poweramp Home + Playlists Home + Track List + Category Grid + A-Z Sidebar + Floating Dock + Multi-Select Bar
        FrameLayout contentHost = new SwipeContentHost();

        // 4a) Poweramp-Style Minimalist Dark Library Category Home
        libraryHomeScroll = new ScrollView(this);
        libraryHomeScroll.setVerticalScrollBarEnabled(false);
        libraryHomeBox = new LinearLayout(this);
        libraryHomeBox.setOrientation(LinearLayout.VERTICAL);
        libraryHomeBox.setPadding(dp(14), dp(4), dp(14), dp(124));
        libraryHomeScroll.addView(libraryHomeBox);
        contentHost.addView(libraryHomeScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 4b-4d) Responsive Split Row: Left Pane (Category Grid / Playlists) + Divider + Right Pane (Track List)
        splitRow = new LinearLayout(this);
        splitRow.setOrientation(LinearLayout.HORIZONTAL);
        contentHost.addView(splitRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        splitLeftPane = new FrameLayout(this);
        splitRow.addView(splitLeftPane, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        splitDivider = new View(this);
        splitDivider.setBackgroundColor(0x1EFFFFFF);
        splitDivider.setVisibility(View.GONE);
        splitRow.addView(splitDivider, new LinearLayout.LayoutParams(
                dp(1), ViewGroup.LayoutParams.MATCH_PARENT));

        splitRightPane = new FrameLayout(this);
        splitRow.addView(splitRightPane, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // 4b) Playlists Home (Smart Playlists: Liked / Recent Added / Recent Played + M3U Import + User Playlists)
        playlistsHomeScroll = new ScrollView(this);
        playlistsHomeScroll.setVerticalScrollBarEnabled(false);
        playlistsHomeScroll.setVisibility(View.GONE);
        playlistsHomeBox = new LinearLayout(this);
        playlistsHomeBox.setOrientation(LinearLayout.VERTICAL);
        playlistsHomeBox.setPadding(dp(14), dp(4), dp(14), dp(124));
        playlistsHomeScroll.addView(playlistsHomeBox);
        splitLeftPane.addView(playlistsHomeScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 4c) Track List (clean borderless minimalist list with subtle hairlines + Disc headers + Long-press multi-select)
        trackListView = new ListView(this);
        trackListView.setDivider(null);
        trackListView.setDividerHeight(0);
        trackListView.setPadding(dp(10), dp(2), dp(10), dp(124)); // generous room above floating mini player
        trackListView.setClipToPadding(false);
        trackListView.setVerticalScrollBarEnabled(false);
        trackListView.setVisibility(View.GONE);
        trackAdapter = new TrackAdapter();
        trackListView.setAdapter(trackAdapter);
        trackListView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, final int position, long id) {
                if (position < 0 || position >= visibleRows.size()) return;
                LibraryEngine.AlbumDetailRow row = visibleRows.get(position);
                if (row.isHeader || row.track == null) return;
                if (multiSelectMode) {
                    toggleTrackSelected(row.track.id);
                    return;
                }
                final int trackIdx = visibleTracks.indexOf(row.track);
                if (trackIdx < 0) return;
                MusicService svc = MusicService.getInstance();
                if (svc != null) {
                    svc.setQueueAndPlay(visibleTracks, trackIdx);
                    openImmersiveAnimated();
                    onStateChanged();
                } else {
                    startService(new Intent(MainActivity.this, MusicService.class));
                    uiHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            MusicService s2 = MusicService.getInstance();
                            if (s2 != null) {
                                s2.setQueueAndPlay(visibleTracks, trackIdx);
                                openImmersiveAnimated();
                                onStateChanged();
                            } else {
                                Toast.makeText(MainActivity.this, "播放服务启动中，请再点一次", Toast.LENGTH_SHORT).show();
                            }
                        }
                    }, 180);
                }
            }
        });
        trackListView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < visibleRows.size()) {
                    LibraryEngine.AlbumDetailRow row = visibleRows.get(position);
                    if (!row.isHeader && row.track != null) {
                        enterMultiSelect(row.track);
                        return true;
                    }
                }
                return false;
            }
        });
        splitRightPane.addView(trackListView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        categoryGridView = new GridView(this);
        categoryGridView.setNumColumns(2);
        categoryGridView.setHorizontalSpacing(dp(10));
        categoryGridView.setVerticalSpacing(dp(10));
        categoryGridView.setPadding(dp(12), dp(4), dp(12), dp(124));
        categoryGridView.setClipToPadding(false);
        categoryGridView.setVerticalScrollBarEnabled(false);
        categoryGridView.setVisibility(View.GONE);
        categoryAdapter = new CategoryAdapter();
        categoryGridView.setAdapter(categoryAdapter);
        categoryGridView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= visibleCategories.size()) return;
                CategoryItem item = visibleCategories.get(position);
                if (item.isFolder) {
                    if ("flat_folders".equals(browseMode) || item.isDirectBucket || !item.hasSubdirs) {
                        activeFilter = "dir:" + item.path;
                    } else {
                        folderBrowsePath = item.path;
                    }
                } else if (item.filterValue != null && !item.filterValue.isEmpty()) {
                    activeFilter = item.filterValue;
                } else {
                    activeFilter = (item.isArtist ? "artist:" : "album:") + item.name;
                }
                applyFilter();
            }
        });
        categoryGridView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < visibleCategories.size()) {
                    CategoryItem item = visibleCategories.get(position);
                    if (!item.isFolder && !item.isArtist && item.filterValue != null && item.filterValue.startsWith("albumgrp:")) {
                        showAlbumOptionsMenu(item.name);
                        return true;
                    }
                }
                return false;
            }
        });
        splitLeftPane.addView(categoryGridView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Empty State Card
        emptyStateBox = new LinearLayout(this);
        emptyStateBox.setOrientation(LinearLayout.VERTICAL);
        emptyStateBox.setGravity(Gravity.CENTER);
        emptyStateBox.setPadding(dp(30), dp(24), dp(30), dp(96));

        FrameLayout empOrb = new FrameLayout(this);
        empOrb.setBackground(UiKit.gradientBg(
                0x33EC4141, 0x14EC4141, dp(99), GradientDrawable.Orientation.TL_BR, 0x44EC4141, dp(1)));
        UiKit.IconView empNote = new UiKit.IconView(this, UiKit.IconView.MUSIC, 0xFFFF7A7A);
        empOrb.addView(empNote, new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER));
        emptyStateBox.addView(empOrb, new LinearLayout.LayoutParams(dp(82), dp(82)));

        TextView empTitle = new TextView(this);
        empTitle.setText("曲库还是空的");
        empTitle.setTextColor(Color.WHITE);
        empTitle.setTextSize(18);
        empTitle.setTypeface(Typeface.DEFAULT_BOLD);
        empTitle.setGravity(Gravity.CENTER);
        empTitle.setPadding(0, dp(16), 0, dp(8));

        TextView empSub = new TextView(this);
        empSub.setText("导入手机本地音乐即可听歌，也能连接同一 Wi-Fi 同步电脑曲库");
        empSub.setTextColor(0xFF9CA3B8);
        empSub.setTextSize(13);
        empSub.setGravity(Gravity.CENTER);
        empSub.setPadding(0, 0, 0, dp(20));

        View empFolderBtn = makeVectorPillButton(UiKit.IconView.MUSIC, "导入手机文件夹", 0xFFFF5252, 0xFFCC1D1D, 0x44FFFFFF, Color.WHITE);
        empFolderBtn.setPadding(dp(22), dp(12), dp(22), dp(12));
        empFolderBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchLocalFolderPicker();
            }
        });

        View empLocalBtn = makeVectorPillButton(UiKit.IconView.MUSIC, "导入单个音频文件", 0xFF1F7A4C, 0xFF155E3A, 0x444ADE80, Color.WHITE);
        empLocalBtn.setPadding(dp(22), dp(11), dp(22), dp(11));
        empLocalBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchLocalImportPicker();
            }
        });
        LinearLayout.LayoutParams empFilesLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        empFilesLp.topMargin = dp(10);

        View empBtn = makeVectorPillButton(UiKit.IconView.SYNC, "无线同步电脑曲库", 0xFF232736, 0xFF1A1D29, 0x26FFFFFF, Color.WHITE);
        empBtn.setPadding(dp(22), dp(11), dp(22), dp(11));
        empBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSyncDialog();
            }
        });
        LinearLayout.LayoutParams empSyncLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        empSyncLp.topMargin = dp(10);

        emptyStateBox.addView(empTitle);
        emptyStateBox.addView(empSub);
        emptyStateBox.addView(empFolderBtn);
        emptyStateBox.addView(empLocalBtn, empFilesLp);
        emptyStateBox.addView(empBtn, empSyncLp);
        contentHost.addView(emptyStateBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 4.8) Right-Edge A-Z / Pinyin Fast-Scroll Sidebar + Center Floating Letter Bubble
        alphabetBar = new AlphabetIndexBar(this);
        alphabetBar.setVisibility(View.GONE);
        alphabetBar.setOnLetterListener(new AlphabetIndexBar.OnLetterListener() {
            @Override
            public void onLetterSelected(char letter) {
                if (alphabetBubbleTv != null) {
                    alphabetBubbleTv.setText(String.valueOf(letter));
                    alphabetBubbleTv.setVisibility(View.VISIBLE);
                }
                scrollToAlphabetLetter(letter);
            }

            @Override
            public void onTouchEnd() {
                if (alphabetBubbleTv != null) {
                    alphabetBubbleTv.setVisibility(View.GONE);
                }
            }
        });
        FrameLayout.LayoutParams abLp = new FrameLayout.LayoutParams(
                dp(24), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
        abLp.setMargins(0, dp(6), dp(2), dp(96));
        contentHost.addView(alphabetBar, abLp);

        alphabetBubbleTv = new TextView(this);
        alphabetBubbleTv.setTextColor(Color.WHITE);
        alphabetBubbleTv.setTextSize(26f);
        alphabetBubbleTv.setTypeface(Typeface.DEFAULT_BOLD);
        alphabetBubbleTv.setGravity(Gravity.CENTER);
        alphabetBubbleTv.setBackground(UiKit.roundedBg(0xDD1F2436, dp(16), 0x88EC4141, dp(1.5f)));
        alphabetBubbleTv.setVisibility(View.GONE);
        contentHost.addView(alphabetBubbleTv, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));

        // 5) Floating Frosted Glass Mini Player Dock
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        dockLp.setMargins(dp(12), 0, dp(12), dp(10));
        floatingMiniPlayerDock = buildFloatingMiniPlayer();
        contentHost.addView(floatingMiniPlayerDock, dockLp);

        // 5.1) Floating Multi-Select Batch Action Bar (replaces mini player while selecting tracks)
        multiSelectBar = buildMultiSelectBar();
        multiSelectBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams msLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        msLp.setMargins(dp(12), 0, dp(12), dp(10));
        contentHost.addView(multiSelectBar, msLp);

        mainCol.addView(contentHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 5.5) Minimalist 4-Tab Bottom Navigation Bar (曲库 / 均衡器 / 搜索 / 设置) with nav-bar inset adaptation
        bottomNavBar = buildBottomNavBar();
        mainCol.addView(bottomNavBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 6) Full-Screen Immersive Overlay (Animated slide-up/down)
        immersiveOverlay = buildImmersiveOverlay();
        immersiveOverlay.setVisibility(View.GONE);
        root.addView(immersiveOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        return root;
    }

    private View buildFloatingMiniPlayer() {
        LinearLayout dockOuter = new LinearLayout(this);
        dockOuter.setOrientation(LinearLayout.VERTICAL);
        // 100% opaque dark surface (#1A1A20) with ultra-thin 0.5dp #1FFFFFFF hairline & soft shadow (ZERO text bleed-through)
        int hairPx = Math.max(1, Math.round(0.5f * getResources().getDisplayMetrics().density));
        dockOuter.setBackground(UiKit.roundedBg(0xFF1A1A20, dp(22), 0x1FFFFFFF, hairPx));
        dockOuter.setElevation(dp(16));
        dockOuter.setClipToOutline(true);

        // Subtle live progress hair-line along the top of the floating dock
        miniProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        miniProgressBar.setMax(1000);
        miniProgressBar.setProgress(0);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(0x18FFFFFF);
        GradientDrawable progFg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFFEC4141, 0xFFFF7A7A});
        android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(
                progFg, Gravity.LEFT, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{trackBg, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        miniProgressBar.setProgressDrawable(ld);
        dockOuter.addView(miniProgressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2.5f)));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(9), dp(12), dp(10));

        // Circular rotating mini vinyl disc cover
        FrameLayout miniVinylWrap = new FrameLayout(this);
        miniVinylWrap.setBackground(UiKit.roundedBg(0xFF0E1016, dp(99), 0x44FFFFFF, dp(1.5f)));
        miniCoverIv = new ImageView(this);
        miniCoverIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniCoverIv.setBackgroundColor(0xFF232736);
        miniCoverIv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        miniCoverIv.setClipToOutline(true);
        miniSpinAnim = ObjectAnimator.ofFloat(miniCoverIv, "rotation", 0f, 360f);
        miniSpinAnim.setDuration(16000);
        miniSpinAnim.setInterpolator(new LinearInterpolator());
        miniSpinAnim.setRepeatCount(ValueAnimator.INFINITE);
        miniVinylWrap.addView(miniCoverIv, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        LinearLayout.LayoutParams covLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        covLp.rightMargin = dp(11);
        bar.addView(miniVinylWrap, covLp);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        miniTitleTv = new TextView(this);
        miniTitleTv.setText("云韵音乐 · 未在播放");
        miniTitleTv.setTextColor(Color.WHITE);
        miniTitleTv.setTextSize(14.5f);
        miniTitleTv.setTypeface(Typeface.DEFAULT_BOLD);
        miniTitleTv.setSingleLine(true);
        miniTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        miniArtistTv = new TextView(this);
        miniArtistTv.setText("点此展开沉浸黑胶歌词页");
        miniArtistTv.setTextColor(0xFF9CA3B8);
        miniArtistTv.setTextSize(11.5f);
        miniArtistTv.setSingleLine(true);
        miniArtistTv.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(miniTitleTv);
        meta.addView(miniArtistTv);
        bar.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View.OnClickListener openImm = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null && svc.getCurrentTrack() != null) {
                    openImmersiveAnimated();
                    onStateChanged();
                } else {
                    Toast.makeText(MainActivity.this, "先选一首歌播放吧", Toast.LENGTH_SHORT).show();
                }
            }
        };
        miniVinylWrap.setOnClickListener(openImm);
        meta.setOnClickListener(openImm);

        FrameLayout prevBtn = makeCircleIconBtn(UiKit.IconView.PREV, dp(36), 0x16FFFFFF, 0x18FFFFFF, Color.WHITE);
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.prev();
            }
        });

        FrameLayout playBtn = new FrameLayout(this);
        miniPlayBtnView = playBtn;
        playBtn.setBackground(UiKit.gradientBg(
                0xFFFF5252, 0xFFD42020, dp(99), GradientDrawable.Orientation.TL_BR, 0x44FFFFFF, dp(1)));
        miniPlayIcon = new UiKit.IconView(this, UiKit.IconView.PLAY, Color.WHITE);
        playBtn.addView(miniPlayIcon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        UiKit.attachBounce(playBtn);
        playBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.togglePlay();
            }
        });

        FrameLayout nextBtn = makeCircleIconBtn(UiKit.IconView.NEXT, dp(36), 0x16FFFFFF, 0x18FFFFFF, Color.WHITE);
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.next();
            }
        });

        LinearLayout.LayoutParams smLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        smLp.leftMargin = dp(6);
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        playLp.leftMargin = dp(7);
        bar.addView(prevBtn, smLp);
        bar.addView(playBtn, playLp);
        bar.addView(nextBtn, smLp);

        dockOuter.addView(bar);
        return dockOuter;
    }

    private FrameLayout buildImmersiveOverlay() {
        FrameLayout wrap = new FrameLayout(this);
        wrap.setClickable(true);
        wrap.setBackgroundColor(0xFF0A0B10);

        // Layer 1: Real blurred album-art backdrop
        immBackdropIv = new ImageView(this);
        immBackdropIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wrap.addView(immBackdropIv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer 2: Deep atmospheric vignette scrim
        immScrimView = new View(this);
        immScrimView.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x77090A0F, 0x55090A0F, 0xCC07080D}
        ));
        wrap.addView(immScrimView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer 3: Adaptive Layout Host (Phone/Portrait = 5-Section Vertical | Tablet Landscape = 2-Column Split)
        immRootBox = new LinearLayout(this);
        immRootBox.setOrientation(LinearLayout.VERTICAL);
        immRootBox.setClipChildren(false);
        immRootBox.setClipToPadding(false);
        immRootBox.setPadding(dp(18), dp(10), dp(18), dp(18));
        immRootBox.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                    immInsetTop = Math.max(0, sys.top);
                    immInsetBottom = Math.max(0, sys.bottom);
                    immInsetLeft = Math.max(0, sys.left);
                    immInsetRight = Math.max(0, sys.right);
                } else {
                    immInsetTop = Math.max(0, insets.getSystemWindowInsetTop());
                    immInsetBottom = Math.max(0, insets.getSystemWindowInsetBottom());
                    immInsetLeft = Math.max(0, insets.getSystemWindowInsetLeft());
                    immInsetRight = Math.max(0, insets.getSystemWindowInsetRight());
                }
                updateImmersivePadding();
                return insets;
            }
        });
        wrap.setClipChildren(false);
        wrap.setClipToPadding(false);
        wrap.addView(immRootBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // [Section 1] Locked 3-Column Fixed-Height Header Bar (56dp): Left 68dp | Center weight=1 | Right 68dp
        immTopBar = new LinearLayout(this);
        immTopBar.setOrientation(LinearLayout.HORIZONTAL);
        immTopBar.setGravity(Gravity.CENTER_VERTICAL);

        View backBtn = makeLockedHeaderButton(UiKit.IconView.CHEVRON_DOWN, "收起", 0x26FFFFFF, 0x18FFFFFF, 0x2EFFFFFF, Color.WHITE);
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeImmersiveAnimated(); }
        });
        immTopBar.addView(backBtn, new LinearLayout.LayoutParams(dp(68), dp(36)));

        LinearLayout tMeta = new LinearLayout(this);
        tMeta.setOrientation(LinearLayout.VERTICAL);
        tMeta.setGravity(Gravity.CENTER);
        tMeta.setPadding(dp(10), 0, dp(10), 0);

        immTitleTv = new TextView(this);
        immTitleTv.setTextColor(Color.WHITE);
        immTitleTv.setTextSize(17f);
        immTitleTv.setTypeface(Typeface.DEFAULT_BOLD);
        immTitleTv.setMaxLines(1);
        immTitleTv.setSingleLine(true);
        immTitleTv.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        immTitleTv.setMarqueeRepeatLimit(-1);
        immTitleTv.setHorizontallyScrolling(true);
        immTitleTv.setSelected(true);
        immTitleTv.setGravity(Gravity.CENTER);

        immArtistTv = new TextView(this);
        immArtistTv.setTextColor(0xCCFFFFFF);
        immArtistTv.setTextSize(12f);
        immArtistTv.setMaxLines(1);
        immArtistTv.setSingleLine(true);
        immArtistTv.setEllipsize(TextUtils.TruncateAt.END);
        immArtistTv.setGravity(Gravity.CENTER);
        immArtistTv.setPadding(0, dp(2), 0, 0);

        tMeta.addView(immTitleTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        tMeta.addView(immArtistTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        immTopBar.addView(tMeta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        View carShortcut = makeLockedHeaderButton(UiKit.IconView.CAR, "驾车", 0x66EC4141, 0x44C81E1E, 0x66FF7A7A, Color.WHITE);
        carShortcut.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, CarModeActivity.class));
            }
        });
        immTopBar.addView(carShortcut, new LinearLayout.LayoutParams(dp(68), dp(36)));

        // [Section 2] Ultra-Slim Single-Line Audio Signal Chain Capsule (fixed 24dp height)
        immChainWrap = new LinearLayout(this);
        immChainWrap.setOrientation(LinearLayout.HORIZONTAL);
        immChainWrap.setGravity(Gravity.CENTER);

        immAudioChainBadge = new TextView(this);
        immAudioChainBadge.setText("Media3 · AAudio ▸");
        immAudioChainBadge.setTextColor(0xFFFDE047);
        immAudioChainBadge.setTextSize(10.5f);
        immAudioChainBadge.setTypeface(Typeface.DEFAULT_BOLD);
        immAudioChainBadge.setMaxLines(1);
        immAudioChainBadge.setSingleLine(true);
        immAudioChainBadge.setIncludeFontPadding(false);
        immAudioChainBadge.setGravity(Gravity.CENTER);
        immAudioChainBadge.setEllipsize(TextUtils.TruncateAt.END);
        immAudioChainBadge.setPadding(dp(10), 0, dp(10), 0);
        immAudioChainBadge.setBackground(UiKit.roundedBg(0x28EAB308, dp(11), 0x66FACC15, dp(1)));
        UiKit.attachBounce(immAudioChainBadge);
        immAudioChainBadge.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) {
                    AudioConsoleDialogs.showAudioChainSheet(MainActivity.this, svc);
                }
            }
        });
        immChainWrap.addView(immAudioChainBadge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(22)));

        // [Section 3 + Section 4] Portrait Middle Stage (43% Vinyl + weight=1 Lyrics)
        immMiddleStage = new LinearLayout(this);
        immMiddleStage.setOrientation(LinearLayout.VERTICAL);
        immMiddleStage.setClipChildren(false);
        immMiddleStage.setClipToPadding(false);

        immVinylContainer = new FrameLayout(this);
        immVinylContainer.setClipChildren(false);
        immVinylContainer.setClipToPadding(false);

        vinylView = new VinylView(this);
        immVinylContainer.addView(vinylView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Alternate Player Style: Large Rounded Album Cover
        immBigCoverIv = new ImageView(this);
        immBigCoverIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        immBigCoverIv.setBackground(UiKit.roundedBg(0xFF1D2232, dp(22), 0x26FFFFFF, dp(1)));
        immBigCoverIv.setClipToOutline(true);
        immBigCoverIv.setElevation(dp(18));
        immBigCoverIv.setVisibility(View.GONE);
        int initCoverSide = Math.min(dp(276), Math.round(getResources().getDisplayMetrics().widthPixels * 0.72f));
        immVinylContainer.addView(immBigCoverIv, new FrameLayout.LayoutParams(
                initCoverSide, initCoverSide, Gravity.CENTER));

        // Keep big cover a crisp centered square in both portrait & tablet 2-column landscape
        immVinylContainer.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            private int lastSide = -1;
            @Override
            public void onLayoutChange(View v, int left, int top1, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (immBigCoverIv == null || immBigCoverIv.getVisibility() != View.VISIBLE) return;
                int w = right - left;
                int h = bottom - top1;
                if (w <= 0 || h <= 0) return;
                int side = Math.max(dp(160), Math.min(w - dp(24), h - dp(14)));
                if (side != lastSide) {
                    lastSide = side;
                    ViewGroup.LayoutParams lp = immBigCoverIv.getLayoutParams();
                    if (lp != null && (lp.width != side || lp.height != side)) {
                        lp.width = side;
                        lp.height = side;
                        immBigCoverIv.post(new Runnable() {
                            @Override public void run() { immBigCoverIv.requestLayout(); }
                        });
                    }
                }
            }
        });

        // Dynamically size vinylContainer so vinyl diameter fills ~72%~76% of phone screen width
        // while strictly reserving generous space for synced bilingual lyrics below (ZERO overlap!)
        immMiddleStage.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            private int lastStageH = -1;
            @Override
            public void onLayoutChange(View v, int left, int top1, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (immTwoColActive || immVinylContainer == null) return;
                int stageH = bottom - top1;
                if (stageH <= 0 || stageH == lastStageH) return;
                lastStageH = stageH;
                int screenW = getResources().getDisplayMetrics().widthPixels;
                int targetH;
                if (getScreenWidthDp() >= 600) {
                    // Tablet portrait: generous prominent vinyl balanced with full lyrics
                    targetH = Math.min(Math.round(screenW * 0.52f), Math.round(stageH * 0.56f));
                } else {
                    // Phone portrait: disc diameter ~74% of screen width (+ ~22dp glow/pivot buffer),
                    // capped at 60% of stageH so lyrics always remain spacious and unobstructed
                    int desiredFor74Pct = Math.round(screenW * 0.74f) + dp(22);
                    int safeLyricsCap = Math.max(dp(190), stageH - dp(128));
                    targetH = Math.min(desiredFor74Pct, Math.min(Math.round(stageH * 0.62f), safeLyricsCap));
                }
                int clampedH = Math.max(dp(188), targetH);
                ViewGroup.LayoutParams lp = immVinylContainer.getLayoutParams();
                if (lp != null && lp.height != clampedH) {
                    lp.height = clampedH;
                    immVinylContainer.post(new Runnable() {
                        @Override public void run() { immVinylContainer.requestLayout(); }
                    });
                }
            }
        });

        // [Section 4] Dead-Center Synced Lyrics
        lyricView = new SyncedLyricView(this);
        lyricView.setOnLineTapListener(new SyncedLyricView.OnLineTapListener() {
            @Override
            public void onSeekRequested(long timeMs) {
                MusicService svc = MusicService.getInstance();
                if (svc != null && svc.getCurrentTrack() != null) {
                    long adj = Math.max(0, timeMs - (long) (svc.getCurrentTrack().lyricsOffset * 1000.0));
                    svc.seekTo((int) adj);
                }
            }
        });

        // Collapsible Lyric & Track Tool Bubble (hidden by default so lyrics stay completely unobstructed!)
        immToolsBubble = new LinearLayout(this);
        immToolsBubble.setOrientation(LinearLayout.HORIZONTAL);
        immToolsBubble.setGravity(Gravity.CENTER);
        immToolsBubble.setPadding(dp(8), dp(6), dp(8), dp(6));
        immToolsBubble.setBackground(UiKit.roundedBg(0xDD151926, dp(18), 0x33FFFFFF, dp(1)));
        immToolsBubble.setVisibility(View.GONE);

        TextView btnEarly = makeCalPill("提前 0.5s");
        btnEarly.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { adjustCurrentLyricOffset(0.5); }
        });

        immOffsetLabelTv = makeCalPill("词 0.0s");
        immOffsetLabelTv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { adjustCurrentLyricOffset(Double.NaN); }
        });

        TextView btnLate = makeCalPill("延后 0.5s");
        btnLate.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { adjustCurrentLyricOffset(-0.5); }
        });

        immBilingualBtn = makeCalPill("译 双语");
        immBilingualBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean next = !lyricView.isShowTranslation();
                lyricView.setShowTranslation(next);
                updateBilingualPillState();
                Toast.makeText(MainActivity.this, next ? "已开启双语歌词" : "已切换为仅看原文", Toast.LENGTH_SHORT).show();
            }
        });

        final TextView fontBtn = makeCalPill("字 宋体");
        fontBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean isSerif = lyricView.toggleSerifFont();
                fontBtn.setText(isSerif ? "字 宋体" : "字 现代");
                Toast.makeText(MainActivity.this, isSerif ? "已切换为雅韵宋体歌词" : "已切换为现代黑体歌词", Toast.LENGTH_SHORT).show();
            }
        });

        TextView manageLrcBtn = makeCalPill("搜/改歌词");
        manageLrcBtn.setTextColor(0xFF93C5FD);
        manageLrcBtn.setBackground(UiKit.roundedBg(0x333B82F6, dp(14), 0x6660A5FA, dp(1)));
        manageLrcBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null && svc.getCurrentTrack() != null) {
                    toggleImmersiveToolsBubble(false);
                    openLyricsManagerForTrack(svc.getCurrentTrack());
                }
            }
        });

        TextView changeCovBtn = makeCalPill("换封面");
        changeCovBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null && svc.getCurrentTrack() != null) {
                    toggleImmersiveToolsBubble(false);
                    launchGalleryCoverPicker(svc.getCurrentTrack(), null);
                }
            }
        });

        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.leftMargin = dp(3);
        cLp.rightMargin = dp(3);
        immToolsBubble.addView(manageLrcBtn, cLp);
        immToolsBubble.addView(btnEarly, cLp);
        immToolsBubble.addView(immOffsetLabelTv, cLp);
        immToolsBubble.addView(btnLate, cLp);
        immToolsBubble.addView(immBilingualBtn, cLp);
        immToolsBubble.addView(fontBtn, cLp);
        immToolsBubble.addView(changeCovBtn, cLp);

        immBubbleScroll = new HorizontalScrollView(this);
        immBubbleScroll.setHorizontalScrollBarEnabled(false);
        immBubbleScroll.setFillViewport(true);
        LinearLayout bubbleHost = new LinearLayout(this);
        bubbleHost.setGravity(Gravity.CENTER);
        bubbleHost.addView(immToolsBubble);
        immBubbleScroll.addView(bubbleHost);

        // Ultra-clean compact action trigger strip: Red Heart | Lyric Tools | Equalizer | More (Lyrics Manager etc.)
        immMiniToolBar = new LinearLayout(this);
        immMiniToolBar.setOrientation(LinearLayout.HORIZONTAL);
        immMiniToolBar.setGravity(Gravity.CENTER);
        immMiniToolBar.setPadding(0, 0, 0, dp(6));

        LinearLayout heartPill = new LinearLayout(this);
        heartPill.setOrientation(LinearLayout.HORIZONTAL);
        heartPill.setGravity(Gravity.CENTER);
        heartPill.setPadding(dp(11), dp(6), dp(12), dp(6));
        heartPill.setBackground(UiKit.roundedBg(0x16FFFFFF, dp(16), 0, 0));
        immHeartIcon = new UiKit.IconView(this, UiKit.IconView.HEART, 0xE6FFFFFF);
        LinearLayout.LayoutParams hiLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        hiLp.rightMargin = dp(4);
        heartPill.addView(immHeartIcon, hiLp);
        immHeartLabel = new TextView(this);
        immHeartLabel.setText("喜欢");
        immHeartLabel.setTextColor(0xE6FFFFFF);
        immHeartLabel.setTextSize(11f);
        immHeartLabel.setTypeface(Typeface.DEFAULT_BOLD);
        immHeartLabel.setSingleLine(true);
        heartPill.addView(immHeartLabel);
        UiKit.attachBounce(heartPill);
        heartPill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null && svc.getCurrentTrack() != null) {
                    toggleTrackLikedUI(svc.getCurrentTrack());
                }
            }
        });

        immToolsToggleBtn = makeCompactIconTrigger(UiKit.IconView.SLIDERS, "词", 0x16FFFFFF, 0, 0xE6FFFFFF);
        immToolsToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toggleImmersiveToolsBubble(!immToolsOpen);
            }
        });

        View eqTriggerBtn = makeCompactIconTrigger(UiKit.IconView.EQUALIZER, "均衡器", 0x16FFFFFF, 0, 0xE6FFFFFF);
        eqTriggerBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                AudioConsoleDialogs.openEqualizer(MainActivity.this);
            }
        });

        View moreTriggerBtn = makeCompactIconTrigger(UiKit.IconView.MORE, "更多", 0x16FFFFFF, 0, 0xE6FFFFFF);
        moreTriggerBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null && svc.getCurrentTrack() != null) {
                    showPlayerMoreMenu(svc.getCurrentTrack());
                }
            }
        });

        LinearLayout.LayoutParams mtLp1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mtLp1.rightMargin = dp(8);
        immMiniToolBar.addView(heartPill, mtLp1);
        immMiniToolBar.addView(immToolsToggleBtn, mtLp1);
        immMiniToolBar.addView(eqTriggerBtn, mtLp1);
        immMiniToolBar.addView(moreTriggerBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Custom Styled Crimson Seek Row
        immProgRow = new LinearLayout(this);
        immProgRow.setOrientation(LinearLayout.HORIZONTAL);
        immProgRow.setGravity(Gravity.CENTER_VERTICAL);
        immCurTimeTv = new TextView(this);
        immCurTimeTv.setText("00:00");
        immCurTimeTv.setTextColor(0xCCFFFFFF);
        immCurTimeTv.setTextSize(11.5f);
        immCurTimeTv.setTypeface(Typeface.MONOSPACE);
        immTotTimeTv = new TextView(this);
        immTotTimeTv.setText("00:00");
        immTotTimeTv.setTextColor(0xCCFFFFFF);
        immTotTimeTv.setTextSize(11.5f);
        immTotTimeTv.setTypeface(Typeface.MONOSPACE);

        immSeekBar = new SeekBar(this);
        immSeekBar.setMax(1000);
        UiKit.styleSeekBar(this, immSeekBar, 0xFFEC4141, 0xFFFF7B7B, 4, 14);
        immSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    MusicService svc = MusicService.getInstance();
                    if (svc != null) immCurTimeTv.setText(Models.formatMs((long) (svc.getDurationMs() * (progress / 1000.0))));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { immSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                immSeeking = false;
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.seekTo((int) (svc.getDurationMs() * (seekBar.getProgress() / 1000.0)));
            }
        });
        immProgRow.addView(immCurTimeTv);
        LinearLayout.LayoutParams skLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        skLp.leftMargin = dp(6);
        skLp.rightMargin = dp(6);
        immProgRow.addView(immSeekBar, skLp);
        immProgRow.addView(immTotTimeTv);

        // Flagship Controls Row: Equal-weight 5-slot distribution with safe horizontal margin & clip=false (ZERO edge clipping!)
        immCtrlRow = new LinearLayout(this);
        immCtrlRow.setOrientation(LinearLayout.HORIZONTAL);
        immCtrlRow.setGravity(Gravity.CENTER_VERTICAL);
        immCtrlRow.setPadding(dp(4), dp(14), dp(4), dp(6));
        immCtrlRow.setClipChildren(false);
        immCtrlRow.setClipToPadding(false);

        // Apple Music Fluid Minimal Borderless Transport Controls (zero gray boxes + solid pure white play circle)
        FrameLayout modeBtn = new FrameLayout(this);
        immModeIcon = new UiKit.IconView(this, UiKit.IconView.LOOP, 0xCCFFFFFF);
        modeBtn.addView(immModeIcon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        UiKit.attachBounce(modeBtn);
        modeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.cyclePlayMode();
            }
        });

        FrameLayout prevBtn = new FrameLayout(this);
        UiKit.IconView immPrevIco = new UiKit.IconView(this, UiKit.IconView.PREV, Color.WHITE);
        prevBtn.addView(immPrevIco, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        UiKit.attachBounce(prevBtn);
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.prev();
            }
        });

        // Pure-White Solid Play/Pause Circle
        FrameLayout playBtn = new FrameLayout(this);
        playBtn.setBackground(UiKit.roundedBg(Color.WHITE, dp(99), 0, 0));
        playBtn.setElevation(dp(10));
        immPlayIcon = new UiKit.IconView(this, UiKit.IconView.PLAY, 0xFF111216);
        playBtn.addView(immPlayIcon, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        UiKit.attachBounce(playBtn);
        playBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.togglePlay();
            }
        });

        FrameLayout nextBtn = new FrameLayout(this);
        UiKit.IconView immNextIco = new UiKit.IconView(this, UiKit.IconView.NEXT, Color.WHITE);
        nextBtn.addView(immNextIco, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        UiKit.attachBounce(nextBtn);
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.next();
            }
        });

        FrameLayout listBtn = new FrameLayout(this);
        UiKit.IconView immQueueIco = new UiKit.IconView(this, UiKit.IconView.QUEUE, 0xCCFFFFFF);
        listBtn.addView(immQueueIco, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        UiKit.attachBounce(listBtn);
        listBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showQueueDialog(); }
        });

        immCtrlRow.addView(wrapWeightedControlCell(modeBtn, dp(48)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        immCtrlRow.addView(wrapWeightedControlCell(prevBtn, dp(54)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        immCtrlRow.addView(wrapWeightedControlCell(playBtn, dp(66)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.32f));
        immCtrlRow.addView(wrapWeightedControlCell(nextBtn, dp(54)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        immCtrlRow.addView(wrapWeightedControlCell(listBtn, dp(48)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        applyImmersiveLayoutMode(isImmersiveTwoColumn());
        return wrap;
    }

    private void detachFromParent(View v) {
        if (v != null && v.getParent() instanceof ViewGroup) {
            ((ViewGroup) v.getParent()).removeView(v);
        }
    }

    private void updateImmersivePadding() {
        if (immRootBox == null) return;
        boolean wide = getScreenWidthDp() >= 600;
        int baseH = dp(immTwoColActive ? 28 : (wide ? 36 : 18));
        int baseTop = dp(10);
        int baseBot = dp(18);
        immRootBox.setPadding(
                baseH + immInsetLeft,
                baseTop + immInsetTop,
                baseH + immInsetRight,
                baseBot + immInsetBottom
        );
    }

    /**
     * Dynamically switches the Immersive Player between:
     * - Two-column landscape layout (Tablet/Wide landscape): Left = Vinyl + Audio Badge + Tools + Seekbar + Controls | Right = Full-height Large Lyrics
     * - Single-column portrait layout (Phone/Tablet portrait): Original 5-section vertical stack
     */
    private void applyImmersiveLayoutMode(boolean twoColumn) {
        if (immRootBox == null) return;
        String pStyle = store != null ? store.getPlayerStyle() : LocalStore.PLAYER_STYLE_VINYL;
        boolean pureLyrics = LocalStore.PLAYER_STYLE_LYRICS.equals(pStyle);
        boolean bigCover = LocalStore.PLAYER_STYLE_COVER.equals(pStyle);
        boolean useTwoCol = twoColumn && !pureLyrics;

        immTwoColActive = useTwoCol;
        immRootBox.removeAllViews();
        immMiddleStage.removeAllViews();
        detachFromParent(immTopBar);
        detachFromParent(immChainWrap);
        detachFromParent(immMiddleStage);
        detachFromParent(immVinylContainer);
        detachFromParent(lyricView);
        detachFromParent(immBubbleScroll);
        detachFromParent(immMiniToolBar);
        detachFromParent(immProgRow);
        detachFromParent(immCtrlRow);

        updateImmersivePadding();
        if (vinylView != null) {
            vinylView.setVisibility((!pureLyrics && !bigCover) ? View.VISIBLE : View.GONE);
        }
        if (immBigCoverIv != null) {
            immBigCoverIv.setVisibility(bigCover ? View.VISIBLE : View.GONE);
        }
        if (immVinylContainer != null) {
            immVinylContainer.setVisibility(pureLyrics ? View.GONE : View.VISIBLE);
        }
        if (lyricView != null) {
            lyricView.setLargeScreenMode(useTwoCol || pureLyrics);
        }

        // Top Header Bar always spans top
        immRootBox.addView(immTopBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        if (useTwoCol) {
            LinearLayout splitBody = new LinearLayout(this);
            splitBody.setOrientation(LinearLayout.HORIZONTAL);
            splitBody.setClipChildren(false);
            splitBody.setClipToPadding(false);
            LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            sbLp.topMargin = dp(6);
            immRootBox.addView(splitBody, sbLp);

            // LEFT PANE: Large Vinyl + Audio Chain Badge + Compact Tools + SeekBar + Transport Controls
            LinearLayout leftCol = new LinearLayout(this);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.setGravity(Gravity.CENTER_HORIZONTAL);
            leftCol.setClipChildren(false);
            leftCol.setClipToPadding(false);
            leftCol.setPadding(0, 0, dp(22), 0);

            LinearLayout.LayoutParams vcLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            vcLp.bottomMargin = dp(8);
            leftCol.addView(immVinylContainer, vcLp);

            LinearLayout.LayoutParams cwLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(24));
            cwLp.bottomMargin = dp(10);
            leftCol.addView(immChainWrap, cwLp);

            leftCol.addView(immMiniToolBar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            prLp.topMargin = dp(2);
            leftCol.addView(immProgRow, prLp);

            immCtrlRow.setPadding(dp(4), dp(10), dp(4), dp(2));
            leftCol.addView(immCtrlRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            splitBody.addView(leftCol, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 0.46f));

            // Subtle vertical divider between left turntable stage and right lyrics pane
            View vDiv = new View(this);
            vDiv.setBackgroundColor(0x16FFFFFF);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT);
            dLp.topMargin = dp(18);
            dLp.bottomMargin = dp(18);
            splitBody.addView(vDiv, dLp);

            // RIGHT PANE: Full-height large synced scrolling lyrics + collapsible calibration tools
            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.setPadding(dp(22), 0, 0, 0);

            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            rightCol.addView(lyricView, lLp);

            LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bsLp.topMargin = dp(6);
            rightCol.addView(immBubbleScroll, bsLp);

            splitBody.addView(rightCol, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 0.54f));
        } else {
            // Original 5-section vertical stack (zero regression on phone portrait!)
            LinearLayout.LayoutParams cwLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(24));
            cwLp.topMargin = dp(2);
            cwLp.bottomMargin = dp(2);
            immRootBox.addView(immChainWrap, cwLp);

            if (!pureLyrics) {
                int initVinylH = getScreenWidthDp() >= 600
                        ? dp(320)
                        : Math.round(getResources().getDisplayMetrics().widthPixels * 0.74f) + dp(20);
                LinearLayout.LayoutParams vcLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, initVinylH);
                vcLp.bottomMargin = dp(8);
                immMiddleStage.addView(immVinylContainer, vcLp);
            }

            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            lLp.topMargin = pureLyrics ? dp(10) : 0;
            lLp.bottomMargin = dp(6);
            immMiddleStage.addView(lyricView, lLp);

            immRootBox.addView(immMiddleStage, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bsLp.bottomMargin = dp(6);
            immRootBox.addView(immBubbleScroll, bsLp);

            immRootBox.addView(immMiniToolBar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            immRootBox.addView(immProgRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            immCtrlRow.setPadding(dp(4), dp(14), dp(4), dp(6));
            immRootBox.addView(immCtrlRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void openImmersiveAnimated() {
        if (immVisible) return;
        immVisible = true;
        immersiveOverlay.animate().cancel();
        immersiveOverlay.setVisibility(View.VISIBLE);
        immersiveOverlay.setAlpha(0f);
        immersiveOverlay.setTranslationY(dp(110));
        immersiveOverlay.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(260)
                .setInterpolator(new DecelerateInterpolator(2.0f))
                .withLayer()
                .setListener(null)
                .start();
    }

    private void closeImmersiveAnimated() {
        if (!immVisible) return;
        immVisible = false;
        immersiveOverlay.animate().cancel();
        immersiveOverlay.animate()
                .alpha(0f)
                .translationY(dp(96))
                .setDuration(210)
                .setInterpolator(new AccelerateInterpolator(1.6f))
                .withLayer()
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (!immVisible) {
                            immersiveOverlay.setVisibility(View.GONE);
                        }
                    }
                })
                .start();
    }

    private void reloadLibrary() {
        library = store.loadLibrary();
        for (Models.Track t : library.tracks) {
            LibraryEngine.enrichTrackFallbacks(t);
        }
        refreshHeaderTransferBadge();
        rebuildLibraryHome();
        rebuildPlaylistsHome();
        applyFilter();
        MusicService svc = MusicService.getInstance();
        if (svc != null && !library.tracks.isEmpty()) {
            svc.setQueueIfEmpty(library.tracks);
            svc.syncMetadataFromLibrary(library.tracks);
        }
    }

    private static List<String> splitArtistNames(String raw) {
        List<String> out = new ArrayList<>();
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            out.add("未知歌手");
            return out;
        }
        boolean hasCjk = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) { hasCjk = true; break; }
        }
        String regex = hasCjk
                ? "\\s*(?:、|;|；|/|\\s+&\\s+|\\s+feat\\.?\\s+|\\s+ft\\.?\\s+)\\s*"
                : "\\s*(?:、|;|；|\\s+/\\s+|\\s+&\\s+|\\s+feat\\.?\\s+|\\s+ft\\.?\\s+)\\s*";
        String[] parts = s.split(regex);
        Set<String> seen = new LinkedHashSet<>();
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) seen.add(t);
        }
        if (seen.isEmpty()) out.add(s);
        else out.addAll(seen);
        return out;
    }

    private static class CategoryItem {
        final String name;
        final String sub;
        final String coverPath;
        final int count;
        final boolean isArtist;
        String filterValue = "";
        String editionBadge = "";
        String path = "";
        boolean isFolder = false;
        boolean isDirectBucket = false;
        boolean hasSubdirs = false;

        CategoryItem(String name, String sub, String coverPath, int count, boolean isArtist) {
            this.name = name;
            this.sub = sub;
            this.coverPath = coverPath;
            this.count = count;
            this.isArtist = isArtist;
        }
    }

    private List<CategoryItem> buildArtistsList(String queryLower) {
        Map<String, List<Models.Track>> byArtist = new LinkedHashMap<>();
        Map<String, String> displayNames = new LinkedHashMap<>();
        for (Models.Track t : library.tracks) {
            for (String a : splitArtistNames(t.artist)) {
                String key = a.toLowerCase(Locale.ROOT);
                if (!byArtist.containsKey(key)) {
                    byArtist.put(key, new ArrayList<Models.Track>());
                    displayNames.put(key, a);
                }
                byArtist.get(key).add(t);
            }
        }
        List<CategoryItem> res = new ArrayList<>();
        for (Map.Entry<String, List<Models.Track>> e : byArtist.entrySet()) {
            String name = displayNames.get(e.getKey());
            if (!queryLower.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(queryLower)) continue;
            List<Models.Track> list = e.getValue();
            String cov = null;
            Set<String> albs = new LinkedHashSet<>();
            for (Models.Track t : list) {
                if (cov == null && t.localCoverPath != null && !t.localCoverPath.isEmpty()) cov = t.localCoverPath;
                if (t.album != null && !t.album.trim().isEmpty()) albs.add(t.album.trim());
            }
            String sub = albs.isEmpty() ? (list.size() + " 首歌曲") : (list.size() + " 首 · " + albs.size() + " 专辑");
            CategoryItem it = new CategoryItem(name, sub, cov, list.size(), true);
            it.filterValue = "artist:" + name;
            res.add(it);
        }
        Collections.sort(res, new Comparator<CategoryItem>() {
            @Override public int compare(CategoryItem a, CategoryItem b) {
                char ia = LibraryEngine.getSortInitial(a.name);
                char ib = LibraryEngine.getSortInitial(b.name);
                if (ia != ib) return Character.compare(ia, ib);
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return res;
    }

    private List<CategoryItem> buildAlbumArtistsList(String queryLower) {
        Map<String, List<Models.Track>> byAA = new LinkedHashMap<>();
        Map<String, String> displayNames = new LinkedHashMap<>();
        for (Models.Track t : library.tracks) {
            String aa = LibraryEngine.getEffectiveAlbumArtist(t);
            String key = aa.toLowerCase(Locale.ROOT);
            if (!byAA.containsKey(key)) {
                byAA.put(key, new ArrayList<Models.Track>());
                displayNames.put(key, aa);
            }
            byAA.get(key).add(t);
        }
        List<CategoryItem> res = new ArrayList<>();
        for (Map.Entry<String, List<Models.Track>> e : byAA.entrySet()) {
            String name = displayNames.get(e.getKey());
            if (!queryLower.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(queryLower)) continue;
            List<Models.Track> list = e.getValue();
            String cov = null;
            Set<String> albs = new LinkedHashSet<>();
            for (Models.Track t : list) {
                if (cov == null && t.localCoverPath != null && !t.localCoverPath.isEmpty()) cov = t.localCoverPath;
                albs.add(LibraryEngine.getEffectiveAlbumName(t));
            }
            String sub = albs.size() + " 张专辑 · " + list.size() + " 首";
            CategoryItem it = new CategoryItem(name, sub, cov, list.size(), true);
            it.filterValue = "albartist:" + name;
            res.add(it);
        }
        Collections.sort(res, new Comparator<CategoryItem>() {
            @Override public int compare(CategoryItem a, CategoryItem b) {
                char ia = LibraryEngine.getSortInitial(a.name);
                char ib = LibraryEngine.getSortInitial(b.name);
                if (ia != ib) return Character.compare(ia, ib);
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return res;
    }

    private List<CategoryItem> buildAlbumsList(String queryLower) {
        List<LibraryEngine.AlbumGroup> groups = LibraryEngine.buildAlbumGroups(library.tracks, queryLower);
        albumGroupIndex.clear();
        List<CategoryItem> res = new ArrayList<>();
        for (LibraryEngine.AlbumGroup grp : groups) {
            albumGroupIndex.put(grp.groupKey, grp);
            String sub = grp.albumArtist + " · " + grp.tracks.size() + " 首";
            CategoryItem it = new CategoryItem(grp.albumName, sub, grp.coverPath, grp.tracks.size(), false);
            it.filterValue = "albumgrp:" + grp.groupKey;
            StringBuilder badge = new StringBuilder();
            if (grp.editionLabel != null && !grp.editionLabel.isEmpty()) badge.append(grp.editionLabel);
            if (grp.hasMultiDisc) {
                if (badge.length() > 0) badge.append(" · ");
                badge.append("多碟");
            }
            it.editionBadge = badge.toString();
            res.add(it);
        }
        return res;
    }

    private List<CategoryItem> buildFlatFoldersList(String queryLower) {
        List<LibraryEngine.FlatFolder> flats = LibraryEngine.buildFlatFolders(library.tracks, queryLower);
        List<CategoryItem> res = new ArrayList<>();
        for (LibraryEngine.FlatFolder ff : flats) {
            CategoryItem it = new CategoryItem(ff.displayName, ff.tracks.size() + " 首歌曲", ff.coverPath, ff.tracks.size(), false);
            it.path = ff.dirPath;
            it.isFolder = true;
            it.isDirectBucket = true;
            if (!ff.dirPath.isEmpty() && !ff.dirPath.equals(ff.displayName)) {
                it.editionBadge = ff.dirPath.replace("/", " / ");
            }
            res.add(it);
        }
        return res;
    }

    private List<CategoryItem> buildYearsList(String queryLower) {
        Map<Integer, List<Models.Track>> byYear = new LinkedHashMap<>();
        for (Models.Track t : library.tracks) {
            int y = t.year > 0 ? t.year : 0;
            List<Models.Track> list = byYear.get(y);
            if (list == null) {
                list = new ArrayList<>();
                byYear.put(y, list);
            }
            list.add(t);
        }
        List<Integer> yrs = new ArrayList<>(byYear.keySet());
        Collections.sort(yrs, new Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                if (a == 0) return 1;
                if (b == 0) return -1;
                return Integer.compare(b, a);
            }
        });
        List<CategoryItem> res = new ArrayList<>();
        for (Integer y : yrs) {
            String name = y > 0 ? String.valueOf(y) : "未知年份";
            if (!queryLower.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(queryLower)) continue;
            List<Models.Track> list = byYear.get(y);
            String cov = null;
            for (Models.Track t : list) {
                if (t.localCoverPath != null && !t.localCoverPath.isEmpty()) { cov = t.localCoverPath; break; }
            }
            CategoryItem it = new CategoryItem(name, list.size() + " 首歌曲", cov, list.size(), false);
            it.filterValue = "year:" + y;
            res.add(it);
        }
        return res;
    }

    private List<CategoryItem> buildGenresList(String queryLower) {
        Map<String, List<Models.Track>> byGenre = new LinkedHashMap<>();
        Map<String, String> disp = new LinkedHashMap<>();
        for (Models.Track t : library.tracks) {
            String g = (t.genre == null || t.genre.trim().isEmpty()) ? "未分类流派" : t.genre.trim();
            String k = g.toLowerCase(Locale.ROOT);
            if (!byGenre.containsKey(k)) {
                byGenre.put(k, new ArrayList<Models.Track>());
                disp.put(k, g);
            }
            byGenre.get(k).add(t);
        }
        List<CategoryItem> res = new ArrayList<>();
        for (Map.Entry<String, List<Models.Track>> e : byGenre.entrySet()) {
            String name = disp.get(e.getKey());
            if (!queryLower.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(queryLower)) continue;
            List<Models.Track> list = e.getValue();
            String cov = null;
            for (Models.Track t : list) {
                if (t.localCoverPath != null && !t.localCoverPath.isEmpty()) { cov = t.localCoverPath; break; }
            }
            CategoryItem it = new CategoryItem(name, list.size() + " 首歌曲", cov, list.size(), false);
            it.filterValue = "genre:" + name;
            res.add(it);
        }
        Collections.sort(res, new Comparator<CategoryItem>() {
            @Override public int compare(CategoryItem a, CategoryItem b) {
                return Integer.compare(b.count, a.count);
            }
        });
        return res;
    }

    private class SwipeContentHost extends FrameLayout {
        private float downX = 0f;
        private float downY = 0f;
        private boolean swiping = false;
        private boolean trackable = false;

        SwipeContentHost() {
            super(MainActivity.this);
        }

        private View getActiveContentView() {
            if (categoryGridView != null && categoryGridView.getVisibility() == View.VISIBLE) return categoryGridView;
            if (trackListView != null && trackListView.getVisibility() == View.VISIBLE) return trackListView;
            return null;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (immVisible || library.tracks.isEmpty()) return false;
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    swiping = false;
                    // Avoid fighting Android edge-back gesture or floating mini player dock
                    trackable = (downX > dp(24) && downX < getWidth() - dp(24) && downY < getHeight() - dp(86));
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (!trackable) return false;
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (Math.abs(dx) > dp(26) && Math.abs(dx) > Math.abs(dy) * 1.45f) {
                        swiping = true;
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    swiping = false;
                    trackable = false;
                    return false;
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!swiping) return super.onTouchEvent(ev);
            View target = getActiveContentView();
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    float dx = ev.getX() - downX;
                    if (target != null) {
                        target.setTranslationX(dx * 0.28f);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float totalDx = ev.getX() - downX;
                    swiping = false;
                    trackable = false;
                    if (target != null) {
                        target.animate().translationX(0f).setDuration(140).start();
                    }
                    if (ev.getActionMasked() == MotionEvent.ACTION_UP && Math.abs(totalDx) >= dp(54)) {
                        if (totalDx > 0 && handleBrowseBack()) {
                            animateContentSlideIn(-1);
                        }
                    }
                    return true;
            }
            return true;
        }
    }

    private void switchBrowseModeBySwipe(int delta) {
        // Swipe right handles pop-back smoothly via handleBrowseBack().
    }

    private void navigateToCategory(String mode) {
        exitMultiSelect();
        browseMode = mode;
        activeFilter = "all_songs".equals(mode) ? "all" : "";
        folderBrowsePath = "";
        syncBottomTabHighlight();
        applyFilter();
        animateContentSlideIn(1);
    }

    private void openAllSongsTab() {
        exitMultiSelect();
        browseMode = "all_songs";
        activeFilter = "all";
        folderBrowsePath = "";
        setActiveBottomTab(0);
        applyFilter();
    }

    private void returnToLibraryHome() {
        exitMultiSelect();
        browseMode = "home";
        activeFilter = "";
        folderBrowsePath = "";
        setActiveBottomTab(1);
        rebuildLibraryHome();
        applyFilter();
    }

    private void syncBottomTabHighlight() {
        setActiveBottomTab("all_songs".equals(browseMode) ? 0 : 1);
    }

    private FrameLayout wrapWeightedControlCell(View btn, int sizePx) {
        FrameLayout cell = new FrameLayout(this);
        cell.setClipChildren(false);
        cell.setClipToPadding(false);
        cell.addView(btn, new FrameLayout.LayoutParams(sizePx, sizePx, Gravity.CENTER));
        return cell;
    }

    private void animateContentSlideIn(int direction) {
        View v = (categoryGridView != null && categoryGridView.getVisibility() == View.VISIBLE)
                ? categoryGridView
                : trackListView;
        if (v == null) return;
        v.animate().cancel();
        v.setTranslationX(direction >= 0 ? dp(48) : -dp(48));
        v.setAlpha(0.35f);
        v.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(190)
                .setInterpolator(new DecelerateInterpolator(2f))
                .start();
    }

    private static String dirOfTrack(Models.Track t) {
        String rp = t.relativePath == null ? "" : t.relativePath;
        int i = rp.lastIndexOf('/');
        return i > 0 ? rp.substring(0, i) : "";
    }

    private static String firstSegment(String path) {
        int i = path.indexOf('/');
        return i >= 0 ? path.substring(0, i) : path;
    }

    private Map<String, Integer> directCountByDir() {
        Map<String, Integer> cnt = new LinkedHashMap<>();
        for (Models.Track t : library.tracks) {
            String d = dirOfTrack(t);
            Integer c = cnt.get(d);
            cnt.put(d, c == null ? 1 : c + 1);
        }
        return cnt;
    }

    private Set<String> childDirsOf(Set<String> dirs, String cur) {
        Set<String> kids = new LinkedHashSet<>();
        for (String d : dirs) {
            if (d.isEmpty()) continue;
            if (cur.isEmpty()) {
                kids.add(firstSegment(d));
            } else if (d.startsWith(cur + "/")) {
                kids.add(cur + "/" + firstSegment(d.substring(cur.length() + 1)));
            }
        }
        return kids;
    }

    private int topLevelFolderCount() {
        return childDirsOf(directCountByDir().keySet(), "").size();
    }

    /** Auto-descend through a lone top-level folder (e.g. the picked root) that holds no tracks itself. */
    private void normalizeFolderPath() {
        if (!folderBrowsePath.isEmpty()) return;
        Map<String, Integer> cnt = directCountByDir();
        for (int guard = 0; guard < 32; guard++) {
            Set<String> kids = childDirsOf(cnt.keySet(), folderBrowsePath);
            boolean hasDirect = cnt.containsKey(folderBrowsePath);
            if (kids.size() == 1 && !hasDirect) {
                folderBrowsePath = kids.iterator().next();
            } else {
                break;
            }
        }
    }

    private boolean canPopFolderLevel() {
        return !folderBrowsePath.isEmpty() && (folderBrowsePath.contains("/") || topLevelFolderCount() > 1);
    }

    private boolean handleBrowseBack() {
        if (multiSelectMode) {
            exitMultiSelect();
            return true;
        }
        if ("all_songs".equals(browseMode) || "home".equals(browseMode)) {
            if (!searchQuery.isEmpty() && topSearchEt != null) {
                topSearchEt.setText("");
                return true;
            }
            return false;
        }
        if (!activeFilter.isEmpty()) {
            // In tablet split-pane playlists mode, Back returns directly to Library Home instead of re-auto-selecting
            if ("playlists".equals(browseMode) && isSplitMasterDetail()) {
                returnToLibraryHome();
                return true;
            }
            activeFilter = "";
            if ("playlists".equals(browseMode)) rebuildPlaylistsHome();
            applyFilter();
            return true;
        }
        if ("folder_tree".equals(browseMode) && canPopFolderLevel()) {
            int i = folderBrowsePath.lastIndexOf('/');
            folderBrowsePath = i > 0 ? folderBrowsePath.substring(0, i) : "";
            applyFilter();
            return true;
        }
        returnToLibraryHome();
        return true;
    }

    private List<CategoryItem> buildFoldersList(String queryLower) {
        Map<String, Integer> direct = directCountByDir();
        Map<String, String> coverOfDir = new HashMap<>();
        for (Models.Track t : library.tracks) {
            if (t.localCoverPath != null && !t.localCoverPath.isEmpty()) {
                String d = dirOfTrack(t);
                if (!coverOfDir.containsKey(d)) coverOfDir.put(d, t.localCoverPath);
            }
        }
        List<CategoryItem> res = new ArrayList<>();
        Integer here = direct.get(folderBrowsePath);
        if (here != null && here > 0) {
            CategoryItem b = new CategoryItem(
                    folderBrowsePath.isEmpty() ? "未分类歌曲" : "本目录歌曲",
                    here + " 首", coverOfDir.get(folderBrowsePath), here, false);
            b.path = folderBrowsePath;
            b.isFolder = true;
            b.isDirectBucket = true;
            res.add(b);
        }
        List<CategoryItem> folderItems = new ArrayList<>();
        for (String child : childDirsOf(direct.keySet(), folderBrowsePath)) {
            int total = 0;
            boolean hasSub = false;
            String cov = null;
            for (Map.Entry<String, Integer> e : direct.entrySet()) {
                String d = e.getKey();
                if (d.equals(child) || d.startsWith(child + "/")) {
                    total += e.getValue();
                    if (!d.equals(child)) hasSub = true;
                    if (cov == null && coverOfDir.containsKey(d)) cov = coverOfDir.get(d);
                }
            }
            int slash = child.lastIndexOf('/');
            String name = slash >= 0 ? child.substring(slash + 1) : child;
            if (!queryLower.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(queryLower)) continue;
            CategoryItem it = new CategoryItem(name, total + " 首" + (hasSub ? " · 含子文件夹" : ""), cov, total, false);
            it.path = child;
            it.isFolder = true;
            it.hasSubdirs = hasSub;
            folderItems.add(it);
        }
        Collections.sort(folderItems, new Comparator<CategoryItem>() {
            @Override public int compare(CategoryItem a, CategoryItem b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        res.addAll(folderItems);
        return res;
    }

    private void requestRowLazyCover(Models.Track t) {
        if (t == null || !t.isLocalRef || t.lazyCoverTried) return;
        LocalImporter.requestLazyMeta(getApplicationContext(), store, t, false, new LocalImporter.LazyCallback() {
            @Override
            public void onLoaded(Models.Track loaded) {
                scheduleLazyRowRefresh();
            }
        });
    }

    private void scheduleLazyRowRefresh() {
        if (lazyRefreshPosted) return;
        lazyRefreshPosted = true;
        uiHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                lazyRefreshPosted = false;
                if (trackAdapter != null) trackAdapter.notifyDataSetChanged();
            }
        }, 350);
    }

    private void rebuildLibraryHome() {
        if (libraryHomeBox == null) return;
        libraryHomeBox.removeAllViews();

        Set<String> hidden = store.getHiddenCategories();
        int totalSongs = library.tracks.size();
        int flatFolderCnt = LibraryEngine.buildFlatFolders(library.tracks, "").size();
        int albumCnt = LibraryEngine.buildAlbumGroups(library.tracks, "").size();
        int artistCnt = buildArtistsList("").size();
        int albumArtistCnt = buildAlbumArtistsList("").size();
        int playlistTotalCnt = library.playlists.size() + 3; // 3 smart playlists + user playlists
        int yearCnt = buildYearsList("").size();
        int genreCnt = buildGenresList("").size();

        // Subtle Poweramp-style header line
        LinearLayout topHeader = new LinearLayout(this);
        topHeader.setOrientation(LinearLayout.HORIZONTAL);
        topHeader.setGravity(Gravity.CENTER_VERTICAL);
        topHeader.setPadding(dp(4), dp(2), dp(4), dp(8));

        TextView libTitle = new TextView(this);
        libTitle.setText("媒体库");
        libTitle.setTextColor(0xFF94A3B8);
        libTitle.setTextSize(12.5f);
        libTitle.setTypeface(Typeface.DEFAULT_BOLD);
        topHeader.addView(libTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView customBtn = new TextView(this);
        customBtn.setText("自定义分类");
        customBtn.setTextColor(0xFF7B859E);
        customBtn.setTextSize(11.5f);
        customBtn.setPadding(dp(8), dp(3), dp(4), dp(3));
        customBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                HomeSheets.showCategoryVisibilityDialog(MainActivity.this, store, createSettingsHost());
            }
        });
        topHeader.addView(customBtn);
        libraryHomeBox.addView(topHeader);

        List<View> catCards = new ArrayList<>();
        if (!hidden.contains("all_songs")) {
            catCards.add(makePowerampCategoryRow(
                    UiKit.IconView.MUSIC, 0xFFFF6B6B, 0x26EC4141,
                    "全部歌曲", "按首字母快查 · 长按多选", totalSongs,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { navigateToCategory("all_songs"); }
                    }));
        }
        if (!hidden.contains("flat_folders")) {
            catCards.add(makePowerampCategoryRow(
                    UiKit.IconView.FOLDER, 0xFFFBBF24, 0x24F59E0B,
                    "文件夹", "按音乐文件夹卡片浏览", flatFolderCnt,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { navigateToCategory("flat_folders"); }
                    }));
        }
        if (!hidden.contains("folder_tree")) {
            catCards.add(makePowerampCategoryRow(
                    UiKit.IconView.FOLDER_TREE, 0xFF2DD4BF, 0x2214B8A6,
                    "分层文件夹", "按手机原始目录逐级浏览", flatFolderCnt,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { navigateToCategory("folder_tree"); }
                    }));
        }
        if (!hidden.contains("albums")) {
            catCards.add(makePowerampCategoryRow(
                    UiKit.IconView.DISC, 0xFF818CF8, 0x246366F1,
                    "专辑", "按专辑归类 · 自动区分多碟", albumCnt,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { navigateToCategory("albums"); }
                    }));
        }
        if (!hidden.contains("artists")) {
            catCards.add(makePowerampCategoryRow(
                    UiKit.IconView.ARTIST, 0xFFF472B6, 0x24EC4899,
                    "歌手", "按演唱歌手分类浏览", artistCnt,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { navigateToCategory("artists"); }
                    }));
        }
        if (!hidden.contains("album_artists")) {
            catCards.add(makePowerampCategoryRow(
                    UiKit.IconView.ALBUM_ARTIST, 0xFFC084FC, 0x24A855F7,
                    "专辑歌手", "按专辑主创聚合整张专辑", albumArtistCnt,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { navigateToCategory("album_artists"); }
                    }));
        }
        if (!hidden.contains("playlists")) {
            catCards.add(makePowerampCategoryRow(
                    UiKit.IconView.QUEUE, 0xFF34D399, 0x2210B981,
                    "歌单", "我喜欢、最近播放与自建歌单", playlistTotalCnt,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            rebuildPlaylistsHome();
                            navigateToCategory("playlists");
                        }
                    }));
        }

        if (isWideNavLayout() && catCards.size() > 1) {
            for (int i = 0; i < catCards.size(); i += 2) {
                LinearLayout pair = new LinearLayout(this);
                pair.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lpLeft.rightMargin = dp(10);
                pair.addView(catCards.get(i), lpLeft);
                if (i + 1 < catCards.size()) {
                    pair.addView(catCards.get(i + 1), new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                } else {
                    pair.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
                }
                libraryHomeBox.addView(pair, catRowLp());
            }
        } else {
            for (View card : catCards) {
                libraryHomeBox.addView(card, catRowLp());
            }
        }
        if (!hidden.contains("years_genres")) {
            View ygHeader = makePowerampCategoryRow(
                    UiKit.IconView.CALENDAR, 0xFF38BDF8, 0x220EA5E9,
                    "年份 / 流派", yearsGenresExpanded ? "点击收起更多分类" : "点击展开按发行年份或流派浏览",
                    yearCnt + genreCnt,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            yearsGenresExpanded = !yearsGenresExpanded;
                            rebuildLibraryHome();
                        }
                    });
            libraryHomeBox.addView(ygHeader, catRowLp());

            if (yearsGenresExpanded) {
                LinearLayout subWrap = new LinearLayout(this);
                subWrap.setOrientation(LinearLayout.VERTICAL);
                subWrap.setPadding(dp(18), 0, 0, dp(4));

                subWrap.addView(makePowerampCategoryRow(
                        UiKit.IconView.CALENDAR, 0xFF60A5FA, 0x223B82F6,
                        "年份", "按专辑发行年份归类", yearCnt,
                        new View.OnClickListener() {
                            @Override public void onClick(View v) { navigateToCategory("years"); }
                        }), catRowLp());

                subWrap.addView(makePowerampCategoryRow(
                        UiKit.IconView.TAG, 0xFFFB923C, 0x22F97316,
                        "流派", "按音乐风格流派归类", genreCnt,
                        new View.OnClickListener() {
                            @Override public void onClick(View v) { navigateToCategory("genres"); }
                        }), catRowLp());
                libraryHomeBox.addView(subWrap);
            }
        }
        AppI18n.applyTree(libraryHomeBox);
    }

    private LinearLayout.LayoutParams catRowLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        return lp;
    }

    private View makePowerampCategoryRow(
            int iconType,
            int iconTint,
            int orbFill,
            String title,
            String subtitle,
            int count,
            View.OnClickListener onClick
    ) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(13), dp(11), dp(13), dp(11));
        row.setBackground(UiKit.roundedBg(0xD8151924, dp(16), 0x1AFFFFFF, dp(1)));
        UiKit.attachBounce(row);
        row.setOnClickListener(onClick);

        FrameLayout orb = new FrameLayout(this);
        orb.setBackground(UiKit.roundedBg(orbFill, dp(99), (iconTint & 0x00FFFFFF) | 0x44000000, dp(1)));
        UiKit.IconView ico = new UiKit.IconView(this, iconType, iconTint);
        orb.addView(ico, new FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER));
        LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        oLp.rightMargin = dp(13);
        row.addView(orb, oLp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView tTv = new TextView(this);
        tTv.setText(title);
        tTv.setTextColor(Color.WHITE);
        tTv.setTextSize(15f);
        tTv.setTypeface(Typeface.DEFAULT_BOLD);
        tTv.setSingleLine(true);

        TextView sTv = new TextView(this);
        sTv.setText(subtitle);
        sTv.setTextColor(0xFF838CA4);
        sTv.setTextSize(11.5f);
        sTv.setSingleLine(true);
        sTv.setEllipsize(TextUtils.TruncateAt.END);
        sTv.setPadding(0, dp(2), 0, 0);

        col.addView(tTv);
        col.addView(sTv);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView cntTv = new TextView(this);
        cntTv.setText(String.valueOf(count));
        cntTv.setTextColor(0xFFB4BCD2);
        cntTv.setTextSize(13f);
        cntTv.setTypeface(Typeface.DEFAULT_BOLD);
        cntTv.setPadding(dp(8), 0, dp(6), 0);
        row.addView(cntTv);

        TextView chev = new TextView(this);
        chev.setText("›");
        chev.setTextColor(0xFF5D657A);
        chev.setTextSize(20f);
        row.addView(chev);

        return row;
    }

    private void rebuildPlaylistsHome() {
        if (playlistsHomeBox == null) return;
        playlistsHomeBox.removeAllViews();

        TextView smartHead = new TextView(this);
        smartHead.setText("智能歌单");
        smartHead.setTextColor(0xFF94A3B8);
        smartHead.setTextSize(12f);
        smartHead.setTypeface(Typeface.DEFAULT_BOLD);
        smartHead.setPadding(dp(4), dp(2), dp(4), dp(8));
        playlistsHomeBox.addView(smartHead);

        int likedCnt = LibraryEngine.getSmartPlaylistTracks(library.tracks, "liked").size();
        int recentAddCnt = LibraryEngine.getSmartPlaylistTracks(library.tracks, "recent_added").size();
        int recentPlayCnt = LibraryEngine.getSmartPlaylistTracks(library.tracks, "recent_played").size();

        playlistsHomeBox.addView(makePowerampCategoryRow(
                UiKit.IconView.HEART_FILLED, 0xFFFF5A5A, 0x28EC4141,
                "我喜欢", "收藏喜爱的歌曲", likedCnt,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        activeFilter = "smart:liked";
                        if (isSplitMasterDetail()) rebuildPlaylistsHome();
                        applyFilter();
                    }
                }), catRowLp());

        playlistsHomeBox.addView(makePowerampCategoryRow(
                UiKit.IconView.PLUS, 0xFF34D399, 0x2410B981,
                "最近添加", "最近导入的 100 首歌曲", recentAddCnt,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        activeFilter = "smart:recent_added";
                        if (isSplitMasterDetail()) rebuildPlaylistsHome();
                        applyFilter();
                    }
                }), catRowLp());

        playlistsHomeBox.addView(makePowerampCategoryRow(
                UiKit.IconView.CLOCK, 0xFF60A5FA, 0x243B82F6,
                "最近播放", "最近听过的 100 首歌曲", recentPlayCnt,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        activeFilter = "smart:recent_played";
                        if (isSplitMasterDetail()) rebuildPlaylistsHome();
                        applyFilter();
                    }
                }), catRowLp());

        // Action strip: New Playlist | Import Playlist
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = dp(6);
        arLp.bottomMargin = dp(12);

        View newPlBtn = makeCompactVectorPill(UiKit.IconView.PLUS, "新建歌单", 0xFF1F273B, 0xFF181E2E, 0x33FFFFFF, Color.WHITE);
        newPlBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showCreatePlaylistDialog(); }
        });
        View importM3uBtn = makeCompactVectorPill(UiKit.IconView.FOLDER, "导入歌单文件", 0x243B82F6, 0x1A2563EB, 0x4460A5FA, 0xFF93C5FD);
        importM3uBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchImportM3uPicker(); }
        });

        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b1.rightMargin = dp(8);
        actRow.addView(newPlBtn, b1);
        actRow.addView(importM3uBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
        playlistsHomeBox.addView(actRow, arLp);

        TextView userHead = new TextView(this);
        userHead.setText("我的歌单与文件夹歌单 (" + library.playlists.size() + ")");
        userHead.setTextColor(0xFF94A3B8);
        userHead.setTextSize(12f);
        userHead.setTypeface(Typeface.DEFAULT_BOLD);
        userHead.setPadding(dp(4), 0, dp(4), dp(8));
        playlistsHomeBox.addView(userHead);

        List<Models.Playlist> ordered = new ArrayList<>();
        List<Models.Playlist> empty = new ArrayList<>();
        for (Models.Playlist p : library.playlists) {
            if (countPlaylistTracks(p.id) > 0) ordered.add(p);
            else empty.add(p);
        }
        ordered.addAll(empty);

        for (final Models.Playlist p : ordered) {
            int cnt = countPlaylistTracks(p.id);
            String cov = findFirstCoverForFilter("pl", p.id);
            playlistsHomeBox.addView(makePlaylistListRow(p, cnt, cov), catRowLp());
        }
        AppI18n.applyTree(playlistsHomeBox);
    }

    private View makePlaylistListRow(final Models.Playlist pl, int count, String coverPath) {
        boolean isSelectedPl = ("pl:" + pl.id).equals(activeFilter) && isSplitMasterDetail();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(11), dp(10), dp(12), dp(10));
        row.setBackground(isSelectedPl
                ? UiKit.gradientBg(0x38EC4141, 0x1AEC4141, dp(16), GradientDrawable.Orientation.LEFT_RIGHT, 0x88FF6B6B, dp(1.2f))
                : UiKit.roundedBg(0xD8151924, dp(16), 0x18FFFFFF, dp(1)));
        UiKit.attachBounce(row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                activeFilter = "pl:" + pl.id;
                if (isSplitMasterDetail()) rebuildPlaylistsHome();
                applyFilter();
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showPlaylistToolsMenu(pl);
                return true;
            }
        });

        FrameLayout artWrap = new FrameLayout(this);
        artWrap.setBackground(UiKit.roundedBg(0xFF232736, dp(11), 0x22FFFFFF, dp(1)));
        artWrap.setClipToOutline(true);
        final UiKit.IconView ico = new UiKit.IconView(this, UiKit.IconView.MUSIC, 0xFFFF7A7A);
        artWrap.addView(ico, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artWrap.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (coverPath != null && !coverPath.isEmpty()) {
            CoverCacheManager ccm = CoverCacheManager.getInstance(this);
            final String covKey = CoverCacheManager.computePathKey(coverPath);
            Bitmap bmp = ccm.getFromMemory(covKey);
            if (bmp != null) {
                iv.setImageBitmap(bmp);
                ico.setVisibility(View.GONE);
            } else {
                iv.setTag(covKey);
                ccm.loadPathThumbAsync(coverPath, new CoverCacheManager.CoverCallback() {
                    @Override public void onCoverReady(String ck, Bitmap thumbBmp, String hdPath) {
                        if (ck.equals(iv.getTag()) && thumbBmp != null) {
                            iv.setImageBitmap(thumbBmp);
                            ico.setVisibility(View.GONE);
                        }
                    }
                });
            }
        }
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        aLp.rightMargin = dp(12);
        row.addView(artWrap, aLp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView tTv = new TextView(this);
        tTv.setText(pl.name);
        tTv.setTextColor(Color.WHITE);
        tTv.setTextSize(14.5f);
        tTv.setTypeface(Typeface.DEFAULT_BOLD);
        tTv.setSingleLine(true);
        tTv.setEllipsize(TextUtils.TruncateAt.END);

        TextView sTv = new TextView(this);
        sTv.setText(count + " 首歌曲 · 长按可去重/排序/导出 .m3u8");
        sTv.setTextColor(0xFF8C94AA);
        sTv.setTextSize(11.5f);
        sTv.setSingleLine(true);
        sTv.setPadding(0, dp(2), 0, 0);

        col.addView(tTv);
        col.addView(sTv);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView chev = new TextView(this);
        chev.setText("›");
        chev.setTextColor(0xFF5D657A);
        chev.setTextSize(20f);
        row.addView(chev);
        return row;
    }

    private class CategoryAdapter extends BaseAdapter {
        @Override public int getCount() { return visibleCategories.size(); }
        @Override public Object getItem(int pos) { return visibleCategories.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            CategoryItem item = visibleCategories.get(position);
            boolean isSelected = isCategoryItemActive(item);
            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(item.isArtist ? Gravity.CENTER_HORIZONTAL : Gravity.START);
            card.setPadding(dp(12), dp(13), dp(12), dp(12));
            card.setBackground(isSelected
                    ? UiKit.gradientBg(0x3AEC4141, 0x18EC4141, dp(18), GradientDrawable.Orientation.TL_BR, 0x88FF6B6B, dp(1.4f))
                    : UiKit.roundedBg(0xFF171A25, dp(18), 0x20FFFFFF, dp(1)));

            int artSize = item.isArtist ? dp(78) : dp(96);
            FrameLayout artWrap = new FrameLayout(MainActivity.this);
            artWrap.setBackground(UiKit.roundedBg(0xFF242838, item.isArtist ? dp(99) : dp(14), 0x28FFFFFF, dp(1)));
            if (item.isArtist) {
                artWrap.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View view, Outline outline) {
                        outline.setOval(0, 0, view.getWidth(), view.getHeight());
                    }
                });
            }
            artWrap.setClipToOutline(true);

            final ImageView iv = new ImageView(MainActivity.this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            final UiKit.IconView ico = new UiKit.IconView(MainActivity.this, UiKit.IconView.MUSIC, 0xFFFF7A7A);
            artWrap.addView(ico, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
            artWrap.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (item.coverPath != null && !item.coverPath.isEmpty()) {
                CoverCacheManager ccm = CoverCacheManager.getInstance(MainActivity.this);
                final String key = CoverCacheManager.computePathKey(item.coverPath);
                Bitmap bmp = ccm.getFromMemory(key);
                if (bmp != null) {
                    iv.setImageBitmap(bmp);
                    ico.setVisibility(View.GONE);
                } else {
                    iv.setTag(key);
                    iv.setImageDrawable(null);
                    ccm.loadPathThumbAsync(item.coverPath, new CoverCacheManager.CoverCallback() {
                        @Override
                        public void onCoverReady(String ck, Bitmap thumbBmp, String hdPath) {
                            if (ck.equals(iv.getTag()) && thumbBmp != null) {
                                iv.setImageBitmap(thumbBmp);
                                ico.setVisibility(View.GONE);
                            }
                        }
                    });
                }
            }
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(artSize, artSize);
            aLp.gravity = Gravity.CENTER_HORIZONTAL;
            aLp.bottomMargin = dp(9);
            card.addView(artWrap, aLp);

            TextView tTv = new TextView(MainActivity.this);
            tTv.setText(item.name);
            tTv.setTextColor(Color.WHITE);
            tTv.setTextSize(14f);
            tTv.setTypeface(Typeface.DEFAULT_BOLD);
            tTv.setSingleLine(true);
            tTv.setEllipsize(TextUtils.TruncateAt.END);
            tTv.setGravity(item.isArtist ? Gravity.CENTER : Gravity.START);

            TextView sTv = new TextView(MainActivity.this);
            sTv.setText(item.sub);
            sTv.setTextColor(0xFF8E96AD);
            sTv.setTextSize(11.5f);
            sTv.setSingleLine(true);
            sTv.setEllipsize(TextUtils.TruncateAt.END);
            sTv.setPadding(0, dp(3), 0, 0);
            sTv.setGravity(item.isArtist ? Gravity.CENTER : Gravity.START);

            card.addView(tTv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(sTv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (item.editionBadge != null && !item.editionBadge.isEmpty()) {
                TextView edTv = new TextView(MainActivity.this);
                edTv.setText(item.editionBadge);
                edTv.setTextColor(0xFF93C5FD);
                edTv.setTextSize(10.5f);
                edTv.setSingleLine(true);
                edTv.setEllipsize(TextUtils.TruncateAt.END);
                edTv.setPadding(0, dp(2), 0, 0);
                edTv.setGravity(item.isArtist ? Gravity.CENTER : Gravity.START);
                card.addView(edTv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            return card;
        }
    }

    private void refreshHeaderTransferBadge() {
        if (transferBannerCard == null || transferBannerTextTv == null || transferBannerPb == null) return;
        MusicService svc = MusicService.getInstance();
        if (svc != null && svc.isSyncRunning()) {
            transferBannerCard.setVisibility(View.VISIBLE);
            transferBannerCard.setBackground(UiKit.roundedBg(0xFF181E2E, dp(14), 0x4460A5FA, dp(1)));
            transferBannerTextTv.setText("后台同步中 " + svc.getSyncPercent() + "% · " + svc.getSyncStatus());
            transferBannerTextTv.setTextColor(0xFF93C5FD);
            transferBannerPb.setVisibility(View.VISIBLE);
            transferBannerPb.setProgress(svc.getSyncPercent());
            return;
        }
        if (svc != null && svc.isDriveUploadRunning()) {
            transferBannerCard.setVisibility(View.VISIBLE);
            transferBannerCard.setBackground(UiKit.roundedBg(0xFF152036, dp(14), 0x5560A5FA, dp(1)));
            String spd = svc.getDriveSpeedText();
            transferBannerTextTv.setText("☁ Google Drive " + svc.getDrivePercent() + "% · " + svc.getDriveCurrentFile()
                    + (spd != null && !spd.isEmpty() ? " (" + spd + ")" : ""));
            transferBannerTextTv.setTextColor(0xFF93C5FD);
            transferBannerPb.setVisibility(View.VISIBLE);
            transferBannerPb.setProgress(svc.getDrivePercent());
            return;
        }
        if (svc != null && svc.isUploadRunning()) {
            transferBannerCard.setVisibility(View.VISIBLE);
            transferBannerCard.setBackground(UiKit.roundedBg(0xFF231E14, dp(14), 0x55FBBF24, dp(1)));
            transferBannerTextTv.setText("后台上传中 " + svc.getUploadPercent() + "% · " + svc.getUploadStatus());
            transferBannerTextTv.setTextColor(0xFFFDE047);
            transferBannerPb.setVisibility(View.VISIBLE);
            transferBannerPb.setProgress(svc.getUploadPercent());
            return;
        }
        transferBannerPb.setVisibility(View.GONE);
    }

    @Override
    public void onTransferUpdated(boolean isUpload, boolean running, int percent, String status, String details, boolean hasChanges) {
        refreshHeaderTransferBadge();
        if (transferBannerCard != null && transferBannerTextTv != null && !running && status != null && !status.isEmpty()) {
            boolean isErr = status.contains("失败");
            transferBannerCard.setVisibility(View.VISIBLE);
            transferBannerCard.setBackground(UiKit.roundedBg(
                    isErr ? 0xFF2A161A : 0xFF13261F,
                    dp(14),
                    isErr ? 0x55F87171 : 0x5534D399,
                    dp(1)));
            transferBannerTextTv.setText(status);
            transferBannerTextTv.setTextColor(isErr ? 0xFFFCA5A5 : 0xFF6EE7B7);
            if (transferBannerPb != null) transferBannerPb.setVisibility(View.GONE);
        }
        if (!isUpload) {
            if (activeSyncPb != null) {
                activeSyncPb.setVisibility(View.VISIBLE);
                activeSyncPb.setProgress(percent);
            }
            if (activeSyncStatusTv != null) activeSyncStatusTv.setText(status);
            if (activeSyncStartBtn != null) activeSyncStartBtn.setEnabled(!running);
            if (activeSyncDiscoverBtn != null) activeSyncDiscoverBtn.setEnabled(!running);
            if (!running && hasChanges) {
                reloadLibrary();
            }
        } else {
            if (activeUploadPb != null) {
                activeUploadPb.setVisibility(View.VISIBLE);
                activeUploadPb.setProgress(percent);
            }
            if (activeUploadStatusTv != null) {
                activeUploadStatusTv.setVisibility(View.VISIBLE);
                activeUploadStatusTv.setText(status);
            }
            if (activeUploadPickBtn != null) activeUploadPickBtn.setEnabled(!running);
            if (activeUploadLogTv != null && details != null && !details.isEmpty()) {
                activeUploadLogTv.setText(details);
                activeUploadLogTv.setVisibility(View.VISIBLE);
            }
            if (activeUploadResyncBtn != null && !running && hasChanges) {
                activeUploadResyncBtn.setVisibility(View.VISIBLE);
            }
        }
    }

    private void rebuildPlaylistChips() {
        // Replaced by Poweramp-style libraryHomeScroll & playlistsHomeScroll
        rebuildPlaylistsHome();
    }

    private int countPlaylistTracks(int pid) {
        int c = 0;
        for (Models.Track t : library.tracks) {
            if (t.playlistIds.contains(pid)) c++;
        }
        return c;
    }

    private String findFirstCoverForFilter(String kind, int pid) {
        for (Models.Track t : library.tracks) {
            if (t.localCoverPath == null || t.localCoverPath.isEmpty()) continue;
            if ("all".equals(kind)) return t.localCoverPath;
            if ("liked".equals(kind) && t.liked) return t.localCoverPath;
            if ("pl".equals(kind) && t.playlistIds.contains(pid)) return t.localCoverPath;
        }
        return null;
    }

    private Models.Playlist findActiveUserPlaylist() {
        if (!activeFilter.startsWith("pl:")) return null;
        try {
            int pid = Integer.parseInt(activeFilter.substring(3));
            for (Models.Playlist p : library.playlists) {
                if (p.id == pid) return p;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private String getActiveFilterDisplayName() {
        if ("all".equals(activeFilter)) return "全部歌曲";
        if ("liked".equals(activeFilter) || "smart:liked".equals(activeFilter)) return "我喜欢";
        if ("smart:recent_added".equals(activeFilter)) return "最近添加";
        if ("smart:recent_played".equals(activeFilter)) return "最近播放";
        if (activeFilter.startsWith("dir:")) {
            String d = activeFilter.substring(4);
            int di = d.lastIndexOf('/');
            return d.isEmpty() ? "未分类歌曲" : (di >= 0 ? d.substring(di + 1) : d);
        }
        if (activeFilter.startsWith("artist:")) return activeFilter.substring("artist:".length());
        if (activeFilter.startsWith("albartist:")) return activeFilter.substring("albartist:".length());
        if (activeFilter.startsWith("albumgrp:")) {
            LibraryEngine.AlbumGroup grp = albumGroupIndex.get(activeFilter.substring("albumgrp:".length()));
            if (grp != null) return grp.albumName;
            return "专辑详情";
        }
        if (activeFilter.startsWith("album:")) return activeFilter.substring("album:".length());
        if (activeFilter.startsWith("year:")) {
            String y = activeFilter.substring(5);
            return "0".equals(y) ? "未知年份" : (y + " 年");
        }
        if (activeFilter.startsWith("genre:")) return activeFilter.substring("genre:".length());
        if (activeFilter.startsWith("pl:")) {
            Models.Playlist p = findActiveUserPlaylist();
            if (p != null) return p.name;
        }
        return "全部歌曲";
    }

    private String currentSortScope() {
        if (activeFilter.startsWith("albumgrp:")) return "album";
        if ("all_songs".equals(browseMode) || "all".equals(activeFilter)) return "all_songs";
        if (activeFilter.startsWith("pl:")) return "playlist";
        return "default";
    }

    private String sortModeLabel(String mode) {
        if (LibraryEngine.SORT_TITLE.equals(mode)) return "歌名 A-Z";
        if (LibraryEngine.SORT_ADDED.equals(mode)) return "添加时间";
        if (LibraryEngine.SORT_FORMAT.equals(mode)) return "音频格式";
        return "曲目号";
    }

    private boolean isCategoryItemActive(CategoryItem item) {
        if (item == null || activeFilter == null || activeFilter.isEmpty() || !isSplitMasterDetail()) return false;
        if (item.isFolder) {
            return ("dir:" + item.path).equals(activeFilter);
        }
        if (item.filterValue != null && !item.filterValue.isEmpty()) {
            return item.filterValue.equals(activeFilter);
        }
        return ((item.isArtist ? "artist:" : "album:") + item.name).equals(activeFilter);
    }

    private void setSplitPaneState(boolean showLeft, boolean showRight) {
        if (splitRow == null || splitLeftPane == null || splitRightPane == null || splitDivider == null) return;
        if (!showLeft && !showRight) {
            splitRow.setVisibility(View.GONE);
            return;
        }
        splitRow.setVisibility(View.VISIBLE);
        boolean dual = showLeft && showRight;
        splitLeftPane.setVisibility(showLeft ? View.VISIBLE : View.GONE);
        splitDivider.setVisibility(dual ? View.VISIBLE : View.GONE);
        splitRightPane.setVisibility(showRight ? View.VISIBLE : View.GONE);

        LinearLayout.LayoutParams lLp = (LinearLayout.LayoutParams) splitLeftPane.getLayoutParams();
        LinearLayout.LayoutParams rLp = (LinearLayout.LayoutParams) splitRightPane.getLayoutParams();
        if (dual) {
            lLp.weight = getScreenWidthDp() >= 1050 ? 0.36f : 0.40f;
            rLp.weight = 1f - lLp.weight;
        } else {
            lLp.weight = showLeft ? 1f : 0f;
            rLp.weight = showRight ? 1f : 0f;
        }
        splitLeftPane.setLayoutParams(lLp);
        splitRightPane.setLayoutParams(rLp);
    }

    private void ensureCategoriesPopulatedForSplit(String q) {
        if ("flat_folders".equals(browseMode)) visibleCategories = buildFlatFoldersList(q);
        else if ("folder_tree".equals(browseMode)) { normalizeFolderPath(); visibleCategories = buildFoldersList(q); }
        else if ("albums".equals(browseMode)) visibleCategories = buildAlbumsList(q);
        else if ("artists".equals(browseMode)) visibleCategories = buildArtistsList(q);
        else if ("album_artists".equals(browseMode)) visibleCategories = buildAlbumArtistsList(q);
        else if ("years".equals(browseMode)) visibleCategories = buildYearsList(q);
        else if ("genres".equals(browseMode)) visibleCategories = buildGenresList(q);
    }

    private void applyFilter() {
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        boolean tabletPad = getScreenWidthDp() >= 720;
        int listHPad = dp(tabletPad ? 18 : 12);

        if (library.tracks.isEmpty()) {
            visibleTracks = new ArrayList<>();
            visibleRows = new ArrayList<>();
            visibleCategories = new ArrayList<>();
            if (sectionHeaderBar != null) sectionHeaderBar.setVisibility(View.GONE);
            if (listToolsBar != null) listToolsBar.setVisibility(View.GONE);
            if (libraryHomeScroll != null) libraryHomeScroll.setVisibility(View.GONE);
            if (playlistsHomeScroll != null) playlistsHomeScroll.setVisibility(View.GONE);
            if (categoryGridView != null) categoryGridView.setVisibility(View.GONE);
            if (alphabetBar != null) alphabetBar.setVisibility(View.GONE);
            setSplitPaneState(false, false);
            trackListView.setVisibility(View.GONE);
            emptyStateBox.setVisibility(View.VISIBLE);
            trackAdapter.notifyDataSetChanged();
            return;
        }

        emptyStateBox.setVisibility(View.GONE);

        // 1) Poweramp Dark Library Category Home (when browseMode == "home" and no active search text)
        if ("home".equals(browseMode) && q.isEmpty()) {
            if (sectionHeaderBar != null) sectionHeaderBar.setVisibility(View.GONE);
            if (listToolsBar != null) listToolsBar.setVisibility(View.GONE);
            if (playlistsHomeScroll != null) playlistsHomeScroll.setVisibility(View.GONE);
            if (categoryGridView != null) categoryGridView.setVisibility(View.GONE);
            if (alphabetBar != null) alphabetBar.setVisibility(View.GONE);
            setSplitPaneState(false, false);
            trackListView.setVisibility(View.GONE);
            if (libraryHomeScroll != null) libraryHomeScroll.setVisibility(View.VISIBLE);
            return;
        }

        if (libraryHomeScroll != null) libraryHomeScroll.setVisibility(View.GONE);
        if (sectionHeaderBar != null) sectionHeaderBar.setVisibility(View.VISIBLE);

        // 2) Playlists Home (Smart Playlists + User Playlists)
        // On tablet Master-Detail (>=760dp), auto-select the first playlist so Left=Playlists & Right=Tracks immediately!
        if ("playlists".equals(browseMode) && activeFilter.isEmpty() && q.isEmpty()) {
            if (isSplitMasterDetail()) {
                if (!LibraryEngine.getSmartPlaylistTracks(library.tracks, "liked").isEmpty()) {
                    activeFilter = "smart:liked";
                } else if (!library.playlists.isEmpty()) {
                    activeFilter = "pl:" + library.playlists.get(0).id;
                } else {
                    activeFilter = "smart:recent_added";
                }
                rebuildPlaylistsHome();
            } else {
                if (catBackBtn != null) {
                    catBackBtn.setVisibility(View.VISIBLE);
                    catBackBtn.setText("← 分类");
                }
                if (activePlaylistTitleTv != null) activePlaylistTitleTv.setText("歌单");
                if (activePlaylistCountTv != null) activePlaylistCountTv.setText((library.playlists.size() + 3) + " 个");
                if (sortPillBtn != null) sortPillBtn.setVisibility(View.GONE);
                if (listToolsBar != null) listToolsBar.setVisibility(View.GONE);
                if (categoryGridView != null) categoryGridView.setVisibility(View.GONE);
                if (alphabetBar != null) alphabetBar.setVisibility(View.GONE);
                trackListView.setVisibility(View.GONE);
                if (playlistsHomeScroll != null) playlistsHomeScroll.setVisibility(View.VISIBLE);
                setSplitPaneState(true, false);
                AppI18n.applyTree(appRootView);
                return;
            }
        }
        if (playlistsHomeScroll != null && !("playlists".equals(browseMode) && isSplitMasterDetail())) {
            playlistsHomeScroll.setVisibility(View.GONE);
        }

        // 3) Category Grid Walls (Flat Folders, Folder Hierarchy, Multi-Version Albums, Artists, Album Artists, Years, Genres)
        boolean isCategoryWall = activeFilter.isEmpty()
                && !"home".equals(browseMode)
                && !"all_songs".equals(browseMode)
                && !"playlists".equals(browseMode);
        if (isCategoryWall) {
            if ("folder_tree".equals(browseMode)) normalizeFolderPath();
            String wallTitle = "分类";
            String unit = " 项";
            boolean showAlphaOnWall = false;
            boolean showToolsOnWall = false;
            if ("flat_folders".equals(browseMode)) {
                visibleCategories = buildFlatFoldersList(q);
                wallTitle = "文件夹";
                unit = " 个文件夹";
                showToolsOnWall = true;
            } else if ("folder_tree".equals(browseMode)) {
                visibleCategories = buildFoldersList(q);
                wallTitle = folderBrowsePath.isEmpty() ? "分层文件夹" : folderBrowsePath.replace("/", " / ");
                unit = " 项";
            } else if ("albums".equals(browseMode)) {
                visibleCategories = buildAlbumsList(q);
                wallTitle = "专辑";
                unit = " 张专辑";
            } else if ("artists".equals(browseMode)) {
                visibleCategories = buildArtistsList(q);
                wallTitle = "歌手";
                unit = " 位歌手";
                showAlphaOnWall = true;
            } else if ("album_artists".equals(browseMode)) {
                visibleCategories = buildAlbumArtistsList(q);
                wallTitle = "专辑歌手";
                unit = " 位";
                showAlphaOnWall = true;
            } else if ("years".equals(browseMode)) {
                visibleCategories = buildYearsList(q);
                wallTitle = "年份";
                unit = " 个年份";
            } else if ("genres".equals(browseMode)) {
                visibleCategories = buildGenresList(q);
                wallTitle = "流派";
                unit = " 种流派";
            }

            if (catBackBtn != null) {
                catBackBtn.setVisibility(View.VISIBLE);
                boolean folderPop = "folder_tree".equals(browseMode) && canPopFolderLevel();
                catBackBtn.setText(folderPop ? "← 上一级" : "← 分类");
            }
            if (activePlaylistTitleTv != null) activePlaylistTitleTv.setText(wallTitle);
            if (activePlaylistCountTv != null) activePlaylistCountTv.setText(visibleCategories.size() + unit);
            if (sortPillBtn != null) sortPillBtn.setVisibility(View.GONE);
            if (listToolsBar != null) {
                listToolsBar.setVisibility(showToolsOnWall ? View.VISIBLE : View.GONE);
                if (playlistToolsBtn != null) playlistToolsBtn.setVisibility(View.GONE);
            }
            trackListView.setVisibility(View.GONE);
            if (categoryGridView != null) {
                categoryGridView.setNumColumns(computeCategoryColumns(false));
                categoryGridView.setPadding(listHPad, dp(4), showAlphaOnWall ? dp(30) : listHPad, dp(124));
                categoryGridView.setVisibility(View.VISIBLE);
                categoryAdapter.notifyDataSetChanged();
            }
            setSplitPaneState(true, false);
            if (alphabetBar != null) {
                alphabetBar.setVisibility(showAlphaOnWall && visibleCategories.size() > 6 ? View.VISIBLE : View.GONE);
            }
            return;
        }

        // 4) Track Detail List (All Songs / Smart Playlist / User Playlist / Multi-Disc Album / Artist / Folder / Year / Genre / Search)
        List<Models.Track> out = new ArrayList<>();
        List<LibraryEngine.AlbumDetailRow> rows = new ArrayList<>();
        boolean isAlbumGroupDetail = activeFilter.startsWith("albumgrp:");
        boolean isUserPlaylist = activeFilter.startsWith("pl:");
        boolean isSmartPlaylist = activeFilter.startsWith("smart:");

        if (isAlbumGroupDetail) {
            String gKey = activeFilter.substring("albumgrp:".length());
            LibraryEngine.AlbumGroup grp = albumGroupIndex.get(gKey);
            if (grp == null) {
                buildAlbumsList("");
                grp = albumGroupIndex.get(gKey);
            }
            List<Models.Track> grpTracks = new ArrayList<>();
            if (grp != null) {
                for (Models.Track t : grp.tracks) {
                    if (!q.isEmpty() && !matchesSearch(t, q)) continue;
                    grpTracks.add(t);
                }
            }
            rows = LibraryEngine.buildAlbumDetailRows(grpTracks);
            for (LibraryEngine.AlbumDetailRow r : rows) {
                if (!r.isHeader && r.track != null) out.add(r.track);
            }
        } else if (isSmartPlaylist) {
            String smartKey = activeFilter.substring("smart:".length());
            for (Models.Track t : LibraryEngine.getSmartPlaylistTracks(library.tracks, smartKey)) {
                if (!q.isEmpty() && !matchesSearch(t, q)) continue;
                out.add(t);
            }
            for (Models.Track t : out) rows.add(LibraryEngine.AlbumDetailRow.track(t));
        } else if (isUserPlaylist) {
            Models.Playlist pl = findActiveUserPlaylist();
            List<Models.Track> ordered = pl != null
                    ? LibraryEngine.getOrderedPlaylistTracks(library.tracks, pl)
                    : new ArrayList<Models.Track>();
            for (Models.Track t : ordered) {
                if (!q.isEmpty() && !matchesSearch(t, q)) continue;
                out.add(t);
            }
            String sortMode = store.getSortMode("playlist", "custom");
            if (!"custom".equals(sortMode) && pl != null && (pl.trackOrderIds == null || pl.trackOrderIds.isEmpty())) {
                LibraryEngine.sortTracks(out, sortMode);
            }
            for (Models.Track t : out) rows.add(LibraryEngine.AlbumDetailRow.track(t));
        } else {
            String artistFilterLower = activeFilter.startsWith("artist:") ? activeFilter.substring("artist:".length()).toLowerCase(Locale.ROOT) : "";
            String albArtistLower = activeFilter.startsWith("albartist:") ? activeFilter.substring("albartist:".length()).toLowerCase(Locale.ROOT) : "";
            String dirFilter = activeFilter.startsWith("dir:") ? activeFilter.substring(4) : null;
            String yearFilter = activeFilter.startsWith("year:") ? activeFilter.substring(5) : null;
            String genreFilterLower = activeFilter.startsWith("genre:") ? activeFilter.substring("genre:".length()).toLowerCase(Locale.ROOT) : "";

            for (Models.Track t : library.tracks) {
                if ("liked".equals(activeFilter) && !t.liked) continue;
                if (!artistFilterLower.isEmpty()) {
                    boolean matchArt = false;
                    for (String a : splitArtistNames(t.artist)) {
                        if (a.toLowerCase(Locale.ROOT).equals(artistFilterLower)) { matchArt = true; break; }
                    }
                    if (!matchArt) continue;
                }
                if (!albArtistLower.isEmpty()) {
                    if (!LibraryEngine.getEffectiveAlbumArtist(t).toLowerCase(Locale.ROOT).equals(albArtistLower)) continue;
                }
                if (dirFilter != null && !dirOfTrack(t).equals(dirFilter)) continue;
                if (yearFilter != null) {
                    int wantY = 0;
                    try { wantY = Integer.parseInt(yearFilter); } catch (Exception ignored) {}
                    if ((t.year > 0 ? t.year : 0) != wantY) continue;
                }
                if (!genreFilterLower.isEmpty()) {
                    String g = (t.genre == null || t.genre.trim().isEmpty()) ? "未分类流派" : t.genre.trim();
                    if (!g.toLowerCase(Locale.ROOT).equals(genreFilterLower)) continue;
                }
                if (!q.isEmpty() && !matchesSearch(t, q)) continue;
                out.add(t);
            }
            String scope = currentSortScope();
            String defSort = "all_songs".equals(browseMode) ? LibraryEngine.SORT_TITLE : LibraryEngine.SORT_TRACK;
            String sortMode = store.getSortMode(scope, defSort);
            LibraryEngine.sortTracks(out, sortMode);
            for (Models.Track t : out) rows.add(LibraryEngine.AlbumDetailRow.track(t));
        }

        visibleTracks = out;
        visibleRows = rows;

        if (catBackBtn != null) {
            if ("all_songs".equals(browseMode)) {
                catBackBtn.setVisibility(View.GONE);
            } else {
                catBackBtn.setVisibility(View.VISIBLE);
                if ("home".equals(browseMode) && !q.isEmpty()) catBackBtn.setText("← 分类");
                else if ("albums".equals(browseMode)) catBackBtn.setText("← 专辑");
                else if ("artists".equals(browseMode)) catBackBtn.setText("← 歌手");
                else if ("album_artists".equals(browseMode)) catBackBtn.setText("← 专辑歌手");
                else if ("playlists".equals(browseMode)) catBackBtn.setText("← 歌单");
                else if ("flat_folders".equals(browseMode) || "folder_tree".equals(browseMode)) catBackBtn.setText("← 文件夹");
                else if ("years".equals(browseMode)) catBackBtn.setText("← 年份");
                else if ("genres".equals(browseMode)) catBackBtn.setText("← 流派");
                else catBackBtn.setText("← 返回");
            }
        }
        if (activePlaylistTitleTv != null) {
            activePlaylistTitleTv.setText(("home".equals(browseMode) && !q.isEmpty()) ? "搜索结果" : getActiveFilterDisplayName());
        }
        if (activePlaylistCountTv != null) {
            activePlaylistCountTv.setText(visibleTracks.size() + " 首");
        }
        if (sortPillBtn != null) {
            boolean showSort = !isAlbumGroupDetail && !isSmartPlaylist;
            sortPillBtn.setVisibility(showSort ? View.VISIBLE : View.GONE);
            if (showSort) {
                String scope = currentSortScope();
                String defSort = "all_songs".equals(browseMode) ? LibraryEngine.SORT_TITLE : LibraryEngine.SORT_TRACK;
                String sm = store.getSortMode(scope, defSort);
                sortPillBtn.setText("⇅ " + sortModeLabel(sm));
            }
        }
        if (listToolsBar != null) {
            listToolsBar.setVisibility(View.VISIBLE);
            if (playlistToolsBtn != null) {
                playlistToolsBtn.setVisibility(isUserPlaylist ? View.VISIBLE : View.GONE);
            }
        }
        boolean showSplitNow = isSplitMasterDetail()
                && !"all_songs".equals(browseMode)
                && !"home".equals(browseMode);
        if (showSplitNow) {
            if ("playlists".equals(browseMode)) {
                if (categoryGridView != null) categoryGridView.setVisibility(View.GONE);
                if (playlistsHomeScroll != null) playlistsHomeScroll.setVisibility(View.VISIBLE);
                if (catBackBtn != null) catBackBtn.setText("← 分类");
            } else {
                ensureCategoriesPopulatedForSplit("");
                if (playlistsHomeScroll != null) playlistsHomeScroll.setVisibility(View.GONE);
                if (categoryGridView != null) {
                    categoryGridView.setNumColumns(computeCategoryColumns(true));
                    categoryGridView.setPadding(listHPad, dp(4), dp(10), dp(124));
                    categoryGridView.setVisibility(View.VISIBLE);
                    categoryAdapter.notifyDataSetChanged();
                }
            }
            setSplitPaneState(true, true);
        } else {
            if (categoryGridView != null) categoryGridView.setVisibility(View.GONE);
            if (playlistsHomeScroll != null) playlistsHomeScroll.setVisibility(View.GONE);
            setSplitPaneState(false, true);
        }

        boolean showAlphaOnTracks = ("all_songs".equals(browseMode) || "home".equals(browseMode))
                && visibleTracks.size() > 8 && !isAlbumGroupDetail;
        int trackSidePad = showSplitNow ? dp(4) : (tabletPad ? dp(10) : 0);
        trackListView.setPadding(trackSidePad, dp(2), showAlphaOnTracks ? dp(24) : trackSidePad, dp(124));
        trackListView.setVisibility(View.VISIBLE);
        if (alphabetBar != null) {
            alphabetBar.setVisibility(showAlphaOnTracks ? View.VISIBLE : View.GONE);
        }
        trackAdapter.notifyDataSetChanged();
        AppI18n.applyTree(appRootView);
    }

    private boolean matchesSearch(Models.Track t, String qLower) {
        return (t.title != null && t.title.toLowerCase(Locale.ROOT).contains(qLower))
                || (t.artist != null && t.artist.toLowerCase(Locale.ROOT).contains(qLower))
                || (t.album != null && t.album.toLowerCase(Locale.ROOT).contains(qLower))
                || (t.albumArtist != null && t.albumArtist.toLowerCase(Locale.ROOT).contains(qLower));
    }

    @Override
    public void onStateChanged() {
        MusicService svc = MusicService.getInstance();
        if (svc == null) return;
        Models.Track t = svc.getCurrentTrack();
        boolean playing = svc.isPlaying();

        miniPlayIcon.setIcon(playing ? UiKit.IconView.PAUSE : UiKit.IconView.PLAY);
        immPlayIcon.setIcon(playing ? UiKit.IconView.PAUSE : UiKit.IconView.PLAY);

        int mode = svc.getPlayMode();
        immModeIcon.setIcon(mode == MusicService.MODE_SHUFFLE
                ? UiKit.IconView.SHUFFLE
                : (mode == MusicService.MODE_SINGLE ? UiKit.IconView.SINGLE : UiKit.IconView.LOOP));

        if (t != null) {
            miniTitleTv.setText(t.title);
            miniArtistTv.setText(t.artist);
            if (!t.title.contentEquals(immTitleTv.getText())) {
                immTitleTv.setText(t.title);
                immTitleTv.setSelected(true);
            }
            immArtistTv.setText(t.artist + (t.album.isEmpty() ? "" : " · " + t.album));

            if (immAudioChainBadge != null) {
                MusicService.AudioChainSnapshot snap = svc.getAudioChainSnapshot();
                String badgeText = snap.buildCompactBadge();
                if (snap.dspHardBypassed) {
                    immAudioChainBadge.setText("⚡ " + badgeText + " ▸");
                    immAudioChainBadge.setTextColor(0xFF34D399);
                    immAudioChainBadge.setBackground(UiKit.roundedBg(0x2810B981, dp(12), 0x8834D399, dp(1)));
                } else if (snap.isLossless) {
                    immAudioChainBadge.setText(badgeText + (snap.dspEnabled ? " · EQ" : "") + " ▸");
                    immAudioChainBadge.setTextColor(0xFFFDE047);
                    immAudioChainBadge.setBackground(UiKit.roundedBg(0x28EAB308, dp(12), 0x66FACC15, dp(1)));
                } else {
                    immAudioChainBadge.setText(badgeText + (snap.dspEnabled ? " · EQ" : "") + " ▸");
                    immAudioChainBadge.setTextColor(0xFFD6DCEB);
                    immAudioChainBadge.setBackground(UiKit.roundedBg(0x26FFFFFF, dp(12), 0x44FFFFFF, dp(1)));
                }
            }

            Bitmap cov = svc.getCurrentCoverBitmap();
            if (cov != null) miniCoverIv.setImageBitmap(cov);
            else miniCoverIv.setImageDrawable(null);

            vinylView.setCover(cov);
            vinylView.setPlaying(playing);
            if (immBigCoverIv != null) {
                if (cov != null && !cov.isRecycled()) immBigCoverIv.setImageBitmap(cov);
                else immBigCoverIv.setImageDrawable(null);
            }
            updateOffsetPillLabel(t.lyricsOffset);
            if (immHeartIcon != null && immHeartLabel != null) {
                immHeartIcon.setIcon(t.liked ? UiKit.IconView.HEART_FILLED : UiKit.IconView.HEART);
                immHeartIcon.setIconColor(t.liked ? 0xFFFF5252 : 0xE6FFFFFF);
                immHeartLabel.setText(t.liked ? "已喜欢" : "喜欢");
                immHeartLabel.setTextColor(t.liked ? 0xFFFF7A7A : 0xE6FFFFFF);
            }

            if (miniSpinAnim != null) {
                if (playing) {
                    if (!miniSpinAnim.isStarted()) miniSpinAnim.start();
                    else if (miniSpinAnim.isPaused()) miniSpinAnim.resume();
                } else if (miniSpinAnim.isRunning()) {
                    miniSpinAnim.pause();
                }
            }

            int lrcHash = t.lyricsLrc != null ? t.lyricsLrc.hashCode() : 0;
            boolean trackChanged = (lastRenderedTrackId != t.id);
            if (trackChanged || lastRenderedLyricsHash != lrcHash) {
                lastRenderedTrackId = t.id;
                lastRenderedLyricsHash = lrcHash;
                lyricView.setLyrics(svc.getCurrentLyrics());
                updateBilingualPillState();
            }
            if (trackChanged || (cov != null && cov != lastBackdropCover)) {
                lastBackdropCover = cov;
                if (store.isDynamicCoverAccent()) {
                    applyActiveTheme();
                }
                applyImmersiveAmbient(t.themeColor, cov);
            }
        }
        trackAdapter.notifyDataSetChanged();
        AppI18n.applyTree(immersiveOverlay);
    }

    private void applyActiveTheme() {
        MusicService svc = MusicService.getInstance();
        Bitmap curCov = svc != null ? svc.getCurrentCoverBitmap() : null;
        String curHex = (svc != null && svc.getCurrentTrack() != null) ? svc.getCurrentTrack().themeColor : null;
        activeTheme = UiKit.resolveTheme(store.getEffectiveThemeKey(), curCov, curHex);
        String uiPreset = store.getUiStylePreset();
        boolean isSpotifyDark = LocalStore.STYLE_SPOTIFY_DARK.equals(uiPreset);
        boolean isAudiophile = LocalStore.STYLE_AUDIOPHILE_PRO.equals(uiPreset);

        if (appRootView != null) {
            if (isSpotifyDark) {
                appRootView.setBackgroundColor(0xFF121212);
            } else {
                appRootView.setBackground(new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{activeTheme.bgTop, 0xFF0E1017, 0xFF0A0B10}
                ));
            }
        }

        if (immChainWrap != null) {
            immChainWrap.setVisibility(isAudiophile ? View.VISIBLE : View.GONE);
        }

        setActiveBottomTab(activeBottomTabIndex);

        if (miniProgressBar != null) {
            GradientDrawable trackBg = new GradientDrawable();
            trackBg.setColor(0x18FFFFFF);
            GradientDrawable progFg = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{activeTheme.accent, activeTheme.bright});
            android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(
                    progFg, Gravity.LEFT, android.graphics.drawable.ClipDrawable.HORIZONTAL);
            android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{trackBg, clip});
            ld.setId(0, android.R.id.background);
            ld.setId(1, android.R.id.progress);
            miniProgressBar.setProgressDrawable(ld);
        }

        if (miniPlayBtnView != null) {
            miniPlayBtnView.setBackground(UiKit.gradientBg(
                    activeTheme.bright, activeTheme.accentEnd, dp(99),
                    GradientDrawable.Orientation.TL_BR, 0x44FFFFFF, dp(1)));
        }
        if (miniPlayIcon != null) {
            miniPlayIcon.setIconColor(activeTheme.onAccentText);
        }

        if (playAllBtnView != null) {
            playAllBtnView.setBackground(UiKit.gradientBg(
                    activeTheme.pillFill, activeTheme.softFill, dp(14),
                    GradientDrawable.Orientation.LEFT_RIGHT, activeTheme.softBorder, dp(1)));
        }

        if (immSeekBar != null) {
            UiKit.styleSeekBar(this, immSeekBar, activeTheme.accent, activeTheme.bright, 4, 14);
        }
        if (vinylView != null) {
            vinylView.setThemeColor(activeTheme.accent);
        }
        if (trackAdapter != null) {
            trackAdapter.notifyDataSetChanged();
        }
    }

    private void applyImmersiveAmbient(String hexColor, Bitmap cover) {
        if (activeTheme == null) {
            activeTheme = UiKit.resolveTheme(store.getEffectiveThemeKey(), cover, hexColor);
        }
        int themeCol = activeTheme.accent;
        int darkTint = Color.rgb(
                (int) (Color.red(themeCol) * 0.36f),
                (int) (Color.green(themeCol) * 0.36f),
                (int) (Color.blue(themeCol) * 0.36f)
        );
        if (vinylView != null) vinylView.setThemeColor(themeCol);

        String bgMode = store.getPlayerBgMode();
        if (LocalStore.PLAYER_BG_DARK.equals(bgMode)) {
            immBackdropIv.setImageDrawable(null);
            immBackdropIv.setBackgroundColor(LocalStore.STYLE_SPOTIFY_DARK.equals(store.getUiStylePreset()) ? 0xFF121212 : 0xFF090A0F);
            immScrimView.setBackgroundColor(Color.TRANSPARENT);
            return;
        }

        int dimPct = store.getPlayerBgDim(); // 25..90
        int midAlpha = Math.max(40, Math.min(235, Math.round(255f * (dimPct / 100f))));
        int topAlpha = Math.min(242, midAlpha + 26);
        int botAlpha = Math.min(250, midAlpha + 58);

        if (LocalStore.PLAYER_BG_WALLPAPER.equals(bgMode) && store.hasCustomWallpaper()) {
            if (cachedCustomWallpaper == null || cachedCustomWallpaper.isRecycled()) {
                cachedCustomWallpaper = LocalStore.decodeCover(store.getCustomWallpaperFile().getAbsolutePath(), 1440);
            }
            if (cachedCustomWallpaper != null && !cachedCustomWallpaper.isRecycled()) {
                immBackdropIv.setBackground(null);
                immBackdropIv.setImageBitmap(cachedCustomWallpaper);
                immBackdropIv.setAlpha(1f);
                immScrimView.setBackground(new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{
                                (topAlpha << 24) | 0x090A0F,
                                (midAlpha << 24) | 0x090A0F,
                                (botAlpha << 24) | 0x07080D
                        }
                ));
                return;
            }
        }

        // Default: Blurred album cover + dimness-controlled vignette scrim
        Bitmap blurred = UiKit.makeDarkBlurredBackdrop(cover, 0.56f, 64, 5);
        if (blurred != null) {
            immBackdropIv.setBackground(null);
            immBackdropIv.setImageBitmap(blurred);
            immBackdropIv.setAlpha(0f);
            immBackdropIv.animate().alpha(0.96f).setDuration(420).start();
        } else {
            immBackdropIv.setImageDrawable(null);
            immBackdropIv.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{darkTint, 0xFF101118, 0xFF090A0F}
            ));
        }

        immScrimView.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        (topAlpha << 24) | 0x0A0B10,
                        (midAlpha << 24) | 0x0A0B10,
                        (botAlpha << 24) | 0x07080D
                }
        ));
    }

    private void updateProgressUI() {
        MusicService svc = MusicService.getInstance();
        if (svc == null || svc.getCurrentTrack() == null) return;
        int pos = svc.getCurrentPositionMs();
        int dur = svc.getDurationMs();

        if (dur > 0) {
            miniProgressBar.setProgress((int) (pos * 1000L / dur));
        }
        if (immVisible) {
            if (!immSeeking && dur > 0) {
                immSeekBar.setProgress((int) (pos * 1000L / dur));
                immCurTimeTv.setText(Models.formatMs(pos));
                immTotTimeTv.setText(Models.formatMs(dur));
            }
            lyricView.updateTimeMs(pos, svc.getCurrentTrack().lyricsOffset);
        }
    }

    private void showQueueDialog() {
        UnifiedQueueSheet.show(this, library, "queue", false, null);
    }

    private void openSyncDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(10));

        TextView infoTv = new TextView(this);
        infoTv.setText("上次同步：" + store.getLastSyncTime() + "\n本机曲库：" + library.tracks.size() + " 首");
        infoTv.setTextColor(0xFF9CA3B8);
        infoTv.setTextSize(13);
        infoTv.setPadding(0, 0, 0, dp(12));
        box.addView(infoTv);

        TextView lbl = new TextView(this);
        lbl.setText("电脑连接地址");
        lbl.setTextColor(Color.WHITE);
        lbl.setTextSize(13);
        box.addView(lbl);

        final EditText urlEt = new EditText(this);
        urlEt.setText(store.getServerUrl());
        urlEt.setTextColor(Color.WHITE);
        urlEt.setHint("点击下方自动发现电脑");
        urlEt.setSingleLine(true);
        box.addView(urlEt);

        final CheckBox pruneChk = new CheckBox(this);
        pruneChk.setText("同步清理电脑上已删除的歌曲");
        pruneChk.setChecked(true);
        pruneChk.setTextColor(0xFFD1D5DB);
        box.addView(pruneChk);

        final CheckBox passthroughChk = new CheckBox(this);
        passthroughChk.setText("无损原文件直传，不压缩音质");
        passthroughChk.setChecked(store.isAudiophilePassthrough());
        passthroughChk.setTextColor(0xFFFDE047);
        passthroughChk.setTextSize(12.5f);
        box.addView(passthroughChk);

        final ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setVisibility(View.GONE);
        box.addView(pb);

        final TextView statusTv = new TextView(this);
        statusTv.setTextColor(0xFF60A5FA);
        statusTv.setTextSize(13);
        statusTv.setPadding(0, dp(8), 0, dp(10));
        box.addView(statusTv);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        final View discoverBtn = makeVectorPillButton(UiKit.IconView.SEARCH, "自动发现电脑", 0xFF2B3040, 0xFF202432, 0x22FFFFFF, Color.WHITE);
        final View startSyncBtn = makeVectorPillButton(UiKit.IconView.SYNC, "一键同步", 0xFFFF5252, 0xFFD42020, 0x33FFFFFF, Color.WHITE);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = dp(8);
        btnRow.addView(discoverBtn, lp1);
        btnRow.addView(startSyncBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(btnRow);

        box.setPadding(dp(4), dp(2), dp(4), dp(6));
        final Dialog dlg = HomeSheets.createCustomBottomSheet(this, "Wi-Fi 后台曲库同步", "与同一局域网电脑端增量同步", box, null, null);

        activeSyncPb = pb;
        activeSyncStatusTv = statusTv;
        activeSyncStartBtn = startSyncBtn;
        activeSyncDiscoverBtn = discoverBtn;

        MusicService runningSvc = MusicService.getInstance();
        if (runningSvc != null && runningSvc.isSyncRunning()) {
            pb.setVisibility(View.VISIBLE);
            pb.setProgress(runningSvc.getSyncPercent());
            statusTv.setText(runningSvc.getSyncStatus());
            startSyncBtn.setEnabled(false);
            discoverBtn.setEnabled(false);
        } else {
            statusTv.setText("提示：开始后可点「隐藏到后台」，切去刷微信或锁屏也会在后台继续同步");
        }

        discoverBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                statusTv.setText("正在局域网搜索电脑端云韵音乐...");
                discoverBtn.setEnabled(false);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final String found = SyncManager.discoverPcServer(2800);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                discoverBtn.setEnabled(true);
                                if (found != null) {
                                    urlEt.setText(found);
                                    store.setServerUrl(found);
                                    statusTv.setText("已自动发现电脑：" + found);
                                } else {
                                    statusTv.setText("未自动搜到，请确认电脑已打开云韵音乐且在同一 Wi-Fi，或手动输入电脑局域网地址");
                                }
                            }
                        });
                    }
                }).start();
            }
        });

        startSyncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String url = urlEt.getText().toString().trim();
                if (url.isEmpty()) {
                    statusTv.setText("请先填写电脑服务地址");
                    return;
                }
                store.setServerUrl(url);
                MusicService svc = MusicService.getInstance();
                if (svc == null) {
                    startService(new Intent(MainActivity.this, MusicService.class));
                    statusTv.setText("正在唤醒后台服务，请 1 秒后再点一次");
                    return;
                }
                startSyncBtn.setEnabled(false);
                discoverBtn.setEnabled(false);
                pb.setVisibility(View.VISIBLE);
                pb.setProgress(0);
                store.setAudiophilePassthrough(passthroughChk.isChecked());
                statusTv.setText("已转入后台同步，可随时切出 App 或锁屏...");
                svc.startBackgroundSync(url, pruneChk.isChecked(), passthroughChk.isChecked());
            }
        });

        dlg.show();
    }

    private void openUploadDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(12));
        sv.addView(box);

        // Standalone Local Phone Import Cards (Zero PC required! Both Whole-Folder & Multi-File)
        View directFolderBtn = makeVectorPillButton(UiKit.IconView.MUSIC, "选择整个文件夹直接导入（无需电脑）", 0xFF1F7A4C, 0xFF155E3A, 0x444ADE80, Color.WHITE);
        directFolderBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams dfLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dfLp.bottomMargin = dp(8);
        box.addView(directFolderBtn, dfLp);

        View directImportBtn = makeVectorPillButton(UiKit.IconView.MUSIC, "多选手机单个音频文件导入（无需电脑）", 0xFF1A4B38, 0xFF13382A, 0x334ADE80, Color.WHITE);
        directImportBtn.setPadding(dp(16), dp(11), dp(16), dp(11));
        LinearLayout.LayoutParams diLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        diLp.bottomMargin = dp(8);
        box.addView(directImportBtn, diLp);

        // Direct Upload to Phone Google Drive App (Whole Folder + Multi-File, Zero PC & Zero OAuth!)
        View directGDriveFolderBtn = makeVectorPillButton(UiKit.IconView.UPLOAD, "选择整个文件夹直传 Google Drive（免电脑）", 0xFF2563EB, 0xFF1D4ED8, 0x5593C5FD, Color.WHITE);
        directGDriveFolderBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams gdfLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gdfLp.bottomMargin = dp(8);
        box.addView(directGDriveFolderBtn, gdfLp);

        View directGDriveBtn = makeVectorPillButton(UiKit.IconView.UPLOAD, "多选单个文件直传 Google Drive（免电脑）", 0xFF1E3A8A, 0xFF172554, 0x4493C5FD, Color.WHITE);
        directGDriveBtn.setPadding(dp(16), dp(11), dp(16), dp(11));
        LinearLayout.LayoutParams gdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gdLp.bottomMargin = dp(12);
        box.addView(directGDriveBtn, gdLp);

        TextView tipTv = new TextView(this);
        tipTv.setText("或者把手机里的 FLAC / WAV / MP3 传到电脑（自动存进 5 TB Google Drive），更高音质自动升级替换旧歌：");
        tipTv.setTextColor(0xFF9CA3B8);
        tipTv.setTextSize(12.5f);
        tipTv.setPadding(0, 0, 0, dp(12));
        box.addView(tipTv);

        TextView lblUrl = new TextView(this);
        lblUrl.setText("电脑端地址（同一 Wi-Fi 下）");
        lblUrl.setTextColor(Color.WHITE);
        lblUrl.setTextSize(13);
        box.addView(lblUrl);

        LinearLayout urlRow = new LinearLayout(this);
        urlRow.setOrientation(LinearLayout.HORIZONTAL);
        urlRow.setGravity(Gravity.CENTER_VERTICAL);
        final EditText urlEt = new EditText(this);
        urlEt.setText(store.getServerUrl());
        urlEt.setTextColor(Color.WHITE);
        urlEt.setHint("http://192.168.x.x:8765");
        urlEt.setSingleLine(true);
        urlRow.addView(urlEt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final View findBtn = makeCompactVectorPill(UiKit.IconView.SEARCH, "搜电脑", 0xFF2B3040, 0xFF202432, 0x22FFFFFF, Color.WHITE);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.leftMargin = dp(8);
        urlRow.addView(findBtn, fLp);
        box.addView(urlRow);

        TextView lblCat = new TextView(this);
        lblCat.setText("新歌归入分类歌单");
        lblCat.setTextColor(Color.WHITE);
        lblCat.setTextSize(13);
        lblCat.setPadding(0, dp(10), 0, dp(4));
        box.addView(lblCat);

        final List<String> folders = new ArrayList<>();
        String[] presets = new String[]{"华语流行", "粤语经典", "欧美", "日韩ACG", "驾车提神", "纯音乐"};
        for (String p : presets) folders.add(p);
        for (Models.Playlist pl : library.playlists) {
            if (pl.name != null && !pl.name.trim().isEmpty() && !folders.contains(pl.name.trim())) {
                folders.add(pl.name.trim());
            }
        }
        final Spinner folderSp = new Spinner(this);
        ArrayAdapter<String> spAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, folders);
        spAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        folderSp.setAdapter(spAdapter);
        box.addView(folderSp);

        final CheckBox replaceChk = new CheckBox(this);
        replaceChk.setText("发现同名更高音质时自动替换旧低音质");
        replaceChk.setChecked(true);
        replaceChk.setTextColor(0xFFFDE047);
        replaceChk.setPadding(0, dp(8), 0, dp(8));
        box.addView(replaceChk);

        final ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setVisibility(View.GONE);
        box.addView(pb);

        final TextView statusTv = new TextView(this);
        statusTv.setTextColor(0xFF60A5FA);
        statusTv.setTextSize(13);
        statusTv.setPadding(0, dp(8), 0, dp(6));
        box.addView(statusTv);

        final TextView logTv = new TextView(this);
        logTv.setTextColor(0xFFD1D5DB);
        logTv.setTextSize(12);
        logTv.setPadding(0, 0, 0, dp(10));
        logTv.setVisibility(View.GONE);
        box.addView(logTv);

        final View pickBtn = makeVectorPillButton(UiKit.IconView.UPLOAD, "选择手机音乐文件上传（可多选 FLAC）", 0xFFFF5252, 0xFFCC1D1D, 0x44FFFFFF, Color.WHITE);
        pickBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        box.addView(pickBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final View pickFolderUpBtn = makeVectorPillButton(UiKit.IconView.UPLOAD, "选择整个文件夹上传到电脑", 0xFF2B3042, 0xFF1E2230, 0x2EFFFFFF, Color.WHITE);
        pickFolderUpBtn.setPadding(dp(16), dp(11), dp(16), dp(11));
        LinearLayout.LayoutParams pfuLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pfuLp.topMargin = dp(8);
        box.addView(pickFolderUpBtn, pfuLp);

        final View resyncBtn = makeVectorPillButton(UiKit.IconView.SYNC, "立即把升级后的曲库同步回手机", 0xFF1F7A4C, 0xFF155E3A, 0x33FFFFFF, Color.WHITE);
        resyncBtn.setPadding(dp(16), dp(11), dp(16), dp(11));
        resyncBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rsLp.topMargin = dp(8);
        box.addView(resyncBtn, rsLp);

        activeUploadPb = pb;
        activeUploadStatusTv = statusTv;
        activeUploadLogTv = logTv;
        activeUploadPickBtn = pickBtn;
        activeUploadResyncBtn = resyncBtn;

        final Dialog dlg = HomeSheets.createCustomBottomSheet(this, "导入本机音乐 / 上传到电脑", null, sv, null, null);

        directFolderBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                launchLocalFolderPicker();
            }
        });

        directImportBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                launchLocalImportPicker();
            }
        });

        directGDriveFolderBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                launchGoogleDriveFolderPicker();
            }
        });

        directGDriveBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                launchGoogleDriveSharePicker();
            }
        });

        MusicService upSvc = MusicService.getInstance();
        if (upSvc != null && upSvc.isUploadRunning()) {
            pb.setVisibility(View.VISIBLE);
            pb.setProgress(upSvc.getUploadPercent());
            statusTv.setText(upSvc.getUploadStatus());
            pickBtn.setEnabled(false);
        } else if (upSvc != null && !upSvc.getUploadDetails().isEmpty()) {
            statusTv.setText(upSvc.getUploadStatus());
            logTv.setText(upSvc.getUploadDetails());
            logTv.setVisibility(View.VISIBLE);
            if (upSvc.isUploadHasChanges()) resyncBtn.setVisibility(View.VISIBLE);
        }

        findBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                statusTv.setText("正在局域网搜索电脑端云韵音乐...");
                findBtn.setEnabled(false);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final String found = SyncManager.discoverPcServer(2800);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                findBtn.setEnabled(true);
                                if (found != null) {
                                    urlEt.setText(found);
                                    store.setServerUrl(found);
                                    statusTv.setText("已自动发现电脑：" + found);
                                } else {
                                    statusTv.setText("未自动搜到，请确认电脑已开云韵音乐且在同一 Wi-Fi，或手动输入地址");
                                }
                            }
                        });
                    }
                }).start();
            }
        });

        pickBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = urlEt.getText().toString().trim();
                if (url.isEmpty()) {
                    statusTv.setText("请先点「搜电脑」或填写电脑局域网地址");
                    return;
                }
                store.setServerUrl(url);
                pendingUploadUrl = url;
                pendingUploadFolder = String.valueOf(folderSp.getSelectedItem());
                pendingReplaceLower = replaceChk.isChecked();

                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "audio/*", "audio/flac", "audio/x-flac", "audio/wav", "audio/mpeg", "application/octet-stream"
                });
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(intent, REQ_PICK_UPLOAD_AUDIO);
            }
        });

        pickFolderUpBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = urlEt.getText().toString().trim();
                if (url.isEmpty()) {
                    statusTv.setText("请先点「搜电脑」或填写电脑局域网地址");
                    return;
                }
                store.setServerUrl(url);
                pendingUploadUrl = url;
                pendingUploadFolder = String.valueOf(folderSp.getSelectedItem());
                pendingReplaceLower = replaceChk.isChecked();
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                startActivityForResult(intent, REQ_PICK_UPLOAD_FOLDER);
            }
        });

        resyncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                openSyncDialog();
            }
        });

        dlg.show();
    }

    private void launchLocalFolderPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_PICK_LOCAL_FOLDER);
            Toast.makeText(this, "进入你的音乐文件夹后，点击底部「使用此文件夹」即可零副本原地索引", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "当前系统不支持文件夹选择，已切换为多选文件模式", Toast.LENGTH_SHORT).show();
            launchLocalImportPicker();
        }
    }

    private void launchLocalImportPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "audio/*", "audio/flac", "audio/x-flac", "audio/wav", "audio/mpeg", "application/octet-stream"
        });
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_PICK_LOCAL_IMPORT);
    }

    private void launchGoogleDriveFolderPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_PICK_GDRIVE_FOLDER);
            Toast.makeText(this, "进入音乐文件夹后点底部「使用此文件夹」，将把里面全部音乐一次传到 Google Drive", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "当前系统不支持选目录，已切换为多选文件直传", Toast.LENGTH_SHORT).show();
            launchGoogleDriveSharePicker();
        }
    }

    private void launchGoogleDriveSharePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "audio/*", "audio/flac", "audio/x-flac", "audio/wav", "audio/mpeg", "application/octet-stream"
        });
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_PICK_GDRIVE_SHARE);
    }

    private void shareUrisToGoogleDrive(List<Uri> picked) {
        if (picked == null || picked.isEmpty()) return;
        ArrayList<Uri> uriList = new ArrayList<>(picked);
        Intent share = new Intent(uriList.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        share.setType("audio/*");
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (uriList.size() == 1) {
            share.putExtra(Intent.EXTRA_STREAM, uriList.get(0));
            share.setClipData(ClipData.newRawUri("music", uriList.get(0)));
        } else {
            share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uriList);
            ClipData clip = ClipData.newRawUri("music", uriList.get(0));
            for (int i = 1; i < uriList.size(); i++) {
                clip.addItem(new ClipData.Item(uriList.get(i)));
            }
            share.setClipData(clip);
        }

        // Target official Google Drive App directly; fall back to system share sheet if Drive is not installed
        share.setPackage("com.google.android.apps.docs");
        try {
            startActivity(share);
            Toast.makeText(this, "请在 Google Drive 中选择 CloudTune_Music 对应歌单文件夹并点保存", Toast.LENGTH_LONG).show();
        } catch (Exception noDrive) {
            share.setPackage(null);
            try {
                startActivity(Intent.createChooser(share, "选择 Google Drive 或云盘上传 (" + uriList.size() + " 首)"));
            } catch (Exception ex) {
                Toast.makeText(this, "未找到可用的网盘分享应用：" + ex.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;

        // Custom player page wallpaper picker
        if (requestCode == REQ_PICK_PLAYER_WALLPAPER) {
            final Uri imgUri = data.getData();
            if (imgUri != null) {
                applyCustomWallpaperFromGallery(imgUri);
            }
            return;
        }

        // Manual cover picker from phone gallery (single track or whole album!)
        if (requestCode == REQ_PICK_CUSTOM_COVER) {
            final Uri imgUri = data.getData();
            if (imgUri != null) {
                applyCustomCoverFromGallery(imgUri);
            }
            return;
        }

        // Manual local .lrc file binding for a track
        if (requestCode == REQ_PICK_LOCAL_LRC) {
            final Uri lrcUri = data.getData();
            final Models.Track target = pendingLrcTargetTrack;
            pendingLrcTargetTrack = null;
            if (lrcUri != null && target != null) {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final String text = LyricsManagerDialogs.readTextFromUri(MainActivity.this, lrcUri);
                        if (text != null && !text.trim().isEmpty()) {
                            store.saveTrackLyrics(target.id, text.trim());
                        }
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (text == null || text.trim().isEmpty()) {
                                    Toast.makeText(MainActivity.this, "所选 .lrc 文件为空或无法读取", Toast.LENGTH_LONG).show();
                                    return;
                                }
                                applyLyricsLocally(target, text.trim());
                                Toast.makeText(MainActivity.this, "已绑定本地 .lrc 歌词", Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                }, "CloudTune-ReadLrc").start();
            }
            return;
        }

        // Import .m3u / .m3u8 playlist
        if (requestCode == REQ_IMPORT_M3U) {
            final Uri m3uUri = data.getData();
            if (m3uUri != null) {
                Toast.makeText(this, "正在解析导入 .m3u/.m3u8 歌单...", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            String fname = SyncManager.queryDisplayName(MainActivity.this, m3uUri);
                            String fallback = fname.replaceAll("(?i)\\.m3u8?$", "").trim();
                            final LibraryEngine.M3uImportResult res = LibraryEngine.importM3u8IntoLibrary(
                                    MainActivity.this, store, m3uUri, fallback);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    reloadLibrary();
                                    Toast.makeText(MainActivity.this,
                                            "歌单「" + res.playlistName + "」导入完成：匹配 " + res.matchedTracks + "/" + res.totalEntries + " 首",
                                            Toast.LENGTH_LONG).show();
                                }
                            });
                        } catch (final Exception ex) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Toast.makeText(MainActivity.this, "导入 M3U 失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    }
                }, "CloudTune-ImportM3u").start();
            }
            return;
        }

        // Export .m3u8 playlist
        if (requestCode == REQ_EXPORT_M3U) {
            final Uri destUri = data.getData();
            final Models.Playlist pl = pendingExportPlaylist;
            pendingExportPlaylist = null;
            if (destUri != null && pl != null) {
                final List<Models.Track> plTracks = LibraryEngine.getOrderedPlaylistTracks(library.tracks, pl);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final int cnt = LibraryEngine.exportPlaylistToM3u8(MainActivity.this, destUri, pl.name, plTracks);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Toast.makeText(MainActivity.this, "已导出 .m3u8 歌单（共 " + cnt + " 首）", Toast.LENGTH_LONG).show();
                                }
                            });
                        } catch (final Exception ex) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Toast.makeText(MainActivity.this, "导出失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    }
                }, "CloudTune-ExportM3u").start();
            }
            return;
        }

        // Whole-folder recursive scan (ACTION_OPEN_DOCUMENT_TREE) with permanent read permission (zero-copy!)
        if (requestCode == REQ_PICK_LOCAL_FOLDER || requestCode == REQ_PICK_UPLOAD_FOLDER || requestCode == REQ_PICK_GDRIVE_FOLDER) {
            final Uri treeUri = data.getData();
            if (treeUri == null) return;
            try {
                getContentResolver().takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            final int modeReq = requestCode;
            final AtomicBoolean cancelScan = new AtomicBoolean(false);
            LinearLayout scanBox = new LinearLayout(this);
            scanBox.setOrientation(LinearLayout.VERTICAL);
            scanBox.setBackgroundColor(0xFF141722);
            scanBox.setPadding(dp(22), dp(18), dp(22), dp(10));
            final TextView scanTv = new TextView(this);
            scanTv.setText("正在扫描文件夹 · 准备中...");
            scanTv.setTextColor(Color.WHITE);
            scanTv.setTextSize(14);
            scanBox.addView(scanTv);
            final ProgressBar scanPb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            scanPb.setIndeterminate(true);
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            spLp.topMargin = dp(12);
            scanBox.addView(scanPb, spLp);
            scanBox.setBackgroundColor(Color.TRANSPARENT);
            scanBox.setPadding(dp(4), dp(4), dp(4), dp(10));
            final Dialog scanDlg = HomeSheets.createCustomBottomSheet(this, "扫描本机音频文件夹", "请稍候，正在零拷贝索引文件树", scanBox, "取消扫描", new Runnable() {
                @Override public void run() { cancelScan.set(true); }
            });
            scanDlg.setCancelable(false);
            scanDlg.setCanceledOnTouchOutside(false);
            scanDlg.show();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final LocalImporter.FolderScanResult scan = LocalImporter.collectAudioUrisFromTree(
                            MainActivity.this, treeUri,
                            new LocalImporter.ScanListener() {
                                @Override
                                public void onScan(final int done, final int known, final int audio, final String dirName) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            scanTv.setText("正在扫描文件夹 · 已扫 " + done + "/" + known + " 个目录 · 发现 " + audio + " 首\n当前：" + dirName);
                                        }
                                    });
                                }
                            },
                            cancelScan);
                    if (modeReq == REQ_PICK_LOCAL_FOLDER && !scan.cancelled && !scan.audioUris.isEmpty()) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                scanPb.setIndeterminate(false);
                                scanPb.setMax(100);
                                scanPb.setProgress(0);
                                scanTv.setText("扫描完成（共 " + scan.audioUris.size() + " 首 / "
                                        + Math.max(1, scan.audioFolderCount) + " 个文件夹），正在后台分批导入...");
                            }
                        });
                        try {
                            final LocalImporter.ImportResult res = LocalImporter.importLocalUris(
                                    MainActivity.this,
                                    store,
                                    scan.audioUris,
                                    scan,
                                    scan.folderName,
                                    store.isOnlineEnrich(),
                                    new SyncManager.ProgressListener() {
                                        @Override
                                        public void onProgress(final int done, final int total, final String msg) {
                                            runOnUiThread(new Runnable() {
                                                @Override
                                                public void run() {
                                                    scanPb.setProgress(total > 0 ? (done * 100 / total) : 0);
                                                    scanTv.setText("正在导入文件夹 · " + msg);
                                                }
                                            });
                                        }
                                    },
                                    cancelScan
                            );
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    try { scanDlg.dismiss(); } catch (Throwable ignored) {}
                                    reloadLibrary();
                                    String prefix = cancelScan.get() ? "已停止导入（已保存部分）：" : "导入完成！";
                                    String summary = prefix + "新增 " + res.added + " 首 · 子歌单 " + res.playlistsTouched
                                            + " 个（零副本 " + res.zeroCopyIndexed + " · 重复跳过 " + res.skippedDup
                                            + (res.failed > 0 ? " · 异常跳过 " + res.failed : "")
                                            + (scan.dirsFailed > 0 ? " · 跳过不可读目录 " + scan.dirsFailed : "")
                                            + "）；封面与歌词按需懒加载";
                                    Toast.makeText(MainActivity.this, summary, Toast.LENGTH_LONG).show();
                                }
                            });
                        } catch (final Throwable ex) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    try { scanDlg.dismiss(); } catch (Throwable ignored) {}
                                    reloadLibrary();
                                    Toast.makeText(MainActivity.this, "导入出错：" + ex.getMessage(), Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                        return;
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            try { scanDlg.dismiss(); } catch (Throwable ignored) {}
                            if (scan.cancelled) {
                                Toast.makeText(MainActivity.this, "已取消扫描", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            if (scan.audioUris.isEmpty()) {
                                Toast.makeText(MainActivity.this, "该文件夹内未找到 FLAC / MP3 / WAV 等音频文件", Toast.LENGTH_LONG).show();
                                return;
                            }
                            if (scan.truncated) {
                                Toast.makeText(MainActivity.this, "目录过大，已先扫描前 " + scan.audioUris.size() + " 首，可分批再导入", Toast.LENGTH_LONG).show();
                            }
                            if (modeReq == REQ_PICK_GDRIVE_FOLDER) {
                                List<GoogleDriveClient.DriveUploadItem> driveItems = new ArrayList<>();
                                for (Uri u : scan.audioUris) {
                                    String key = u.toString();
                                    String rel = scan.relativePaths.get(key);
                                    String fname = SyncManager.queryDisplayName(MainActivity.this, u);
                                    long sz = SyncManager.queryFileSize(MainActivity.this, u);
                                    String relDir = scan.folderName == null ? "" : scan.folderName.trim();
                                    if (rel != null && !rel.isEmpty()) {
                                        String norm = rel.replace('\\', '/');
                                        int sl = norm.lastIndexOf('/');
                                        if (sl > 0) {
                                            relDir = norm.substring(0, sl);
                                        }
                                    }
                                    driveItems.add(new GoogleDriveClient.DriveUploadItem(u, fname, relDir, sz));
                                }
                                startDirectDriveUploadQueue(driveItems, pendingDriveOverwrite);
                            } else {
                                if (scan.folderName != null && !scan.folderName.isEmpty()) {
                                    pendingUploadFolder = scan.folderName;
                                }
                                showUploadConfirmDialog(scan.audioUris);
                            }
                        }
                    });
                }
            }, "CloudTune-ScanTree").start();
            return;
        }

        if (requestCode != REQ_PICK_UPLOAD_AUDIO && requestCode != REQ_PICK_LOCAL_IMPORT && requestCode != REQ_PICK_GDRIVE_SHARE) return;

        final List<Uri> picked = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) picked.add(u);
            }
        } else if (data.getData() != null) {
            picked.add(data.getData());
        }
        if (picked.isEmpty()) return;

        if (requestCode == REQ_PICK_LOCAL_IMPORT) {
            showLocalImportConfirmDialog(picked, "", null);
        } else if (requestCode == REQ_PICK_GDRIVE_SHARE) {
            List<GoogleDriveClient.DriveUploadItem> driveItems = new ArrayList<>();
            for (Uri u : picked) {
                String fname = SyncManager.queryDisplayName(this, u);
                long sz = SyncManager.queryFileSize(this, u);
                driveItems.add(new GoogleDriveClient.DriveUploadItem(u, fname, "", sz));
            }
            startDirectDriveUploadQueue(driveItems, pendingDriveOverwrite);
        } else {
            showUploadConfirmDialog(picked);
        }
    }

    private void showLocalImportConfirmDialog(
            final List<Uri> picked,
            String suggestedPlaylist,
            final LocalImporter.FolderScanResult scanInfo
    ) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF141722);
        box.setPadding(dp(18), dp(14), dp(18), dp(14));
        sv.addView(box);

        TextView headTv = new TextView(this);
        headTv.setText("导入本机音乐 · 已选 " + picked.size() + " 首");
        headTv.setTextColor(Color.WHITE);
        headTv.setTextSize(15.5f);
        headTv.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(headTv);

        TextView zeroTip = new TextView(this);
        zeroTip.setText("直接读取手机原文件，不占用额外存储空间");
        zeroTip.setTextColor(0xFF60A5FA);
        zeroTip.setTextSize(12f);
        zeroTip.setPadding(0, dp(6), 0, dp(4));
        box.addView(zeroTip);

        if (scanInfo != null && scanInfo.audioFolderCount > 0) {
            TextView splitTip = new TextView(this);
            splitTip.setText("共 " + scanInfo.audioFolderCount + " 个音乐文件夹，将自动按目录生成对应歌单"
                    + (scanInfo.dirsFailed > 0 ? "\n已跳过 " + scanInfo.dirsFailed + " 个无法读取的文件夹" : ""));
            splitTip.setTextColor(0xFF4ADE80);
            splitTip.setTextSize(12f);
            splitTip.setPadding(0, dp(2), 0, dp(6));
            box.addView(splitTip);
        }

        TextView lblPl = new TextView(this);
        lblPl.setText("选择归入歌单：");
        lblPl.setTextColor(0xFFB8C0D4);
        lblPl.setTextSize(12.5f);
        lblPl.setPadding(0, dp(10), 0, dp(6));
        box.addView(lblPl);

        final List<String> folders = new ArrayList<>();
        String cleanSuggested = suggestedPlaylist == null ? "" : suggestedPlaylist.trim();
        if (!cleanSuggested.isEmpty()) {
            folders.add(cleanSuggested);
        }
        String[] presets = new String[]{"本机音乐", "华语流行", "欧美", "韩语流行", "粤语经典", "驾车提神", "纯音乐"};
        for (Models.Playlist pl : library.playlists) {
            if (pl.name != null && !pl.name.trim().isEmpty() && !folders.contains(pl.name.trim())) {
                folders.add(pl.name.trim());
            }
        }
        for (String p : presets) {
            if (!folders.contains(p)) folders.add(p);
        }
        final String[] selectedPl = new String[]{folders.get(0)};

        HorizontalScrollView plScroll = new HorizontalScrollView(this);
        plScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout plRow = new LinearLayout(this);
        plRow.setOrientation(LinearLayout.HORIZONTAL);
        plScroll.addView(plRow);
        box.addView(plScroll);

        final EditText customPlEt = new EditText(this);
        customPlEt.setHint("或输入新歌单名");
        customPlEt.setHintTextColor(0xFF6B7388);
        customPlEt.setTextColor(Color.WHITE);
        customPlEt.setTextSize(13);
        customPlEt.setSingleLine(true);
        customPlEt.setPadding(dp(12), dp(8), dp(12), dp(8));
        customPlEt.setBackground(UiKit.roundedBg(0xFF1D2130, dp(12), 0x22FFFFFF, dp(1)));
        LinearLayout.LayoutParams cfLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cfLp.topMargin = dp(8);
        box.addView(customPlEt, cfLp);

        final Runnable[] refreshPl = new Runnable[1];
        refreshPl[0] = new Runnable() {
            @Override
            public void run() {
                plRow.removeAllViews();
                for (final String fn : folders) {
                    boolean on = fn.equals(selectedPl[0]);
                    TextView chip = new TextView(MainActivity.this);
                    chip.setText(fn);
                    chip.setTextColor(on ? Color.WHITE : 0xFFC5CCE0);
                    chip.setTextSize(12.5f);
                    chip.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    chip.setPadding(dp(13), dp(7), dp(13), dp(7));
                    chip.setBackground(on
                            ? UiKit.gradientBg(0xFFFF5252, 0xFFCC1D1D, dp(16), GradientDrawable.Orientation.TL_BR, 0x55FFFFFF, dp(1))
                            : UiKit.roundedBg(0xFF1F2333, dp(16), 0x20FFFFFF, dp(1)));
                    UiKit.attachBounce(chip);
                    chip.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            selectedPl[0] = fn;
                            customPlEt.setText("");
                            refreshPl[0].run();
                        }
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.rightMargin = dp(7);
                    plRow.addView(chip, lp);
                }
            }
        };
        refreshPl[0].run();
        if (scanInfo != null && scanInfo.audioFolderCount > 0) {
            lblPl.setVisibility(View.GONE);
            plScroll.setVisibility(View.GONE);
            customPlEt.setVisibility(View.GONE);
        }

        final CheckBox onlineChk = new CheckBox(this);
        onlineChk.setText("自动匹配缺失封面与歌词");
        onlineChk.setChecked(true);
        onlineChk.setTextColor(0xFF4ADE80);
        onlineChk.setTextSize(12.5f);
        onlineChk.setPadding(0, dp(8), 0, dp(6));
        box.addView(onlineChk);

        final TextView startBtn = new TextView(this);
        TextView summaryTv = new TextView(this);
        summaryTv.setText("已选 " + picked.size() + " 首音频，点击下方开始导入");
        summaryTv.setTextColor(0xFFB8C0D4);
        summaryTv.setTextSize(12.5f);
        summaryTv.setBackground(UiKit.roundedBg(0xFF1A1E2C, dp(14), 0x1AFFFFFF, dp(1)));
        summaryTv.setPadding(dp(12), dp(10), dp(12), dp(10));
        box.addView(summaryTv);

        final ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setVisibility(View.GONE);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pbLp.topMargin = dp(10);
        box.addView(pb, pbLp);

        final TextView progTv = new TextView(this);
        progTv.setTextColor(0xFF60A5FA);
        progTv.setTextSize(12.5f);
        progTv.setVisibility(View.GONE);
        progTv.setPadding(0, dp(6), 0, dp(4));
        box.addView(progTv);

        startBtn.setText("开始后台分批导入 (" + picked.size() + " 首)");
        startBtn.setTextColor(Color.WHITE);
        startBtn.setTextSize(14);
        startBtn.setTypeface(Typeface.DEFAULT_BOLD);
        startBtn.setGravity(Gravity.CENTER);
        startBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        startBtn.setBackground(UiKit.gradientBg(0xFFFF5252, 0xFFCC1D1D, dp(18), GradientDrawable.Orientation.TL_BR, 0x44FFFFFF, dp(1)));
        UiKit.attachBounce(startBtn);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.topMargin = dp(12);
        box.addView(startBtn, sbLp);

        final AtomicBoolean cancelImport = new AtomicBoolean(false);
        box.setBackgroundColor(Color.TRANSPARENT);
        box.setPadding(dp(4), dp(4), dp(4), dp(8));
        final Dialog dlg = HomeSheets.createCustomBottomSheet(this, null, null, sv, null, null);
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface dialog) {
                cancelImport.set(true);
            }
        });

        startBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final List<Uri> finalUris = new ArrayList<>(picked);
                if (finalUris.isEmpty()) {
                    Toast.makeText(MainActivity.this, "未选择歌曲", Toast.LENGTH_SHORT).show();
                    return;
                }
                String custom = customPlEt.getText().toString().trim();
                final String targetPl = custom.isEmpty() ? selectedPl[0] : custom;
                final boolean fetchOnline = onlineChk.isChecked();

                startBtn.setEnabled(false);
                pb.setVisibility(View.VISIBLE);
                pb.setProgress(0);
                progTv.setVisibility(View.VISIBLE);
                progTv.setText("正在后台分批索引 · 已导入 0 首...");

                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final LocalImporter.ImportResult res = LocalImporter.importLocalUris(
                                    MainActivity.this,
                                    store,
                                    finalUris,
                                    scanInfo,
                                    targetPl,
                                    fetchOnline,
                                    new SyncManager.ProgressListener() {
                                        @Override
                                        public void onProgress(final int done, final int total, final String msg) {
                                            runOnUiThread(new Runnable() {
                                                @Override
                                                public void run() {
                                                    pb.setProgress(total > 0 ? (done * 100 / total) : 0);
                                                    progTv.setText(msg);
                                                }
                                            });
                                        }
                                    },
                                    cancelImport
                            );
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    reloadLibrary();
                                    try { dlg.dismiss(); } catch (Throwable ignored) {}
                                    String summary = "索引完成！新增 " + res.added + " 首 · 子歌单 " + res.playlistsTouched
                                            + " 个（零副本 " + res.zeroCopyIndexed + " · 重复跳过 " + res.skippedDup
                                            + " · 损坏跳过 " + res.failed + "）；封面歌词按需懒加载";
                                    Toast.makeText(
                                            MainActivity.this,
                                            summary,
                                            Toast.LENGTH_LONG
                                    ).show();
                                }
                            });
                        } catch (final Throwable ex) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    startBtn.setEnabled(true);
                                    progTv.setText("导入出错：" + ex.getMessage());
                                }
                            });
                        }
                    }
                }).start();
            }
        });

        dlg.show();
    }

    private void showUploadConfirmDialog(final List<Uri> picked) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF141722);
        box.setPadding(dp(18), dp(14), dp(18), dp(12));
        sv.addView(box);

        TextView headTv = new TextView(this);
        headTv.setText("已选 " + picked.size() + " 首音频 · 请确认歌单与清单");
        headTv.setTextColor(Color.WHITE);
        headTv.setTextSize(16);
        headTv.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(headTv);

        // 1) Target Playlist / Category Selector Pills
        TextView lblPl = new TextView(this);
        lblPl.setText("选择目标歌单：");
        lblPl.setTextColor(0xFFB8C0D4);
        lblPl.setTextSize(12.5f);
        lblPl.setPadding(0, dp(10), 0, dp(6));
        box.addView(lblPl);

        final List<String> folders = new ArrayList<>();
        String[] presets = new String[]{"华语流行", "欧美", "韩语流行", "粤语经典", "日韩ACG", "驾车提神", "纯音乐"};
        for (Models.Playlist pl : library.playlists) {
            if (pl.name != null && !pl.name.trim().isEmpty() && !folders.contains(pl.name.trim())) {
                folders.add(pl.name.trim());
            }
        }
        for (String p : presets) {
            if (!folders.contains(p)) folders.add(p);
        }
        final String[] selectedFolder = new String[]{
                (pendingUploadFolder != null && !pendingUploadFolder.isEmpty()) ? pendingUploadFolder : folders.get(0)
        };

        HorizontalScrollView plScroll = new HorizontalScrollView(this);
        plScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout plRow = new LinearLayout(this);
        plRow.setOrientation(LinearLayout.HORIZONTAL);
        plScroll.addView(plRow);
        box.addView(plScroll);

        final EditText customFolderEt = new EditText(this);
        customFolderEt.setHint("或输入新歌单名");
        customFolderEt.setHintTextColor(0xFF6B7388);
        customFolderEt.setTextColor(Color.WHITE);
        customFolderEt.setTextSize(13);
        customFolderEt.setSingleLine(true);
        customFolderEt.setPadding(dp(12), dp(8), dp(12), dp(8));
        customFolderEt.setBackground(UiKit.roundedBg(0xFF1D2130, dp(12), 0x22FFFFFF, dp(1)));
        LinearLayout.LayoutParams cfLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cfLp.topMargin = dp(8);
        box.addView(customFolderEt, cfLp);

        final Runnable[] refreshPlPills = new Runnable[1];
        refreshPlPills[0] = new Runnable() {
            @Override
            public void run() {
                plRow.removeAllViews();
                for (final String fn : folders) {
                    boolean on = fn.equals(selectedFolder[0]);
                    TextView chip = new TextView(MainActivity.this);
                    chip.setText(fn);
                    chip.setTextColor(on ? Color.WHITE : 0xFFC5CCE0);
                    chip.setTextSize(12.5f);
                    chip.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    chip.setPadding(dp(13), dp(7), dp(13), dp(7));
                    chip.setBackground(on
                            ? UiKit.gradientBg(0xFFFF5252, 0xFFCC1D1D, dp(16), GradientDrawable.Orientation.TL_BR, 0x55FFFFFF, dp(1))
                            : UiKit.roundedBg(0xFF1F2333, dp(16), 0x20FFFFFF, dp(1)));
                    UiKit.attachBounce(chip);
                    chip.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            selectedFolder[0] = fn;
                            customFolderEt.setText("");
                            refreshPlPills[0].run();
                        }
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.rightMargin = dp(7);
                    plRow.addView(chip, lp);
                }
            }
        };
        refreshPlPills[0].run();

        // 2) Higher-Quality Replace Option + Strategy Switch (keep original file vs archive)
        final CheckBox repChk = new CheckBox(this);
        repChk.setText("发现同名更高音质时自动升级旧低音质");
        repChk.setChecked(pendingReplaceLower);
        repChk.setTextColor(0xFFFDE047);
        repChk.setTextSize(12.5f);
        repChk.setPadding(0, dp(8), 0, dp(2));
        box.addView(repChk);

        final CheckBox keepOldChk = new CheckBox(this);
        keepOldChk.setText("升级音质时保留电脑原文件");
        keepOldChk.setChecked(true);
        keepOldChk.setTextColor(0xFF93C5FD);
        keepOldChk.setTextSize(12f);
        keepOldChk.setPadding(0, dp(2), 0, dp(6));
        box.addView(keepOldChk);

        // 3) Checkable File List Preview (with size in MB)
        TextView lblList = new TextView(this);
        lblList.setText("待上传歌曲：");
        lblList.setTextColor(0xFFB8C0D4);
        lblList.setTextSize(12.5f);
        lblList.setPadding(0, dp(4), 0, dp(6));
        box.addView(lblList);

        final boolean[] checked = new boolean[picked.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = true;

        final TextView confirmBtnText = new TextView(this);
        LinearLayout listWrap = new LinearLayout(this);
        listWrap.setOrientation(LinearLayout.VERTICAL);
        listWrap.setBackground(UiKit.roundedBg(0xFF1A1E2C, dp(14), 0x1AFFFFFF, dp(1)));
        listWrap.setPadding(dp(10), dp(6), dp(10), dp(6));

        final boolean compactList = picked.size() > 80;
        if (compactList) {
            TextView compactTv = new TextView(this);
            compactTv.setText("共 " + picked.size() + " 首，默认全部上传");
            compactTv.setTextColor(0xFFB8C0D4);
            compactTv.setTextSize(12.5f);
            compactTv.setPadding(dp(4), dp(8), dp(4), dp(8));
            listWrap.addView(compactTv);
        }
        for (int i = 0; !compactList && i < picked.size(); i++) {
            final int idx = i;
            Uri u = picked.get(i);
            String dName = SyncManager.queryDisplayName(this, u);
            long sz = SyncManager.queryFileSize(this, u);
            String szTxt = sz > 0 ? String.format(Locale.US, " (%.1f MB)", sz / (1024.0 * 1024.0)) : "";

            CheckBox cb = new CheckBox(this);
            cb.setChecked(true);
            cb.setText((i + 1) + ". " + dName + szTxt);
            cb.setTextColor(Color.WHITE);
            cb.setTextSize(12.5f);
            cb.setSingleLine(true);
            cb.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            cb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                    checked[idx] = isChecked;
                    int cnt = 0;
                    for (boolean b : checked) if (b) cnt++;
                    confirmBtnText.setText("确认后台上传 (" + cnt + " 首)");
                }
            });
            listWrap.addView(cb);
        }
        box.addView(listWrap);

        // 4) Action Row: Re-pick vs Confirm Background Upload
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = dp(14);

        TextView repickBtn = new TextView(this);
        repickBtn.setText("重新选歌");
        repickBtn.setTextColor(0xFFD1D5DB);
        repickBtn.setTextSize(13.5f);
        repickBtn.setTypeface(Typeface.DEFAULT_BOLD);
        repickBtn.setGravity(Gravity.CENTER);
        repickBtn.setPadding(dp(14), dp(11), dp(14), dp(11));
        repickBtn.setBackground(UiKit.roundedBg(0xFF252A3A, dp(18), 0x24FFFFFF, dp(1)));
        UiKit.attachBounce(repickBtn);

        confirmBtnText.setText("确认后台上传 (" + picked.size() + " 首)");
        confirmBtnText.setTextColor(Color.WHITE);
        confirmBtnText.setTextSize(14);
        confirmBtnText.setTypeface(Typeface.DEFAULT_BOLD);
        confirmBtnText.setGravity(Gravity.CENTER);
        confirmBtnText.setPadding(dp(16), dp(11), dp(16), dp(11));
        confirmBtnText.setBackground(UiKit.gradientBg(0xFFFF5252, 0xFFCC1D1D, dp(18), GradientDrawable.Orientation.TL_BR, 0x44FFFFFF, dp(1)));
        UiKit.attachBounce(confirmBtnText);

        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f);
        rpLp.rightMargin = dp(8);
        actRow.addView(repickBtn, rpLp);
        actRow.addView(confirmBtnText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f));
        box.addView(actRow, arLp);

        box.setBackgroundColor(Color.TRANSPARENT);
        box.setPadding(dp(4), dp(4), dp(4), dp(8));
        final Dialog confirmDlg = HomeSheets.createCustomBottomSheet(this, null, null, sv, null, null);

        repickBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmDlg.dismiss();
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "audio/*", "audio/flac", "audio/x-flac", "audio/wav", "audio/mpeg", "application/octet-stream"
                });
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(intent, REQ_PICK_UPLOAD_AUDIO);
            }
        });

        confirmBtnText.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                List<Uri> finalList = new ArrayList<>();
                for (int i = 0; i < picked.size(); i++) {
                    if (checked[i]) finalList.add(picked.get(i));
                }
                if (finalList.isEmpty()) {
                    Toast.makeText(MainActivity.this, "请至少勾选 1 首要上传的歌曲", Toast.LENGTH_SHORT).show();
                    return;
                }
                String customName = customFolderEt.getText().toString().trim();
                String targetFolder = customName.isEmpty() ? selectedFolder[0] : customName;
                pendingUploadFolder = targetFolder;
                pendingReplaceLower = repChk.isChecked();

                MusicService svc = MusicService.getInstance();
                if (svc == null) {
                    startService(new Intent(MainActivity.this, MusicService.class));
                    Toast.makeText(MainActivity.this, "后台服务初始化中，请 1 秒后再点确认", Toast.LENGTH_SHORT).show();
                    return;
                }
                confirmDlg.dismiss();
                if (activeUploadPb != null) {
                    activeUploadPb.setVisibility(View.VISIBLE);
                    activeUploadPb.setProgress(0);
                }
                if (activeUploadPickBtn != null) activeUploadPickBtn.setEnabled(false);
                if (activeUploadResyncBtn != null) activeUploadResyncBtn.setVisibility(View.GONE);
                if (activeUploadLogTv != null) {
                    activeUploadLogTv.setText("");
                    activeUploadLogTv.setVisibility(View.GONE);
                }
                if (activeUploadStatusTv != null) {
                    activeUploadStatusTv.setText("已转入后台上传 " + finalList.size() + " 首到「" + targetFolder + "」...");
                }
                String strategy = keepOldChk.isChecked() ? "keep_hide" : "archive";
                svc.startBackgroundUpload(pendingUploadUrl, finalList, targetFolder, pendingReplaceLower, strategy);
            }
        });

        confirmDlg.show();
    }

    private static class TrackVH {
        LinearLayout row;
        TextView checkMark;
        FrameLayout thumbWrap;
        ImageView thumb;
        View dim;
        UiKit.EqualizerBarsView eq;
        TextView titleTv;
        TextView hqBadge;
        TextView lrcBadge;
        TextView subTv;
        UiKit.IconView heart;
        FrameLayout moreBtn;
        View hairline;
    }

    private class TrackAdapter extends BaseAdapter {
        private static final int TYPE_TRACK = 0;
        private static final int TYPE_HEADER = 1;

        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int pos) {
            if (pos >= 0 && pos < visibleRows.size() && visibleRows.get(pos).isHeader) return TYPE_HEADER;
            return TYPE_TRACK;
        }
        @Override public boolean isEnabled(int pos) {
            return pos >= 0 && pos < visibleRows.size() && !visibleRows.get(pos).isHeader;
        }
        @Override public int getCount() { return visibleRows.size(); }
        @Override public Object getItem(int pos) { return visibleRows.get(pos); }
        @Override public long getItemId(int pos) {
            LibraryEngine.AlbumDetailRow r = visibleRows.get(pos);
            return (r.isHeader || r.track == null) ? (-1000L - pos) : r.track.id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LibraryEngine.AlbumDetailRow rowData = visibleRows.get(position);
            if (rowData.isHeader) {
                LinearLayout hdr;
                TextView tv;
                if (convertView instanceof LinearLayout && "disc_hdr".equals(convertView.getTag())) {
                    hdr = (LinearLayout) convertView;
                    tv = (TextView) hdr.getChildAt(1);
                } else {
                    hdr = new LinearLayout(MainActivity.this);
                    hdr.setTag("disc_hdr");
                    hdr.setOrientation(LinearLayout.HORIZONTAL);
                    hdr.setGravity(Gravity.CENTER_VERTICAL);
                    hdr.setPadding(dp(8), dp(12), dp(8), dp(4));

                    UiKit.IconView discIco = new UiKit.IconView(MainActivity.this, UiKit.IconView.DISC, 0xFF818CF8);
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(16), dp(16));
                    dLp.rightMargin = dp(7);
                    hdr.addView(discIco, dLp);

                    tv = new TextView(MainActivity.this);
                    tv.setTextColor(0xFFC7D2FE);
                    tv.setTextSize(13f);
                    tv.setTypeface(Typeface.DEFAULT_BOLD);
                    hdr.addView(tv);

                    View line = new View(MainActivity.this);
                    line.setBackgroundColor(0x28818CF8);
                    LinearLayout.LayoutParams lnLp = new LinearLayout.LayoutParams(0, dp(1), 1f);
                    lnLp.leftMargin = dp(10);
                    hdr.addView(line, lnLp);
                }
                tv.setText(rowData.headerTitle);
                return hdr;
            }

            final TrackVH vh;
            if (convertView == null || !(convertView.getTag() instanceof TrackVH)) {
                vh = new TrackVH();
                LinearLayout outerItem = new LinearLayout(MainActivity.this);
                outerItem.setOrientation(LinearLayout.VERTICAL);

                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(64));
                row.setPadding(dp(14), dp(8), dp(4), dp(8));
                vh.row = row;

                vh.checkMark = new TextView(MainActivity.this);
                vh.checkMark.setGravity(Gravity.CENTER);
                vh.checkMark.setTextSize(12.5f);
                vh.checkMark.setTypeface(Typeface.DEFAULT_BOLD);
                vh.checkMark.setVisibility(View.GONE);
                LinearLayout.LayoutParams ckLp = new LinearLayout.LayoutParams(dp(24), dp(24));
                ckLp.rightMargin = dp(10);
                row.addView(vh.checkMark, ckLp);

                FrameLayout thumbWrap = new FrameLayout(MainActivity.this);
                thumbWrap.setBackground(UiKit.roundedBg(0xFF1F2331, dp(8), 0, 0));
                thumbWrap.setClipToOutline(true);
                vh.thumbWrap = thumbWrap;

                vh.thumb = new ImageView(MainActivity.this);
                vh.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumbWrap.addView(vh.thumb, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                vh.dim = new View(MainActivity.this);
                vh.dim.setBackgroundColor(0x88000000);
                thumbWrap.addView(vh.dim, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                vh.eq = new UiKit.EqualizerBarsView(MainActivity.this);
                thumbWrap.addView(vh.eq, new FrameLayout.LayoutParams(dp(19), dp(17), Gravity.CENTER));

                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(dp(46), dp(46));
                tLp.rightMargin = dp(12);
                row.addView(thumbWrap, tLp);

                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);

                // Clean full-width title line (ZERO badges competing with song title!)
                vh.titleTv = new TextView(MainActivity.this);
                vh.titleTv.setTextSize(15f);
                vh.titleTv.setSingleLine(true);
                vh.titleTv.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(vh.titleTv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                // Second line: understated borderless micro FLAC (#C8A86B on #1AC8A86B) & 词 (#8CFFFFFF on #14FFFFFF) before Artist
                LinearLayout subLine = new LinearLayout(MainActivity.this);
                subLine.setOrientation(LinearLayout.HORIZONTAL);
                subLine.setGravity(Gravity.CENTER_VERTICAL);
                subLine.setPadding(0, dp(4), 0, 0);

                vh.hqBadge = makeSubtleMicroBadge("FLAC", 0x1AC8A86B, 0xFFC8A86B);
                subLine.addView(vh.hqBadge, subBadgeMarginLp());

                vh.lrcBadge = makeSubtleMicroBadge("词", 0x14FFFFFF, 0x8CFFFFFF);
                subLine.addView(vh.lrcBadge, subBadgeMarginLp());

                vh.heart = new UiKit.IconView(MainActivity.this, UiKit.IconView.HEART_FILLED, 0xCCFF4D4F);
                LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(11), dp(11));
                hLp.rightMargin = dp(5);
                subLine.addView(vh.heart, hLp);

                vh.subTv = new TextView(MainActivity.this);
                vh.subTv.setTextColor(0x8CFFFFFF);
                vh.subTv.setTextSize(12f);
                vh.subTv.setSingleLine(true);
                vh.subTv.setEllipsize(TextUtils.TruncateAt.END);
                subLine.addView(vh.subTv, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                col.addView(subLine, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                // Clean single action trigger at row end: comfortable #73FFFFFF ⋮ button
                vh.moreBtn = new FrameLayout(MainActivity.this);
                vh.moreBtn.setFocusable(false);
                vh.moreBtn.setFocusableInTouchMode(false);
                UiKit.IconView moreIco = new UiKit.IconView(MainActivity.this, UiKit.IconView.MORE, 0x73FFFFFF);
                vh.moreBtn.addView(moreIco, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
                row.addView(vh.moreBtn, new LinearLayout.LayoutParams(dp(42), dp(44)));

                outerItem.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                // Ultra-thin 0.5dp #12FFFFFF right-indented hairline under text column
                vh.hairline = new View(MainActivity.this);
                vh.hairline.setBackgroundColor(0x12FFFFFF);
                int divPx = Math.max(1, Math.round(0.5f * getResources().getDisplayMetrics().density));
                LinearLayout.LayoutParams hlLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, divPx);
                hlLp.leftMargin = dp(72);
                hlLp.rightMargin = dp(14);
                outerItem.addView(vh.hairline, hlLp);

                outerItem.setTag(vh);
                convertView = outerItem;
            } else {
                vh = (TrackVH) convertView.getTag();
            }

            final Models.Track t = rowData.track;
            MusicService svc = MusicService.getInstance();
            boolean isCurrent = svc != null && svc.getCurrentTrack() != null && svc.getCurrentTrack().id == t.id;
            boolean isActuallyPlaying = isCurrent && svc.isPlaying();
            boolean isSelected = multiSelectMode && selectedTrackIds.contains(t.id);

            if (multiSelectMode) {
                vh.checkMark.setVisibility(View.VISIBLE);
                vh.checkMark.setText(isSelected ? "✓" : "");
                vh.checkMark.setTextColor(Color.WHITE);
                vh.checkMark.setBackground(isSelected
                        ? UiKit.roundedBg(0xFFEC4141, dp(99), 0x88FF8080, dp(1))
                        : UiKit.roundedBg(0x18FFFFFF, dp(99), 0x44FFFFFF, dp(1.5f)));
                vh.moreBtn.setVisibility(View.GONE);
            } else {
                vh.checkMark.setVisibility(View.GONE);
                vh.moreBtn.setVisibility(View.VISIBLE);
            }

            // Completely borderless transparent list; adapts density to Spotify Dark vs Apple Music Fluid Minimal
            String uiPreset = store.getUiStylePreset();
            boolean compactDensity = LocalStore.STYLE_SPOTIFY_DARK.equals(uiPreset);
            boolean audiophileDetailed = LocalStore.STYLE_AUDIOPHILE_PRO.equals(uiPreset);
            int targetRowH = dp(compactDensity ? 54 : 64);
            int targetPadV = dp(compactDensity ? 5 : 8);
            int targetCoverPx = dp(compactDensity ? 40 : 46);
            if (vh.row.getMinimumHeight() != targetRowH) {
                vh.row.setMinimumHeight(targetRowH);
                vh.row.setPadding(dp(14), targetPadV, dp(4), targetPadV);
            }
            if (vh.thumbWrap != null) {
                ViewGroup.LayoutParams tLp2 = vh.thumbWrap.getLayoutParams();
                if (tLp2 != null && tLp2.width != targetCoverPx) {
                    tLp2.width = targetCoverPx;
                    tLp2.height = targetCoverPx;
                    vh.thumbWrap.setLayoutParams(tLp2);
                }
            }

            UiKit.ThemeColors tc = activeTheme != null
                    ? activeTheme
                    : UiKit.resolveTheme(store.getEffectiveThemeKey(), null, null);
            if (isSelected) {
                vh.row.setBackgroundColor(0x263B82F6);
            } else if (isCurrent) {
                vh.row.setBackgroundColor(tc.softFill);
            } else {
                vh.row.setBackground(null);
            }
            if (vh.hairline != null) {
                boolean isLast = (position == visibleRows.size() - 1);
                vh.hairline.setVisibility((isCurrent || isSelected || isLast) ? View.INVISIBLE : View.VISIBLE);
            }

            // 2-level LRU + 240x240 disk thumb + shared album/folder + external cover priority + 7-day negative cache
            CoverCacheManager ccm = CoverCacheManager.getInstance(MainActivity.this);
            final String groupKey = CoverCacheManager.computeGroupKey(t);
            Bitmap memBmp = ccm.getFromMemory(groupKey);
            vh.thumb.setTag(groupKey);
            if (memBmp != null) {
                vh.thumb.setImageBitmap(memBmp);
            } else {
                vh.thumb.setImageDrawable(null);
                ccm.loadTrackThumbAsync(t, true, new CoverCacheManager.CoverCallback() {
                    @Override
                    public void onCoverReady(String ck, Bitmap thumbBmp, String hdPath) {
                        if (ck.equals(vh.thumb.getTag()) && thumbBmp != null) {
                            vh.thumb.setImageBitmap(thumbBmp);
                        }
                    }
                });
            }

            vh.dim.setVisibility(isCurrent ? View.VISIBLE : View.GONE);
            vh.eq.setVisibility(isCurrent ? View.VISIBLE : View.GONE);
            if (isCurrent) {
                vh.eq.setBarColor(tc.bright);
                vh.eq.setPlaying(isActuallyPlaying);
            }

            String titleDisplay = t.title;
            if (activeFilter.startsWith("albumgrp:")) {
                int tn = LibraryEngine.resolveTrackNumber(t);
                if (tn > 0) titleDisplay = String.format(Locale.US, "%02d. %s", tn, t.title);
            }
            vh.titleTv.setText(titleDisplay);
            vh.titleTv.setTextColor(isCurrent ? tc.bright : 0xFFFFFFFF);
            vh.titleTv.setTypeface(isCurrent ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);

            boolean showBadges = store.isShowListBadges() || audiophileDetailed;
            String qTag = showBadges ? UiKit.formatTrackQualityBadge(t, audiophileDetailed) : "";
            if (!qTag.isEmpty()) {
                vh.hqBadge.setText(qTag);
                vh.hqBadge.setVisibility(View.VISIBLE);
            } else {
                vh.hqBadge.setVisibility(View.GONE);
            }

            boolean hasLrc = showBadges && t.lyricsLrc != null && !t.lyricsLrc.trim().isEmpty();
            vh.lrcBadge.setVisibility(hasLrc ? View.VISIBLE : View.GONE);
            vh.subTv.setText(t.artist + " · " + Models.formatMs((long) (t.duration * 1000)));
            vh.heart.setVisibility(t.liked ? View.VISIBLE : View.GONE);

            vh.moreBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showTrackOptionsMenu(t);
                }
            });

            return convertView;
        }

        private TextView makeSubtleMicroBadge(String txt, int fill, int textColor) {
            TextView tv = new TextView(MainActivity.this);
            tv.setText(txt);
            tv.setTextColor(textColor);
            tv.setTextSize(9f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setIncludeFontPadding(false);
            tv.setPadding(dp(4), dp(1), dp(4), dp(1));
            tv.setBackground(UiKit.roundedBg(fill, dp(3), 0, 0));
            return tv;
        }

        private LinearLayout.LayoutParams subBadgeMarginLp() {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(5);
            return lp;
        }
    }

    private View makeTopIconButton(int iconType, int tintColor) {
        FrameLayout btn = new FrameLayout(this);
        btn.setBackground(UiKit.roundedBg(0xFF171B27, dp(13), 0x24FFFFFF, dp(1)));
        UiKit.IconView ico = new UiKit.IconView(this, iconType, tintColor);
        btn.addView(ico, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        UiKit.attachBounce(btn);
        return btn;
    }

    private View makeLockedHeaderButton(int iconType, String text, int startCol, int endCol, int strokeCol, int txtColor) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(8), 0, dp(9), 0);
        pill.setBackground(UiKit.gradientBg(startCol, endCol, dp(18), GradientDrawable.Orientation.TL_BR, strokeCol, dp(1)));

        UiKit.IconView ico = new UiKit.IconView(this, iconType, txtColor);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        iLp.rightMargin = dp(4);
        pill.addView(ico, iLp);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(txtColor);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setMaxLines(1);
        tv.setSingleLine(true);
        pill.addView(tv);

        UiKit.attachBounce(pill);
        return pill;
    }

    private View makeCompactIconTrigger(int iconType, String text, int fillCol, int strokeCol, int tintCol) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(11), dp(5), dp(12), dp(5));
        pill.setBackground(UiKit.roundedBg(fillCol, dp(16), strokeCol, strokeCol == 0 ? 0 : dp(1)));

        UiKit.IconView ico = new UiKit.IconView(this, iconType, tintCol);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        iLp.rightMargin = dp(5);
        pill.addView(ico, iLp);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(tintCol);
        tv.setTextSize(11f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setMaxLines(1);
        tv.setSingleLine(true);
        pill.addView(tv);

        UiKit.attachBounce(pill);
        return pill;
    }

    private void toggleImmersiveToolsBubble(boolean open) {
        immToolsOpen = open;
        if (immToolsBubble == null) return;
        if (open) {
            immToolsBubble.setVisibility(View.VISIBLE);
            immToolsBubble.setAlpha(0f);
            immToolsBubble.setTranslationY(dp(8));
            immToolsBubble.animate().alpha(1f).translationY(0f).setDuration(180).start();
        } else {
            immToolsBubble.animate().alpha(0f).translationY(dp(6)).setDuration(140)
                    .setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            if (!immToolsOpen && immToolsBubble != null) {
                                immToolsBubble.setVisibility(View.GONE);
                            }
                            if (immToolsBubble != null) immToolsBubble.animate().setListener(null);
                        }
                    }).start();
        }
    }

    private LinearLayout buildBottomNavBar() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(0xF811141E);

        // Subtle 1dp top separator line
        View divider = new View(this);
        divider.setBackgroundColor(0x1CFFFFFF);
        outer.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        final LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(dp(58));
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));

        bar.addView(makeBottomNavItem(0, R.drawable.ic_nav_library, "歌曲", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (topSearchEt != null && topSearchEt.hasFocus()) {
                    topSearchEt.clearFocus();
                    hideSoftKeyboard(topSearchEt);
                }
                if (immVisible) {
                    closeImmersiveAnimated();
                }
                openAllSongsTab();
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        bar.addView(makeBottomNavItem(1, R.drawable.ic_nav_category, "分类", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (topSearchEt != null && topSearchEt.hasFocus()) {
                    topSearchEt.clearFocus();
                    hideSoftKeyboard(topSearchEt);
                }
                if (immVisible) {
                    closeImmersiveAnimated();
                }
                returnToLibraryHome();
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        bar.addView(makeBottomNavItem(2, R.drawable.ic_nav_equalizer, "均衡器", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setActiveBottomTab(2);
                AudioConsoleDialogs.openEqualizer(MainActivity.this);
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        bar.addView(makeBottomNavItem(3, R.drawable.ic_nav_settings, "设置", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setActiveBottomTab(3);
                openSettingsSheet();
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        outer.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Safe-area inset adaptation for Android gesture bar / 3-button system navigation bar
        outer.setFitsSystemWindows(false);
        outer.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                int sysBottom = 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    sysBottom = insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom;
                } else {
                    sysBottom = insets.getSystemWindowInsetBottom();
                }
                v.setPadding(0, 0, 0, Math.max(0, sysBottom));
                return insets;
            }
        });

        setActiveBottomTab(0);
        return outer;
    }

    private View makeBottomNavItem(int idx, int vectorResId, String label, View.OnClickListener onClick) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setMinimumHeight(dp(50));
        item.setOnClickListener(onClick);
        UiKit.attachBounce(item);

        ImageView ico = new ImageView(this);
        ico.setImageResource(vectorResId);
        ico.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams icoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        icoLp.gravity = Gravity.CENTER_HORIZONTAL;
        item.addView(ico, icoLp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(10.5f);
        tv.setSingleLine(true);
        tv.setIncludeFontPadding(false);
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvLp.gravity = Gravity.CENTER_HORIZONTAL;
        tvLp.topMargin = dp(4);
        item.addView(tv, tvLp);

        bottomNavIcons[idx] = ico;
        bottomNavLabels[idx] = tv;
        return item;
    }

    /** Left Vertical Navigation Rail shown on Tablets (sw600dp+) and Landscape windows. */
    private LinearLayout buildNavigationRail() {
        LinearLayout railOuter = new LinearLayout(this);
        railOuter.setOrientation(LinearLayout.HORIZONTAL);
        railOuter.setBackgroundColor(0xFA10131D);

        final LinearLayout railCol = new LinearLayout(this);
        railCol.setOrientation(LinearLayout.VERTICAL);
        railCol.setGravity(Gravity.CENTER_HORIZONTAL);
        railCol.setPadding(dp(8), dp(14), dp(8), dp(14));

        // Compact brand note emblem at top of rail
        FrameLayout brandOrb = new FrameLayout(this);
        brandOrb.setBackground(UiKit.gradientBg(
                0x38EC4141, 0x18EC4141, dp(16), GradientDrawable.Orientation.TL_BR, 0x55FF6B6B, dp(1)));
        UiKit.IconView brandIco = new UiKit.IconView(this, UiKit.IconView.MUSIC, 0xFFFF6B6B);
        brandOrb.addView(brandIco, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        bLp.bottomMargin = dp(20);
        railCol.addView(brandOrb, bLp);

        LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        itemLp.bottomMargin = dp(10);

        railCol.addView(makeRailNavItem(0, R.drawable.ic_nav_library, "歌曲", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (topSearchEt != null && topSearchEt.hasFocus()) {
                    topSearchEt.clearFocus();
                    hideSoftKeyboard(topSearchEt);
                }
                if (immVisible) closeImmersiveAnimated();
                openAllSongsTab();
            }
        }), itemLp);

        railCol.addView(makeRailNavItem(1, R.drawable.ic_nav_category, "分类", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (topSearchEt != null && topSearchEt.hasFocus()) {
                    topSearchEt.clearFocus();
                    hideSoftKeyboard(topSearchEt);
                }
                if (immVisible) closeImmersiveAnimated();
                returnToLibraryHome();
            }
        }), itemLp);

        railCol.addView(makeRailNavItem(2, R.drawable.ic_nav_equalizer, "均衡器", new View.OnClickListener() {
            @Override public void onClick(View v) {
                setActiveBottomTab(2);
                AudioConsoleDialogs.openEqualizer(MainActivity.this);
            }
        }), itemLp);

        railCol.addView(makeRailNavItem(3, R.drawable.ic_nav_settings, "设置", new View.OnClickListener() {
            @Override public void onClick(View v) {
                setActiveBottomTab(3);
                openSettingsSheet();
            }
        }), itemLp);

        railCol.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));

        railOuter.addView(railCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // Subtle 1dp right divider
        View vDiv = new View(this);
        vDiv.setBackgroundColor(0x1CFFFFFF);
        railOuter.addView(vDiv, new LinearLayout.LayoutParams(
                dp(1), ViewGroup.LayoutParams.MATCH_PARENT));

        railOuter.setFitsSystemWindows(false);
        railOuter.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                int topI = 0, leftI = 0, botI = 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                    topI = sys.top;
                    leftI = sys.left;
                    botI = sys.bottom;
                } else {
                    topI = insets.getSystemWindowInsetTop();
                    leftI = insets.getSystemWindowInsetLeft();
                    botI = insets.getSystemWindowInsetBottom();
                }
                railCol.setPadding(dp(8) + Math.max(0, leftI), dp(14) + Math.max(0, topI), dp(8), dp(14) + Math.max(0, botI));
                return insets;
            }
        });

        return railOuter;
    }

    private View makeRailNavItem(int idx, int vectorResId, String label, View.OnClickListener onClick) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(6), dp(10), dp(6), dp(10));
        item.setMinimumHeight(dp(58));
        item.setOnClickListener(onClick);
        UiKit.attachBounce(item);

        ImageView ico = new ImageView(this);
        ico.setImageResource(vectorResId);
        ico.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams icoLp = new LinearLayout.LayoutParams(dp(23), dp(23));
        icoLp.gravity = Gravity.CENTER_HORIZONTAL;
        item.addView(ico, icoLp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11f);
        tv.setSingleLine(true);
        tv.setIncludeFontPadding(false);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvLp.gravity = Gravity.CENTER_HORIZONTAL;
        tvLp.topMargin = dp(5);
        item.addView(tv, tvLp);

        railNavItems[idx] = item;
        railNavIcons[idx] = ico;
        railNavLabels[idx] = tv;
        return item;
    }

    private void setActiveBottomTab(int activeIdx) {
        activeBottomTabIndex = activeIdx;
        UiKit.ThemeColors tc = activeTheme != null
                ? activeTheme
                : UiKit.resolveTheme(store != null ? store.getEffectiveThemeKey() : LocalStore.THEME_CRIMSON, null, null);
        int activeCol = tc.bright;
        int inactiveCol = 0xFF8C94AA; // Muted light gray
        for (int i = 0; i < 4; i++) {
            boolean on = (i == activeIdx);
            int tint = on ? activeCol : inactiveCol;
            if (bottomNavIcons[i] != null) {
                bottomNavIcons[i].setColorFilter(tint, android.graphics.PorterDuff.Mode.SRC_IN);
            }
            if (bottomNavLabels[i] != null) {
                bottomNavLabels[i].setTextColor(tint);
                bottomNavLabels[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
            if (railNavIcons[i] != null) {
                railNavIcons[i].setColorFilter(tint, android.graphics.PorterDuff.Mode.SRC_IN);
            }
            if (railNavLabels[i] != null) {
                railNavLabels[i].setTextColor(tint);
                railNavLabels[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
            if (railNavItems[i] != null) {
                railNavItems[i].setBackground(on
                        ? UiKit.roundedBg(tc.pillFill, dp(16), tc.softBorder, dp(1))
                        : null);
            }
        }
    }

    private void startDirectDriveUploadQueue(final List<GoogleDriveClient.DriveUploadItem> items, final boolean overwriteExisting) {
        if (items == null || items.isEmpty()) return;
        MusicService svc = MusicService.getInstance();
        if (svc == null) {
            startService(new Intent(this, MusicService.class));
            Toast.makeText(this, "后台传输服务正在唤醒，请 1 秒后再试", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "已加入 Google Drive 断点续传队列（共 " + items.size() + " 首），可在面板或通知栏查看速率与进度", Toast.LENGTH_LONG).show();
        svc.startBackgroundDriveUpload(items, overwriteExisting);
    }

    private void hideSoftKeyboard(View v) {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && v != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    private void openTransferBottomSheet() {
        HomeSheets.showTransferBottomSheet(this, new HomeSheets.TransferHost() {
            @Override public void onImportLocalFolder() { launchLocalFolderPicker(); }
            @Override public void onImportLocalFiles() { launchLocalImportPicker(); }
            @Override public void onUploadToPc() { openSmartUploadToPcSheet(); }
            @Override public void onWirelessSync() { openSyncDialog(); }
        });
    }

    private void openSmartUploadToPcSheet() {
        HomeSheets.showSmartUploadToPcDialog(this, store, library, new HomeSheets.UploadHost() {
            @Override
            public void onPickFilesForPcUpload(String url, String folder, boolean replaceLower) {
                pendingUploadUrl = url;
                pendingUploadFolder = folder;
                pendingReplaceLower = replaceLower;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "audio/*", "audio/flac", "audio/x-flac", "audio/wav", "audio/mpeg", "application/octet-stream"
                });
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(intent, REQ_PICK_UPLOAD_AUDIO);
            }

            @Override
            public void onPickFolderForPcUpload(String url, String folder, boolean replaceLower) {
                pendingUploadUrl = url;
                pendingUploadFolder = folder;
                pendingReplaceLower = replaceLower;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                startActivityForResult(intent, REQ_PICK_UPLOAD_FOLDER);
            }

            @Override
            public void onUploadPlaylistToPc(String url, Models.Playlist pl, List<Uri> uris, boolean replaceLower) {
                pendingUploadUrl = url;
                pendingUploadFolder = pl != null && pl.name != null && !pl.name.isEmpty() ? pl.name : "本机上传";
                pendingReplaceLower = replaceLower;
                showUploadConfirmDialog(uris);
            }

            @Override
            public void onPickFilesForDriveUpload(boolean overwriteExisting) {
                pendingDriveOverwrite = overwriteExisting;
                launchGoogleDriveSharePicker();
            }

            @Override
            public void onPickFolderForDriveUpload(boolean overwriteExisting) {
                pendingDriveOverwrite = overwriteExisting;
                launchGoogleDriveFolderPicker();
            }

            @Override
            public void onUploadPlaylistToDrive(Models.Playlist pl, List<GoogleDriveClient.DriveUploadItem> items, boolean overwriteExisting) {
                pendingDriveOverwrite = overwriteExisting;
                startDirectDriveUploadQueue(items, overwriteExisting);
            }

            @Override public void onOpenSyncAfterUpload() { openSyncDialog(); }

            @Override
            public void bindUploadProgressViews(ProgressBar pb, TextView statusTv, TextView logTv, View actionBtn, View resyncBtn) {
                activeUploadPb = pb;
                activeUploadStatusTv = statusTv;
                activeUploadLogTv = logTv;
                activeUploadPickBtn = actionBtn;
                activeUploadResyncBtn = resyncBtn;
            }
        });
    }

    private HomeSheets.SettingsHost createSettingsHost() {
        return new HomeSheets.SettingsHost() {
            @Override
            public void onAmbientBgToggled(boolean enabled) {
                onAppearanceChanged();
            }

            @Override
            public void onAppearanceChanged() {
                applyActiveTheme();
                applyImmersiveLayoutMode(isImmersiveTwoColumn());
                MusicService svc = MusicService.getInstance();
                if (svc != null && svc.getCurrentTrack() != null) {
                    applyImmersiveAmbient(svc.getCurrentTrack().themeColor, svc.getCurrentCoverBitmap());
                } else {
                    applyImmersiveAmbient(null, null);
                }
            }

            @Override
            public void onPickCustomWallpaper() {
                launchCustomWallpaperPicker();
            }

            @Override
            public void onImportLocalFolder() {
                launchLocalFolderPicker();
            }

            @Override
            public void onOpenUploadSheet() {
                openSmartUploadToPcSheet();
            }

            @Override
            public void onOpenSyncSheet() {
                openSyncDialog();
            }

            @Override
            public void onCachesCleared() {
                for (Models.Track t : library.tracks) t.lazyCoverTried = false;
                if (trackAdapter != null) trackAdapter.notifyDataSetChanged();
                if (categoryAdapter != null) categoryAdapter.notifyDataSetChanged();
                rebuildPlaylistChips();
            }

            @Override
            public void onOpenCarMode() {
                startActivity(new Intent(MainActivity.this, CarModeActivity.class));
            }

            @Override
            public void onOpenEqualizer() {
                AudioConsoleDialogs.openEqualizer(MainActivity.this);
            }

            @Override
            public void onOpenAudioOutput() {
                AudioConsoleDialogs.openAudioOutput(MainActivity.this);
            }

            @Override
            public void onCategoriesVisibilityChanged() {
                rebuildLibraryHome();
                applyFilter();
            }
        };
    }

    private void openSettingsSheet() {
        HomeSheets.showSettingsAndLibrarySheet(this, store, library, createSettingsHost());
    }

    private void showTrackOptionsMenu(final Models.Track track) {
        if (track == null) return;
        final boolean hasAlbum = track.album != null && !track.album.trim().isEmpty()
                && !"未知专辑".equals(track.album.trim());
        CoverCacheManager ccm = CoverCacheManager.getInstance(this);
        Bitmap cov = ccm.getFromMemory(CoverCacheManager.computeGroupKey(track));
        String fn = track.fileName == null ? "" : track.fileName.toLowerCase(Locale.ROOT);
        String qBadge = "";
        if (fn.endsWith(".flac")) qBadge = "FLAC";
        else if (fn.endsWith(".wav")) qBadge = "WAV";
        else if (fn.endsWith(".alac")) qBadge = "ALAC";
        else if (fn.endsWith(".ape")) qBadge = "APE";
        else if (fn.endsWith(".mp3")) qBadge = "MP3";
        else if (fn.endsWith(".m4a") || fn.endsWith(".aac")) qBadge = "AAC";
        else if (fn.endsWith(".opus")) qBadge = "OPUS";
        else if (fn.endsWith(".ogg")) qBadge = "OGG";

        HomeSheets.showTrackOptionsBottomSheet(this, track, cov, qBadge, hasAlbum, new HomeSheets.TrackOptionsHost() {
            @Override public void onPlayNext() {
                MusicService svc = MusicService.getInstance();
                if (svc != null) svc.playNext(track);
            }
            @Override public void onToggleLike() {
                toggleTrackLikedUI(track);
            }
            @Override public void onAddToPlaylist() {
                showAddToPlaylistDialog(Collections.singletonList(track.id));
            }
            @Override public void onBatchAddToPlaylist() {
                enterMultiSelect(track);
            }
            @Override public void onLyricsManager() {
                openLyricsManagerForTrack(track);
            }
            @Override public void onChangeTrackCover() {
                launchGalleryCoverPicker(track, null);
            }
            @Override public void onChangeAlbumCover() {
                if (hasAlbum) launchGalleryCoverPicker(track, track.album.trim());
            }
            @Override public void onUploadToPc() {
                if (track.localAudioPath != null && !track.localAudioPath.isEmpty()) {
                    List<Uri> one = new ArrayList<>();
                    one.add(track.localAudioPath.startsWith("content://")
                            ? Uri.parse(track.localAudioPath)
                            : Uri.fromFile(new java.io.File(track.localAudioPath)));
                    pendingUploadUrl = store.getServerUrl();
                    pendingUploadFolder = hasAlbum ? track.album.trim() : "本机上传";
                    showUploadConfirmDialog(one);
                }
            }
        });
    }

    // ==================== Efficiency Tools: Multi-Select, Sort, A-Z Jump, Playlists, M3U, Lyrics ====================

    private LinearLayout buildMultiSelectBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(10), dp(12), dp(10));
        bar.setBackground(UiKit.gradientBg(
                0xF41E263B, 0xF8131826, dp(20), GradientDrawable.Orientation.TOP_BOTTOM, 0x5560A5FA, dp(1.2f)));
        bar.setElevation(dp(16));

        multiSelectCountTv = new TextView(this);
        multiSelectCountTv.setText("已选 0 首");
        multiSelectCountTv.setTextColor(Color.WHITE);
        multiSelectCountTv.setTextSize(13.5f);
        multiSelectCountTv.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(multiSelectCountTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView selAllBtn = makeCalPill("全选");
        selAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectedTrackIds.size() >= visibleTracks.size()) {
                    selectedTrackIds.clear();
                } else {
                    for (Models.Track t : visibleTracks) selectedTrackIds.add(t.id);
                }
                updateMultiSelectBarUI();
                trackAdapter.notifyDataSetChanged();
            }
        });

        TextView addPlBtn = makeCalPill("加入歌单");
        addPlBtn.setTextColor(Color.WHITE);
        addPlBtn.setBackground(UiKit.roundedBg(0xFFEC4141, dp(14), 0x66FF8080, dp(1)));
        addPlBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectedTrackIds.isEmpty()) {
                    Toast.makeText(MainActivity.this, "请至少勾选 1 首歌曲", Toast.LENGTH_SHORT).show();
                    return;
                }
                showAddToPlaylistDialog(new ArrayList<>(selectedTrackIds));
            }
        });

        TextView cancelBtn = makeCalPill("取消");
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { exitMultiSelect(); }
        });

        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.leftMargin = dp(6);
        bar.addView(selAllBtn, bLp);
        bar.addView(addPlBtn, bLp);
        bar.addView(cancelBtn, bLp);
        return bar;
    }

    private void enterMultiSelect(Models.Track initial) {
        multiSelectMode = true;
        selectedTrackIds.clear();
        if (initial != null) selectedTrackIds.add(initial.id);
        if (floatingMiniPlayerDock != null) floatingMiniPlayerDock.setVisibility(View.GONE);
        if (multiSelectBar != null) multiSelectBar.setVisibility(View.VISIBLE);
        updateMultiSelectBarUI();
        trackAdapter.notifyDataSetChanged();
    }

    private void exitMultiSelect() {
        if (!multiSelectMode) return;
        multiSelectMode = false;
        selectedTrackIds.clear();
        if (multiSelectBar != null) multiSelectBar.setVisibility(View.GONE);
        if (floatingMiniPlayerDock != null) floatingMiniPlayerDock.setVisibility(View.VISIBLE);
        trackAdapter.notifyDataSetChanged();
    }

    private void toggleTrackSelected(int trackId) {
        if (selectedTrackIds.contains(trackId)) selectedTrackIds.remove(trackId);
        else selectedTrackIds.add(trackId);
        if (selectedTrackIds.isEmpty()) {
            exitMultiSelect();
        } else {
            updateMultiSelectBarUI();
            trackAdapter.notifyDataSetChanged();
        }
    }

    private void updateMultiSelectBarUI() {
        if (multiSelectCountTv != null) {
            multiSelectCountTv.setText("已选 " + selectedTrackIds.size() + " 首");
        }
    }

    private void playCurrentScope(boolean shuffle) {
        List<Models.Track> target;
        if ("flat_folders".equals(browseMode) && activeFilter.isEmpty()) {
            target = new ArrayList<>(library.tracks);
        } else {
            target = new ArrayList<>(visibleTracks);
        }
        if (target.isEmpty()) {
            Toast.makeText(this, "当前列表暂时没有歌曲", Toast.LENGTH_SHORT).show();
            return;
        }
        MusicService svc = MusicService.getInstance();
        if (svc != null) {
            if (shuffle) {
                svc.setQueueAndPlayShuffled(target);
            } else {
                svc.setQueueAndPlay(target, 0);
            }
            openImmersiveAnimated();
            onStateChanged();
        }
    }

    private void scrollToAlphabetLetter(char letter) {
        if (categoryGridView != null && categoryGridView.getVisibility() == View.VISIBLE) {
            for (int i = 0; i < visibleCategories.size(); i++) {
                char c = LibraryEngine.getSortInitial(visibleCategories.get(i).name);
                if (letter == '#' ? (c == '#') : (c >= letter && c != '#')) {
                    categoryGridView.setSelection(i);
                    return;
                }
            }
            if (!visibleCategories.isEmpty()) categoryGridView.setSelection(visibleCategories.size() - 1);
            return;
        }
        if (trackListView != null && trackListView.getVisibility() == View.VISIBLE) {
            for (int i = 0; i < visibleRows.size(); i++) {
                LibraryEngine.AlbumDetailRow r = visibleRows.get(i);
                if (r.isHeader || r.track == null) continue;
                char c = LibraryEngine.getSortInitial(r.track.title);
                if (letter == '#' ? (c == '#') : (c >= letter && c != '#')) {
                    trackListView.setSelection(i);
                    return;
                }
            }
            if (!visibleRows.isEmpty()) trackListView.setSelection(visibleRows.size() - 1);
        }
    }

    private void showSortPickerDialog() {
        final String scope = currentSortScope();
        String defSort = "all_songs".equals(browseMode) ? LibraryEngine.SORT_TITLE : LibraryEngine.SORT_TRACK;
        final String currentMode = store.getSortMode(scope, defSort);
        final String[] keys = new String[]{
                LibraryEngine.SORT_TRACK, LibraryEngine.SORT_TITLE,
                LibraryEngine.SORT_ADDED, LibraryEngine.SORT_FORMAT
        };
        final String[] labels = new String[]{
                "按曲目序号",
                "按歌名排序",
                "按添加时间",
                "按音质排序"
        };
        final int[] icons = new int[]{
                UiKit.IconView.DISC, UiKit.IconView.MUSIC,
                UiKit.IconView.CLOCK, UiKit.IconView.EQUALIZER
        };
        List<HomeSheets.SheetAction> acts = new ArrayList<>();
        for (int i = 0; i < keys.length; i++) {
            final String k = keys[i];
            boolean on = k.equals(currentMode);
            acts.add(new HomeSheets.SheetAction(
                    icons[i],
                    on ? 0xFFFF6B6B : 0xFF94A3B8,
                    labels[i],
                    on ? "当前" : null,
                    new Runnable() {
                        @Override public void run() {
                            store.setSortMode(scope, k);
                            applyFilter();
                        }
                    }
            ));
        }
        HomeSheets.showActionMenuBottomSheet(this, "排序方式", null, acts);
    }

    private void toggleTrackLikedUI(Models.Track track) {
        if (track == null) return;
        boolean next = store.toggleTrackLiked(track.id);
        track.liked = next;
        for (Models.Track lt : library.tracks) {
            if (lt.id == track.id) { lt.liked = next; break; }
        }
        MusicService svc = MusicService.getInstance();
        if (svc != null) svc.updateTrackLikedNow(track.id, next);
        rebuildLibraryHome();
        rebuildPlaylistsHome();
        if ("smart:liked".equals(activeFilter)) applyFilter();
        else trackAdapter.notifyDataSetChanged();
        onStateChanged();
        Toast.makeText(this, next ? "已加入「我喜欢」❤" : "已取消喜欢", Toast.LENGTH_SHORT).show();
    }

    private void showPlayerMoreMenu(final Models.Track track) {
        if (track == null) return;
        MusicService svc = MusicService.getInstance();
        Bitmap cov = svc != null ? svc.getCurrentCoverBitmap() : null;
        MusicService.AudioChainSnapshot snap = svc != null ? svc.getAudioChainSnapshot() : null;
        HomeSheets.showPlayerMoreBottomSheet(this, track, cov, snap, new HomeSheets.PlayerMoreHost() {
            @Override public void onLyricsManager() {
                openLyricsManagerForTrack(track);
            }
            @Override public void onAddToPlaylist() {
                showAddToPlaylistDialog(Collections.singletonList(track.id));
            }
            @Override public void onChangeCover() {
                launchGalleryCoverPicker(track, null);
            }
            @Override public void onOpenAppearance() {
                HomeSheets.showAppearanceSheet(MainActivity.this, store, createSettingsHost());
            }
            @Override public void onAudioChain() {
                MusicService s = MusicService.getInstance();
                if (s != null) AudioConsoleDialogs.showAudioChainSheet(MainActivity.this, s);
            }
            @Override public void onOpenEqualizer() {
                AudioConsoleDialogs.openEqualizer(MainActivity.this);
            }
            @Override public void onOpenAudioOutput() {
                AudioConsoleDialogs.openAudioOutput(MainActivity.this);
            }
        });
    }

    private void openLyricsManagerForTrack(final Models.Track track) {
        LyricsManagerDialogs.showLyricsManagerMenu(this, track, store, new LyricsManagerDialogs.LyricsHost() {
            @Override
            public void onLyricsApplied(Models.Track t, String newLyrics) {
                applyLyricsLocally(t, newLyrics);
            }

            @Override
            public void onPickLocalLrcFile(Models.Track t) {
                pendingLrcTargetTrack = t;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                try {
                    startActivityForResult(intent, REQ_PICK_LOCAL_LRC);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "无法打开文件选择器：" + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void applyLyricsLocally(Models.Track target, String newLyrics) {
        if (target == null) return;
        target.lyricsLrc = newLyrics;
        for (Models.Track lt : library.tracks) {
            if (lt.id == target.id) { lt.lyricsLrc = newLyrics; break; }
        }
        MusicService svc = MusicService.getInstance();
        if (svc != null) svc.updateTrackLyricsNow(target.id, newLyrics);
        lastRenderedLyricsHash = 0; // force lyricView refresh
        onStateChanged();
    }

    private void showCreatePlaylistDialog() {
        HomeSheets.showInputBottomSheet(this, "新建歌单", "输入歌单名称", "创建", new HomeSheets.InputCallback() {
            @Override public void onSubmit(String name) {
                store.createOrAddTracksToPlaylist(Collections.<Integer>emptyList(), -1, name);
                reloadLibrary();
                Toast.makeText(MainActivity.this, "已创建歌单「" + name + "」", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showAddToPlaylistDialog(final List<Integer> trackIds) {
        if (trackIds == null || trackIds.isEmpty()) return;
        List<HomeSheets.SheetAction> acts = new ArrayList<>();
        acts.add(new HomeSheets.SheetAction(UiKit.IconView.PLUS, 0xFFFF6B6B, "新建歌单并加入", null, new Runnable() {
            @Override public void run() {
                HomeSheets.showInputBottomSheet(MainActivity.this, "新建歌单", "输入新歌单名称", "创建并加入", new HomeSheets.InputCallback() {
                    @Override public void onSubmit(String name) {
                        store.createOrAddTracksToPlaylist(trackIds, -1, name);
                        exitMultiSelect();
                        reloadLibrary();
                        Toast.makeText(MainActivity.this, "已加入新歌单「" + name + "」", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }));
        for (final Models.Playlist p : library.playlists) {
            acts.add(new HomeSheets.SheetAction(
                    UiKit.IconView.QUEUE, 0xFF93C5FD, p.name, countPlaylistTracks(p.id) + " 首",
                    new Runnable() {
                        @Override public void run() {
                            store.createOrAddTracksToPlaylist(trackIds, p.id, p.name);
                            exitMultiSelect();
                            reloadLibrary();
                            Toast.makeText(MainActivity.this, "已加入歌单「" + p.name + "」", Toast.LENGTH_SHORT).show();
                        }
                    }));
        }
        HomeSheets.showActionMenuBottomSheet(this, "加入歌单", "已选 " + trackIds.size() + " 首歌曲", acts);
    }

    private void showPlaylistToolsMenu(final Models.Playlist pl) {
        if (pl == null) return;
        List<HomeSheets.SheetAction> acts = new ArrayList<>();
        acts.add(new HomeSheets.SheetAction(UiKit.IconView.SLIDERS, 0xFF93C5FD, "调整顺序", null, new Runnable() {
            @Override public void run() { showPlaylistReorderDialog(pl); }
        }));
        acts.add(new HomeSheets.SheetAction(UiKit.IconView.SYNC, 0xFF34D399, "歌单去重", null, new Runnable() {
            @Override public void run() {
                int removed = store.deduplicatePlaylist(pl.id);
                reloadLibrary();
                Toast.makeText(MainActivity.this,
                        removed > 0 ? ("已移除 " + removed + " 首重复曲目") : "歌单内没有重复曲目 ✓",
                        Toast.LENGTH_SHORT).show();
            }
        }));
        acts.add(new HomeSheets.SheetAction(UiKit.IconView.UPLOAD, 0xFFFBBF24, "导出歌单", null, new Runnable() {
            @Override public void run() { launchExportM3uPicker(pl); }
        }));
        HomeSheets.showActionMenuBottomSheet(this, pl.name, "歌单管理", acts);
    }

    private void showPlaylistReorderDialog(final Models.Playlist pl) {
        final List<Models.Track> list = new ArrayList<>(LibraryEngine.getOrderedPlaylistTracks(library.tracks, pl));
        if (list.size() <= 1) {
            Toast.makeText(this, "歌单内歌曲不足 2 首，无需调整顺序", Toast.LENGTH_SHORT).show();
            return;
        }
        final ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setDividerHeight(dp(5));
        lv.setBackgroundColor(0xFF131620);
        lv.setPadding(dp(10), dp(10), dp(10), dp(10));

        final BaseAdapter[] adRef = new BaseAdapter[1];
        adRef[0] = new BaseAdapter() {
            @Override public int getCount() { return list.size(); }
            @Override public Object getItem(int pos) { return list.get(pos); }
            @Override public long getItemId(int pos) { return list.get(pos).id; }

            @Override
            public View getView(final int pos, View convertView, ViewGroup parent) {
                Models.Track t = list.get(pos);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(8), dp(8), dp(8));
                row.setBackground(UiKit.roundedBg(0xFF1B2030, dp(12), 0x1AFFFFFF, dp(1)));

                TextView idxTv = new TextView(MainActivity.this);
                idxTv.setText(String.valueOf(pos + 1));
                idxTv.setTextColor(0xFF8E96AD);
                idxTv.setTextSize(12f);
                idxTv.setWidth(dp(26));
                row.addView(idxTv);

                TextView nameTv = new TextView(MainActivity.this);
                nameTv.setText(t.title);
                nameTv.setTextColor(Color.WHITE);
                nameTv.setTextSize(13.5f);
                nameTv.setSingleLine(true);
                nameTv.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView upBtn = makeCalPill("↑");
                upBtn.setAlpha(pos > 0 ? 1f : 0.35f);
                upBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (pos > 0) {
                            Collections.swap(list, pos, pos - 1);
                            adRef[0].notifyDataSetChanged();
                        }
                    }
                });
                TextView downBtn = makeCalPill("↓");
                downBtn.setAlpha(pos < list.size() - 1 ? 1f : 0.35f);
                downBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (pos < list.size() - 1) {
                            Collections.swap(list, pos, pos + 1);
                            adRef[0].notifyDataSetChanged();
                        }
                    }
                });
                TextView topBtn = makeCalPill("顶");
                topBtn.setAlpha(pos > 0 ? 1f : 0.35f);
                topBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (pos > 0) {
                            Models.Track moved = list.remove(pos);
                            list.add(0, moved);
                            adRef[0].notifyDataSetChanged();
                        }
                    }
                });

                LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                btnLp.leftMargin = dp(5);
                row.addView(upBtn, btnLp);
                row.addView(downBtn, btnLp);
                row.addView(topBtn, btnLp);
                return row;
            }
        };
        lv.setAdapter(adRef[0]);
        lv.setBackgroundColor(Color.TRANSPARENT);
        lv.setPadding(0, dp(4), 0, dp(4));
        int lvH = Math.min(dp(380), dp(54) * Math.min(list.size(), 7));
        lv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, lvH));

        Dialog reorderDlg = HomeSheets.createCustomBottomSheet(this, "调整歌单顺序", pl.name, lv, "保存顺序", new Runnable() {
            @Override public void run() {
                List<Integer> ids = new ArrayList<>();
                for (Models.Track t : list) ids.add(t.id);
                store.updatePlaylistTrackOrder(pl.id, ids);
                reloadLibrary();
                Toast.makeText(MainActivity.this, "已保存歌单排序", Toast.LENGTH_SHORT).show();
            }
        });
        reorderDlg.show();
    }

    private void launchImportM3uPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_IMPORT_M3U);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开文件选择器：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void launchExportM3uPicker(Models.Playlist pl) {
        pendingExportPlaylist = pl;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/x-mpegurl");
        String safeName = (pl.name == null ? "CloudTune" : pl.name.replaceAll("[\\\\/:*?\"<>|]", "_")) + ".m3u8";
        intent.putExtra(Intent.EXTRA_TITLE, safeName);
        try {
            startActivityForResult(intent, REQ_EXPORT_M3U);
        } catch (Exception e) {
            Toast.makeText(this, "无法创建导出文件：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void showAlbumOptionsMenu(final String albumName) {
        if (albumName == null || albumName.trim().isEmpty()) return;
        List<HomeSheets.SheetAction> acts = new ArrayList<>();
        acts.add(new HomeSheets.SheetAction(UiKit.IconView.IMAGE, 0xFFF472B6, "更换专辑封面", null, new Runnable() {
            @Override public void run() {
                launchGalleryCoverPicker(null, albumName.trim());
            }
        }));
        HomeSheets.showActionMenuBottomSheet(this, albumName.trim(), "专辑操作", acts);
    }

    private void launchCustomWallpaperPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            startActivityForResult(intent, REQ_PICK_PLAYER_WALLPAPER);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开手机相册：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void applyCustomWallpaperFromGallery(final Uri imgUri) {
        Toast.makeText(this, "正在应用播放页壁纸...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    try (java.io.InputStream is = getContentResolver().openInputStream(imgUri)) {
                        if (is != null) android.graphics.BitmapFactory.decodeStream(is, null, bounds);
                    }
                    int sample = 1;
                    int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
                    while (maxDim / sample > 1600) sample *= 2;
                    android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
                    opts.inSampleSize = sample;
                    Bitmap bmp = null;
                    try (java.io.InputStream is = getContentResolver().openInputStream(imgUri)) {
                        if (is != null) bmp = android.graphics.BitmapFactory.decodeStream(is, null, opts);
                    }
                    if (bmp != null) {
                        java.io.File out = store.getCustomWallpaperFile();
                        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                            bmp.compress(Bitmap.CompressFormat.JPEG, 90, fos);
                            fos.flush();
                            ok = true;
                        }
                        bmp.recycle();
                    }
                } catch (Throwable ignored) {}
                final boolean savedOk = ok;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!savedOk) {
                            Toast.makeText(MainActivity.this, "读取图片失败，请换一张重试", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (cachedCustomWallpaper != null && !cachedCustomWallpaper.isRecycled()) {
                            cachedCustomWallpaper.recycle();
                        }
                        cachedCustomWallpaper = null;
                        store.setPlayerBgMode(LocalStore.PLAYER_BG_WALLPAPER);
                        MusicService svc = MusicService.getInstance();
                        if (svc != null && svc.getCurrentTrack() != null) {
                            applyImmersiveAmbient(svc.getCurrentTrack().themeColor, svc.getCurrentCoverBitmap());
                        } else {
                            applyImmersiveAmbient(null, null);
                        }
                        Toast.makeText(MainActivity.this, "已更换播放页壁纸", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }, "CloudTune-Wallpaper").start();
    }

    private void launchGalleryCoverPicker(Models.Track track, String albumName) {
        pendingCoverTargetTrack = track;
        pendingCoverTargetAlbum = albumName;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            startActivityForResult(intent, REQ_PICK_CUSTOM_COVER);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开手机相册：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void applyCustomCoverFromGallery(final Uri imgUri) {
        final Models.Track targetTrack = pendingCoverTargetTrack;
        final String targetAlbum = pendingCoverTargetAlbum;
        pendingCoverTargetTrack = null;
        pendingCoverTargetAlbum = null;
        if (targetTrack == null && (targetAlbum == null || targetAlbum.isEmpty())) return;

        Toast.makeText(this, "正在保存并生成秒开缩略图...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                CoverCacheManager ccm = CoverCacheManager.getInstance(MainActivity.this);
                String cacheKey = (targetAlbum != null && !targetAlbum.isEmpty())
                        ? ("alb_manual:" + targetAlbum.toLowerCase(Locale.ROOT))
                        : CoverCacheManager.computeGroupKey(targetTrack);
                final java.io.File saved = ccm.saveCustomCoverFromUri(imgUri, cacheKey);
                if (saved == null) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this, "读取所选图片失败，请换一张 JPG/PNG 图片重试", Toast.LENGTH_LONG).show();
                        }
                    });
                    return;
                }
                int updatedCount = 0;
                try {
                    LocalStore.LibraryData freshLib = store.loadLibrary();
                    for (Models.Track item : freshLib.tracks) {
                        boolean match = false;
                        if (targetAlbum != null && !targetAlbum.isEmpty()) {
                            match = item.album != null && item.album.trim().equalsIgnoreCase(targetAlbum);
                        } else if (targetTrack != null) {
                            match = (item.id == targetTrack.id);
                        }
                        if (match) {
                            String oldKey = CoverCacheManager.computeGroupKey(item);
                            ccm.evictKey(oldKey);
                            item.coverFile = saved.getName();
                            item.localCoverPath = saved.getAbsolutePath();
                            item.lazyCoverTried = true;
                            updatedCount++;
                        }
                    }
                    store.saveLibrary(freshLib);
                } catch (Throwable ignored) {
                }

                final int finalCnt = updatedCount;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        reloadLibrary();
                        MusicService svc = MusicService.getInstance();
                        if (svc != null) {
                            svc.syncMetadataFromLibrary(library.tracks);
                        }
                        onStateChanged();
                        Toast.makeText(MainActivity.this, "已更换封面（共更新 " + Math.max(1, finalCnt) + " 首）", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }, "CloudTune-CustomCover").start();
    }

    private View makeCompactVectorPill(int iconType, String text, int startCol, int endCol, int strokeCol, int txtColor) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(9), dp(6.5f), dp(11), dp(6.5f));
        pill.setBackground(UiKit.gradientBg(startCol, endCol, dp(18), GradientDrawable.Orientation.TL_BR, strokeCol, dp(1)));

        UiKit.IconView ico = new UiKit.IconView(this, iconType, txtColor);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        iLp.rightMargin = dp(4);
        pill.addView(ico, iLp);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(txtColor);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        pill.addView(tv);

        UiKit.attachBounce(pill);
        return pill;
    }

    private View makeVectorPillButton(int iconType, String text, int startCol, int endCol, int strokeCol, int txtColor) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(12), dp(7), dp(14), dp(7));
        pill.setBackground(UiKit.gradientBg(startCol, endCol, dp(20), GradientDrawable.Orientation.TL_BR, strokeCol, dp(1)));

        UiKit.IconView ico = new UiKit.IconView(this, iconType, txtColor);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        iLp.rightMargin = dp(5);
        pill.addView(ico, iLp);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(txtColor);
        tv.setTextSize(13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        pill.addView(tv);

        UiKit.attachBounce(pill);
        return pill;
    }

    private FrameLayout makeCircleIconBtn(int iconType, int sizePx, int fill, int stroke, int iconColor) {
        FrameLayout btn = new FrameLayout(this);
        btn.setBackground(UiKit.roundedBg(fill, dp(99), stroke, dp(1)));
        UiKit.IconView ico = new UiKit.IconView(this, iconType, iconColor);
        int icoSize = Math.round(sizePx * 0.56f);
        btn.addView(ico, new FrameLayout.LayoutParams(icoSize, icoSize, Gravity.CENTER));
        UiKit.attachBounce(btn);
        return btn;
    }

    private TextView makeCalPill(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xD8FFFFFF);
        tv.setTextSize(11.5f);
        tv.setPadding(dp(11), dp(4.5f), dp(11), dp(4.5f));
        tv.setBackground(UiKit.roundedBg(0x1DFFFFFF, dp(14), 0x26FFFFFF, dp(1)));
        UiKit.attachBounce(tv);
        return tv;
    }

    private void updateBilingualPillState() {
        if (immBilingualBtn == null || lyricView == null) return;
        boolean hasTr = lyricView.hasAnyTranslation();
        if (!hasTr) {
            immBilingualBtn.setVisibility(View.GONE);
            return;
        }
        immBilingualBtn.setVisibility(View.VISIBLE);
        boolean on = lyricView.isShowTranslation();
        immBilingualBtn.setText(on ? "译 双语" : "译 原文");
        immBilingualBtn.setBackground(on
                ? UiKit.roundedBg(0x44EC4141, dp(14), 0x88FF7A7A, dp(1))
                : UiKit.roundedBg(0x1DFFFFFF, dp(14), 0x26FFFFFF, dp(1)));
        immBilingualBtn.setTextColor(on ? Color.WHITE : 0xB8FFFFFF);
    }

    private void updateOffsetPillLabel(double offsetSec) {
        if (immOffsetLabelTv == null) return;
        String sign = offsetSec > 0.01 ? "+" : "";
        immOffsetLabelTv.setText(String.format(Locale.US, "词 %s%.1fs", sign, offsetSec));
        boolean shifted = Math.abs(offsetSec) > 0.01;
        immOffsetLabelTv.setTextColor(shifted ? 0xFFFDE047 : 0xD8FFFFFF);
    }

    private void adjustCurrentLyricOffset(double deltaSec) {
        MusicService svc = MusicService.getInstance();
        if (svc == null || svc.getCurrentTrack() == null) return;
        final Models.Track cur = svc.getCurrentTrack();
        final double next = Double.isNaN(deltaSec)
                ? 0.0
                : Math.round((cur.lyricsOffset + deltaSec) * 10.0) / 10.0;
        cur.lyricsOffset = next;
        for (Models.Track t : library.tracks) {
            if (t.id == cur.id) {
                t.lyricsOffset = next;
                break;
            }
        }
        updateOffsetPillLabel(next);
        lyricView.updateTimeMs(svc.getCurrentPositionMs(), next);
        store.updateTrackLyricsOffset(cur.id, next);

        final String serverUrl = store.getServerUrl();
        new Thread(new Runnable() {
            @Override
            public void run() {
                SyncManager.pushLyricsOffsetQuietly(serverUrl, cur.id, next);
            }
        }).start();

        String tip = Double.isNaN(deltaSec)
                ? "歌词时间已归零 (0.0s)"
                : (deltaSec > 0 ? "歌词已提前 0.5s" : "歌词已延后 0.5s") + String.format(Locale.US, "（当前 %+.1fs）", next);
        Toast.makeText(this, tip, Toast.LENGTH_SHORT).show();
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
