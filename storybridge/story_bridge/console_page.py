"""Zero-dependency, editorial-grade web control panel for StoryBridge served at GET /."""

LOCAL_CONSOLE_HTML = r"""<!doctype html>
<html lang="zh-CN" data-theme="day">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <meta name="color-scheme" content="light dark" />
  <title>StoryBridge 创作与模型控制台</title>
  <style>
    :root {
      --canvas: #F3F5F4;
      --surface: #FFFFFF;
      --surface-subtle: #EAEFED;
      --surface-hover: #E0E8E5;
      --surface-code: #F7F9F8;
      --ink: #16201E;
      --ink-secondary: #41524F;
      --ink-muted: #657774;
      --border: #D7E0DD;
      --border-strong: #B6C6C1;
      --accent: #1B5E52;
      --accent-hover: #144940;
      --accent-ink: #FFFFFF;
      --accent-soft: #E3F0EC;
      --accent-border: #B3D3C9;
      --tavern: #7D3349;
      --tavern-hover: #642639;
      --tavern-ink: #FFFFFF;
      --tavern-soft: #F6EAEE;
      --tavern-border: #DFBAC6;
      --danger: #B43838;
      --danger-soft: #FBECEC;
      --danger-border: #E9C1C1;
      --ok: #1E7A55;
      --ok-soft: #E5F4EC;
      --ok-border: #B7DFC9;
      --cover-bg: #152220;
      --cover-ink: #EDF3F1;
      --cover-muted: #9DB3AE;
      --cover-line: rgba(237, 243, 241, 0.11);
      --backdrop: rgba(16, 26, 24, 0.42);
      --shadow-sm: 0 1px 2px rgba(22, 32, 30, 0.05);
      --shadow-lg: 0 24px 64px rgba(15, 25, 23, 0.18);
      --radius-sm: 8px;
      --radius-md: 12px;
      --radius-lg: 16px;
      --font-serif: "Songti SC", "STSong", "Noto Serif CJK SC", "Source Han Serif SC", "SimSun", Georgia, serif;
      --font-sans: "PingFang SC", "Hiragino Sans GB", "HarmonyOS Sans SC", "MiSans", "Microsoft YaHei UI", -apple-system, BlinkMacSystemFont, sans-serif;
      --font-mono: ui-monospace, "JetBrains Mono", "Cascadia Mono", SFMono-Regular, Menlo, Consolas, monospace;
    }

    [data-theme="night"] {
      --canvas: #101514;
      --surface: #171F1D;
      --surface-subtle: #131A18;
      --surface-hover: #1E2826;
      --surface-code: #111716;
      --ink: #E7EEEC;
      --ink-secondary: #B4C3BF;
      --ink-muted: #7F938E;
      --border: #263330;
      --border-strong: #394C48;
      --accent: #4EB39E;
      --accent-hover: #64C4B0;
      --accent-ink: #0C1A17;
      --accent-soft: rgba(78, 179, 158, 0.14);
      --accent-border: rgba(78, 179, 158, 0.34);
      --tavern: #D4809A;
      --tavern-hover: #E297AE;
      --tavern-ink: #1C0A10;
      --tavern-soft: rgba(212, 128, 154, 0.14);
      --tavern-border: rgba(212, 128, 154, 0.34);
      --danger: #E57878;
      --danger-soft: rgba(229, 120, 120, 0.14);
      --danger-border: rgba(229, 120, 120, 0.34);
      --ok: #58C896;
      --ok-soft: rgba(88, 200, 150, 0.14);
      --ok-border: rgba(88, 200, 150, 0.34);
      --cover-bg: #0C1211;
      --cover-ink: #ECF2F0;
      --cover-muted: #8FA6A0;
      --cover-line: rgba(236, 242, 240, 0.08);
      --backdrop: rgba(4, 8, 7, 0.66);
      --shadow-sm: 0 1px 2px rgba(0, 0, 0, 0.24);
      --shadow-lg: 0 28px 72px rgba(0, 0, 0, 0.55);
    }

    *, *::before, *::after { box-sizing: border-box; }

    html, body {
      margin: 0;
      min-height: 100%;
      background: var(--canvas);
      color: var(--ink);
      font-family: var(--font-sans);
      font-size: 14px;
      line-height: 1.6;
      -webkit-font-smoothing: antialiased;
      text-rendering: optimizeLegibility;
    }

    .hidden { display: none !important; }

    .visually-hidden {
      position: absolute;
      clip-path: inset(50%);
      overflow: hidden;
      width: 1px;
      height: 1px;
      margin: -1px;
      padding: 0;
      border: 0;
      white-space: nowrap;
    }

    .tabular { font-variant-numeric: tabular-nums; }

    a { color: inherit; }

    :focus-visible {
      outline: 2px solid var(--accent);
      outline-offset: 2px;
    }

    /* Typography */
    h1, h2, h3 {
      margin: 0;
      color: var(--ink);
      font-weight: 600;
      letter-spacing: -0.01em;
    }

    .serif {
      font-family: var(--font-serif);
      font-weight: 600;
      letter-spacing: 0.01em;
    }

    .muted { color: var(--ink-muted); }
    .secondary { color: var(--ink-secondary); }

    /* Shared Buttons */
    button, a.btn {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 7px;
      min-height: 38px;
      padding: 0 15px;
      border-radius: var(--radius-sm);
      border: 1px solid transparent;
      font-family: inherit;
      font-size: 13.5px;
      font-weight: 500;
      line-height: 1;
      cursor: pointer;
      text-decoration: none;
      white-space: nowrap;
      transition: background-color 0.14s ease, border-color 0.14s ease, color 0.14s ease;
    }

    button:disabled { opacity: 0.48; cursor: not-allowed; }

    .btn-primary {
      background: var(--accent);
      color: var(--accent-ink);
    }
    .btn-primary:hover:not(:disabled) { background: var(--accent-hover); }

    .btn-tavern {
      background: var(--tavern);
      color: var(--tavern-ink);
    }
    .btn-tavern:hover:not(:disabled) { background: var(--tavern-hover); }

    .btn-outline {
      background: var(--surface);
      color: var(--ink);
      border-color: var(--border);
    }
    .btn-outline:hover:not(:disabled) {
      background: var(--surface-subtle);
      border-color: var(--border-strong);
    }

    .btn-quiet {
      background: transparent;
      color: var(--ink-secondary);
    }
    .btn-quiet:hover:not(:disabled) {
      background: var(--surface-hover);
      color: var(--ink);
    }

    .btn-danger {
      background: var(--danger-soft);
      color: var(--danger);
      border-color: var(--danger-border);
    }
    .btn-danger:hover:not(:disabled) {
      background: var(--danger);
      color: #FFFFFF;
      border-color: var(--danger);
    }

    .btn-sm {
      min-height: 32px;
      padding: 0 11px;
      font-size: 12.5px;
    }

    .btn-icon {
      width: 34px;
      min-height: 34px;
      padding: 0;
    }

    .icon {
      width: 16px;
      height: 16px;
      flex-shrink: 0;
      stroke: currentColor;
      fill: none;
      stroke-width: 1.75;
      stroke-linecap: round;
      stroke-linejoin: round;
    }

    /* Form Controls */
    .field {
      display: flex;
      flex-direction: column;
      gap: 6px;
      margin-bottom: 16px;
    }
    .field:last-child { margin-bottom: 0; }

    .field label {
      font-size: 13px;
      font-weight: 500;
      color: var(--ink-secondary);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
    }

    .field-hint {
      font-size: 12px;
      color: var(--ink-muted);
      line-height: 1.5;
    }

    input[type="text"],
    input[type="password"],
    input[type="url"],
    input[type="number"],
    input[type="search"],
    select,
    textarea {
      width: 100%;
      min-height: 42px;
      padding: 9px 12px;
      border-radius: var(--radius-sm);
      border: 1px solid var(--border);
      background: var(--surface);
      color: var(--ink);
      font: inherit;
      font-size: max(14px, 1em);
      line-height: 1.45;
      transition: border-color 0.14s ease, box-shadow 0.14s ease;
    }

    textarea {
      min-height: 76px;
      resize: vertical;
    }

    select {
      appearance: none;
      padding-right: 34px;
      background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='16' height='16' viewBox='0 0 24 24' fill='none' stroke='%23657774' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='m6 9 6 6 6-6'/%3E%3C/svg%3E");
      background-repeat: no-repeat;
      background-position: right 11px center;
      cursor: pointer;
    }

    input:focus, select:focus, textarea:focus {
      outline: none;
      border-color: var(--accent);
      box-shadow: 0 0 0 3px var(--accent-soft);
    }

    input:user-invalid, select:user-invalid, textarea:user-invalid {
      border-color: var(--danger);
    }

    input[type="range"] {
      width: 100%;
      height: 6px;
      accent-color: var(--accent);
      cursor: pointer;
    }

    .input-wrap {
      position: relative;
      display: flex;
      align-items: center;
    }

    .input-wrap input {
      padding-right: 42px;
    }

    .input-eye {
      position: absolute;
      right: 4px;
      width: 34px;
      min-height: 34px;
      padding: 0;
      border: none;
      background: transparent;
      color: var(--ink-muted);
      border-radius: 6px;
    }
    .input-eye:hover {
      color: var(--ink);
      background: var(--surface-subtle);
    }

    fieldset.form-section {
      border: none;
      margin: 0 0 22px;
      padding: 0 0 20px;
      border-bottom: 1px solid var(--border);
    }
    fieldset.form-section:last-of-type {
      border-bottom: none;
      margin-bottom: 0;
      padding-bottom: 0;
    }
    fieldset.form-section legend {
      font-size: 13px;
      font-weight: 600;
      color: var(--ink);
      margin-bottom: 12px;
      padding: 0;
    }

    /* ==================== 1. LOGIN GATE ==================== */
    .login-layout {
      min-height: 100vh;
      display: grid;
      grid-template-columns: minmax(0, 1.05fr) minmax(0, 1fr);
      background: var(--surface);
    }

    .login-cover {
      position: relative;
      background: var(--cover-bg);
      color: var(--cover-ink);
      padding: 56px 56px 48px;
      display: flex;
      flex-direction: column;
      justify-content: space-between;
      overflow: hidden;
    }

    .login-cover::before {
      content: "";
      position: absolute;
      inset: 0;
      background-image:
        linear-gradient(to right, var(--cover-line) 1px, transparent 1px),
        linear-gradient(to bottom, var(--cover-line) 1px, transparent 1px);
      background-size: 64px 64px;
      mask-image: radial-gradient(ellipse 85% 75% at 20% 20%, #000 35%, transparent 100%);
      pointer-events: none;
    }

    .cover-top, .cover-body, .cover-foot {
      position: relative;
      z-index: 1;
    }

    .brand-lockup {
      display: inline-flex;
      align-items: center;
      gap: 11px;
    }

    .brand-mark {
      width: 34px;
      height: 34px;
      border-radius: 9px;
      background: var(--accent);
      color: var(--accent-ink);
      display: inline-flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
    }

    .login-cover .brand-mark {
      background: rgba(237, 243, 241, 0.12);
      border: 1px solid rgba(237, 243, 241, 0.22);
      color: var(--cover-ink);
    }

    .brand-name {
      font-family: var(--font-serif);
      font-size: 19px;
      font-weight: 600;
      letter-spacing: 0.02em;
    }

    .cover-body {
      max-width: 460px;
      margin: 48px 0;
    }

    .cover-title {
      font-family: var(--font-serif);
      font-size: clamp(28px, 3.1vw, 37px);
      line-height: 1.32;
      color: var(--cover-ink);
      font-weight: 600;
      margin-bottom: 18px;
      text-wrap: balance;
    }

    .cover-lead {
      font-size: 15px;
      line-height: 1.7;
      color: var(--cover-muted);
      margin: 0;
    }

    .cover-pillars {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: 18px;
      padding-top: 26px;
      border-top: 1px solid rgba(237, 243, 241, 0.14);
    }

    .pillar-title {
      font-size: 13px;
      font-weight: 600;
      color: var(--cover-ink);
      margin-bottom: 4px;
    }

    .pillar-desc {
      font-size: 12px;
      line-height: 1.5;
      color: var(--cover-muted);
    }

    .login-panel {
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 48px 36px;
      background: var(--surface);
    }

    .login-box {
      width: 100%;
      max-width: 380px;
    }

    .private-tag {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 4px 10px;
      border-radius: 999px;
      font-size: 12px;
      font-weight: 500;
      background: var(--accent-soft);
      color: var(--accent);
      border: 1px solid var(--accent-border);
      margin-bottom: 18px;
    }

    .login-box h1 {
      font-family: var(--font-serif);
      font-size: 26px;
      margin-bottom: 8px;
    }

    .login-sub {
      margin: 0 0 26px;
      color: var(--ink-muted);
      font-size: 13.5px;
    }

    .login-submit {
      width: 100%;
      min-height: 44px;
      margin-top: 6px;
      font-size: 14.5px;
    }

    .inline-msg {
      margin-top: 12px;
      font-size: 13px;
      min-height: 20px;
      line-height: 1.5;
    }
    .inline-msg.ok { color: var(--ok); }
    .inline-msg.err { color: var(--danger); }

    /* ==================== 2. STUDIO SHELL ==================== */
    .studio-shell {
      min-height: 100vh;
      display: grid;
      grid-template-columns: 256px minmax(0, 1fr);
    }

    .sidebar {
      position: sticky;
      top: 0;
      height: 100vh;
      background: var(--surface-subtle);
      border-right: 1px solid var(--border);
      padding: 24px 16px 20px;
      display: flex;
      flex-direction: column;
      gap: 20px;
      overflow-y: auto;
    }

    .sidebar-brand {
      padding: 0 8px;
      display: flex;
      align-items: center;
      justify-content: space-between;
    }

    .account-chip {
      padding: 10px 12px;
      border-radius: var(--radius-md);
      background: var(--surface);
      border: 1px solid var(--border);
    }

    .account-name {
      font-size: 13.5px;
      font-weight: 600;
      color: var(--ink);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
    }

    .account-meta {
      font-size: 12px;
      color: var(--ink-muted);
      margin-top: 2px;
    }

    .slot-pill {
      font-size: 11px;
      font-weight: 600;
      padding: 2px 7px;
      border-radius: 999px;
      background: var(--accent-soft);
      color: var(--accent);
    }

    .nav-group {
      display: flex;
      flex-direction: column;
      gap: 4px;
    }

    .nav-label {
      font-size: 11.5px;
      font-weight: 600;
      color: var(--ink-muted);
      padding: 0 10px 6px;
    }

    .nav-item {
      width: 100%;
      justify-content: flex-start;
      min-height: 40px;
      padding: 0 12px;
      border-radius: var(--radius-sm);
      background: transparent;
      color: var(--ink-secondary);
      border: 1px solid transparent;
      font-weight: 500;
    }
    .nav-item:hover {
      background: var(--surface-hover);
      color: var(--ink);
    }
    .nav-item[aria-current="page"] {
      background: var(--surface);
      color: var(--accent);
      border-color: var(--border);
      font-weight: 600;
      box-shadow: var(--shadow-sm);
    }

    .nav-count {
      margin-left: auto;
      font-size: 11.5px;
      padding: 1px 7px;
      border-radius: 999px;
      background: var(--surface-subtle);
      color: var(--ink-muted);
      font-variant-numeric: tabular-nums;
    }
    .nav-item[aria-current="page"] .nav-count {
      background: var(--accent-soft);
      color: var(--accent);
    }

    .quick-launch {
      padding-top: 14px;
      border-top: 1px solid var(--border);
      display: flex;
      flex-direction: column;
      gap: 6px;
    }

    .launch-mini {
      width: 100%;
      justify-content: space-between;
      min-height: 36px;
      padding: 0 11px;
      font-size: 13px;
      background: var(--surface);
      border: 1px solid var(--border);
      color: var(--ink);
    }
    .launch-mini:hover { border-color: var(--border-strong); background: var(--surface); }
    .launch-mini .dot {
      width: 8px;
      height: 8px;
      border-radius: 50%;
      background: var(--accent);
      flex-shrink: 0;
    }
    .launch-mini.is-tavern .dot { background: var(--tavern); }

    .sidebar-foot {
      margin-top: auto;
      padding-top: 14px;
      border-top: 1px solid var(--border);
      display: flex;
      flex-direction: column;
      gap: 8px;
    }

    .health-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 0 6px;
      font-size: 12px;
      color: var(--ink-muted);
    }

    .status-dot {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      color: var(--ok);
      font-weight: 500;
    }
    .status-dot::before {
      content: "";
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: var(--ok);
    }

    .foot-actions {
      display: flex;
      gap: 6px;
    }
    .foot-actions button, .foot-actions a.btn {
      flex: 1;
      min-height: 34px;
      font-size: 12.5px;
      padding: 0 8px;
    }

    /* Main Stage */
    .main-stage {
      min-width: 0;
      padding: 36px 48px 72px;
    }

    .stage-inner {
      max-width: 960px;
      margin: 0 auto;
    }

    .page-header {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      justify-content: space-between;
      gap: 16px;
      margin-bottom: 26px;
    }

    .page-header h1 {
      font-family: var(--font-serif);
      font-size: 28px;
      line-height: 1.25;
      margin-bottom: 6px;
    }

    .page-desc {
      margin: 0;
      max-width: 62ch;
      font-size: 13.5px;
      color: var(--ink-muted);
    }

    /* Telemetry Strip */
    .telemetry-strip {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      margin-bottom: 24px;
      overflow: hidden;
    }

    .telemetry-cell {
      padding: 14px 18px;
      border-right: 1px solid var(--border);
    }
    .telemetry-cell:last-child { border-right: none; }

    .telemetry-label {
      font-size: 12px;
      color: var(--ink-muted);
      margin-bottom: 4px;
    }

    .telemetry-val {
      font-size: 18px;
      font-weight: 600;
      color: var(--ink);
      font-variant-numeric: tabular-nums;
    }
    .telemetry-val.small { font-size: 14px; font-weight: 600; padding-top: 3px; }

    /* Surface Panel */
    .panel {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-lg);
      padding: 24px;
      margin-bottom: 20px;
    }

    .panel-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      margin-bottom: 18px;
    }

    .panel-title {
      font-size: 16px;
      font-weight: 600;
      margin-bottom: 3px;
    }

    .panel-sub {
      font-size: 13px;
      color: var(--ink-muted);
      margin: 0;
    }

    /* Empty State Starter Grid */
    .starter-intro {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      padding-bottom: 18px;
      margin-bottom: 18px;
      border-bottom: 1px solid var(--border);
    }

    .starter-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
      gap: 12px;
    }

    .starter-btn {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      justify-content: space-between;
      gap: 10px;
      width: 100%;
      min-height: 102px;
      padding: 15px 16px;
      text-align: left;
      white-space: normal;
      background: var(--canvas);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      color: var(--ink);
    }
    .starter-btn:hover {
      background: var(--surface);
      border-color: var(--accent);
      box-shadow: var(--shadow-sm);
    }

    .starter-top {
      width: 100%;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
    }
    .starter-name { font-size: 14px; font-weight: 600; }
    .starter-cw {
      font-size: 11px;
      font-weight: 600;
      padding: 2px 7px;
      border-radius: 999px;
      background: var(--accent-soft);
      color: var(--accent);
    }
    .starter-meta {
      font-size: 12px;
      color: var(--ink-muted);
      line-height: 1.45;
    }

    /* Provider Cards */
    .provider-stack {
      display: flex;
      flex-direction: column;
      gap: 14px;
    }

    .provider-item {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-lg);
      padding: 20px 22px;
      transition: border-color 0.14s ease;
    }
    .provider-item:hover { border-color: var(--border-strong); }
    .provider-item.is-paused { opacity: 0.68; }

    .provider-head {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      justify-content: space-between;
      gap: 14px;
      margin-bottom: 12px;
    }

    .provider-ident {
      display: flex;
      flex-direction: column;
      gap: 4px;
      min-width: 0;
    }

    .provider-title-row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px;
    }

    .provider-name {
      font-size: 16px;
      font-weight: 600;
      color: var(--ink);
    }

    .provider-url {
      font-family: var(--font-mono);
      font-size: 12px;
      color: var(--ink-muted);
      word-break: break-all;
    }

    .provider-actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 6px;
    }

    .tag {
      display: inline-flex;
      align-items: center;
      gap: 5px;
      padding: 2px 9px;
      border-radius: 999px;
      font-size: 11.5px;
      font-weight: 500;
      background: var(--surface-subtle);
      color: var(--ink-secondary);
      border: 1px solid var(--border);
    }
    .tag-ok {
      background: var(--ok-soft);
      color: var(--ok);
      border-color: var(--ok-border);
    }
    .tag-accent {
      background: var(--accent-soft);
      color: var(--accent);
      border-color: var(--accent-border);
    }

    .param-bar {
      display: flex;
      flex-wrap: wrap;
      gap: 14px;
      padding: 10px 14px;
      border-radius: var(--radius-sm);
      background: var(--canvas);
      border: 1px solid var(--border);
      font-size: 12.5px;
      color: var(--ink-secondary);
      margin-bottom: 12px;
    }
    .param-bar b {
      color: var(--ink);
      font-weight: 600;
      font-variant-numeric: tabular-nums;
    }

    .model-tags {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
    }

    .model-tag {
      min-height: 28px;
      padding: 0 10px;
      border-radius: 6px;
      background: var(--surface-code);
      border: 1px solid var(--border);
      color: var(--ink);
      font-family: var(--font-mono);
      font-size: 12px;
      font-weight: 500;
    }
    .model-tag:hover {
      border-color: var(--accent);
      color: var(--accent);
      background: var(--accent-soft);
    }

    .test-output {
      margin-top: 12px;
      padding: 11px 14px;
      border-radius: var(--radius-sm);
      font-size: 12.5px;
      line-height: 1.55;
      border: 1px solid var(--border);
      background: var(--canvas);
    }
    .test-output.ok {
      background: var(--ok-soft);
      border-color: var(--ok-border);
      color: var(--ok);
    }
    .test-output.err {
      background: var(--danger-soft);
      border-color: var(--danger-border);
      color: var(--danger);
    }

    /* Switch control */
    .switch-label {
      display: inline-flex;
      align-items: center;
      gap: 7px;
      font-size: 12.5px;
      color: var(--ink-secondary);
      cursor: pointer;
      padding: 4px 6px;
      border-radius: 6px;
    }
    .switch-label input {
      appearance: none;
      width: 34px;
      height: 20px;
      border-radius: 999px;
      background: var(--border-strong);
      position: relative;
      cursor: pointer;
      transition: background-color 0.16s ease;
      margin: 0;
      flex-shrink: 0;
    }
    .switch-label input::after {
      content: "";
      position: absolute;
      top: 2px;
      left: 2px;
      width: 16px;
      height: 16px;
      border-radius: 50%;
      background: #FFFFFF;
      transition: transform 0.16s ease;
    }
    .switch-label input:checked { background: var(--accent); }
    .switch-label input:checked::after { transform: translateX(14px); }

    /* Role Routing Grid */
    .role-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 16px;
    }

    .role-card {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      padding: 18px 20px;
      display: flex;
      flex-direction: column;
      gap: 10px;
    }

    .role-title {
      font-size: 15px;
      font-weight: 600;
    }

    .role-desc {
      font-size: 12.5px;
      color: var(--ink-muted);
      margin: 0;
    }

    .role-spec {
      font-size: 12px;
      color: var(--accent);
      min-height: 18px;
      font-variant-numeric: tabular-nums;
    }

    /* Gateway Vault */
    .vault-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 16px;
    }

    .vault-box {
      background: var(--canvas);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      padding: 16px;
      display: flex;
      flex-direction: column;
      gap: 10px;
    }

    .vault-label {
      font-size: 12.5px;
      font-weight: 600;
      color: var(--ink-secondary);
    }

    .code-row {
      display: flex;
      align-items: center;
      gap: 8px;
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-sm);
      padding: 8px 10px;
    }

    .code-text {
      flex: 1;
      min-width: 0;
      font-family: var(--font-mono);
      font-size: 12.5px;
      color: var(--ink);
      word-break: break-all;
    }

    .guide-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 14px;
      margin-top: 16px;
    }

    .guide-card {
      padding: 16px 18px;
      border-radius: var(--radius-md);
      border: 1px solid var(--border);
      background: var(--canvas);
    }
    .guide-card h3 { font-size: 14px; margin-bottom: 6px; }
    .guide-card p { margin: 0; font-size: 12.5px; color: var(--ink-muted); line-height: 1.6; }

    /* Workbench & Assets */
    .desk-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 16px;
      margin-bottom: 24px;
    }

    .desk-card {
      background: var(--surface);
      border: 1px solid var(--border);
      border-top: 3px solid var(--accent);
      border-radius: var(--radius-lg);
      padding: 24px;
      display: flex;
      flex-direction: column;
      justify-content: space-between;
      gap: 18px;
    }
    .desk-card.is-tavern { border-top-color: var(--tavern); }

    .desk-kicker {
      font-size: 12px;
      font-weight: 600;
      color: var(--accent);
      margin-bottom: 6px;
    }
    .desk-card.is-tavern .desk-kicker { color: var(--tavern); }

    .desk-card h2 {
      font-family: var(--font-serif);
      font-size: 22px;
      margin-bottom: 8px;
    }

    .desk-card p {
      margin: 0;
      font-size: 13.5px;
      color: var(--ink-muted);
      line-height: 1.65;
    }

    .asset-tabs {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: 10px;
      margin-bottom: 16px;
    }

    .asset-tab {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 4px;
      padding: 14px 16px;
      height: auto;
      background: var(--canvas);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      color: var(--ink);
    }
    .asset-tab:hover { border-color: var(--border-strong); }
    .asset-tab[aria-selected="true"] {
      background: var(--accent-soft);
      border-color: var(--accent);
      color: var(--accent);
    }
    .asset-tab b {
      font-size: 22px;
      line-height: 1.1;
      font-variant-numeric: tabular-nums;
    }
    .asset-tab span {
      font-size: 12.5px;
      color: var(--ink-secondary);
    }
    .asset-tab[aria-selected="true"] span { color: var(--accent); }

    .asset-list {
      border-top: 1px solid var(--border);
      padding-top: 14px;
    }

    .asset-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      padding: 10px 12px;
      border-radius: var(--radius-sm);
    }
    .asset-row:hover { background: var(--canvas); }
    .asset-row-title { font-weight: 500; color: var(--ink); }
    .asset-row-meta { font-size: 12px; color: var(--ink-muted); }

    /* ==================== 3. NATIVE DIALOGS ==================== */
    dialog {
      border: none;
      padding: 0;
      color: var(--ink);
      background: var(--surface);
      max-height: 100vh;
    }

    dialog:modal {
      overscroll-behavior: contain;
    }

    dialog::backdrop {
      background: var(--backdrop);
      overflow: hidden;
      overscroll-behavior: contain;
    }

    /* Slide-over Provider Drawer */
    dialog.drawer {
      margin: 0 0 0 auto;
      width: min(600px, 100vw);
      height: 100vh;
      max-height: 100vh;
      border-left: 1px solid var(--border);
      box-shadow: var(--shadow-lg);
      opacity: 0;
      transform: translateX(24px);
      transition: opacity 0.2s ease, transform 0.22s cubic-bezier(0.16, 1, 0.3, 1), overlay 0.2s allow-discrete, display 0.2s allow-discrete;
    }

    dialog.drawer[open] {
      display: flex;
      flex-direction: column;
      opacity: 1;
      transform: translateX(0);
    }

    @starting-style {
      dialog.drawer[open] {
        opacity: 0;
        transform: translateX(24px);
      }
    }

    .drawer-head {
      padding: 20px 24px;
      border-bottom: 1px solid var(--border);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      flex-shrink: 0;
    }
    .drawer-head h1 {
      font-family: var(--font-serif);
      font-size: 20px;
    }

    .drawer-body {
      padding: 22px 24px;
      overflow-y: auto;
      flex: 1;
    }

    .drawer-foot {
      padding: 16px 24px;
      border-top: 1px solid var(--border);
      background: var(--canvas);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      flex-shrink: 0;
    }

    .chip-group {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
      margin-top: 6px;
    }

    .chip-btn {
      min-height: 30px;
      padding: 0 11px;
      border-radius: 999px;
      font-size: 12px;
      font-weight: 500;
      background: var(--canvas);
      color: var(--ink-secondary);
      border: 1px solid var(--border);
    }
    .chip-btn:hover {
      border-color: var(--accent);
      color: var(--accent);
    }
    .chip-btn.active {
      background: var(--accent-soft);
      border-color: var(--accent);
      color: var(--accent);
      font-weight: 600;
    }

    .model-picker {
      max-height: 176px;
      overflow-y: auto;
      padding: 10px;
      margin-top: 8px;
      border-radius: var(--radius-sm);
      border: 1px solid var(--border);
      background: var(--canvas);
    }

    details.adv-panel {
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      background: var(--canvas);
      padding: 14px 16px;
    }

    details.adv-panel summary {
      cursor: pointer;
      list-style: none;
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      font-size: 13.5px;
      font-weight: 600;
      color: var(--ink);
    }
    details.adv-panel summary::-webkit-details-marker { display: none; }

    .adv-content {
      margin-top: 16px;
      padding-top: 16px;
      border-top: 1px solid var(--border);
    }

    .grid-2 {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 12px;
    }

    .grid-3 {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: 12px;
    }

    /* Confirm Modal */
    dialog.confirm-modal {
      margin: auto;
      width: min(420px, calc(100vw - 32px));
      border-radius: var(--radius-lg);
      border: 1px solid var(--border);
      box-shadow: var(--shadow-lg);
      padding: 24px;
    }

    dialog.confirm-modal h1 {
      font-family: var(--font-serif);
      font-size: 19px;
      margin-bottom: 10px;
    }

    dialog.confirm-modal p {
      margin: 0 0 22px;
      font-size: 13.5px;
      color: var(--ink-secondary);
      line-height: 1.6;
    }

    .confirm-actions {
      display: flex;
      justify-content: flex-end;
      gap: 10px;
    }

    /* ==================== 4. TOAST NOTIFICATIONS ==================== */
    .toast-region {
      position: fixed;
      right: 22px;
      bottom: 22px;
      z-index: 50;
      display: flex;
      flex-direction: column;
      gap: 8px;
      max-width: min(380px, calc(100vw - 32px));
      pointer-events: none;
    }

    .toast-item {
      pointer-events: auto;
      position: static;
      inset: auto;
      margin: 0;
      padding: 12px 14px;
      border-radius: var(--radius-md);
      background: var(--ink);
      color: var(--surface);
      border: 1px solid rgba(255, 255, 255, 0.08);
      box-shadow: var(--shadow-lg);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      font-size: 13px;
      line-height: 1.45;
    }
    .toast-item.is-err {
      background: var(--danger);
      color: #FFFFFF;
    }
    .toast-close {
      min-height: 26px;
      width: 26px;
      padding: 0;
      border-radius: 6px;
      background: transparent;
      color: inherit;
      opacity: 0.78;
    }
    .toast-close:hover { opacity: 1; background: rgba(255, 255, 255, 0.14); }

    /* ==================== 5. RESPONSIVE & REDUCED MOTION ==================== */
    @media (max-width: 920px) {
      .login-layout { grid-template-columns: 1fr; }
      .login-cover { padding: 32px 24px; }
      .cover-body { margin: 24px 0; }
      .cover-pillars { grid-template-columns: 1fr; gap: 12px; }
      .login-panel { padding: 36px 24px 48px; }

      .studio-shell { grid-template-columns: 1fr; }
      .sidebar {
        position: static;
        height: auto;
        border-right: none;
        border-bottom: 1px solid var(--border);
        padding: 16px;
        gap: 14px;
      }
      .nav-group {
        flex-direction: row;
        overflow-x: auto;
        gap: 6px;
      }
      .nav-label, .quick-launch { display: none; }
      .nav-item { width: auto; flex-shrink: 0; }
      .sidebar-foot {
        margin-top: 0;
        padding-top: 10px;
        flex-direction: row;
        align-items: center;
        justify-content: space-between;
      }
      .main-stage { padding: 24px 18px 56px; }
      .telemetry-strip { grid-template-columns: repeat(2, minmax(0, 1fr)); }
      .telemetry-cell:nth-child(2) { border-right: none; }
      .telemetry-cell:nth-child(1),
      .telemetry-cell:nth-child(2) { border-bottom: 1px solid var(--border); }
      .role-grid, .vault-grid, .guide-grid, .desk-grid, .grid-2, .grid-3 {
        grid-template-columns: 1fr;
      }
      .asset-tabs { grid-template-columns: repeat(2, minmax(0, 1fr)); }
    }

    @media (pointer: coarse) {
      input[type="text"],
      input[type="password"],
      input[type="url"],
      input[type="number"],
      input[type="search"],
      select,
      button {
        min-height: 44px;
      }
    }

    @media (prefers-reduced-motion: reduce) {
      *, *::before, *::after {
        transition-duration: 0.01ms !important;
        animation-duration: 0.01ms !important;
      }
    }
  </style>
</head>
<body>
  <div id="srAnnounce" class="visually-hidden" aria-live="polite"></div>
  <div id="toastRegion" class="toast-region" role="region" aria-label="系统通知"></div>

  <!-- ==================== VIEW A: LOGIN GATE ==================== -->
  <main id="loginView" class="login-layout">
    <section class="login-cover" aria-label="关于 StoryBridge">
      <div class="cover-top">
        <div class="brand-lockup">
          <span class="brand-mark" aria-hidden="true">
            <svg class="icon" viewBox="0 0 24 24"><path d="M3 17h18"/><path d="M5 17v-3a7 7 0 0 1 14 0v3"/><path d="M9 17v-2a3 3 0 0 1 6 0v2"/></svg>
          </span>
          <span class="brand-name">StoryBridge</span>
        </div>
      </div>

      <div class="cover-body">
        <h2 class="cover-title">长文创作与 NativeTavern<br />统一控制中枢</h2>
        <p class="cover-lead">
          把多平台大模型密钥、长文防截断参数、手机端模型分工，以及小说工坊与 NativeTavern 的隔离工作台，收拢在一处安静可靠的私人空间。
        </p>
      </div>

      <div class="cover-foot cover-pillars">
        <div>
          <div class="pillar-title">多平台密钥托管</div>
          <div class="pillar-desc">服务端加密存储，默认 256K 上下文与 32768 输出防截断。</div>
        </div>
        <div>
          <div class="pillar-title">全端实时同步</div>
          <div class="pillar-desc">勾选的模型即刻同步到手机 App 与聚合 OpenAI 接口。</div>
        </div>
        <div>
          <div class="pillar-title">无感单点直达</div>
          <div class="pillar-desc">一次验证即可进入小说工坊与 NativeTavern 隔离槽位。</div>
        </div>
      </div>
    </section>

    <section class="login-panel" aria-labelledby="loginTitle">
      <div class="login-box">
        <div class="private-tag">
          <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><rect x="4" y="11" width="16" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/></svg>
          私有安全控制台
        </div>
        <h1 id="loginTitle">登录控制台</h1>
        <p class="login-sub">验证你的隔离槽位身份以管理模型密钥与双端工作台。</p>

        <div id="demoHintBox" class="hidden" style="margin-bottom:18px">
          <div class="field-hint" style="margin-bottom:6px">本地演示槽位快捷填充</div>
          <div class="chip-group" id="demoChips">
            <button type="button" class="chip-btn" data-action="fill-demo" data-u="alice" data-p="alice123">槽位 1 alice</button>
            <button type="button" class="chip-btn" data-action="fill-demo" data-u="bob" data-p="bob123">槽位 2 bob</button>
            <button type="button" class="chip-btn" data-action="fill-demo" data-u="carol" data-p="carol123">槽位 3 carol</button>
          </div>
        </div>

        <form id="loginForm" method="post" novalidate>
          <div class="field">
            <label for="loginUser">管理员账号</label>
            <input id="loginUser" name="username" type="text" placeholder="输入账号" autocomplete="username" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="next" required />
          </div>

          <div class="field">
            <label for="loginPass">登录密码</label>
            <div class="input-wrap">
              <input id="loginPass" name="password" type="password" placeholder="输入密码" autocomplete="current-password" enterkeyhint="done" required />
              <button type="button" class="input-eye" data-action="toggle-eye" data-target="loginPass" aria-pressed="false" aria-label="显示密码">
                <svg class="icon" viewBox="0 0 24 24"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z"/><circle cx="12" cy="12" r="3"/></svg>
              </button>
            </div>
          </div>

          <div id="accessCodeWrap" class="field hidden">
            <label for="loginCode">面板访问口令</label>
            <div class="input-wrap">
              <input id="loginCode" name="access_code" type="password" placeholder="输入服务器配置的访问口令" autocomplete="off" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="done" />
              <button type="button" class="input-eye" data-action="toggle-eye" data-target="loginCode" aria-pressed="false" aria-label="显示访问口令">
                <svg class="icon" viewBox="0 0 24 24"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z"/><circle cx="12" cy="12" r="3"/></svg>
              </button>
            </div>
            <span class="field-hint">仅公网 Web 控制台需要此口令，不影响手机 App 登录。</span>
          </div>

          <button id="loginBtn" type="submit" class="btn-primary login-submit">进入控制台</button>
          <div id="loginStatus" class="inline-msg" role="status" aria-live="polite"></div>
        </form>
      </div>
    </section>
  </main>

  <!-- ==================== VIEW B: MAIN STUDIO ==================== -->
  <div id="appView" class="studio-shell hidden">
    <aside class="sidebar" aria-label="控制台侧栏">
      <div class="sidebar-brand">
        <div class="brand-lockup">
          <span class="brand-mark" aria-hidden="true">
            <svg class="icon" viewBox="0 0 24 24"><path d="M3 17h18"/><path d="M5 17v-3a7 7 0 0 1 14 0v3"/><path d="M9 17v-2a3 3 0 0 1 6 0v2"/></svg>
          </span>
          <span class="brand-name">StoryBridge</span>
        </div>
      </div>

      <div class="account-chip">
        <div class="account-name">
          <span id="accountDisplayName">主创账号</span>
          <span id="accountSlotBadge" class="slot-pill tabular">槽位 1</span>
        </div>
        <div id="accountUsername" class="account-meta">owner</div>
      </div>

      <nav class="nav-group" aria-label="主功能导航">
        <div class="nav-label">模型与创作</div>
        <button type="button" class="nav-item" data-nav="providers" aria-current="page">
          <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2 2 7l10 5 10-5-10-5Z"/><path d="m2 12 10 5 10-5"/><path d="m2 17 10 5 10-5"/></svg>
          模型平台
          <span id="navProviderCount" class="nav-count">0</span>
        </button>
        <button type="button" class="nav-item" data-nav="prefs">
          <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M4 21v-7"/><path d="M4 10V3"/><path d="M12 21v-9"/><path d="M12 8V3"/><path d="M20 21v-5"/><path d="M20 12V3"/><path d="M2 14h4"/><path d="M10 8h4"/><path d="M18 16h4"/></svg>
          模型分工
          <span id="navModelCount" class="nav-count">0</span>
        </button>
        <button type="button" class="nav-item" data-nav="gateway">
          <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M15 7h3a5 5 0 0 1 0 10h-3"/><path d="M9 17H6a5 5 0 0 1 0-10h3"/><path d="M8 12h8"/></svg>
          聚合网关
        </button>
        <button type="button" class="nav-item" data-nav="workbench">
          <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M4 19.5v-15A2.5 2.5 0 0 1 6.5 2H20v20H6.5a2.5 2.5 0 0 1 0-5H20"/></svg>
          工作台与资产
        </button>
      </nav>

      <div class="quick-launch">
        <div class="nav-label">直达工作台</div>
        <button type="button" class="launch-mini" data-action="open-workbench" data-target="novel">
          <span style="display:inline-flex;align-items:center;gap:8px"><span class="dot"></span>小说工坊</span>
          <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M15 3h6v6"/><path d="M10 14 21 3"/><path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"/></svg>
        </button>
        <button type="button" class="launch-mini is-tavern" data-action="open-workbench" data-target="tavern">
          <span style="display:inline-flex;align-items:center;gap:8px"><span class="dot"></span>NativeTavern</span>
          <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M15 3h6v6"/><path d="M10 14 21 3"/><path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"/></svg>
        </button>
      </div>

      <div class="sidebar-foot">
        <div class="health-row">
          <span class="status-dot">服务在线</span>
          <a id="docsLink" class="hidden muted" href="/docs" target="_blank" rel="noopener">API 文档</a>
        </div>
        <div class="foot-actions">
          <button type="button" id="themeToggleBtn" class="btn-outline" data-action="toggle-theme" aria-label="切换明暗主题">
            <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg>
            <span id="themeToggleText">夜读</span>
          </button>
          <button type="button" class="btn-outline" data-action="logout">退出</button>
        </div>
      </div>
    </aside>

    <main class="main-stage">
      <div class="stage-inner">

        <!-- SECTION 1: PROVIDERS -->
        <section id="view-providers" aria-labelledby="providersHeading">
          <div class="page-header">
            <div>
              <h1 id="providersHeading">模型平台</h1>
              <p class="page-desc">集中托管各家大模型的 API 密钥与长文防截断参数。启用的模型会立刻同步到你的手机 App 与统一聚合入口。</p>
            </div>
            <button type="button" class="btn-primary" data-action="open-drawer">
              <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14"/><path d="M5 12h14"/></svg>
              添加平台
            </button>
          </div>

          <div class="telemetry-strip">
            <div class="telemetry-cell">
              <div class="telemetry-label">已启用平台</div>
              <div id="statEnabledProviders" class="telemetry-val">0</div>
            </div>
            <div class="telemetry-cell">
              <div class="telemetry-label">已同步模型</div>
              <div id="statSyncedModels" class="telemetry-val">0</div>
            </div>
            <div class="telemetry-cell">
              <div class="telemetry-label">默认防截断策略</div>
              <div class="telemetry-val small tabular">256K / 32768</div>
            </div>
            <div class="telemetry-cell">
              <div class="telemetry-label">密钥安全</div>
              <div class="telemetry-val small">服务端加密存储</div>
            </div>
          </div>

          <div id="providerList"></div>
        </section>

        <!-- SECTION 2: APP MODEL ROUTING -->
        <section id="view-prefs" class="hidden" aria-labelledby="prefsHeading">
          <div class="page-header">
            <div>
              <h1 id="prefsHeading">模型分工</h1>
              <p class="page-desc">为大纲、正文、扮演与记忆分别指定默认模型。保存后，手机 App 与润色工作流会立即读取最新分配。</p>
            </div>
            <button type="button" class="btn-outline" data-action="refresh-prefs">
              <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/><path d="M3 3v5h5"/><path d="M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16"/><path d="M16 16h5v5"/></svg>
              刷新模型池
            </button>
          </div>

          <form id="prefsForm" novalidate>
            <div class="role-grid">
              <div class="role-card">
                <div>
                  <div class="role-title">大纲规划</div>
                  <p class="role-desc">用于世界观梳理、章节细纲与逻辑校验，建议选择推理强、上下文长的模型。</p>
                </div>
                <div class="field" style="margin:0">
                  <label for="prefPlan" class="visually-hidden">大纲规划模型</label>
                  <select id="prefPlan" name="planning_model" data-spec-target="specPlan"></select>
                </div>
                <div id="specPlan" class="role-spec"></div>
              </div>

              <div class="role-card">
                <div>
                  <div class="role-title">正文写作与润色</div>
                  <p class="role-desc">用于长文扩写及酒馆记录改写为小说正文，建议选择文笔细腻、高输出上限的模型。</p>
                </div>
                <div class="field" style="margin:0">
                  <label for="prefWrite" class="visually-hidden">正文写作与润色模型</label>
                  <select id="prefWrite" name="writing_model" data-spec-target="specWrite"></select>
                </div>
                <div id="specWrite" class="role-spec"></div>
              </div>

              <div class="role-card">
                <div>
                  <div class="role-title">NativeTavern 扮演</div>
                  <p class="role-desc">用于角色对话与沉浸式互动，可搭配稍高温度（0.85 至 1.1）释放表现力。</p>
                </div>
                <div class="field" style="margin:0">
                  <label for="prefRoleplay" class="visually-hidden">NativeTavern 扮演模型</label>
                  <select id="prefRoleplay" name="roleplay_model" data-spec-target="specRoleplay"></select>
                </div>
                <div id="specRoleplay" class="role-spec"></div>
              </div>

              <div class="role-card">
                <div>
                  <div class="role-title">向量检索与记忆</div>
                  <p class="role-desc">可选，用于长期设定召回与检索增强；若留空则跟随各工作台默认配置。</p>
                </div>
                <div class="field" style="margin:0">
                  <label for="prefEmbed" class="visually-hidden">向量检索与记忆模型</label>
                  <select id="prefEmbed" name="embedding_model" data-spec-target="specEmbed"></select>
                </div>
                <div id="specEmbed" class="role-spec"></div>
              </div>
            </div>

            <div style="margin-top:20px; display:flex; align-items:center; gap:14px; flex-wrap:wrap">
              <button type="submit" class="btn-primary">保存分工并同步到 App</button>
              <span id="prefsStatus" class="inline-msg" style="margin:0" role="status" aria-live="polite"></span>
            </div>
          </form>
        </section>

        <!-- SECTION 3: AGGREGATED GATEWAY -->
        <section id="view-gateway" class="hidden" aria-labelledby="gatewayHeading">
          <div class="page-header">
            <div>
              <h1 id="gatewayHeading">聚合网关</h1>
              <p class="page-desc">一套标准 OpenAI 兼容地址与密钥，可供 NativeTavern、小说工坊或任意第三方客户端共用，并自动注入你的长文防截断参数。</p>
            </div>
            <button type="button" class="btn-outline" data-action="ask-rotate-key">重置聚合密钥</button>
          </div>

          <div class="panel">
            <div class="vault-grid">
              <div class="vault-box">
                <div class="vault-label">聚合 API 地址（Base URL）</div>
                <div class="code-row">
                  <span id="gwUrl" class="code-text">-</span>
                  <button type="button" class="btn-outline btn-sm" data-action="copy-text" data-source="gwUrl">复制</button>
                </div>
                <div class="field-hint">兼容所有支持自定义 OpenAI Base URL 的客户端，支持流式输出与推理模型参数自动适配。</div>
              </div>

              <div class="vault-box">
                <div class="vault-label">聚合访问密钥（Gateway Key）</div>
                <div class="code-row">
                  <span id="gwKey" class="code-text">-</span>
                  <button type="button" id="copyGwKeyBtn" class="btn-outline btn-sm hidden" data-action="copy-text" data-source="gwKey">复制</button>
                </div>
                <div id="gwKeyHint" class="field-hint">出于安全考虑仅展示脱敏掩码；点击右上角「重置聚合密钥」可生成并复制新密钥。</div>
              </div>
            </div>

            <div class="guide-grid">
              <div class="guide-card">
                <h3>在 NativeTavern（SillyTavern）中接入</h3>
                <p>打开 API 连接 → 选择「Chat Completion」→ 来源选「Custom (OpenAI-compatible)」，填入左侧的聚合 API 地址与密钥即可调用所有已启用模型。</p>
              </div>
              <div class="guide-card">
                <h3>在小说工坊（MuMuAINovel）中接入</h3>
                <p>在系统设置 → AI 接口配置中填写 OpenAI 兼容地址与聚合密钥，写作请求会自动套用你在本控制台设定的最大输出与超时时间，避免长章截断。</p>
              </div>
            </div>
          </div>
        </section>

        <!-- SECTION 4: WORKBENCH & ASSETS -->
        <section id="view-workbench" class="hidden" aria-labelledby="workbenchHeading">
          <div class="page-header">
            <div>
              <h1 id="workbenchHeading">工作台与资产</h1>
              <p class="page-desc">通过 30 秒一次性安全票据无感进入双端工作台，并随时查阅已沉淀在中心库的共享设定资产。</p>
            </div>
            <button type="button" class="btn-outline" data-action="refresh-assets">刷新资产</button>
          </div>

          <div class="desk-grid">
            <article class="desk-card">
              <div>
                <div class="desk-kicker">MuMuAINovel</div>
                <h2>小说工坊</h2>
                <p>专注长篇连载、大纲拆解、世界观档案与章节润色。通过隔离槽位独立存储你的书稿与数据库。</p>
              </div>
              <div>
                <button type="button" class="btn-primary" data-action="open-workbench" data-target="novel">
                  进入小说工坊
                  <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M15 3h6v6"/><path d="M10 14 21 3"/><path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"/></svg>
                </button>
              </div>
            </article>

            <article class="desk-card is-tavern">
              <div>
                <div class="desk-kicker">SillyTavern</div>
                <h2>NativeTavern</h2>
                <p>专注角色扮演、世界书触发与多轮灵感碰撞。聊出的精彩桥段可在手机 App 中一键润色回流至小说正文。</p>
              </div>
              <div>
                <button type="button" class="btn-tavern" data-action="open-workbench" data-target="tavern">
                  进入 NativeTavern
                  <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M15 3h6v6"/><path d="M10 14 21 3"/><path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"/></svg>
                </button>
              </div>
            </article>
          </div>

          <div class="panel">
            <div class="panel-head">
              <div>
                <h2 class="panel-title">共享资产库</h2>
                <p class="panel-sub">中心库作为唯一真相源，自动双向同步至小说工坊、NativeTavern 与手机 App。</p>
              </div>
            </div>

            <div class="asset-tabs" role="tablist" aria-label="资产分类">
              <button type="button" class="asset-tab" role="tab" data-asset-tab="worldbooks" aria-selected="true">
                <b id="cntWb">0</b>
                <span>世界书</span>
              </button>
              <button type="button" class="asset-tab" role="tab" data-asset-tab="characters" aria-selected="false">
                <b id="cntChar">0</b>
                <span>角色卡</span>
              </button>
              <button type="button" class="asset-tab" role="tab" data-asset-tab="scripts" aria-selected="false">
                <b id="cntScript">0</b>
                <span>剧本</span>
              </button>
              <button type="button" class="asset-tab" role="tab" data-asset-tab="presets" aria-selected="false">
                <b id="cntPreset">0</b>
                <span>文风预设</span>
              </button>
            </div>

            <div id="assetListBody" class="asset-list"></div>
          </div>
        </section>

      </div>
    </main>
  </div>

  <!-- ==================== DIALOG 1: PROVIDER DRAWER ==================== -->
  <dialog id="providerDrawer" class="drawer" closedby="any" aria-labelledby="drawerTitle">
    <div class="drawer-head">
      <h1 id="drawerTitle">添加大模型平台</h1>
      <button type="button" class="btn-quiet btn-icon" data-action="close-drawer" aria-label="关闭面板">
        <svg class="icon" viewBox="0 0 24 24"><path d="M18 6 6 18"/><path d="m6 6 12 12"/></svg>
      </button>
    </div>

    <div class="drawer-body">
      <form id="providerForm" novalidate>
        <input type="hidden" id="fId" />
        <input type="hidden" id="fType" value="openai_compat" />

        <fieldset class="form-section">
          <legend>快速套用平台模板</legend>
          <div id="presetChips" class="chip-group"></div>
        </fieldset>

        <fieldset class="form-section">
          <legend>连接与密钥</legend>
          <div class="grid-2">
            <div class="field">
              <label for="fName">平台显示名称</label>
              <input id="fName" name="name" type="text" placeholder="如：DeepSeek 官方" required />
            </div>
            <div class="field">
              <label for="fBaseUrl">API Base URL</label>
              <input id="fBaseUrl" name="base_url" type="url" placeholder="https://api.deepseek.com/v1" autocorrect="off" autocapitalize="none" spellcheck="false" required />
            </div>
          </div>

          <div class="field">
            <label for="fApiKey">
              <span>API Key</span>
              <span id="fKeyHint" class="muted" style="font-weight:400;font-size:12px"></span>
            </label>
            <div class="input-wrap">
              <input id="fApiKey" name="api_key" type="password" placeholder="粘贴平台提供的 sk-... 密钥" autocomplete="new-password" autocorrect="off" autocapitalize="none" spellcheck="false" />
              <button type="button" class="input-eye" data-action="toggle-eye" data-target="fApiKey" aria-pressed="false" aria-label="显示 API Key">
                <svg class="icon" viewBox="0 0 24 24"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z"/><circle cx="12" cy="12" r="3"/></svg>
              </button>
            </div>
          </div>

          <div style="display:flex; align-items:center; gap:10px; flex-wrap:wrap">
            <button type="button" id="probeBtn" class="btn-outline btn-sm" data-action="probe-models">
              <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/></svg>
              测试连通并拉取模型
            </button>
            <span id="probeStatus" class="field-hint" role="status" aria-live="polite"></span>
          </div>
        </fieldset>

        <fieldset class="form-section">
          <legend>启用模型列表</legend>
          <div class="field">
            <label for="fModelsInput">模型 ID（逗号或换行分隔，可直接手动填写或从探测结果勾选）</label>
            <textarea id="fModelsInput" name="models" rows="2" placeholder="例如：deepseek-chat, deepseek-reasoner" autocorrect="off" autocapitalize="none" spellcheck="false"></textarea>
          </div>

          <div id="probedModelsWrap" class="hidden">
            <div style="display:flex; align-items:center; justify-content:space-between; gap:10px; margin-top:10px; flex-wrap:wrap">
              <span class="field-hint">点击下方模型标签快速加入或移出：</span>
              <input id="modelFilter" type="search" placeholder="筛选模型名称..." style="max-width:220px; min-height:34px; padding:5px 10px; font-size:12.5px" />
            </div>
            <div id="probedModelsList" class="model-picker chip-group"></div>
          </div>
        </fieldset>

        <fieldset class="form-section">
          <legend>长文防截断与采样参数</legend>
          <details id="advParamsBox" class="adv-panel">
            <summary>
              <span>展开精细调节（默认已配好防截断参数）</span>
              <span id="advSummaryBadge" class="tag tag-accent tabular">256K / 输出 32768 / 温度 0.80</span>
            </summary>

            <div class="adv-content">
              <div class="grid-2">
                <div class="field">
                  <label for="fContext">上下文窗口（tokens）</label>
                  <input id="fContext" type="number" min="1024" max="4000000" step="1024" value="262144" />
                  <div class="chip-group">
                    <button type="button" class="chip-btn" data-set-num="fContext" data-val="32768">32K</button>
                    <button type="button" class="chip-btn" data-set-num="fContext" data-val="65536">64K</button>
                    <button type="button" class="chip-btn" data-set-num="fContext" data-val="128000">128K</button>
                    <button type="button" class="chip-btn" data-set-num="fContext" data-val="262144">256K</button>
                    <button type="button" class="chip-btn" data-set-num="fContext" data-val="1000000">1M</button>
                  </div>
                </div>

                <div class="field">
                  <label for="fMaxTokens">单次最大输出（0 = 模型原生上限）</label>
                  <input id="fMaxTokens" type="number" min="0" max="200000" step="512" value="32768" />
                  <div class="chip-group">
                    <button type="button" class="chip-btn" data-set-num="fMaxTokens" data-val="4096">4096</button>
                    <button type="button" class="chip-btn" data-set-num="fMaxTokens" data-val="8192">8192</button>
                    <button type="button" class="chip-btn" data-set-num="fMaxTokens" data-val="16384">16384</button>
                    <button type="button" class="chip-btn" data-set-num="fMaxTokens" data-val="32768">32768</button>
                    <button type="button" class="chip-btn" data-set-num="fMaxTokens" data-val="0">不限</button>
                  </div>
                </div>
              </div>

              <div class="grid-2" style="margin-top:12px">
                <div class="field">
                  <label for="fTemp">
                    <span>温度 Temperature</span>
                    <strong id="fTempVal" class="tabular">0.80</strong>
                  </label>
                  <input id="fTemp" type="range" min="0" max="2" step="0.05" value="0.8" />
                  <div class="chip-group">
                    <button type="button" class="chip-btn" data-set-temp="0.3">0.3 严谨大纲</button>
                    <button type="button" class="chip-btn" data-set-temp="0.8">0.8 均衡写作</button>
                    <button type="button" class="chip-btn" data-set-temp="1.1">1.1 创意扮演</button>
                  </div>
                </div>

                <div class="field">
                  <label for="fTopP">核采样 Top-P</label>
                  <input id="fTopP" type="number" min="0" max="1" step="0.05" value="0.95" />
                  <span class="field-hint">默认 0.95，兼顾词汇丰富度与逻辑连贯。</span>
                </div>
              </div>

              <div class="grid-3" style="margin-top:12px">
                <div class="field">
                  <label for="fPres">话题新颖度</label>
                  <input id="fPres" type="number" min="-2" max="2" step="0.1" value="0" />
                </div>
                <div class="field">
                  <label for="fFreq">重复惩罚</label>
                  <input id="fFreq" type="number" min="-2" max="2" step="0.1" value="0" />
                </div>
                <div class="field">
                  <label for="fTimeout">长文超时（秒）</label>
                  <input id="fTimeout" type="number" min="10" max="600" step="10" value="180" />
                </div>
              </div>

              <div style="margin-top:14px; display:flex; align-items:center; justify-content:space-between; gap:10px; flex-wrap:wrap">
                <button type="button" class="btn-outline btn-sm" data-action="reset-params">恢复长文推荐默认</button>
                <span class="field-hint">推理模型（o1 / o3 / deepseek-reasoner）将自动适配兼容字段。</span>
              </div>
            </div>
          </details>
        </fieldset>
      </form>
    </div>

    <div class="drawer-foot">
      <span id="formStatus" class="inline-msg" style="margin:0" role="status" aria-live="polite"></span>
      <div style="display:flex; gap:8px">
        <button type="button" class="btn-outline" data-action="close-drawer">取消</button>
        <button type="submit" form="providerForm" id="saveProviderBtn" class="btn-primary">保存并同步</button>
      </div>
    </div>
  </dialog>

  <!-- ==================== DIALOG 2: CONFIRMATION ==================== -->
  <dialog id="confirmDialog" class="confirm-modal" aria-labelledby="confirmTitle">
    <h1 id="confirmTitle">确认操作</h1>
    <p id="confirmBody"></p>
    <form method="dialog" class="confirm-actions">
      <button type="submit" value="cancel" class="btn-outline" autofocus>取消</button>
      <button type="submit" value="confirm" id="confirmOkBtn" class="btn-danger">确认</button>
    </form>
  </dialog>

<script>
const TOKEN_KEY = "sb_panel_access_token";
const ACCOUNT_KEY = "sb_panel_account";
const THEME_KEY = "sb_panel_theme";

const PRESETS = [
  { name: "DeepSeek 官方", type: "deepseek", url: "https://api.deepseek.com/v1", cw: 262144, mt: 32768, desc: "国产高性价比长文与推理主力", models: ["deepseek-chat", "deepseek-reasoner"] },
  { name: "硅基流动", type: "siliconflow", url: "https://api.siliconflow.cn/v1", cw: 262144, mt: 32768, desc: "SiliconFlow 国内高速 DeepSeek / Qwen", models: ["deepseek-ai/DeepSeek-V3", "deepseek-ai/DeepSeek-R1"] },
  { name: "阿里云百炼", type: "dashscope", url: "https://dashscope.aliyuncs.com/compatible-mode/v1", cw: 262144, mt: 32768, desc: "DashScope 通义千问全系与满血 DeepSeek", models: ["qwen-max", "qwen-plus", "deepseek-v3"] },
  { name: "OpenAI 官方", type: "openai", url: "https://api.openai.com/v1", cw: 262144, mt: 32768, desc: "GPT-4o / GPT-4.1 / o3 系列", models: ["gpt-4o", "gpt-4.1", "o3-mini"] },
  { name: "OpenRouter", type: "openrouter", url: "https://openrouter.ai/api/v1", cw: 262144, mt: 32768, desc: "全球模型统一路由（Claude / Gemini 等）", models: ["anthropic/claude-3.7-sonnet", "google/gemini-2.5-pro"] },
  { name: "Google Gemini", type: "gemini", url: "https://generativelanguage.googleapis.com/v1beta/openai", cw: 1000000, mt: 32768, desc: "百万级超长上下文，适合全书检索", models: ["gemini-2.5-pro", "gemini-2.5-flash"] },
  { name: "火山方舟", type: "volcengine", url: "https://ark.cn-beijing.volces.com/api/v3", cw: 262144, mt: 32768, desc: "Volcengine 字节豆包与推理接入点", models: [] },
  { name: "自定义兼容接口", type: "openai_compat", url: "", cw: 262144, mt: 32768, desc: "任意中转站、自建 OneAPI 或本地接口", models: [] },
];

const state = {
  token: sessionStorage.getItem(TOKEN_KEY) || "",
  account: JSON.parse(sessionStorage.getItem(ACCOUNT_KEY) || "null"),
  providers: [],
  probedModels: [],
  availableModels: [],
  assets: { worldbooks: [], characters: [], scripts: [], presets: [] },
  activeAssetTab: "worldbooks",
  activeNav: "providers",
  panelConfig: { require_access_code: false, show_demo_hints: false, docs_enabled: false },
  pendingConfirm: null,
};

const $ = (id) => document.getElementById(id);

function escapeHtml(s) {
  return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

function formatK(n) {
  const num = Number(n) || 0;
  if (num >= 1000000) return (num / 1000000).toFixed(num % 1000000 === 0 ? 0 : 1) + "M";
  if (num >= 1000) return Math.round(num / 1000) + "K";
  return String(num);
}

function setInlineMsg(id, text, ok = true) {
  const el = $(id);
  if (!el) return;
  el.textContent = text || "";
  el.className = "inline-msg" + (text ? (ok ? " ok" : " err") : "");
}

/* ==================== TOASTS ==================== */
function showToast(message, type = "ok") {
  const sr = $("srAnnounce");
  if (sr) sr.textContent = message;

  // Suppress floating toasts if a modal dialog is open (top-layer accessibility best practice)
  const anyModal = document.querySelector("dialog[open]");
  if (anyModal) return;

  const region = $("toastRegion");
  const item = document.createElement("div");
  item.className = "toast-item" + (type === "err" ? " is-err" : "");
  item.innerHTML = `<span>${escapeHtml(message)}</span><button type="button" class="toast-close" aria-label="关闭通知">×</button>`;

  let timer = null;
  const dismiss = () => {
    clearTimeout(timer);
    item.remove();
  };
  item.querySelector(".toast-close").addEventListener("click", dismiss);
  item.addEventListener("mouseenter", () => clearTimeout(timer));
  item.addEventListener("focusin", () => clearTimeout(timer));
  item.addEventListener("mouseleave", () => { timer = setTimeout(dismiss, 2400); });

  region.appendChild(item);
  timer = setTimeout(dismiss, 3400);
}

/* ==================== THEME ==================== */
function applyTheme(theme) {
  const next = theme === "night" ? "night" : "day";
  document.documentElement.setAttribute("data-theme", next);
  localStorage.setItem(THEME_KEY, next);
  const txt = $("themeToggleText");
  if (txt) txt.textContent = next === "night" ? "日间" : "夜读";
}

function toggleTheme() {
  const cur = document.documentElement.getAttribute("data-theme") || "day";
  applyTheme(cur === "day" ? "night" : "day");
}

/* ==================== CONFIRM DIALOG ==================== */
function openConfirm({ title, body, okLabel = "确认删除", danger = true }) {
  return new Promise((resolve) => {
    const dlg = $("confirmDialog");
    $("confirmTitle").textContent = title;
    $("confirmBody").textContent = body;
    const okBtn = $("confirmOkBtn");
    okBtn.textContent = okLabel;
    okBtn.className = danger ? "btn-danger" : "btn-primary";
    dlg.returnValue = "";
    const onClose = () => {
      dlg.removeEventListener("close", onClose);
      const val = dlg.returnValue;
      dlg.returnValue = "";
      resolve(val === "confirm");
    };
    dlg.addEventListener("close", onClose);
    dlg.showModal();
  });
}

/* Safari light-dismiss fallback for <dialog closedby="any"> */
if (!("closedBy" in HTMLDialogElement.prototype)) {
  const outside = (e, dialog) => {
    const r = dialog.getBoundingClientRect();
    return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
  };
  document.querySelectorAll('dialog[closedby="any"]').forEach((dialog) => {
    let pressedOutside = false;
    dialog.addEventListener("pointerdown", (e) => { pressedOutside = outside(e, dialog); });
    dialog.addEventListener("pointerup", (e) => { if (pressedOutside && outside(e, dialog)) dialog.close(); });
  });
}

/* ==================== API CLIENT ==================== */
async function api(path, opts = {}) {
  const headers = Object.assign({ "Content-Type": "application/json" }, opts.headers || {});
  if (state.token) headers["Authorization"] = "Bearer " + state.token;
  const resp = await fetch(path, Object.assign({}, opts, { headers }));
  if (resp.status === 401 && path !== "/api/auth/login") {
    doLogout("会话已过期，请重新登录");
    throw new Error("会话已过期");
  }
  const text = await resp.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  if (!resp.ok) {
    const detail = (data && data.detail)
      ? (typeof data.detail === "string" ? data.detail : JSON.stringify(data.detail))
      : text;
    throw new Error(detail || ("请求失败 (" + resp.status + ")"));
  }
  return data;
}

/* ==================== AUTH FLOW ==================== */
async function initPanel() {
  applyTheme(localStorage.getItem(THEME_KEY) || "day");
  renderPresetChips();

  try {
    state.panelConfig = await api("/api/auth/panel-config");
    if (state.panelConfig.require_access_code) $("accessCodeWrap").classList.remove("hidden");
    if (state.panelConfig.show_demo_hints) $("demoHintBox").classList.remove("hidden");
    if (state.panelConfig.docs_enabled) $("docsLink").classList.remove("hidden");
  } catch {}

  if (state.token) {
    try {
      const me = await api("/api/auth/me");
      state.account = me;
      showApp();
      return;
    } catch {
      state.token = "";
      sessionStorage.removeItem(TOKEN_KEY);
    }
  }
  showLogin();
}

function showLogin() {
  $("loginView").classList.remove("hidden");
  $("appView").classList.add("hidden");
}

function showApp() {
  $("loginView").classList.add("hidden");
  $("appView").classList.remove("hidden");
  const a = state.account || {};
  $("accountDisplayName").textContent = a.display_name || a.username || "管理员";
  $("accountUsername").textContent = a.username || "owner";
  $("accountSlotBadge").textContent = `槽位 ${a.slot || 1}`;
  loadAllDashboardData();
}

async function handleLoginSubmit(e) {
  e.preventDefault();
  const username = $("loginUser").value.trim();
  const password = $("loginPass").value;
  const access_code = $("loginCode") ? $("loginCode").value.trim() : "";

  if (!username) {
    setInlineMsg("loginStatus", "请输入管理员账号", false);
    $("loginUser").focus();
    return;
  }
  if (!password) {
    setInlineMsg("loginStatus", "请输入登录密码", false);
    $("loginPass").focus();
    return;
  }
  if (state.panelConfig.require_access_code && !access_code) {
    setInlineMsg("loginStatus", "请输入面板访问口令", false);
    $("loginCode").focus();
    return;
  }

  $("loginBtn").disabled = true;
  setInlineMsg("loginStatus", "正在验证身份...");
  try {
    const res = await api("/api/auth/login", {
      method: "POST",
      headers: { "X-StoryBridge-Panel": "1" },
      body: JSON.stringify({ username, password, access_code }),
    });
    state.token = res.access_token;
    state.account = res.account;
    sessionStorage.setItem(TOKEN_KEY, state.token);
    sessionStorage.setItem(ACCOUNT_KEY, JSON.stringify(state.account));
    setInlineMsg("loginStatus", "");
    showApp();
  } catch (err) {
    setInlineMsg("loginStatus", err.message, false);
  } finally {
    $("loginBtn").disabled = false;
  }
}

function doLogout(msg = "") {
  state.token = "";
  state.account = null;
  sessionStorage.removeItem(TOKEN_KEY);
  sessionStorage.removeItem(ACCOUNT_KEY);
  $("loginPass").value = "";
  const dlg = $("providerDrawer");
  if (dlg && dlg.open) dlg.close();
  showLogin();
  if (msg) setInlineMsg("loginStatus", msg, false);
}

/* ==================== NAVIGATION ==================== */
function switchNav(name) {
  state.activeNav = name;
  ["providers", "prefs", "gateway", "workbench"].forEach((key) => {
    $("view-" + key).classList.toggle("hidden", key !== name);
  });
  document.querySelectorAll(".nav-item[data-nav]").forEach((btn) => {
    if (btn.dataset.nav === name) btn.setAttribute("aria-current", "page");
    else btn.removeAttribute("aria-current");
  });
  if (name === "prefs") loadModelsAndPrefs();
  if (name === "gateway") loadGatewayKey();
  if (name === "workbench") loadAssets();
}

async function loadAllDashboardData() {
  await Promise.allSettled([loadProviders(), loadGatewayKey(), loadModelsAndPrefs(), loadAssets()]);
}

/* ==================== PROVIDERS & DRAWER ==================== */
function renderPresetChips() {
  $("presetChips").innerHTML = PRESETS.map((p, idx) =>
    `<button type="button" class="chip-btn" data-action="apply-preset" data-idx="${idx}">${escapeHtml(p.name)}</button>`
  ).join("");
}

function applyPreset(idx) {
  const p = PRESETS[idx];
  if (!p) return;
  $("fName").value = p.name;
  $("fType").value = p.type;
  if (p.url) $("fBaseUrl").value = p.url;
  $("fContext").value = p.cw;
  $("fMaxTokens").value = p.mt;
  if (p.models.length && !$("fModelsInput").value.trim()) {
    $("fModelsInput").value = p.models.join(", ");
  }
  updateAdvBadge();
}

function syncTemp(val) {
  const n = Number(val);
  $("fTemp").value = n;
  $("fTempVal").textContent = n.toFixed(2);
  updateAdvBadge();
}

function resetDefaultParams() {
  $("fContext").value = 262144;
  $("fMaxTokens").value = 32768;
  syncTemp(0.8);
  $("fTopP").value = 0.95;
  $("fPres").value = 0;
  $("fFreq").value = 0;
  $("fTimeout").value = 180;
  updateAdvBadge();
}

function updateAdvBadge() {
  const cw = formatK($("fContext").value);
  const mtRaw = Number($("fMaxTokens").value);
  const mt = mtRaw === 0 ? "不限" : String(mtRaw);
  const temp = Number($("fTemp").value).toFixed(2);
  const tp = Number($("fTopP").value).toFixed(2);
  $("advSummaryBadge").textContent = `${cw} 上下文 / 输出 ${mt} / 温度 ${temp} / Top-P ${tp}`;
}

function parseModelsInput() {
  return $("fModelsInput").value
    .split(/[,\n]+/)
    .map((s) => s.trim())
    .filter(Boolean);
}

function openProviderDrawer(provider = null, presetIdx = null) {
  const dlg = $("providerDrawer");
  $("probedModelsWrap").classList.add("hidden");
  $("advParamsBox").open = false;
  state.probedModels = [];
  setInlineMsg("formStatus", "");
  $("probeStatus").textContent = "";

  if (provider) {
    $("drawerTitle").textContent = `编辑平台：${provider.name}`;
    $("fId").value = provider.id;
    $("fType").value = provider.provider_type || "openai_compat";
    $("fName").value = provider.name;
    $("fBaseUrl").value = provider.base_url;
    $("fApiKey").value = "";
    $("fKeyHint").textContent = `已存 ${provider.api_key_masked}，留空保持不变`;
    $("fModelsInput").value = (provider.models || []).join(", ");
    $("fContext").value = provider.params.context_window;
    $("fMaxTokens").value = provider.params.max_tokens;
    syncTemp(provider.params.temperature);
    $("fTopP").value = provider.params.top_p;
    $("fPres").value = provider.params.presence_penalty;
    $("fFreq").value = provider.params.frequency_penalty;
    $("fTimeout").value = provider.params.timeout_seconds;
  } else {
    $("drawerTitle").textContent = "添加大模型平台";
    $("fId").value = "";
    $("fType").value = "openai_compat";
    $("fName").value = "";
    $("fBaseUrl").value = "";
    $("fApiKey").value = "";
    $("fKeyHint").textContent = "";
    $("fModelsInput").value = "";
    resetDefaultParams();
    if (presetIdx !== null) applyPreset(presetIdx);
  }
  updateAdvBadge();
  dlg.showModal();
  if (!provider && presetIdx !== null) $("fApiKey").focus();
  else $("fName").focus();
}

function closeProviderDrawer() {
  const dlg = $("providerDrawer");
  if (dlg.open) dlg.close();
}

function renderProbedChips() {
  const q = ($("modelFilter").value || "").trim().toLowerCase();
  const selected = new Set(parseModelsInput());
  const filtered = state.probedModels.filter((m) => !q || m.toLowerCase().includes(q));
  $("probedModelsList").innerHTML = filtered.slice(0, 120).map((m) => {
    const active = selected.has(m);
    return `<button type="button" class="chip-btn ${active ? "active" : ""}" data-action="toggle-model" data-model="${escapeHtml(m)}">${active ? "已选 " : "+ "}${escapeHtml(m)}</button>`;
  }).join("") || `<span class="field-hint">未找到匹配的模型名称</span>`;
}

function toggleModelChip(modelId) {
  const list = parseModelsInput();
  const idx = list.indexOf(modelId);
  if (idx >= 0) list.splice(idx, 1);
  else list.push(modelId);
  $("fModelsInput").value = list.join(", ");
  renderProbedChips();
}

async function probeModels() {
  const provider_id = $("fId").value || null;
  const base_url = $("fBaseUrl").value.trim();
  const api_key = $("fApiKey").value.trim();
  if (!base_url) {
    $("probeStatus").textContent = "请先填写 API Base URL";
    $("fBaseUrl").focus();
    return;
  }
  $("probeBtn").disabled = true;
  $("probeStatus").textContent = "正在连接上游接口并拉取模型...";
  try {
    const res = await api("/api/providers/probe", {
      method: "POST",
      body: JSON.stringify({ provider_id, base_url, api_key }),
    });
    if (!res.ok) {
      $("probeStatus").textContent = `连接未通过：${res.message}（${res.latency_ms}ms）`;
      return;
    }
    $("probeStatus").textContent = `${res.message}（${res.latency_ms}ms）`;
    state.probedModels = res.models || [];
    if (state.probedModels.length) {
      $("probedModelsWrap").classList.remove("hidden");
      renderProbedChips();
    }
  } catch (err) {
    $("probeStatus").textContent = "探测失败：" + err.message;
  } finally {
    $("probeBtn").disabled = false;
  }
}

async function handleProviderSubmit(e) {
  e.preventDefault();
  const id = $("fId").value;
  const name = $("fName").value.trim();
  const provider_type = $("fType").value || "openai_compat";
  const base_url = $("fBaseUrl").value.trim();
  const api_key = $("fApiKey").value.trim();
  const models = parseModelsInput();

  if (!name) {
    setInlineMsg("formStatus", "请填写平台显示名称", false);
    $("fName").focus();
    return;
  }
  if (!base_url) {
    setInlineMsg("formStatus", "请填写 API Base URL", false);
    $("fBaseUrl").focus();
    return;
  }
  if (!id && !api_key) {
    setInlineMsg("formStatus", "新建平台必须填写 API Key", false);
    $("fApiKey").focus();
    return;
  }

  const params = {
    context_window: Number($("fContext").value) || 262144,
    max_tokens: Number($("fMaxTokens").value) || 0,
    temperature: Number($("fTemp").value),
    top_p: Number($("fTopP").value),
    presence_penalty: Number($("fPres").value) || 0,
    frequency_penalty: Number($("fFreq").value) || 0,
    timeout_seconds: Number($("fTimeout").value) || 180,
  };

  $("saveProviderBtn").disabled = true;
  setInlineMsg("formStatus", "正在保存配置...");
  try {
    if (id) {
      const payload = { name, provider_type, base_url, models, params };
      if (api_key) payload.api_key = api_key;
      await api(`/api/providers/${encodeURIComponent(id)}`, {
        method: "PUT",
        body: JSON.stringify(payload),
      });
    } else {
      await api("/api/providers", {
        method: "POST",
        body: JSON.stringify({ name, provider_type, base_url, api_key, models, params, enabled: true }),
      });
    }
    closeProviderDrawer();
    await Promise.allSettled([loadProviders(), loadModelsAndPrefs()]);
    showToast(id ? `已更新平台「${name}」` : `已添加平台「${name}」并同步模型`);
  } catch (err) {
    setInlineMsg("formStatus", "保存失败：" + err.message, false);
  } finally {
    $("saveProviderBtn").disabled = false;
  }
}

async function loadProviders() {
  const list = await api("/api/providers");
  state.providers = list || [];

  const enabledCount = state.providers.filter((p) => p.enabled).length;
  const totalModels = state.providers
    .filter((p) => p.enabled)
    .reduce((acc, p) => acc + (p.models || []).length, 0);

  $("statEnabledProviders").textContent = String(enabledCount);
  $("statSyncedModels").textContent = String(totalModels);
  $("navProviderCount").textContent = String(enabledCount);

  if (!state.providers.length) {
    $("providerList").innerHTML = `
      <div class="panel">
        <div class="starter-intro">
          <div>
            <h2 class="panel-title">从常用平台开始接入</h2>
            <p class="panel-sub">点击下方任意平台，即可自动填好接口地址与长文防截断参数，只需粘贴你的 API Key。</p>
          </div>
        </div>
        <div class="starter-grid">
          ${PRESETS.map((p, idx) => `
            <button type="button" class="starter-btn" data-action="open-drawer-preset" data-idx="${idx}">
              <div class="starter-top">
                <span class="starter-name">${escapeHtml(p.name)}</span>
                <span class="starter-cw tabular">${formatK(p.cw)}</span>
              </div>
              <div class="starter-meta">${escapeHtml(p.desc)}</div>
            </button>
          `).join("")}
        </div>
      </div>`;
    return;
  }

  $("providerList").innerHTML = `<div class="provider-stack">${state.providers.map((p) => {
    const mt = p.params.max_tokens === 0 ? "原生上限" : String(p.params.max_tokens);
    const modelsHtml = (p.models || []).length
      ? p.models.map((m) => `<button type="button" class="model-tag" data-action="copy-raw" data-value="${escapeHtml(m)}" title="点击复制模型 ID">${escapeHtml(m)}</button>`).join("")
      : `<span class="field-hint">尚未勾选模型，点击右侧「编辑」可拉取并选择模型。</span>`;
    return `
      <article class="provider-item ${p.enabled ? "" : "is-paused"}">
        <div class="provider-head">
          <div class="provider-ident">
            <div class="provider-title-row">
              <span class="provider-name">${escapeHtml(p.name)}</span>
              <span class="tag ${p.enabled ? "tag-ok" : ""}">${p.enabled ? "已启用" : "已停用"}</span>
              <span class="tag">${escapeHtml(p.api_key_masked || "未设密钥")}</span>
            </div>
            <div class="provider-url">${escapeHtml(p.base_url)}</div>
          </div>

          <div class="provider-actions">
            <label class="switch-label">
              <input type="checkbox" role="switch" data-action="toggle-provider" data-id="${escapeHtml(p.id)}" ${p.enabled ? "checked" : ""} />
              <span>${p.enabled ? "启用" : "停用"}</span>
            </label>
            <button type="button" class="btn-outline btn-sm" data-action="chat-test" data-id="${escapeHtml(p.id)}">对话测试</button>
            <button type="button" class="btn-outline btn-sm" data-action="edit-provider" data-id="${escapeHtml(p.id)}">编辑</button>
            <button type="button" class="btn-danger btn-sm" data-action="delete-provider" data-id="${escapeHtml(p.id)}" data-name="${escapeHtml(p.name)}">删除</button>
          </div>
        </div>

        <div class="param-bar">
          <span>上下文 <b>${formatK(p.params.context_window)}</b></span>
          <span>最大输出 <b>${escapeHtml(mt)}</b></span>
          <span>温度 <b>${Number(p.params.temperature).toFixed(2)}</b></span>
          <span>Top-P <b>${Number(p.params.top_p).toFixed(2)}</b></span>
          <span>超时 <b>${p.params.timeout_seconds}s</b></span>
        </div>

        <div class="model-tags">${modelsHtml}</div>
        <div id="test-res-${escapeHtml(p.id)}" class="hidden"></div>
      </article>`;
  }).join("")}</div>`;
}

async function toggleProvider(id, enabled) {
  try {
    await api(`/api/providers/${encodeURIComponent(id)}`, {
      method: "PUT",
      body: JSON.stringify({ enabled }),
    });
    await Promise.allSettled([loadProviders(), loadModelsAndPrefs()]);
    showToast(enabled ? "平台已启用并同步" : "平台已停用");
  } catch (err) {
    showToast("切换状态失败：" + err.message, "err");
    await loadProviders();
  }
}

async function deleteProvider(id, name) {
  const confirmed = await openConfirm({
    title: `删除「${name}」`,
    body: "删除后，该平台在服务端加密保存的 API Key 与参数配置将被永久清除，对应模型也会从 App 下拉列表中移除。",
    okLabel: "永久删除",
    danger: true,
  });
  if (!confirmed) return;
  try {
    await api(`/api/providers/${encodeURIComponent(id)}`, { method: "DELETE" });
    await Promise.allSettled([loadProviders(), loadModelsAndPrefs()]);
    showToast(`已删除平台「${name}」`);
  } catch (err) {
    showToast("删除失败：" + err.message, "err");
  }
}

async function chatTestProvider(id) {
  const box = $("test-res-" + id);
  if (!box) return;
  box.className = "test-output";
  box.textContent = "正在向真实模型发送测试对话...";
  try {
    const res = await api(`/api/providers/${encodeURIComponent(id)}/chat-test`, {
      method: "POST",
      body: JSON.stringify({ prompt: "请简短回复：连接正常" }),
    });
    if (res.ok) {
      box.className = "test-output ok";
      box.textContent = `测试通过 [${res.model}，耗时 ${res.latency_ms}ms] 回复：「${res.reply.slice(0, 100)}」 下发参数：${JSON.stringify(res.applied_params)}`;
    } else {
      box.className = "test-output err";
      box.textContent = `测试未通过（${res.latency_ms}ms）：${res.error}`;
    }
  } catch (err) {
    box.className = "test-output err";
    box.textContent = "测试请求失败：" + err.message;
  }
}

/* ==================== GATEWAY KEY ==================== */
function normalizePublicGatewayUrl(rawUrl) {
  const fallback = location.origin.replace(/\/$/, "") + "/v1";
  if (!rawUrl) return fallback;
  // If browser is on HTTPS on the same host, always surface HTTPS cleanly
  try {
    const u = new URL(rawUrl);
    if (location.protocol === "https:" && u.host === location.host && u.protocol === "http:") {
      u.protocol = "https:";
      return u.toString();
    }
    return rawUrl;
  } catch {
    return fallback;
  }
}

async function loadGatewayKey() {
  try {
    const res = await api("/api/providers/gateway-key");
    $("gwUrl").textContent = normalizePublicGatewayUrl(res.openai_base_url);
    $("gwKey").textContent = res.key_preview;
    $("copyGwKeyBtn").classList.add("hidden");
    $("gwKeyHint").textContent = "出于安全考虑仅展示脱敏掩码；点击右上角「重置聚合密钥」可生成并复制完整新密钥。";
  } catch {}
}

async function rotateGatewayKey() {
  const confirmed = await openConfirm({
    title: "重置聚合访问密钥",
    body: "生成新密钥后，旧的聚合密钥将立即失效。已配置该密钥的酒馆或小说工坊客户端需要同步替换。",
    okLabel: "生成新密钥",
    danger: true,
  });
  if (!confirmed) return;
  try {
    const res = await api("/api/providers/gateway-key/rotate", { method: "POST" });
    $("gwUrl").textContent = normalizePublicGatewayUrl(res.openai_base_url);
    $("gwKey").textContent = res.full_key;
    $("copyGwKeyBtn").classList.remove("hidden");
    $("gwKeyHint").textContent = "新密钥已生成，请立即点击「复制」保存；刷新页面后将重新恢复为脱敏掩码。";
    showToast("已生成新的聚合访问密钥");
  } catch (err) {
    showToast("重置失败：" + err.message, "err");
  }
}

/* ==================== APP MODEL PREFERENCES ==================== */
function updateRoleSpec(selectEl) {
  const targetId = selectEl.dataset.specTarget;
  const specEl = $(targetId);
  if (!specEl) return;
  const val = selectEl.value;
  if (!val) {
    specEl.textContent = "未指定，将使用工作台默认模型";
    return;
  }
  const m = state.availableModels.find((x) => x.id === val);
  if (m) {
    const mt = m.max_tokens === 0 ? "原生上限" : String(m.max_tokens);
    specEl.textContent = `来源 ${m.owned_by || "已接入平台"}，上下文 ${formatK(m.context_window)}，最大输出 ${mt}`;
  } else {
    specEl.textContent = "已保存的自定义模型名";
  }
}

async function loadModelsAndPrefs() {
  try {
    const [mRes, pRes] = await Promise.all([api("/api/models"), api("/api/preferences/models")]);
    state.availableModels = mRes.models || [];
    $("navModelCount").textContent = String(state.availableModels.length);

    const fillSelect = (id, current) => {
      const sel = $(id);
      const opts = [`<option value="">跟随工作台默认</option>`];
      let found = !current;
      state.availableModels.forEach((m) => {
        if (m.id === current) found = true;
        const label = `${m.id}（${m.owned_by || "平台"} / ${formatK(m.context_window)}）`;
        opts.push(`<option value="${escapeHtml(m.id)}" ${m.id === current ? "selected" : ""}>${escapeHtml(label)}</option>`);
      });
      if (!found && current) {
        opts.push(`<option value="${escapeHtml(current)}" selected>${escapeHtml(current)}（当前已保存）</option>`);
      }
      sel.innerHTML = opts.join("");
      updateRoleSpec(sel);
    };

    fillSelect("prefPlan", pRes.planning_model || "");
    fillSelect("prefWrite", pRes.writing_model || "");
    fillSelect("prefRoleplay", pRes.roleplay_model || "");
    fillSelect("prefEmbed", pRes.embedding_model || "");
  } catch (err) {
    setInlineMsg("prefsStatus", "拉取模型池失败：" + err.message, false);
  }
}

async function handlePrefsSubmit(e) {
  e.preventDefault();
  setInlineMsg("prefsStatus", "正在保存分工...");
  try {
    await api("/api/preferences/models", {
      method: "PUT",
      body: JSON.stringify({
        planning_model: $("prefPlan").value,
        writing_model: $("prefWrite").value,
        roleplay_model: $("prefRoleplay").value,
        embedding_model: $("prefEmbed").value,
      }),
    });
    setInlineMsg("prefsStatus", "已保存并同步到手机 App", true);
    showToast("模型分工已同步至 App");
  } catch (err) {
    setInlineMsg("prefsStatus", "保存失败：" + err.message, false);
  }
}

/* ==================== WORKBENCH & ASSETS ==================== */
async function loadAssets() {
  try {
    const [w, c, s, p] = await Promise.all([
      api("/api/worldbooks"),
      api("/api/characters"),
      api("/api/scripts"),
      api("/api/presets"),
    ]);
    state.assets = { worldbooks: w || [], characters: c || [], scripts: s || [], presets: p || [] };
    $("cntWb").textContent = String(state.assets.worldbooks.length);
    $("cntChar").textContent = String(state.assets.characters.length);
    $("cntScript").textContent = String(state.assets.scripts.length);
    $("cntPreset").textContent = String(state.assets.presets.length);
    renderAssetList();
  } catch {}
}

function renderAssetList() {
  const key = state.activeAssetTab;
  const items = state.assets[key] || [];
  const labelMap = { worldbooks: "世界书", characters: "角色卡", scripts: "剧本", presets: "文风预设" };

  if (!items.length) {
    $("assetListBody").innerHTML = `<div class="field-hint" style="padding:12px 4px">当前尚未收录${labelMap[key]}。在手机 App、小说工坊或 NativeTavern 中创建并同步后，会展示在这里。</div>`;
    return;
  }

  $("assetListBody").innerHTML = items.slice(0, 20).map((item) => {
    const title = item.name || item.title || "未命名资产";
    const meta = key === "worldbooks"
      ? `${(item.entries || []).length} 条词条`
      : key === "characters"
        ? ((item.tags || []).slice(0, 3).join(" / ") || "角色档案")
        : key === "scripts"
          ? `v${item.version || 1}`
          : (item.model_hint || "文风模板");
    return `
      <div class="asset-row">
        <span class="asset-row-title">${escapeHtml(title)}</span>
        <span class="asset-row-meta">${escapeHtml(meta)}</span>
      </div>`;
  }).join("");
}

async function openWorkbench(target) {
  const label = target === "novel" ? "小说工坊" : "NativeTavern";
  try {
    const t = await api("/api/sso/tickets", { method: "POST", body: JSON.stringify({ target }) });
    window.open(t.callback_url || t.callback_path, "_blank", "noopener");
    showToast(`正在打开${label}`);
  } catch (err) {
    showToast(`打开${label}失败：${err.message}`, "err");
  }
}

async function copyTextValue(text, triggerBtn) {
  try {
    await navigator.clipboard.writeText(text);
    if (triggerBtn && triggerBtn.classList.contains("btn-sm")) {
      const old = triggerBtn.textContent;
      triggerBtn.textContent = "已复制";
      setTimeout(() => { triggerBtn.textContent = old; }, 1400);
    }
    showToast("已复制到剪贴板");
  } catch {
    showToast("浏览器限制了剪贴板访问，请手动复制", "err");
  }
}

/* ==================== EVENT DELEGATION ==================== */
document.addEventListener("click", (e) => {
  const navBtn = e.target.closest("[data-nav]");
  if (navBtn) {
    switchNav(navBtn.dataset.nav);
    return;
  }

  const assetTab = e.target.closest("[data-asset-tab]");
  if (assetTab) {
    state.activeAssetTab = assetTab.dataset.assetTab;
    document.querySelectorAll("[data-asset-tab]").forEach((el) => {
      el.setAttribute("aria-selected", el === assetTab ? "true" : "false");
    });
    renderAssetList();
    return;
  }

  const numBtn = e.target.closest("[data-set-num]");
  if (numBtn) {
    $(numBtn.dataset.setNum).value = numBtn.dataset.val;
    updateAdvBadge();
    return;
  }

  const tempBtn = e.target.closest("[data-set-temp]");
  if (tempBtn) {
    syncTemp(tempBtn.dataset.setTemp);
    return;
  }

  const btn = e.target.closest("[data-action]");
  if (!btn) return;
  const action = btn.dataset.action;

  if (action === "fill-demo") {
    $("loginUser").value = btn.dataset.u;
    $("loginPass").value = btn.dataset.p;
  } else if (action === "toggle-eye") {
    const inp = $(btn.dataset.target);
    if (!inp) return;
    const showing = inp.type === "text";
    inp.type = showing ? "password" : "text";
    btn.setAttribute("aria-pressed", String(!showing));
    btn.setAttribute("aria-label", showing ? "显示内容" : "隐藏内容");
  } else if (action === "toggle-theme") {
    toggleTheme();
  } else if (action === "logout") {
    doLogout();
  } else if (action === "open-drawer") {
    openProviderDrawer(null, null);
  } else if (action === "open-drawer-preset") {
    openProviderDrawer(null, Number(btn.dataset.idx));
  } else if (action === "close-drawer") {
    closeProviderDrawer();
  } else if (action === "apply-preset") {
    applyPreset(Number(btn.dataset.idx));
  } else if (action === "probe-models") {
    probeModels();
  } else if (action === "toggle-model") {
    toggleModelChip(btn.dataset.model);
  } else if (action === "reset-params") {
    resetDefaultParams();
  } else if (action === "edit-provider") {
    const p = state.providers.find((x) => x.id === btn.dataset.id);
    if (p) openProviderDrawer(p);
  } else if (action === "delete-provider") {
    deleteProvider(btn.dataset.id, btn.dataset.name);
  } else if (action === "chat-test") {
    chatTestProvider(btn.dataset.id);
  } else if (action === "ask-rotate-key") {
    rotateGatewayKey();
  } else if (action === "refresh-prefs") {
    loadModelsAndPrefs().then(() => showToast("模型池已刷新"));
  } else if (action === "refresh-assets") {
    loadAssets().then(() => showToast("共享资产已刷新"));
  } else if (action === "open-workbench") {
    openWorkbench(btn.dataset.target);
  } else if (action === "copy-text") {
    const src = $(btn.dataset.source);
    if (src) copyTextValue(src.textContent.trim(), btn);
  } else if (action === "copy-raw") {
    copyTextValue(btn.dataset.value || "", btn);
  }
});

document.addEventListener("change", (e) => {
  const sw = e.target.closest('input[data-action="toggle-provider"]');
  if (sw) {
    toggleProvider(sw.dataset.id, sw.checked);
    return;
  }
  if (e.target.matches("select[data-spec-target]")) {
    updateRoleSpec(e.target);
  }
});

$("loginForm").addEventListener("submit", handleLoginSubmit);
$("providerForm").addEventListener("submit", handleProviderSubmit);
$("prefsForm").addEventListener("submit", handlePrefsSubmit);
$("modelFilter").addEventListener("input", renderProbedChips);
$("fTemp").addEventListener("input", (e) => syncTemp(e.target.value));
["fContext", "fMaxTokens", "fTopP", "fTimeout"].forEach((id) => {
  $(id).addEventListener("input", updateAdvBadge);
});

initPanel();
</script>
</body>
</html>
"""
