"""Clean, zero-dependency local web console served at GET / for effortless local testing."""

LOCAL_CONSOLE_HTML = """<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>StoryBridge · 本地联调控制台</title>
  <style>
    :root {
      --bg: #0e131d;
      --surface: #161e2e;
      --surface-2: #1f2a40;
      --border: #2c3b57;
      --gold: #f5c469;
      --rose: #e58db5;
      --text: #eef3fb;
      --muted: #9eb0cf;
      --ok: #5dd39e;
      --err: #f27c7c;
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      background: radial-gradient(circle at 12% 10%, #1d2640 0%, var(--bg) 55%);
      color: var(--text);
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif;
      line-height: 1.6;
      min-height: 100vh;
    }
    .wrap { max-width: 960px; margin: 0 auto; padding: 28px 20px 60px; }
    header { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 14px; margin-bottom: 24px; }
    .brand h1 { margin: 0; font-size: 24px; letter-spacing: 0.3px; }
    .brand p { margin: 4px 0 0; color: var(--muted); font-size: 13px; }
    .pill { display: inline-flex; align-items: center; gap: 6px; padding: 5px 12px; border-radius: 999px; font-size: 12px; font-weight: 600; background: #1d332c; color: var(--ok); border: 1px solid #2b5446; }
    .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(300px, 1fr)); gap: 16px; }
    .card {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 16px;
      padding: 20px;
      box-shadow: 0 10px 28px rgba(0, 0, 0, .28);
    }
    .card h2 { margin: 0 0 12px; font-size: 16px; }
    label { display: block; font-size: 12px; color: var(--muted); margin: 10px 0 4px; }
    input {
      width: 100%; padding: 10px 12px; border-radius: 10px;
      border: 1px solid var(--border); background: var(--surface-2); color: var(--text);
      font-size: 14px; outline: none;
    }
    input:focus { border-color: var(--gold); }
    .row { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 14px; }
    button, a.btn {
      display: inline-flex; align-items: center; justify-content: center; gap: 6px;
      padding: 9px 14px; border-radius: 10px; border: 1px solid transparent;
      font-size: 13px; font-weight: 600; cursor: pointer; text-decoration: none;
      transition: transform .1s ease, opacity .15s ease;
    }
    button:active, a.btn:active { transform: scale(0.98); }
    button:disabled { opacity: .45; cursor: not-allowed; }
    .btn-gold { background: var(--gold); color: #192233; }
    .btn-rose { background: var(--rose); color: #26101d; }
    .btn-ghost { background: var(--surface-2); color: var(--text); border-color: var(--border); }
    .chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
    .chip {
      padding: 4px 10px; border-radius: 999px; font-size: 12px;
      background: var(--surface-2); border: 1px solid var(--border); color: var(--muted); cursor: pointer;
    }
    .chip:hover { color: var(--text); border-color: var(--gold); }
    .status { margin-top: 12px; font-size: 13px; min-height: 20px; }
    .ok { color: var(--ok); }
    .err { color: var(--err); }
    .stat-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; margin-top: 12px; }
    .stat { background: var(--surface-2); border-radius: 10px; padding: 10px; text-align: center; }
    .stat b { display: block; font-size: 20px; color: var(--gold); }
    .stat span { font-size: 12px; color: var(--muted); }
    .list { margin-top: 12px; display: flex; flex-direction: column; gap: 8px; max-height: 240px; overflow: auto; }
    .item { padding: 10px 12px; border-radius: 10px; background: var(--surface-2); border: 1px solid var(--border); }
    .item .t { font-weight: 600; font-size: 14px; }
    .item .d { font-size: 12px; color: var(--muted); margin-top: 2px; }
  </style>
</head>
<body>
  <div class="wrap">
    <header>
      <div class="brand">
        <h1>StoryBridge · 小说工坊 &amp; 私密酒馆</h1>
        <p>本地联调控制台 · 三账号槽位隔离 · 共享资产主源 (SSOT) · 跨端联动</p>
      </div>
      <div class="row" style="margin-top:0">
        <span class="pill">● 服务运行中</span>
        <a class="btn btn-ghost" href="/docs" target="_blank">OpenAPI 文档</a>
      </div>
    </header>

    <div class="grid">
      <section class="card">
        <h2>1. 固定账号登录（无公开注册）</h2>
        <div class="chips">
          <span class="chip" onclick="fillDemo('alice','alice123')">演示槽位 #1 · alice</span>
          <span class="chip" onclick="fillDemo('bob','bob123')">演示槽位 #2 · bob</span>
          <span class="chip" onclick="fillDemo('carol','carol123')">演示槽位 #3 · carol</span>
        </div>
        <label for="user">账号</label>
        <input id="user" value="alice" autocomplete="username" />
        <label for="pass">密码</label>
        <input id="pass" type="password" value="alice123" autocomplete="current-password" />
        <div class="row">
          <button class="btn-gold" onclick="doLogin()">登录并加载资产</button>
          <button class="btn-ghost" onclick="doLogout()">退出登录</button>
        </div>
        <div id="authStatus" class="status"></div>
      </section>

      <section class="card">
        <h2>2. 一键无感 SSO 进入工作台</h2>
        <p style="margin:0;font-size:13px;color:var(--muted)">
          每次点击都会向后端申请 30 秒一次性票据，通过同源回调种下隔离会话 Cookie 后直达对应工作台。
        </p>
        <div class="row">
          <button id="btnNovel" class="btn-gold" disabled onclick="openSso('novel')">打开小说工坊 (MuMuAINovel)</button>
          <button id="btnTavern" class="btn-rose" disabled onclick="openSso('tavern')">打开私密酒馆 (SillyTavern)</button>
        </div>
        <div id="ssoStatus" class="status"></div>
      </section>
    </div>

    <section class="card" style="margin-top:16px">
      <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap">
        <h2 style="margin:0">3. 当前账号共享资产概览</h2>
        <button id="btnRefresh" class="btn-ghost" disabled onclick="loadSnapshot()">刷新快照</button>
      </div>
      <div class="stat-grid">
        <div class="stat"><b id="cntWb">-</b><span>世界书</span></div>
        <div class="stat"><b id="cntCh">-</b><span>角色卡</span></div>
        <div class="stat"><b id="cntSc">-</b><span>剧本原稿</span></div>
        <div class="stat"><b id="cntPr">-</b><span>文风预设</span></div>
      </div>
      <div id="assetList" class="list">
        <div class="item"><div class="d">请先使用左侧演示账号登录，查看该槽位隔离的共享资产。</div></div>
      </div>
    </section>
  </div>

  <script>
    let accessToken = "";
    let currentAccount = null;

    function fillDemo(u, p) {
      document.getElementById("user").value = u;
      document.getElementById("pass").value = p;
    }

    function setLoggedIn(enabled) {
      document.getElementById("btnNovel").disabled = !enabled;
      document.getElementById("btnTavern").disabled = !enabled;
      document.getElementById("btnRefresh").disabled = !enabled;
    }

    async function doLogin() {
      const st = document.getElementById("authStatus");
      st.className = "status";
      st.textContent = "正在验证固定槽位账号...";
      const username = document.getElementById("user").value.trim();
      const password = document.getElementById("pass").value;
      try {
        const res = await fetch("/api/auth/login", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ username, password })
        });
        const data = await res.json();
        if (!res.ok) throw new Error(data.detail || "登录失败");
        accessToken = data.access_token;
        currentAccount = data.account;
        st.className = "status ok";
        st.textContent = `已登录：${data.account.display_name}（槽位 #${data.account.slot}）`;
        setLoggedIn(true);
        await loadSnapshot();
      } catch (e) {
        st.className = "status err";
        st.textContent = "登录失败：" + e.message;
        setLoggedIn(false);
      }
    }

    function doLogout() {
      accessToken = "";
      currentAccount = null;
      setLoggedIn(false);
      document.getElementById("authStatus").textContent = "已清除当前浏览器登录态。";
      document.getElementById("ssoStatus").textContent = "";
      ["cntWb", "cntCh", "cntSc", "cntPr"].forEach(id => document.getElementById(id).textContent = "-");
      document.getElementById("assetList").innerHTML = '<div class="item"><div class="d">已退出登录。</div></div>';
    }

    async function openSso(target) {
      const st = document.getElementById("ssoStatus");
      st.className = "status";
      st.textContent = "正在签发 30s 一次性 SSO 票据...";
      try {
        const res = await fetch("/api/sso/tickets", {
          method: "POST",
          headers: { "Content-Type": "application/json", "Authorization": "Bearer " + accessToken },
          body: JSON.stringify({ target })
        });
        const data = await res.json();
        if (!res.ok) throw new Error(data.detail || "签发票据失败");
        st.className = "status ok";
        st.textContent = `票据签发成功，正在新标签页打开 ${target === "novel" ? "小说工坊" : "私密酒馆"}...`;
        window.open(data.callback_url, "_blank");
      } catch (e) {
        st.className = "status err";
        st.textContent = "SSO 失败：" + e.message;
      }
    }

    async function loadSnapshot() {
      const res = await fetch("/api/assets/snapshot", {
        headers: { "Authorization": "Bearer " + accessToken }
      });
      if (!res.ok) return;
      const snap = await res.json();
      document.getElementById("cntWb").textContent = snap.worldbooks.length;
      document.getElementById("cntCh").textContent = snap.characters.length;
      document.getElementById("cntSc").textContent = snap.scripts.length;
      document.getElementById("cntPr").textContent = snap.presets.length;
      const list = document.getElementById("assetList");
      const rows = [];
      snap.worldbooks.forEach(w => rows.push(`<div class="item"><div class="t">📖 世界书 · ${w.name}（${w.entries.length} 条目）</div><div class="d">${w.description || "无简介"}</div></div>`));
      snap.characters.forEach(c => rows.push(`<div class="item"><div class="t">🎭 角色卡 · ${c.name}</div><div class="d">${c.description || c.personality || "无描述"}</div></div>`));
      snap.scripts.forEach(s => rows.push(`<div class="item"><div class="t">📝 剧本 · ${s.title}</div><div class="d">${s.summary || "无摘要"}</div></div>`));
      snap.presets.forEach(p => rows.push(`<div class="item"><div class="t">🎨 文风预设 · ${p.name}</div><div class="d">${p.style_guide || "无文风说明"}</div></div>`));
      list.innerHTML = rows.length ? rows.join("") : '<div class="item"><div class="d">当前槽位暂无共享资产（体现三账号严格隔离）。</div></div>';
    }
  </script>
</body>
</html>
"""
