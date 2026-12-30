import { apiRequest, escapeHtml, formatSize, showToast } from "./api.js";
import { getLang, isEn, translateSubtree } from "./i18n.js";
import { EQ_FREQ_LABELS, EQ_PRESETS } from "./player.js";
import { SVG, copyTextSafe, drawEqCurve, setSliderFill } from "./ui_helpers.js";

export const UI_STYLE_PRESETS = [
  { id: "apple", name: "流体极简", badge: "Apple Music 风", desc: "柔和封面流光、圆润通透层次与大字沉浸歌词" },
  { id: "spotify", name: "暗黑效率", badge: "Spotify 风", desc: "纯黑哑光卡片与紧凑列表，专注高效找歌" },
  { id: "audiophile", name: "发烧专业", badge: "完整音质参数", desc: "在列表与播放条直接展示采样率、位深与码率" },
];

export const THEME_PRESETS = [
  { id: "red", name: "暗夜红", sub: "经典云韵红", color: "#ec4141", color2: "#ff6b6b" },
  { id: "gold", name: "黑金", sub: "温润流金", color: "#d4a853", color2: "#ebd08a" },
  { id: "blue", name: "极光蓝", sub: "清透科技蓝", color: "#3b82f6", color2: "#60a5fa" },
  { id: "green", name: "森林绿", sub: "静谧松林绿", color: "#10b981", color2: "#34d399" },
  { id: "white", name: "极简白", sub: "纯粹高对比", color: "#e5e7eb", color2: "#ffffff" },
];

export function renderCloudView(app, container) {
  const gd = app.gdriveStatus || app.serverInfo?.gdrive_oauth || {};
  const queue = gd.queue || { items: [], running: 0, done: 0, failed: 0 };
  const loginSt = gd.login_session || {};
  const cloudData = app.cloudLibrary;

  if (!gd.authorized) {
    container.innerHTML = `
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">Google 云盘</h2>
          <div style="font-size:13px;color:var(--text-dim)">连接后可与手机互通云端曲库，支持在线试听与双向传歌</div>
        </div>
      </div>

      <div class="panel-card" style="max-width:620px;padding:26px 28px">
        <div style="display:flex;align-items:center;gap:14px;margin-bottom:16px">
          <div class="cat-home-ico" style="width:48px;height:48px;border-radius:14px">${SVG.cloud}</div>
          <div>
            <div style="font-size:17px;font-weight:700">登录你的 Google 账号</div>
            <div style="font-size:12.5px;color:var(--text-dim);margin-top:3px">
              点击下方按钮在浏览器完成授权即可使用，只访问云韵音乐专属文件夹，不会读取你的其他云盘文件
            </div>
          </div>
        </div>

        ${
          loginSt.status === "waiting"
            ? `<div style="padding:12px 14px;border-radius:11px;background:rgba(56,189,248,0.1);border:1px solid rgba(56,189,248,0.28);font-size:12.5px;color:#bae6fd;margin-bottom:14px">
                已在浏览器打开登录页面，请在浏览器中完成授权...
                ${loginSt.auth_url ? `<div style="margin-top:8px"><a class="btn-secondary" href="${escapeHtml(loginSt.auth_url)}" target="_blank" style="text-decoration:none;font-size:12px">浏览器没弹出？点此手动打开</a></div>` : ""}
              </div>`
            : loginSt.status === "error"
              ? `<div style="padding:12px 14px;border-radius:11px;background:rgba(239,68,68,0.12);border:1px solid rgba(239,68,68,0.28);font-size:12.5px;color:#fca5a5;margin-bottom:14px">
                  ${escapeHtml(loginSt.message || "登录未完成，请重试")}
                </div>`
              : ""
        }

        <div style="display:flex;gap:10px;flex-wrap:wrap;align-items:center">
          <button class="btn-primary" id="btnCloudPkceLogin">
            ${SVG.cloud} <span>${loginSt.status === "waiting" ? "重新打开登录页" : "登录 Google 云盘"}</span>
          </button>
          <button class="btn-secondary" id="btnCloudRefreshAuth">刷新状态</button>
        </div>

        <div style="font-size:12px;color:var(--text-muted);margin-top:16px;line-height:1.7">
          ${
            !app.gdriveStatus
              ? `正在检查云盘连接组件...`
              : gd.bundled_oauth || gd.has_client
                ? `• 登录一次后会自动记住登录状态，下次打开无需重新登录。`
                : `<span style="color:#f59e0b">• 尚未检测到云盘登录配置，如果你刚更新了软件，请右键退出右下角托盘中的旧版本后再重新打开。</span>`
          }
        </div>
      </div>
    `;

    container.querySelector("#btnCloudPkceLogin")?.addEventListener("click", async (ev) => {
      const btn = ev.currentTarget;
      btn.disabled = true;
      btn.textContent = "正在打开浏览器...";
      try {
        await apiRequest("/api/gdrive/login", { method: "POST" });
        await app.refreshGdriveStatus();
        app.renderCurrentView();
        showToast("已打开浏览器，请在浏览器中完成 Google 账号登录", "info", 4000);
      } catch (e) {
        showToast(e.message, "warn");
        btn.disabled = false;
      }
    });
    container.querySelector("#btnCloudRefreshAuth")?.addEventListener("click", async () => {
      await app.refreshGdriveStatus();
      if (app.gdriveStatus?.authorized) await app.loadCloudLibrary();
      app.renderCurrentView();
    });
    return;
  }

  const files = cloudData?.files || [];
  const filterFolder = app.cloudFolderFilter || "ALL";
  const q = app.searchQuery.trim().toLowerCase();
  const visibleCloudFiles = files.filter((f) => {
    if (filterFolder !== "ALL" && (f.folder_name || "") !== filterFolder) return false;
    if (q && !(f.name || "").toLowerCase().includes(q) && !(f.folder_name || "").toLowerCase().includes(q)) return false;
    return true;
  });

  container.innerHTML = `
    <div class="inbox-toolbar">
      <div>
        <h2 style="font-size:22px;margin-bottom:4px">Google 云盘</h2>
        <div style="font-size:13px;color:var(--text-dim)">
          已登录：<b style="color:#4ade80">${escapeHtml(gd.account_email || gd.account_name || "Google 账号")}</b> · 共 ${files.length} 首歌曲 (${formatSize(cloudData?.total_size || 0)})
        </div>
      </div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button class="btn-primary" id="btnCloudUploadFolder">${SVG.cloud}<span>上传文件夹</span></button>
        <button class="btn-secondary" id="btnCloudUploadPlaylist">上传歌单</button>
        <button class="btn-secondary" id="btnCloudReload">刷新</button>
        <button class="btn-secondary danger" id="btnCloudLogout">退出</button>
      </div>
    </div>

    ${
      queue.items.length > 0
        ? `<div class="panel-card" style="margin-bottom:16px">
            <div class="panel-card-title">
              <span>传输队列（进行中 ${queue.running} · 已完成 ${queue.done}${queue.failed ? ` · 失败 ${queue.failed}` : ""}）</span>
              <div style="display:flex;gap:6px">
                ${queue.failed ? `<button class="btn-secondary" id="btnCloudRetryQueue" style="padding:4px 10px;font-size:12px;min-height:28px">重试失败</button>` : ""}
                <button class="btn-secondary" id="btnCloudClearQueue" style="padding:4px 10px;font-size:12px;min-height:28px">清除已完成</button>
              </div>
            </div>
            <div id="cloudQueueHost">
              ${queue.items
                .slice(0, 12)
                .map((it) => {
                  const pct = it.status === "done" ? 100 : Number(it.percent || 0);
                  const dirTxt = it.direction === "upload" ? "上传" : "下载";
                  return `
                    <div class="transfer-row">
                      <div class="transfer-top">
                        <div style="min-width:0;flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">
                          <span class="tag-mini ${it.direction === "upload" ? "hq" : "lrc"}" style="margin-right:6px">${dirTxt}</span>
                          <b>${escapeHtml(it.file_name)}</b>
                          <span style="font-size:11.5px;color:${it.status === "error" ? "#fca5a5" : "var(--text-dim)"};margin-left:8px">${escapeHtml(it.message || "")}</span>
                        </div>
                        <div style="font-size:11.5px;color:var(--text-dim);flex-shrink:0">
                          ${it.total_bytes ? `${formatSize(it.loaded_bytes)} / ${formatSize(it.total_bytes)} · ` : ""}${pct}%
                        </div>
                      </div>
                      <div class="transfer-bar"><div class="transfer-bar-fill ${it.status === "done" ? "done" : ""}" style="width:${pct}%"></div></div>
                    </div>`;
                })
                .join("")}
            </div>
          </div>`
        : ""
    }

    <div class="folder-chip-bar">
      <button class="folder-chip ${filterFolder === "ALL" ? "active" : ""}" data-cloud-folder="ALL">全部 (${files.length})</button>
      ${[...new Set(files.map((f) => f.folder_name || "CloudTune_Music"))]
        .map((fn) => {
          const cnt = files.filter((f) => (f.folder_name || "CloudTune_Music") === fn).length;
          return `<button class="folder-chip ${filterFolder === fn ? "active" : ""}" data-cloud-folder="${escapeHtml(fn)}">${escapeHtml(fn)} (${cnt})</button>`;
        })
        .join("")}
      ${
        visibleCloudFiles.some((f) => !f.local_synced)
          ? `<button class="btn-secondary green" id="btnCloudDownloadMissing" style="margin-left:auto;padding:6px 12px;font-size:12px;min-height:32px">一键下载未保存的歌曲</button>`
          : ""
      }
    </div>

    ${
      app.cloudLoading
        ? `<div class="empty-box"><div class="empty-title">正在读取云盘歌曲...</div></div>`
        : visibleCloudFiles.length === 0
          ? `<div class="empty-box">
              <div class="empty-title">云盘里还没有歌曲</div>
              <div class="empty-sub">点击右上角「上传文件夹」或「上传歌单」，就能把歌曲存到云盘并和手机同步。</div>
            </div>`
          : `<div class="panel-card" style="padding:8px 10px">
              ${visibleCloudFiles
                .map(
                  (f, idx) => `
                <div class="cloud-row">
                  <div class="track-idx">${idx + 1}</div>
                  <div style="min-width:0">
                    <div style="font-size:13.5px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${escapeHtml(f.title)}</div>
                    <div style="font-size:11.5px;color:var(--text-dim);margin-top:2px">${escapeHtml(f.folder_name || "CloudTune_Music")} · ${escapeHtml(f.ext)}</div>
                  </div>
                  <div class="cloud-col-hide" style="font-size:12px;color:${f.local_synced ? "#4ade80" : "var(--text-muted)"}">${f.local_synced ? "本地已有" : "仅在云端"}</div>
                  <div class="cloud-col-hide" style="font-size:12px;color:var(--text-dim);font-variant-numeric:tabular-nums">${formatSize(f.size)}</div>
                  <div style="display:flex;gap:6px;justify-content:flex-end">
                    <button class="btn-secondary" data-cloud-play="${escapeHtml(f.id)}" style="padding:5px 11px;font-size:12px;min-height:30px">试听</button>
                    <button class="btn-secondary green" data-cloud-dl="${escapeHtml(f.id)}" style="padding:5px 11px;font-size:12px;min-height:30px">${f.local_synced ? "重新下载" : "下载"}</button>
                  </div>
                </div>`
                )
                .join("")}
            </div>`
    }
  `;

  container.querySelector("#btnCloudReload")?.addEventListener("click", async () => {
    await app.loadCloudLibrary();
    app.renderCurrentView();
    showToast("已刷新云盘列表", "ok", 1600);
  });
  container.querySelector("#btnCloudLogout")?.addEventListener("click", async () => {
    if (!confirm("确定退出当前 Google 账号吗？")) return;
    await apiRequest("/api/gdrive/logout", { method: "POST" });
    app.cloudLibrary = null;
    await app.refreshGdriveStatus();
    app.renderCurrentView();
    showToast("已退出 Google 账号", "info");
  });
  container.querySelector("#btnCloudUploadFolder")?.addEventListener("click", async () => {
    try {
      const pick = await apiRequest("/api/system/browse-folder", { method: "POST" });
      if (!pick.path) return;
      const res = await apiRequest("/api/gdrive/upload/folder", { method: "POST", body: { path: pick.path } });
      await app.refreshGdriveStatus();
      app.renderCurrentView();
      showToast(`已添加 ${res.enqueued ?? 0} 首歌曲到上传队列`, "ok", 3200);
    } catch (e) {
      showToast(e.message, "warn");
    }
  });
  container.querySelector("#btnCloudUploadPlaylist")?.addEventListener("click", () => {
    app.openUploadPlaylistToCloudModal();
  });
  container.querySelector("#btnCloudRetryQueue")?.addEventListener("click", async () => {
    await apiRequest("/api/gdrive/queue/retry", { method: "POST" });
    await app.refreshGdriveStatus();
    app.renderCurrentView();
  });
  container.querySelector("#btnCloudClearQueue")?.addEventListener("click", async () => {
    await apiRequest("/api/gdrive/queue/clear", { method: "POST" });
    await app.refreshGdriveStatus();
    app.renderCurrentView();
  });
  container.querySelectorAll("[data-cloud-folder]").forEach((btn) => {
    btn.addEventListener("click", () => {
      app.cloudFolderFilter = btn.getAttribute("data-cloud-folder") || "ALL";
      app.renderCurrentView();
    });
  });
  container.querySelector("#btnCloudDownloadMissing")?.addEventListener("click", async () => {
    const missing = visibleCloudFiles.filter((f) => !f.local_synced);
    if (!missing.length) return;
    await apiRequest("/api/gdrive/download", { method: "POST", body: { files: missing } });
    await app.refreshGdriveStatus();
    app.renderCurrentView();
    showToast(`已开始下载 ${missing.length} 首歌曲`, "ok", 3000);
  });
  container.querySelectorAll("[data-cloud-play]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const fid = btn.getAttribute("data-cloud-play");
      const target = visibleCloudFiles.find((f) => f.id === fid);
      if (target) {
        app.player.playCloudTrack(target, visibleCloudFiles);
        showToast(`正在试听：${target.title}`, "info", 2200);
      }
    });
  });
  container.querySelectorAll("[data-cloud-dl]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const fid = btn.getAttribute("data-cloud-dl");
      const target = visibleCloudFiles.find((f) => f.id === fid);
      if (!target) return;
      await apiRequest("/api/gdrive/download", { method: "POST", body: { files: [target] } });
      await app.refreshGdriveStatus();
      app.renderCurrentView();
      showToast(`已加入下载：${target.name}`, "ok", 2200);
    });
  });
}

export function renderEqualizerView(app, container) {
  const dsp = app.player.getDspState();
  const presetBtns = Object.entries(EQ_PRESETS)
    .map(
      ([k, p]) =>
        `<button class="eq-preset-chip ${dsp.preset === k ? "active" : ""}" data-eq-preset="${k}">${escapeHtml(p.name)}</button>`
    )
    .join("");

  container.innerHTML = `
    <div class="inbox-toolbar">
      <div>
        <h2 style="font-size:22px;margin-bottom:4px">均衡器</h2>
        <div style="font-size:13px;color:var(--text-dim)">选择风格预设或手动拖动滑块调音，修改即时生效并自动记住</div>
      </div>
      <div style="display:flex;align-items:center;gap:12px">
        <span style="font-size:13px;font-weight:600;color:${dsp.enabled ? "#4ade80" : "var(--text-dim)"}">${dsp.enabled ? "已开启" : "已关闭"}</span>
        <label class="switch-toggle">
          <input type="checkbox" id="chkEqMaster" ${dsp.enabled ? "checked" : ""} />
          <span class="switch-track"></span>
        </label>
        <button class="btn-secondary" id="btnEqReset">恢复默认</button>
      </div>
    </div>

    <div class="eq-stage">
      <div class="eq-preset-row">${presetBtns}</div>
      <div class="eq-curve-box">
        <canvas id="eqCurveCanvas" class="eq-curve-canvas"></canvas>
      </div>
      <div class="eq-faders-grid">
        ${EQ_FREQ_LABELS.map((lbl, i) => {
          const val = Number(dsp.bands[i] || 0);
          return `
            <div class="eq-fader-col">
              <div class="eq-db-val" id="eqVal_${i}">${val > 0 ? `+${val}` : val}dB</div>
              <div class="eq-slider-wrap">
                <input type="range" class="eq-vslider" data-eq-band="${i}" min="-12" max="12" step="0.5" value="${val}" />
              </div>
              <div class="eq-freq-lbl">${lbl}Hz</div>
            </div>`;
        }).join("")}
      </div>
    </div>

    <div class="desktop-grid-3">
      <div class="panel-card">
        <div class="panel-card-title"><span>整体音量补偿</span><span id="eqPreampLbl">${dsp.preamp > 0 ? `+${dsp.preamp}` : dsp.preamp} dB</span></div>
        <input type="range" id="eqPreampSlider" class="seek-slider" min="-12" max="12" step="0.5" value="${dsp.preamp}" style="width:100%" />
        <div style="font-size:11.5px;color:var(--text-muted);margin-top:8px">把低音拉得很高时，稍微调低这里可以避免破音</div>
      </div>
      <div class="panel-card">
        <div class="panel-card-title"><span>左右声道平衡</span><span id="eqBalLbl">${dsp.balance === 0 ? "居中" : dsp.balance < 0 ? `偏左 ${Math.round(-dsp.balance * 100)}%` : `偏右 ${Math.round(dsp.balance * 100)}%`}</span></div>
        <input type="range" id="eqBalSlider" class="seek-slider" min="-1" max="1" step="0.05" value="${dsp.balance}" style="width:100%" />
        <div style="font-size:11.5px;color:var(--text-muted);margin-top:8px">微调桌面音箱或左右耳机的声音偏移</div>
      </div>
      <div class="panel-card">
        <div class="panel-card-title"><span>防破音保护</span>
          <label class="switch-toggle">
            <input type="checkbox" id="chkEqLimiter" ${dsp.limiter ? "checked" : ""} />
            <span class="switch-track"></span>
          </label>
        </div>
        <div style="font-size:12px;color:var(--text-dim);line-height:1.6">自动压住突然过大的声音峰值，听重低音时人声更干净</div>
      </div>
    </div>
  `;

  const canvas = container.querySelector("#eqCurveCanvas");
  const redraw = () => {
    const st = app.player.getDspState();
    drawEqCurve(canvas, st.bands, st.enabled);
    const eqBadge = document.getElementById("navBadgeEq");
    if (eqBadge) eqBadge.classList.toggle("hidden", !st.enabled);
  };
  requestAnimationFrame(redraw);

  container.querySelector("#chkEqMaster")?.addEventListener("change", (e) => {
    app.player.setEqEnabled(e.currentTarget.checked);
    app.renderCurrentView();
  });
  container.querySelector("#btnEqReset")?.addEventListener("click", () => {
    app.player.setEqPreset("flat");
    app.player.setEqPreamp(0);
    app.player.setEqBalance(0);
    app.renderCurrentView();
    showToast("均衡器已恢复默认", "info", 1400);
  });
  container.querySelectorAll("[data-eq-preset]").forEach((btn) => {
    btn.addEventListener("click", () => {
      app.player.setEqPreset(btn.getAttribute("data-eq-preset"));
      app.renderCurrentView();
    });
  });
  container.querySelectorAll("[data-eq-band]").forEach((slider) => {
    slider.addEventListener("input", () => {
      const idx = Number(slider.getAttribute("data-eq-band"));
      const val = Number(slider.value);
      app.player.setEqBand(idx, val);
      const lbl = container.querySelector(`#eqVal_${idx}`);
      if (lbl) lbl.textContent = `${val > 0 ? `+${val}` : val}dB`;
      container.querySelectorAll("[data-eq-preset]").forEach((c) => c.classList.toggle("active", c.getAttribute("data-eq-preset") === "custom"));
      redraw();
    });
  });
  container.querySelector("#eqPreampSlider")?.addEventListener("input", (e) => {
    const v = Number(e.currentTarget.value);
    app.player.setEqPreamp(v);
    const lbl = container.querySelector("#eqPreampLbl");
    if (lbl) lbl.textContent = `${v > 0 ? `+${v}` : v} dB`;
    redraw();
  });
  container.querySelector("#eqBalSlider")?.addEventListener("input", (e) => {
    const v = Number(e.currentTarget.value);
    app.player.setEqBalance(v);
    const lbl = container.querySelector("#eqBalLbl");
    if (lbl) lbl.textContent = v === 0 ? "居中" : v < 0 ? `偏左 ${Math.round(-v * 100)}%` : `偏右 ${Math.round(v * 100)}%`;
  });
  container.querySelector("#chkEqLimiter")?.addEventListener("change", (e) => {
    app.player.setEqLimiter(e.currentTarget.checked);
  });
}

export function renderSyncView(app, container) {
  const info = app.serverInfo || {};
  const st = app.syncStatus || {};
  const lanIps = st.lan_ips || info.lan_ips || [];
  const pushedIds = st.pushed_track_ids || [];
  const pushedTracks = pushedIds.map((id) => app.tracks.find((t) => t.id === id)).filter(Boolean);

  container.innerHTML = `
    <div class="inbox-toolbar">
      <div>
        <h2 style="font-size:22px;margin-bottom:4px">手机互传</h2>
        <div style="font-size:13px;color:var(--text-dim)">电脑和手机连接同一个 Wi-Fi，就能直接互相传歌</div>
      </div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button class="btn-secondary" id="btnSyncRefreshNow">刷新状态</button>
        <button class="btn-secondary" id="btnSyncRunScan">刷新曲库</button>
      </div>
    </div>

    <div class="desktop-grid-2">
      <div class="panel-card">
        <div class="panel-card-title">
          <span>电脑连接地址</span>
          <span class="status-chip">局域网已就绪</span>
        </div>
        <div style="font-size:12.5px;color:var(--text-dim)">电脑名称：<b>${escapeHtml(info.hostname || st.hostname || "本机电脑")}</b></div>
        <div class="ip-hero-box">
          <div>
            <div style="font-size:11px;color:var(--text-muted);margin-bottom:2px">手机可自动搜到电脑，也可手动输入以下地址</div>
            <div class="ip-mono">${escapeHtml(info.lan_url || st.lan_url || "")}</div>
          </div>
          <button class="btn-primary" id="btnCopyLanUrl" style="padding:7px 14px;font-size:12px">复制地址</button>
        </div>
        ${lanIps.length > 1 ? `<div style="font-size:11.5px;color:var(--text-dim);margin-bottom:8px">其他可用地址：${lanIps.map((ip) => `<code style="margin-right:6px;color:#cbd5e1">${escapeHtml(ip)}</code>`).join("")}</div>` : ""}
        <div style="display:flex;align-items:center;justify-content:space-between;padding-top:10px;border-top:1px solid var(--border);gap:10px;flex-wrap:wrap">
          <div>
            <div style="font-size:13px;font-weight:600;color:#f3f4f6">传歌到手机不压缩原文件</div>
            <div style="font-size:11.5px;color:var(--text-dim)">开启后直接传输原始无损文件，保持最高音质</div>
          </div>
          <label class="switch-toggle">
            <input type="checkbox" id="chkSyncPassthrough" ${info.audiophile_passthrough ? "checked" : ""} />
            <span class="switch-track"></span>
          </label>
        </div>
      </div>

      <div class="panel-card">
        <div class="panel-card-title">
          <span>已连接的手机</span>
          <span id="syncOnlineChip" class="status-chip idle">等待手机连接</span>
        </div>
        <div id="syncClientsHost" style="min-height:110px"></div>
      </div>
    </div>

    ${
      pushedTracks.length > 0
        ? `<div class="panel-card" style="margin-bottom:16px">
            <div class="panel-card-title">
              <span>待发送到手机 (${pushedTracks.length} 首 · 手机点「一键同步」即可接收)</span>
              <button class="btn-secondary" id="btnClearPushed" style="padding:4px 10px;font-size:12px;min-height:28px">清空清单</button>
            </div>
            <div style="display:flex;flex-wrap:wrap;gap:6px">
              ${pushedTracks
                .slice(0, 20)
                .map((t) => `<span class="q-badge lossless">${escapeHtml(t.title)} - ${escapeHtml(t.artist)}</span>`)
                .join("")}
            </div>
          </div>`
        : ""
    }

    <div class="panel-card" style="margin-bottom:16px">
      <div class="panel-card-title">
        <span>传输进度与记录</span>
        <span id="syncTransferBadge" class="status-chip idle">当前空闲</span>
      </div>
      <div id="syncTransfersHost"></div>
    </div>

    <div class="qr-grid">
      <div class="qr-card">
        <div style="font-weight:700;margin-bottom:4px;color:#4ade80">1. 扫码安装手机端</div>
        ${
          info.apk_ready
            ? `<div style="font-size:12px;color:var(--text-dim)">手机浏览器扫码下载安装 (${formatSize(info.apk_size)})</div>
               <img src="${info.apk_qr}" alt="APK QR" />
               <a class="btn-primary" href="/api/apk/download" style="text-decoration:none;margin-top:4px">下载手机安装包</a>`
            : `<div style="font-size:12px;color:var(--gold);padding:24px 0">安装包尚未就绪</div>`
        }
      </div>
      <div class="qr-card">
        <div style="font-weight:700;margin-bottom:4px">2. 手机扫码配对</div>
        <div style="font-size:12px;color:var(--text-dim)">在手机端打开「导入与同步」，点击自动发现或扫描此码</div>
        <img src="${info.lan_qr}" alt="Sync QR" />
        <div class="qr-url">${escapeHtml(info.lan_url || "")}</div>
      </div>
    </div>
  `;

  container.querySelector("#btnSyncRefreshNow")?.addEventListener("click", async () => {
    await app._refreshSyncStatusQuiet();
    showToast("已刷新连接状态", "info", 1400);
  });
  container.querySelector("#btnSyncRunScan")?.addEventListener("click", () => app.runScan(true));
  container.querySelector("#btnCopyLanUrl")?.addEventListener("click", async () => {
    const ok = await copyTextSafe(info.lan_url || "");
    showToast(ok ? `已复制：${info.lan_url}` : "复制失败", ok ? "ok" : "warn");
  });
  container.querySelector("#btnClearPushed")?.addEventListener("click", async () => {
    await apiRequest("/api/sync/push-tracks", { method: "DELETE" });
    await app._refreshSyncStatusQuiet();
    app.renderCurrentView();
  });
  container.querySelector("#chkSyncPassthrough")?.addEventListener("change", async (ev) => {
    const chk = ev.currentTarget;
    try {
      const res = await apiRequest("/api/system/settings", { method: "PATCH", body: { audiophile_passthrough: !!chk.checked } });
      if (app.serverInfo) app.serverInfo.audiophile_passthrough = !!res.audiophile_passthrough;
      showToast(res.audiophile_passthrough ? "已开启：传歌保留无损原文件" : "已关闭原文件直传", "ok");
    } catch (e) {
      chk.checked = !chk.checked;
      showToast(e.message, "warn");
    }
  });
  app._patchSyncDynamicRegions();
}

export async function renderSettingsView(app, container) {
  const info = app.serverInfo || {};
  const gd = app.gdriveStatus || info.gdrive_oauth || {};
  const extras = info.extra_music_dirs || [];
  const { supported: sinkSupported, devices } = await app.player.listAudioOutputDevices();

  const curStyleObj = UI_STYLE_PRESETS.find((s) => s.id === (app.uiStyle || "apple")) || UI_STYLE_PRESETS[0];
  const curLang = getLang();

  container.innerHTML = `
    <div style="max-width:860px">
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">设置</h2>
          <div style="font-size:13px;color:var(--text-dim)">云韵音乐桌面版 v${escapeHtml(info.version || "2.0.0-p3.3")}</div>
        </div>
      </div>

      <!-- Group 1: 外观与播放 -->
      <div class="setting-group-card">
        <div class="setting-group-head">外观与播放</div>

        <div class="setting-row">
          <div>
            <div class="setting-title">语言 / Language</div>
            <div class="setting-desc">切换界面显示语言（中文 / English），切换后立即生效</div>
          </div>
          <div style="display:flex;gap:6px;flex-shrink:0">
            <button type="button" class="${curLang === "zh" ? "btn-primary" : "btn-secondary"}" id="btnSetLangZh" style="min-height:32px;padding:5px 14px;font-size:12.5px" data-no-i18n>中文</button>
            <button type="button" class="${curLang === "en" ? "btn-primary" : "btn-secondary"}" id="btnSetLangEn" style="min-height:32px;padding:5px 14px;font-size:12.5px" data-no-i18n>English</button>
          </div>
        </div>

        <div class="setting-row">
          <div>
            <div class="setting-title">外观与界面风格</div>
            <div class="setting-desc">当前使用「${escapeHtml(curStyleObj.name)}」，可切换风格、主题色、背景图与播放页样式</div>
          </div>
          <button class="btn-secondary" id="btnSetGoAppearance">前往自定义</button>
        </div>

        <div class="setting-row">
          <div style="flex:1;min-width:0">
            <div class="setting-title">播放设备</div>
            <div class="setting-desc">${sinkSupported ? "选择输出声音的耳机、音箱或外接声卡，切换立即生效" : "当前跟随 Windows 系统默认声音设备"}</div>
          </div>
          <select id="setAudioSink" ${sinkSupported ? "" : "disabled"} style="max-width:240px;background:rgba(0,0,0,0.35);border:1px solid var(--border-strong);border-radius:9px;padding:7px 11px;font-size:12.5px">
            ${devices.map((d) => `<option value="${escapeHtml(d.deviceId)}" ${d.deviceId === app.player.audioSinkId ? "selected" : ""}>${escapeHtml(d.label)}</option>`).join("")}
          </select>
        </div>

        <div class="setting-row">
          <div>
            <div class="setting-title">关闭或最小化窗口时留在托盘</div>
            <div class="setting-desc">收起到右下角托盘后继续后台播歌，右键托盘图标可随时切歌或退出</div>
          </div>
          <label class="switch-toggle"><input type="checkbox" id="setMinToTray" ${info.minimize_to_tray !== false ? "checked" : ""} /><span class="switch-track"></span></label>
        </div>

        <div class="setting-row">
          <div>
            <div class="setting-title">在列表显示简洁音质标</div>
            <div class="setting-desc">开启后在每首歌名旁常驻显示 FLAC / Hi-Res 小标签（发烧专业模式下自动展示完整参数）</div>
          </div>
          <label class="switch-toggle"><input type="checkbox" id="setShowQualityBadge" ${app.showQualityBadge ? "checked" : ""} /><span class="switch-track"></span></label>
        </div>
      </div>

      <!-- Group 2: 云盘与传歌 -->
      <div class="setting-group-card">
        <div class="setting-group-head">云盘与传歌</div>

        <div class="setting-row">
          <div style="min-width:0">
            <div class="setting-title">Google 云盘账号</div>
            <div class="setting-desc">
              ${
                gd.authorized
                  ? `已登录：<b style="color:#4ade80">${escapeHtml(gd.account_email || gd.account_name || "Google 账号")}</b>`
                  : "未登录，登录后可与手机双向同步云端歌曲"
              }
            </div>
          </div>
          <div style="display:flex;gap:8px;flex-shrink:0">
            <button class="btn-primary" id="btnSetGoCloud">${gd.authorized ? "管理" : "连接账号"}</button>
            ${gd.authorized ? `<button class="btn-secondary danger" id="btnSetCloudLogout">退出</button>` : ""}
          </div>
        </div>

        <div class="setting-row">
          <div>
            <div class="setting-title">传歌到手机不压缩原文件</div>
            <div class="setting-desc">把无损音乐传给手机时保持原始文件，不重新压缩</div>
          </div>
          <label class="switch-toggle"><input type="checkbox" id="setPassthrough" ${info.audiophile_passthrough ? "checked" : ""} /><span class="switch-track"></span></label>
        </div>
      </div>

      <!-- Group 3: 曲库整理（默认折叠） -->
      <details class="setting-collapse">
        <summary class="setting-collapse-summary">
          <span>曲库整理</span>
          <span class="collapse-arrow">▼</span>
        </summary>
        <div class="setting-collapse-body">
          <div class="setting-row">
            <div>
              <div class="setting-title">刷新曲库</div>
              <div class="setting-desc">重新检查音乐文件夹，导入新增歌曲并移除已删除的记录</div>
            </div>
            <button class="btn-secondary" id="btnSetQuickScan">刷新曲库</button>
          </div>

          <div class="setting-row">
            <div>
              <div class="setting-title">自动补全缺失封面与歌词</div>
              <div class="setting-desc">联网为缺少封面或歌词的歌曲自动匹配</div>
            </div>
            <button class="btn-secondary" id="btnSetBatchMatch">开始补全</button>
          </div>

          <div class="setting-row">
            <div>
              <div class="setting-title">重新整理老歌曲的专辑与音质信息</div>
              <div class="setting-desc">为早期导入的歌曲补齐年份、流派与音质参数</div>
            </div>
            <button class="btn-secondary" id="btnBackfillSpecs">立即整理</button>
          </div>

          <div class="setting-row">
            <div>
              <div class="setting-title">打开软件时自动刷新曲库</div>
              <div class="setting-desc">启动后在后台悄悄检查是否有新放入的歌曲</div>
            </div>
            <label class="switch-toggle"><input type="checkbox" id="setAutoScan" ${info.auto_scan_on_start !== false ? "checked" : ""} /><span class="switch-track"></span></label>
          </div>

          <div class="setting-row">
            <div style="min-width:0">
              <div class="setting-title">音乐文件夹</div>
              <div class="setting-desc" style="word-break:break-all">${escapeHtml(info.library_dir || "Library")}</div>
            </div>
            <div style="display:flex;gap:8px;flex-shrink:0">
              ${info.is_local_client ? `<button class="btn-secondary" id="btnSetAddDir">添加文件夹</button>` : ""}
              <button class="btn-secondary" id="btnSetOpenLib">打开文件夹</button>
            </div>
          </div>

          ${
            info.gdrive_dir || extras.length
              ? `<div style="padding:10px 0 4px;display:flex;flex-direction:column;gap:6px">
                  ${
                    info.gdrive_dir
                      ? `<div class="inbox-item" style="cursor:default;justify-content:space-between;background:rgba(255,255,255,0.03);margin:0">
                          <div style="min-width:0"><div style="font-size:13px;font-weight:600">Google 云盘本地同步目录</div><div style="font-size:11.5px;color:var(--text-dim);word-break:break-all">${escapeHtml(info.gdrive_dir)}</div></div>
                          <span class="tag-mini lrc">自动同步</span>
                        </div>`
                      : ""
                  }
                  ${extras
                    .map(
                      (d) => `
                    <div class="inbox-item" style="cursor:default;justify-content:space-between;background:rgba(255,255,255,0.03);margin:0">
                      <div style="min-width:0"><div style="font-size:13px;font-weight:600">已关联的音乐文件夹</div><div style="font-size:11.5px;color:var(--text-dim);word-break:break-all">${escapeHtml(d)}</div></div>
                      <button class="btn-secondary danger" data-set-del-dir="${escapeHtml(d)}" style="padding:5px 10px;font-size:12px;min-height:30px">移除</button>
                    </div>`
                    )
                    .join("")}
                </div>`
              : ""
          }

          ${
            info.is_local_client
              ? `<div class="setting-row">
                  <div>
                    <div class="setting-title">桌面快捷方式</div>
                    <div class="setting-desc">在电脑桌面生成一个图标，方便随时双击打开</div>
                  </div>
                  <button class="btn-secondary" id="btnSetCreateShortcut">创建图标</button>
                </div>`
              : ""
          }
        </div>
      </details>

      <!-- Shortcuts (compact & collapsible) -->
      <details class="setting-collapse">
        <summary class="setting-collapse-summary">
          <span>常用快捷键</span>
          <span class="collapse-arrow">▼</span>
        </summary>
        <div class="setting-collapse-body" style="padding-top:14px">
          <div class="kbd-grid">
            <div class="kbd-item"><span>播放 / 暂停</span><kbd>Space</kbd></div>
            <div class="kbd-item"><span>上一首 / 下一首</span><span><kbd>Ctrl</kbd> + <kbd>← / →</kbd></span></div>
            <div class="kbd-item"><span>快退 / 快进 5 秒</span><kbd>← / →</kbd></div>
            <div class="kbd-item"><span>调高 / 调低音量</span><kbd>↑ / ↓</kbd></div>
            <div class="kbd-item"><span>静音</span><kbd>M</kbd></div>
            <div class="kbd-item"><span>切换播放模式</span><kbd>S</kbd></div>
            <div class="kbd-item"><span>展开 / 收起播放页</span><kbd>L</kbd></div>
            <div class="kbd-item"><span>搜索歌曲</span><span><kbd>Ctrl</kbd> + <kbd>F</kbd></span></div>
            <div class="kbd-item"><span>键盘 / 耳机媒体键</span><kbd>直接支持</kbd></div>
          </div>
        </div>
      </details>
    </div>
  `;

  container.querySelector("#btnSetLangZh")?.addEventListener("click", () => app.setLanguage("zh"));
  container.querySelector("#btnSetLangEn")?.addEventListener("click", () => app.setLanguage("en"));
  container.querySelector("#btnSetGoAppearance")?.addEventListener("click", () => app.navigate("appearance"));
  container.querySelector("#btnSetGoCloud")?.addEventListener("click", () => app.navigate("cloud"));
  container.querySelector("#btnSetCloudLogout")?.addEventListener("click", async () => {
    if (!confirm("确定退出当前 Google 账号吗？")) return;
    await apiRequest("/api/gdrive/logout", { method: "POST" });
    app.cloudLibrary = null;
    await app.refreshGdriveStatus();
    app.renderCurrentView();
    showToast("已退出 Google 账号", "info");
  });
  container.querySelector("#setAudioSink")?.addEventListener("change", async (e) => {
    try {
      const res = await app.player.setAudioOutputDevice(e.currentTarget.value);
      showToast(`已切换播放设备：${res.label}`, "ok", 2200);
      app.renderCurrentView();
    } catch (err) {
      showToast(`切换失败：${err.message}`, "warn");
    }
  });
  const patchSetting = async (payload, okMsg) => {
    try {
      const res = await apiRequest("/api/system/settings", { method: "PATCH", body: payload });
      if (app.serverInfo) Object.assign(app.serverInfo, res);
      showToast(okMsg, "ok", 2000);
    } catch (e) {
      showToast(e.message, "warn");
    }
  };
  container.querySelector("#setMinToTray")?.addEventListener("change", (e) =>
    patchSetting({ minimize_to_tray: !!e.currentTarget.checked }, e.currentTarget.checked ? "已开启最小化到托盘" : "已关闭最小化到托盘")
  );
  container.querySelector("#setShowQualityBadge")?.addEventListener("change", (e) => {
    app.updateAppearance({ showQualityBadge: !!e.currentTarget.checked });
    showToast(e.currentTarget.checked ? "已在列表常驻显示音质标签" : "已隐藏列表音质标签（悬停仍可见）", "ok", 2000);
  });
  container.querySelector("#setAutoScan")?.addEventListener("change", (e) =>
    patchSetting({ auto_scan_on_start: !!e.currentTarget.checked }, e.currentTarget.checked ? "已开启启动自动刷新曲库" : "已关闭启动自动刷新")
  );
  container.querySelector("#setPassthrough")?.addEventListener("change", (e) =>
    patchSetting({ audiophile_passthrough: !!e.currentTarget.checked }, e.currentTarget.checked ? "传歌时将保留无损原文件" : "已关闭原文件直传")
  );
  container.querySelector("#btnSetQuickScan")?.addEventListener("click", () => app.runScan(true));
  container.querySelector("#btnSetBatchMatch")?.addEventListener("click", async (e) => {
    const btn = e.currentTarget;
    btn.disabled = true;
    btn.textContent = "补全中...";
    try {
      const res = await apiRequest("/api/library/batch-match", { method: "POST" });
      await app.refreshAll();
      showToast(`补全完成：新增 ${res.lyrics_matched} 首歌词、${res.covers_matched} 张封面`, "ok", 3200);
    } catch (err) {
      showToast(err.message, "warn");
    } finally {
      btn.disabled = false;
      btn.textContent = "开始补全";
    }
  });
  container.querySelector("#btnBackfillSpecs")?.addEventListener("click", async (e) => {
    const btn = e.currentTarget;
    btn.disabled = true;
    btn.textContent = "整理中...";
    try {
      const res = await apiRequest("/api/system/backfill-specs", { method: "POST" });
      await app.refreshAll();
      showToast(`已整理 ${res.filled ?? 0} 首歌曲的专辑与音质信息`, "ok", 2800);
    } catch (err) {
      showToast(err.message, "warn");
    } finally {
      btn.disabled = false;
      btn.textContent = "立即整理";
    }
  });
  container.querySelector("#btnSetCreateShortcut")?.addEventListener("click", async () => {
    const res = await apiRequest("/api/system/create-shortcut", { method: "POST" });
    showToast(res.ok ? "已在桌面创建「云韵音乐」图标" : "创建失败", res.ok ? "ok" : "warn");
  });
  container.querySelector("#btnSetOpenLib")?.addEventListener("click", () => apiRequest("/api/system/open-folder", { method: "POST" }).catch(() => {}));
  container.querySelector("#btnSetAddDir")?.addEventListener("click", () => app.openImportFolderWorkflow());
  container.querySelectorAll("[data-set-del-dir]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const d = btn.getAttribute("data-set-del-dir");
      await apiRequest(`/api/library/folders?path=${encodeURIComponent(d)}`, { method: "DELETE" });
      await app.refreshAll();
      app.renderCurrentView();
      showToast("已移除该文件夹（电脑上的原文件未被删除）", "info");
    });
  });
  if (isEn()) translateSubtree(container);
}

export function renderAppearanceView(app, container) {
  const curStyle = app.uiStyle || "apple";
  const curPreset = app.themePreset || "red";
  const autoCover = Boolean(app.themeAutoCover);
  const bgMode = app.bgMode || "glow";
  const bgDim = Math.round((Number(app.bgDim ?? 0.72)) * 100);
  const bgBlur = Math.round(Number(app.bgBlur ?? 10));
  const coverStyle = app._coverStyle || "square";

  container.innerHTML = `
    <div class="appearance-section">
      <div class="inbox-toolbar">
        <div>
          <h2 style="font-size:22px;margin-bottom:4px">外观与个性化</h2>
          <div style="font-size:13px;color:var(--text-dim)">三套整体风格与手机端同步，支持自定义主题色、背景图和播放页样式</div>
        </div>
      </div>

      <!-- 0. 整体界面风格（三套一键切换） -->
      <div class="setting-group-card">
        <div class="setting-group-head">界面风格预设</div>
        <div class="mode-grid-3" style="margin-bottom:0">
          ${UI_STYLE_PRESETS.map(
            (st) => `
            <button type="button" class="mode-card ${curStyle === st.id ? "active" : ""}" data-ui-style="${st.id}">
              <div class="mode-preview" style="background:${
                st.id === "apple"
                  ? "radial-gradient(circle at 24% 24%, color-mix(in srgb, var(--accent) 42%, #0c0e16), #090a0e 76%)"
                  : st.id === "spotify"
                    ? "linear-gradient(90deg, #000000 0 28%, #121212 28% 100%)"
                    : "linear-gradient(135deg, #101420, #080a0f)"
              }">
                ${
                  st.id === "audiophile"
                    ? `<span style="font-size:10.5px;font-weight:700;padding:2px 8px;border-radius:5px;border:1px solid rgba(234,179,8,0.4);color:#e5c66b;background:rgba(234,179,8,0.1)">24bit / 192kHz</span>`
                    : `<div style="width:54%;height:6px;border-radius:99px;background:rgba(255,255,255,${st.id === "apple" ? "0.24" : "0.14"})"></div>`
                }
              </div>
              <div class="mode-card-title">${st.name}<span class="style-rec-tag">${st.badge}</span></div>
              <div class="mode-card-desc">${st.desc}</div>
            </button>`
          ).join("")}
        </div>
      </div>

      <!-- 1. 主题强调色 -->
      <div class="setting-group-card">
        <div class="setting-group-head">主题强调色</div>
        <div class="swatch-grid">
          ${THEME_PRESETS.map(
            (p) => `
            <button type="button" class="swatch-card ${!autoCover && curPreset === p.id ? "active" : ""}" data-theme-preset="${p.id}">
              <span class="swatch-dot" style="background:linear-gradient(135deg, ${p.color2}, ${p.color})"></span>
              <div>
                <div class="swatch-name">${p.name}</div>
                <div class="swatch-sub">${p.sub}</div>
              </div>
            </button>`
          ).join("")}
        </div>

        <div class="setting-row" style="padding-bottom:0">
          <div>
            <div class="setting-title">跟随当前封面自动取色</div>
            <div class="setting-desc">切换歌曲时，自动提取专辑封面主色调作为界面高亮色</div>
          </div>
          <label class="switch-toggle">
            <input type="checkbox" id="chkThemeAutoCover" ${autoCover ? "checked" : ""} />
            <span class="switch-track"></span>
          </label>
        </div>
      </div>

      <!-- 2. 背景氛围 -->
      <div class="setting-group-card">
        <div class="setting-group-head">背景氛围</div>
        <div class="mode-grid-3">
          <button type="button" class="mode-card ${bgMode === "pure" ? "active" : ""}" data-bg-mode="pure">
            <div class="mode-preview" style="background:#090a0e">
              <div style="width:48%;height:6px;border-radius:99px;background:rgba(255,255,255,0.12)"></div>
            </div>
            <div class="mode-card-title">纯粹暗黑</div>
            <div class="mode-card-desc">沉静极简，最护眼也最省电</div>
          </button>

          <button type="button" class="mode-card ${bgMode === "glow" ? "active" : ""}" data-bg-mode="glow">
            <div class="mode-preview" style="background:radial-gradient(circle at 25% 25%, color-mix(in srgb, var(--accent) 45%, #090a0e), #090a0e 75%)">
              <div style="width:48%;height:6px;border-radius:99px;background:rgba(255,255,255,0.22)"></div>
            </div>
            <div class="mode-card-title">封面微光渐变</div>
            <div class="mode-card-desc">随正在播放的歌曲透出柔和氛围光</div>
          </button>

          <button type="button" class="mode-card ${bgMode === "custom" ? "active" : ""}" data-bg-mode="custom">
            <div class="mode-preview" style="background:${app.hasCustomBg ? `url('/api/desktop/custom-bg?t=${app._customBgRev || 1}') center/cover` : `linear-gradient(135deg, #1e2436, #0f1320)`}">
              ${!app.hasCustomBg ? `<span style="font-size:12px;color:var(--text-dim)">选择本地图片</span>` : ""}
            </div>
            <div class="mode-card-title">自定义本地背景图</div>
            <div class="mode-card-desc">用自己喜欢的壁纸，可调暗度与模糊度</div>
          </button>
        </div>

        <div class="custom-bg-controls ${bgMode === "custom" ? "" : "hidden"}" id="customBgControls">
          <div style="display:flex;align-items:center;justify-content:space-between;gap:10px;flex-wrap:wrap">
            <div style="font-size:13px;color:var(--text-dim)">
              ${app.hasCustomBg ? "已设置自定义背景图，可随时更换或微调遮罩效果" : "请先选择一张本地图片（支持 JPG / PNG / WebP）"}
            </div>
            <div style="display:flex;gap:8px">
              <button type="button" class="btn-primary" id="btnPickCustomBg">选择本地图片</button>
              ${app.hasCustomBg ? `<button type="button" class="btn-secondary danger" id="btnClearCustomBg">清除背景图</button>` : ""}
              <input type="file" id="customBgInput" accept="image/*" class="hidden" />
            </div>
          </div>

          <div class="slider-row">
            <span class="slider-row-lbl">背景暗度</span>
            <input type="range" id="bgDimSlider" class="seek-slider" min="35" max="92" step="1" value="${bgDim}" />
            <span class="slider-row-val" id="bgDimVal">${bgDim}%</span>
          </div>

          <div class="slider-row">
            <span class="slider-row-lbl">背景模糊度</span>
            <input type="range" id="bgBlurSlider" class="seek-slider" min="0" max="24" step="1" value="${bgBlur}" />
            <span class="slider-row-val" id="bgBlurVal">${bgBlur}px</span>
          </div>
        </div>
      </div>

      <!-- 3. 播放页风格 -->
      <div class="setting-group-card">
        <div class="setting-group-head">播放页风格</div>
        <div class="mode-grid-3" style="margin-bottom:0">
          <button type="button" class="mode-card ${coverStyle === "square" ? "active" : ""}" data-cover-style="square">
            <div class="mode-preview" style="background:#11131b;gap:14px">
              <div style="width:36px;height:36px;border-radius:8px;background:color-mix(in srgb, var(--accent) 45%, #232634)"></div>
              <div style="display:flex;flex-direction:column;gap:5px;width:44%">
                <div style="height:5px;border-radius:99px;background:rgba(255,255,255,0.2)"></div>
                <div style="height:6px;border-radius:99px;background:#fff;width:85%"></div>
                <div style="height:5px;border-radius:99px;background:rgba(255,255,255,0.2);width:70%"></div>
              </div>
            </div>
            <div class="mode-card-title">大气方形封面</div>
            <div class="mode-card-desc">左侧高清大图封面，右侧居中滚动歌词</div>
          </button>

          <button type="button" class="mode-card ${coverStyle === "vinyl" ? "active" : ""}" data-cover-style="vinyl">
            <div class="mode-preview" style="background:#11131b;gap:14px">
              <div style="width:38px;height:38px;border-radius:50%;background:radial-gradient(circle, var(--accent) 0 32%, #181a22 34% 100%);border:2px solid rgba(255,255,255,0.16)"></div>
              <div style="display:flex;flex-direction:column;gap:5px;width:44%">
                <div style="height:5px;border-radius:99px;background:rgba(255,255,255,0.2)"></div>
                <div style="height:6px;border-radius:99px;background:#fff;width:85%"></div>
                <div style="height:5px;border-radius:99px;background:rgba(255,255,255,0.2);width:70%"></div>
              </div>
            </div>
            <div class="mode-card-title">经典黑胶唱片</div>
            <div class="mode-card-desc">旋转黑胶唱片与唱臂动画，仪式感拉满</div>
          </button>

          <button type="button" class="mode-card ${coverStyle === "lyrics_focus" ? "active" : ""}" data-cover-style="lyrics_focus">
            <div class="mode-preview" style="background:#11131b;flex-direction:column;gap:6px">
              <div style="width:52%;height:5px;border-radius:99px;background:rgba(255,255,255,0.22)"></div>
              <div style="width:72%;height:8px;border-radius:99px;background:#fff"></div>
              <div style="width:58%;height:5px;border-radius:99px;background:rgba(255,255,255,0.22)"></div>
            </div>
            <div class="mode-card-title">大字歌词优先</div>
            <div class="mode-card-desc">隐藏封面，居中大字专注欣赏每一句歌词</div>
          </button>
        </div>
      </div>
    </div>
  `;

  // Sync slider gradient fills
  const dimSlider = container.querySelector("#bgDimSlider");
  const blurSlider = container.querySelector("#bgBlurSlider");
  if (dimSlider) setSliderFill(dimSlider, ((bgDim - 35) / (92 - 35)) * 100);
  if (blurSlider) setSliderFill(blurSlider, (bgBlur / 24) * 100);

  // UI style preset clicks (Apple Music / Spotify / Audiophile Pro)
  container.querySelectorAll("[data-ui-style]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const styleId = btn.getAttribute("data-ui-style");
      const patch = { uiStyle: styleId };
      if (app.bgMode !== "custom") {
        patch.bgMode = styleId === "apple" ? "glow" : "pure";
      }
      app.updateAppearance(patch);
      app.renderCurrentView();
      const found = UI_STYLE_PRESETS.find((x) => x.id === styleId);
      showToast(`已切换为「${found?.name || styleId}」风格`, "ok", 1800);
    });
  });

  // Accent preset clicks
  container.querySelectorAll("[data-theme-preset]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const preset = btn.getAttribute("data-theme-preset");
      app.updateAppearance({ themePreset: preset, themeAutoCover: false });
      app.renderCurrentView();
    });
  });

  // Auto-cover accent toggle
  container.querySelector("#chkThemeAutoCover")?.addEventListener("change", (e) => {
    app.updateAppearance({ themeAutoCover: !!e.currentTarget.checked });
    app.renderCurrentView();
    showToast(e.currentTarget.checked ? "已开启：跟随当前封面自动取色" : "已恢复为预设主题色", "ok", 1800);
  });

  // Background mode selection
  container.querySelectorAll("[data-bg-mode]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const mode = btn.getAttribute("data-bg-mode");
      app.updateAppearance({ bgMode: mode });
      app.renderCurrentView();
      if (mode === "custom" && !app.hasCustomBg) {
        container.querySelector("#customBgInput")?.click();
      }
    });
  });

  // Pick local custom background image
  const bgFileInput = container.querySelector("#customBgInput");
  container.querySelector("#btnPickCustomBg")?.addEventListener("click", () => bgFileInput?.click());
  bgFileInput?.addEventListener("change", async (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const fd = new FormData();
    fd.append("file", file);
    try {
      await apiRequest("/api/desktop/custom-bg", { method: "POST", body: fd });
      app.hasCustomBg = true;
      app._customBgRev = Date.now();
      app.updateAppearance({ bgMode: "custom" });
      app.renderCurrentView();
      showToast("已更换自定义背景图", "ok", 2000);
    } catch (err) {
      showToast(`设置背景图失败：${err.message}`, "warn");
    }
  });

  container.querySelector("#btnClearCustomBg")?.addEventListener("click", async () => {
    await apiRequest("/api/desktop/custom-bg", { method: "DELETE" });
    app.hasCustomBg = false;
    app.updateAppearance({ bgMode: "pure" });
    app.renderCurrentView();
    showToast("已清除自定义背景图", "info", 1800);
  });

  // Live dim & blur sliders
  dimSlider?.addEventListener("input", (e) => {
    const val = Number(e.currentTarget.value);
    setSliderFill(dimSlider, ((val - 35) / (92 - 35)) * 100);
    const lbl = container.querySelector("#bgDimVal");
    if (lbl) lbl.textContent = `${val}%`;
    app.updateAppearance({ bgDim: Math.round(val) / 100 }, false);
  });
  dimSlider?.addEventListener("change", (e) => {
    const val = Number(e.currentTarget.value);
    app.updateAppearance({ bgDim: Math.round(val) / 100 }, true);
  });

  blurSlider?.addEventListener("input", (e) => {
    const val = Number(e.currentTarget.value);
    setSliderFill(blurSlider, (val / 24) * 100);
    const lbl = container.querySelector("#bgBlurVal");
    if (lbl) lbl.textContent = `${val}px`;
    app.updateAppearance({ bgBlur: val }, false);
  });
  blurSlider?.addEventListener("change", (e) => {
    const val = Number(e.currentTarget.value);
    app.updateAppearance({ bgBlur: val }, true);
  });

  // Immersive player style cards
  container.querySelectorAll("[data-cover-style]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const style = btn.getAttribute("data-cover-style");
      app._applyCoverStyle(style, true);
      app.renderCurrentView();
      const names = { square: "大气方形封面", vinyl: "经典黑胶唱片", lyrics_focus: "大字歌词优先" };
      showToast(`播放页已切换为「${names[style] || style}」`, "ok", 1800);
    });
  });
}
