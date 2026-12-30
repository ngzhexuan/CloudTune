import { apiRequest, escapeHtml, formatSize, formatTime, parseTimeString, showToast } from "./api.js";

export class InboxController {
  constructor(app) {
    this.app = app;
    this.inboxData = { inbox_dir: "", extra_dirs: [], items: [], count: 0 };
    this.rejectedItems = [];
    this.selectedPath = null;
    this.slicerItem = null;
    this.slicerSegments = [];
    this.slicerDraftStart = 0;
    this.slicerDraftEnd = 0;
    this.slicerStopAt = null;
    this.selectedPlaylistIds = new Set();
    this._previewEl = null;
  }

  async refreshInbox() {
    this.inboxData = await apiRequest("/api/inbox");
    this.app.updateNavBadges({ inbox: this.inboxData.count });
    if (this.inboxData.items.length > 0) {
      const stillExists = this.inboxData.items.some((i) => i.path === this.selectedPath);
      if (!stillExists) this.selectedPath = this.inboxData.items[0].path;
    } else {
      this.selectedPath = null;
    }
    return this.inboxData;
  }

  async refreshRejected() {
    const res = await apiRequest("/api/rejected");
    this.rejectedItems = res.items || [];
    this.app.updateNavBadges({ rejected: this.rejectedItems.length });
    return this.rejectedItems;
  }

  stopPreview() {
    if (this._previewEl) {
      try {
        this._previewEl.pause();
      } catch (_) {}
      this._previewEl = null;
    }
  }

  renderInbox(container) {
    this.stopPreview();
    if (this.slicerItem) {
      this._renderSlicer(container);
      return;
    }

    const items = this.inboxData.items || [];
    const current = items.find((i) => i.path === this.selectedPath) || items[0] || null;
    if (current) this.selectedPath = current.path;

    const extraChips = (this.inboxData.extra_dirs || [])
      .map(
        (d) => `
      <span class="folder-chip" title="${escapeHtml(d)}">
        📁 ${escapeHtml(d)}
        <button data-remove-dir="${escapeHtml(d)}" title="移除此监控目录">✕</button>
      </span>`
      )
      .join("");

    const listHtml =
      items.length === 0
        ? `<div class="empty-box">
            <div class="empty-ico">📥</div>
            <div class="empty-title">待筛选文件夹暂时是空的</div>
            <div class="empty-sub">
              把你下载好的音乐单曲或 B 站音乐合集视频（MP3 / M4A / FLAC / MP4 / MKV）直接拖进下方区域，或放入文件夹：<br/>
              <code style="color:#93c5fd">${escapeHtml(this.inboxData.inbox_dir || "./Inbox")}</code>
            </div>
            <div style="display:flex;gap:10px;justify-content:center;flex-wrap:wrap">
              ${this.app.serverInfo?.is_local_client ? `<button class="btn-primary" id="btnEmptyOpenInbox">📂 打开待筛选文件夹</button><button class="btn-secondary" id="btnEmptyPickFolder">📁 识别电脑里已有文件夹</button>` : ""}
              <button class="btn-secondary" id="btnEmptyUpload">⬆ 从设备上传文件</button>
            </div>
          </div>`
        : items
            .map((it) => {
              const sel = current && it.path === current.path ? "selected" : "";
              return `
                <div class="inbox-item ${sel}" data-inbox-path="${escapeHtml(it.path)}">
                  <div class="track-thumb">${it.has_video ? "🎬" : "🎵"}</div>
                  <div class="track-text">
                    <div class="track-title">
                      <span class="track-title-name">${escapeHtml(it.suggested_title)}</span>
                      ${it.is_long_compilation ? `<span class="tag-mini long">合集 · 可切片</span>` : ""}
                      ${it.has_video ? `<span class="tag-mini video">视频</span>` : ""}
                    </div>
                    <div class="track-sub">
                      ${escapeHtml(it.suggested_artist)} · ${formatTime(it.duration)} · ${formatSize(it.size)} · ${escapeHtml(it.folder_label)}
                    </div>
                  </div>
                </div>
              `;
            })
            .join("");

    const auditionHtml = current ? this._buildAuditionHtml(current) : "";

    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:21px;margin-bottom:4px">📥 待筛选审核台 (${items.length})</h2>
          <div style="font-size:12px;color:var(--text-dim)">逐首试听决定去留，喜欢的自动提取音频、配上滚动歌词与封面并存进独立曲库</div>
        </div>
        <div style="display:flex;flex-wrap:wrap;gap:8px">
          ${this.app.serverInfo?.is_local_client ? `<button class="btn-secondary" id="btnOpenInboxDir">📂 打开待筛选文件夹</button><button class="btn-secondary" id="btnBrowseExtraDir">📁 添加电脑文件夹</button>` : ""}
          <button class="btn-secondary" id="btnUploadTrigger">⬆ 上传文件</button>
          <button class="btn-primary" id="btnRescanInbox">🔄 重新扫描</button>
          <input type="file" id="inboxFileInput" multiple accept="audio/*,video/*,.mp3,.m4a,.flac,.wav,.ogg,.opus,.mp4,.mkv,.webm" class="hidden" />
        </div>
      </div>

      <div class="folder-chips">
        <span class="folder-chip">📂 默认目录：${escapeHtml(this.inboxData.inbox_dir)}</span>
        ${extraChips}
      </div>

      <div id="inboxDropzone" class="dropzone">
        <span style="font-size:13px;color:var(--text-dim)">💡 可以把下载好的音频 / 视频文件直接拖拽到这里上传，或放入上方任意监控文件夹后点「重新扫描」</span>
        <button class="btn-secondary" id="btnDropUpload">选择文件</button>
      </div>

      ${
        items.length === 0
          ? listHtml
          : `<div class="inbox-grid">
              <div class="inbox-list-card">${listHtml}</div>
              <div class="audition-card" id="auditionCard">${auditionHtml}</div>
            </div>`
      }
    `;

    this._bindInboxEvents(container, current);
  }

  _buildAuditionHtml(item) {
    const previewUrl = `/api/inbox/preview?path=${encodeURIComponent(item.path)}`;
    const mediaTag = item.has_video
      ? `<video id="inboxPreviewPlayer" controls preload="metadata" src="${previewUrl}"></video>`
      : `<audio id="inboxPreviewPlayer" controls preload="metadata" src="${previewUrl}"></audio>`;

    const plChips = (this.app.playlists || [])
      .map((pl) => {
        const on = this.selectedPlaylistIds.has(pl.id) ? "on" : "";
        return `<button type="button" class="pl-chip-toggle ${on}" data-pl-toggle="${pl.id}">${escapeHtml(pl.icon)} ${escapeHtml(pl.name)}</button>`;
      })
      .join("");

    const keepDefault = !item.is_default_inbox;

    return `
      <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;margin-bottom:10px">
        <div style="font-weight:700;font-size:15px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap" title="${escapeHtml(item.filename)}">
          🎧 预览：${escapeHtml(item.filename)}
        </div>
        <span style="font-size:12px;color:var(--text-muted);flex-shrink:0">${formatTime(item.duration)}</span>
      </div>

      <div class="preview-media-box">${mediaTag}</div>

      <div class="quick-jump-row">
        <button class="jump-chip" data-jump-rel="-15">⏪ -15秒</button>
        <button class="jump-chip" data-jump-pct="0.25">🎯 25% 试听</button>
        <button class="jump-chip" data-jump-pct="0.45">🔥 45% 副歌</button>
        <button class="jump-chip" data-jump-pct="0.70">⏩ 70% 后段</button>
        <button class="jump-chip" data-jump-rel="15">+15秒 ⏩</button>
      </div>

      ${
        item.is_long_compilation
          ? `<div style="padding:10px 12px;border-radius:10px;background:rgba(168,85,247,0.14);border:1px solid rgba(168,85,247,0.35);font-size:12px;margin-bottom:12px;line-height:1.5">
              ✨ 检测到这是一个 <b>${formatTime(item.duration)}</b> 的长合集文件！建议点下方<b>「✂️ 长合集切分单曲」</b>，可以粘贴 B 站歌单时间表或手动标点，只把你喜欢的几首切出来！
            </div>`
          : ""
      }

      <div class="form-grid">
        <div class="field">
          <label>歌名（入库后的标题）</label>
          <input type="text" id="audTitle" value="${escapeHtml(item.suggested_title)}" />
        </div>
        <div class="field">
          <label>歌手</label>
          <input type="text" id="audArtist" value="${escapeHtml(item.suggested_artist)}" />
        </div>
      </div>

      <div class="field" style="margin-bottom:10px">
        <label>入库时同时加入歌单（点选，下次自动记住）</label>
        <div class="pl-check-group">${plChips}</div>
      </div>

      <div class="form-grid" style="margin-bottom:10px">
        <div class="field">
          <label>导出音频格式</label>
          <select id="audFormat">
            <option value="auto">智能（原音频直转 / 视频无损提 M4A）</option>
            <option value="m4a">统一转为 M4A (AAC 高音质)</option>
            <option value="mp3">统一转为 MP3 (最通用车机格式)</option>
          </select>
        </div>
        <div class="field">
          <label>专辑（可选）</label>
          <input type="text" id="audAlbum" value="${escapeHtml(item.suggested_album || "")}" placeholder="自动补全" />
        </div>
      </div>

      <div class="toggle-line">
        <label><input type="checkbox" id="audAutoLyrics" checked /> 自动联网配同步歌词</label>
        <label><input type="checkbox" id="audAutoCover" checked /> 自动匹配高清封面</label>
        <label><input type="checkbox" id="audLiked" /> 顺便点红心喜欢</label>
        <label><input type="checkbox" id="audKeepOrig" ${keepDefault ? "checked" : ""} /> 保留原文件（不移走）</label>
      </div>

      <div class="decision-row">
        <button class="btn-accept" id="btnAcceptTrack">✅ 保留并入库</button>
        <button class="btn-reject" id="btnRejectTrack">🗑️ 不喜欢</button>
      </div>

      <button class="btn-slice-open" id="btnOpenSlicer">
        ✂️ ${item.is_long_compilation ? "进入长合集切分单曲工坊（推荐）" : "截取片段 / 合集切分单曲"}
      </button>
    `;
  }

  _bindInboxEvents(container, current) {
    const fileInput = container.querySelector("#inboxFileInput");
    const doUpload = async (fileList) => {
      if (!fileList || !fileList.length) return;
      const fd = new FormData();
      for (const f of fileList) fd.append("files", f);
      showToast(`正在上传 ${fileList.length} 个文件到待筛选文件夹...`);
      try {
        const res = await apiRequest("/api/inbox/upload", { method: "POST", body: fd });
        showToast(`上传完成，共新增 ${res.count} 个待筛选文件`, "ok");
        await this.refreshInbox();
        this.renderInbox(container);
      } catch (e) {
        showToast(e.message, "warn");
      }
    };

    fileInput?.addEventListener("change", () => doUpload(fileInput.files));
    container.querySelector("#btnUploadTrigger")?.addEventListener("click", () => fileInput?.click());
    container.querySelector("#btnDropUpload")?.addEventListener("click", () => fileInput?.click());
    container.querySelector("#btnEmptyUpload")?.addEventListener("click", () => fileInput?.click());

    const dropzone = container.querySelector("#inboxDropzone");
    if (dropzone) {
      dropzone.addEventListener("dragover", (e) => {
        e.preventDefault();
        dropzone.classList.add("dragover");
      });
      dropzone.addEventListener("dragleave", () => dropzone.classList.remove("dragover"));
      dropzone.addEventListener("drop", (e) => {
        e.preventDefault();
        dropzone.classList.remove("dragover");
        doUpload(e.dataTransfer?.files);
      });
    }

    const openInboxDir = async () => {
      try {
        await apiRequest("/api/system/open-folder?target=inbox", { method: "POST" });
      } catch (e) {
        showToast(e.message, "warn");
      }
    };
    container.querySelector("#btnOpenInboxDir")?.addEventListener("click", openInboxDir);
    container.querySelector("#btnEmptyOpenInbox")?.addEventListener("click", openInboxDir);

    const pickExtraFolder = async () => {
      try {
        const res = await apiRequest("/api/system/browse-folder", { method: "POST" });
        if (res.path) {
          await apiRequest("/api/inbox/folders", { method: "POST", body: { path: res.path } });
          showToast(`已添加监控文件夹：${res.path}`, "ok");
          await this.refreshInbox();
          this.renderInbox(container);
        }
      } catch (e) {
        showToast(e.message, "warn");
      }
    };
    container.querySelector("#btnBrowseExtraDir")?.addEventListener("click", pickExtraFolder);
    container.querySelector("#btnEmptyPickFolder")?.addEventListener("click", pickExtraFolder);

    container.querySelectorAll("[data-remove-dir]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const dir = btn.getAttribute("data-remove-dir");
        await apiRequest(`/api/inbox/folders?path=${encodeURIComponent(dir)}`, { method: "DELETE" });
        await this.refreshInbox();
        this.renderInbox(container);
      });
    });

    container.querySelector("#btnRescanInbox")?.addEventListener("click", async () => {
      await this.refreshInbox();
      this.renderInbox(container);
      showToast(`扫描完成，发现 ${this.inboxData.count} 个待筛选文件`, "ok");
    });

    container.querySelectorAll("[data-inbox-path]").forEach((el) => {
      el.addEventListener("click", () => {
        this.selectedPath = el.getAttribute("data-inbox-path");
        this.renderInbox(container);
      });
    });

    if (!current) return;

    const preview = container.querySelector("#inboxPreviewPlayer");
    this._previewEl = preview;
    preview?.addEventListener("play", () => {
      // Pause main player to avoid double audio
      this.app.player.pause();
    });

    container.querySelectorAll("[data-jump-rel]").forEach((btn) => {
      btn.addEventListener("click", () => {
        if (!preview) return;
        const delta = Number(btn.getAttribute("data-jump-rel"));
        preview.currentTime = Math.max(0, Math.min((preview.currentTime || 0) + delta, preview.duration || current.duration || 0));
        preview.play().catch(() => {});
      });
    });
    container.querySelectorAll("[data-jump-pct]").forEach((btn) => {
      btn.addEventListener("click", () => {
        if (!preview) return;
        const pct = Number(btn.getAttribute("data-jump-pct"));
        const dur = Number.isFinite(preview.duration) && preview.duration > 0 ? preview.duration : current.duration;
        if (dur > 0) {
          preview.currentTime = dur * pct;
          preview.play().catch(() => {});
        }
      });
    });

    container.querySelectorAll("[data-pl-toggle]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const pid = Number(btn.getAttribute("data-pl-toggle"));
        if (this.selectedPlaylistIds.has(pid)) {
          this.selectedPlaylistIds.delete(pid);
          btn.classList.remove("on");
        } else {
          this.selectedPlaylistIds.add(pid);
          btn.classList.add("on");
        }
      });
    });

    container.querySelector("#btnAcceptTrack")?.addEventListener("click", async (ev) => {
      const btn = ev.currentTarget;
      btn.disabled = true;
      btn.textContent = "⏳ 正在处理音频并联网配歌词封面...";
      this.stopPreview();
      try {
        const res = await apiRequest("/api/inbox/accept", {
          method: "POST",
          body: {
            path: current.path,
            title: container.querySelector("#audTitle").value.trim() || current.suggested_title,
            artist: container.querySelector("#audArtist").value.trim() || "未知歌手",
            album: container.querySelector("#audAlbum").value.trim(),
            playlist_ids: [...this.selectedPlaylistIds],
            output_format: container.querySelector("#audFormat").value,
            keep_original: container.querySelector("#audKeepOrig").checked,
            auto_lyrics: container.querySelector("#audAutoLyrics").checked,
            auto_cover: container.querySelector("#audAutoCover").checked,
            liked: container.querySelector("#audLiked").checked,
          },
        });
        const t = res.track;
        const extra = [
          t.has_lyrics ? "已配歌词" : "未找到歌词",
          t.cover_file ? "已配封面" : "",
        ]
          .filter(Boolean)
          .join(" · ");
        showToast(`✅ 已入库《${t.title}》(${extra})`, "ok", 3800);
        await this.app.refreshLibraryAndPlaylists();
        await this.refreshInbox();
        this.renderInbox(container);
      } catch (e) {
        showToast(`入库失败：${e.message}`, "warn", 4500);
        btn.disabled = false;
        btn.textContent = "✅ 保留并入库";
      }
    });

    container.querySelector("#btnRejectTrack")?.addEventListener("click", async () => {
      this.stopPreview();
      try {
        await apiRequest("/api/inbox/reject", { method: "POST", body: { path: current.path } });
        showToast(`已将「${current.filename}」移入回收站`, "info");
        await this.refreshInbox();
        await this.refreshRejected();
        this.renderInbox(container);
      } catch (e) {
        showToast(e.message, "warn");
      }
    });

    container.querySelector("#btnOpenSlicer")?.addEventListener("click", () => {
      this.stopPreview();
      this.slicerItem = current;
      this.slicerSegments = [];
      this.slicerDraftStart = 0;
      this.slicerDraftEnd = Math.min(current.duration || 210, 210);
      this.renderInbox(container);
    });
  }

  /* ==================== Compilation Slicer Studio ==================== */
  _renderSlicer(container) {
    const item = this.slicerItem;
    const previewUrl = `/api/inbox/preview?path=${encodeURIComponent(item.path)}`;
    const mediaTag = item.has_video
      ? `<video id="slicerPreviewPlayer" controls preload="metadata" src="${previewUrl}"></video>`
      : `<audio id="slicerPreviewPlayer" controls preload="metadata" src="${previewUrl}"></audio>`;

    const plChips = (this.app.playlists || [])
      .map((pl) => {
        const on = this.selectedPlaylistIds.has(pl.id) ? "on" : "";
        return `<button type="button" class="pl-chip-toggle ${on}" data-slice-pl="${pl.id}">${escapeHtml(pl.icon)} ${escapeHtml(pl.name)}</button>`;
      })
      .join("");

    container.innerHTML = `
      <div class="slicer-card">
        <div style="display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:16px;flex-wrap:wrap">
          <div>
            <h2 style="font-size:20px;margin-bottom:4px">✂️ 长合集切分单曲工坊</h2>
            <div style="font-size:12px;color:var(--text-dim)">正在切分：<b>${escapeHtml(item.filename)}</b> · 总时长 ${formatTime(item.duration)}</div>
          </div>
          <button class="btn-secondary" id="btnBackToInbox">← 返回待筛选列表</button>
        </div>

        <div class="slicer-top-grid">
          <div>
            <div class="preview-media-box">${mediaTag}</div>
            <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap;margin-bottom:10px">
              <span style="font-size:13px;color:var(--text-dim)">当前播放位置：<b id="slicerClock" style="color:#fff">00:00</b></span>
              <div style="display:flex;gap:6px;flex-wrap:wrap">
                <button class="jump-chip" id="btnMarkStart">🚩 设为起点</button>
                <button class="jump-chip" id="btnMarkEnd">🏁 设为终点</button>
              </div>
            </div>
            <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;background:rgba(255,255,255,0.04);padding:10px;border-radius:10px">
              <input type="text" id="draftStart" value="${formatTime(this.slicerDraftStart)}" style="width:74px;background:rgba(0,0,0,0.3);border:1px solid rgba(255,255,255,0.14);border-radius:7px;padding:6px;text-align:center" />
              <span>→</span>
              <input type="text" id="draftEnd" value="${formatTime(this.slicerDraftEnd)}" style="width:74px;background:rgba(0,0,0,0.3);border:1px solid rgba(255,255,255,0.14);border-radius:7px;padding:6px;text-align:center" />
              <input type="text" id="draftTitle" placeholder="歌名" style="flex:1;min-width:100px;background:rgba(0,0,0,0.3);border:1px solid rgba(255,255,255,0.14);border-radius:7px;padding:6px 8px" />
              <input type="text" id="draftArtist" placeholder="歌手" style="width:100px;background:rgba(0,0,0,0.3);border:1px solid rgba(255,255,255,0.14);border-radius:7px;padding:6px 8px" />
              <button class="btn-primary" id="btnAddManualSeg">＋ 添加分段</button>
            </div>
          </div>

          <div style="display:flex;flex-direction:column;gap:10px">
            <div class="field">
              <label>📋 粘贴 B 站简介/评论区歌单时间表（自动批量识别每首歌起止时间！）</label>
              <textarea id="tracklistPaste" rows="6" placeholder="直接粘贴类似格式：&#10;00:00 晴天 - 周杰伦&#10;04:29 稻香 - 周杰伦&#10;08:12 七里香&#10;13:05 搁浅"></textarea>
            </div>
            <div style="display:flex;gap:8px;flex-wrap:wrap">
              <button class="btn-primary" id="btnParseTracklist">📋 解析时间表</button>
              <button class="btn-secondary" id="btnDetectSilence">〰️ 自动侦测歌曲静音切点</button>
            </div>
          </div>
        </div>

        <div style="display:flex;align-items:center;justify-content:space-between;margin:12px 0 6px">
          <div style="font-weight:700">待切出单曲清单（勾选喜欢的，不喜欢的取消勾选即可跳过）</div>
          <div style="display:flex;gap:8px">
            <button class="jump-chip" id="btnSegCheckAll">全选</button>
            <button class="jump-chip" id="btnSegUncheckAll">全不选</button>
          </div>
        </div>

        <div id="slicerTableWrap"></div>

        <div style="margin-top:16px;padding-top:14px;border-top:1px solid var(--border)">
          <div class="field" style="margin-bottom:10px">
            <label>切出的单曲默认加入以下歌单</label>
            <div class="pl-check-group">${plChips}</div>
          </div>
          <div class="toggle-line">
            <label>
              输出格式：
              <select id="sliceFormat" style="background:#111;border:1px solid rgba(255,255,255,0.16);border-radius:6px;padding:3px 8px">
                <option value="m4a">M4A (高音质省空间)</option>
                <option value="mp3">MP3 (最通用车机格式)</option>
              </select>
            </label>
            <label><input type="checkbox" id="sliceFade" checked /> 头尾 0.4s 柔和淡入淡出</label>
            <label><input type="checkbox" id="sliceLyrics" checked /> 自动联网匹配歌词</label>
            <label><input type="checkbox" id="sliceCover" checked /> 自动匹配高清封面</label>
            ${item.is_default_inbox ? `<label><input type="checkbox" id="sliceArchiveSrc" /> 切完后把原合集移到回收站</label>` : ""}
          </div>
          <button class="btn-accept" style="width:100%;padding:13px" id="btnRunBatchSlice">
            ✂️ 批量切出勾选的单曲并入库
          </button>
        </div>
      </div>
    `;

    const player = container.querySelector("#slicerPreviewPlayer");
    this._previewEl = player;
    const clock = container.querySelector("#slicerClock");
    player?.addEventListener("play", () => this.app.player.pause());
    player?.addEventListener("timeupdate", () => {
      if (clock) clock.textContent = formatTime(player.currentTime || 0);
      if (this.slicerStopAt !== null && player.currentTime >= this.slicerStopAt) {
        player.pause();
        this.slicerStopAt = null;
      }
    });

    container.querySelector("#btnBackToInbox").addEventListener("click", () => {
      this.stopPreview();
      this.slicerItem = null;
      this.renderInbox(container);
    });

    container.querySelector("#btnMarkStart").addEventListener("click", () => {
      const t = player?.currentTime || 0;
      this.slicerDraftStart = t;
      container.querySelector("#draftStart").value = formatTime(t);
    });

    container.querySelector("#btnMarkEnd").addEventListener("click", () => {
      const t = player?.currentTime || 0;
      this.slicerDraftEnd = t;
      container.querySelector("#draftEnd").value = formatTime(t);
    });

    container.querySelector("#btnAddManualSeg").addEventListener("click", () => {
      const start = parseTimeString(container.querySelector("#draftStart").value);
      const end = parseTimeString(container.querySelector("#draftEnd").value);
      if (end <= start + 3) {
        showToast("终点时间必须比起点晚至少 3 秒", "warn");
        return;
      }
      const title = container.querySelector("#draftTitle").value.trim() || `精选片段 ${this.slicerSegments.length + 1}`;
      const artist = container.querySelector("#draftArtist").value.trim() || "未知歌手";
      this.slicerSegments.push({ start, end, duration: end - start, title, artist, selected: true });
      container.querySelector("#draftTitle").value = "";
      // Move next draft start to this segment's end for rapid consecutive marking
      container.querySelector("#draftStart").value = formatTime(end);
      container.querySelector("#draftEnd").value = formatTime(Math.min(item.duration || end + 210, end + 210));
      this._renderSlicerTable(container, player);
    });

    container.querySelector("#btnParseTracklist").addEventListener("click", async () => {
      const txt = container.querySelector("#tracklistPaste").value.trim();
      if (!txt) {
        showToast("请先粘贴包含时间戳的歌单内容", "warn");
        return;
      }
      try {
        const res = await apiRequest("/api/inbox/parse-tracklist", {
          method: "POST",
          body: { text: txt, total_duration: item.duration || 0 },
        });
        if (!res.segments.length) {
          showToast("没有识别出时间戳（支持 00:00 或 01:02:03 格式）", "warn");
          return;
        }
        this.slicerSegments = res.segments;
        showToast(`成功识别 ${res.count} 首歌！可以逐首试听并取消勾选不喜欢的`, "ok", 3600);
        this._renderSlicerTable(container, player);
      } catch (e) {
        showToast(e.message, "warn");
      }
    });

    container.querySelector("#btnDetectSilence").addEventListener("click", async (ev) => {
      const btn = ev.currentTarget;
      btn.disabled = true;
      btn.textContent = "⏳ 正在分析音轨静音点...";
      try {
        const res = await apiRequest("/api/inbox/detect-silence", {
          method: "POST",
          body: { path: item.path },
        });
        this.slicerSegments = res.segments;
        showToast(`自动侦测出 ${res.count} 个候选分段，可点击试听并修改歌名`, "ok");
        this._renderSlicerTable(container, player);
      } catch (e) {
        showToast(e.message, "warn");
      } finally {
        btn.disabled = false;
        btn.textContent = "〰️ 自动侦测歌曲静音切点";
      }
    });

    container.querySelector("#btnSegCheckAll").addEventListener("click", () => {
      this.slicerSegments.forEach((s) => (s.selected = true));
      this._renderSlicerTable(container, player);
    });
    container.querySelector("#btnSegUncheckAll").addEventListener("click", () => {
      this.slicerSegments.forEach((s) => (s.selected = false));
      this._renderSlicerTable(container, player);
    });

    container.querySelectorAll("[data-slice-pl]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const pid = Number(btn.getAttribute("data-slice-pl"));
        if (this.selectedPlaylistIds.has(pid)) {
          this.selectedPlaylistIds.delete(pid);
          btn.classList.remove("on");
        } else {
          this.selectedPlaylistIds.add(pid);
          btn.classList.add("on");
        }
      });
    });

    container.querySelector("#btnRunBatchSlice").addEventListener("click", async (ev) => {
      const chosen = this.slicerSegments.filter((s) => s.selected);
      if (!chosen.length) {
        showToast("请至少勾选 1 首要保留切出的歌曲", "warn");
        return;
      }
      const btn = ev.currentTarget;
      btn.disabled = true;
      btn.textContent = `⏳ 正在切分 ${chosen.length} 首单曲并联网匹配歌词封面，请稍候...`;
      this.stopPreview();
      try {
        const res = await apiRequest("/api/inbox/slice", {
          method: "POST",
          body: {
            path: item.path,
            segments: chosen.map((s) => ({
              start: s.start,
              end: s.end,
              title: s.title,
              artist: s.artist,
            })),
            output_format: container.querySelector("#sliceFormat").value,
            fade_edges: container.querySelector("#sliceFade").checked,
            auto_lyrics: container.querySelector("#sliceLyrics").checked,
            auto_cover: container.querySelector("#sliceCover").checked,
            default_playlist_ids: [...this.selectedPlaylistIds],
            archive_source: Boolean(container.querySelector("#sliceArchiveSrc")?.checked),
          },
        });
        showToast(`🎉 切分完成！已成功保存 ${res.count} 首独立单曲进曲库`, "ok", 4500);
        await this.app.refreshLibraryAndPlaylists();
        await this.refreshInbox();
        this.slicerItem = null;
        this.renderInbox(container);
      } catch (e) {
        showToast(`切分出错：${e.message}`, "warn", 5000);
        btn.disabled = false;
        btn.textContent = `✂️ 批量切出勾选的 ${chosen.length} 首单曲并入库`;
      }
    });

    this._renderSlicerTable(container, player);
  }

  _renderSlicerTable(container, player) {
    const wrap = container.querySelector("#slicerTableWrap");
    const runBtn = container.querySelector("#btnRunBatchSlice");
    const checkedCount = this.slicerSegments.filter((s) => s.selected).length;
    if (runBtn) {
      runBtn.textContent = `✂️ 批量切出勾选的 ${checkedCount} 首单曲并入库`;
    }

    if (!this.slicerSegments.length) {
      wrap.innerHTML = `<div style="padding:20px;text-align:center;color:var(--text-muted);font-size:13px;background:rgba(255,255,255,0.02);border-radius:10px">还没有分段：在右上角粘贴 B 站歌单时间表、点「自动侦测」，或在左侧边听边标点添加</div>`;
      return;
    }

    const rows = this.slicerSegments
      .map(
        (seg, idx) => `
      <tr>
        <td><input type="checkbox" data-seg-chk="${idx}" ${seg.selected ? "checked" : ""} /></td>
        <td><button class="jump-chip" data-seg-play="${idx}" title="试听这段">▶</button></td>
        <td><input type="text" class="ts-input" data-seg-start="${idx}" value="${formatTime(seg.start)}" /></td>
        <td><input type="text" class="ts-input" data-seg-end="${idx}" value="${formatTime(seg.end)}" /></td>
        <td><input type="text" data-seg-title="${idx}" value="${escapeHtml(seg.title)}" /></td>
        <td><input type="text" data-seg-artist="${idx}" value="${escapeHtml(seg.artist)}" /></td>
        <td style="color:var(--text-muted);font-size:12px">${formatTime(Math.max(0, seg.end - seg.start))}</td>
        <td><button class="row-btn" data-seg-del="${idx}" title="移除">✕</button></td>
      </tr>`
      )
      .join("");

    wrap.innerHTML = `
      <div style="overflow-x:auto">
        <table class="seg-table">
          <thead>
            <tr>
              <th style="width:32px">留</th>
              <th style="width:46px">试听</th>
              <th style="width:84px">起点</th>
              <th style="width:84px">终点</th>
              <th>歌名</th>
              <th style="width:130px">歌手</th>
              <th style="width:60px">时长</th>
              <th style="width:36px"></th>
            </tr>
          </thead>
          <tbody>${rows}</tbody>
        </table>
      </div>
    `;

    wrap.querySelectorAll("[data-seg-chk]").forEach((el) => {
      el.addEventListener("change", () => {
        const i = Number(el.getAttribute("data-seg-chk"));
        this.slicerSegments[i].selected = el.checked;
        const c = this.slicerSegments.filter((s) => s.selected).length;
        if (runBtn) runBtn.textContent = `✂️ 批量切出勾选的 ${c} 首单曲并入库`;
      });
    });
    wrap.querySelectorAll("[data-seg-play]").forEach((el) => {
      el.addEventListener("click", () => {
        const i = Number(el.getAttribute("data-seg-play"));
        const seg = this.slicerSegments[i];
        if (!player || !seg) return;
        this.slicerStopAt = seg.end;
        player.currentTime = seg.start;
        player.play().catch(() => {});
      });
    });
    wrap.querySelectorAll("[data-seg-start]").forEach((el) => {
      el.addEventListener("change", () => {
        const i = Number(el.getAttribute("data-seg-start"));
        this.slicerSegments[i].start = parseTimeString(el.value);
      });
    });
    wrap.querySelectorAll("[data-seg-end]").forEach((el) => {
      el.addEventListener("change", () => {
        const i = Number(el.getAttribute("data-seg-end"));
        this.slicerSegments[i].end = parseTimeString(el.value);
      });
    });
    wrap.querySelectorAll("[data-seg-title]").forEach((el) => {
      el.addEventListener("input", () => {
        const i = Number(el.getAttribute("data-seg-title"));
        this.slicerSegments[i].title = el.value;
      });
    });
    wrap.querySelectorAll("[data-seg-artist]").forEach((el) => {
      el.addEventListener("input", () => {
        const i = Number(el.getAttribute("data-seg-artist"));
        this.slicerSegments[i].artist = el.value;
      });
    });
    wrap.querySelectorAll("[data-seg-del]").forEach((el) => {
      el.addEventListener("click", () => {
        const i = Number(el.getAttribute("data-seg-del"));
        this.slicerSegments.splice(i, 1);
        this._renderSlicerTable(container, player);
      });
    });
  }

  /* ==================== Rejected Recycle Bin ==================== */
  renderRejected(container) {
    this.stopPreview();
    const items = this.rejectedItems || [];
    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:21px;margin-bottom:4px">🗑️ 已舍弃回收站 (${items.length})</h2>
          <div style="font-size:12px;color:var(--text-dim)">在审核台点「不喜欢」或从曲库移除的音频都会先暂存在这里，防误删</div>
        </div>
        <div style="display:flex;gap:8px">
          ${items.length ? `<button class="btn-secondary danger" id="btnEmptyRejected">🔥 一键永久清空回收站</button>` : ""}
        </div>
      </div>
      ${
        items.length === 0
          ? `<div class="empty-box"><div class="empty-ico">✨</div><div class="empty-title">回收站干干净净</div></div>`
          : `<div class="inbox-list-card">
              ${items
                .map(
                  (it) => `
                <div class="inbox-item" style="justify-content:space-between;cursor:default">
                  <div style="display:flex;align-items:center;gap:12px;min-width:0">
                    <div class="track-thumb">${it.has_video ? "🎬" : "🎵"}</div>
                    <div class="track-text">
                      <div class="track-title">${escapeHtml(it.filename)}</div>
                      <div class="track-sub">${formatTime(it.duration)} · ${formatSize(it.size)}</div>
                    </div>
                  </div>
                  <button class="btn-secondary green" data-restore="${escapeHtml(it.path)}">↩ 放回待筛选</button>
                </div>`
                )
                .join("")}
            </div>`
      }
    `;

    container.querySelectorAll("[data-restore]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const p = btn.getAttribute("data-restore");
        await apiRequest("/api/rejected/restore", { method: "POST", body: { path: p } });
        showToast("已恢复到待筛选文件夹", "ok");
        await this.refreshRejected();
        await this.refreshInbox();
        this.renderRejected(container);
      });
    });

    container.querySelector("#btnEmptyRejected")?.addEventListener("click", async () => {
      if (!confirm(`确定永久删除回收站里的 ${items.length} 个文件吗？此操作无法撤销。`)) return;
      const res = await apiRequest("/api/rejected/empty", { method: "POST" });
      showToast(`已清空回收站（共删除 ${res.removed} 个文件）`, "ok");
      await this.refreshRejected();
      this.renderRejected(container);
    });
  }
}
