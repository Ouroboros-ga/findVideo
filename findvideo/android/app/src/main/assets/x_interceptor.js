(function () {
  if (window.__fvInterceptorInstalled) return;
  window.__fvInterceptorInstalled = true;

  var tweetCache = {};
  var thumbCache = {};
  var mediaIdCache = {};
  var textCache = {};
  var streamByVideoId = {};
  var vmapFetchInFlight = {};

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

  var DURATION_BADGE_RE = /^\d{1,2}:\d{2}(?::\d{2})?$/;

  function stripTco(text) {
    if (!text) return "";
    return String(text).replace(/https?:\/\/t\.co\/[A-Za-z0-9]+/gi, "").replace(/\s+/g, " ").trim();
  }

  function isXApiUrl(url) {
    if (!url || typeof url !== "string") return false;
    return (
      url.indexOf("/graphql/") !== -1 ||
      url.indexOf("/i/api/2/") !== -1 ||
      url.indexOf("/i/api/1.1/") !== -1 ||
      url.indexOf("api.x.com/") !== -1 ||
      url.indexOf("api.twitter.com/") !== -1 ||
      url.indexOf("cdn.syndication.twimg.com/tweet-result") !== -1
    );
  }

  function isTwimgMediaUrl(url) {
    if (!url || typeof url !== "string") return false;
    return url.indexOf("twimg.com/") !== -1;
  }

  function isVmapUrl(url) {
    if (!url || typeof url !== "string") return false;
    var clean = url.split("?")[0].split("#")[0].toLowerCase();
    return clean.indexOf(".vmap") !== -1 || clean.indexOf("/vmap/") !== -1;
  }

  function isHlsUrl(url) {
    if (!url || typeof url !== "string") return false;
    var clean = url.split("?")[0].split("#")[0].toLowerCase();
    return clean.indexOf(".m3u8") !== -1;
  }

  function isDirectMp4Url(url) {
    if (!url || typeof url !== "string") return false;
    var clean = url.split("?")[0].split("#")[0].toLowerCase();
    if (clean.indexOf(".mp4") === -1) return false;
    return clean.indexOf("/vid/") !== -1 || clean.indexOf("/tweet_video/") !== -1;
  }

  function normalizeThumbKey(url) {
    if (!url) return "";
    try {
      var u = new URL(url);
      return (u.hostname + u.pathname)
        .replace(/\.(jpg|jpeg|png|webp|gif)$/i, "")
        .toLowerCase();
    } catch (e) {
      return String(url)
        .split("?")[0]
        .split("#")[0]
        .replace(/^https?:\/\//i, "")
        .replace(/\.(jpg|jpeg|png|webp|gif)$/i, "")
        .toLowerCase();
    }
  }

  function extractMediaIds(url) {
    var ids = [];
    if (!url || typeof url !== "string") return ids;
    var patterns = [
      /amplify_video_thumb\/(\d+)/i,
      /ext_tw_video_thumb\/(\d+)/i,
      /amplify_video\/(\d+)/i,
      /ext_tw_video\/(\d+)/i,
      /tweet_video_thumb\/([A-Za-z0-9_-]+)/i,
      /tweet_video\/([A-Za-z0-9_-]+)(?:\.mp4|\/|\?|$)/i,
      /card_img\/(\d+)/i,
      /\/media\/([A-Za-z0-9_-]+)/i
    ];
    for (var i = 0; i < patterns.length; i++) {
      var m = url.match(patterns[i]);
      if (m && m[1] && ids.indexOf(m[1]) === -1) {
        ids.push(m[1]);
      }
    }
    return ids;
  }

  function extractPrimaryVideoId(url) {
    if (!url || typeof url !== "string") return "";
    var patterns = [
      /amplify_video\/(\d+)/i,
      /ext_tw_video\/(\d+)/i,
      /amplify_video_thumb\/(\d+)/i,
      /ext_tw_video_thumb\/(\d+)/i,
      /tweet_video\/([A-Za-z0-9_-]+)(?:\.mp4|\/|\?|$)/i,
      /tweet_video_thumb\/([A-Za-z0-9_-]+)/i
    ];
    for (var i = 0; i < patterns.length; i++) {
      var m = url.match(patterns[i]);
      if (m && m[1]) return m[1];
    }
    return "";
  }

  function normalizeTextKey(author, text) {
    var cleaned = stripTco(text).toLowerCase().replace(/\s+/g, " ").trim();
    if (cleaned.length < 8) return "";
    var prefix = cleaned.slice(0, 60);
    return String(author || "").toLowerCase().replace(/^@/, "") + "|" + prefix;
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

  function safeDecodeUriComponent(str) {
    if (!str) return "";
    try {
      return decodeURIComponent(str);
    } catch (e) {
      return str;
    }
  }

  function parseVmapXml(xmlText) {
    var variants = [];
    var seen = {};
    function pushVar(rawUrl, bitrate, contentType) {
      var url = safeDecodeUriComponent(String(rawUrl || "").trim());
      if (!url || !/^https?:\/\//i.test(url) || seen[url]) return;
      seen[url] = true;
      variants.push({
        url: url,
        bitrate: parseInt(bitrate || "0", 10) || 0,
        content_type: String(contentType || "")
      });
    }

    if (typeof DOMParser !== "undefined" && xmlText) {
      try {
        var parser = new DOMParser();
        var doc = parser.parseFromString(xmlText, "text/xml");
        var nodes = doc.getElementsByTagName("*");
        for (var i = 0; i < nodes.length; i++) {
          var node = nodes[i];
          var local = (node.localName || node.nodeName || "").toLowerCase();
          if (local === "videovariant" || local.endsWith(":videovariant")) {
            pushVar(
              node.getAttribute("url"),
              node.getAttribute("bit_rate") || node.getAttribute("bitrate"),
              node.getAttribute("content_type")
            );
          } else if (local === "mediafile" || local.endsWith(":mediafile")) {
            var txt = (node.textContent || "").trim();
            if (txt) {
              pushVar(txt, node.getAttribute("bitrate"), node.getAttribute("type"));
            }
          }
        }
      } catch (e) {}
    }

    if (variants.length === 0 && xmlText) {
      var attrRe = /videoVariant\b([^>]*)/gi;
      var m;
      while ((m = attrRe.exec(xmlText)) !== null) {
        var attrs = m[1];
        var um = attrs.match(/\burl=["']([^"']+)["']/i);
        var bm = attrs.match(/\bbit_?rate=["']?(\d+)["']?/i);
        var cm = attrs.match(/\bcontent_type=["']([^"']+)["']/i);
        if (um) pushVar(um[1], bm ? bm[1] : 0, cm ? cm[1] : "");
      }
      var mfRe = /<MediaFile[^>]*>(?:\s*<!\[CDATA\[([\s\S]*?)\]\]>\s*|([\s\S]*?))<\/MediaFile>/gi;
      var mf;
      while ((mf = mfRe.exec(xmlText)) !== null) {
        pushVar(mf[1] || mf[2], 0, "");
      }
    }

    var mp4s = [];
    var hls = [];
    for (var j = 0; j < variants.length; j++) {
      var v = variants[j];
      var isHls = isHlsUrl(v.url) || v.content_type.toLowerCase().indexOf("mpegurl") !== -1;
      if (isHls) {
        hls.push(v);
      } else if (v.url.toLowerCase().indexOf(".mp4") !== -1 || v.content_type.toLowerCase().indexOf("mp4") !== -1) {
        mp4s.push(v);
      }
    }
    mp4s.sort(function (a, b) {
      return (b.bitrate || 0) - (a.bitrate || 0);
    });
    if (mp4s.length > 0) {
      return mp4s.map(function (v, idx) {
        return {
          label: resolutionLabelFromUrl(v.url, 0, 0, idx),
          url: v.url,
          bitrate: v.bitrate || 0
        };
      });
    }
    return hls.map(function (v) {
      return {
        label: "HLS 高清",
        url: v.url,
        bitrate: v.bitrate || 0
      };
    });
  }

  function recordStreamVariant(videoId, variant) {
    if (!videoId || !variant || !variant.url) return;
    if (!streamByVideoId[videoId]) {
      streamByVideoId[videoId] = [];
    }
    var list = streamByVideoId[videoId];
    for (var i = 0; i < list.length; i++) {
      if (list[i].url === variant.url) return;
    }
    list.push(variant);
    list.sort(function (a, b) {
      var aMp4 = !isHlsUrl(a.url) && !isVmapUrl(a.url) ? 1 : 0;
      var bMp4 = !isHlsUrl(b.url) && !isVmapUrl(b.url) ? 1 : 0;
      if (aMp4 !== bMp4) return bMp4 - aMp4;
      return (b.bitrate || 0) - (a.bitrate || 0);
    });
  }

  function updateCachedBundlesForVmap(vmapUrl, resolvedVariants) {
    if (!vmapUrl || !resolvedVariants || resolvedVariants.length === 0) return;
    var keys = Object.keys(tweetCache);
    for (var i = 0; i < keys.length; i++) {
      var b = tweetCache[keys[i]];
      if (!b || !Array.isArray(b.media)) continue;
      for (var j = 0; j < b.media.length; j++) {
        var item = b.media[j];
        if (!item) continue;
        var matchesVmap = item.url === vmapUrl;
        if (!matchesVmap && Array.isArray(item.variants)) {
          for (var k = 0; k < item.variants.length; k++) {
            if (item.variants[k] && item.variants[k].url === vmapUrl) {
              matchesVmap = true;
              break;
            }
          }
        }
        if (matchesVmap) {
          item.variants = resolvedVariants.slice();
          item.url = resolvedVariants[0].url;
        }
      }
    }
  }

  function prefetchVmapVariants(vmapUrl) {
    if (!vmapUrl || !window.fetch || vmapFetchInFlight[vmapUrl]) return;
    vmapFetchInFlight[vmapUrl] = true;
    try {
      window.fetch(vmapUrl, { credentials: "omit" })
        .then(function (resp) {
          if (!resp || !resp.ok) return "";
          return resp.text();
        })
        .then(function (txt) {
          if (!txt) return;
          var parsed = parseVmapXml(txt);
          if (parsed.length > 0) {
            var vid = extractPrimaryVideoId(vmapUrl);
            if (vid) {
              for (var i = 0; i < parsed.length; i++) {
                recordStreamVariant(vid, parsed[i]);
              }
            }
            for (var j = 0; j < parsed.length; j++) {
              var pVid = extractPrimaryVideoId(parsed[j].url);
              if (pVid) recordStreamVariant(pVid, parsed[j]);
            }
            updateCachedBundlesForVmap(vmapUrl, parsed);
          }
        })
        .catch(function () {});
    } catch (e) {}
  }

  function sniffMediaResponse(url, text) {
    if (!isTwimgMediaUrl(url)) return;
    if (isVmapUrl(url) && text) {
      var parsed = parseVmapXml(text);
      if (parsed.length > 0) {
        var vid = extractPrimaryVideoId(url);
        for (var i = 0; i < parsed.length; i++) {
          var vVid = extractPrimaryVideoId(parsed[i].url) || vid;
          if (vVid) recordStreamVariant(vVid, parsed[i]);
        }
        updateCachedBundlesForVmap(url, parsed);
      }
      return;
    }
    if (isHlsUrl(url) && text && text.indexOf("#EXT-X-STREAM-INF") !== -1) {
      var hlsVid = extractPrimaryVideoId(url);
      if (hlsVid) {
        recordStreamVariant(hlsVid, { label: "HLS 高清", url: url, bitrate: 0 });
      }
      return;
    }
    if (isDirectMp4Url(url)) {
      var mp4Vid = extractPrimaryVideoId(url);
      if (mp4Vid) {
        recordStreamVariant(mp4Vid, {
          label: resolutionLabelFromUrl(url, 0, 0, 0),
          url: url,
          bitrate: 0
        });
      }
    }
  }

  function indexBundle(bundle) {
    if (!bundle) return;
    if (bundle.tweetId) {
      tweetCache[String(bundle.tweetId)] = bundle;
    }
    if (Array.isArray(bundle.media)) {
      for (var t = 0; t < bundle.media.length; t++) {
        var item = bundle.media[t];
        if (!item) continue;
        var tKey = normalizeThumbKey(item.thumbnailUrl);
        if (tKey) {
          thumbCache[tKey] = bundle;
        }
        var thumbIds = extractMediaIds(item.thumbnailUrl);
        for (var a = 0; a < thumbIds.length; a++) {
          mediaIdCache[thumbIds[a]] = bundle;
        }
        var urlIds = extractMediaIds(item.url);
        for (var b = 0; b < urlIds.length; b++) {
          mediaIdCache[urlIds[b]] = bundle;
        }
        if (Array.isArray(item.variants)) {
          for (var v = 0; v < item.variants.length; v++) {
            var vIds = extractMediaIds(item.variants[v] && item.variants[v].url);
            for (var c = 0; c < vIds.length; c++) {
              mediaIdCache[vIds[c]] = bundle;
            }
          }
        }
      }
    }
    var txtKey = normalizeTextKey(bundle.author, bundle.text);
    if (txtKey) {
      textCache[txtKey] = bundle;
    }
  }

  function extractMediaEntity(m) {
    if (!m || typeof m !== "object") return null;
    var mType = String(m.type || "").toLowerCase();
    if (mType === "photo") {
      var orig = toOrigImageUrl(m.media_url_https || m.media_url);
      if (!orig) return null;
      var origInfo = m.original_info || {};
      return {
        kind: "image",
        thumbnailUrl: m.media_url_https || m.media_url || orig,
        url: orig,
        ext: extFromUrl(orig, "jpg"),
        width: origInfo.width || 0,
        height: origInfo.height || 0,
        durationMillis: 0,
        variants: []
      };
    }
    if (mType === "video" || mType === "animated_gif" || mType === "gif") {
      var vInfo = m.video_info || {};
      var rawVariants = Array.isArray(vInfo.variants) ? vInfo.variants : [];
      var mp4s = [];
      var hls = [];
      for (var j = 0; j < rawVariants.length; j++) {
        var v = rawVariants[j];
        if (!v || !v.url) continue;
        var vUrl = String(v.url);
        var ct = String(v.content_type || "").toLowerCase();
        var isM3u8 = isHlsUrl(vUrl) || ct.indexOf("mpegurl") !== -1;
        if (isM3u8) {
          hls.push({ url: vUrl, bitrate: v.bitrate || 0 });
        } else if (!ct || ct.indexOf("mp4") !== -1) {
          mp4s.push({ url: vUrl, bitrate: v.bitrate || 0 });
        }
      }
      mp4s.sort(function (a, b) {
        return (b.bitrate || 0) - (a.bitrate || 0);
      });
      var oInfo = m.original_info || {};
      var mappedVariants = [];
      var isGif = mType === "animated_gif" || mType === "gif";
      for (var k = 0; k < mp4s.length; k++) {
        mappedVariants.push({
          label: isGif ? "GIF" : resolutionLabelFromUrl(mp4s[k].url, oInfo.width, oInfo.height, k),
          url: mp4s[k].url,
          bitrate: mp4s[k].bitrate || 0
        });
      }
      if (mappedVariants.length === 0 && hls.length > 0) {
        for (var h = 0; h < hls.length; h++) {
          mappedVariants.push({
            label: "HLS 高清",
            url: hls[h].url,
            bitrate: hls[h].bitrate || 0
          });
        }
      }
      if (mappedVariants.length > 0) {
        return {
          kind: isGif ? "gif" : "video",
          thumbnailUrl: m.media_url_https || m.media_url || "",
          url: mappedVariants[0].url,
          ext: "mp4",
          width: oInfo.width || 0,
          height: oInfo.height || 0,
          durationMillis: vInfo.duration_millis || 0,
          variants: mappedVariants
        };
      }
    }
    return null;
  }

  function normalizeBindingValues(bv) {
    var map = {};
    if (!bv) return map;
    if (Array.isArray(bv)) {
      for (var i = 0; i < bv.length; i++) {
        var entry = bv[i];
        if (entry && entry.key) {
          map[entry.key] = entry.value;
        }
      }
    } else if (typeof bv === "object") {
      var keys = Object.keys(bv);
      for (var k = 0; k < keys.length; k++) {
        map[keys[k]] = bv[keys[k]];
      }
    }
    return map;
  }

  function getBindingVal(bvMap, key) {
    var obj = bvMap && bvMap[key];
    if (obj === undefined || obj === null) return null;
    if (typeof obj !== "object") return obj;
    if (obj.string_value !== undefined) return obj.string_value;
    if (obj.image_value !== undefined) return obj.image_value;
    if (obj.boolean_value !== undefined) return obj.boolean_value;
    if (obj.scribe_value !== undefined) return obj.scribe_value;
    return obj;
  }

  function scanNestedVideoEntities(node, outItems, seenUrls) {
    if (!node || typeof node !== "object") return;
    if (Array.isArray(node)) {
      for (var i = 0; i < node.length; i++) {
        scanNestedVideoEntities(node[i], outItems, seenUrls);
      }
      return;
    }
    if (node.video_info && Array.isArray(node.video_info.variants)) {
      var candidate = {
        type: node.type || "video",
        media_url_https: node.media_url_https || node.media_url || "",
        original_info: node.original_info || {},
        video_info: node.video_info
      };
      var extracted = extractMediaEntity(candidate);
      if (extracted && extracted.url && !seenUrls[extracted.url]) {
        seenUrls[extracted.url] = true;
        outItems.push(extracted);
      }
      return;
    }
    var keys = Object.keys(node);
    for (var k = 0; k < keys.length; k++) {
      var val = node[keys[k]];
      if (val && typeof val === "object") {
        scanNestedVideoEntities(val, outItems, seenUrls);
      } else if (typeof val === "string" && val.indexOf("video_info") !== -1 && val.charAt(0) === "{") {
        try {
          scanNestedVideoEntities(JSON.parse(val), outItems, seenUrls);
        } catch (e) {}
      }
    }
  }

  function extractCardMedia(card) {
    var result = { items: [], title: "" };
    if (!card || typeof card !== "object") return result;
    var legacyCard = card.legacy || card;
    var cardNameRaw = String(legacyCard.name || card.name || "");
    var cardName = cardNameRaw.indexOf(":") !== -1 ? cardNameRaw.split(":").pop() : cardNameRaw;
    var bvMap = normalizeBindingValues(legacyCard.binding_values || card.binding_values);

    // Unified Card (modern X Video Website Cards / Ad Cards)
    var rawUnified = getBindingVal(bvMap, "unified_card");
    if (cardName === "unified_card" || rawUnified) {
      var unified = rawUnified;
      if (typeof unified === "string") {
        try {
          unified = JSON.parse(unified);
        } catch (e) {
          unified = null;
        }
      }
      if (unified && typeof unified === "object") {
        var mediaEntities = unified.media_entities || {};
        var orderedKeys = [];
        var seenKey = {};
        function addMediaKey(k) {
          if (k && mediaEntities[k] && !seenKey[k]) {
            seenKey[k] = true;
            orderedKeys.push(k);
          }
        }
        var compObjects = unified.component_objects || {};
        var compList = Array.isArray(unified.components) ? unified.components : [];
        for (var ci = 0; ci < compList.length; ci++) {
          var cObj = compObjects[compList[ci]];
          if (cObj && cObj.data) {
            if (cObj.data.id) addMediaKey(cObj.data.id);
            if (cObj.data.media_key) addMediaKey(cObj.data.media_key);
            if (!result.title && cObj.data.title && cObj.data.title.content) {
              result.title = String(cObj.data.title.content).trim();
            }
          }
        }
        var compObjKeys = Object.keys(compObjects);
        for (var ck = 0; ck < compObjKeys.length; ck++) {
          var co = compObjects[compObjKeys[ck]];
          if (co && co.data) {
            if (co.data.id) addMediaKey(co.data.id);
            if (co.data.media_key) addMediaKey(co.data.media_key);
            if (!result.title && co.data.title && co.data.title.content) {
              result.title = String(co.data.title.content).trim();
            }
          }
        }
        var allEntityKeys = Object.keys(mediaEntities);
        for (var ek = 0; ek < allEntityKeys.length; ek++) {
          addMediaKey(allEntityKeys[ek]);
        }
        for (var ok = 0; ok < orderedKeys.length; ok++) {
          var ent = extractMediaEntity(mediaEntities[orderedKeys[ok]]);
          if (ent) result.items.push(ent);
        }
        if (!result.title && unified.destination_objects) {
          var destKeys = Object.keys(unified.destination_objects);
          for (var dk = 0; dk < destKeys.length; dk++) {
            var dObj = unified.destination_objects[destKeys[dk]];
            var vanity = dObj && dObj.data && dObj.data.url_data && dObj.data.url_data.vanity;
            if (vanity) {
              result.title = String(vanity).trim();
              break;
            }
          }
        }
      }
    }

    // Legacy VMAP / player_stream_url video cards
    if (result.items.length === 0) {
      var streamUrl =
        getBindingVal(bvMap, "amplify_url_vmap") ||
        getBindingVal(bvMap, "player_stream_url") ||
        getBindingVal(bvMap, "vmap_url");
      if (typeof streamUrl === "string" && /^https?:\/\//i.test(streamUrl)) {
        var thumbCandidates = [
          "player_image_original",
          "player_image_x_large",
          "player_image_large",
          "player_image",
          "player_image_small",
          "thumbnail_image_original"
        ];
        var thumbUrl = "";
        var width = 0;
        var height = 0;
        for (var ti = 0; ti < thumbCandidates.length; ti++) {
          var imgVal = getBindingVal(bvMap, thumbCandidates[ti]);
          if (imgVal && typeof imgVal === "object" && imgVal.url && String(imgVal.url).indexOf("/player-placeholder") === -1) {
            thumbUrl = String(imgVal.url);
            width = imgVal.width || 0;
            height = imgVal.height || 0;
            break;
          }
        }
        var durSec = parseFloat(getBindingVal(bvMap, "content_duration_seconds") || "0") || 0;
        var durationMillis = durSec > 0 ? Math.round(durSec * 1000) : 0;
        var label = isHlsUrl(streamUrl) ? "HLS 高清" : (isVmapUrl(streamUrl) ? "卡片视频" : resolutionLabelFromUrl(streamUrl, width, height, 0));
        result.items.push({
          kind: "video",
          thumbnailUrl: thumbUrl,
          url: streamUrl,
          ext: "mp4",
          width: width,
          height: height,
          durationMillis: durationMillis,
          variants: [{ label: label, url: streamUrl, bitrate: 0 }]
        });
        if (isVmapUrl(streamUrl)) {
          prefetchVmapVariants(streamUrl);
        }
      }
    }

    if (!result.title) {
      var fallbackTitle = getBindingVal(bvMap, "title") || getBindingVal(bvMap, "vanity_url");
      if (typeof fallbackTitle === "string") {
        result.title = fallbackTitle.trim();
      }
    }

    // Defensive recursive scan inside card if neither branch yielded items
    if (result.items.length === 0) {
      var scanned = [];
      scanNestedVideoEntities(legacyCard, scanned, {});
      if (scanned.length > 0) {
        result.items = scanned;
      }
    }

    return result;
  }

  function parseTweetObject(raw) {
    if (!raw || typeof raw !== "object") return null;
    var tweet = raw.tweet ? raw.tweet : raw;
    if (tweet.__typename === "TweetWithVisibilityResults" && tweet.tweet) {
      tweet = tweet.tweet;
    }

    var legacy = tweet.legacy || (tweet.extended_entities || tweet.entities ? tweet : null);
    var tweetId = String(tweet.rest_id || tweet.id_str || (legacy && legacy.id_str) || "");
    if (!tweetId) return null;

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
    var text = stripTco((legacy && (legacy.full_text || legacy.text)) || tweet.text || "");
    var items = [];

    var extEntities = (legacy && (legacy.extended_entities || legacy.entities)) || {};
    var mediaList = extEntities.media || tweet.mediaDetails || [];
    if (Array.isArray(mediaList) && mediaList.length > 0) {
      for (var i = 0; i < mediaList.length; i++) {
        var extracted = extractMediaEntity(mediaList[i]);
        if (extracted) items.push(extracted);
      }
    }

    var card = tweet.card || (legacy && legacy.card);
    if (items.length === 0 && card) {
      var cardRes = extractCardMedia(card);
      if (cardRes.items.length > 0) {
        items = cardRes.items;
        if (!text && cardRes.title) {
          text = cardRes.title;
        }
      }
    }

    if (items.length > 0) {
      var bundle = {
        tweetId: tweetId,
        author: String(author),
        text: text,
        media: items
      };
      indexBundle(bundle);
      return bundle;
    }

    // Pure retweet: alias retweeted tweet's media under this tweetId
    var rtResult =
      legacy &&
      legacy.retweeted_status_result &&
      legacy.retweeted_status_result.result;
    if (rtResult) {
      var rtBundle = parseTweetObject(rtResult);
      if (rtBundle && Array.isArray(rtBundle.media) && rtBundle.media.length > 0) {
        tweetCache[tweetId] = rtBundle;
        return rtBundle;
      }
    }

    return null;
  }

  function walkJson(node) {
    if (!node || typeof node !== "object") return;
    if (Array.isArray(node)) {
      for (var i = 0; i < node.length; i++) walkJson(node[i]);
      return;
    }
    if ((node.rest_id && (node.legacy || node.card)) || (node.id_str && (node.extended_entities || node.entities || node.mediaDetails || node.card))) {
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
          var targetUrl = isXApiUrl(finalUrl) ? finalUrl : reqUrl;
          if (isXApiUrl(targetUrl) && resp && resp.clone) {
            resp.clone().text().then(function (txt) {
              handleApiText(targetUrl, txt);
            }).catch(function () {});
          } else if (isTwimgMediaUrl(finalUrl || reqUrl)) {
            var mediaUrl = isTwimgMediaUrl(finalUrl) ? finalUrl : reqUrl;
            if (isDirectMp4Url(mediaUrl)) {
              sniffMediaResponse(mediaUrl, "");
            } else if ((isVmapUrl(mediaUrl) || isHlsUrl(mediaUrl)) && resp && resp.clone) {
              resp.clone().text().then(function (txt) {
                sniffMediaResponse(mediaUrl, txt);
              }).catch(function () {});
            }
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
        var targetUrl = isXApiUrl(finalUrl) ? finalUrl : xhr.__fvUrl;
        if (isXApiUrl(targetUrl) && typeof xhr.responseText === "string") {
          handleApiText(targetUrl, xhr.responseText);
        } else if (isTwimgMediaUrl(finalUrl || xhr.__fvUrl)) {
          var mediaUrl = isTwimgMediaUrl(finalUrl) ? finalUrl : xhr.__fvUrl;
          var txt = typeof xhr.responseText === "string" ? xhr.responseText : "";
          sniffMediaResponse(mediaUrl, txt);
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
    var mUrl = (window.location && window.location.pathname || "").match(/\/status\/(\d+)/);
    if (mUrl) addId(mUrl[1]);
    return ids;
  }

  function collectThumbUrlsFromContainer(container) {
    var urls = [];
    var seen = {};
    function addUrl(raw) {
      if (!raw || typeof raw !== "string") return;
      var trimmed = raw.trim();
      if (!trimmed || seen[trimmed]) return;
      seen[trimmed] = true;
      urls.push(trimmed);
    }
    if (!container || !container.querySelectorAll) return urls;

    var videos = container.querySelectorAll("video[poster]");
    for (var i = 0; i < videos.length; i++) {
      addUrl(videos[i].getAttribute("poster"));
    }
    var imgs = container.querySelectorAll('img[src*="twimg.com"]');
    for (var j = 0; j < imgs.length; j++) {
      addUrl(imgs[j].getAttribute("src"));
    }
    var bgEls = container.querySelectorAll('[style*="background-image"]');
    for (var b = 0; b < bgEls.length; b++) {
      var st = bgEls[b].getAttribute("style") || "";
      var m = st.match(/url\(\s*["']?([^"')]+)["']?\s*\)/i);
      if (m && m[1] && m[1].indexOf("twimg.com") !== -1) {
        addUrl(m[1]);
      }
    }
    return urls;
  }

  function findBundleByThumbs(container) {
    var urls = collectThumbUrlsFromContainer(container);
    for (var i = 0; i < urls.length; i++) {
      var key = normalizeThumbKey(urls[i]);
      if (key && thumbCache[key]) return thumbCache[key];
    }
    for (var j = 0; j < urls.length; j++) {
      var ids = extractMediaIds(urls[j]);
      for (var k = 0; k < ids.length; k++) {
        if (mediaIdCache[ids[k]]) return mediaIdCache[ids[k]];
      }
    }
    return null;
  }

  function getContainerAuthorAndText(container) {
    var textEl = container && container.querySelector && container.querySelector('div[data-testid="tweetText"]');
    var text = stripTco(textEl ? textEl.innerText : "");
    var authorEl = container && container.querySelector && container.querySelector('div[data-testid="User-Name"] a[href^="/"]');
    var author = authorEl ? (authorEl.getAttribute("href") || "").replace(/^\//, "").split("/")[0] : "";
    return { author: author, text: text };
  }

  function findBundleByText(container) {
    var info = getContainerAuthorAndText(container);
    if (!info.text) return null;
    var key = normalizeTextKey(info.author, info.text);
    if (key && textCache[key]) return textCache[key];
    return null;
  }

  function parseDurationBadgeToMillis(text) {
    if (!text) return 0;
    var t = String(text).trim();
    if (!DURATION_BADGE_RE.test(t)) return 0;
    var parts = t.split(":").map(function (p) { return parseInt(p, 10) || 0; });
    if (parts.length === 2) {
      return (parts[0] * 60 + parts[1]) * 1000;
    }
    if (parts.length === 3) {
      return (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000;
    }
    return 0;
  }

  function findDurationHint(container) {
    if (!container || !container.querySelectorAll) return 0;
    var videos = container.querySelectorAll("video");
    for (var v = 0; v < videos.length; v++) {
      var d = videos[v].duration;
      if (typeof d === "number" && isFinite(d) && d > 0) {
        return Math.round(d * 1000);
      }
    }
    var spans = container.querySelectorAll("span, div");
    for (var i = 0; i < spans.length; i++) {
      var el = spans[i];
      if (el.children && el.children.length > 0) continue;
      var txt = (el.textContent || "").trim();
      if (txt && txt.length <= 8 && DURATION_BADGE_RE.test(txt)) {
        return parseDurationBadgeToMillis(txt);
      }
    }
    return 0;
  }

  function buildDomFallbackBundle(container, tweetId) {
    var info = getContainerAuthorAndText(container);
    var text = info.text;
    var author = info.author || "x_user";

    if (!text && container && container.querySelector) {
      var detailEl = container.querySelector('div[data-testid="card.layoutLarge.detail"]');
      if (detailEl && detailEl.innerText) {
        text = stripTco(detailEl.innerText);
      }
    }

    var thumbUrls = collectThumbUrlsFromContainer(container);
    var videoIdHints = [];
    var seenVids = {};
    function addVidHint(id) {
      if (id && !seenVids[id]) {
        seenVids[id] = true;
        videoIdHints.push(id);
      }
    }
    for (var t = 0; t < thumbUrls.length; t++) {
      var mIds = extractMediaIds(thumbUrls[t]);
      for (var mi = 0; mi < mIds.length; mi++) addVidHint(mIds[mi]);
    }

    var media = [];
    var seenUrls = {};
    function pushMedia(entry) {
      if (entry && entry.url && !seenUrls[entry.url]) {
        seenUrls[entry.url] = true;
        media.push(entry);
      }
    }

    var videoEls = container.querySelectorAll ? container.querySelectorAll("video") : [];
    var hasVideoEl = videoEls.length > 0 || !!(container.querySelector && container.querySelector(VIDEO_SELECTOR));
    var durationMillisHint = findDurationHint(container);

    for (var v = 0; v < videoEls.length; v++) {
      var vEl = videoEls[v];
      var poster = vEl.getAttribute("poster") || "";
      var directSrc = vEl.getAttribute("src") || "";
      var vidFromSrc = extractPrimaryVideoId(directSrc);
      if (vidFromSrc) addVidHint(vidFromSrc);

      if (directSrc && /^https?:\/\//i.test(directSrc) && directSrc.indexOf("blob:") !== 0) {
        pushMedia({
          kind: "video",
          thumbnailUrl: poster,
          url: directSrc,
          ext: "mp4",
          width: vEl.videoWidth || 0,
          height: vEl.videoHeight || 0,
          durationMillis: durationMillisHint,
          variants: [{
            label: isHlsUrl(directSrc) ? "HLS 高清" : "最高清",
            url: directSrc,
            bitrate: 0
          }]
        });
      }
      var sources = vEl.querySelectorAll ? vEl.querySelectorAll("source[src]") : [];
      for (var s = 0; s < sources.length; s++) {
        var sUrl = sources[s].getAttribute("src") || "";
        var vidFromSource = extractPrimaryVideoId(sUrl);
        if (vidFromSource) addVidHint(vidFromSource);
        if (sUrl && /^https?:\/\//i.test(sUrl) && sUrl.indexOf("blob:") !== 0) {
          pushMedia({
            kind: "video",
            thumbnailUrl: poster,
            url: sUrl,
            ext: "mp4",
            width: vEl.videoWidth || 0,
            height: vEl.videoHeight || 0,
            durationMillis: durationMillisHint,
            variants: [{
              label: isHlsUrl(sUrl) ? "HLS 高清" : "最高清",
              url: sUrl,
              bitrate: 0
            }]
          });
        }
      }
    }

    // Match sniffed streams in JS memory by videoIdHints
    if (media.length === 0 && videoIdHints.length > 0) {
      for (var h = 0; h < videoIdHints.length; h++) {
        var sniffed = streamByVideoId[videoIdHints[h]];
        if (sniffed && sniffed.length > 0) {
          pushMedia({
            kind: "video",
            thumbnailUrl: thumbUrls[0] || "",
            url: sniffed[0].url,
            ext: "mp4",
            width: 0,
            height: 0,
            durationMillis: durationMillisHint,
            variants: sniffed.slice()
          });
          break;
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
      tweetId: tweetId || "",
      author: author,
      text: text,
      media: media,
      videoIdHints: videoIdHints,
      thumbnailHints: thumbUrls.slice(0, 6),
      durationMillisHint: durationMillisHint,
      hasVideoElement: hasVideoEl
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

    var byText = findBundleByText(container);
    if (byText && (!preferVideo || hasVideoMedia(byText))) {
      return byText;
    }

    if (firstCached) return firstCached;
    if (byThumb) return byThumb;
    if (byText) return byText;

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

  function closestInside(el, matcher, stopAt) {
    var cur = el;
    while (cur && cur !== stopAt && cur !== document.body) {
      if (matcher(cur)) return cur;
      cur = cur.parentElement;
    }
    return null;
  }

  function isLinkElement(el) {
    if (!el || !el.tagName) return false;
    var tag = el.tagName.toUpperCase();
    if (tag === "A") return true;
    var role = el.getAttribute && el.getAttribute("role");
    return role === "link";
  }

  function isCardWrapperElement(el) {
    if (!el || !el.getAttribute) return false;
    return el.getAttribute("data-testid") === "card.wrapper";
  }

  function findSafeFabHost(mediaEl, stopAt) {
    var host = findVisibleMediaContainer(mediaEl, stopAt);
    if (!host) return null;

    // Never place the FAB inside an <a> or [role="link"] (ad click target)
    var linkAncestor = closestInside(host, isLinkElement, stopAt);
    if (linkAncestor && linkAncestor.parentElement && linkAncestor.parentElement !== document.body) {
      host = linkAncestor.parentElement;
    }

    // Prefer escaping card.wrapper so FAB sits outside React's card click tree
    var cardWrapper = closestInside(host, isCardWrapperElement, stopAt) || (isCardWrapperElement(host) ? host : null);
    if (cardWrapper) {
      var cwParent = cardWrapper.parentElement;
      if (cwParent && cwParent !== stopAt && cwParent !== document.body && cwParent.getBoundingClientRect && cardWrapper.getBoundingClientRect) {
        var cwRect = cardWrapper.getBoundingClientRect();
        var pRect = cwParent.getBoundingClientRect();
        if (Math.abs(pRect.height - cwRect.height) <= 48) {
          host = cwParent;
        } else {
          host = cardWrapper;
        }
      } else {
        host = cardWrapper;
      }
    }

    return host;
  }

  function computeFabBottomOffset(host) {
    if (!host || !host.querySelector) return 10;
    var detail = host.querySelector('div[data-testid="card.layoutLarge.detail"]');
    if (detail && detail.getBoundingClientRect) {
      var dRect = detail.getBoundingClientRect();
      if (dRect.height > 0) {
        return Math.min(Math.max(Math.round(dRect.height) + 10, 10), 96);
      }
    }
    return 10;
  }

  function isVideoCardElement(cardEl, scopeContainer) {
    if (!cardEl) return false;
    if (cardEl.querySelector && cardEl.querySelector(VIDEO_SELECTOR)) return true;
    if (findDurationHint(cardEl) > 0) return true;
    var bundle = findBundleByThumbs(cardEl);
    if (bundle && hasVideoMedia(bundle)) return true;
    if (scopeContainer) {
      var ids = collectTweetIdsFromContainer(scopeContainer);
      for (var i = 0; i < ids.length; i++) {
        if (tweetCache[ids[i]] && hasVideoMedia(tweetCache[ids[i]])) return true;
      }
    }
    return false;
  }

  function createFabButton(scopeContainer, preferVideo, bottomOffset) {
    var btn = document.createElement("button");
    btn.type = "button";
    btn.className = "fv-dl-fab";
    btn.setAttribute("aria-label", "下载推文媒体");
    btn.style.cssText = [
      "position:absolute",
      "right:10px",
      "bottom:" + (bottomOffset || 10) + "px",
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
      "touch-action:manipulation",
      "transition:transform 0.08s ease"
    ].join(";");
    btn.innerHTML =
      '<svg viewBox="0 0 24 24" width="20" height="20" fill="currentColor" aria-hidden="true">' +
      '<path d="M11 4h2v9.17l3.59-3.58L18 11l-6 6-6-6 1.41-1.41L11 13.17V4zm-6 14h14v2H5v-2z"/>' +
      "</svg>";

    var lastTriggerTs = 0;

    function stopOnly(ev) {
      ev.stopPropagation();
      if (ev.stopImmediatePropagation) ev.stopImmediatePropagation();
    }

    function stopAndPrevent(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      if (ev.stopImmediatePropagation) ev.stopImmediatePropagation();
    }

    function setPressed(pressed) {
      btn.style.transform = pressed ? "scale(0.9)" : "";
    }

    // Do NOT call preventDefault on touchstart/pointerdown so mobile WebView still dispatches click
    btn.addEventListener("pointerdown", function (ev) {
      setPressed(true);
      stopOnly(ev);
    }, true);
    btn.addEventListener("mousedown", function (ev) {
      setPressed(true);
      stopOnly(ev);
    }, true);
    btn.addEventListener("touchstart", function (ev) {
      setPressed(true);
      stopOnly(ev);
    }, true);
    btn.addEventListener("touchend", function (ev) {
      setPressed(false);
      stopOnly(ev);
    }, true);
    btn.addEventListener("touchcancel", function () {
      setPressed(false);
    }, true);
    btn.addEventListener("pointercancel", function () {
      setPressed(false);
    }, true);
    btn.addEventListener("pointerup", function (ev) {
      setPressed(false);
      stopAndPrevent(ev);
    }, true);
    btn.addEventListener("mouseup", function (ev) {
      setPressed(false);
      stopAndPrevent(ev);
    }, true);
    btn.addEventListener("auxclick", stopAndPrevent, true);
    btn.addEventListener("click", function (ev) {
      setPressed(false);
      stopAndPrevent(ev);
      var now = Date.now();
      if (now - lastTriggerTs < 350) return;
      lastTriggerTs = now;
      var bundle = resolveBundleForContainer(scopeContainer, preferVideo);
      if (window.AndroidBridge && window.AndroidBridge.onTweetDownloadClick) {
        window.AndroidBridge.onTweetDownloadClick(JSON.stringify(bundle));
      }
    }, true);

    return btn;
  }

  function ensureFabOnContainer(scopeContainer, targetContainer, preferVideo, bottomOffset) {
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
    targetContainer.appendChild(createFabButton(scopeContainer, preferVideo, bottomOffset));
  }

  function injectButtons() {
    var articles = document.querySelectorAll('article[data-testid="tweet"]');
    for (var i = 0; i < articles.length; i++) {
      var article = articles[i];
      var videoEl = article.querySelector(VIDEO_SELECTOR);
      var photoEl = article.querySelector('div[data-testid="tweetPhoto"]');
      var cardMediaEl = article.querySelector('div[data-testid="card.layoutLarge.media"]');
      var cardWrapperEl = article.querySelector('div[data-testid="card.wrapper"]');

      var isVideoCard = false;
      if (!videoEl && (cardMediaEl || cardWrapperEl)) {
        isVideoCard = isVideoCardElement(cardMediaEl || cardWrapperEl, article);
      }

      if (!videoEl && !photoEl && !isVideoCard) continue;

      var preferVideo = !!videoEl || isVideoCard;
      var mediaAnchor = videoEl || (isVideoCard ? (cardMediaEl || cardWrapperEl) : null);
      var targetContainer = mediaAnchor
        ? findSafeFabHost(mediaAnchor, article)
        : (photoEl && photoEl.parentElement && photoEl.parentElement.parentElement && photoEl.parentElement.parentElement !== article
            ? photoEl.parentElement.parentElement
            : findSafeFabHost(photoEl, article));

      if (!targetContainer && photoEl) {
        targetContainer = findSafeFabHost(photoEl, article);
      }
      if (targetContainer) {
        var bottomOffset = preferVideo ? computeFabBottomOffset(targetContainer) : 10;
        ensureFabOnContainer(article, targetContainer, preferVideo, bottomOffset);
      }
    }

    // Also support fullscreen / modal video viewers that do not wrap the video in article[data-testid="tweet"]
    var dialogs = document.querySelectorAll('div[aria-modal="true"], div[role="dialog"]');
    for (var d = 0; d < dialogs.length; d++) {
      var dialog = dialogs[d];
      if (dialog.querySelector('article[data-testid="tweet"]')) continue;
      var modalVideoEl = dialog.querySelector(VIDEO_SELECTOR);
      if (!modalVideoEl) continue;
      var modalTarget = findSafeFabHost(modalVideoEl, dialog);
      if (modalTarget) {
        ensureFabOnContainer(dialog, modalTarget, true, computeFabBottomOffset(modalTarget));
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
