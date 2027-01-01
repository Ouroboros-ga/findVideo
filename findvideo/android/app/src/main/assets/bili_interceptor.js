(function () {
  if (window.__fvBiliInterceptorInstalled) return;
  window.__fvBiliInterceptorInstalled = true;

  // Spoof Windows Desktop Chrome navigator fingerprint when Desktop UA is active
  if (/Windows NT/i.test(navigator.userAgent || "")) {
    try {
      Object.defineProperty(navigator, "platform", {
        get: function () { return "Win32"; },
        configurable: true
      });
    } catch (e) {}
    try {
      Object.defineProperty(navigator, "maxTouchPoints", {
        get: function () { return 0; },
        configurable: true
      });
    } catch (e) {}
    try {
      var uaDataShim = {
        brands: [
          { brand: "Chromium", version: "134" },
          { brand: "Google Chrome", version: "134" },
          { brand: "Not:A-Brand", version: "24" }
        ],
        mobile: false,
        platform: "Windows",
        getHighEntropyValues: function () {
          return Promise.resolve({
            platform: "Windows",
            platformVersion: "15.0.0",
            architecture: "x86",
            bitness: "64",
            model: "",
            mobile: false,
            uaFullVersion: "134.0.0.0",
            fullVersionList: [
              { brand: "Chromium", version: "134.0.0.0" },
              { brand: "Google Chrome", version: "134.0.0.0" }
            ]
          });
        }
      };
      Object.defineProperty(navigator, "userAgentData", {
        get: function () { return uaDataShim; },
        configurable: true
      });
    } catch (e) {}
  }

  var FAB_ID = "fv-bili-dl-fab";
  var MEDIA_PATH_RE = /^\/(?:video\/(?:BV[0-9A-Za-z]+|av\d+)|bangumi\/play\/(?:ep|ss)\d+|opus\/\d+|dynamic\/\d+)/i;

  function isBiliMediaPage() {
    var host = (window.location.hostname || "").toLowerCase();
    var path = window.location.pathname || "";
    if (host === "t.bilibili.com" && /^\/\d+/.test(path)) {
      return true;
    }
    return MEDIA_PATH_RE.test(path);
  }

  function removeFab() {
    var existing = document.getElementById(FAB_ID);
    if (existing && existing.parentNode) {
      existing.parentNode.removeChild(existing);
    }
  }

  function ensureFab() {
    if (!isBiliMediaPage()) {
      removeFab();
      return;
    }
    if (!document.body || document.getElementById(FAB_ID)) return;

    var btn = document.createElement("button");
    btn.id = FAB_ID;
    btn.type = "button";
    btn.setAttribute("aria-label", "下载当前 B站视频或图文");
    btn.style.cssText = [
      "position:fixed",
      "right:16px",
      "bottom:78px",
      "z-index:2147483000",
      "width:46px",
      "height:46px",
      "border-radius:999px",
      "border:2px solid rgba(255,255,255,0.92)",
      "background:rgba(251, 114, 153, 0.94)",
      "color:#ffffff",
      "display:flex",
      "align-items:center",
      "justify-content:center",
      "box-shadow:0 4px 14px rgba(0,0,0,0.28)",
      "cursor:pointer",
      "padding:0",
      "pointer-events:auto"
    ].join(";");
    btn.innerHTML =
      '<svg viewBox="0 0 24 24" width="22" height="22" fill="currentColor" aria-hidden="true">' +
      '<path d="M11 4h2v9.17l3.59-3.58L18 11l-6 6-6-6 1.41-1.41L11 13.17V4zm-6 14h14v2H5v-2z"/>' +
      "</svg>";

    btn.addEventListener("click", function (ev) {
      ev.preventDefault();
      ev.stopPropagation();
      if (window.AndroidBridge && window.AndroidBridge.onBiliDownloadClick) {
        window.AndroidBridge.onBiliDownloadClick(window.location.href);
      }
    }, true);

    document.body.appendChild(btn);
  }

  function wrapHistoryMethod(methodName) {
    var orig = history[methodName];
    if (typeof orig !== "function") return;
    history[methodName] = function () {
      var ret = orig.apply(this, arguments);
      setTimeout(ensureFab, 150);
      return ret;
    };
  }

  function startWatcher() {
    ensureFab();
    wrapHistoryMethod("pushState");
    wrapHistoryMethod("replaceState");
    window.addEventListener("popstate", function () {
      setTimeout(ensureFab, 150);
    });
    window.addEventListener("hashchange", function () {
      setTimeout(ensureFab, 150);
    });

    var lastHref = window.location.href;
    setInterval(function () {
      if (window.location.href !== lastHref) {
        lastHref = window.location.href;
        ensureFab();
      } else if (isBiliMediaPage() && !document.getElementById(FAB_ID)) {
        ensureFab();
      }
    }, 700);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", startWatcher);
  } else {
    startWatcher();
  }
})();
