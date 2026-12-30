import { apiRequest, formatTime } from "./api.js";

const LOCAL_STATE_KEY = "ct_desktop_player_state_v3";

export const EQ_FREQS = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
export const EQ_FREQ_LABELS = ["31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"];

export const EQ_PRESETS = {
  flat: { name: "原声平坦", bands: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0], preamp: 0 },
  bass: { name: "深沉低音", bands: [6, 5, 3.5, 1.5, 0, -0.5, 0, 1, 1.5, 1], preamp: -2 },
  vocal: { name: "人声清澈", bands: [-2, -1, 0, 1.5, 3.5, 4, 3, 1.5, 0.5, -1], preamp: -1 },
  pop: { name: "流行现场", bands: [2, 3, 2, 0, -0.5, 1, 2.5, 3, 2, 1.5], preamp: -1 },
  rock: { name: "摇滚能量", bands: [4.5, 3.5, 1.5, -1, -1.5, 1, 3, 4, 4.5, 3], preamp: -2 },
  classical: { name: "古典厅堂", bands: [2.5, 1.5, 0.5, 0, 0, 0, 1, 2.5, 3.5, 4], preamp: -1 },
  soft: { name: "深夜柔和", bands: [2, 1.5, 0.5, 0, -0.5, -1, -1.5, -2, -2.5, -3], preamp: 0 },
  custom: { name: "自定义", bands: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0], preamp: 0 },
};

export function parseLrc(lrcText) {
  if (!lrcText || !lrcText.trim()) return [];
  const rawItems = [];
  const tsRe = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g;
  const wordTsRe = /<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>/g;
  let hasTs = false;
  let seq = 0;

  for (const raw of lrcText.split(/\r?\n/)) {
    const matches = [...raw.matchAll(tsRe)];
    if (!matches.length) continue;
    hasTs = true;
    const text = raw.replace(tsRe, "").replace(wordTsRe, "").trim();
    if (!text || /^[/\-—~·.\s]+$/.test(text)) continue;
    for (const m of matches) {
      const mins = Number(m[1]);
      const secs = Number(m[2]);
      const frac = m[3] || "0";
      const ms =
        frac.length === 1
          ? Number(frac) * 100
          : frac.length === 2
            ? Number(frac) * 10
            : Number(frac.slice(0, 3));
      rawItems.push({ time: mins * 60 + secs + ms / 1000, text, seq: seq++ });
    }
  }

  if (!hasTs) {
    return lrcText
      .split(/\r?\n/)
      .map((s) => s.replace(wordTsRe, "").trim())
      .filter((s) => s && !/^[/\-—~·.\s]+$/.test(s))
      .map((text) => ({ time: -1, text, mainLines: [text], trans: "" }));
  }

  rawItems.sort((a, b) => a.time - b.time || a.seq - b.seq);

  // Group ALL lines sharing the same timestamp (within 0.16s) into one unified entry
  // so Chinese duets / multi-part verses / bilingual translations highlight together cleanly.
  const groups = [];
  for (const item of rawItems) {
    const last = groups[groups.length - 1];
    if (last && Math.abs(item.time - last.time) <= 0.16) {
      last.texts.push(item.text);
    } else {
      groups.push({ time: item.time, texts: [item.text] });
    }
  }

  const hasCjk = (s) => /[\u4e00-\u9fff]/.test(s);
  const hasKanaOrHangul = (s) => /[\u3040-\u30ff\uac00-\ud7af]/.test(s);
  const hasLatinWord = (s) => /[a-zA-Z]{2,}/.test(s);
  const isPureChinese = (s) => hasCjk(s) && !hasKanaOrHangul(s);

  return groups.map((g) => {
    const unique = [];
    const seen = new Set();
    for (const t of g.texts) {
      const key = t.replace(/\s+/g, " ").trim().toLowerCase();
      if (!key || seen.has(key)) continue;
      seen.add(key);
      unique.push(t);
    }
    if (unique.length <= 1) {
      const only = unique[0] || "";
      return { time: g.time, text: only, mainLines: only ? [only] : [], trans: "" };
    }

    // Detect bilingual pair (foreign original + Chinese translation)
    const nonCjkIdx = unique.findIndex((s) => !hasCjk(s) && (hasKanaOrHangul(s) || hasLatinWord(s)));
    const jpKanjiIdx = unique.findIndex((s) => hasKanaOrHangul(s));
    const zhCandidates = unique.filter((s) => isPureChinese(s) && !hasLatinWord(s));
    const anyZhIdx = unique.findIndex((s, i) => isPureChinese(s) && i !== nonCjkIdx && i !== jpKanjiIdx);

    if (jpKanjiIdx !== -1 && anyZhIdx !== -1) {
      const orig = unique[jpKanjiIdx];
      const trans = unique.filter((_, i) => i !== jpKanjiIdx && isPureChinese(unique[i])).join(" / ") || unique[anyZhIdx];
      return { time: g.time, text: orig, mainLines: [orig], trans };
    }
    if (nonCjkIdx !== -1 && (zhCandidates.length > 0 || anyZhIdx !== -1)) {
      const orig = unique[nonCjkIdx];
      const trans = zhCandidates.length > 0 ? zhCandidates.join(" / ") : unique[anyZhIdx];
      return { time: g.time, text: orig, mainLines: [orig], trans };
    }

    // Same-language Chinese multi-line sharing the exact same timestamp (e.g., duet / split verse):
    // Keep ALL lines in mainLines so every Chinese line highlights crisply together!
    return {
      time: g.time,
      text: unique.join("\n"),
      mainLines: unique,
      trans: "",
    };
  });
}

function fisherYatesShuffle(arr) {
  const copy = [...arr];
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy;
}

export class MusicPlayer {
  constructor(callbacks = {}) {
    this.audio = document.getElementById("audioEngine");
    this.callbacks = callbacks;
    this.originalQueue = [];
    this.queue = [];
    this.currentIndex = -1;
    this.currentTrack = null;
    this.playMode = "loop"; // "loop" | "shuffle" | "single"
    this.lyricsLines = [];
    this.activeLyricIdx = -1;
    this._seeking = false;
    this._pendingRestoreTime = 0;
    this._lastPersistTs = 0;
    this._persistServerTimer = null;

    // 10-band Web Audio DSP & Sink routing state
    this.eqEnabled = false;
    this.eqPreset = "flat";
    this.eqBands = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
    this.eqPreamp = 0;
    this.eqBalance = 0;
    this.eqLimiter = true;
    this.audioSinkId = "";
    this.audioSinkLabel = "系统默认输出设备";

    this._audioCtx = null;
    this._sourceNode = null;
    this._preampNode = null;
    this._eqNodes = [];
    this._pannerNode = null;
    this._limiterNode = null;
    this._analyserNode = null;
    this._freqData = null;

    const savedLocal = this._readLocalState();
    const initialVol =
      savedLocal.volume !== undefined
        ? Number(savedLocal.volume)
        : Number(localStorage.getItem("ct_volume") || "0.88");
    this.audio.volume = Math.max(0, Math.min(1, Number.isFinite(initialVol) ? initialVol : 0.88));
    this.audio.muted = Boolean(savedLocal.muted);
    if (["loop", "shuffle", "single"].includes(savedLocal.playMode)) {
      this.playMode = savedLocal.playMode;
    }
    this._hydrateDspFromObj(savedLocal);

    this._bindAudioEvents();
    this._setupMediaSession();
    window.addEventListener("pagehide", () => this.persistState(true));
    window.addEventListener("beforeunload", () => this.persistState(true));
  }

  _hydrateDspFromObj(obj) {
    if (!obj || typeof obj !== "object") return;
    if (obj.eqEnabled !== undefined || obj.eq_enabled !== undefined) {
      this.eqEnabled = Boolean(obj.eqEnabled ?? obj.eq_enabled);
    }
    const preset = obj.eqPreset || obj.eq_preset;
    if (preset && EQ_PRESETS[preset]) this.eqPreset = preset;
    const bands = obj.eqBands || obj.eq_bands;
    if (Array.isArray(bands) && bands.length === 10) {
      this.eqBands = bands.map((v) => Math.max(-12, Math.min(12, Number(v) || 0)));
    }
    const preamp = obj.eqPreamp ?? obj.eq_preamp;
    if (preamp !== undefined && Number.isFinite(Number(preamp))) {
      this.eqPreamp = Math.max(-12, Math.min(12, Number(preamp)));
    }
    const bal = obj.eqBalance ?? obj.eq_balance;
    if (bal !== undefined && Number.isFinite(Number(bal))) {
      this.eqBalance = Math.max(-1, Math.min(1, Number(bal)));
    }
    if (obj.eqLimiter !== undefined || obj.eq_limiter !== undefined) {
      this.eqLimiter = Boolean(obj.eqLimiter ?? obj.eq_limiter);
    }
    const sink = obj.audioSinkId || obj.audio_sink_id;
    if (typeof sink === "string") {
      this.audioSinkId = sink;
    }
  }

  /* ==================== 10-Band Web Audio DSP Graph & Output Sink ==================== */
  ensureAudioGraph() {
    if (this._audioCtx) {
      if (this._audioCtx.state === "suspended") {
        this._audioCtx.resume().catch(() => {});
      }
      this._applyDspParams();
      return this._analyserNode;
    }
    try {
      const AC = window.AudioContext || window.webkitAudioContext;
      if (!AC) return null;
      this._audioCtx = new AC();
      this._sourceNode = this._audioCtx.createMediaElementSource(this.audio);
      this._preampNode = this._audioCtx.createGain();
      this._eqNodes = EQ_FREQS.map((freq, idx) => {
        const filter = this._audioCtx.createBiquadFilter();
        filter.type = idx === 0 ? "lowshelf" : idx === EQ_FREQS.length - 1 ? "highshelf" : "peaking";
        filter.frequency.value = freq;
        filter.Q.value = 1.41;
        filter.gain.value = 0;
        return filter;
      });
      this._pannerNode = this._audioCtx.createStereoPanner ? this._audioCtx.createStereoPanner() : null;
      this._limiterNode = this._audioCtx.createDynamicsCompressor();
      this._limiterNode.threshold.value = -1.0;
      this._limiterNode.knee.value = 6.0;
      this._limiterNode.ratio.value = 12.0;
      this._limiterNode.attack.value = 0.003;
      this._limiterNode.release.value = 0.12;

      this._analyserNode = this._audioCtx.createAnalyser();
      this._analyserNode.fftSize = 128;
      this._analyserNode.smoothingTimeConstant = 0.82;
      this._freqData = new Uint8Array(this._analyserNode.frequencyBinCount);

      let head = this._sourceNode;
      head.connect(this._preampNode);
      head = this._preampNode;
      for (const f of this._eqNodes) {
        head.connect(f);
        head = f;
      }
      if (this._pannerNode) {
        head.connect(this._pannerNode);
        head = this._pannerNode;
      }
      head.connect(this._limiterNode);
      this._limiterNode.connect(this._analyserNode);
      this._analyserNode.connect(this._audioCtx.destination);

      this._applyDspParams();
      if (this.audioSinkId) {
        this.setAudioOutputDevice(this.audioSinkId, { silent: true }).catch(() => {});
      }
      return this._analyserNode;
    } catch (_) {
      return null;
    }
  }

  getAnalyser() {
    return { analyser: this._analyserNode, freqData: this._freqData };
  }

  _applyDspParams() {
    if (!this._audioCtx || !this._preampNode) return;
    const now = this._audioCtx.currentTime;
    const enabled = Boolean(this.eqEnabled);
    const preampGain = enabled ? Math.pow(10, this.eqPreamp / 20) : 1.0;
    this._preampNode.gain.setTargetAtTime(preampGain, now, 0.02);

    for (let i = 0; i < this._eqNodes.length; i++) {
      const targetDb = enabled ? Number(this.eqBands[i] || 0) : 0;
      this._eqNodes[i].gain.setTargetAtTime(targetDb, now, 0.02);
    }
    if (this._pannerNode) {
      const pan = enabled ? Math.max(-1, Math.min(1, Number(this.eqBalance || 0))) : 0;
      this._pannerNode.pan.setTargetAtTime(pan, now, 0.02);
    }
    if (this._limiterNode) {
      // Soft limiter protects against clipping when boosting EQ bands
      this._limiterNode.threshold.setTargetAtTime(enabled && this.eqLimiter ? -1.5 : 0.0, now, 0.02);
      this._limiterNode.ratio.setTargetAtTime(enabled && this.eqLimiter ? 14.0 : 1.0, now, 0.02);
    }
  }

  setEqEnabled(enabled) {
    this.eqEnabled = Boolean(enabled);
    this.ensureAudioGraph();
    this._applyDspParams();
    this.persistState(false);
    this.callbacks.onDspChange?.(this.getDspState());
  }

  setEqPreset(presetKey) {
    const p = EQ_PRESETS[presetKey];
    if (!p) return;
    this.eqPreset = presetKey;
    if (presetKey !== "custom") {
      this.eqBands = [...p.bands];
      this.eqPreamp = p.preamp;
    }
    this.eqEnabled = presetKey !== "flat" ? true : this.eqEnabled;
    this.ensureAudioGraph();
    this._applyDspParams();
    this.persistState(false);
    this.callbacks.onDspChange?.(this.getDspState());
  }

  setEqBand(index, dbVal) {
    if (index < 0 || index >= 10) return;
    this.eqBands[index] = Math.max(-12, Math.min(12, Math.round(Number(dbVal) * 2) / 2));
    this.eqPreset = "custom";
    this.eqEnabled = true;
    this.ensureAudioGraph();
    this._applyDspParams();
    this.persistState(false);
    this.callbacks.onDspChange?.(this.getDspState());
  }

  setEqPreamp(dbVal) {
    this.eqPreamp = Math.max(-12, Math.min(12, Math.round(Number(dbVal) * 2) / 2));
    this.eqEnabled = true;
    this.ensureAudioGraph();
    this._applyDspParams();
    this.persistState(false);
    this.callbacks.onDspChange?.(this.getDspState());
  }

  setEqBalance(val) {
    this.eqBalance = Math.max(-1, Math.min(1, Math.round(Number(val) * 20) / 20));
    this.eqEnabled = true;
    this.ensureAudioGraph();
    this._applyDspParams();
    this.persistState(false);
    this.callbacks.onDspChange?.(this.getDspState());
  }

  setEqLimiter(enabled) {
    this.eqLimiter = Boolean(enabled);
    this.ensureAudioGraph();
    this._applyDspParams();
    this.persistState(false);
    this.callbacks.onDspChange?.(this.getDspState());
  }

  getDspState() {
    return {
      enabled: this.eqEnabled,
      preset: this.eqPreset,
      bands: [...this.eqBands],
      preamp: this.eqPreamp,
      balance: this.eqBalance,
      limiter: this.eqLimiter,
    };
  }

  async listAudioOutputDevices() {
    const fallback = [{ deviceId: "", label: "系统默认播放设备" }];
    if (!navigator.mediaDevices || !navigator.mediaDevices.enumerateDevices) {
      return { supported: false, devices: fallback };
    }
    try {
      const devices = await navigator.mediaDevices.enumerateDevices();
      const outs = devices
        .filter((d) => d.kind === "audiooutput")
        .map((d, idx) => ({
          deviceId: d.deviceId,
          label: d.label || (d.deviceId === "default" ? "系统默认输出设备" : `音频输出设备 #${idx + 1}`),
        }));
      const list = outs.length ? outs : fallback;
      const cur = list.find((d) => d.deviceId === this.audioSinkId);
      if (cur) this.audioSinkLabel = cur.label;
      return {
        supported: typeof this.audio.setSinkId === "function" || typeof this._audioCtx?.setSinkId === "function",
        devices: list,
      };
    } catch (_) {
      return { supported: false, devices: fallback };
    }
  }

  async setAudioOutputDevice(sinkId, { silent = false } = {}) {
    const target = sinkId || "";
    this.audioSinkId = target;
    let switched = false;
    try {
      if (typeof this.audio.setSinkId === "function") {
        await this.audio.setSinkId(target);
        switched = true;
      }
      if (this._audioCtx && typeof this._audioCtx.setSinkId === "function") {
        await this._audioCtx.setSinkId(target);
        switched = true;
      }
    } catch (e) {
      if (!silent) throw e;
    }
    const { devices } = await this.listAudioOutputDevices();
    const matched = devices.find((d) => d.deviceId === target);
    this.audioSinkLabel = matched ? matched.label : "系统默认音频输出";
    this.persistState(false);
    return { switched, sinkId: target, label: this.audioSinkLabel };
  }

  getAudioChainSnapshot() {
    const t = this.currentTrack;
    const ctxRate = this._audioCtx?.sampleRate || 48000;
    return {
      sourceFormat: t ? t.format_label || "AUDIO" : "未播放",
      sourceSpec: t ? t.quality_badge || t.format_label || "—" : "等待选曲",
      sourceSampleRate: t?.sample_rate || 0,
      sourceBits: t?.bits_per_sample || 0,
      sourceBitrate: t?.bitrate_kbps || 0,
      isCloudStream: Boolean(t?.is_cloud),
      dspEngine: this.eqEnabled
        ? `已开启 · ${EQ_PRESETS[this.eqPreset]?.name || "自定义"}${this.eqLimiter ? "（防破音开）" : ""}`
        : "原声输出（未开均衡器）",
      mixerSampleRate: `${(ctxRate / 1000).toFixed(1).replace(/\.0$/, "")} kHz`,
      outputDevice: this.audioSinkLabel || "系统默认播放设备",
    };
  }

  /* ==================== Persistence ==================== */
  _readLocalState() {
    try {
      const raw = localStorage.getItem(LOCAL_STATE_KEY) || localStorage.getItem("ct_desktop_player_state_v2");
      return raw ? JSON.parse(raw) : {};
    } catch (_) {
      return {};
    }
  }

  _writeLocalState(state) {
    try {
      localStorage.setItem(LOCAL_STATE_KEY, JSON.stringify(state));
      localStorage.setItem("ct_volume", String(state.volume));
    } catch (_) {}
  }

  _buildPersistPayload() {
    const localQueueIds = this.originalQueue
      .filter((t) => !t.is_cloud && Number.isFinite(Number(t.id)))
      .slice(0, 1500)
      .map((t) => Number(t.id));
    const curId = this.currentTrack && !this.currentTrack.is_cloud ? Number(this.currentTrack.id) : null;
    return {
      playMode: this.playMode,
      play_mode: this.playMode,
      volume: Number(this.audio.volume.toFixed(3)),
      muted: Boolean(this.audio.muted),
      currentTrackId: curId,
      current_track_id: curId,
      currentTime: Number((this.audio.currentTime || this._pendingRestoreTime || 0).toFixed(1)),
      current_time: Number((this.audio.currentTime || this._pendingRestoreTime || 0).toFixed(1)),
      queueIds: localQueueIds,
      queue_ids: localQueueIds,
      eqEnabled: this.eqEnabled,
      eq_enabled: this.eqEnabled,
      eqPreset: this.eqPreset,
      eq_preset: this.eqPreset,
      eqBands: [...this.eqBands],
      eq_bands: [...this.eqBands],
      eqPreamp: this.eqPreamp,
      eq_preamp: this.eqPreamp,
      eqBalance: this.eqBalance,
      eq_balance: this.eqBalance,
      eqLimiter: this.eqLimiter,
      eq_limiter: this.eqLimiter,
      audioSinkId: this.audioSinkId,
      audio_sink_id: this.audioSinkId,
      ts: Date.now(),
    };
  }

  persistState(immediate = false) {
    const payload = this._buildPersistPayload();
    this._writeLocalState(payload);
    this._lastPersistTs = Date.now();

    if (immediate) {
      try {
        if (navigator.sendBeacon) {
          const blob = new Blob([JSON.stringify(payload)], { type: "application/json" });
          navigator.sendBeacon("/api/desktop/state", blob);
          return;
        }
      } catch (_) {}
    }

    clearTimeout(this._persistServerTimer);
    this._persistServerTimer = setTimeout(() => {
      apiRequest("/api/desktop/state", { method: "POST", body: payload }).catch(() => {});
    }, immediate ? 0 : 800);
  }

  restoreState(allTracks, serverState = {}) {
    const local = this._readLocalState();
    const s = serverState && typeof serverState === "object" ? serverState : {};

    this._hydrateDspFromObj(s);
    this._hydrateDspFromObj(local);

    const mode = local.playMode || s.play_mode || "loop";
    if (["loop", "shuffle", "single"].includes(mode)) {
      this.playMode = mode;
    }

    const vol = local.volume !== undefined ? local.volume : s.volume;
    if (vol !== undefined && Number.isFinite(Number(vol))) {
      this.audio.volume = Math.max(0, Math.min(1, Number(vol)));
    }
    const muted = local.muted !== undefined ? local.muted : s.muted;
    if (muted !== undefined) {
      this.audio.muted = Boolean(muted);
    }

    if (!Array.isArray(allTracks) || !allTracks.length) {
      this._emitState();
      return false;
    }

    const byId = new Map(allTracks.map((t) => [t.id, t]));
    const savedQueueIds =
      Array.isArray(local.queueIds) && local.queueIds.length
        ? local.queueIds
        : Array.isArray(s.queue_ids) && s.queue_ids.length
          ? s.queue_ids
          : [];
    const restoredOriginal = savedQueueIds.map((id) => byId.get(id)).filter(Boolean);
    const savedTrackId = local.currentTrackId ?? s.current_track_id ?? null;
    const savedTime = Number(local.currentTime ?? s.current_time ?? 0) || 0;

    this.originalQueue = restoredOriginal.length ? restoredOriginal : [...allTracks];
    const targetTrack = (savedTrackId && byId.get(savedTrackId)) || this.originalQueue[0];
    if (!targetTrack) {
      this._emitState();
      return false;
    }

    if (!this.originalQueue.some((t) => t.id === targetTrack.id)) {
      this.originalQueue.unshift(targetTrack);
    }

    this._rebuildQueueForMode(targetTrack);
    this._loadTrack(this.currentIndex, { autoPlay: false, resumeTime: savedTime });
    this._emitState();
    return true;
  }

  /* ==================== Audio Events & MediaSession ==================== */
  _bindAudioEvents() {
    this.audio.addEventListener("play", () => {
      this.ensureAudioGraph();
      this._updateMediaPlaybackState("playing");
      this._emitState();
      this._reportNowPlaying();
    });
    this.audio.addEventListener("pause", () => {
      this._updateMediaPlaybackState("paused");
      this._emitState();
      this._reportNowPlaying();
      this.persistState(false);
    });
    this.audio.addEventListener("ended", () => {
      if (this.playMode === "single") {
        this.audio.currentTime = 0;
        this.audio.play().catch(() => {});
      } else {
        this.next();
      }
    });
    this.audio.addEventListener("timeupdate", () => {
      if (!this._seeking) {
        this._syncLyrics();
        this._emitProgress();
        if (Date.now() - this._lastPersistTs > 6000) {
          this.persistState(false);
        }
      }
    });
    this.audio.addEventListener("loadedmetadata", () => {
      if (this._pendingRestoreTime > 0 && Number.isFinite(this.audio.duration)) {
        const clamped = Math.max(0, Math.min(this._pendingRestoreTime, Math.max(0, this.audio.duration - 1)));
        this.audio.currentTime = clamped;
        this._pendingRestoreTime = 0;
        this._syncLyrics(true);
      }
      this._emitProgress();
      this._updateMediaPositionState();
    });
    this.audio.addEventListener("error", () => {
      this.callbacks.onError?.("音频加载失败，请确认本地文件未被移动或云盘授权有效");
    });
  }

  _setupMediaSession() {
    if (!("mediaSession" in navigator)) return;
    const safeBind = (action, fn) => {
      try {
        navigator.mediaSession.setActionHandler(action, fn);
      } catch (_) {}
    };
    safeBind("play", () => this.play());
    safeBind("pause", () => this.pause());
    safeBind("stop", () => {
      this.pause();
      this.seekTo(0);
    });
    safeBind("previoustrack", () => this.prev());
    safeBind("nexttrack", () => this.next());
    safeBind("seekbackward", (d) => this.seekTo(Math.max(0, (this.audio.currentTime || 0) - (d?.seekOffset || 10))));
    safeBind("seekforward", (d) => this.seekTo((this.audio.currentTime || 0) + (d?.seekOffset || 10)));
    safeBind("seekto", (d) => {
      if (d && Number.isFinite(d.seekTime)) this.seekTo(d.seekTime);
    });
  }

  _updateMediaPlaybackState(state) {
    if (!("mediaSession" in navigator)) return;
    try {
      navigator.mediaSession.playbackState = state;
    } catch (_) {}
  }

  _updateMediaPositionState() {
    if (!("mediaSession" in navigator) || !navigator.mediaSession.setPositionState) return;
    try {
      const dur = Number.isFinite(this.audio.duration) && this.audio.duration > 0 ? this.audio.duration : 0;
      if (dur > 0) {
        const pos = Math.max(0, Math.min(this.audio.currentTime || 0, dur));
        navigator.mediaSession.setPositionState({
          duration: dur,
          playbackRate: this.audio.playbackRate || 1,
          position: pos,
        });
      }
    } catch (_) {}
  }

  _updateMediaMetadata(track) {
    if (!("mediaSession" in navigator) || !track) return;
    try {
      const artwork = track.cover_url
        ? [{ src: `${location.origin}${track.cover_url}`, sizes: "512x512", type: "image/jpeg" }]
        : [{ src: `${location.origin}/icon-512.png`, sizes: "512x512", type: "image/png" }];
      navigator.mediaSession.metadata = new MediaMetadata({
        title: track.title || "未知歌曲",
        artist: track.artist || "未知歌手",
        album: track.album || "云韵音乐",
        artwork,
      });
    } catch (_) {}
  }

  _reportNowPlaying() {
    const t = this.currentTrack;
    apiRequest("/api/desktop/now-playing", {
      method: "POST",
      body: {
        track_id: t && !t.is_cloud ? t.id : null,
        title: t ? t.title || "" : "",
        artist: t ? t.artist || "" : "",
        album: t ? t.album || "" : "",
        quality_badge: t ? t.quality_badge || t.format_label || "" : "",
        paused: Boolean(this.audio.paused),
        play_mode: this.playMode,
        volume: Number(this.audio.volume || 0),
      },
    }).catch(() => {});
  }

  /* ==================== Fisher-Yates Queue, Play Next & Cloud Stream ==================== */
  _rebuildQueueForMode(anchorTrack = null) {
    const base = [...this.originalQueue];
    if (!base.length) {
      this.queue = [];
      this.currentIndex = -1;
      return;
    }
    const anchor = anchorTrack || this.currentTrack;
    if (this.playMode === "shuffle") {
      if (anchor) {
        const rest = base.filter((t) => t.id !== anchor.id);
        this.queue = [anchor, ...fisherYatesShuffle(rest)];
        this.currentIndex = 0;
      } else {
        this.queue = fisherYatesShuffle(base);
        this.currentIndex = 0;
      }
    } else {
      this.queue = base;
      if (anchor) {
        const idx = this.queue.findIndex((t) => t.id === anchor.id);
        this.currentIndex = idx >= 0 ? idx : 0;
      } else {
        this.currentIndex = Math.max(0, Math.min(this.currentIndex, this.queue.length - 1));
      }
    }
  }

  setQueue(tracks, startIndex = 0, { autoPlay = true, forceShuffle = false } = {}) {
    if (!Array.isArray(tracks) || !tracks.length) return;
    this.originalQueue = [...tracks];
    const safeIdx = Math.max(0, Math.min(startIndex, this.originalQueue.length - 1));
    const chosen = forceShuffle
      ? this.originalQueue[Math.floor(Math.random() * this.originalQueue.length)]
      : this.originalQueue[safeIdx];
    if (forceShuffle) {
      this.playMode = "shuffle";
    }
    this._rebuildQueueForMode(chosen);
    this._loadTrack(this.currentIndex, { autoPlay, resumeTime: 0 });
  }

  insertNext(tracksOrTrack) {
    const list = Array.isArray(tracksOrTrack) ? tracksOrTrack.filter(Boolean) : tracksOrTrack ? [tracksOrTrack] : [];
    if (!list.length) return 0;
    if (!this.queue.length || this.currentIndex < 0) {
      this.setQueue(list, 0, { autoPlay: true });
      return list.length;
    }
    const insertIds = new Set(list.map((t) => t.id));
    const curTrack = this.currentTrack;
    // Remove duplicates from upcoming queue while preserving current playing index
    const kept = [];
    let newCurIdx = 0;
    for (let i = 0; i < this.queue.length; i++) {
      const item = this.queue[i];
      if (curTrack && item.id === curTrack.id && i === this.currentIndex) {
        newCurIdx = kept.length;
        kept.push(item);
      } else if (!insertIds.has(item.id)) {
        kept.push(item);
      }
    }
    const filteredToInsert = list.filter((t) => !curTrack || t.id !== curTrack.id);
    kept.splice(newCurIdx + 1, 0, ...filteredToInsert);
    this.queue = kept;
    this.currentIndex = newCurIdx;

    // Also ensure originalQueue contains them
    for (const item of filteredToInsert) {
      if (!this.originalQueue.some((x) => x.id === item.id)) {
        this.originalQueue.push(item);
      }
    }
    this.callbacks.onQueueChange?.(this.queue, this.currentIndex);
    this.persistState(false);
    return filteredToInsert.length || list.length;
  }

  playCloudTrack(cloudFile, allCloudFiles = []) {
    const toTrack = (cf) => ({
      id: `cloud:${cf.id}`,
      cloud_id: cf.id,
      is_cloud: true,
      title: cf.title || cf.name,
      artist: `Google Drive · ${cf.folder_name || "CloudTune_Music"}`,
      album: cf.folder_name || "CloudTune_Music",
      duration: 0,
      file_name: cf.name,
      file_size: cf.size || 0,
      format_label: cf.ext || "CLOUD",
      is_lossless: Boolean(cf.is_lossless),
      quality_tier: cf.is_lossless ? "lossless" : "hq",
      quality_short: "云端直链",
      quality_badge: `${cf.ext || "AUDIO"} · 云端流式`,
      cover_url: "",
      theme_color: "#2563eb",
      stream_url: cf.stream_url || `/api/gdrive/stream/${cf.id}`,
      lyrics_lrc: "",
      liked: false,
      playlist_ids: [],
    });
    const sourceList = allCloudFiles.length ? allCloudFiles.map(toTrack) : [toTrack(cloudFile)];
    const startIdx = Math.max(0, sourceList.findIndex((x) => x.cloud_id === cloudFile.id));
    this.setQueue(sourceList, startIdx, { autoPlay: true });
  }

  async playIndex(index) {
    await this._loadTrack(index, { autoPlay: true, resumeTime: 0 });
  }

  async _loadTrack(index, { autoPlay = true, resumeTime = 0 } = {}) {
    if (!this.queue.length) return;
    this.currentIndex = ((index % this.queue.length) + this.queue.length) % this.queue.length;
    const track = this.queue[this.currentIndex];
    this.currentTrack = track;
    this.lyricsLines = parseLrc(track.lyrics_lrc || "");
    this.activeLyricIdx = -1;
    this._pendingRestoreTime = resumeTime > 0 ? resumeTime : 0;

    this.audio.src = track.is_cloud ? track.stream_url : `/api/tracks/${track.id}/stream`;
    this._updateMediaMetadata(track);
    this.callbacks.onTrackChange?.(track, this.lyricsLines);
    this._emitProgress();
    this.persistState(false);

    if (autoPlay) {
      this.ensureAudioGraph();
      try {
        await this.audio.play();
      } catch (_) {}
      if (!track.is_cloud) {
        apiRequest(`/api/tracks/${track.id}/play`, { method: "POST" }).catch(() => {});
      }
    }
    this._reportNowPlaying();
  }

  refreshCurrentTrackMetadata(updatedTrack) {
    if (!updatedTrack) return;
    this.originalQueue = this.originalQueue.map((t) => (t.id === updatedTrack.id ? { ...t, ...updatedTrack } : t));
    this.queue = this.queue.map((t) => (t.id === updatedTrack.id ? { ...t, ...updatedTrack } : t));
    if (this.currentTrack && this.currentTrack.id === updatedTrack.id) {
      this.currentTrack = { ...this.currentTrack, ...updatedTrack };
      this.lyricsLines = parseLrc(this.currentTrack.lyrics_lrc || "");
      this.activeLyricIdx = -1;
      this._updateMediaMetadata(this.currentTrack);
      this.callbacks.onTrackChange?.(this.currentTrack, this.lyricsLines);
      this._syncLyrics(true);
      this._reportNowPlaying();
    }
  }

  play() {
    if (!this.currentTrack && this.queue.length) return this.playIndex(0);
    this.ensureAudioGraph();
    this.audio.play().catch(() => {});
  }

  pause() {
    this.audio.pause();
  }

  togglePlay() {
    if (this.audio.paused) this.play();
    else this.pause();
  }

  next() {
    if (!this.queue.length) return;
    if (this.playMode === "shuffle" && this.queue.length > 1) {
      if (this.currentIndex + 1 >= this.queue.length) {
        const lastPlayedId = this.currentTrack?.id;
        const fresh = fisherYatesShuffle(this.originalQueue);
        if (fresh.length > 1 && lastPlayedId && fresh[0].id === lastPlayedId) {
          const swapIdx = 1 + Math.floor(Math.random() * (fresh.length - 1));
          [fresh[0], fresh[swapIdx]] = [fresh[swapIdx], fresh[0]];
        }
        this.queue = fresh;
        return this.playIndex(0);
      }
      return this.playIndex(this.currentIndex + 1);
    }
    this.playIndex(this.currentIndex + 1);
  }

  prev() {
    if (!this.queue.length) return;
    if (this.audio.currentTime > 4) return this.seekTo(0);
    this.playIndex(this.currentIndex - 1);
  }

  cyclePlayMode() {
    const order = ["loop", "shuffle", "single"];
    this.playMode = order[(order.indexOf(this.playMode) + 1) % order.length];
    this._rebuildQueueForMode(this.currentTrack);
    this._emitState();
    this.callbacks.onQueueChange?.(this.queue, this.currentIndex);
    this._reportNowPlaying();
    this.persistState(false);
    return this.playMode;
  }

  seekTo(seconds) {
    if (!Number.isFinite(seconds)) return;
    const dur = Number.isFinite(this.audio.duration) && this.audio.duration > 0 ? this.audio.duration : seconds;
    this.audio.currentTime = Math.max(0, Math.min(seconds, dur));
    this._syncLyrics(true);
    this._emitProgress();
    this._updateMediaPositionState();
    this.persistState(false);
  }

  seekRatio(ratio) {
    const dur = this.audio.duration || (this.currentTrack?.duration || 0);
    if (dur > 0) this.seekTo(dur * ratio);
  }

  setVolume(val) {
    const v = Math.max(0, Math.min(1, Number(val)));
    this.audio.volume = v;
    this.audio.muted = v === 0;
    this.persistState(false);
    return v;
  }

  stepVolume(delta) {
    const next = Math.max(0, Math.min(1, Math.round((this.audio.volume + delta) * 100) / 100));
    this.setVolume(next);
    return next;
  }

  toggleMute() {
    this.audio.muted = !this.audio.muted;
    this.persistState(false);
    return this.audio.muted;
  }

  _syncLyrics(force = false) {
    if (!this.lyricsLines.length || this.lyricsLines[0].time < 0) return;
    const offset = Number(this.currentTrack?.lyrics_offset || 0);
    const cur = (this.audio.currentTime || 0) + offset;
    let idx = -1;
    for (let i = 0; i < this.lyricsLines.length; i++) {
      if (this.lyricsLines[i].time <= cur + 0.08) idx = i;
      else break;
    }
    if (force || idx !== this.activeLyricIdx) {
      this.activeLyricIdx = idx;
      this.callbacks.onLyricActive?.(idx, this.lyricsLines);
    }
  }

  _emitProgress() {
    const cur = this.audio.currentTime || this._pendingRestoreTime || 0;
    const dur =
      Number.isFinite(this.audio.duration) && this.audio.duration > 0
        ? this.audio.duration
        : this.currentTrack?.duration || 0;
    this.callbacks.onProgress?.({
      current: cur,
      duration: dur,
      ratio: dur > 0 ? cur / dur : 0,
      curText: formatTime(cur),
      durText: formatTime(dur),
    });
  }

  _emitState() {
    this.callbacks.onStateChange?.({
      paused: this.audio.paused,
      playMode: this.playMode,
      track: this.currentTrack,
      volume: this.audio.volume,
      muted: this.audio.muted,
    });
  }
}
