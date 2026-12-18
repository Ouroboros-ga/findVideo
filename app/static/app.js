const PLATFORM_REGEX = /(https?:\/\/[^\s"'<>]+(?:x\.com|twitter\.com|t\.co|youtube\.com|youtu\.be|bilibili\.com|b23\.tv|douyin\.com|iesdouyin\.com|xiaohongshu\.com|xhslink\.com)[^\s"'<>]*)/i;
const HISTORY_KEY = "findvideo_parse_history_v1";

const el = {
  authGate: document.getElementById("authGate"),
  workbench: document.getElementById("workbench"),
  loginForm: document.getElementById("loginForm"),
  passwordInput: document.getElementById("passwordInput"),
  togglePasswordBtn: document.getElementById("togglePasswordBtn"),
  authError: document.getElementById("authError"),
  logoutBtn: document.getElementById("logoutBtn"),

  clipboardBanner: document.getElementById("clipboardBanner"),
  clipboardPlatformTag: document.getElementById("clipboardPlatformTag"),
  clipboardPreviewText: document.getElementById("clipboardPreviewText"),
  parseClipboardBannerBtn: document.getElementById("parseClipboardBannerBtn"),
  dismissClipboardBtn: document.getElementById("dismissClipboardBtn"),

  parseForm: document.getElementById("parseForm"),
  urlInput: document.getElementById("urlInput"),
  pasteAndParseBtn: document.getElementById("pasteAndParseBtn"),
  clearInputBtn: document.getElementById("clearInputBtn"),
  parseSubmitBtn: document.getElementById("parseSubmitBtn"),
  parseStatus: document.getElementById("parseStatus"),

  resultSection: document.getElementById("resultSection"),
  resPlatformBadge: document.getElementById("resPlatformBadge"),
  resKindBadge: document.getElementById("resKindBadge"),
  resTitle: document.getElementById("resTitle"),
  resAuthor: document.getElementById("resAuthor"),
  resNotice: document.getElementById("resNotice"),
  resSourceLink: document.getElementById("resSourceLink"),

  audioBlock: document.getElementById("audioBlock"),
  audioList: document.getElementById("audioList"),
  videoBlock: document.getElementById("videoBlock"),
  videoList: document.getElementById("videoList"),
  imageBlock: document.getElementById("imageBlock"),
  imageCountHint: document.getElementById("imageCountHint"),
  imageGrid: document.getElementById("imageGrid"),
  selectAllImagesBtn: document.getElementById("selectAllImagesBtn"),
  deselectAllImagesBtn: document.getElementById("deselectAllImagesBtn"),

  batchBar: document.getElementById("batchBar"),
  batchCountText: document.getElementById("batchCountText"),
  batchClearBtn: document.getElementById("batchClearBtn"),
  batchZipBtn: document.getElementById("batchZipBtn"),

  historyList: document.getElementById("historyList"),
  clearHistoryBtn: document.getElementById("clearHistoryBtn"),

  lightboxDialog: document.getElementById("lightboxDialog"),
  lightboxTitle: document.getElementById("lightboxTitle"),
  lightboxImg: document.getElementById("lightboxImg"),
  lightboxCaption: document.getElementById("lightboxCaption"),
  lightboxDownloadLink: document.getElementById("lightboxDownloadLink"),
  lightboxPrevBtn: document.getElementById("lightboxPrevBtn"),
  lightboxNextBtn: document.getElementById("lightboxNextBtn"),
  closeLightboxBtn: document.getElementById("closeLightboxBtn"),

  openSettingsBtn: document.getElementById("openSettingsBtn"),
  settingsDialog: document.getElementById("settingsDialog"),
  settingsForm: document.getElementById("settingsForm"),
  closeSettingsBtn: document.getElementById("closeSettingsBtn"),
  cancelSettingsBtn: document.getElementById("cancelSettingsBtn"),
  proxyUrlInput: document.getElementById("proxyUrlInput"),
  xCookieInput: document.getElementById("xCookieInput"),
  biliCookieInput: document.getElementById("biliCookieInput"),
  douyinCookieInput: document.getElementById("douyinCookieInput"),
  xhsCookieInput: document.getElementById("xhsCookieInput"),
  douyinApiUrlInput: document.getElementById("douyinApiUrlInput"),
  xhsApiUrlInput: document.getElementById("xhsApiUrlInput"),
  xCookieBadge: document.getElementById("xCookieBadge"),
  biliCookieBadge: document.getElementById("biliCookieBadge"),
  douyinCookieBadge: document.getElementById("douyinCookieBadge"),
  xhsCookieBadge: document.getElementById("xhsCookieBadge"),
  settingsStatus: document.getElementById("settingsStatus"),
};

const state = {
  currentResult: null,
  selectedTokens: new Set(),
  lightboxIndex: 0,
  lastDetectedClipboard: "",
  dismissedClipboard: "",
};

function setupDialogLightDismissFallback(dialog) {
  if (!("closedBy" in HTMLDialogElement.prototype)) {
    dialog.addEventListener("click", (event) => {
      if (event.target !== dialog) return;
      const rect = dialog.getBoundingClientRect();
      const inside =
        rect.top <= event.clientY &&
        event.clientY <= rect.top + rect.height &&
        rect.left <= event.clientX &&
        event.clientX <= rect.left + rect.width;
      if (!inside) {
        dialog.close();
      }
    });
  }
}

setupDialogLightDismissFallback(el.lightboxDialog);
setupDialogLightDismissFallback(el.settingsDialog);

function detectPlatformLabel(url) {
  const lower = url.toLowerCase();
  if (lower.includes("x.com") || lower.includes("twitter.com") || lower.includes("t.co")) return "X (Twitter)";
  if (lower.includes("youtube.com") || lower.includes("youtu.be")) return "YouTube";
  if (lower.includes("bilibili.com") || lower.includes("b23.tv")) return "哔哩哔哩";
  if (lower.includes("douyin.com")) return "抖音";
  if (lower.includes("xiaohongshu.com") || lower.includes("xhslink.com")) return "小红书";
  return "媒体链接";
}

function setStatus(node, message, kind = "info") {
  if (!message) {
    node.hidden = true;
    node.textContent = "";
    node.className = "status-bar";
    return;
  }
  node.hidden = false;
  node.textContent = message;
  node.className = `status-bar ${kind}`;
}

async function apiJson(url, options = {}) {
  const resp = await fetch(url, {
    credentials: "same-origin",
    headers: { "Content-Type": "application/json", ...(options.headers || {}) },
    ...options,
  });
  if (resp.status === 401) {
    showAuthGate();
    throw new Error("登录状态已失效，请重新验证密码。");
  }
  const data = await resp.json().catch(() => ({}));
  if (!resp.ok) {
    throw new Error(data.detail || `请求失败（HTTP ${resp.status}）`);
  }
  return data;
}

function showAuthGate() {
  el.authGate.hidden = false;
  el.workbench.hidden = true;
}

function showWorkbench() {
  el.authGate.hidden = true;
  el.workbench.hidden = false;
  renderHistory();
  checkClipboardSilently();
}

async function checkAuthOnBoot() {
  try {
    const res = await fetch("/api/auth/status", { credentials: "same-origin" });
    const data = await res.json();
    if (data.authenticated) {
      showWorkbench();
    } else {
      showAuthGate();
    }
  } catch {
    showAuthGate();
  }
}

el.togglePasswordBtn.addEventListener("click", () => {
  const showing = el.passwordInput.type === "text";
  el.passwordInput.type = showing ? "password" : "text";
  el.togglePasswordBtn.textContent = showing ? "显示" : "隐藏";
  el.togglePasswordBtn.setAttribute("aria-pressed", String(!showing));
});

el.loginForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  el.authError.hidden = true;
  const password = el.passwordInput.value;
  if (!password) return;
  try {
    const resp = await fetch("/api/auth/login", {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ password }),
    });
    const data = await resp.json().catch(() => ({}));
    if (!resp.ok) {
      el.authError.textContent = data.detail || "密码验证失败。";
      el.authError.hidden = false;
      return;
    }
    el.passwordInput.value = "";
    showWorkbench();
  } catch (err) {
    el.authError.textContent = `网络异常：${err.message}`;
    el.authError.hidden = false;
  }
});

el.logoutBtn.addEventListener("click", async () => {
  await fetch("/api/auth/logout", { method: "POST", credentials: "same-origin" });
  showAuthGate();
});

async function checkClipboardSilently() {
  if (el.workbench.hidden || !navigator.clipboard?.readText) return;
  try {
    const text = (await navigator.clipboard.readText()).trim();
    const match = text.match(PLATFORM_REGEX);
    if (!match) return;
    const found = match[1];
    if (found === state.dismissedClipboard || found === el.urlInput.value.trim()) return;
    state.lastDetectedClipboard = text;
    el.clipboardPlatformTag.textContent = `已检测到 ${detectPlatformLabel(found)} 链接`;
    el.clipboardPreviewText.textContent = found;
    el.clipboardBanner.hidden = false;
  } catch {
    // Browser denied silent clipboard read; user can click "粘贴并解析" directly.
  }
}

window.addEventListener("focus", checkClipboardSilently);
document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "visible") checkClipboardSilently();
});

el.dismissClipboardBtn.addEventListener("click", () => {
  state.dismissedClipboard = el.clipboardPreviewText.textContent;
  el.clipboardBanner.hidden = true;
});

el.parseClipboardBannerBtn.addEventListener("click", () => {
  el.urlInput.value = state.lastDetectedClipboard || el.clipboardPreviewText.textContent;
  el.clipboardBanner.hidden = true;
  runParse(el.urlInput.value);
});

el.pasteAndParseBtn.addEventListener("click", async () => {
  if (!navigator.clipboard?.readText) {
    setStatus(el.parseStatus, "当前环境不支持直接读取剪贴板，请在下方输入框按 Ctrl+V 粘贴。", "error");
    el.urlInput.focus();
    return;
  }
  try {
    const text = (await navigator.clipboard.readText()).trim();
    if (!text) {
      setStatus(el.parseStatus, "剪贴板为空，请先复制分享链接。", "error");
      return;
    }
    el.urlInput.value = text;
    el.clipboardBanner.hidden = true;
    await runParse(text);
  } catch {
    setStatus(el.parseStatus, "浏览器未授予剪贴板权限，请直接在输入框按 Ctrl+V 粘贴。", "error");
    el.urlInput.focus();
  }
});

document.addEventListener("paste", (event) => {
  if (el.workbench.hidden) return;
  if (el.settingsDialog.open || el.lightboxDialog.open) return;
  const activeTag = document.activeElement?.tagName;
  if (activeTag === "INPUT" && document.activeElement !== el.urlInput) return;
  const pasted = event.clipboardData?.getData("text")?.trim();
  if (!pasted) return;
  if (PLATFORM_REGEX.test(pasted)) {
    if (document.activeElement !== el.urlInput) {
      event.preventDefault();
      el.urlInput.value = pasted;
    }
    setTimeout(() => runParse(pasted), 40);
  }
});

el.clearInputBtn.addEventListener("click", () => {
  el.urlInput.value = "";
  setStatus(el.parseStatus, "");
});

el.parseForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  await runParse(el.urlInput.value);
});

async function runParse(rawText) {
  const text = (rawText || "").trim();
  if (!text) {
    setStatus(el.parseStatus, "请先输入或粘贴视频/图文链接。", "error");
    return;
  }
  el.parseSubmitBtn.disabled = true;
  el.parseSubmitBtn.textContent = "解析中...";
  setStatus(el.parseStatus, "正在解析链接并提取无水印原文件...", "info");

  try {
    const result = await apiJson("/api/parse", {
      method: "POST",
      body: JSON.stringify({ text }),
    });
    setStatus(el.parseStatus, `解析成功：${result.platform_label} · ${result.content_kind_label}`, "success");
    renderResult(result);
    saveHistory(result);
  } catch (err) {
    setStatus(el.parseStatus, err.message, "error");
  } finally {
    el.parseSubmitBtn.disabled = false;
    el.parseSubmitBtn.textContent = "开始解析";
  }
}

function updateBatchBar() {
  const count = state.selectedTokens.size;
  el.batchBar.hidden = count === 0;
  el.batchCountText.textContent = `已选 ${count} 项媒体`;
}

function toggleTokenSelection(token, checked) {
  if (checked) {
    state.selectedTokens.add(token);
  } else {
    state.selectedTokens.delete(token);
  }
  updateBatchBar();
}

function renderResult(result) {
  state.currentResult = result;
  state.selectedTokens.clear();

  el.resultSection.hidden = false;
  el.resPlatformBadge.textContent = result.platform_label;
  el.resKindBadge.textContent = result.content_kind_label;
  el.resTitle.textContent = result.title;
  el.resAuthor.textContent = result.author ? `作者：${result.author}` : "";
  el.resSourceLink.href = result.source_url;

  if (result.notice) {
    el.resNotice.textContent = result.notice;
    el.resNotice.hidden = false;
  } else {
    el.resNotice.hidden = true;
  }

  // Audios / BGM
  el.audioList.innerHTML = "";
  if (result.audios && result.audios.length > 0) {
    el.audioBlock.hidden = false;
    for (const audio of result.audios) {
      const card = document.createElement("div");
      card.className = "media-row-card";

      const top = document.createElement("div");
      top.className = "media-row-top";

      const titleWrap = document.createElement("div");
      titleWrap.className = "media-row-title";
      const cb = document.createElement("input");
      cb.type = "checkbox";
      cb.checked = result.content_kind === "slideshow";
      if (cb.checked) state.selectedTokens.add(audio.token);
      cb.addEventListener("change", () => toggleTokenSelection(audio.token, cb.checked));

      const label = document.createElement("strong");
      label.textContent = `${audio.label} (${audio.filename})`;
      titleWrap.append(cb, label);

      const dl = document.createElement("a");
      dl.href = audio.download_url;
      dl.className = "primary-btn small";
      dl.textContent = "下载音频";
      dl.download = audio.filename;
      top.append(titleWrap, dl);

      const player = document.createElement("audio");
      player.controls = true;
      player.preload = "metadata";
      player.src = audio.preview_url;

      card.append(top, player);
      el.audioList.appendChild(card);
    }
  } else {
    el.audioBlock.hidden = true;
  }

  // Videos
  el.videoList.innerHTML = "";
  if (result.videos && result.videos.length > 0) {
    el.videoBlock.hidden = false;
    result.videos.forEach((video, idx) => {
      const card = document.createElement("div");
      card.className = "media-row-card";

      const top = document.createElement("div");
      top.className = "media-row-top";

      const titleWrap = document.createElement("div");
      titleWrap.className = "media-row-title";
      const cb = document.createElement("input");
      cb.type = "checkbox";
      cb.addEventListener("change", () => toggleTokenSelection(video.token, cb.checked));

      const info = document.createElement("div");
      const strong = document.createElement("strong");
      strong.textContent = video.label;
      const sub = document.createElement("div");
      sub.className = "muted";
      const parts = [video.filename];
      if (video.size_hint) parts.push(video.size_hint);
      if (video.duration) parts.push(`${Math.round(video.duration)}s`);
      sub.textContent = parts.join(" · ");
      info.append(strong, sub);

      titleWrap.append(cb, info);

      const dl = document.createElement("a");
      dl.href = video.download_url;
      dl.className = "primary-btn small";
      dl.textContent = "下载视频";
      dl.download = video.filename;
      top.append(titleWrap, dl);
      card.appendChild(top);

      if (idx === 0 && video.preview_url && video.preview_url.includes("/api/media/")) {
        const player = document.createElement("video");
        player.className = "video-player";
        player.controls = true;
        player.preload = "metadata";
        if (result.cover_url) player.poster = result.cover_url;
        player.src = video.preview_url;
        card.appendChild(player);
      }

      el.videoList.appendChild(card);
    });
  } else {
    el.videoBlock.hidden = true;
  }

  // Images & LivePhotos
  el.imageGrid.innerHTML = "";
  if (result.images && result.images.length > 0) {
    el.imageBlock.hidden = false;
    el.imageCountHint.textContent = `（共 ${result.images.length} 项）`;
    const autoSelect = result.content_kind !== "video";

    result.images.forEach((img, idx) => {
      const card = document.createElement("div");
      card.className = "image-card";

      const thumbBtn = document.createElement("button");
      thumbBtn.type = "button";
      thumbBtn.className = "image-thumb-btn";
      thumbBtn.addEventListener("click", () => openLightbox(idx));

      const imageEl = document.createElement("img");
      imageEl.src = img.preview_url;
      imageEl.alt = img.label;
      imageEl.loading = "lazy";
      thumbBtn.appendChild(imageEl);

      const cb = document.createElement("input");
      cb.type = "checkbox";
      cb.className = "select-check";
      cb.checked = autoSelect;
      cb.dataset.imageCheck = "1";
      cb.dataset.token = img.token;
      if (autoSelect) {
        state.selectedTokens.add(img.token);
        card.classList.add("selected");
      }
      cb.addEventListener("click", (ev) => ev.stopPropagation());
      cb.addEventListener("change", () => {
        card.classList.toggle("selected", cb.checked);
        toggleTokenSelection(img.token, cb.checked);
      });

      card.append(cb, thumbBtn);

      if (img.type === "live_photo" && img.live_video_download_url) {
        const badge = document.createElement("span");
        badge.className = "live-badge";
        badge.textContent = "实况 Live";
        card.appendChild(badge);
      }

      const foot = document.createElement("div");
      foot.className = "image-card-foot";
      const lbl = document.createElement("span");
      lbl.className = "image-label";
      lbl.textContent = img.label;
      lbl.title = img.filename;

      const actions = document.createElement("div");
      actions.className = "btn-row";
      const dlImg = document.createElement("a");
      dlImg.href = img.download_url;
      dlImg.className = "ghost-btn small";
      dlImg.textContent = "原图";
      dlImg.download = img.filename;
      actions.appendChild(dlImg);

      if (img.type === "live_photo" && img.live_video_download_url) {
        const dlLive = document.createElement("a");
        dlLive.href = img.live_video_download_url;
        dlLive.className = "accent-btn small";
        dlLive.textContent = "动图";
        actions.appendChild(dlLive);
      }

      foot.append(lbl, actions);
      card.appendChild(foot);
      el.imageGrid.appendChild(card);
    });
  } else {
    el.imageBlock.hidden = true;
  }

  updateBatchBar();
}

el.selectAllImagesBtn.addEventListener("click", () => {
  el.imageGrid.querySelectorAll('input[data-image-check="1"]').forEach((cb) => {
    cb.checked = true;
    cb.closest(".image-card")?.classList.add("selected");
    state.selectedTokens.add(cb.dataset.token);
  });
  updateBatchBar();
});

el.deselectAllImagesBtn.addEventListener("click", () => {
  el.imageGrid.querySelectorAll('input[data-image-check="1"]').forEach((cb) => {
    cb.checked = false;
    cb.closest(".image-card")?.classList.remove("selected");
    state.selectedTokens.delete(cb.dataset.token);
  });
  updateBatchBar();
});

el.batchClearBtn.addEventListener("click", () => {
  state.selectedTokens.clear();
  el.resultSection.querySelectorAll('input[type="checkbox"]').forEach((cb) => {
    cb.checked = false;
    cb.closest(".image-card")?.classList.remove("selected");
  });
  updateBatchBar();
});

el.batchZipBtn.addEventListener("click", async () => {
  if (state.selectedTokens.size === 0 || !state.currentResult) return;
  el.batchZipBtn.disabled = true;
  el.batchZipBtn.textContent = "正在打包 ZIP...";
  try {
    const resp = await fetch("/api/download/batch", {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        tokens: Array.from(state.selectedTokens),
        archive_name: state.currentResult.title,
      }),
    });
    if (!resp.ok) {
      const err = await resp.json().catch(() => ({}));
      throw new Error(err.detail || "ZIP 打包失败");
    }
    const blob = await resp.blob();
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `${state.currentResult.title}.zip`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
  } catch (err) {
    setStatus(el.parseStatus, err.message, "error");
  } finally {
    el.batchZipBtn.disabled = false;
    el.batchZipBtn.textContent = "打包下载选中 (ZIP)";
  }
});

// Lightbox
function openLightbox(index) {
  const images = state.currentResult?.images || [];
  if (!images.length) return;
  state.lightboxIndex = Math.max(0, Math.min(index, images.length - 1));
  updateLightboxView();
  el.lightboxDialog.showModal();
}

function updateLightboxView() {
  const images = state.currentResult?.images || [];
  const item = images[state.lightboxIndex];
  if (!item) return;
  el.lightboxTitle.textContent = `${item.label}（${state.lightboxIndex + 1} / ${images.length}）`;
  el.lightboxImg.src = item.preview_url;
  el.lightboxImg.alt = item.filename;
  el.lightboxCaption.textContent = item.filename;
  el.lightboxDownloadLink.href = item.download_url;
  el.lightboxDownloadLink.download = item.filename;
}

el.lightboxPrevBtn.addEventListener("click", () => {
  const len = state.currentResult?.images?.length || 0;
  if (!len) return;
  state.lightboxIndex = (state.lightboxIndex - 1 + len) % len;
  updateLightboxView();
});

el.lightboxNextBtn.addEventListener("click", () => {
  const len = state.currentResult?.images?.length || 0;
  if (!len) return;
  state.lightboxIndex = (state.lightboxIndex + 1) % len;
  updateLightboxView();
});

el.closeLightboxBtn.addEventListener("click", () => el.lightboxDialog.close());

document.addEventListener("keydown", (e) => {
  if (!el.lightboxDialog.open) return;
  if (e.key === "ArrowLeft") el.lightboxPrevBtn.click();
  if (e.key === "ArrowRight") el.lightboxNextBtn.click();
});

// Settings modal
el.openSettingsBtn.addEventListener("click", async () => {
  setStatus(el.settingsStatus, "");
  try {
    const data = await apiJson("/api/settings");
    el.proxyUrlInput.value = data.proxy_url || "";
    el.douyinApiUrlInput.value = data.douyin_api_url || "";
    el.xhsApiUrlInput.value = data.xhs_api_url || "";
    el.xCookieInput.value = "";
    el.biliCookieInput.value = "";
    el.douyinCookieInput.value = "";
    el.xhsCookieInput.value = "";
    el.xCookieBadge.textContent = data.has_x_cookie ? "已配置" : "未配置";
    el.biliCookieBadge.textContent = data.has_bilibili_cookie ? "已配置" : "未配置";
    el.douyinCookieBadge.textContent = data.has_douyin_cookie ? "已配置" : "未配置";
    el.xhsCookieBadge.textContent = data.has_xhs_cookie ? "已配置" : "未配置";
  } catch (err) {
    setStatus(el.settingsStatus, err.message, "error");
  }
  el.settingsDialog.showModal();
});

el.closeSettingsBtn.addEventListener("click", () => el.settingsDialog.close());
el.cancelSettingsBtn.addEventListener("click", () => el.settingsDialog.close());

el.settingsForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  const payload = {
    proxy_url: el.proxyUrlInput.value.trim(),
    douyin_api_url: el.douyinApiUrlInput.value.trim(),
    xhs_api_url: el.xhsApiUrlInput.value.trim(),
  };
  if (el.xCookieInput.value.trim()) payload.x_cookie = el.xCookieInput.value.trim();
  if (el.biliCookieInput.value.trim()) payload.bilibili_cookie = el.biliCookieInput.value.trim();
  if (el.douyinCookieInput.value.trim()) payload.douyin_cookie = el.douyinCookieInput.value.trim();
  if (el.xhsCookieInput.value.trim()) payload.xhs_cookie = el.xhsCookieInput.value.trim();

  try {
    await apiJson("/api/settings", {
      method: "PUT",
      body: JSON.stringify(payload),
    });
    setStatus(el.settingsStatus, "设置已保存并立即生效。", "success");
    setTimeout(() => el.settingsDialog.close(), 500);
  } catch (err) {
    setStatus(el.settingsStatus, err.message, "error");
  }
});

// History
function loadHistory() {
  try {
    return JSON.parse(localStorage.getItem(HISTORY_KEY) || "[]");
  } catch {
    return [];
  }
}

function saveHistory(result) {
  const list = loadHistory().filter((item) => item.source_url !== result.source_url);
  list.unshift({
    platform_label: result.platform_label,
    title: result.title,
    source_url: result.source_url,
    content_kind_label: result.content_kind_label,
    ts: Date.now(),
  });
  localStorage.setItem(HISTORY_KEY, JSON.stringify(list.slice(0, 20)));
  renderHistory();
}

function renderHistory() {
  const list = loadHistory();
  el.historyList.innerHTML = "";
  if (!list.length) {
    const empty = document.createElement("p");
    empty.className = "muted";
    empty.textContent = "暂无解析记录。";
    el.historyList.appendChild(empty);
    return;
  }
  for (const item of list) {
    const row = document.createElement("div");
    row.className = "history-item";
    const meta = document.createElement("div");
    meta.className = "history-item-meta";
    const title = document.createElement("div");
    title.className = "history-item-title";
    title.textContent = `[${item.platform_label}] ${item.title}`;
    const sub = document.createElement("div");
    sub.className = "muted";
    sub.textContent = `${item.content_kind_label} · ${item.source_url}`;
    meta.append(title, sub);

    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "ghost-btn small";
    btn.textContent = "重新解析";
    btn.addEventListener("click", () => {
      el.urlInput.value = item.source_url;
      runParse(item.source_url);
      window.scrollTo({ top: 0, behavior: "smooth" });
    });

    row.append(meta, btn);
    el.historyList.appendChild(row);
  }
}

el.clearHistoryBtn.addEventListener("click", () => {
  localStorage.removeItem(HISTORY_KEY);
  renderHistory();
});

checkAuthOnBoot();
