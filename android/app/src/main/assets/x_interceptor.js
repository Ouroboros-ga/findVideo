(function () {
  if (window.__fvInterceptorInstalled) return;
  window.__fvInterceptorInstalled = true;

  var tweetCache = {};
  var thumbCache = {};

  var VIDEO_SELECTOR = [
    'div[data-testid="videoPlayer"]',
    'div[data-testid="videoComponent"]',
    'video',
    'div[data-testid="playButton"]',
    'img[src*="ext_tw_video_thumb"]',
    'img[src*="amplify_video_thumb"]',
    'img[src*="tweet_video_thumb"]',
    'img[src*="video_thumb"]'
  ].join(",");

  function stripTco(text) {
    if (!text) return "";
    return text.replace(/https?:\/\/t\.co\/[A-Za-z0-9]+/gi, "").replace(/\s+/g, " ").trim();
  }

  function isXApiUrl(url) {
    if (!url || typeof url !== "string") return false;
    return (
      url.indexOf("/graphql/") !== -1 ||
      url.indexOf("/i/api/2/") !== -1 ||
      url.indexOf("/i/api/1.1/") !== -1
    );
  }

  function normalizeThumbKey(url) {
    if (!url) return "";
    try {
      var u = new URL(url);
      return (u.hostname + u.pathname).toLowerCase();
    } catch (e) {
      return String(url).split("?")[0].split("#")[0].toLowerCase();
    }
  }

  function toOrigImageUrl(url) {
    if (!url) return "";
    try {
      var u = new URL(url);
      if (u.hostname.indexOf("pbs.twimg.com") !== -1) {
        var fmt = u.searchParams.get("format");
        if (!fmt) {
          var m = u.pathname.match(/\.([a-zA-Z0-9]+)$/);
          fmt = m ? m[1].toLowerCase() : "jpg";
          if (fmt === "jpeg") fmt = "jpg";
          u.pathname = u.pathname.replace(/\.[a-zA-Z0-9]+$/, "");
        }
        u.searchParams.set("format", fmt);
        u.searchParams.set("name", "orig");
        return u.toString();
      }
      return url;
    } catch (e) {
      return url;
    }
  }

  function extFromUrl(url, fallback) {
    try {
      var u = new URL(url);
      var fmt = u.searchParams.get("format");
      if (fmt) return fmt === "jpeg" ? "jpg" : fmt.toLowerCase();
      var m = u.pathname.match(/\.([a-zA-Z0-9]+)$/);
      if (m) return m[1].toLowerCase() === "jpeg" ? "jpg" : m[1].toLowerCase();
    } catch (e) {}
    return fallback || "jpg";
  }

  function resolutionLabelFromUrl(url, origW, origH, index) {
    var m = (url || "").match(/\/vid\/(?:avc1|hevc|mp4)?\/?(\d+)x(\d+)\//i);
    if (m) {
      var w = parseInt(m[1], 10);
      var h = parseInt(m[2], 10);
      var shortSide = Math.min(w, h);
      return shortSide + "P";
    }
    if (origH && origW) {
      return Math.min(origW, origH) + "P";
    }
    return index === 0 ? "最高清" : "清晰度 " + (index + 1);
  }

  function hasVideoMedia(bundle) {
    if (!bundle || !Array.isArray(bundle.media)) return false;
    for (var i = 0; i < bundle.media.length; i++) {
      var k = bundle.media[i] && bundle.media[i].kind;
      if (k === "video" || k === "gif") return true;
    }
    return false;
  }

  function parseTweetObject(raw) {
    if (!raw || typeof raw !== "object") return;
    var tweet = raw.tweet ? raw.tweet : raw;
    if (tweet.__typename === "TweetWithVisibilityResults" && tweet.tweet) {
      tweet = tweet.tweet;
    }

    var legacy = tweet.legacy || (tweet.extended_entities || tweet.entities ? tweet : null);
    var tweetId = tweet.rest_id || tweet.id_str || (legacy && legacy.id_str) || "";
    if (!legacy || !tweetId) return;

    var extEntities = legacy.extended_entities || legacy.entities || {};
    var mediaList = extEntities.media || [];
    if (!Array.isArray(mediaList) || mediaList.length === 0) return;

    var userRes =
      (tweet.core &&
        tweet.core.user_results &&
        tweet.core.user_results.result) ||
      tweet.user ||
      {};
    var userCore = userRes.core || {};
    var userLegacy = userRes.legacy || userRes;

    var author =
      userCore.screen_name ||
      userLegacy.screen_name ||
      userCore.name ||
      userLegacy.name ||
      "x_user";
    var text = stripTco(legacy.full_text || legacy.text || "");
    var items = [];

    for (var i = 0; i < mediaList.length; i++) {
      var m = mediaList[i];
      if (!m) continue;
      if (m.type === "photo") {
        var orig = toOrigImageUrl(m.media_url_https || m.media_url);
        var origInfo = m.original_info || {};
        items.push({
          kind: "image",
          thumbnailUrl: m.media_url_https || orig,
          url: orig,
          ext: extFromUrl(orig, "jpg"),
          width: origInfo.width || 0,
          height: origInfo.height || 0,
          durationMillis: 0,
          variants: []
        });
      } else if (m.type === "video" || m.type === "animated_gif") {
        var vInfo = m.video_info || {};
        var rawVariants = Array.isArray(vInfo.variants) ? vInfo.variants : [];
        var mp4s = [];
        for (var j = 0; j < rawVariants.length; j++) {
          var v = rawVariants[j];
          if (
            v &&
            v.url &&
            v.url.indexOf(".m3u8") === -1 &&
            (!v.content_type || v.content_type.indexOf("mp4") !== -1)
          ) {
            mp4s.push({
              url: v.url,
              bitrate: v.bitrate || 0
            });
          }
        }
        mp4s.sort(function (a, b) {
          return (b.bitrate || 0) - (a.bitrate || 0);
        });
        var oInfo = m.original_info || {};
        var mappedVariants = [];
        for (var k = 0; k < mp4s.length; k++) {
          mappedVariants.push({
            label: m.type === "animated_gif" ? "GIF" : resolutionLabelFromUrl(mp4s[k].url, oInfo.width, oInfo.height, k),
            url: mp4s[k].url,
            bitrate: mp4s[k].bitrate
          });
        }
        if (mappedVariants.length > 0) {
          items.push({
            kind: m.type === "animated_gif" ? "gif" : "video",
            thumbnailUrl: m.media_url_https || m.media_url || "",
            url: mappedVariants[0].url,
            ext: "mp4",
            width: oInfo.width || 0,
            height: oInfo.height || 0,
            durationMillis: vInfo.duration_millis || 0,
            variants: mappedVariants
          });
        }
      }
    }

    if (items.length > 0) {
      var bundle = {
        tweetId: String(tweetId),
        author: String(author),
        text: text,
        media: items
      };
      tweetCache[String(tweetId)] = bundle;
      for (var t = 0; t < items.length; t++) {
        var tKey = normalizeThumbKey(items[t].thumbnailUrl);
        if (tKey) {
          thumbCache[tKey] = bundle;
        }
      }
    }
  }

  function walkJson(node) {
    if (!node || typeof node !== "object") return;
    if (Array.isArray(node)) {
      for (var i = 0; i < node.length; i++) walkJson(node[i]);
      return;
    }
    if ((node.rest_id && node.legacy) || (node.id_str && (node.extended_entities || node.entities))) {
      parseTweetObject(node);
    } else if (node.tweet_results && node.tweet_results.result) {
      parseTweetObject(node.tweet_results.result);
    }
    var keys = Object.keys(node);
    for (var k = 0; k < keys.length; k++) {
      var val = node[keys[k]];
      if (val && typeof val === "object") {
        walkJson(val);
      }
    }
  }

  function handleApiText(url, text) {
    if (!isXApiUrl(url)) return;
    try {
      var parsed = JSON.parse(text);
      walkJson(parsed);
    } catch (e) {}
  }

  // Hook fetch
  if (window.fetch) {
    var origFetch = window.fetch;
    window.fetch = function () {
      var args = arguments;
      var reqUrl = "";
      try {
        if (typeof args[0] === "string") {
          reqUrl = args[0];
        } else if (args[0] && typeof args[0].url === "string") {
          reqUrl = args[0].url;
        } else if (args[0] !== undefined && args[0] !== null) {
          reqUrl = String(args[0]);
        }
      } catch (e) {}
      return origFetch.apply(this, args).then(function (resp) {
        try {
          var finalUrl = (resp && resp.url) || reqUrl;
          if ((isXApiUrl(finalUrl) || isXApiUrl(reqUrl)) && resp && resp.clone) {
            resp.clone().text().then(function (txt) {
              handleApiText(isXApiUrl(finalUrl) ? finalUrl : reqUrl, txt);
            }).catch(function () {});
          }
        } catch (e) {}
        return resp;
      });
    };
  }

  // Hook XMLHttpRequest
  var origOpen = XMLHttpRequest.prototype.open;
  var origSend = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function (method, url) {
    this.__fvUrl = typeof url === "string" ? url : (url ? String(url) : "");
    return origOpen.apply(this, arguments);
  };
  XMLHttpRequest.prototype.send = function () {
    var xhr = this;
    xhr.addEventListener("load", function () {
      try {
        var finalUrl = xhr.responseURL || xhr.__fvUrl || "";
        if ((isXApiUrl(finalUrl) || isXApiUrl(xhr.__fvUrl)) && typeof xhr.responseText === "string") {
          handleApiText(isXApiUrl(finalUrl) ? finalUrl : xhr.__fvUrl, xhr.responseText);
        }
      } catch (e) {}
    });
    return origSend.apply(this, arguments);
  };

  function collectTweetIdsFromContainer(container) {
    var ids = [];
    var seen = {};
    function addId(id) {
      if (id && !seen[id]) {
        seen[id] = true;
        ids.push(id);
      }
    }
    if (container && container.querySelectorAll) {
      var links = container.querySelectorAll('a[href*="/status/"]');
      for (var i = 0; i < links.length; i++) {
        var href = links[i].getAttribute("href") || "";
        var m = href.match(/\/status\/(\d+)/);
        if (m) addId(m[1]);
      }
    }
    var mUrl = window.location.pathname.match(/\/status\/(\d+)/);
    if (mUrl) addId(mUrl[1]);
    return ids;
  }

  function findBundleByThumbs(container) {
    if (!container || !container.querySelectorAll) return null;
    var videos = container.querySelectorAll("video[poster]");
    for (var i = 0; i < videos.length; i++) {
      var pKey = normalizeThumbKey(videos[i].getAttribute("poster"));
      if (pKey && thumbCache[pKey]) return thumbCache[pKey];
    }
    var imgs = container.querySelectorAll('img[src*="twimg.com"]');
    for (var j = 0; j < imgs.length; j++) {
      var sKey = normalizeThumbKey(imgs[j].getAttribute("src"));
      if (sKey && thumbCache[sKey]) return thumbCache[sKey];
    }
    return null;
  }

  function buildDomFallbackBundle(container, tweetId) {
    var textEl = container.querySelector && container.querySelector('div[data-testid="tweetText"]');
    var text = stripTco(textEl ? textEl.innerText : "");
    var authorEl = container.querySelector && container.querySelector('div[data-testid="User-Name"] a[href^="/"]');
    var author = authorEl ? (authorEl.getAttribute("href") || "").replace(/^\//, "").split("/")[0] : "x_user";

    var media = [];
    var seenUrls = {};
    function pushMedia(entry) {
      if (entry && entry.url && !seenUrls[entry.url]) {
        seenUrls[entry.url] = true;
        media.push(entry);
      }
    }

    var videoEls = container.querySelectorAll ? container.querySelectorAll("video") : [];
    for (var v = 0; v < videoEls.length; v++) {
      var vEl = videoEls[v];
      var poster = vEl.getAttribute("poster") || "";
      var directSrc = vEl.getAttribute("src") || "";
      if (directSrc && /^https?:\/\//i.test(directSrc) && directSrc.indexOf("blob:") !== 0 && directSrc.indexOf(".m3u8") === -1) {
        pushMedia({
          kind: "video",
          thumbnailUrl: poster,
          url: directSrc,
          ext: "mp4",
          width: vEl.videoWidth || 0,
          height: vEl.videoHeight || 0,
          durationMillis: 0,
          variants: [{ label: "最高清", url: directSrc, bitrate: 0 }]
        });
      }
      var sources = vEl.querySelectorAll ? vEl.querySelectorAll("source[src]") : [];
      for (var s = 0; s < sources.length; s++) {
        var sUrl = sources[s].getAttribute("src") || "";
        if (sUrl && /^https?:\/\//i.test(sUrl) && sUrl.indexOf("blob:") !== 0 && sUrl.indexOf(".m3u8") === -1) {
          pushMedia({
            kind: "video",
            thumbnailUrl: poster,
            url: sUrl,
            ext: "mp4",
            width: vEl.videoWidth || 0,
            height: vEl.videoHeight || 0,
            durationMillis: 0,
            variants: [{ label: "最高清", url: sUrl, bitrate: 0 }]
          });
        }
      }
    }

    var imgs = container.querySelectorAll ? container.querySelectorAll('div[data-testid="tweetPhoto"] img[src*="pbs.twimg.com/media/"]') : [];
    for (var i = 0; i < imgs.length; i++) {
      var src = imgs[i].getAttribute("src");
      if (!src) continue;
      var orig = toOrigImageUrl(src);
      pushMedia({
        kind: "image",
        thumbnailUrl: src,
        url: orig,
        ext: extFromUrl(orig, "jpg"),
        width: 0,
        height: 0,
        durationMillis: 0,
        variants: []
      });
    }

    return {
      tweetId: tweetId || String(Date.now()),
      author: author || "x_user",
      text: text,
      media: media
    };
  }

  function resolveBundleForContainer(container, preferVideo) {
    var ids = collectTweetIdsFromContainer(container);
    var firstCached = null;
    for (var i = 0; i < ids.length; i++) {
      var b = tweetCache[ids[i]];
      if (!b) continue;
      if (!firstCached) firstCached = b;
      if (!preferVideo || hasVideoMedia(b)) {
        return b;
      }
    }

    var byThumb = findBundleByThumbs(container);
    if (byThumb && (!preferVideo || hasVideoMedia(byThumb))) {
      return byThumb;
    }

    if (firstCached) return firstCached;
    if (byThumb) return byThumb;

    return buildDomFallbackBundle(container, ids[0] || "");
  }

  function findVisibleMediaContainer(el, stopAt) {
    if (!el || !stopAt) return null;
    var cur = el;
    var chosen = null;
    while (cur && cur !== stopAt && cur !== document.body) {
      if (cur.getBoundingClientRect) {
        var r = cur.getBoundingClientRect();
        if (r.width >= 60 && r.height >= 60) {
          chosen = cur;
          break;
        }
      }
      cur = cur.parentElement;
    }
    if (!chosen) return null;

    var parent = chosen.parentElement;
    if (parent && parent !== stopAt && parent !== document.body && parent.getBoundingClientRect) {
      var cRect = chosen.getBoundingClientRect();
      var pRect = parent.getBoundingClientRect();
      if (
        pRect.width >= 60 &&
        pRect.height >= 60 &&
        Math.abs(pRect.width - cRect.width) <= 24 &&
        Math.abs(pRect.height - cRect.height) <= 24
      ) {
        return parent;
      }
    }
    return chosen;
  }

  function createFabButton(scopeContainer, preferVideo) {
    var btn = document.createElement("button");
    btn.type = "button";
    btn.className = "fv-dl-fab";
    btn.setAttribute("aria-label", "下载推文媒体");
    btn.style.cssText = [
      "position:absolute",
      "right:10px",
      "bottom:10px",
      "z-index:2147483000",
      "width:38px",
      "height:38px",
      "border-radius:999px",
      "border:1.5px solid rgba(255,255,255,0.85)",
      "background:rgba(211, 47, 47, 0.88)",
      "color:#ffffff",
      "display:flex",
      "align-items:center",
      "justify-content:center",
      "box-shadow:0 3px 10px rgba(0,0,0,0.32)",
      "cursor:pointer",
      "padding:0",
      "pointer-events:auto",
      "touch-action:manipulation"
    ].join(";");
    btn.innerHTML =
      '<svg viewBox="0 0 24 24" width="20" height="20" fill="currentColor" aria-hidden="true">' +
      '<path d="M11 4h2v9.17l3.59-3.58L18 11l-6 6-6-6 1.41-1.41L11 13.17V4zm-6 14h14v2H5v-2z"/>' +
      "</svg>";

    btn.addEventListener("pointerdown", function (ev) {
      ev.stopPropagation();
    }, true);
    btn.addEventListener("touchstart", function (ev) {
      ev.stopPropagation();
    }, true);
    btn.addEventListener("click", function (ev) {
      ev.preventDefault();
      ev.stopPropagation();
      var bundle = resolveBundleForContainer(scopeContainer, preferVideo);
      if (window.AndroidBridge && window.AndroidBridge.onTweetDownloadClick) {
        window.AndroidBridge.onTweetDownloadClick(JSON.stringify(bundle));
      }
    }, true);

    return btn;
  }

  function ensureFabOnContainer(scopeContainer, targetContainer, preferVideo) {
    if (!targetContainer) return;
    var existing = scopeContainer.querySelector(".fv-dl-fab");
    if (existing) {
      var eRect = existing.getBoundingClientRect();
      if (eRect.width > 0 && eRect.height > 0) {
        return;
      }
      if (existing.parentNode) {
        existing.parentNode.removeChild(existing);
      }
    }

    var style = window.getComputedStyle(targetContainer);
    if (style.position === "static") {
      targetContainer.style.position = "relative";
    }
    targetContainer.appendChild(createFabButton(scopeContainer, preferVideo));
  }

  function injectButtons() {
    var articles = document.querySelectorAll('article[data-testid="tweet"]');
    for (var i = 0; i < articles.length; i++) {
      var article = articles[i];
      var videoEl = article.querySelector(VIDEO_SELECTOR);
      var photoEl = article.querySelector('div[data-testid="tweetPhoto"]');
      if (!videoEl && !photoEl) continue;

      var preferVideo = !!videoEl;
      var targetContainer = videoEl
        ? findVisibleMediaContainer(videoEl, article)
        : (photoEl && photoEl.parentElement && photoEl.parentElement.parentElement && photoEl.parentElement.parentElement !== article
            ? photoEl.parentElement.parentElement
            : findVisibleMediaContainer(photoEl, article));

      if (!targetContainer && photoEl) {
        targetContainer = findVisibleMediaContainer(photoEl, article);
      }
      if (targetContainer) {
        ensureFabOnContainer(article, targetContainer, preferVideo);
      }
    }

    // Also support fullscreen / modal video viewers that do not wrap the video in article[data-testid="tweet"]
    var dialogs = document.querySelectorAll('div[aria-modal="true"], div[role="dialog"]');
    for (var d = 0; d < dialogs.length; d++) {
      var dialog = dialogs[d];
      if (dialog.querySelector('article[data-testid="tweet"]')) continue;
      var modalVideoEl = dialog.querySelector(VIDEO_SELECTOR);
      if (!modalVideoEl) continue;
      var modalTarget = findVisibleMediaContainer(modalVideoEl, dialog);
      if (modalTarget) {
        ensureFabOnContainer(dialog, modalTarget, true);
      }
    }
  }

  var injectTimer = null;
  function scheduleInject() {
    if (injectTimer) return;
    injectTimer = setTimeout(function () {
      injectTimer = null;
      injectButtons();
    }, 150);
  }

  function startObserver() {
    injectButtons();
    if (!document.body) {
      setTimeout(startObserver, 200);
      return;
    }
    var obs = new MutationObserver(scheduleInject);
    obs.observe(document.body, { childList: true, subtree: true });
    setInterval(injectButtons, 1200);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", startObserver);
  } else {
    startObserver();
  }
})();
