(function () {
  if (!/Windows NT/i.test(navigator.userAgent || "")) return;
  if (window.__fvDesktopUaShimInstalled) return;
  window.__fvDesktopUaShimInstalled = true;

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
})();
