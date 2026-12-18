(function () {
  if (window.__fvInterceptorInstalled) return;
  window.__fvInterceptorInstalled = true;

  var tweetCache = {};

  function stripTco(text) {
    if (!text) return "";
    return text.replace(/https?:\/\/t\.co\/[A-Za-z0-9]+/gi, "").replace(/\s+/g, " ").trim();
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

  function parseTweetObject(raw) {
    if (!raw || typeof raw !== "object") return;
    var tweet = raw.tweet ? raw.tweet : raw;
    if (tweet.__typename === "TweetWithVisibilityResults" && tweet.tweet) {
      tweet = tweet.tweet;
    }
    var legacy = tweet.legacy;
    if (!legacy || !tweet.rest_id) return;

    var extEntities = legacy.extended_entities || legacy.entities || {};
    var mediaList = extEntities.media || [];
    if (!Array.isArray(mediaList) || mediaList.length === 0) return;

    var userLegacy =
      (tweet.core &&
        tweet.core.user_results &&
        tweet.core.user_results.result &&
        tweet.core.user_results.result.legacy) ||
      {};

    var author = userLegacy.screen_name || userLegacy.name || "x_user";
    var text = stripTco(legacy.full_text || "");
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
          if (v && v.url && (!v.content_type || v.content_type.indexOf("mp4") !== -1)) {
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
            thumbnailUrl: m.media_url_https || "",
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
      tweetCache[String(tweet.rest_id)] = {
        tweetId: String(tweet.rest_id),
        author: String(author),
        text: text,
        media: items
      };
    }
  }

  function walkJson(node) {
    if (!node || typeof node !== "object") return;
    if (Array.isArray(node)) {
      for (var i = 0; i < node.length; i++) walkJson(node[i]);
      return;
    }
    if (node.rest_id && node.legacy) {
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

  function handleGraphqlText(url, text) {
    if (!url || url.indexOf("/i/api/graphql/") === -1) return;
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
      var reqUrl = typeof args[0] === "string" ? args[0] : (args[0] && args[0].url) || "";
      return origFetch.apply(this, args).then(function (resp) {
        try {
          if (reqUrl.indexOf("/i/api/graphql/") !== -1 && resp && resp.clone) {
            resp.clone().text().then(function (txt) {
              handleGraphqlText(reqUrl, txt);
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
    this.__fvUrl = typeof url === "string" ? url : "";
    return origOpen.apply(this, arguments);
  };
  XMLHttpRequest.prototype.send = function () {
    var xhr = this;
    xhr.addEventListener("load", function () {
      try {
        if (xhr.__fvUrl && xhr.__fvUrl.indexOf("/i/api/graphql/") !== -1 && typeof xhr.responseText === "string") {
          handleGraphqlText(xhr.__fvUrl, xhr.responseText);
        }
      } catch (e) {}
    });
    return origSend.apply(this, arguments);
  };

  function extractTweetIdFromArticle(article) {
    var links = article.querySelectorAll('a[href*="/status/"]');
    for (var i = 0; i < links.length; i++) {
      var href = links[i].getAttribute("href") || "";
      var m = href.match(/\/status\/(\d+)/);
      if (m) return m[1];
    }
    var mUrl = window.location.pathname.match(/\/status\/(\d+)/);
    return mUrl ? mUrl[1] : "";
  }

  function buildDomFallbackBundle(article, tweetId) {
    var textEl = article.querySelector('div[data-testid="tweetText"]');
    var text = stripTco(textEl ? textEl.innerText : "");
    var authorEl = article.querySelector('div[data-testid="User-Name"] a[href^="/"]');
    var author = authorEl ? (authorEl.getAttribute("href") || "").replace(/^\//, "").split("/")[0] : "x_user";

    var imgs = article.querySelectorAll('div[data-testid="tweetPhoto"] img[src*="pbs.twimg.com/media/"]');
    var media = [];
    for (var i = 0; i < imgs.length; i++) {
      var src = imgs[i].getAttribute("src");
      if (!src) continue;
      var orig = toOrigImageUrl(src);
      media.push({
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

  function injectButtons() {
    var articles = document.querySelectorAll('article[data-testid="tweet"]');
    for (var i = 0; i < articles.length; i++) {
      var article = articles[i];
      var hasMedia = !!(
        article.querySelector('div[data-testid="tweetPhoto"]') ||
        article.querySelector('div[data-testid="videoComponent"]')
      );
      if (!hasMedia) continue;

      // Prefer the immediate unified media container inside article
      var photoEl = article.querySelector('div[data-testid="tweetPhoto"]');
      var targetContainer =
        article.querySelector('div[data-testid="videoComponent"]') ||
        (photoEl && photoEl.parentElement && photoEl.parentElement.parentElement) ||
        photoEl;

      if (!targetContainer || targetContainer.querySelector(".fv-dl-fab")) continue;
      if (article.querySelector(".fv-dl-fab")) continue;

      var style = window.getComputedStyle(targetContainer);
      if (style.position === "static") {
        targetContainer.style.position = "relative";
      }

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
        "pointer-events:auto"
      ].join(";");
      btn.innerHTML =
        '<svg viewBox="0 0 24 24" width="20" height="20" fill="currentColor" aria-hidden="true">' +
        '<path d="M11 4h2v9.17l3.59-3.58L18 11l-6 6-6-6 1.41-1.41L11 13.17V4zm-6 14h14v2H5v-2z"/>' +
        "</svg>";

      (function (art) {
        btn.addEventListener("click", function (ev) {
          ev.preventDefault();
          ev.stopPropagation();
          var tid = extractTweetIdFromArticle(art);
          var bundle = (tid && tweetCache[tid]) || buildDomFallbackBundle(art, tid);
          if (window.AndroidBridge && window.AndroidBridge.onTweetDownloadClick) {
            window.AndroidBridge.onTweetDownloadClick(JSON.stringify(bundle));
          }
        }, true);
      })(article);

      targetContainer.appendChild(btn);
    }
  }

  function startObserver() {
    injectButtons();
    if (!document.body) {
      setTimeout(startObserver, 200);
      return;
    }
    var obs = new MutationObserver(function () {
      injectButtons();
    });
    obs.observe(document.body, { childList: true, subtree: true });
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", startObserver);
  } else {
    startObserver();
  }
})();
