import { apiRequest, escapeHtml, formatSize, formatTime, showToast } from "./api.js";
import { applyStaticI18n, isEn, setLang, t, translateSubtree } from "./i18n.js";
import {
  BUILTIN_CATEGORIES,
  buildAlbumArtistsIndex,
  buildAlbumsIndex,
  buildArtistsIndex,
  buildFlatFolders,
  buildFolderTree,
  buildGenresIndex,
  buildSmartPlaylists,
  buildYearsIndex,
  collectAllNodeTracks,
  getInitialLetter,
  getTreeNodeByPath,
  groupAlbumTracksByDisc,
  matchCustomCategoryTracks,
  splitArtistNames,
} from "./library.js";
import { MusicPlayer } from "./player.js";
import { SVG, getPlGradient, qualityScoreForSort, setSliderFill } from "./ui_helpers.js";
import { THEME_PRESETS, renderAppearanceView, renderCloudView, renderEqualizerView, renderSettingsView, renderSyncView } from "./views_extra.js";

const AZ_LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#".split("");

class CloudTuneDesktopApp {
  constructor() {
    this.tracks = [];
    this.playlists = [];
    this.serverInfo = null;
    this.syncStatus = null;
    this.gdriveStatus = null;
    this.cloudLibrary = null;
    this.cloudLoading = false;
    this.cloudFolderFilter = "ALL";
    this.customCatConfig = { hidden_builtins: [], custom_items: [] };

    this.currentView = localStorage.getItem("ct_active_view") || "library";
    this.searchQuery = "";
    this.sortField = "default";
    this.sortDir = "asc";
    this.azFilter = "";
    this.treeCurrentPath = "";

    // Multi-select bulk mode
    this.bulkMode = false;
    this.selectedIds = new Set();

    // Right 3rd-column dock
    this.dockOpen = localStorage.getItem("ct_dock_open") === "1";
    this.dockTab = localStorage.getItem("ct_dock_tab") || "queue";

    // Immersive lyrics & visualizer
    this._userScrollingLyrics = false;
    this._lyricScrollTimer = null;
    this._vizRaf = 0;
    this._vizBars = new Float32Array(30);
    this._animateNextRender = true;
    this._showBilingual = localStorage.getItem("ct_show_bilingual") !== "0";
    this._lyricFont = localStorage.getItem("ct_lyric_font") || "sans";
    this._coverStyle = localStorage.getItem("ct_cover_style") || "square";

    // Personalization & appearance settings
    this.uiStyle = localStorage.getItem("ct_ui_style") || "apple";
    this.showQualityBadge = localStorage.getItem("ct_show_quality_badge") === "1";
    this.themePreset = localStorage.getItem("ct_theme_preset") || "red";
    this.themeAutoCover = localStorage.getItem("ct_theme_auto_cover") === "1";
    this.bgMode = localStorage.getItem("ct_bg_mode") || (this.uiStyle === "apple" ? "glow" : "pure");
    this.bgDim = Number(localStorage.getItem("ct_bg_dim") || "0.72");
    this.bgBlur = Number(localStorage.getItem("ct_bg_blur") || "10");
    this.hasCustomBg = false;
    this._customBgRev = Date.now();
    this._lyricY = 0;
    this._lyricTargetY = 0;
    this._lyricMaxY = 0;
    this._lyricVpH = 0;
    this._lyricNodes = [];
    this._lyricCenters = [];
    this._lyricRaf = 0;
    this._lyricLastTs = 0;
    this._lastVizDrawTs = 0;
    this._blurBgCache = new Map();
    this._sse = null;
    this._pollTimer = null;
    this._searchDebounce = null;

    this.player = new MusicPlayer({
      onTrackChange: (track, lines) => this._onTrackChange(track, lines),
      onStateChange: (st) => this._onPlayStateChange(st),
      onProgress: (p) => this._onProgress(p),
      onLyricActive: (idx) => this._onLyricActive(idx),
      onQueueChange: () => this._renderAllQueues(),
      onDspChange: (dsp) => this._syncEqBadge(dsp),
      onError: (msg) => showToast(msg, "warn"),
    });
  }

  async init() {
    this._initStaticIcons();
    this._applyDockState(this.dockOpen, false);
    this._applyCoverStyle(this._coverStyle, false);
    this._applyAppearance();
    this._bindGlobalEvents();
    this._connectDesktopEvents();

    const [, desktopState, customCfg] = await Promise.all([
      this.refreshAll(),
      apiRequest("/api/desktop/state").catch(() => ({})),
      apiRequest("/api/system/custom-categories").catch(() => ({ hidden_builtins: [], custom_items: [] })),
    ]);

    if (customCfg && typeof customCfg === "object") {
      this.customCatConfig = {
        hidden_builtins: Array.isArray(customCfg.hidden_builtins) ? customCfg.hidden_builtins : [],
        custom_items: Array.isArray(customCfg.custom_items) ? customCfg.custom_items : [],
      };
    }

    if (desktopState?.cover_style) this._applyCoverStyle(desktopState.cover_style, false);
    if (desktopState?.lyric_font) this._applyLyricFont(desktopState.lyric_font, false);
    if (desktopState?.show_bilingual !== undefined) {
      this._showBilingual = Boolean(desktopState.show_bilingual);
      document.body.classList.toggle("hide-trans", !this._showBilingual);
    }
    if (desktopState?.ui_style) this.uiStyle = desktopState.ui_style;
    if (desktopState?.show_quality_badge !== undefined) this.showQualityBadge = Boolean(desktopState.show_quality_badge);
    if (desktopState?.theme_preset) this.themePreset = desktopState.theme_preset;
    if (desktopState?.theme_auto_cover !== undefined) this.themeAutoCover = Boolean(desktopState.theme_auto_cover);
    if (desktopState?.bg_mode) this.bgMode = desktopState.bg_mode;
    if (desktopState?.bg_dim !== undefined) this.bgDim = Number(desktopState.bg_dim);
    if (desktopState?.bg_blur !== undefined) this.bgBlur = Number(desktopState.bg_blur);
    if (desktopState?.has_custom_bg !== undefined) this.hasCustomBg = Boolean(desktopState.has_custom_bg);

    this.player.restoreState(this.tracks, desktopState);
    this._applyAppearance();
    this._syncVolumeUi();
    this._syncEqBadge(this.player.getDspState());
    applyStaticI18n();

    if (this.currentView.startsWith("playlist:")) {
      const pid = Number(this.currentView.split(":")[1]);
      if (!this.playlists.some((p) => p.id === pid)) this.currentView = "library";
    }
    this.navigate(this.currentView, { skipSave: true });
    this._refreshSyncStatusQuiet();
    this.refreshGdriveStatus();
  }

  _initStaticIcons() {
    document.getElementById("btnPlayPause").innerHTML = SVG.play;
    document.getElementById("btnImmPlayPause").innerHTML = SVG.playLg;
    document.getElementById("btnPlayMode").innerHTML = SVG.loop;
    document.getElementById("btnImmMode").innerHTML = SVG.loop;
    document.getElementById("btnMute").innerHTML = SVG.vol;
    this._applyLyricFont(this._lyricFont, false);
  }

  _syncEqBadge(dsp) {
    const el = document.getElementById("navBadgeEq");
    if (el) el.classList.toggle("hidden", !dsp?.enabled);
  }

  _syncVolumeUi() {
    const volBar = document.getElementById("volumeBar");
    const volPct = document.getElementById("volumePct");
    const muteBtn = document.getElementById("btnMute");
    const v = this.player.audio.muted ? 0 : this.player.audio.volume;
    if (volBar) {
      volBar.value = String(this.player.audio.volume);
      setSliderFill(volBar, v * 100);
    }
    if (volPct) volPct.textContent = `${Math.round(v * 100)}%`;
    if (muteBtn) muteBtn.innerHTML = this.player.audio.muted || v === 0 ? SVG.mute : SVG.vol;
  }

  setLanguage(lang) {
    setLang(lang);
    applyStaticI18n();
    this._applyLyricFont(this._lyricFont, false);
    this._applyCoverStyle(this._coverStyle, false);
    this.renderCurrentView();
    this._renderAllQueues();
  }

  _applyLyricFont(mode, persist = true) {
    this._lyricFont = mode || "serif";
    document.body.classList.remove("lrc-font-kai", "lrc-font-sans");
    if (this._lyricFont === "kai") document.body.classList.add("lrc-font-kai");
    else if (this._lyricFont === "sans") document.body.classList.add("lrc-font-sans");
    const labels = { serif: "思源宋", kai: "华文楷", sans: "思源黑" };
    const btn = document.getElementById("btnImmFont");
    if (btn) btn.textContent = t(labels[this._lyricFont] || "思源宋");
    localStorage.setItem("ct_lyric_font", this._lyricFont);
    if (persist) apiRequest("/api/desktop/state", { method: "POST", body: { lyric_font: this._lyricFont } }).catch(() => {});
  }

  _applyCoverStyle(style, persist = true) {
    const valid = ["square", "vinyl", "lyrics_focus"].includes(style) ? style : "square";
    this._coverStyle = valid;
    document.getElementById("coverStageWrap")?.classList.toggle("hidden", valid !== "square");
    document.getElementById("turntableWrap")?.classList.toggle("hidden", valid !== "vinyl");
    document.getElementById("immersiveOverlay")?.classList.toggle("mode-lyrics-focus", valid === "lyrics_focus");
    const btn = document.getElementById("btnImmCoverStyle");
    const labels = { square: "方形封面", vinyl: "黑胶唱片", lyrics_focus: "大字歌词" };
    if (btn) btn.textContent = t(labels[valid] || "方形封面");
    localStorage.setItem("ct_cover_style", valid);
    if (persist) apiRequest("/api/desktop/state", { method: "POST", body: { cover_style: valid } }).catch(() => {});
    if (!document.getElementById("immersiveOverlay")?.classList.contains("hidden")) {
      requestAnimationFrame(() => {
        this._cacheLyricMetrics();
        this._scrollLyricIndexToCenter(Math.max(0, this.player.activeLyricIdx), "instant");
      });
    }
  }

  _boostHexForDark(hex) {
    const clean = String(hex || "").replace("#", "").trim();
    if (!/^[0-9a-fA-F]{6}$/.test(clean)) return { c1: "#ec4141", c2: "#ff6b6b" };
    let r = parseInt(clean.slice(0, 2), 16) / 255;
    let g = parseInt(clean.slice(2, 4), 16) / 255;
    let b = parseInt(clean.slice(4, 6), 16) / 255;
    const max = Math.max(r, g, b), min = Math.min(r, g, b);
    let h = 0, s = 0, l = (max + min) / 2;
    if (max !== min) {
      const d = max - min;
      s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
      if (max === r) h = ((g - b) / d + (g < b ? 6 : 0)) / 6;
      else if (max === g) h = ((b - r) / d + 2) / 6;
      else h = ((r - g) / d + 4) / 6;
    }
    const hslToHex = (hh, ss, ll) => {
      const hue2rgb = (p, q, t) => {
        if (t < 0) t += 1;
        if (t > 1) t -= 1;
        if (t < 1 / 6) return p + (q - p) * 6 * t;
        if (t < 1 / 2) return q;
        if (t < 2 / 3) return p + (q - p) * (2 / 3 - t) * 6;
        return p;
      };
      const q = ll < 0.5 ? ll * (1 + ss) : ll + ss - ll * ss;
      const p = 2 * ll - q;
      const toH = (v) => Math.round(Math.max(0, Math.min(1, v)) * 255).toString(16).padStart(2, "0");
      return `#${toH(hue2rgb(p, q, hh + 1 / 3))}${toH(hue2rgb(p, q, hh))}${toH(hue2rgb(p, q, hh - 1 / 3))}`;
    };
    const s1 = Math.max(0.45, Math.min(0.85, s));
    const l1 = Math.max(0.52, Math.min(0.64, l));
    return { c1: hslToHex(h, s1, l1), c2: hslToHex(h, Math.min(0.9, s1 + 0.06), Math.min(0.76, l1 + 0.11)) };
  }

  updateAppearance(patch = {}, persist = true) {
    if (patch.uiStyle !== undefined) {
      const validStyle = ["apple", "spotify", "audiophile"].includes(patch.uiStyle) ? patch.uiStyle : "apple";
      this.uiStyle = validStyle;
    }
    if (patch.showQualityBadge !== undefined) this.showQualityBadge = Boolean(patch.showQualityBadge);
    if (patch.themePreset !== undefined) this.themePreset = String(patch.themePreset || "red");
    if (patch.themeAutoCover !== undefined) this.themeAutoCover = Boolean(patch.themeAutoCover);
    if (patch.bgMode !== undefined) this.bgMode = String(patch.bgMode || "pure");
    if (patch.bgDim !== undefined) this.bgDim = Math.max(0.25, Math.min(0.95, Number(patch.bgDim)));
    if (patch.bgBlur !== undefined) this.bgBlur = Math.max(0, Math.min(28, Number(patch.bgBlur)));

    this._applyAppearance();

    localStorage.setItem("ct_ui_style", this.uiStyle);
    localStorage.setItem("ct_show_quality_badge", this.showQualityBadge ? "1" : "0");
    localStorage.setItem("ct_theme_preset", this.themePreset);
    localStorage.setItem("ct_theme_auto_cover", this.themeAutoCover ? "1" : "0");
    localStorage.setItem("ct_bg_mode", this.bgMode);
    localStorage.setItem("ct_bg_dim", String(this.bgDim));
    localStorage.setItem("ct_bg_blur", String(this.bgBlur));

    if (persist) {
      apiRequest("/api/desktop/state", {
        method: "POST",
        body: {
          ui_style: this.uiStyle,
          show_quality_badge: this.showQualityBadge,
          theme_preset: this.themePreset,
          theme_auto_cover: this.themeAutoCover,
          bg_mode: this.bgMode,
          bg_dim: this.bgDim,
          bg_blur: this.bgBlur,
        },
      }).catch(() => {});
    }
  }

  _syncPlayerQualityPill(track) {
    const t = track || this.player?.currentTrack;
    const pQual = document.getElementById("btnPlayerQuality");
    if (!pQual) return;
    if (!t) {
      pQual.className = "quality-pill hidden";
      return;
    }
    const fullBadge = t.quality_badge || t.format_label || "";
    const shortBadge = this._shortQualityTag(t) || t.format_label || "";
    const tier = t.quality_tier || (t.is_lossless ? "lossless" : "standard");
    const displayTxt = this.uiStyle === "audiophile" ? (fullBadge || shortBadge) : shortBadge;
    pQual.textContent = displayTxt;
    pQual.title = fullBadge ? `${fullBadge} · 点击查看音质与播放设备详情` : "点击查看音质详情";
    pQual.className = displayTxt ? `quality-pill ${tier}` : "quality-pill hidden";
  }

  _applyAppearance() {
    const root = document.documentElement;
    const presetObj = THEME_PRESETS.find((p) => p.id === this.themePreset) || THEME_PRESETS[0];
    let c1 = presetObj.color;
    let c2 = presetObj.color2;
    let isWhite = !this.themeAutoCover && presetObj.id === "white";

    if (this.themeAutoCover && this.player?.currentTrack?.theme_color) {
      const boosted = this._boostHexForDark(this.player.currentTrack.theme_color);
      c1 = boosted.c1;
      c2 = boosted.c2;
      isWhite = false;
    }

    root.style.setProperty("--accent", c1);
    root.style.setProperty("--accent-2", c2);
    root.style.setProperty("--bg-dim", String(this.bgDim));
    root.style.setProperty("--bg-blur", `${Math.round(this.bgBlur)}px`);

    const styleKey = ["apple", "spotify", "audiophile"].includes(this.uiStyle) ? this.uiStyle : "apple";
    document.body.classList.remove("ui-style-apple", "ui-style-spotify", "ui-style-audiophile");
    document.body.classList.add(`ui-style-${styleKey}`);
    document.body.classList.toggle("theme-white", isWhite);
    document.body.classList.toggle("show-quality-badge", this.showQualityBadge);

    const activeBgMode = this.bgMode === "custom" && !this.hasCustomBg ? "pure" : this.bgMode;
    document.body.classList.remove("bg-mode-pure", "bg-mode-glow", "bg-mode-custom");
    document.body.classList.add(`bg-mode-${activeBgMode || "pure"}`);

    const bgImg = document.getElementById("appBgImg");
    if (bgImg) {
      if (activeBgMode === "custom" && this.hasCustomBg) {
        bgImg.style.backgroundImage = `url("/api/desktop/custom-bg?t=${this._customBgRev}")`;
      } else {
        bgImg.style.backgroundImage = "none";
      }
    }
    this._syncPlayerQualityPill();
  }

  _applyDockState(open, persist = true) {
    this.dockOpen = Boolean(open);
    document.getElementById("app")?.classList.toggle("dock-open", this.dockOpen);
    document.getElementById("rightDock")?.classList.toggle("collapsed", !this.dockOpen);
    document.getElementById("btnQueueDrawer")?.classList.toggle("active", this.dockOpen && this.dockTab === "queue");
    document.getElementById("btnDockLyrics")?.classList.toggle("active", this.dockOpen && this.dockTab === "lyrics");
    if (persist) localStorage.setItem("ct_dock_open", this.dockOpen ? "1" : "0");
    if (this.dockOpen) this._switchDockTab(this.dockTab, false);
  }

  _switchDockTab(tab, persist = true) {
    this.dockTab = tab === "lyrics" ? "lyrics" : "queue";
    document.querySelectorAll(".dock-tab").forEach((el) => {
      el.classList.toggle("active", el.getAttribute("data-dock-tab") === this.dockTab);
    });
    document.getElementById("dockQueuePane")?.classList.toggle("hidden", this.dockTab !== "queue");
    document.getElementById("dockLyricsPane")?.classList.toggle("hidden", this.dockTab !== "lyrics");
    document.getElementById("btnQueueDrawer")?.classList.toggle("active", this.dockOpen && this.dockTab === "queue");
    document.getElementById("btnDockLyrics")?.classList.toggle("active", this.dockOpen && this.dockTab === "lyrics");
    if (persist) localStorage.setItem("ct_dock_tab", this.dockTab);
    if (this.dockTab === "queue") this._renderAllQueues();
    else this._renderDockLyrics();
  }

  /* ==================== SSE & Live Status ==================== */
  _connectDesktopEvents() {
    if (this._sse) {
      try { this._sse.close(); } catch (_) {}
    }
    try {
      const es = new EventSource("/api/desktop/events");
      this._sse = es;
      es.onmessage = async (ev) => {
        try {
          const msg = JSON.parse(ev.data || "{}");
          if (msg.type === "command") {
            this._handleDesktopCommand(msg.action);
          } else if (msg.type === "sync_update") {
            this._refreshSyncStatusQuiet();
          } else if (msg.type === "gdrive_update") {
            const wasAuth = Boolean(this.gdriveStatus?.authorized);
            await this.refreshGdriveStatus();
            if (!wasAuth && this.gdriveStatus?.authorized) {
              showToast(`Google Drive 登录成功：${this.gdriveStatus.account_email || "已授权"}`, "ok", 3500);
              await this.loadCloudLibrary();
            }
            if (this.currentView === "cloud" || this.currentView === "settings") {
              this.renderCurrentView();
            }
          } else if (msg.type === "library_update") {
            await this.refreshAll();
            if (this.currentView === "cloud" || this.currentView === "library") this.renderCurrentView();
          }
        } catch (_) {}
      };
    } catch (_) {}
  }

  _handleDesktopCommand(action) {
    if (action === "toggle_play") this.player.togglePlay();
    else if (action === "play") this.player.play();
    else if (action === "pause") this.player.pause();
    else if (action === "next") this.player.next();
    else if (action === "prev") this.player.prev();
    else if (action === "vol_up") { this.player.stepVolume(0.05); this._syncVolumeUi(); }
    else if (action === "vol_down") { this.player.stepVolume(-0.05); this._syncVolumeUi(); }
    else if (action === "mute") { this.player.toggleMute(); this._syncVolumeUi(); }
    else if (action === "open_lyrics") this._openImmersive();
  }

  async refreshGdriveStatus() {
    try {
      this.gdriveStatus = await apiRequest("/api/gdrive/status");
      const dot = document.getElementById("navCloudDot");
      if (dot) {
        const running = Number(this.gdriveStatus?.queue?.running || 0);
        dot.classList.toggle("idle", !this.gdriveStatus?.authorized);
        dot.classList.toggle("busy", running > 0);
        dot.title = running > 0 ? `云盘传输中 (${running})` : this.gdriveStatus?.authorized ? `已登录 ${this.gdriveStatus.account_email}` : "未登录 Google Drive";
      }
    } catch (_) {}
  }

  async loadCloudLibrary() {
    if (!this.gdriveStatus?.authorized) return;
    this.cloudLoading = true;
    if (this.currentView === "cloud") this.renderCurrentView();
    try {
      this.cloudLibrary = await apiRequest("/api/gdrive/files?recursive=true");
    } catch (e) {
      showToast(`读取云盘曲库失败：${e.message}`, "warn");
    } finally {
      this.cloudLoading = false;
    }
  }

  async _refreshSyncStatusQuiet() {
    try {
      this.syncStatus = await apiRequest("/api/sync/status");
      const activeCnt = (this.syncStatus.active_transfers || []).length;
      const onlineCnt = (this.syncStatus.clients || []).filter((c) => c.online).length;
      const dot = document.getElementById("navSyncDot");
      if (dot) {
        dot.classList.toggle("busy", activeCnt > 0);
        dot.title = activeCnt > 0 ? `正在传输 ${activeCnt} 项` : onlineCnt > 0 ? `${onlineCnt} 台手机在线` : "局域网服务在线";
      }
      if (this.currentView === "sync") this._patchSyncDynamicRegions();
    } catch (_) {}
  }

  _patchSyncDynamicRegions() {
    const st = this.syncStatus;
    if (!st) return;
    const clientsHost = document.getElementById("syncClientsHost");
    const onlineChip = document.getElementById("syncOnlineChip");
    const transfersHost = document.getElementById("syncTransfersHost");
    const transferBadge = document.getElementById("syncTransferBadge");

    const clients = st.clients || [];
    const onlineCount = clients.filter((c) => c.online).length;
    if (onlineChip) {
      onlineChip.className = onlineCount > 0 ? "status-chip" : "status-chip idle";
      onlineChip.textContent = onlineCount > 0 ? `${onlineCount} 台设备在线` : "等待手机连接";
    }
    if (clientsHost) {
      const udp = st.udp_discovery || {};
      if (!clients.length) {
        clientsHost.innerHTML = `<div style="font-size:12.5px;color:var(--text-dim);line-height:1.7;padding:10px 0">暂未检测到局域网手机连接。在手机端打开 <b>云韵音乐 App</b> →「导入与同步」→「自动发现电脑」即可秒连。${udp.discover_hits ? `<br/><span style="color:#4ade80">UDP 广播已响应 ${udp.discover_hits} 次（${escapeHtml(udp.last_discover_ip)} @ ${escapeHtml(udp.last_discover_at)}）</span>` : ""}</div>`;
      } else {
        clientsHost.innerHTML = clients
          .slice(0, 6)
          .map(
            (c) => `
          <div class="inbox-item" style="justify-content:space-between;cursor:default;margin-bottom:6px;background:rgba(255,255,255,0.03)">
            <div>
              <div style="font-weight:600;font-size:13px">${escapeHtml(c.device)} · <code>${escapeHtml(c.ip)}</code></div>
              <div style="font-size:11.5px;color:var(--text-dim);margin-top:2px">${escapeHtml(c.last_action || "已连接")} · ${escapeHtml(c.last_seen || "")}</div>
            </div>
            <span class="status-chip ${c.online ? "" : "idle"}">${c.online ? "在线" : `${c.age_sec}s前`}</span>
          </div>`
          )
          .join("");
      }
    }

    const active = st.active_transfers || [];
    const recent = st.recent_transfers || [];
    if (transferBadge) {
      transferBadge.className = active.length ? "status-chip warn" : "status-chip idle";
      transferBadge.textContent = active.length ? `正在传输 ${active.length} 项` : recent.length ? `最近 ${recent.length} 条记录` : "当前空闲";
    }
    if (transfersHost) {
      const combined = [...active, ...recent.slice(0, 12)];
      if (!combined.length) {
        transfersHost.innerHTML = `<div style="font-size:12.5px;color:var(--text-muted);padding:10px 0">暂无传输活动。手机一键增量同步或回传无损音乐时，这里会实时展示进度条。</div>`;
      } else {
        transfersHost.innerHTML = combined
          .map((t) => {
            const dirLabel = t.direction === "upload" ? "手机上传" : t.direction === "download" ? "推送手机" : "清单同步";
            const pct = t.status === "done" ? 100 : Math.max(2, Number(t.percent || 0));
            const sizeTxt = t.total_bytes > 0 ? `${formatSize(t.loaded_bytes)} / ${formatSize(t.total_bytes)}` : "";
            return `
              <div class="transfer-row">
                <div class="transfer-top">
                  <div style="min-width:0;flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">
                    <span class="tag-mini ${t.direction === "upload" ? "hq" : "lrc"}" style="margin-right:6px">${dirLabel}</span>
                    <b>${escapeHtml(t.file_name)}</b>
                    <span style="font-size:11.5px;color:var(--text-dim);margin-left:8px">${escapeHtml(t.detail || "")}</span>
                  </div>
                  <div style="font-size:11.5px;color:var(--text-dim);flex-shrink:0">${sizeTxt ? `${sizeTxt} · ` : ""}${pct}% · ${escapeHtml(t.time_str || "")}</div>
                </div>
                <div class="transfer-bar"><div class="transfer-bar-fill ${t.status === "done" ? "done" : ""}" style="width:${pct}%"></div></div>
              </div>`;
          })
          .join("");
      }
    }
    if (isEn()) {
      if (onlineChip) translateSubtree(onlineChip);
      if (clientsHost) translateSubtree(clientsHost);
      if (transferBadge) translateSubtree(transferBadge);
      if (transfersHost) translateSubtree(transfersHost);
    }
  }

  async refreshAll() {
    const [trRes, plRes, info] = await Promise.all([
      apiRequest("/api/tracks"),
      apiRequest("/api/playlists"),
      apiRequest("/api/info"),
    ]);
    this.tracks = trRes.tracks || [];
    this.playlists = plRes.playlists || [];
    this.serverInfo = info;
    this._renderSidebarPlaylists();
    const setTxt = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = String(v); };
    setTxt("navBadgeTracks", this.tracks.length);
    setTxt("navBadgeLiked", this.tracks.filter((t) => t.liked).length);
    const visCatCnt =
      BUILTIN_CATEGORIES.filter((c) => !(this.customCatConfig.hidden_builtins || []).includes(c.id)).length +
      (this.customCatConfig.custom_items || []).length;
    setTxt("navBadgeCatCount", visCatCnt);
  }

  _thumbUrl(url, size = 96) {
    if (!url) return "";
    return url.includes("?") ? url : `${url}?size=${size}`;
  }

  _renderSidebarPlaylists() {
    const host = document.getElementById("sidebarPlaylists");
    if (!host) return;
    const visiblePls = this.playlists.filter(
      (pl) => !((pl.name === "驾车精选" || pl.name === "深夜沉浸") && (pl.track_count ?? 0) === 0)
    );
    host.innerHTML = visiblePls
      .map((pl) => {
        const key = `playlist:${pl.id}`;
        const act = this.currentView === key ? "active" : "";
        const art = pl.cover_url
          ? `<img src="${this._thumbUrl(pl.cover_url, 96)}" loading="lazy" decoding="async" alt="" />`
          : SVG.playlist;
        return `
          <button class="nav-item pl-nav-item ${act}" data-view="${key}">
            <div class="pl-mini-cover">${art}</div>
            <div class="pl-nav-text">
              <div class="pl-nav-name">${escapeHtml(pl.name)}</div>
              <div class="pl-nav-sub">${pl.track_count ?? 0} 首</div>
            </div>
          </button>`;
      })
      .join("");
    host.querySelectorAll("[data-view]").forEach((btn) => {
      btn.addEventListener("click", () => this.navigate(btn.getAttribute("data-view")));
    });
  }

  navigate(view, { skipSave = false } = {}) {
    this.currentView = view || "library";
    this._animateNextRender = true;
    this.azFilter = "";
    this.closeContextMenu();
    if (!skipSave) {
      localStorage.setItem("ct_active_view", this.currentView);
      apiRequest("/api/desktop/state", { method: "POST", body: { active_view: this.currentView } }).catch(() => {});
    }

    const isCatSub =
      this.currentView.startsWith("cat:") ||
      this.currentView.startsWith("album:") ||
      this.currentView.startsWith("artist:") ||
      this.currentView.startsWith("album_artist:") ||
      this.currentView.startsWith("folder:") ||
      this.currentView.startsWith("year:") ||
      this.currentView.startsWith("genre:") ||
      this.currentView.startsWith("custom:");
    const navMatch = isCatSub ? "categories" : this.currentView;

    document.querySelectorAll(".sidebar .nav-item").forEach((el) => {
      el.classList.toggle("active", el.getAttribute("data-view") === navMatch);
    });
    this._closeMobileSidebar();

    clearInterval(this._pollTimer);
    if (this.currentView === "sync") {
      this._refreshSyncStatusQuiet();
      this._pollTimer = setInterval(() => this._refreshSyncStatusQuiet(), 2200);
    } else if (this.currentView === "cloud") {
      this.refreshGdriveStatus().then(() => {
        if (this.gdriveStatus?.authorized && !this.cloudLibrary) this.loadCloudLibrary().then(() => this.renderCurrentView());
        else this.renderCurrentView();
      });
      this._pollTimer = setInterval(async () => {
        await this.refreshGdriveStatus();
        if (this.gdriveStatus?.login_session?.status === "waiting" || (this.gdriveStatus?.queue?.running || 0) > 0) {
          this.renderCurrentView();
        }
      }, 2500);
    }

    this.renderCurrentView();
  }

  renderCurrentView() {
    const container = document.getElementById("mainContent");
    if (!container) return;
    const shouldAnim = this._animateNextRender;
    this._animateNextRender = false;
    container.classList.remove("view-animate");

    const v = this.currentView;
    if (v === "cloud") renderCloudView(this, container);
    else if (v === "eq") renderEqualizerView(this, container);
    else if (v === "sync") renderSyncView(this, container);
    else if (v === "appearance") renderAppearanceView(this, container);
    else if (v === "settings") renderSettingsView(this, container);
    else if (v === "categories") this._renderCategoriesHome(container);
    else if (v === "cat:folders") this._renderFlatFoldersView(container);
    else if (v === "cat:folder_tree") this._renderFolderTreeView(container);
    else if (v === "cat:albums") this._renderAlbumsGrid(container);
    else if (v === "cat:artists") this._renderArtistsGrid(container, false);
    else if (v === "cat:album_artists") this._renderArtistsGrid(container, true);
    else if (v === "cat:playlists") this._renderPlaylistsGrid(container);
    else if (v === "cat:years") this._renderSimpleDimensionGrid(container, "years");
    else if (v === "cat:genres") this._renderSimpleDimensionGrid(container, "genres");
    else this._renderTrackCollectionView(container);

    if (shouldAnim) {
      void container.offsetWidth;
      container.classList.add("view-animate");
    }
    if (isEn()) translateSubtree(container);
  }

  /* ==================== Categories Home & All Sub-Dimensions ==================== */
  _renderCategoriesHome(container) {
    const hidden = new Set(this.customCatConfig.hidden_builtins || []);
    const customs = this.customCatConfig.custom_items || [];
    const counts = {
      folders: buildFlatFolders(this.tracks).length,
      folder_tree: buildFlatFolders(this.tracks).length,
      albums: buildAlbumsIndex(this.tracks).length,
      artists: buildArtistsIndex(this.tracks).length,
      album_artists: buildAlbumArtistsIndex(this.tracks).length,
      playlists: this.playlists.length + 3,
      years: buildYearsIndex(this.tracks).length,
      genres: buildGenresIndex(this.tracks).length,
    };

    const builtinCards = BUILTIN_CATEGORIES.filter((c) => !hidden.has(c.id))
      .map(
        (c) => `
      <div class="cat-home-card" data-open-cat="cat:${c.id}">
        <div class="cat-home-ico">${SVG[c.icon] || SVG.note}</div>
        <div style="min-width:0">
          <div class="cat-home-title">${escapeHtml(c.title)}</div>
          <div class="cat-home-sub">${escapeHtml(c.sub)}</div>
        </div>
        <div class="cat-home-cnt">${counts[c.id] ?? 0}</div>
      </div>`
      )
      .join("");

    const customCards = customs
      .map((c) => {
        const matched = matchCustomCategoryTracks(this.tracks, c);
        return `
        <div class="cat-home-card" data-open-cat="custom:${escapeHtml(c.id)}">
          <div class="cat-home-ico">${SVG.custom}</div>
          <div style="min-width:0">
            <div class="cat-home-title">${escapeHtml(c.name)}</div>
            <div class="cat-home-sub">${escapeHtml(c.desc || "自定义筛选分类")}</div>
          </div>
          <div class="cat-home-cnt">${matched.length}</div>
        </div>`;
      })
      .join("");

    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">分类</h2>
          <div style="font-size:13px;color:var(--text-dim)">按文件夹、专辑、歌手、歌单或年份快速找歌</div>
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap">
          <button class="btn-primary" id="btnNewCustomCat">＋ 新建分类</button>
          <button class="btn-secondary" id="btnManageCats">管理显示</button>
        </div>
      </div>

      <div class="cat-home-grid">${builtinCards}${customCards}</div>
    `;

    container.querySelectorAll("[data-open-cat]").forEach((card) => {
      card.addEventListener("click", () => this.navigate(card.getAttribute("data-open-cat")));
    });
    container.querySelector("#btnNewCustomCat")?.addEventListener("click", () => this.openCreateCustomCategoryModal());
    container.querySelector("#btnManageCats")?.addEventListener("click", () => this.openManageCategoriesModal());
  }

  _renderFlatFoldersView(container) {
    const folders = buildFlatFolders(this.tracks);
    const q = this.searchQuery.trim().toLowerCase();
    const list = folders.filter((f) => !q || f.name.toLowerCase().includes(q) || f.path.toLowerCase().includes(q));
    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">文件夹（平铺）</h2>
          <div style="font-size:13px;color:var(--text-dim)">共 ${list.length} 个音频目录 · 点击进入目录曲目</div>
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap">
          <button class="btn-secondary" id="btnBackCats">← 返回分类</button>
          <button class="btn-secondary" id="btnGoTree">切换分层文件夹</button>
          ${this.serverInfo?.is_local_client ? `<button class="btn-primary" id="btnFolderAdd">＋ 添加文件夹</button>` : ""}
        </div>
      </div>
      <div class="cat-grid">
        ${list
          .map(
            (f, idx) => `
          <div class="pl-card" data-open-folder="${escapeHtml(f.key)}">
            <div class="pl-card-art" style="background:${getPlGradient(idx)}">
              ${f.coverUrl ? `<img src="${this._thumbUrl(f.coverUrl, 256)}" loading="lazy" decoding="async" alt="" />` : SVG.folder}
              <div class="pl-card-play" data-play-folder="${escapeHtml(f.key)}">${SVG.play}</div>
            </div>
            <div class="pl-card-title">${escapeHtml(f.name)}</div>
            <div class="pl-card-meta">${f.tracks.length} 首歌曲</div>
          </div>`
          )
          .join("")}
      </div>
    `;
    container.querySelector("#btnBackCats")?.addEventListener("click", () => this.navigate("categories"));
    container.querySelector("#btnGoTree")?.addEventListener("click", () => this.navigate("cat:folder_tree"));
    container.querySelector("#btnFolderAdd")?.addEventListener("click", () => this.openImportFolderWorkflow());
    container.querySelectorAll("[data-open-folder]").forEach((card) => {
      card.addEventListener("click", (e) => {
        const key = card.getAttribute("data-open-folder");
        const found = list.find((f) => f.key === key);
        if (e.target.closest("[data-play-folder]")) {
          e.stopPropagation();
          if (found?.tracks.length) this.player.setQueue(found.tracks, 0);
          return;
        }
        this.navigate(`folder:${key}`);
      });
    });
  }

  _renderFolderTreeView(container) {
    const root = buildFolderTree(this.tracks);
    const curNode = getTreeNodeByPath(root, this.treeCurrentPath);
    const subdirs = [...curNode.children.values()].sort((a, b) => a.name.localeCompare(b.name, "zh-CN"));
    const directTracks = this._applySearchAndSort(curNode.tracks);
    const allSubTracks = collectAllNodeTracks(curNode);
    const segs = this.treeCurrentPath ? this.treeCurrentPath.split("/") : [];

    let acc = "";
    const crumbsHtml = [
      `<button class="crumb-btn ${!segs.length ? "active" : ""}" data-tree-path="">全部根目录</button>`,
      ...segs.map((s, i) => {
        acc = acc ? `${acc}/${s}` : s;
        return `<span class="crumb-sep">/</span><button class="crumb-btn ${i === segs.length - 1 ? "active" : ""}" data-tree-path="${escapeHtml(acc)}">${escapeHtml(s)}</button>`;
      }),
    ].join("");

    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">分层文件夹</h2>
          <div style="font-size:13px;color:var(--text-dim)">逐级深入目录树 · 当前层级共包含 ${allSubTracks.length} 首曲目</div>
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap">
          <button class="btn-secondary" id="btnBackCats">← 返回分类</button>
          ${allSubTracks.length ? `<button class="btn-primary" id="btnTreePlayAll">${SVG.play} 播放此目录全部 (${allSubTracks.length})</button>` : ""}
        </div>
      </div>

      <div class="crumb-bar">${crumbsHtml}</div>

      ${
        subdirs.length
          ? `<div class="cat-home-grid" style="margin-bottom:18px">
              ${subdirs
                .map(
                  (d) => `
                <div class="cat-home-card" data-tree-path="${escapeHtml(d.path)}">
                  <div class="cat-home-ico">${SVG.folder}</div>
                  <div style="min-width:0">
                    <div class="cat-home-title">${escapeHtml(d.name)}</div>
                    <div class="cat-home-sub">${d.children.size ? `${d.children.size} 个子目录 · ` : ""}${d.totalCount} 首曲目</div>
                  </div>
                </div>`
                )
                .join("")}
            </div>`
          : ""
      }

      ${directTracks.length ? this._buildTrackTableHtml(directTracks) : subdirs.length ? "" : `<div class="empty-box"><div class="empty-title">此目录暂无音频文件</div></div>`}
    `;

    container.querySelector("#btnBackCats")?.addEventListener("click", () => this.navigate("categories"));
    container.querySelector("#btnTreePlayAll")?.addEventListener("click", () => {
      if (allSubTracks.length) this.player.setQueue(allSubTracks, 0);
    });
    container.querySelectorAll("[data-tree-path]").forEach((el) => {
      el.addEventListener("click", () => {
        this.treeCurrentPath = el.getAttribute("data-tree-path") || "";
        this.renderCurrentView();
      });
    });
    if (directTracks.length) this._bindTrackTableEvents(container, directTracks, null);
  }

  _renderAlbumsGrid(container) {
    const q = this.searchQuery.trim().toLowerCase();
    const albums = buildAlbumsIndex(this.tracks).filter(
      (a) => !q || a.displayName.toLowerCase().includes(q) || a.artist.toLowerCase().includes(q)
    );
    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">专辑</h2>
          <div style="font-size:13px;color:var(--text-dim)">共 ${albums.length} 张专辑 · 自动区分多版本与多碟片 (Disc 1 / Disc 2)</div>
        </div>
        <button class="btn-secondary" id="btnBackCats">← 返回分类</button>
      </div>
      <div class="cat-grid">
        ${albums
          .map(
            (al, idx) => `
          <div class="pl-card" data-open-album="${escapeHtml(al.key)}">
            <div class="pl-card-art" style="background:${getPlGradient(idx + 2)}">
              ${al.coverUrl ? `<img src="${this._thumbUrl(al.coverUrl, 256)}" loading="lazy" decoding="async" alt="" />` : SVG.album}
              <div class="pl-card-play" data-play-album="${escapeHtml(al.key)}">${SVG.play}</div>
            </div>
            <div class="pl-card-title">${escapeHtml(al.name)}</div>
            <div class="pl-card-meta">
              ${escapeHtml(al.artist)} · ${al.tracks.length} 首
              ${al.version ? `· <span style="color:#d6bc68">${escapeHtml(al.version)}</span>` : ""}
              ${al.discCount > 1 ? `· ${al.discCount} 碟` : ""}
            </div>
          </div>`
          )
          .join("")}
      </div>
    `;
    container.querySelector("#btnBackCats")?.addEventListener("click", () => this.navigate("categories"));
    container.querySelectorAll("[data-open-album]").forEach((card) => {
      card.addEventListener("click", (e) => {
        const key = card.getAttribute("data-open-album");
        const found = albums.find((a) => a.key === key);
        if (e.target.closest("[data-play-album]")) {
          e.stopPropagation();
          if (found?.tracks.length) this.player.setQueue(found.tracks, 0);
          return;
        }
        this.navigate(`album:${key}`);
      });
    });
  }

  _renderArtistsGrid(container, isAlbumArtist) {
    const q = this.searchQuery.trim().toLowerCase();
    const list = (isAlbumArtist ? buildAlbumArtistsIndex(this.tracks) : buildArtistsIndex(this.tracks)).filter(
      (a) => !q || a.name.toLowerCase().includes(q)
    );
    const prefix = isAlbumArtist ? "album_artist:" : "artist:";
    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">${isAlbumArtist ? "专辑歌手" : "歌手"}</h2>
          <div style="font-size:13px;color:var(--text-dim)">共 ${list.length} 位 · 按曲库收录数量排序</div>
        </div>
        <button class="btn-secondary" id="btnBackCats">← 返回分类</button>
      </div>
      <div class="cat-grid">
        ${list
          .map(
            (a, idx) => `
          <div class="pl-card artist-card" data-open-art="${escapeHtml(a.name)}">
            <div class="pl-card-art" style="background:${getPlGradient(idx + 1)}">
              ${a.coverUrl ? `<img src="${this._thumbUrl(a.coverUrl, 256)}" loading="lazy" decoding="async" alt="" />` : SVG.artist}
              <div class="pl-card-play" data-play-art="${escapeHtml(a.name)}">${SVG.play}</div>
            </div>
            <div class="pl-card-title">${escapeHtml(a.name)}</div>
            <div class="pl-card-meta">${a.tracks.length} 首 · ${a.albums.size} 张专辑</div>
          </div>`
          )
          .join("")}
      </div>
    `;
    container.querySelector("#btnBackCats")?.addEventListener("click", () => this.navigate("categories"));
    container.querySelectorAll("[data-open-art]").forEach((card) => {
      card.addEventListener("click", (e) => {
        const name = card.getAttribute("data-open-art");
        const found = list.find((a) => a.name === name);
        if (e.target.closest("[data-play-art]")) {
          e.stopPropagation();
          if (found?.tracks.length) this.player.setQueue(found.tracks, 0);
          return;
        }
        this.navigate(`${prefix}${name}`);
      });
    });
  }

  _renderPlaylistsGrid(container) {
    const smarts = buildSmartPlaylists(this.tracks);
    const q = this.searchQuery.trim().toLowerCase();
    const userPls = this.playlists.filter((p) => !q || (p.name || "").toLowerCase().includes(q));

    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">歌单（智能歌单 & 用户歌单）</h2>
          <div style="font-size:13px;color:var(--text-dim)">支持我喜欢 / 最近添加 / 最近播放，以及标准 .m3u8 歌单导入与导出</div>
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap">
          <button class="btn-secondary" id="btnBackCats">← 返回分类</button>
          <button class="btn-secondary" id="btnImportM3u8">导入 .m3u8</button>
          <input type="file" id="m3u8FileInput" accept=".m3u,.m3u8" class="hidden" />
          <button class="btn-primary" id="btnPlNew">＋ 新建歌单</button>
        </div>
      </div>

      <div class="section-head"><h3>智能歌单</h3></div>
      <div class="cat-home-grid">
        ${smarts
          .map(
            (sp) => `
          <div class="cat-home-card" data-open-smart="${sp.id}">
            <div class="cat-home-ico" style="font-size:19px">${sp.icon}</div>
            <div>
              <div class="cat-home-title">${escapeHtml(sp.name)}</div>
              <div class="cat-home-sub">${escapeHtml(sp.desc)}</div>
            </div>
            <div class="cat-home-cnt">${sp.tracks.length}</div>
          </div>`
          )
          .join("")}
      </div>

      <div class="section-head"><h3>我的歌单 (${userPls.length})</h3></div>
      <div class="cat-grid">
        ${userPls
          .map(
            (pl) => `
          <div class="pl-card" data-open-pl="${pl.id}">
            <div class="pl-card-art" style="background:${getPlGradient(pl.id)}">
              ${pl.cover_url ? `<img src="${this._thumbUrl(pl.cover_url, 256)}" loading="lazy" decoding="async" alt="" />` : `<span>${escapeHtml(pl.icon || "🎵")}</span>`}
              <div class="pl-card-play" data-play-pl="${pl.id}">${SVG.play}</div>
            </div>
            <div class="pl-card-title">${escapeHtml(pl.name)}</div>
            <div class="pl-card-meta">${pl.track_count ?? 0} 首歌曲</div>
          </div>`
          )
          .join("")}
      </div>
    `;

    container.querySelector("#btnBackCats")?.addEventListener("click", () => this.navigate("categories"));
    container.querySelector("#btnPlNew")?.addEventListener("click", () => this.openNewPlaylistModal());
    const m3uInput = container.querySelector("#m3u8FileInput");
    container.querySelector("#btnImportM3u8")?.addEventListener("click", () => m3uInput?.click());
    m3uInput?.addEventListener("change", async (e) => {
      const f = e.target.files?.[0];
      if (!f) return;
      const fd = new FormData();
      fd.append("file", f);
      try {
        const res = await apiRequest(`/api/playlists/import-m3u8?name=${encodeURIComponent(f.name.replace(/\.m3u8?$/i, ""))}`, {
          method: "POST",
          body: fd,
        });
        await this.refreshAll();
        showToast(`M3U8 导入成功：匹配 ${res.matched} 首（未匹配 ${res.unmatched} 首）`, "ok", 4000);
        if (res.playlist?.id) this.navigate(`playlist:${res.playlist.id}`);
        else this.renderCurrentView();
      } catch (err) {
        showToast(err.message, "warn");
      }
    });

    container.querySelectorAll("[data-open-smart]").forEach((card) => {
      card.addEventListener("click", () => this.navigate(card.getAttribute("data-open-smart")));
    });
    container.querySelectorAll("[data-open-pl]").forEach((card) => {
      card.addEventListener("click", (e) => {
        const pid = Number(card.getAttribute("data-open-pl"));
        if (e.target.closest("[data-play-pl]")) {
          e.stopPropagation();
          const list = this.tracks.filter((t) => (t.playlist_ids || []).includes(pid));
          if (list.length) this.player.setQueue(list, 0);
          return;
        }
        this.navigate(`playlist:${pid}`);
      });
    });
  }

  _renderSimpleDimensionGrid(container, mode) {
    const isYears = mode === "years";
    const items = isYears ? buildYearsIndex(this.tracks) : buildGenresIndex(this.tracks);
    const prefix = isYears ? "year:" : "genre:";
    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">${isYears ? "发行年份" : "音乐流派"}</h2>
          <div style="font-size:13px;color:var(--text-dim)">共 ${items.length} 组 · 点击查看曲目列表</div>
        </div>
        <button class="btn-secondary" id="btnBackCats">← 返回分类</button>
      </div>
      <div class="cat-home-grid">
        ${items
          .map(
            (it) => `
          <div class="cat-home-card" data-open-dim="${escapeHtml(it.name)}">
            <div class="cat-home-ico">${isYears ? SVG.year : SVG.genre}</div>
            <div style="min-width:0">
              <div class="cat-home-title">${escapeHtml(it.name)}</div>
              <div class="cat-home-sub">${it.tracks.length} 首曲目</div>
            </div>
            <div class="cat-home-cnt">${it.tracks.length}</div>
          </div>`
          )
          .join("")}
      </div>
    `;
    container.querySelector("#btnBackCats")?.addEventListener("click", () => this.navigate("categories"));
    container.querySelectorAll("[data-open-dim]").forEach((card) => {
      card.addEventListener("click", () => this.navigate(`${prefix}${card.getAttribute("data-open-dim")}`));
    });
  }

  /* ==================== Track Collection View (All Songs + A-Z + Bulk + Multi-disc Albums) ==================== */
  _applySearchAndSort(baseList) {
    let list = [...baseList];
    const q = this.searchQuery.trim().toLowerCase();
    if (q) {
      list = list.filter(
        (t) =>
          (t.title || "").toLowerCase().includes(q) ||
          (t.artist || "").toLowerCase().includes(q) ||
          (t.album || "").toLowerCase().includes(q) ||
          (t.album_artist || "").toLowerCase().includes(q) ||
          (t.year || "").toLowerCase().includes(q) ||
          (t.genre || "").toLowerCase().includes(q) ||
          (t.quality_badge || t.format_label || "").toLowerCase().includes(q)
      );
    }
    if (this.azFilter) {
      list = list.filter((t) => getInitialLetter(t.title) === this.azFilter);
    }
    if (this.sortField !== "default") {
      const mul = this.sortDir === "desc" ? -1 : 1;
      list.sort((a, b) => {
        if (this.sortField === "title") return (a.title || "").localeCompare(b.title || "", "zh-CN") * mul;
        if (this.sortField === "artist") return (a.artist || "").localeCompare(b.artist || "", "zh-CN") * mul;
        if (this.sortField === "album") return (a.album || "").localeCompare(b.album || "", "zh-CN") * mul;
        if (this.sortField === "duration") return ((Number(a.duration) || 0) - (Number(b.duration) || 0)) * mul;
        if (this.sortField === "quality") return (qualityScoreForSort(a) - qualityScoreForSort(b)) * mul;
        return 0;
      });
    }
    return list;
  }

  _resolveCurrentCollection() {
    const v = this.currentView;
    let base = this.tracks;
    let title = "全部歌曲";
    let desc = "无损曲库 · 支持 A-Z 快查、表头排序、多选批量操作与右键全功能菜单";
    let tag = "本地曲库";
    let backView = "";
    let playlistObj = null;
    let exportId = 0;
    let albumObj = null;
    let showAz = v === "library";

    if (v === "smart:liked") {
      base = buildSmartPlaylists(this.tracks)[0].tracks;
      title = "我喜欢的音乐";
      desc = "红心收藏精选无损曲目";
      tag = "智能歌单";
      exportId = -1;
      backView = "cat:playlists";
    } else if (v === "smart:recent_added") {
      base = buildSmartPlaylists(this.tracks)[1].tracks;
      title = "最近添加";
      desc = "按入库时间倒序排列的最近 80 首歌曲";
      tag = "智能歌单";
      backView = "cat:playlists";
    } else if (v === "smart:recent_played") {
      base = buildSmartPlaylists(this.tracks)[2].tracks;
      title = "最近播放";
      desc = "历史播放记录与高频曲目";
      tag = "智能歌单";
      backView = "cat:playlists";
    } else if (v.startsWith("playlist:")) {
      const pid = Number(v.split(":")[1]);
      playlistObj = this.playlists.find((p) => p.id === pid);
      base = this.tracks.filter((t) => (t.playlist_ids || []).includes(pid));
      title = playlistObj?.name || "歌单";
      desc = playlistObj?.description || "自定义歌单 · 支持 .m3u8 导出与云盘同步";
      tag = "我的歌单";
      exportId = pid;
      backView = "cat:playlists";
    } else if (v.startsWith("album:")) {
      const key = v.slice("album:".length);
      albumObj = buildAlbumsIndex(this.tracks).find((a) => a.key === key);
      base = albumObj ? albumObj.tracks : [];
      title = albumObj ? albumObj.displayName : "专辑";
      desc = albumObj
        ? `${albumObj.artist}${albumObj.year ? ` · ${albumObj.year}` : ""}${albumObj.discCount > 1 ? ` · 共 ${albumObj.discCount} 碟` : ""}`
        : "";
      tag = "专辑";
      backView = "cat:albums";
    } else if (v.startsWith("artist:")) {
      const name = v.slice("artist:".length);
      base = this.tracks.filter((t) => splitArtistNames(t.artist).some((x) => x.toLowerCase() === name.toLowerCase()));
      title = name;
      desc = `歌手作品集 · 共 ${base.length} 首`;
      tag = "歌手";
      backView = "cat:artists";
    } else if (v.startsWith("album_artist:")) {
      const name = v.slice("album_artist:".length);
      base = this.tracks.filter((t) => ((t.album_artist || "").trim() || splitArtistNames(t.artist)[0]).toLowerCase() === name.toLowerCase());
      title = name;
      desc = `专辑歌手作品集 · 共 ${base.length} 首`;
      tag = "专辑歌手";
      backView = "cat:album_artists";
    } else if (v.startsWith("folder:")) {
      const key = v.slice("folder:".length);
      const found = buildFlatFolders(this.tracks).find((f) => f.key === key);
      base = found ? found.tracks : [];
      title = found ? found.name : "文件夹";
      desc = found ? found.path : "";
      tag = "文件夹";
      backView = "cat:folders";
    } else if (v.startsWith("year:")) {
      const yr = v.slice("year:".length);
      base = this.tracks.filter((t) => ((t.year || "").trim() || "未知年份") === yr);
      title = `${yr} 年音乐`;
      desc = `发行年份归档 · 共 ${base.length} 首`;
      tag = "年份";
      backView = "cat:years";
    } else if (v.startsWith("genre:")) {
      const gn = v.slice("genre:".length);
      base = buildGenresIndex(this.tracks).find((g) => g.name === gn)?.tracks || [];
      title = gn;
      desc = `流派归档 · 共 ${base.length} 首`;
      tag = "流派";
      backView = "cat:genres";
    } else if (v.startsWith("custom:")) {
      const cid = v.slice("custom:".length);
      const rule = (this.customCatConfig.custom_items || []).find((c) => c.id === cid);
      base = matchCustomCategoryTracks(this.tracks, rule);
      title = rule?.name || "自定义分类";
      desc = rule?.desc || "自定义筛选分类";
      tag = "自定义分类";
      backView = "categories";
    }

    return { base, tracks: this._applySearchAndSort(base), title, desc, tag, backView, playlistObj, exportId, albumObj, showAz };
  }

  _renderTrackCollectionView(container) {
    const col = this._resolveCurrentCollection();
    const { base, tracks, title, desc, tag, backView, playlistObj, exportId, albumObj, showAz } = col;
    const coverUrl = playlistObj?.cover_url || albumObj?.coverUrl || tracks.find((t) => t.cover_url)?.cover_url || "";

    const bulkBarHtml = this.bulkMode
      ? `<div class="bulk-bar">
          <div style="display:flex;align-items:center;gap:10px;font-size:13px;font-weight:700">
            <span>已选 ${this.selectedIds.size} 首</span>
            <button class="btn-secondary" id="btnBulkSelectAll" style="padding:4px 10px;font-size:12px">全选当前 (${tracks.length})</button>
          </div>
          <div style="display:flex;gap:6px;flex-wrap:wrap">
            <button class="btn-secondary" id="btnBulkPlayNext" style="padding:5px 10px;font-size:12px">下一首插队</button>
            <button class="btn-secondary" id="btnBulkLike" style="padding:5px 10px;font-size:12px">加入喜欢</button>
            <button class="btn-secondary" id="btnBulkPlaylist" style="padding:5px 10px;font-size:12px">批量加入歌单</button>
            <button class="btn-secondary" id="btnBulkCloud" style="padding:5px 10px;font-size:12px">上传 Google Drive</button>
            <button class="btn-secondary" id="btnBulkPhone" style="padding:5px 10px;font-size:12px">发送到手机</button>
            <button class="btn-secondary danger" id="btnBulkExit" style="padding:5px 10px;font-size:12px">退出多选</button>
          </div>
        </div>`
      : "";

    const presentLetters = new Set(base.map((t) => getInitialLetter(t.title)));
    const azHtml =
      showAz && base.length > 0
        ? `<div class="az-bar" title="A-Z 首字母拼音快查">
            ${this.azFilter ? `<button class="az-btn active" data-az="" title="显示全部">全</button>` : ""}
            ${AZ_LETTERS.map((ch) => {
              const has = presentLetters.has(ch);
              const act = this.azFilter === ch ? "active" : "";
              return `<button class="az-btn ${has ? "has-items" : ""} ${act}" data-az="${ch}" ${has ? "" : "disabled"}>${ch}</button>`;
            }).join("")}
          </div>`
        : "";

    const isMultiDiscAlbum = Boolean(albumObj && albumObj.discCount > 1 && this.sortField === "default");
    const tableHtml = this._buildTrackTableHtml(tracks, { groupByDisc: isMultiDiscAlbum });

    const isCompactHome = this.currentView === "library";
    const headerHtml = isCompactHome
      ? `<div class="compact-head">
          <div class="compact-head-left">
            <h1 class="compact-title">${escapeHtml(title)}</h1>
            <span class="compact-sub">共 ${tracks.length} 首${this.azFilter ? ` · 筛选「${this.azFilter}」` : ""}</span>
          </div>
          <div class="compact-actions">
            <button class="btn-primary" id="btnPlayAll" ${tracks.length ? "" : "disabled"}>${SVG.play}<span>播放全部</span></button>
            <button class="btn-secondary" id="btnShuffleAll" ${tracks.length ? "" : "disabled"}>${SVG.shuffle}<span>随机播放</span></button>
            <button class="btn-secondary btn-icon-only" id="btnHeaderMore" title="更多操作" aria-label="更多操作">${SVG.moreH}</button>
          </div>
        </div>`
      : `${backView ? `<div style="margin-bottom:10px"><button class="btn-secondary" id="btnHeroBack" style="padding:5px 12px;font-size:12px;min-height:30px">← 返回</button></div>` : ""}
        <div class="view-hero">
          <div class="hero-art" style="background:rgba(255,255,255,0.06)">${coverUrl ? `<img src="${this._thumbUrl(coverUrl, 256)}" decoding="async" alt="" />` : SVG.note}</div>
          <div class="hero-info">
            <div class="hero-tag">${escapeHtml(tag)} · ${tracks.length} 首${this.azFilter ? ` · 筛选「${this.azFilter}」` : ""}</div>
            <h1 class="hero-title">${escapeHtml(title)}</h1>
            <div class="hero-desc">${escapeHtml(desc)}</div>
            <div class="hero-actions">
              <button class="btn-primary" id="btnPlayAll" ${tracks.length ? "" : "disabled"}>${SVG.play}<span>播放全部</span></button>
              <button class="btn-secondary" id="btnShuffleAll" ${tracks.length ? "" : "disabled"}>${SVG.shuffle}<span>随机播放</span></button>
              <button class="btn-secondary btn-icon-only" id="btnHeaderMore" title="更多操作" aria-label="更多操作">${SVG.moreH}</button>
            </div>
          </div>
        </div>`;

    container.innerHTML = `
      ${headerHtml}
      ${bulkBarHtml}
      <div class="songs-az-layout">
        <div class="songs-az-main">${tableHtml}</div>
        ${azHtml}
      </div>
    `;

    container.querySelector("#btnHeroBack")?.addEventListener("click", () => this.navigate(backView));
    container.querySelector("#btnPlayAll")?.addEventListener("click", () => { if (tracks.length) this.player.setQueue(tracks, 0); });
    container.querySelector("#btnShuffleAll")?.addEventListener("click", () => {
      if (tracks.length) {
        this.player.setQueue(tracks, 0, { autoPlay: true, forceShuffle: true });
        showToast("已开始随机播放", "info", 1500);
      }
    });
    container.querySelector("#btnHeaderMore")?.addEventListener("click", (e) => {
      e.stopPropagation();
      const rect = e.currentTarget.getBoundingClientRect();
      this.openHeaderMoreMenu({ rect, tracks, playlistObj, exportId, albumObj });
    });

    // Bulk bar actions
    container.querySelector("#btnBulkSelectAll")?.addEventListener("click", () => {
      if (this.selectedIds.size === tracks.length) this.selectedIds.clear();
      else tracks.forEach((t) => this.selectedIds.add(t.id));
      this.renderCurrentView();
    });
    container.querySelector("#btnBulkExit")?.addEventListener("click", () => {
      this.bulkMode = false;
      this.selectedIds.clear();
      this.renderCurrentView();
    });
    const getSelectedTracks = () => tracks.filter((t) => this.selectedIds.has(t.id));
    container.querySelector("#btnBulkPlayNext")?.addEventListener("click", () => {
      const sel = getSelectedTracks();
      if (!sel.length) return showToast("请先勾选歌曲", "warn");
      this.player.insertNext(sel);
      showToast(`已将 ${sel.length} 首歌曲插入下一首播放`, "ok", 2200);
    });
    container.querySelector("#btnBulkLike")?.addEventListener("click", async () => {
      const ids = [...this.selectedIds];
      if (!ids.length) return showToast("请先勾选歌曲", "warn");
      await apiRequest("/api/tracks/batch-like", { method: "POST", body: { track_ids: ids, liked: true } });
      await this.refreshAll();
      this.renderCurrentView();
      showToast(`已将 ${ids.length} 首加入我喜欢`, "ok");
    });
    container.querySelector("#btnBulkPlaylist")?.addEventListener("click", () => {
      const ids = [...this.selectedIds];
      if (!ids.length) return showToast("请先勾选歌曲", "warn");
      this.openBatchAddToPlaylistModal(ids);
    });
    container.querySelector("#btnBulkCloud")?.addEventListener("click", async () => {
      const ids = [...this.selectedIds];
      if (!ids.length) return showToast("请先勾选歌曲", "warn");
      try {
        const res = await apiRequest("/api/gdrive/upload/tracks", { method: "POST", body: { track_ids: ids } });
        await this.refreshGdriveStatus();
        showToast(`已将 ${res.enqueued} 首歌曲加入 Google Drive 上传队列`, "ok", 3200);
      } catch (e) {
        showToast(e.message, "warn");
      }
    });
    container.querySelector("#btnBulkPhone")?.addEventListener("click", async () => {
      const ids = [...this.selectedIds];
      if (!ids.length) return showToast("请先勾选歌曲", "warn");
      await apiRequest("/api/sync/push-tracks", { method: "POST", body: { track_ids: ids } });
      await this._refreshSyncStatusQuiet();
      showToast(`已将 ${ids.length} 首加入「发送到手机」待传清单`, "ok", 3000);
    });

    // A-Z filter clicks
    container.querySelectorAll("[data-az]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const ch = btn.getAttribute("data-az") || "";
        this.azFilter = this.azFilter === ch ? "" : ch;
        this.renderCurrentView();
      });
    });

    this._bindTrackTableEvents(container, tracks, playlistObj);
  }

  _shortQualityTag(t) {
    if (!t) return "";
    if (t.quality_tier === "hires") return "Hi-Res";
    const fmt = String(t.format_label || "").trim().toUpperCase();
    if (!fmt) return "";
    if (fmt.includes("FLAC")) return "FLAC";
    if (fmt.includes("WAV")) return "WAV";
    if (fmt.includes("ALAC")) return "ALAC";
    if (fmt.includes("APE")) return "APE";
    if (fmt.includes("DSD") || fmt.includes("DSF")) return "DSD";
    if (fmt.includes("MP3")) return "MP3";
    if (fmt.includes("AAC") || fmt.includes("M4A")) return "AAC";
    return fmt.slice(0, 6);
  }

  openHeaderMoreMenu({ rect, tracks, playlistObj, exportId, albumObj }) {
    const menu = document.getElementById("contextMenu");
    if (!menu) return;
    const items = [];
    items.push(`<button class="ctx-item" data-hact="bulk">${this.bulkMode ? "退出多选模式" : "多选歌曲"}</button>`);
    if (this.serverInfo?.is_local_client) {
      items.push(`<button class="ctx-item" data-hact="import">添加本地音乐文件夹</button>`);
    }
    if (albumObj) {
      items.push(`<button class="ctx-item" data-hact="album_cover">更换整张专辑封面</button>`);
    }
    if (playlistObj) {
      items.push(`<div class="ctx-sep"></div>`);
      items.push(`<button class="ctx-item" data-hact="upload_cloud">上传到 Google 云盘</button>`);
      items.push(`<button class="ctx-item" data-hact="export_m3u8">导出歌单 (.m3u8)</button>`);
    }
    if (tracks.length && (playlistObj || this.currentView === "smart:liked")) {
      items.push(`<button class="ctx-item" data-hact="export_zip">打包下载 ZIP</button>`);
    }
    if (playlistObj && !playlistObj.is_system) {
      items.push(`<div class="ctx-sep"></div>`);
      items.push(`<button class="ctx-item danger" data-hact="delete_pl">删除歌单</button>`);
    }

    menu.innerHTML = items.join("");
    menu.classList.remove("hidden");
    if (isEn()) translateSubtree(menu);
    const mw = menu.offsetWidth || 200;
    const mh = menu.offsetHeight || 220;
    const left = Math.min(Math.max(8, rect.right - mw), window.innerWidth - mw - 10);
    const top = Math.min(Math.max(8, rect.bottom + 6), window.innerHeight - mh - 10);
    menu.style.left = `${left}px`;
    menu.style.top = `${top}px`;

    menu.querySelectorAll("[data-hact]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const act = btn.getAttribute("data-hact");
        this.closeContextMenu();
        if (act === "bulk") {
          this.bulkMode = !this.bulkMode;
          if (!this.bulkMode) this.selectedIds.clear();
          this.renderCurrentView();
        } else if (act === "import") {
          this.openImportFolderWorkflow();
        } else if (act === "album_cover" && albumObj) {
          this.openAlbumCoverModal(albumObj.name);
        } else if (act === "upload_cloud" && playlistObj) {
          try {
            const res = await apiRequest(`/api/gdrive/upload/playlist/${playlistObj.id}`, { method: "POST" });
            await this.refreshGdriveStatus();
            showToast(`已将歌单「${playlistObj.name}」的 ${res.enqueued} 首歌曲加入云盘上传队列`, "ok", 3200);
          } catch (e) {
            showToast(e.message, "warn");
          }
        } else if (act === "export_m3u8" && playlistObj) {
          window.open(`/api/playlists/${playlistObj.id}/m3u8`, "_blank");
        } else if (act === "export_zip") {
          window.open(`/api/playlists/${exportId}/export`, "_blank");
        } else if (act === "delete_pl" && playlistObj) {
          if (!confirm(`确定删除歌单「${playlistObj.name}」吗？（不会删除电脑里的歌曲文件）`)) return;
          await apiRequest(`/api/playlists/${playlistObj.id}`, { method: "DELETE" });
          await this.refreshAll();
          this.navigate("cat:playlists");
          showToast("已删除歌单", "ok");
        }
      });
    });
  }

  _buildTrackTableHtml(tracks, { groupByDisc = false } = {}) {
    if (!tracks.length) {
      return `<div class="empty-box">
        <div class="empty-title">这里还没有歌曲</div>
        <div class="empty-sub">将音乐放入 <code>${escapeHtml(this.serverInfo?.library_dir || "Library")}</code>，或前往「设置」添加本地音乐文件夹 / 从 Google 云盘下载。</div>
        <div style="display:flex;gap:10px;justify-content:center;flex-wrap:wrap">
          <button class="btn-primary" id="btnEmptyScan">刷新曲库</button>
          <button class="btn-secondary" id="btnEmptyCloud">前往 Google 云盘</button>
        </div>
      </div>`;
    }

    const curId = this.player.currentTrack?.id;
    const isActuallyPlaying = curId && !this.player.audio.paused;
    const isProMode = this.uiStyle === "audiophile";
    const arrow = (f) => (this.sortField !== f ? `<span class="sort-arrow" style="opacity:0.3">↕</span>` : `<span class="sort-arrow">${this.sortDir === "asc" ? "↑" : "↓"}</span>`);
    const cls = (f) => (this.sortField === f ? "sort-col active" : "sort-col");

    const renderRow = (t, idx) => {
      const isPlaying = curId === t.id;
      const isChecked = this.selectedIds.has(t.id);
      const thumb = t.cover_url ? `<img class="track-thumb" src="${this._thumbUrl(t.cover_url, 96)}" loading="lazy" decoding="async" alt="" />` : SVG.note;
      const idxCell = this.bulkMode
        ? `<input type="checkbox" class="bulk-chk" data-bulk-id="${t.id}" ${isChecked ? "checked" : ""} data-stop-prop="1" />`
        : isPlaying
          ? isActuallyPlaying
            ? `<div class="eq-bars"><span></span><span></span><span></span></div>`
            : `<span style="color:var(--accent);font-weight:700">▶</span>`
          : `${idx + 1}`;
      const tier = t.quality_tier || (t.is_lossless ? "lossless" : "standard");
      const qShort = this._shortQualityTag(t);
      const qTitle = t.quality_badge || t.format_label || "";
      const proQualCol = isProMode
        ? `<div class="track-quality-col" title="${escapeHtml(qTitle)}">
             <span class="q-badge ${tier}">
               <span class="q-fmt">${escapeHtml(t.format_label || "AUDIO")}</span>
               ${t.quality_short ? `<span class="q-spec">${escapeHtml(t.quality_short)}</span>` : ""}
             </span>
           </div>`
        : "";
      return `
        <div class="track-row ${isPlaying ? "playing" : ""} ${isChecked ? "selected-bulk" : ""}" data-play-idx="${idx}" data-track-id="${t.id}">
          <div class="track-idx">${idxCell}</div>
          <div class="track-main">
            <div class="track-thumb-wrap">
              ${thumb}
              <div class="track-thumb-play">${SVG.play}</div>
            </div>
            <div class="track-text">
              <div class="track-title">
                <span class="track-title-name">${escapeHtml(t.title)}</span>
                ${!isProMode && qShort ? `<span class="q-mini ${tier}" title="${escapeHtml(qTitle)}">${escapeHtml(qShort)}</span>` : ""}
                ${t.has_synced_lyrics ? `<span class="tag-mini lrc" title="支持滚动歌词">词</span>` : ""}
              </div>
            </div>
          </div>
          <div class="track-artist-col" title="${escapeHtml(t.artist)}">
            <span class="track-link" data-jump-artist="${escapeHtml(splitArtistNames(t.artist)[0])}" data-stop-prop="1">${escapeHtml(t.artist)}</span>
          </div>
          <div class="track-album-col" title="${escapeHtml(t.album || "—")}">
            ${t.album ? escapeHtml(t.album) : `<span style="opacity:0.4">—</span>`}
          </div>
          ${proQualCol}
          <div class="track-dur">${formatTime(t.duration)}</div>
          <div class="track-ops" data-stop-prop="1">
            <button class="row-btn ${t.liked ? "liked" : ""}" data-op="like" data-id="${t.id}" title="喜欢">${SVG.heart}</button>
            <button class="row-btn" data-op="more" data-id="${t.id}" title="更多操作">${SVG.moreH}</button>
          </div>
        </div>`;
    };

    let bodyHtml = "";
    if (groupByDisc) {
      const discs = groupAlbumTracksByDisc(tracks);
      let flatIdx = 0;
      for (const d of discs) {
        bodyHtml += `<div class="disc-divider">Disc ${d.disc} · ${d.tracks.length} 首</div>`;
        for (const t of d.tracks) {
          bodyHtml += renderRow(t, flatIdx++);
        }
      }
    } else {
      bodyHtml = tracks.map((t, idx) => renderRow(t, idx)).join("");
    }

    return `
      <div class="track-table-wrap ${isProMode ? "audiophile-table" : ""}">
        <div class="track-header-row">
          <span style="text-align:center">#</span>
          <button type="button" class="${cls("title")}" data-sort="title">歌曲 ${arrow("title")}</button>
          <button type="button" class="${cls("artist")}" data-sort="artist">歌手 ${arrow("artist")}</button>
          <button type="button" class="${cls("album")} col-album" data-sort="album">专辑 ${arrow("album")}</button>
          ${isProMode ? `<button type="button" class="${cls("quality")}" data-sort="quality">音质参数 ${arrow("quality")}</button>` : ""}
          <button type="button" class="${cls("duration")}" data-sort="duration">时长 ${arrow("duration")}</button>
          <span style="text-align:right">操作</span>
        </div>
        <div class="track-list">${bodyHtml}</div>
      </div>`;
  }

  _bindTrackTableEvents(container, tracks, playlistObj) {
    container.querySelector("#btnEmptyScan")?.addEventListener("click", () => this.runScan(true));
    container.querySelector("#btnEmptyCloud")?.addEventListener("click", () => this.navigate("cloud"));
    container.querySelectorAll("[data-sort]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const f = btn.getAttribute("data-sort");
        if (this.sortField !== f) { this.sortField = f; this.sortDir = f === "quality" || f === "duration" ? "desc" : "asc"; }
        else if (this.sortDir === "asc") this.sortDir = "desc";
        else { this.sortField = "default"; this.sortDir = "asc"; }
        this.renderCurrentView();
      });
    });
    container.querySelectorAll("[data-jump-artist]").forEach((el) => {
      el.addEventListener("click", (e) => {
        e.stopPropagation();
        this.navigate(`artist:${el.getAttribute("data-jump-artist")}`);
      });
    });
    container.querySelectorAll("[data-bulk-id]").forEach((chk) => {
      chk.addEventListener("change", (e) => {
        e.stopPropagation();
        const id = Number(chk.getAttribute("data-bulk-id"));
        if (chk.checked) this.selectedIds.add(id);
        else this.selectedIds.delete(id);
        this.renderCurrentView();
      });
    });
    container.querySelectorAll("[data-play-idx]").forEach((row) => {
      const tid = Number(row.getAttribute("data-track-id"));
      row.addEventListener("click", (e) => {
        if (e.target.closest("[data-stop-prop]")) return;
        if (this.bulkMode) {
          if (this.selectedIds.has(tid)) this.selectedIds.delete(tid);
          else this.selectedIds.add(tid);
          this.renderCurrentView();
          return;
        }
        this.player.setQueue(tracks, Number(row.getAttribute("data-play-idx")));
      });
      row.addEventListener("contextmenu", (e) => {
        e.preventDefault();
        const tr = this.tracks.find((x) => x.id === tid);
        if (tr) this.openTrackContextMenu(tr, e.clientX, e.clientY, playlistObj);
      });
    });
    container.querySelectorAll("[data-op]").forEach((btn) => {
      btn.addEventListener("click", async (e) => {
        e.stopPropagation();
        const op = btn.getAttribute("data-op");
        const track = this.tracks.find((t) => t.id === Number(btn.getAttribute("data-id")));
        if (!track) return;
        if (op === "like") await this.toggleLikeTrack(track);
        else if (op === "next") {
          this.player.insertNext(track);
          showToast(`已将《${track.title}》加入下一首播放`, "ok", 1800);
        } else if (op === "more") {
          const rect = btn.getBoundingClientRect();
          this.openTrackContextMenu(track, rect.right, rect.bottom + 4, playlistObj);
        }
      });
    });
  }

  /* ==================== Full Track Context Menu (Right-click & ⋮) ==================== */
  openTrackContextMenu(track, x, y, playlistObj = null) {
    const menu = document.getElementById("contextMenu");
    if (!menu) return;
    const albName = (track.album || "").trim() || "单曲 / 未知专辑";
    menu.innerHTML = `
      <div class="ctx-head">
        <div class="ctx-head-title">${escapeHtml(track.title)}</div>
        <div class="ctx-head-sub">${escapeHtml(track.artist)}${track.quality_badge ? ` · ${escapeHtml(track.quality_badge)}` : ""}</div>
      </div>
      <button class="ctx-item" data-ctx="next">下一首播放</button>
      <button class="ctx-item" data-ctx="like">${track.liked ? "取消喜欢" : "加入我喜欢"}</button>
      <button class="ctx-item" data-ctx="playlist">加入歌单...</button>
      <button class="ctx-item" data-ctx="bulk">多选批量管理</button>
      <div class="ctx-sep"></div>
      <button class="ctx-item" data-ctx="lyrics">歌词管理（搜词 / 编辑 / 导入）</button>
      <button class="ctx-item" data-ctx="cover_single">更换单曲封面</button>
      <button class="ctx-item" data-ctx="cover_album">更换整张专辑封面</button>
      <div class="ctx-sep"></div>
      <button class="ctx-item" data-ctx="cloud">上传到 Google 云盘</button>
      <button class="ctx-item" data-ctx="phone">发送到手机</button>
      <button class="ctx-item" data-ctx="reveal">打开文件所在位置</button>
      <div class="ctx-sep"></div>
      <button class="ctx-item" data-ctx="edit">编辑歌曲信息</button>
      <button class="ctx-item danger" data-ctx="delete">${playlistObj ? `从「${escapeHtml(playlistObj.name)}」移出` : "删除歌曲"}</button>
    `;

    menu.classList.remove("hidden");
    if (isEn()) translateSubtree(menu);
    const mw = menu.offsetWidth || 240;
    const mh = menu.offsetHeight || 380;
    const left = Math.min(Math.max(8, x), window.innerWidth - mw - 10);
    const top = Math.min(Math.max(8, y), window.innerHeight - mh - 10);
    menu.style.left = `${left}px`;
    menu.style.top = `${top}px`;

    menu.querySelectorAll("[data-ctx]").forEach((item) => {
      item.addEventListener("click", async () => {
        const act = item.getAttribute("data-ctx");
        this.closeContextMenu();
        if (act === "next") {
          this.player.insertNext(track);
          showToast(`已将《${track.title}》设为下一首播放`, "ok", 1800);
        } else if (act === "like") {
          await this.toggleLikeTrack(track);
        } else if (act === "playlist") {
          this.openBatchAddToPlaylistModal([track.id]);
        } else if (act === "bulk") {
          this.bulkMode = true;
          this.selectedIds.add(track.id);
          this.renderCurrentView();
          showToast("已开启多选模式，可勾选多首歌曲批量加入歌单或上传", "info", 2400);
        } else if (act === "lyrics") {
          this.openLyricsCoverModal(track, "lrc");
        } else if (act === "cover_single") {
          this.openLyricsCoverModal(track, "cov");
        } else if (act === "cover_album") {
          this.openAlbumCoverModal(albName);
        } else if (act === "cloud") {
          try {
            await apiRequest("/api/gdrive/upload/tracks", { method: "POST", body: { track_ids: [track.id] } });
            await this.refreshGdriveStatus();
            showToast(`已将《${track.title}》加入 Google Drive 上传队列`, "ok", 2800);
          } catch (e) {
            showToast(e.message, "warn");
          }
        } else if (act === "phone") {
          await apiRequest("/api/sync/push-tracks", { method: "POST", body: { track_ids: [track.id] } });
          await this._refreshSyncStatusQuiet();
          showToast(`已将《${track.title}》加入手机互传待发清单`, "ok", 2600);
        } else if (act === "reveal") {
          try {
            await apiRequest(`/api/tracks/${track.id}/reveal`, { method: "POST" });
          } catch (e) {
            showToast(e.message, "warn");
          }
        } else if (act === "edit") {
          this.openEditTrackModal(track);
        } else if (act === "delete") {
          if (playlistObj) {
            await apiRequest(`/api/playlists/${playlistObj.id}/tracks/${track.id}`, { method: "DELETE" });
            showToast(`已从「${playlistObj.name}」移出《${track.title}》`, "ok");
            await this.refreshAll();
            this.renderCurrentView();
          } else {
            this.openDeleteTrackModal(track);
          }
        }
      });
    });
  }

  closeContextMenu() {
    document.getElementById("contextMenu")?.classList.add("hidden");
  }

  /* ==================== Scan, Likes & Player UI Sync ==================== */
  async runScan(autoMatch = true) {
    const btn = document.getElementById("btnQuickScan");
    if (btn) btn.classList.add("spinning");
    showToast("正在刷新曲库...");
    try {
      const res = await apiRequest("/api/library/scan", { method: "POST", body: { auto_match: autoMatch, prune_missing: true } });
      await this.refreshAll();
      this.renderCurrentView();
      const extra = res.removed ? `，清理失效记录 ${res.removed} 首` : "";
      showToast(`曲库已刷新：新增 ${res.added} 首${extra}，共 ${res.total} 首`, "ok", 3200);
    } catch (e) {
      showToast(`刷新失败：${e.message}`, "warn");
    } finally {
      if (btn) btn.classList.remove("spinning");
    }
  }

  async toggleLikeTrack(track) {
    if (track.is_cloud) return showToast("云端试听曲目请先下载回本地再收藏", "info");
    const updated = await apiRequest(`/api/tracks/${track.id}`, { method: "PATCH", body: { liked: !track.liked } });
    this.tracks = this.tracks.map((t) => (t.id === updated.id ? updated : t));
    this.player.refreshCurrentTrackMetadata(updated);
    document.getElementById("navBadgeLiked").textContent = String(this.tracks.filter((t) => t.liked).length);
    this._syncLikeButtons(updated);
    // Lightweight in-place DOM update instead of re-rendering the entire track table!
    document.querySelectorAll(`.row-btn[data-op="like"][data-id="${updated.id}"]`).forEach((btn) => {
      btn.classList.toggle("liked", Boolean(updated.liked));
    });
    if (this.currentView === "smart:liked") this.renderCurrentView();
  }

  _updateDocumentTitle() {
    const t = this.player.currentTrack;
    if (!t) { document.title = "云韵音乐"; return; }
    document.title = `${this.player.audio.paused ? "⏸" : "▶"} ${t.title} - ${t.artist} | 云韵音乐`;
  }

  _onTrackChange(track, lines) {
    document.documentElement.style.setProperty("--imm-color", track.theme_color || "#c20c0c");
    const cover = track.cover_url || "";
    const setImg = (imgId, fbId, srcUrl) => {
      const img = document.getElementById(imgId);
      const fb = document.getElementById(fbId);
      if (!img || !fb) return;
      if (srcUrl) { img.src = srcUrl; img.classList.remove("hidden"); fb.classList.add("hidden"); }
      else { img.classList.add("hidden"); fb.classList.remove("hidden"); }
    };
    setImg("miniCover", "miniCoverFallback", this._thumbUrl(cover, 96));
    setImg("immCover", "immCoverFallback", cover);
    setImg("immSquareCover", "immSquareFallback", cover);
    this._applyPreblurredBackdrop(cover, track.theme_color || "#2a1215");

    document.getElementById("miniTitle").textContent = track.title;
    document.getElementById("miniArtist").textContent = track.artist;
    document.getElementById("immTitle").textContent = track.title;
    document.getElementById("immMetaLine").textContent = `${track.artist}${track.album ? ` · ${track.album}` : ""}`;
    document.getElementById("immHeaderTitle").textContent = track.title;
    document.getElementById("immHeaderSub").textContent = track.artist;

    const badgeText = track.quality_badge || track.format_label || "";
    const fmtBadge = document.getElementById("immFormatBadge");
    if (fmtBadge) { fmtBadge.textContent = badgeText; fmtBadge.classList.toggle("hidden", !badgeText); }
    this._syncPlayerQualityPill(track);

    if (this.themeAutoCover) this._applyAppearance();
    this._updateDocumentTitle();
    this._syncLikeButtons(track);
    this._renderImmersiveLyrics(lines);
    this._renderDockLyrics();
    this._renderAllQueues();
    this._syncPlayingRowsDom();
  }

  _applyPreblurredBackdrop(coverUrl, fallbackColor) {
    const immBg = document.getElementById("immersiveBg");
    if (!immBg) return;
    immBg.style.backgroundColor = fallbackColor;
    if (!coverUrl) { immBg.style.backgroundImage = "none"; return; }
    const cached = this._blurBgCache.get(coverUrl);
    if (cached) { immBg.style.backgroundImage = `url("${cached}")`; return; }
    const img = new Image();
    img.crossOrigin = "anonymous";
    img.onload = () => {
      try {
        const c = document.createElement("canvas");
        c.width = 64; c.height = 64;
        const g = c.getContext("2d");
        g.filter = "blur(8px) saturate(1.45) brightness(0.36)";
        g.drawImage(img, -8, -8, 80, 80);
        const dataUrl = c.toDataURL("image/jpeg", 0.78);
        this._blurBgCache.set(coverUrl, dataUrl);
        if (this.player.currentTrack?.cover_url === coverUrl) immBg.style.backgroundImage = `url("${dataUrl}")`;
      } catch (_) { immBg.style.backgroundImage = "none"; }
    };
    img.src = coverUrl;
  }

  _syncPlayingRowsDom() {
    const curId = this.player.currentTrack?.id;
    const isActuallyPlaying = Boolean(curId) && !this.player.audio.paused;
    document.querySelectorAll(".track-row[data-track-id]").forEach((row) => {
      const tid = Number(row.getAttribute("data-track-id"));
      const idx = Number(row.getAttribute("data-play-idx"));
      const active = tid === curId;
      row.classList.toggle("playing", active);
      if (!this.bulkMode) {
        const idxEl = row.querySelector(".track-idx");
        if (idxEl) {
          idxEl.innerHTML = active
            ? isActuallyPlaying
              ? `<div class="eq-bars"><span></span><span></span><span></span></div>`
              : `<span style="color:var(--accent);font-weight:700">▶</span>`
            : `${idx + 1}`;
        }
      }
    });
  }

  _syncLikeButtons(track) {
    if (!track || this.player.currentTrack?.id !== track.id) return;
    const liked = Boolean(track.liked);
    for (const id of ["btnMiniLike", "btnImmLike"]) document.getElementById(id)?.classList.toggle("liked", liked);
  }

  _onPlayStateChange({ paused, playMode }) {
    document.body.classList.toggle("is-playing", !paused);
    document.getElementById("btnPlayPause").innerHTML = paused ? SVG.play : SVG.pause;
    document.getElementById("btnImmPlayPause").innerHTML = paused ? SVG.playLg : SVG.pauseLg;
    document.getElementById("turntableWrap")?.classList.toggle("playing", !paused);
    if (!paused) this._startVizLoop();

    const modeSvg = playMode === "shuffle" ? SVG.shuffle : playMode === "single" ? SVG.single : SVG.loop;
    const modeTitle = playMode === "shuffle" ? "随机播放 (S)" : playMode === "single" ? "单曲循环 (S)" : "顺序循环 (S)";
    const b1 = document.getElementById("btnPlayMode");
    const b2 = document.getElementById("btnImmMode");
    if (b1) { b1.innerHTML = modeSvg; b1.title = modeTitle; b1.classList.toggle("active", playMode !== "loop"); }
    if (b2) { b2.innerHTML = modeSvg; b2.title = modeTitle; }
    const hint = document.getElementById("dockModeHint");
    if (hint) hint.textContent = playMode === "shuffle" ? "随机播放队列" : playMode === "single" ? "单曲循环" : "顺序播放";
    this._updateDocumentTitle();
    this._syncVolumeUi();
    this._syncPlayingRowsDom();
  }

  _startVizLoop() {
    if (this._vizRaf) return;
    const canvas = document.getElementById("immSpectrum");
    const ctx = canvas ? canvas.getContext("2d") : null;
    const halo = document.getElementById("vinylBeatHalo");
    const sqHalo = document.getElementById("coverGlowHalo");

    const dpr = Math.min(window.devicePixelRatio || 1, 3);
    const cssW = 340, cssH = 44;
    if (canvas && (canvas.width !== Math.round(cssW * dpr) || canvas.height !== Math.round(cssH * dpr))) {
      canvas.width = Math.round(cssW * dpr);
      canvas.height = Math.round(cssH * dpr);
    }
    let cachedGrad = null;
    if (ctx && canvas) {
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      cachedGrad = ctx.createLinearGradient(0, cssH, 0, 0);
      cachedGrad.addColorStop(0, "rgba(255,255,255,0.22)");
      cachedGrad.addColorStop(0.55, "rgba(255,255,255,0.72)");
      cachedGrad.addColorStop(1, "#ff7b7b");
    }

    const tick = (now) => {
      const ov = document.getElementById("immersiveOverlay");
      const playing = !this.player.audio.paused;
      const visible = ov && !ov.classList.contains("hidden");
      if (!visible) { this._vizRaf = 0; return; }
      if (playing && !this.player._seeking) this.player._syncLyrics();

      if (now - this._lastVizDrawTs >= 32) {
        this._lastVizDrawTs = now;
        const barCount = this._vizBars.length;
        let bassEnergy = 0;
        const { analyser, freqData } = this.player.getAnalyser();

        if (playing && analyser && freqData) {
          analyser.getByteFrequencyData(freqData);
          for (let b = 0; b < 5; b++) bassEnergy += freqData[b] || 0;
          bassEnergy = Math.min(1, bassEnergy / (5 * 220));
          for (let i = 0; i < barCount; i++) {
            const bin = Math.min(freqData.length - 1, Math.floor(2 + i * 1.4));
            const v = (freqData[bin] || 0) / 255;
            this._vizBars[i] = this._vizBars[i] * 0.68 + v * 0.32;
          }
        } else if (playing) {
          const t = now / 1000;
          bassEnergy = 0.35 + 0.22 * Math.sin(t * 3.8);
          for (let i = 0; i < barCount; i++) {
            const v = 0.16 + 0.34 * Math.abs(Math.sin(t * 3.2 + i * 0.42)) * (1 - Math.abs(i - barCount / 2) / (barCount * 0.65));
            this._vizBars[i] = this._vizBars[i] * 0.72 + v * 0.28;
          }
        } else {
          for (let i = 0; i < barCount; i++) this._vizBars[i] *= 0.82;
        }

        const sc = (0.96 + bassEnergy * 0.1).toFixed(3);
        const op = (0.3 + bassEnergy * 0.5).toFixed(2);
        if (halo) { halo.style.transform = `scale3d(${sc}, ${sc}, 1)`; halo.style.opacity = op; }
        if (sqHalo) { sqHalo.style.transform = `scale3d(${sc}, ${sc}, 1)`; sqHalo.style.opacity = op; }

        if (ctx && canvas) {
          ctx.clearRect(0, 0, cssW, cssH);
          const gap = 5;
          const bw = (cssW - gap * (barCount - 1)) / barCount;
          ctx.fillStyle = cachedGrad;
          for (let i = 0; i < barCount; i++) {
            const bh = Math.max(3, Math.round(Math.max(0.08, this._vizBars[i]) * (cssH - 6)));
            ctx.fillRect(i * (bw + gap), cssH - bh, bw, bh);
          }
        }
      }
      if (playing || this._vizBars.some((v) => v > 0.02)) this._vizRaf = requestAnimationFrame(tick);
      else this._vizRaf = 0;
    };
    this._vizRaf = requestAnimationFrame(tick);
  }

  _onProgress({ ratio, curText, durText }) {
    const val = Math.round(ratio * 1000);
    const pct = ratio * 100;
    const s1 = document.getElementById("seekBar");
    const s2 = document.getElementById("immSeekBar");
    if (s1) { s1.value = String(val); setSliderFill(s1, pct); }
    if (s2) { s2.value = String(val); setSliderFill(s2, pct); }
    document.getElementById("timeCurrent").textContent = curText;
    document.getElementById("timeTotal").textContent = durText;
    document.getElementById("immTimeCurrent").textContent = curText;
    document.getElementById("immTimeTotal").textContent = durText;
  }

  _renderImmersiveLyrics(lines) {
    const list = document.getElementById("lyricsList");
    const viewport = document.getElementById("lyricsViewport");
    if (!list) return;
    if (!lines || !lines.length) {
      list.innerHTML = `<div class="lyric-empty">暂无歌词，点击右上角「歌词与封面」匹配</div>`;
      this._lyricNodes = [];
      this._lyricCenters = [];
      return;
    }
    list.innerHTML =
      `<div class="lyric-spacer"></div>` +
      lines
        .map((ln, idx) => {
          const mains = Array.isArray(ln.mainLines) && ln.mainLines.length ? ln.mainLines : String(ln.text || "").split("\n");
          const mainHtml = mains.map((m) => `<div class="lyric-main-line">${escapeHtml(m)}</div>`).join("");
          return (
            `<div class="lyric-line" data-lrc-idx="${idx}" data-lrc-time="${ln.time}">` +
            `<div class="lyric-main">${mainHtml}</div>` +
            (ln.trans ? `<div class="lyric-trans">${escapeHtml(ln.trans)}</div>` : "") +
            `</div>`
          );
        })
        .join("") +
      `<div class="lyric-spacer"></div>`;

    const hasTrans = lines.some((l) => Boolean(l.trans));
    const biBtn = document.getElementById("btnImmBilingual");
    if (biBtn) {
      biBtn.classList.toggle("active", hasTrans && this._showBilingual);
      biBtn.textContent = hasTrans ? (this._showBilingual ? "双语" : "原文") : "生成翻译";
    }
    list.querySelectorAll(".lyric-line").forEach((el) => {
      el.addEventListener("click", () => {
        const t = Number(el.getAttribute("data-lrc-time"));
        if (t >= 0) {
          this._userScrollingLyrics = false;
          this.player.seekTo(Math.max(0, t - Number(this.player.currentTrack?.lyrics_offset || 0)));
        }
      });
    });
    if (viewport) {
      requestAnimationFrame(() => {
        requestAnimationFrame(() => {
          this._cacheLyricMetrics();
          this._scrollLyricIndexToCenter(Math.max(0, this.player.activeLyricIdx), "instant");
        });
      });
    }
  }

  _renderDockLyrics() {
    const host = document.getElementById("dockLyricsList");
    if (!host) return;
    const lines = this.player.lyricsLines || [];
    if (!lines.length) {
      host.innerHTML = `<div class="dock-empty">${this.player.currentTrack ? "当前歌曲暂无歌词" : "播放歌曲后在此同步预览歌词"}</div>`;
      return;
    }
    const activeIdx = this.player.activeLyricIdx;
    host.innerHTML = lines
      .map((ln, idx) => {
        const mains = Array.isArray(ln.mainLines) && ln.mainLines.length ? ln.mainLines : String(ln.text || "").split("\n");
        const mainHtml = mains.map((m) => `<div>${escapeHtml(m)}</div>`).join("");
        return `
      <div class="dock-lrc-line ${idx === activeIdx ? "active" : ""}" data-dock-lrc-time="${ln.time}">
        ${mainHtml}
        ${ln.trans && this._showBilingual ? `<div class="dock-lrc-trans">${escapeHtml(ln.trans)}</div>` : ""}
      </div>`;
      })
      .join("");
    host.querySelectorAll("[data-dock-lrc-time]").forEach((el) => {
      el.addEventListener("click", () => {
        const t = Number(el.getAttribute("data-dock-lrc-time"));
        if (t >= 0) this.player.seekTo(Math.max(0, t - Number(this.player.currentTrack?.lyrics_offset || 0)));
      });
    });
  }

  _cacheLyricMetrics() {
    const list = document.getElementById("lyricsList");
    const viewport = document.getElementById("lyricsViewport");
    if (!list || !viewport) return;
    this._lyricVpH = viewport.clientHeight;
    this._lyricMaxY = Math.max(0, list.scrollHeight - this._lyricVpH);
    this._lyricNodes = Array.from(list.querySelectorAll(".lyric-line"));
    this._lyricCenters = this._lyricNodes.map((el) => el.offsetTop + el.offsetHeight / 2);
  }

  _ensureLyricSpring() {
    if (this._lyricRaf) return;
    this._lyricLastTs = performance.now();
    const list = document.getElementById("lyricsList");
    const step = (now) => {
      if (!list) { this._lyricRaf = 0; return; }
      const dt = Math.min(0.05, Math.max(0.001, (now - this._lyricLastTs) / 1000));
      this._lyricLastTs = now;
      const diff = this._lyricTargetY - this._lyricY;
      if (Math.abs(diff) > 0.4) {
        const speed = this._userScrollingLyrics ? 15.0 : 9.5;
        this._lyricY += diff * (1 - Math.exp(-speed * dt));
        list.style.transform = `translate3d(0, ${-this._lyricY.toFixed(1)}px, 0)`;
        this._lyricRaf = requestAnimationFrame(step);
      } else {
        this._lyricY = this._lyricTargetY;
        list.style.transform = `translate3d(0, ${-this._lyricY.toFixed(1)}px, 0)`;
        this._lyricRaf = 0;
      }
    };
    this._lyricRaf = requestAnimationFrame(step);
  }

  _scrollLyricIndexToCenter(idx, behavior = "smooth") {
    const list = document.getElementById("lyricsList");
    if (!list) return;
    if (!this._lyricCenters.length || this._lyricVpH <= 0) this._cacheLyricMetrics();
    if (idx < 0 || idx >= this._lyricCenters.length || this._lyricVpH <= 0) return;
    this._lyricTargetY = Math.max(0, Math.min(this._lyricMaxY, this._lyricCenters[idx] - this._lyricVpH / 2));
    if (behavior === "instant") {
      this._lyricY = this._lyricTargetY;
      list.style.transform = `translate3d(0, ${-this._lyricY.toFixed(1)}px, 0)`;
    } else {
      this._ensureLyricSpring();
    }
  }

  _onLyricActive(idx) {
    if (!this._lyricNodes.length) this._cacheLyricMetrics();
    for (let i = 0; i < this._lyricNodes.length; i++) {
      const el = this._lyricNodes[i];
      const d = Math.abs(i - idx);
      el.classList.toggle("active", i === idx);
      el.classList.toggle("near-1", d === 1);
      el.classList.toggle("near-2", d === 2);
      el.classList.toggle("far", d >= 3);
    }
    if (idx >= 0 && !this._userScrollingLyrics) this._scrollLyricIndexToCenter(idx, "smooth");
    if (this.dockOpen && this.dockTab === "lyrics") {
      const host = document.getElementById("dockLyricsList");
      host?.querySelectorAll(".dock-lrc-line").forEach((el, i) => {
        const on = i === idx;
        el.classList.toggle("active", on);
        if (on) el.scrollIntoView({ behavior: "smooth", block: "center" });
      });
    }
  }

  _renderAllQueues() {
    const curId = this.player.currentTrack?.id;
    const html = this.player.queue.length
      ? this.player.queue
          .map(
            (t, idx) => `
          <div class="dock-q-item ${curId === t.id ? "playing" : ""}" data-q-idx="${idx}">
            <div class="track-idx" style="width:22px">${curId === t.id ? "♫" : idx + 1}</div>
            <div class="track-text">
              <div class="track-title"><span class="track-title-name">${escapeHtml(t.title)}</span></div>
              <div class="track-sub">${escapeHtml(t.artist)}</div>
            </div>
            <span class="track-dur">${formatTime(t.duration)}</span>
          </div>`
          )
          .join("")
      : `<div class="dock-empty">队列为空，点击任意歌曲开始播放</div>`;

    for (const [listId, cntId] of [["dockQueueList", "dockQueueCount"], ["queueList", "queueCount"]]) {
      const el = document.getElementById(listId);
      const cnt = document.getElementById(cntId);
      if (cnt) cnt.textContent = String(this.player.queue.length);
      if (el) {
        el.innerHTML = html;
        if (isEn()) translateSubtree(el);
        el.querySelectorAll("[data-q-idx]").forEach((row) => {
          row.addEventListener("click", () => this.player.playIndex(Number(row.getAttribute("data-q-idx"))));
        });
      }
    }
  }

  _openImmersive() {
    if (!this.player.currentTrack) return showToast("先选一首歌播放吧", "info");
    const ov = document.getElementById("immersiveOverlay");
    ov.classList.remove("closing", "hidden");
    document.body.classList.add("imm-open");
    this._startVizLoop();
    requestAnimationFrame(() => {
      this._cacheLyricMetrics();
      this._scrollLyricIndexToCenter(Math.max(0, this.player.activeLyricIdx), "instant");
    });
  }

  _closeImmersive() {
    const ov = document.getElementById("immersiveOverlay");
    if (!ov || ov.classList.contains("hidden")) return;
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
    ov.classList.add("closing");
    setTimeout(() => { ov.classList.add("hidden"); ov.classList.remove("closing"); document.body.classList.remove("imm-open"); }, 260);
  }

  /* ==================== Modals ==================== */
  openModal(html) {
    const card = document.getElementById("modalCard");
    card.innerHTML = html;
    if (isEn()) translateSubtree(card);
    document.getElementById("modalRoot").classList.remove("hidden");
  }

  closeModal() {
    document.getElementById("modalRoot").classList.add("hidden");
  }

  openAudioChainModal(track) {
    const chain = this.player.getAudioChainSnapshot();
    this.openModal(`
      <div class="modal-header">
        <h3>当前音质与播放详情</h3>
        <button class="icon-btn" id="btnCloseModal">✕</button>
      </div>
      <div class="chain-steps" style="grid-template-columns:repeat(2,1fr);margin-bottom:14px">
        <div class="chain-step"><div class="chain-step-k">音频格式</div><div class="chain-step-v">${escapeHtml(chain.sourceSpec)}</div></div>
        <div class="chain-step"><div class="chain-step-k">均衡器状态</div><div class="chain-step-v">${escapeHtml(chain.dspEngine)}</div></div>
        <div class="chain-step"><div class="chain-step-k">输出采样率</div><div class="chain-step-v">${escapeHtml(chain.mixerSampleRate)}</div></div>
        <div class="chain-step"><div class="chain-step-k">当前播放设备</div><div class="chain-step-v">${escapeHtml(chain.outputDevice)}</div></div>
      </div>
      ${track ? `<div style="font-size:12px;color:var(--text-dim);background:rgba(0,0,0,0.3);padding:10px 12px;border-radius:10px;word-break:break-all;margin-bottom:14px"><b>文件位置：</b>${escapeHtml(track.full_path || track.file_name)} (${formatSize(track.file_size)})</div>` : ""}
      <div style="display:flex;justify-content:flex-end;gap:8px">
        <button class="btn-secondary" id="btnChainEq">打开均衡器</button>
        <button class="btn-primary" id="btnChainSettings">切换播放设备</button>
      </div>
    `);
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnChainEq")?.addEventListener("click", () => { this.closeModal(); this.navigate("eq"); });
    document.getElementById("btnChainSettings")?.addEventListener("click", () => { this.closeModal(); this.navigate("settings"); });
  }

  openBatchAddToPlaylistModal(trackIds) {
    this.openModal(`
      <div class="modal-header">
        <h3>加入歌单（已选 ${trackIds.length} 首）</h3>
        <button class="icon-btn" id="btnCloseModal">✕</button>
      </div>
      <div style="display:flex;flex-direction:column;gap:8px;margin-bottom:14px">
        ${this.playlists
          .map(
            (pl) => `
          <button class="inbox-item" data-pick-pl="${pl.id}" style="justify-content:space-between;background:rgba(255,255,255,0.03);cursor:pointer">
            <span>${escapeHtml(pl.icon || "🎵")} <b>${escapeHtml(pl.name)}</b></span>
            <span style="font-size:12px;color:var(--text-dim)">${pl.track_count ?? 0} 首</span>
          </button>`
          )
          .join("")}
      </div>
      <div style="display:flex;justify-content:space-between">
        <button class="btn-secondary" id="btnBatchNewPl">＋ 新建歌单</button>
        <button class="btn-secondary" id="btnCancelModal">关闭</button>
      </div>
    `);
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnCancelModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnBatchNewPl")?.addEventListener("click", () => this.openNewPlaylistModal());
    document.querySelectorAll("[data-pick-pl]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const pid = Number(btn.getAttribute("data-pick-pl"));
        await apiRequest(`/api/playlists/${pid}/tracks/batch`, { method: "POST", body: { track_ids: trackIds } });
        await this.refreshAll();
        this.closeModal();
        showToast(`已成功加入歌单（${trackIds.length} 首）`, "ok", 2200);
      });
    });
  }

  openUploadPlaylistToCloudModal() {
    this.openModal(`
      <div class="modal-header">
        <h3>上传歌单至 Google Drive (CloudTune_Music)</h3>
        <button class="icon-btn" id="btnCloseModal">✕</button>
      </div>
      <div style="display:flex;flex-direction:column;gap:8px;margin-bottom:12px">
        <button class="inbox-item" data-up-pl="0" style="justify-content:space-between;background:rgba(255,255,255,0.04);cursor:pointer">
          <span>🎵 <b>全部本地曲库</b></span><span style="font-size:12px;color:var(--text-dim)">${this.tracks.length} 首</span>
        </button>
        <button class="inbox-item" data-up-pl="-1" style="justify-content:space-between;background:rgba(255,255,255,0.04);cursor:pointer">
          <span>❤️ <b>我喜欢的音乐</b></span><span style="font-size:12px;color:var(--text-dim)">${this.tracks.filter((t) => t.liked).length} 首</span>
        </button>
        ${this.playlists
          .map(
            (pl) => `
          <button class="inbox-item" data-up-pl="${pl.id}" style="justify-content:space-between;background:rgba(255,255,255,0.03);cursor:pointer">
            <span>${escapeHtml(pl.icon || "🎵")} <b>${escapeHtml(pl.name)}</b></span>
            <span style="font-size:12px;color:var(--text-dim)">${pl.track_count ?? 0} 首</span>
          </button>`
          )
          .join("")}
      </div>
    `);
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
    document.querySelectorAll("[data-up-pl]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const pid = Number(btn.getAttribute("data-up-pl"));
        try {
          const res = await apiRequest(`/api/gdrive/upload/playlist/${pid}`, { method: "POST" });
          await this.refreshGdriveStatus();
          this.closeModal();
          this.renderCurrentView();
          showToast(`已将 ${res.enqueued} 首歌曲加入云盘上传队列`, "ok", 3000);
        } catch (e) {
          showToast(e.message, "warn");
        }
      });
    });
  }

  openCreateCustomCategoryModal() {
    this.openModal(`
      <div class="modal-header">
        <h3>新建自定义分类</h3>
        <button class="icon-btn" id="btnCloseModal">✕</button>
      </div>
      <div class="field" style="margin-bottom:10px"><label>分类名称</label><input type="text" id="ccName" placeholder="例如：Hi-Res 发烧母带、粤语经典" /></div>
      <div class="field" style="margin-bottom:10px"><label>关键词过滤（匹配歌名/歌手/专辑/流派/文件夹/格式，可留空）</label><input type="text" id="ccKeyword" placeholder="例如：粤语 或 周杰伦 或 FLAC" /></div>
      <div style="display:flex;gap:14px;flex-wrap:wrap;margin:12px 0">
        <label style="display:flex;align-items:center;gap:6px;font-size:13px;cursor:pointer"><input type="checkbox" id="ccLossless" /> 仅无损 (FLAC/WAV)</label>
        <label style="display:flex;align-items:center;gap:6px;font-size:13px;cursor:pointer"><input type="checkbox" id="ccHires" /> 仅 Hi-Res (24bit/高采样)</label>
        <label style="display:flex;align-items:center;gap:6px;font-size:13px;cursor:pointer"><input type="checkbox" id="ccLiked" /> 仅我喜欢</label>
      </div>
      <div style="display:flex;justify-content:flex-end;gap:8px;margin-top:14px">
        <button class="btn-secondary" id="btnCancelModal">取消</button>
        <button class="btn-primary" id="btnSaveCustomCat">保存分类</button>
      </div>
    `);
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnCancelModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnSaveCustomCat")?.addEventListener("click", async () => {
      const name = document.getElementById("ccName").value.trim();
      if (!name) return showToast("请输入分类名称", "warn");
      const kw = document.getElementById("ccKeyword").value.trim();
      const only_lossless = document.getElementById("ccLossless").checked;
      const only_hires = document.getElementById("ccHires").checked;
      const only_liked = document.getElementById("ccLiked").checked;
      const parts = [];
      if (kw) parts.push(`关键词「${kw}」`);
      if (only_hires) parts.push("Hi-Res");
      else if (only_lossless) parts.push("无损");
      if (only_liked) parts.push("我喜欢");
      const item = { id: `c_${Date.now()}`, name, desc: parts.join(" · ") || "全部曲目", keyword: kw, only_lossless, only_hires, only_liked };
      this.customCatConfig.custom_items = [...(this.customCatConfig.custom_items || []), item];
      await apiRequest("/api/system/custom-categories", { method: "POST", body: this.customCatConfig });
      await this.refreshAll();
      this.closeModal();
      this.renderCurrentView();
      showToast(`已创建自定义分类「${name}」`, "ok");
    });
  }

  openManageCategoriesModal() {
    const hidden = new Set(this.customCatConfig.hidden_builtins || []);
    const customs = this.customCatConfig.custom_items || [];
    this.openModal(`
      <div class="modal-header">
        <h3>自定义分类显示项</h3>
        <button class="icon-btn" id="btnCloseModal">✕</button>
      </div>
      <div style="margin-bottom:14px">
        <div style="font-size:12px;color:var(--text-dim);margin-bottom:8px">勾选要在「分类」页面显示的内置维度：</div>
        ${BUILTIN_CATEGORIES.map(
          (c) => `
          <label style="display:flex;align-items:center;justify-content:space-between;padding:8px 10px;border-radius:9px;background:rgba(255,255,255,0.03);margin-bottom:5px;cursor:pointer">
            <span><b>${escapeHtml(c.title)}</b> <span style="font-size:11.5px;color:var(--text-dim)">${escapeHtml(c.sub)}</span></span>
            <input type="checkbox" data-cat-vis="${c.id}" ${hidden.has(c.id) ? "" : "checked"} style="width:16px;height:16px;accent-color:var(--accent)" />
          </label>`
        ).join("")}
      </div>
      ${
        customs.length
          ? `<div style="margin-bottom:14px">
              <div style="font-size:12px;color:var(--text-dim);margin-bottom:8px">已创建的自定义分类：</div>
              ${customs
                .map(
                  (c) => `
                <div style="display:flex;align-items:center;justify-content:space-between;padding:8px 10px;border-radius:9px;background:rgba(255,255,255,0.03);margin-bottom:5px">
                  <span><b>${escapeHtml(c.name)}</b> <span style="font-size:11.5px;color:var(--text-dim)">${escapeHtml(c.desc || "")}</span></span>
                  <button class="btn-secondary danger" data-del-custom="${escapeHtml(c.id)}" style="padding:4px 9px;font-size:11.5px">删除</button>
                </div>`
                )
                .join("")}
            </div>`
          : ""
      }
      <div style="display:flex;justify-content:flex-end;gap:8px">
        <button class="btn-secondary" id="btnCancelModal">取消</button>
        <button class="btn-primary" id="btnSaveCatVis">保存设置</button>
      </div>
    `);
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnCancelModal")?.addEventListener("click", () => this.closeModal());
    document.querySelectorAll("[data-del-custom]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const cid = btn.getAttribute("data-del-custom");
        this.customCatConfig.custom_items = (this.customCatConfig.custom_items || []).filter((x) => x.id !== cid);
        await apiRequest("/api/system/custom-categories", { method: "POST", body: this.customCatConfig });
        await this.refreshAll();
        this.openManageCategoriesModal();
      });
    });
    document.getElementById("btnSaveCatVis")?.addEventListener("click", async () => {
      const nextHidden = [];
      document.querySelectorAll("[data-cat-vis]").forEach((chk) => {
        if (!chk.checked) nextHidden.push(chk.getAttribute("data-cat-vis"));
      });
      this.customCatConfig.hidden_builtins = nextHidden;
      await apiRequest("/api/system/custom-categories", { method: "POST", body: this.customCatConfig });
      await this.refreshAll();
      this.closeModal();
      this.renderCurrentView();
      showToast("分类显示项已保存", "ok");
    });
  }

  openAlbumCoverModal(albumName) {
    this.openModal(`
      <div class="modal-header">
        <h3>更换整张专辑封面 · ${escapeHtml(albumName)}</h3>
        <button class="icon-btn" id="btnCloseModal">✕</button>
      </div>
      <div style="font-size:12.5px;color:var(--text-dim);margin-bottom:12px">选定新封面后，将自动同步更新该专辑下全部曲目并写入音频内嵌封面。</div>
      <div style="display:flex;gap:8px;margin-bottom:12px">
        <input type="text" id="albCovQuery" value="${escapeHtml(albumName)}" style="flex:1;background:rgba(0,0,0,0.3);border:1px solid var(--border-strong);border-radius:10px;padding:8px 12px" />
        <button class="btn-primary" id="btnSearchAlbCov">联网搜封面</button>
        <button class="btn-secondary" id="btnPickAlbCovFile">本地选图</button>
        <input type="file" id="albCovFileInput" accept="image/*" class="hidden" />
      </div>
      <div id="albCovResults" class="cover-cand-grid"></div>
    `);
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
    const search = async () => {
      const box = document.getElementById("albCovResults");
      box.innerHTML = `<div style="color:var(--text-dim);font-size:12px">搜索高清专辑封面中...</div>`;
      const res = await apiRequest(`/api/covers/search?q=${encodeURIComponent(document.getElementById("albCovQuery").value.trim())}`);
      const cands = res.candidates || [];
      if (!cands.length) { box.innerHTML = `<div style="color:var(--text-muted);font-size:12px">未找到候选封面，可换关键词或本地选图。</div>`; return; }
      box.innerHTML = cands.map((c, i) => `<div class="cover-cand" data-apply-alb="${i}"><img src="${c.thumb_url}" alt="" /><div class="cover-cand-meta">${escapeHtml(c.album || c.title)}</div></div>`).join("");
      box.querySelectorAll("[data-apply-alb]").forEach((el) => {
        el.addEventListener("click", async () => {
          const url = cands[Number(el.getAttribute("data-apply-alb"))].cover_url;
          const out = await apiRequest("/api/albums/cover-url", { method: "POST", body: { album: albumName, url } });
          await this.refreshAll();
          this.closeModal();
          this.renderCurrentView();
          showToast(`已更新整张专辑封面（共 ${out.updated} 首曲目）`, "ok");
        });
      });
    };
    document.getElementById("btnSearchAlbCov")?.addEventListener("click", search);
    document.getElementById("btnPickAlbCovFile")?.addEventListener("click", () => document.getElementById("albCovFileInput")?.click());
    document.getElementById("albCovFileInput")?.addEventListener("change", async (e) => {
      const f = e.target.files?.[0];
      if (!f) return;
      const fd = new FormData();
      fd.append("file", f);
      const out = await apiRequest(`/api/albums/cover-upload?album=${encodeURIComponent(albumName)}`, { method: "POST", body: fd });
      await this.refreshAll();
      this.closeModal();
      this.renderCurrentView();
      showToast(`已更新整张专辑封面（共 ${out.updated} 首曲目）`, "ok");
    });
    search();
  }

  async openImportFolderWorkflow() {
    try {
      const pick = await apiRequest("/api/system/browse-folder", { method: "POST" });
      if (!pick.path) return;
      const srcPath = pick.path;
      const folderBase = srcPath.replace(/[\\/]+$/, "").split(/[\\/]/).pop() || "新导入音乐";
      const hasGdrive = Boolean(this.serverInfo?.gdrive_dir);
      const libDir = this.serverInfo?.library_dir || "Library";

      this.openModal(`
        <div class="modal-header"><h3>📁 添加音乐文件夹 · 选择入库模式</h3><button class="icon-btn" id="btnCloseModal">✕</button></div>
        <div style="font-size:13px;color:var(--text-dim);line-height:1.65;margin-bottom:14px">已选目录：<code style="color:#fff">${escapeHtml(srcPath)}</code></div>
        <div class="field" style="margin-bottom:12px">
          <label>入库方式</label>
          <select id="impModeSelect">
            <option value="reference" selected>🌟 引用原文件夹模式（默认推荐 · 零副本原地索引）</option>
            <option value="copy_library">📦 复制备份到软件曲库 (${escapeHtml(libDir)})</option>
            ${hasGdrive ? `<option value="copy_gdrive">☁️ 复制备份到 Google Drive (${escapeHtml(this.serverInfo.gdrive_dir)})</option>` : ""}
          </select>
        </div>
        <div id="impCopyOptions" class="hidden">
          <div class="field" style="margin-bottom:12px"><label>歌单 / 子目录名称</label><input type="text" id="impPlName" value="${escapeHtml(folderBase)}" /></div>
          <label style="display:flex;align-items:center;gap:8px;font-size:13px;color:#fde047;margin-bottom:10px;cursor:pointer"><input type="checkbox" id="impReplaceLower" checked /><span>发现同名更高音质时自动升级</span></label>
        </div>
        <div style="display:flex;justify-content:flex-end;gap:8px;margin-top:12px">
          <button class="btn-secondary" id="btnCancelModal">取消</button>
          <button class="btn-primary" id="btnConfirmImportFolder">确认添加</button>
        </div>
      `);
      const modeSel = document.getElementById("impModeSelect");
      modeSel?.addEventListener("change", () => document.getElementById("impCopyOptions")?.classList.toggle("hidden", modeSel.value === "reference"));
      document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
      document.getElementById("btnCancelModal")?.addEventListener("click", () => this.closeModal());
      document.getElementById("btnConfirmImportFolder")?.addEventListener("click", async (ev) => {
        const btn = ev.currentTarget;
        btn.disabled = true;
        const val = modeSel.value;
        btn.textContent = "正在扫描并匹配标签封面...";
        try {
          const out = await apiRequest("/api/library/import-folder", {
            method: "POST",
            body: {
              path: srcPath,
              mode: val === "reference" ? "reference" : "copy",
              dest_mode: val === "copy_gdrive" ? "gdrive" : "library",
              playlist_name: document.getElementById("impPlName")?.value.trim() || folderBase,
              replace_lower: document.getElementById("impReplaceLower")?.checked ?? true,
              replace_strategy: "keep_hide",
            },
          });
          await this.refreshAll();
          this.closeModal();
          this.navigate("library");
          showToast(`导入完成：新增 ${out.added ?? 0} 首，共 ${out.total ?? this.tracks.length} 首`, "ok", 4200);
        } catch (e) {
          showToast(e.message, "warn");
          btn.disabled = false;
          btn.textContent = "确认添加";
        }
      });
    } catch (e) {
      showToast(e.message, "warn");
    }
  }

  openNewPlaylistModal() {
    this.openModal(`
      <div class="modal-header"><h3>新建歌单</h3><button class="icon-btn" id="btnCloseModal">✕</button></div>
      <div class="field" style="margin-bottom:12px"><label>歌单名称</label><input type="text" id="newPlName" placeholder="例如：华语无损、睡前轻音乐" /></div>
      <div class="field" style="margin-bottom:12px"><label>简介（可选）</label><input type="text" id="newPlDesc" placeholder="给这个歌单写一句说明" /></div>
      <div style="display:flex;justify-content:flex-end;gap:8px;margin-top:14px">
        <button class="btn-secondary" id="btnCancelModal">取消</button>
        <button class="btn-primary" id="btnSaveNewPl">创建歌单</button>
      </div>
    `);
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnCancelModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnSaveNewPl")?.addEventListener("click", async () => {
      const name = document.getElementById("newPlName").value.trim();
      if (!name) return showToast("请输入歌单名称", "warn");
      const pl = await apiRequest("/api/playlists", {
        method: "POST",
        body: { name, icon: "", description: document.getElementById("newPlDesc").value.trim() },
      });
      await this.refreshAll();
      this.closeModal();
      this.navigate(`playlist:${pl.id}`);
      showToast(`已创建歌单「${pl.name}」`, "ok");
    });
  }

  openDeleteTrackModal(track) {
    this.openModal(`
      <div class="modal-header"><h3>删除歌曲 · ${escapeHtml(track.title)}</h3><button class="icon-btn" id="btnCloseModal">✕</button></div>
      <div style="font-size:13px;color:var(--text-dim);line-height:1.7;margin-bottom:16px">文件：<code>${escapeHtml(track.file_name)}</code></div>
      <div style="display:flex;flex-wrap:wrap;justify-content:flex-end;gap:8px">
        <button class="btn-secondary" id="btnCancelModal">取消</button>
        <button class="btn-secondary" id="btnDelIndexOnly">仅从曲库移出</button>
        <button class="btn-secondary danger" id="btnDelWithFile">连同本地文件删除</button>
      </div>
    `);
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnCancelModal")?.addEventListener("click", () => this.closeModal());
    const runDel = async (delFile) => {
      await apiRequest(`/api/tracks/${track.id}?delete_file=${delFile}`, { method: "DELETE" });
      this.closeModal();
      await this.refreshAll();
      this.renderCurrentView();
      showToast(delFile ? "已彻底删除该歌曲及本地文件" : "已从列表移出", "ok");
    };
    document.getElementById("btnDelIndexOnly")?.addEventListener("click", () => runDel(false));
    document.getElementById("btnDelWithFile")?.addEventListener("click", () => runDel(true));
  }

  openEditTrackModal(track) {
    const plChips = this.playlists
      .map((pl) => `<button type="button" class="pl-chip-toggle ${(track.playlist_ids || []).includes(pl.id) ? "on" : ""}" data-edit-pl="${pl.id}">${escapeHtml(pl.icon)} ${escapeHtml(pl.name)}</button>`)
      .join("");
    this.openModal(`
      <div class="modal-header"><h3>编辑歌曲标签与歌单归属</h3><button class="icon-btn" id="btnCloseModal">✕</button></div>
      <div class="form-grid">
        <div class="field"><label>歌名</label><input type="text" id="edTitle" value="${escapeHtml(track.title)}" /></div>
        <div class="field"><label>歌手</label><input type="text" id="edArtist" value="${escapeHtml(track.artist)}" /></div>
      </div>
      <div class="form-grid">
        <div class="field"><label>专辑</label><input type="text" id="edAlbum" value="${escapeHtml(track.album || "")}" /></div>
        <div class="field"><label>专辑歌手</label><input type="text" id="edAlbArtist" value="${escapeHtml(track.album_artist || "")}" /></div>
      </div>
      <div class="form-grid">
        <div class="field"><label>发行年份</label><input type="text" id="edYear" value="${escapeHtml(track.year || "")}" placeholder="如 2004" /></div>
        <div class="field"><label>流派</label><input type="text" id="edGenre" value="${escapeHtml(track.genre || "")}" placeholder="如 华语流行" /></div>
      </div>
      <div class="form-grid">
        <div class="field"><label>碟片号 (Disc)</label><input type="number" id="edDisc" min="1" value="${track.disc_number || 1}" /></div>
        <div class="field"><label>专辑版本标签（可选）</label><input type="text" id="edVersion" value="${escapeHtml(track.album_version || "")}" placeholder="如 Remastered / Deluxe" /></div>
      </div>
      <div style="display:flex;gap:8px;margin-bottom:12px;flex-wrap:wrap">
        <button type="button" class="btn-secondary" id="btnSwapTitleArtist">⇄ 互换歌名与歌手</button>
        <button type="button" class="btn-secondary green" id="btnSmartReidentify">✨ 一键智能重识歌词/封面</button>
      </div>
      <div class="field" style="margin-bottom:14px"><label>所属歌单</label><div class="pl-check-group">${plChips}</div></div>
      <div style="display:flex;justify-content:flex-end;gap:8px">
        <button class="btn-secondary" id="btnCancelModal">取消</button>
        <button class="btn-primary" id="btnSaveTrackEdit">保存修改</button>
      </div>
    `);
    const chosen = new Set(track.playlist_ids || []);
    document.querySelectorAll("[data-edit-pl]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const pid = Number(btn.getAttribute("data-edit-pl"));
        if (chosen.has(pid)) { chosen.delete(pid); btn.classList.remove("on"); }
        else { chosen.add(pid); btn.classList.add("on"); }
      });
    });
    document.getElementById("btnSwapTitleArtist")?.addEventListener("click", () => {
      const tEl = document.getElementById("edTitle"), aEl = document.getElementById("edArtist");
      [tEl.value, aEl.value] = [aEl.value, tEl.value];
    });
    document.getElementById("btnSmartReidentify")?.addEventListener("click", async (ev) => {
      const btn = ev.currentTarget;
      btn.disabled = true; btn.textContent = "联网识别中...";
      try {
        const updated = await apiRequest(`/api/tracks/${track.id}/smart-fix`, { method: "POST" });
        await this.refreshAll();
        this.player.refreshCurrentTrackMetadata(updated);
        this.closeModal();
        this.renderCurrentView();
        showToast(`已修正为《${updated.title}》- ${updated.artist}`, "ok", 3500);
      } catch (e) {
        showToast(e.message, "warn");
        btn.disabled = false; btn.textContent = "✨ 一键智能重识歌词/封面";
      }
    });
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnCancelModal")?.addEventListener("click", () => this.closeModal());
    document.getElementById("btnSaveTrackEdit")?.addEventListener("click", async () => {
      const updated = await apiRequest(`/api/tracks/${track.id}`, {
        method: "PATCH",
        body: {
          title: document.getElementById("edTitle").value.trim(),
          artist: document.getElementById("edArtist").value.trim(),
          album: document.getElementById("edAlbum").value.trim(),
          album_artist: document.getElementById("edAlbArtist").value.trim(),
          year: document.getElementById("edYear").value.trim(),
          genre: document.getElementById("edGenre").value.trim(),
          disc_number: Number(document.getElementById("edDisc").value) || 1,
          album_version: document.getElementById("edVersion").value.trim(),
          playlist_ids: [...chosen],
        },
      });
      await this.refreshAll();
      this.player.refreshCurrentTrackMetadata(updated);
      this.closeModal();
      this.renderCurrentView();
      showToast("已保存标签并写入音频文件", "ok");
    });
  }

  openLyricsCoverModal(track, initialTab = "lrc") {
    this.openModal(`
      <div class="modal-header">
        <h3>歌词管理 & 封面更换 · ${escapeHtml(track.title)}</h3>
        <button class="icon-btn" id="btnCloseModal">✕</button>
      </div>
      <div style="display:flex;gap:8px;margin-bottom:14px">
        <button class="${initialTab === "lrc" ? "btn-primary" : "btn-secondary"}" id="tabLrc">联网搜词 / 编辑 / 导入 .lrc</button>
        <button class="${initialTab === "cov" ? "btn-primary" : "btn-secondary"}" id="tabCov">更换单曲封面</button>
      </div>
      <div id="paneLrc" class="${initialTab === "lrc" ? "" : "hidden"}">
        <div class="form-grid" style="margin-bottom:10px">
          <div class="field"><label>歌名</label><input type="text" id="lrcQTitle" value="${escapeHtml(track.title)}" /></div>
          <div class="field"><label>歌手</label><input type="text" id="lrcQArtist" value="${escapeHtml(track.artist === "未知歌手" ? "" : track.artist)}" /></div>
        </div>
        <div style="display:flex;gap:8px;margin-bottom:12px;flex-wrap:wrap">
          <button class="btn-primary" id="btnDoSearchLrc">网易云 + LRCLIB 搜词</button>
          <button class="btn-secondary" id="btnImportLrcFile">导入本地 .lrc 文件</button>
          <input type="file" id="lrcFileInput" accept=".lrc,.txt" class="hidden" />
        </div>
        <div id="lrcResults" style="margin-bottom:14px"></div>
        <div class="field"><label>手动粘贴 / 编辑 LRC 歌词</label><textarea id="manualLrcText" rows="7">${escapeHtml(track.lyrics_lrc || "")}</textarea></div>
        <div style="display:flex;justify-content:flex-end;margin-top:10px"><button class="btn-primary" id="btnSaveManualLrc">保存歌词</button></div>
      </div>
      <div id="paneCov" class="${initialTab === "cov" ? "" : "hidden"}">
        <div style="display:flex;gap:8px;margin-bottom:10px">
          <input type="text" id="covQuery" value="${escapeHtml(`${track.title} ${track.artist === "未知歌手" ? "" : track.artist}`.trim())}" style="flex:1;background:rgba(0,0,0,0.3);border:1px solid var(--border-strong);border-radius:10px;padding:8px 12px" />
          <button class="btn-primary" id="btnDoSearchCov">搜封面</button>
          <button class="btn-secondary" id="btnUploadCovTrigger">本地选图</button>
          <input type="file" id="covFileInput" accept="image/*" class="hidden" />
        </div>
        <div id="covResults" class="cover-cand-grid"></div>
      </div>
    `);
    document.getElementById("btnCloseModal")?.addEventListener("click", () => this.closeModal());

    const paneLrc = document.getElementById("paneLrc");
    const paneCov = document.getElementById("paneCov");
    const tabLrc = document.getElementById("tabLrc");
    const tabCov = document.getElementById("tabCov");

    const saveLrc = async (lrcStr) => {
      const updated = await apiRequest(`/api/tracks/${track.id}`, { method: "PATCH", body: { lyrics_lrc: lrcStr, lyrics_offset: 0 } });
      await this.refreshAll();
      this.player.refreshCurrentTrackMetadata(updated);
      this.renderCurrentView();
      showToast("歌词已保存并写入音频与 .lrc", "ok");
      this.closeModal();
    };

    const searchLrc = async () => {
      const box = document.getElementById("lrcResults");
      box.innerHTML = `<div style="color:var(--text-dim);font-size:12px">搜索中...</div>`;
      const res = await apiRequest(`/api/lyrics/search?title=${encodeURIComponent(document.getElementById("lrcQTitle").value.trim())}&artist=${encodeURIComponent(document.getElementById("lrcQArtist").value.trim())}&duration=${track.duration || 0}`);
      const cands = res.candidates || [];
      if (!cands.length) { box.innerHTML = `<div style="color:var(--text-muted);font-size:12px">未搜到候选歌词，可清空歌手名重试或导入本地 .lrc。</div>`; return; }
      box.innerHTML = cands.map((c, i) => `
        <div class="lrc-cand">
          <div style="min-width:0">
            <div style="font-weight:600">${escapeHtml(c.title)} - ${escapeHtml(c.artist)} ${c.has_synced ? `<span class="tag-mini lrc">滚动同步</span>` : ""}</div>
            <div style="font-size:11px;color:var(--text-dim)">时长 ${formatTime(c.duration)} · ${escapeHtml(c.album || "—")}</div>
          </div>
          <button class="btn-primary" data-apply-lrc="${i}">选用</button>
        </div>`).join("");
      box.querySelectorAll("[data-apply-lrc]").forEach((btn) => {
        btn.addEventListener("click", () => saveLrc(cands[Number(btn.getAttribute("data-apply-lrc"))].lrc));
      });
    };

    const searchCovers = async () => {
      const box = document.getElementById("covResults");
      box.innerHTML = `<div style="color:var(--text-dim);font-size:12px">搜索高清封面中...</div>`;
      const res = await apiRequest(`/api/covers/search?q=${encodeURIComponent(document.getElementById("covQuery").value.trim())}`);
      const cands = res.candidates || [];
      if (!cands.length) { box.innerHTML = `<div style="color:var(--text-muted);font-size:12px">未找到封面，可本地选图。</div>`; return; }
      box.innerHTML = cands.map((c, i) => `<div class="cover-cand" data-apply-cov="${i}"><img src="${c.thumb_url}" alt="" /><div class="cover-cand-meta">${escapeHtml(c.album || c.title)}</div></div>`).join("");
      box.querySelectorAll("[data-apply-cov]").forEach((el) => {
        el.addEventListener("click", async () => {
          const updated = await apiRequest(`/api/tracks/${track.id}/cover-url`, { method: "POST", body: { url: cands[Number(el.getAttribute("data-apply-cov"))].cover_url } });
          await this.refreshAll();
          this.player.refreshCurrentTrackMetadata(updated);
          this.renderCurrentView();
          showToast("单曲高清封面已更新", "ok");
          this.closeModal();
        });
      });
    };

    tabLrc.addEventListener("click", () => { paneLrc.classList.remove("hidden"); paneCov.classList.add("hidden"); tabLrc.className = "btn-primary"; tabCov.className = "btn-secondary"; });
    tabCov.addEventListener("click", () => { paneCov.classList.remove("hidden"); paneLrc.classList.add("hidden"); tabCov.className = "btn-primary"; tabLrc.className = "btn-secondary"; searchCovers(); });

    document.getElementById("btnDoSearchLrc").addEventListener("click", searchLrc);
    document.getElementById("btnImportLrcFile").addEventListener("click", () => document.getElementById("lrcFileInput").click());
    document.getElementById("lrcFileInput").addEventListener("change", async (e) => {
      const f = e.target.files?.[0];
      if (!f) return;
      const fd = new FormData();
      fd.append("file", f);
      try {
        const updated = await apiRequest(`/api/tracks/${track.id}/import-lrc`, { method: "POST", body: fd });
        await this.refreshAll();
        this.player.refreshCurrentTrackMetadata(updated);
        this.renderCurrentView();
        showToast("已导入本地 .lrc 歌词并同步写入标签", "ok");
        this.closeModal();
      } catch (err) {
        showToast(err.message, "warn");
      }
    });
    document.getElementById("btnSaveManualLrc").addEventListener("click", () => saveLrc(document.getElementById("manualLrcText").value));
    document.getElementById("btnDoSearchCov").addEventListener("click", searchCovers);
    document.getElementById("btnUploadCovTrigger").addEventListener("click", () => document.getElementById("covFileInput").click());
    document.getElementById("covFileInput").addEventListener("change", async (e) => {
      const f = e.target.files?.[0];
      if (!f) return;
      const fd = new FormData();
      fd.append("file", f);
      const updated = await apiRequest(`/api/tracks/${track.id}/cover-upload`, { method: "POST", body: fd });
      await this.refreshAll();
      this.player.refreshCurrentTrackMetadata(updated);
      this.renderCurrentView();
      showToast("本地封面已应用", "ok");
      this.closeModal();
    });

    if (initialTab === "cov") searchCovers();
    else searchLrc();
  }

  _closeMobileSidebar() {
    document.getElementById("sidebar")?.classList.remove("open");
    document.getElementById("sidebarBackdrop")?.classList.add("hidden");
  }

  /* ==================== Global Events & Shortcuts ==================== */
  _bindGlobalEvents() {
    document.addEventListener("click", (e) => {
      if (!e.target.closest("#contextMenu")) this.closeContextMenu();
    });
    document.querySelectorAll(".sidebar .nav-item[data-view]").forEach((btn) => {
      btn.addEventListener("click", () => this.navigate(btn.getAttribute("data-view")));
    });
    document.getElementById("brandHomeBtn")?.addEventListener("click", () => this.navigate("library"));
    document.getElementById("btnToggleSidebar")?.addEventListener("click", () => {
      document.getElementById("sidebar").classList.toggle("open");
      document.getElementById("sidebarBackdrop").classList.toggle("hidden");
    });
    document.getElementById("sidebarBackdrop")?.addEventListener("click", () => this._closeMobileSidebar());

    const searchInput = document.getElementById("globalSearch");
    const clearBtn = document.getElementById("btnClearSearch");
    searchInput?.addEventListener("input", () => {
      this.searchQuery = searchInput.value;
      clearBtn?.classList.toggle("hidden", !this.searchQuery);
      clearTimeout(this._searchDebounce);
      this._searchDebounce = setTimeout(() => {
        if (["sync", "settings", "eq", "appearance"].includes(this.currentView)) this.navigate("library");
        else this.renderCurrentView();
      }, 110);
    });
    clearBtn?.addEventListener("click", () => {
      searchInput.value = "";
      this.searchQuery = "";
      clearBtn.classList.add("hidden");
      clearTimeout(this._searchDebounce);
      this.renderCurrentView();
    });

    document.getElementById("btnNewPlaylist")?.addEventListener("click", () => this.openNewPlaylistModal());
    document.getElementById("btnQuickScan")?.addEventListener("click", () => this.runScan(true));

    ["btnPlayPause", "btnImmPlayPause"].forEach((id) => document.getElementById(id)?.addEventListener("click", () => this.player.togglePlay()));
    ["btnPrev", "btnImmPrev"].forEach((id) => document.getElementById(id)?.addEventListener("click", () => this.player.prev()));
    ["btnNext", "btnImmNext"].forEach((id) => document.getElementById(id)?.addEventListener("click", () => this.player.next()));
    ["btnPlayMode", "btnImmMode"].forEach((id) =>
      document.getElementById(id)?.addEventListener("click", () => {
        const m = this.player.cyclePlayMode();
        const names = { loop: "顺序循环", shuffle: "随机播放", single: "单曲循环" };
        showToast(`播放模式：${names[m]}`, "info", 1400);
      })
    );

    ["seekBar", "immSeekBar"].forEach((id) => {
      const el = document.getElementById(id);
      if (!el) return;
      el.addEventListener("pointerdown", () => (this.player._seeking = true));
      el.addEventListener("input", () => { this.player._seeking = true; setSliderFill(el, Number(el.value) / 10); });
      el.addEventListener("change", () => { this.player.seekRatio(Number(el.value) / 1000); this.player._seeking = false; });
    });

    document.getElementById("volumeBar")?.addEventListener("input", (e) => {
      this.player.setVolume(e.currentTarget.value);
      this._syncVolumeUi();
    });
    document.getElementById("btnMute")?.addEventListener("click", () => { this.player.toggleMute(); this._syncVolumeUi(); });
    document.getElementById("btnPlayerQuality")?.addEventListener("click", () => this.openAudioChainModal(this.player.currentTrack));

    ["btnMiniLike", "btnImmLike"].forEach((id) => {
      document.getElementById(id)?.addEventListener("click", (e) => {
        e.stopPropagation();
        if (this.player.currentTrack) this.toggleLikeTrack(this.player.currentTrack);
      });
    });

    document.getElementById("btnExpandImmersive")?.addEventListener("click", () => this._openImmersive());
    document.getElementById("btnToggleImmersive")?.addEventListener("click", () => {
      const ov = document.getElementById("immersiveOverlay");
      if (ov.classList.contains("hidden")) this._openImmersive();
      else this._closeImmersive();
    });
    document.getElementById("btnCloseImmersive")?.addEventListener("click", () => this._closeImmersive());
    document.getElementById("btnImmCoverStyle")?.addEventListener("click", () => {
      const order = ["square", "vinyl", "lyrics_focus"];
      const next = order[(order.indexOf(this._coverStyle) + 1) % order.length];
      this._applyCoverStyle(next, true);
    });
    document.getElementById("btnImmEq")?.addEventListener("click", () => { this._closeImmersive(); this.navigate("eq"); });
    document.getElementById("btnImmFullscreen")?.addEventListener("click", () => {
      if (!document.fullscreenElement) document.documentElement.requestFullscreen?.().catch(() => {});
      else document.exitFullscreen?.().catch(() => {});
    });

    document.getElementById("lyricsViewport")?.addEventListener(
      "wheel",
      (e) => {
        e.preventDefault();
        if (this._lyricMaxY <= 0) this._cacheLyricMetrics();
        this._userScrollingLyrics = true;
        this._lyricTargetY = Math.max(0, Math.min(this._lyricMaxY, this._lyricTargetY + e.deltaY * 0.95));
        this._ensureLyricSpring();
        clearTimeout(this._lyricScrollTimer);
        const isPlainOnly = (this.player.lyricsLines || []).length > 0 && Number(this.player.lyricsLines[0].time) < 0;
        if (!isPlainOnly) {
          this._lyricScrollTimer = setTimeout(() => {
            this._userScrollingLyrics = false;
            this._scrollLyricIndexToCenter(Math.max(0, this.player.activeLyricIdx), "smooth");
          }, 2600);
        }
      },
      { passive: false }
    );

    const adjustOffset = async (delta) => {
      const t = this.player.currentTrack;
      if (!t || t.is_cloud) return;
      const next = Math.round(((t.lyrics_offset || 0) + delta) * 10) / 10;
      const updated = await apiRequest(`/api/tracks/${t.id}`, { method: "PATCH", body: { lyrics_offset: next } });
      this.player.refreshCurrentTrackMetadata(updated);
      showToast(`歌词时间偏移：${next >= 0 ? "+" : ""}${next}s`, "info", 1500);
    };
    document.getElementById("btnImmFont")?.addEventListener("click", () => {
      const order = ["serif", "kai", "sans"];
      this._applyLyricFont(order[(order.indexOf(this._lyricFont) + 1) % order.length], true);
      requestAnimationFrame(() => { this._cacheLyricMetrics(); this._scrollLyricIndexToCenter(Math.max(0, this.player.activeLyricIdx), "smooth"); });
    });
    document.getElementById("btnImmBilingual")?.addEventListener("click", async () => {
      const t = this.player.currentTrack;
      if (!t || t.is_cloud) return;
      const hasTrans = (this.player.lyricsLines || []).some((l) => Boolean(l.trans));
      if (hasTrans) {
        this._showBilingual = !this._showBilingual;
        localStorage.setItem("ct_show_bilingual", this._showBilingual ? "1" : "0");
        apiRequest("/api/desktop/state", { method: "POST", body: { show_bilingual: this._showBilingual } }).catch(() => {});
        document.body.classList.toggle("hide-trans", !this._showBilingual);
        const biBtn = document.getElementById("btnImmBilingual");
        if (biBtn) { biBtn.classList.toggle("active", this._showBilingual); biBtn.textContent = this._showBilingual ? "双语" : "原文"; }
        this._renderDockLyrics();
      } else {
        showToast("正在联网生成双语中文翻译...", "info");
        try {
          const res = await apiRequest(`/api/tracks/${t.id}/translate-lyrics`, { method: "POST" });
          if (res.changed && res.track) {
            this._showBilingual = true;
            document.body.classList.remove("hide-trans");
            this.tracks = this.tracks.map((x) => (x.id === res.track.id ? res.track : x));
            this.player.refreshCurrentTrackMetadata(res.track);
            showToast("双语中文翻译已保存！", "ok", 2600);
          } else showToast(res.message || "当前歌词无需翻译", "info", 2000);
        } catch (e) { showToast(e.message, "warn"); }
      }
    });
    document.getElementById("btnImmOffsetMinus")?.addEventListener("click", () => adjustOffset(0.5));
    document.getElementById("btnImmOffsetPlus")?.addEventListener("click", () => adjustOffset(-0.5));
    document.getElementById("btnImmSearchLyrics")?.addEventListener("click", () => { if (this.player.currentTrack && !this.player.currentTrack.is_cloud) this.openLyricsCoverModal(this.player.currentTrack); });
    document.getElementById("btnImmAddPlaylist")?.addEventListener("click", () => { if (this.player.currentTrack && !this.player.currentTrack.is_cloud) this.openEditTrackModal(this.player.currentTrack); });
    document.getElementById("btnImmDownloadTrack")?.addEventListener("click", () => { if (this.player.currentTrack && !this.player.currentTrack.is_cloud) window.open(`/api/tracks/${this.player.currentTrack.id}/download`, "_blank"); });

    // Right 3rd Column Dock & Queue Drawer
    const openDrawerOverlay = () => { this._renderAllQueues(); document.getElementById("queueDrawer").classList.remove("hidden"); };
    const closeDrawerOverlay = () => document.getElementById("queueDrawer").classList.add("hidden");

    document.getElementById("btnQueueDrawer")?.addEventListener("click", () => {
      if (window.innerWidth <= 960) return openDrawerOverlay();
      if (this.dockOpen && this.dockTab === "queue") this._applyDockState(false);
      else { this._switchDockTab("queue"); this._applyDockState(true); }
    });
    document.getElementById("btnDockLyrics")?.addEventListener("click", () => {
      if (this.dockOpen && this.dockTab === "lyrics") this._applyDockState(false);
      else { this._switchDockTab("lyrics"); this._applyDockState(true); }
    });
    document.getElementById("btnCloseDock")?.addEventListener("click", () => this._applyDockState(false));
    document.querySelectorAll(".dock-tab").forEach((btn) => btn.addEventListener("click", () => this._switchDockTab(btn.getAttribute("data-dock-tab"))));
    document.getElementById("btnDockLocate")?.addEventListener("click", () => {
      document.querySelector("#dockQueueList .dock-q-item.playing")?.scrollIntoView({ behavior: "smooth", block: "center" });
    });
    document.getElementById("btnImmQueue")?.addEventListener("click", openDrawerOverlay);
    document.getElementById("btnCloseQueue")?.addEventListener("click", closeDrawerOverlay);
    document.getElementById("queueBackdrop")?.addEventListener("click", closeDrawerOverlay);
    document.getElementById("modalBackdrop")?.addEventListener("click", () => this.closeModal());

    window.addEventListener("resize", () => {
      if (!document.getElementById("immersiveOverlay").classList.contains("hidden")) {
        this._cacheLyricMetrics();
        this._scrollLyricIndexToCenter(Math.max(0, this.player.activeLyricIdx), "instant");
      }
    });

    window.addEventListener("keydown", (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "f") { e.preventDefault(); searchInput?.focus(); searchInput?.select(); return; }
      const tag = (e.target?.tagName || "").toLowerCase();
      if (tag === "input" || tag === "textarea" || tag === "select") { if (e.key === "Escape") e.target.blur(); return; }

      if (e.key === "MediaPlayPause" || e.code === "Space") { e.preventDefault(); this.player.togglePlay(); }
      else if (e.key === "MediaTrackNext" || (e.code === "ArrowRight" && (e.ctrlKey || e.altKey))) { e.preventDefault(); this.player.next(); }
      else if (e.key === "MediaTrackPrevious" || (e.code === "ArrowLeft" && (e.ctrlKey || e.altKey))) { e.preventDefault(); this.player.prev(); }
      else if (e.code === "ArrowRight") { e.preventDefault(); this.player.seekTo((this.player.audio.currentTime || 0) + 5); }
      else if (e.code === "ArrowLeft") { e.preventDefault(); this.player.seekTo(Math.max(0, (this.player.audio.currentTime || 0) - 5)); }
      else if (e.code === "ArrowUp") { e.preventDefault(); const v = this.player.stepVolume(0.05); this._syncVolumeUi(); showToast(`音量 ${Math.round(v * 100)}%`, "info", 900); }
      else if (e.code === "ArrowDown") { e.preventDefault(); const v = this.player.stepVolume(-0.05); this._syncVolumeUi(); showToast(`音量 ${Math.round(v * 100)}%`, "info", 900); }
      else if (e.key === "m" || e.key === "M") { const m = this.player.toggleMute(); this._syncVolumeUi(); showToast(m ? "已静音" : `音量 ${Math.round(this.player.audio.volume * 100)}%`, "info", 1000); }
      else if (e.key === "s" || e.key === "S") {
        const m = this.player.cyclePlayMode();
        showToast(`播放模式：${{ loop: "顺序循环", shuffle: "随机播放", single: "单曲循环" }[m]}`, "info", 1400);
      } else if (e.key === "l" || e.key === "L") {
        const ov = document.getElementById("immersiveOverlay");
        if (ov.classList.contains("hidden")) this._openImmersive(); else this._closeImmersive();
      } else if (e.key === "/") { e.preventDefault(); searchInput?.focus(); }
      else if (e.key === "Escape") { this.closeContextMenu(); this.closeModal(); closeDrawerOverlay(); this._closeImmersive(); }
    });
  }
}

const app = new CloudTuneDesktopApp();
app.init();
