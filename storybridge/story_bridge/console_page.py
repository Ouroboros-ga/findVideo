"""Zero-dependency, secure web control panel for StoryBridge served at GET /."""

LOCAL_CONSOLE_HTML = r"""<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>StoryBridge · 模型与创作控制台</title>
  <style>
    :root {
      --bg: #0c1018;
      --bg-2: #121826;
      --surface: #171f30;
      --surface-2: #1e283e;
      --border: #2a3854;
      --border-strong: #3c5077;
      --gold: #f0be67;
      --gold-dim: rgba(240, 190, 103, 0.14);
      --rose: #e08ab3;
      --text: #eef3fb;
      --muted: #98abc9;
      --ok: #5cd39c;
      --ok-bg: rgba(92, 211, 156, 0.12);
      --err: #f27c7c;
      --err-bg: rgba(242, 124, 124, 0.12);
      --radius: 14px;
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      min-height: 100vh;
      color: var(--text);
      background:
        radial-gradient(ellipse 70% 50% at 10% 0%, rgba(240, 190, 103, 0.08), transparent 60%),
        radial-gradient(ellipse 60% 45% at 90% 10%, rgba(224, 138, 179, 0.08), transparent 55%),
        var(--bg);
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", sans-serif;
      line-height: 1.55;
      font-size: 14px;
    }
    .hidden { display: none !important; }
    .wrap { max-width: 1040px; margin: 0 auto; padding: 24px 18px 64px; }

    /* Login Gate */
    .login-shell {
      min-height: calc(100vh - 48px);
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 16px;
    }
    .login-card {
      width: 100%;
      max-width: 420px;
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 18px;
      padding: 28px 24px;
      box-shadow: 0 20px 50px rgba(0, 0, 0, 0.45);
    }
    .login-card h1 { margin: 0 0 6px; font-size: 22px; letter-spacing: 0.2px; }
    .login-card .sub { margin: 0 0 20px; color: var(--muted); font-size: 13px; }
    .shield-badge {
      display: inline-flex; align-items: center; gap: 6px;
      padding: 4px 10px; border-radius: 999px; font-size: 12px; font-weight: 600;
      background: var(--gold-dim); color: var(--gold); border: 1px solid rgba(240, 190, 103, 0.35);
      margin-bottom: 12px;
    }

    /* Top Bar */
    header.topbar {
      display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between;
      gap: 12px; margin-bottom: 20px; padding-bottom: 16px; border-bottom: 1px solid var(--border);
    }
    .brand h1 { margin: 0; font-size: 20px; font-weight: 700; }
    .brand p { margin: 2px 0 0; color: var(--muted); font-size: 12px; }
    .top-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
    .pill {
      display: inline-flex; align-items: center; gap: 6px; padding: 5px 11px;
      border-radius: 999px; font-size: 12px; font-weight: 600;
      background: var(--ok-bg); color: var(--ok); border: 1px solid rgba(92, 211, 156, 0.3);
    }

    /* Tabs */
    .tabs {
      display: flex; gap: 8px; margin-bottom: 20px; flex-wrap: wrap;
    }
    .tab-btn {
      padding: 9px 16px; border-radius: 10px; font-size: 13px; font-weight: 600;
      background: var(--surface); color: var(--muted); border: 1px solid var(--border); cursor: pointer;
    }
    .tab-btn.active {
      background: var(--gold-dim); color: var(--gold); border-color: rgba(240, 190, 103, 0.55);
    }

    /* Cards & Forms */
    .card {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: var(--radius);
      padding: 20px;
      margin-bottom: 16px;
      box-shadow: 0 8px 26px rgba(0, 0, 0, 0.22);
    }
    .card-head {
      display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between;
      gap: 10px; margin-bottom: 14px;
    }
    .card h2 { margin: 0; font-size: 16px; }
    .card h3 { margin: 0 0 8px; font-size: 14px; }
    .muted { color: var(--muted); font-size: 12.5px; }

    label { display: block; font-size: 12px; color: var(--muted); margin: 11px 0 5px; font-weight: 500; }
    input, select, textarea {
      width: 100%; padding: 9px 12px; border-radius: 10px;
      border: 1px solid var(--border); background: var(--surface-2); color: var(--text);
      font-size: 13.5px; outline: none; font-family: inherit;
    }
    input:focus, select:focus, textarea:focus { border-color: var(--gold); }
    input[type="range"] { padding: 0; accent-color: var(--gold); background: transparent; border: none; }

    .grid-2 { display: grid; grid-template-columns: repeat(auto-fit, minmax(240px, 1fr)); gap: 12px; }
    .grid-3 { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 12px; }
    .row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }

    button, a.btn {
      display: inline-flex; align-items: center; justify-content: center; gap: 6px;
      padding: 8px 14px; border-radius: 10px; border: 1px solid transparent;
      font-size: 13px; font-weight: 600; cursor: pointer; text-decoration: none;
      transition: opacity .15s ease, transform .08s ease, border-color .15s ease;
    }
    button:active, a.btn:active { transform: scale(0.98); }
    button:disabled { opacity: 0.45; cursor: not-allowed; }
    .btn-gold { background: var(--gold); color: #161c29; }
    .btn-rose { background: var(--rose); color: #24101c; }
    .btn-ghost { background: var(--surface-2); color: var(--text); border-color: var(--border); }
    .btn-ghost:hover { border-color: var(--border-strong); }
    .btn-danger { background: var(--err-bg); color: var(--err); border-color: rgba(242, 124, 124, 0.35); }
    .btn-sm { padding: 5px 10px; font-size: 12px; border-radius: 8px; }

    /* Chips */
    .chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
    .chip {
      padding: 4px 10px; border-radius: 999px; font-size: 12px;
      background: var(--surface-2); border: 1px solid var(--border); color: var(--muted);
      cursor: pointer; user-select: none;
    }
    .chip:hover { color: var(--text); border-color: var(--gold); }
    .chip.active {
      background: var(--gold-dim); color: var(--gold); border-color: rgba(240, 190, 103, 0.6);
    }

    /* Provider list */
    .provider-card {
      background: var(--bg-2); border: 1px solid var(--border); border-radius: 12px;
      padding: 15px 16px; margin-bottom: 12px;
    }
    .provider-card.disabled { opacity: 0.6; }
    .provider-title { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
    .provider-title strong { font-size: 15px; }
    .badge {
      display: inline-block; padding: 2px 8px; border-radius: 999px; font-size: 11px; font-weight: 600;
      background: var(--surface-2); color: var(--muted); border: 1px solid var(--border);
    }
    .badge-ok { background: var(--ok-bg); color: var(--ok); border-color: rgba(92, 211, 156, 0.35); }
    .badge-gold { background: var(--gold-dim); color: var(--gold); border-color: rgba(240, 190, 103, 0.35); }

    /* Collapsible Advanced Params */
    details.adv-box {
      margin-top: 14px;
      background: var(--bg-2);
      border: 1px solid var(--border);
      border-radius: 12px;
      padding: 12px 14px;
    }
    details.adv-box > summary {
      cursor: pointer;
      list-style: none;
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      font-weight: 600;
      font-size: 13px;
    }
    details.adv-box > summary::-webkit-details-marker { display: none; }
    .adv-body { margin-top: 14px; padding-top: 12px; border-top: 1px dashed var(--border); }

    .status { margin-top: 10px; font-size: 13px; min-height: 18px; }
    .ok { color: var(--ok); }
    .err { color: var(--err); }

    .code-box {
      font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
      font-size: 12.5px; background: var(--bg); border: 1px solid var(--border);
      border-radius: 8px; padding: 8px 10px; word-break: break-all; color: var(--gold);
    }
    .stat-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(110px, 1fr)); gap: 10px; margin-top: 10px; }
    .stat { background: var(--bg-2); border: 1px solid var(--border); border-radius: 10px; padding: 12px; text-align: center; }
    .stat b { display: block; font-size: 20px; color: var(--gold); }
    .stat span { font-size: 12px; color: var(--muted); }
    .model-picker {
      max-height: 180px; overflow: auto; padding: 8px; background: var(--bg);
      border: 1px solid var(--border); border-radius: 10px; margin-top: 8px;
    }
  </style>
</head>
<body>
  <!-- 1. Login Gate -->
  <div id="loginView" class="login-shell">
    <div class="login-card">
      <div class="shield-badge">🔒 私有安全面板 · 禁止公开注册</div>
      <h1>StoryBridge 控制台</h1>
      <p class="sub">集中配置多平台大模型密钥、长文防截断参数，并同步至手机 App、小说工坊与私密酒馆。</p>

      <div id="demoHintBox" class="hidden" style="margin-bottom:10px">
        <div class="muted">本地演示快捷填充：</div>
        <div class="chips">
          <span class="chip" onclick="fillDemo('alice','alice123')">槽位 #1 · alice</span>
          <span class="chip" onclick="fillDemo('bob','bob123')">槽位 #2 · bob</span>
          <span class="chip" onclick="fillDemo('carol','carol123')">槽位 #3 · carol</span>
        </div>
      </div>

      <label for="loginUser">管理员账号</label>
      <input id="loginUser" placeholder="输入账号" autocomplete="username" />

      <label for="loginPass">密码</label>
      <input id="loginPass" type="password" placeholder="输入密码" autocomplete="current-password" />

      <div id="accessCodeWrap" class="hidden">
        <label for="loginCode">面板安全访问口令</label>
        <input id="loginCode" type="password" placeholder="输入额外安全口令" autocomplete="off" />
      </div>

      <div class="row" style="margin-top:18px">
        <button id="loginBtn" class="btn-gold" style="width:100%" onclick="doLogin()">安全登录</button>
      </div>
      <div id="loginStatus" class="status"></div>
    </div>
  </div>

  <!-- 2. Main Console -->
  <div id="appView" class="wrap hidden">
    <header class="topbar">
      <div class="brand">
        <h1>StoryBridge · 模型与创作控制台</h1>
        <p id="accountBanner">已登录</p>
      </div>
      <div class="top-actions">
        <span class="pill">● 服务在线</span>
        <a id="docsLink" class="btn btn-ghost btn-sm hidden" href="/docs" target="_blank">API 文档</a>
        <button class="btn-ghost btn-sm" onclick="doLogout()">退出登录</button>
      </div>
    </header>

    <div class="tabs">
      <button class="tab-btn active" data-tab="providers" onclick="switchTab('providers')">1. 大模型平台 &amp; 密钥</button>
      <button class="tab-btn" data-tab="prefs" onclick="switchTab('prefs')">2. App 默认模型分工</button>
      <button class="tab-btn" data-tab="workbench" onclick="switchTab('workbench')">3. 工作台入口 &amp; 资产</button>
    </div>

    <!-- TAB 1: Providers -->
    <section id="tab-providers">
      <div class="card">
        <div class="card-head">
          <div>
            <h2>已接入的大模型平台</h2>
            <div class="muted">API Key 经服务端加密保存，仅脱敏显示；启用后的模型会立刻出现在你的手机 App 模型列表中。</div>
          </div>
          <button class="btn-gold" onclick="openProviderForm()">+ 添加模型平台</button>
        </div>

        <div id="providerList"></div>
        <div id="providerListStatus" class="status"></div>
      </div>

      <!-- Add / Edit Provider Form -->
      <div id="providerFormCard" class="card hidden">
        <div class="card-head">
          <h2 id="formTitle">添加大模型平台</h2>
          <button class="btn-ghost btn-sm" onclick="closeProviderForm()">取消</button>
        </div>

        <div class="muted">快速选择常见平台模板（自动填入 Base URL 与推荐长文上下文上限）：</div>
        <div class="chips" id="presetChips"></div>

        <input type="hidden" id="fId" />
        <div class="grid-2" style="margin-top:8px">
          <div>
            <label for="fName">平台显示名称</label>
            <input id="fName" placeholder="如：DeepSeek 官方 / OpenAI / 硅基流动" />
          </div>
          <div>
            <label for="fBaseUrl">API Base URL（OpenAI 兼容地址）</label>
            <input id="fBaseUrl" placeholder="如：https://api.deepseek.com/v1" />
          </div>
        </div>

        <div class="grid-2">
          <div>
            <label for="fApiKey">API Key <span id="fKeyHint" class="muted"></span></label>
            <input id="fApiKey" type="password" placeholder="粘贴该平台的 API Key (sk-...)" autocomplete="new-password" />
          </div>
          <div>
            <label>&nbsp;</label>
            <div class="row">
              <button class="btn-ghost" type="button" onclick="probeModels()">🔍 测试连通并拉取模型</button>
              <span id="probeStatus" class="muted"></span>
            </div>
          </div>
        </div>

        <label for="fModelsInput">启用的模型列表（逗号或换行分隔，或从下方探测结果直接点击勾选）</label>
        <textarea id="fModelsInput" rows="2" placeholder="例如：deepseek-chat, deepseek-reasoner"></textarea>

        <div id="probedModelsWrap" class="hidden">
          <div class="row" style="margin-top:8px; justify-content:space-between">
            <span class="muted">点击下方模型标签加入/移除启用列表：</span>
            <input id="modelFilter" placeholder="搜索过滤模型名..." style="max-width:220px; padding:5px 9px; font-size:12px" oninput="renderProbedChips()" />
          </div>
          <div id="probedModelsList" class="model-picker chips"></div>
        </div>

        <!-- Collapsible Long-Text Parameters -->
        <details class="adv-box" id="advParamsBox">
          <summary>
            <span>⚙️ 高级生成参数（已内置长文防截断默认值，平时无需修改）</span>
            <span id="advSummaryBadge" class="badge badge-gold">上下文 128K · 输出 8192 · 温度 0.80 · Top-P 0.95</span>
          </summary>
          <div class="adv-body">
            <div class="grid-2">
              <div>
                <label for="fContext">上下文窗口 Context Window (tokens)</label>
                <input id="fContext" type="number" min="1024" max="4000000" step="1024" value="128000" oninput="updateAdvBadge()" />
                <div class="chips">
                  <span class="chip" onclick="setNum('fContext',32768)">32K</span>
                  <span class="chip" onclick="setNum('fContext',65536)">64K</span>
                  <span class="chip" onclick="setNum('fContext',128000)">128K (推荐)</span>
                  <span class="chip" onclick="setNum('fContext',200000)">200K</span>
                  <span class="chip" onclick="setNum('fContext',1000000)">1M</span>
                </div>
              </div>
              <div>
                <label for="fMaxTokens">单次最大输出 Max Tokens（0 = 交给模型原生上限）</label>
                <input id="fMaxTokens" type="number" min="0" max="200000" step="512" value="8192" oninput="updateAdvBadge()" />
                <div class="chips">
                  <span class="chip" onclick="setNum('fMaxTokens',4096)">4096</span>
                  <span class="chip" onclick="setNum('fMaxTokens',8192)">8192 (防截断默认)</span>
                  <span class="chip" onclick="setNum('fMaxTokens',16384)">16384</span>
                  <span class="chip" onclick="setNum('fMaxTokens',32768)">32768</span>
                  <span class="chip" onclick="setNum('fMaxTokens',0)">不限制</span>
                </div>
              </div>
            </div>

            <div class="grid-2" style="margin-top:8px">
              <div>
                <label for="fTemp">温度 Temperature：<strong id="fTempVal">0.80</strong></label>
                <input id="fTemp" type="range" min="0" max="2" step="0.05" value="0.8" oninput="syncTemp(this.value)" />
                <div class="chips">
                  <span class="chip" onclick="syncTemp(0.3)">0.3 严谨大纲</span>
                  <span class="chip" onclick="syncTemp(0.8)">0.8 均衡写作</span>
                  <span class="chip" onclick="syncTemp(1.1)">1.1 创意扮演</span>
                </div>
              </div>
              <div>
                <label for="fTopP">核采样 Top-P（默认 0.95）</label>
                <input id="fTopP" type="number" min="0" max="1" step="0.05" value="0.95" oninput="updateAdvBadge()" />
              </div>
            </div>

            <div class="grid-3" style="margin-top:8px">
              <div>
                <label for="fPres">话题新颖度 Presence Penalty</label>
                <input id="fPres" type="number" min="-2" max="2" step="0.1" value="0" />
              </div>
              <div>
                <label for="fFreq">重复惩罚 Frequency Penalty</label>
                <input id="fFreq" type="number" min="-2" max="2" step="0.1" value="0" />
              </div>
              <div>
                <label for="fTimeout">长文超时时间（秒）</label>
                <input id="fTimeout" type="number" min="10" max="600" step="10" value="180" oninput="updateAdvBadge()" />
              </div>
            </div>

            <div class="row" style="margin-top:12px">
              <button type="button" class="btn-ghost btn-sm" onclick="resetDefaultParams()">恢复长文推荐默认值</button>
              <span class="muted">推理模型（如 o1/o3/deepseek-reasoner）会自动适配兼容参数，不会报 400。</span>
            </div>
          </div>
        </details>

        <div class="row" style="margin-top:16px">
          <button class="btn-gold" onclick="saveProvider()">保存平台配置</button>
          <button class="btn-ghost" onclick="closeProviderForm()">取消</button>
          <span id="formStatus" class="status" style="margin-top:0"></span>
        </div>
      </div>

      <!-- Unified OpenAI Gateway Card -->
      <div class="card">
        <div class="card-head">
          <div>
            <h2>统一 OpenAI 兼容聚合入口（可选给酒馆 / 小说工坊 / 其他客户端共用）</h2>
            <div class="muted">一次配置，全端共用。所有通过此入口发出的请求都会自动套用你上面设定的长文防截断默认参数。</div>
          </div>
          <button class="btn-ghost btn-sm" onclick="rotateGatewayKey()">生成 / 重置聚合密钥</button>
        </div>
        <div class="grid-2">
          <div>
            <div class="muted" style="margin-bottom:4px">聚合 API 地址 (Base URL)</div>
            <div id="gwUrl" class="code-box">-</div>
          </div>
          <div>
            <div class="muted" style="margin-bottom:4px">聚合访问密钥 (Gateway Key)</div>
            <div id="gwKey" class="code-box">-</div>
          </div>
        </div>
        <div id="gwStatus" class="status"></div>
      </div>
    </section>

    <!-- TAB 2: App Model Preferences -->
    <section id="tab-prefs" class="hidden">
      <div class="card">
        <div class="card-head">
          <div>
            <h2>App 默认模型分工（与手机 App 实时同步）</h2>
            <div class="muted">你在上面「大模型平台」勾选的模型会自动出现在这里和手机 App 的下拉列表中。</div>
          </div>
          <button class="btn-ghost btn-sm" onclick="loadModelsAndPrefs()">🔄 刷新模型池</button>
        </div>

        <div class="grid-2">
          <div>
            <label for="prefPlan">大纲规划模型（推荐逻辑强/长上下文）</label>
            <select id="prefPlan"></select>
          </div>
          <div>
            <label for="prefWrite">正文写作 &amp; 润色模型（推荐文笔细腻）</label>
            <select id="prefWrite"></select>
          </div>
          <div>
            <label for="prefRoleplay">私密酒馆扮演模型</label>
            <select id="prefRoleplay"></select>
          </div>
          <div>
            <label for="prefEmbed">向量检索 / 记忆模型（可选）</label>
            <select id="prefEmbed"></select>
          </div>
        </div>

        <div class="row" style="margin-top:16px">
          <button class="btn-gold" onclick="savePrefs()">保存并同步到 App</button>
          <span id="prefsStatus" class="status" style="margin-top:0"></span>
        </div>
      </div>
    </section>

    <!-- TAB 3: Workbench & Assets -->
    <section id="tab-workbench" class="hidden">
      <div class="card">
        <h2>一键无感 SSO 进入双端工作台</h2>
        <p class="muted" style="margin-top:4px">使用 30 秒一次性票据换取隔离会话 Cookie，无需重复登录。</p>
        <div class="row" style="margin-top:12px">
          <button class="btn-gold" onclick="openWorkbench('novel')">📖 打开小说工坊 (MuMuAINovel)</button>
          <button class="btn-rose" onclick="openWorkbench('tavern')">🍷 打开私密酒馆 (SillyTavern)</button>
        </div>
        <div id="ssoStatus" class="status"></div>
      </div>

      <div class="card">
        <h2>共享资产库概览</h2>
        <div class="stat-grid">
          <div class="stat"><b id="cntWb">-</b><span>世界书</span></div>
          <div class="stat"><b id="cntChar">-</b><span>角色卡</span></div>
          <div class="stat"><b id="cntScript">-</b><span>剧本</span></div>
          <div class="stat"><b id="cntPreset">-</b><span>文风预设</span></div>
        </div>
      </div>
    </section>
  </div>

<script>
const TOKEN_KEY = "sb_panel_access_token";
const ACCOUNT_KEY = "sb_panel_account";
const PRESETS = [
  { name: "DeepSeek 官方", type: "deepseek", url: "https://api.deepseek.com/v1", cw: 128000, mt: 8192, models: ["deepseek-chat", "deepseek-reasoner"] },
  { name: "OpenAI 官方", type: "openai", url: "https://api.openai.com/v1", cw: 128000, mt: 16384, models: ["gpt-4o", "gpt-4.1", "o3-mini"] },
  { name: "硅基流动 SiliconFlow", type: "siliconflow", url: "https://api.siliconflow.cn/v1", cw: 128000, mt: 8192, models: ["deepseek-ai/DeepSeek-V3", "deepseek-ai/DeepSeek-R1"] },
  { name: "阿里云百炼 DashScope", type: "dashscope", url: "https://dashscope.aliyuncs.com/compatible-mode/v1", cw: 128000, mt: 8192, models: ["qwen-max", "qwen-plus", "deepseek-v3"] },
  { name: "火山方舟 Volcengine", type: "volcengine", url: "https://ark.cn-beijing.volces.com/api/v3", cw: 128000, mt: 8192, models: [] },
  { name: "OpenRouter", type: "openrouter", url: "https://openrouter.ai/api/v1", cw: 200000, mt: 16384, models: ["anthropic/claude-3.7-sonnet", "google/gemini-2.5-pro"] },
  { name: "Google Gemini (兼容)", type: "gemini", url: "https://generativelanguage.googleapis.com/v1beta/openai", cw: 1000000, mt: 8192, models: ["gemini-2.5-pro", "gemini-2.5-flash"] },
  { name: "自定义 OpenAI 中转", type: "openai_compat", url: "", cw: 128000, mt: 8192, models: [] },
];

let state = {
  token: sessionStorage.getItem(TOKEN_KEY) || "",
  account: JSON.parse(sessionStorage.getItem(ACCOUNT_KEY) || "null"),
  providers: [],
  probedModels: [],
  availableModels: [],
  panelConfig: { require_access_code: false, show_demo_hints: false, docs_enabled: false },
};

const $ = (id) => document.getElementById(id);

function setStatus(id, msg, ok = true) {
  const el = $(id);
  if (!el) return;
  el.textContent = msg;
  el.className = "status " + (msg ? (ok ? "ok" : "err") : "");
}

function escapeHtml(s) {
  return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

async function api(path, opts = {}) {
  const headers = Object.assign({ "Content-Type": "application/json" }, opts.headers || {});
  if (state.token) headers["Authorization"] = "Bearer " + state.token;
  const resp = await fetch(path, Object.assign({}, opts, { headers }));
  if (resp.status === 401 && path !== "/api/auth/login") {
    doLogout("登录已过期，请重新登录");
    throw new Error("登录已过期");
  }
  const text = await resp.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  if (!resp.ok) {
    const detail = (data && data.detail) ? (typeof data.detail === "string" ? data.detail : JSON.stringify(data.detail)) : text;
    throw new Error(detail || ("HTTP " + resp.status));
  }
  return data;
}

function fillDemo(u, p) {
  $("loginUser").value = u;
  $("loginPass").value = p;
}

async function initPanel() {
  try {
    state.panelConfig = await api("/api/auth/panel-config");
    if (state.panelConfig.require_access_code) $("accessCodeWrap").classList.remove("hidden");
    if (state.panelConfig.show_demo_hints) $("demoHintBox").classList.remove("hidden");
    if (state.panelConfig.docs_enabled) $("docsLink").classList.remove("hidden");
  } catch {}

  renderPresetChips();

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
  $("accountBanner").textContent = `${a.display_name || a.username || "管理员"}（账号 ${a.username || ""} · 隔离槽位 #${a.slot || 1}）`;
  loadAllDashboardData();
}

async function doLogin() {
  const username = $("loginUser").value.trim();
  const password = $("loginPass").value;
  const access_code = $("loginCode") ? $("loginCode").value.trim() : "";
  if (!username || !password) {
    setStatus("loginStatus", "请填写账号和密码", false);
    return;
  }
  $("loginBtn").disabled = true;
  setStatus("loginStatus", "正在验证身份...");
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
    setStatus("loginStatus", "");
    showApp();
  } catch (e) {
    setStatus("loginStatus", "登录失败：" + e.message, false);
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
  showLogin();
  if (msg) setStatus("loginStatus", msg, false);
}

function switchTab(name) {
  ["providers", "prefs", "workbench"].forEach((t) => {
    $("tab-" + t).classList.toggle("hidden", t !== name);
  });
  document.querySelectorAll(".tab-btn").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.tab === name);
  });
  if (name === "prefs") loadModelsAndPrefs();
  if (name === "workbench") loadAssetCounts();
}

async function loadAllDashboardData() {
  await Promise.allSettled([loadProviders(), loadGatewayKey(), loadModelsAndPrefs(), loadAssetCounts()]);
}

function renderPresetChips() {
  $("presetChips").innerHTML = PRESETS.map((p, idx) =>
    `<span class="chip" onclick="applyPreset(${idx})">${escapeHtml(p.name)}</span>`
  ).join("");
}

function applyPreset(idx) {
  const p = PRESETS[idx];
  if (!p) return;
  if (!$("fId").value || !$("fName").value) $("fName").value = p.name;
  else $("fName").value = p.name;
  if (p.url) $("fBaseUrl").value = p.url;
  $("fContext").value = p.cw;
  $("fMaxTokens").value = p.mt;
  if (p.models.length && !$("fModelsInput").value.trim()) {
    $("fModelsInput").value = p.models.join(", ");
  }
  updateAdvBadge();
}

function setNum(id, val) {
  $(id).value = val;
  updateAdvBadge();
}

function syncTemp(val) {
  const n = Number(val);
  $("fTemp").value = n;
  $("fTempVal").textContent = n.toFixed(2);
  updateAdvBadge();
}

function resetDefaultParams() {
  $("fContext").value = 128000;
  $("fMaxTokens").value = 8192;
  syncTemp(0.8);
  $("fTopP").value = 0.95;
  $("fPres").value = 0;
  $("fFreq").value = 0;
  $("fTimeout").value = 180;
  updateAdvBadge();
}

function formatK(n) {
  const num = Number(n) || 0;
  if (num >= 1000000) return (num / 1000000).toFixed(num % 1000000 === 0 ? 0 : 1) + "M";
  if (num >= 1000) return Math.round(num / 1000) + "K";
  return String(num);
}

function updateAdvBadge() {
  const cw = formatK($("fContext").value);
  const mtRaw = Number($("fMaxTokens").value);
  const mt = mtRaw === 0 ? "不限" : String(mtRaw);
  const temp = Number($("fTemp").value).toFixed(2);
  const tp = Number($("fTopP").value).toFixed(2);
  const to = $("fTimeout").value || "180";
  $("advSummaryBadge").textContent = `上下文 ${cw} · 输出 ${mt} · 温度 ${temp} · Top-P ${tp} · ${to}s`;
}

function openProviderForm(provider = null) {
  $("providerFormCard").classList.remove("hidden");
  $("probedModelsWrap").classList.add("hidden");
  state.probedModels = [];
  setStatus("formStatus", "");
  $("probeStatus").textContent = "";

  if (provider) {
    $("formTitle").textContent = `编辑平台 · ${provider.name}`;
    $("fId").value = provider.id;
    $("fName").value = provider.name;
    $("fBaseUrl").value = provider.base_url;
    $("fApiKey").value = "";
    $("fKeyHint").textContent = `（已保存 ${provider.api_key_masked}，留空则保持不变）`;
    $("fModelsInput").value = (provider.models || []).join(", ");
    $("fContext").value = provider.params.context_window;
    $("fMaxTokens").value = provider.params.max_tokens;
    syncTemp(provider.params.temperature);
    $("fTopP").value = provider.params.top_p;
    $("fPres").value = provider.params.presence_penalty;
    $("fFreq").value = provider.params.frequency_penalty;
    $("fTimeout").value = provider.params.timeout_seconds;
  } else {
    $("formTitle").textContent = "添加大模型平台";
    $("fId").value = "";
    $("fName").value = "";
    $("fBaseUrl").value = "";
    $("fApiKey").value = "";
    $("fKeyHint").textContent = "";
    $("fModelsInput").value = "";
    resetDefaultParams();
  }
  updateAdvBadge();
  $("providerFormCard").scrollIntoView({ behavior: "smooth", block: "nearest" });
}

function closeProviderForm() {
  $("providerFormCard").classList.add("hidden");
}

function parseModelsInput() {
  return $("fModelsInput").value
    .split(/[,\n]+/)
    .map((s) => s.trim())
    .filter(Boolean);
}

function toggleModelChip(modelId) {
  const list = parseModelsInput();
  const idx = list.indexOf(modelId);
  if (idx >= 0) list.splice(idx, 1);
  else list.push(modelId);
  $("fModelsInput").value = list.join(", ");
  renderProbedChips();
}

function renderProbedChips() {
  const q = ($("modelFilter").value || "").trim().toLowerCase();
  const selected = new Set(parseModelsInput());
  const filtered = state.probedModels.filter((m) => !q || m.toLowerCase().includes(q));
  $("probedModelsList").innerHTML = filtered.slice(0, 120).map((m) =>
    `<span class="chip ${selected.has(m) ? "active" : ""}" data-model="${escapeHtml(m)}" onclick="toggleModelChip(this.dataset.model)">${selected.has(m) ? "✓ " : "+ "}${escapeHtml(m)}</span>`
  ).join("") || `<span class="muted">无匹配模型</span>`;
}

async function probeModels() {
  const provider_id = $("fId").value || null;
  const base_url = $("fBaseUrl").value.trim();
  const api_key = $("fApiKey").value.trim();
  if (!base_url) {
    $("probeStatus").textContent = "请先填写 Base URL";
    return;
  }
  $("probeStatus").textContent = "正在探测上游模型列表...";
  try {
    const res = await api("/api/providers/probe", {
      method: "POST",
      body: JSON.stringify({ provider_id, base_url, api_key }),
    });
    if (!res.ok) {
      $("probeStatus").textContent = `❌ ${res.message} (${res.latency_ms}ms)`;
      return;
    }
    $("probeStatus").textContent = `✅ ${res.message} (${res.latency_ms}ms)`;
    state.probedModels = res.models || [];
    if (state.probedModels.length) {
      $("probedModelsWrap").classList.remove("hidden");
      renderProbedChips();
    }
  } catch (e) {
    $("probeStatus").textContent = "❌ 探测失败：" + e.message;
  }
}

async function saveProvider() {
  const id = $("fId").value;
  const name = $("fName").value.trim();
  const base_url = $("fBaseUrl").value.trim();
  const api_key = $("fApiKey").value.trim();
  const models = parseModelsInput();
  if (!name || !base_url) {
    setStatus("formStatus", "请填写平台名称和 Base URL", false);
    return;
  }
  if (!id && !api_key) {
    setStatus("formStatus", "新建平台必须填写 API Key", false);
    return;
  }
  const params = {
    context_window: Number($("fContext").value) || 128000,
    max_tokens: Number($("fMaxTokens").value) || 0,
    temperature: Number($("fTemp").value),
    top_p: Number($("fTopP").value),
    presence_penalty: Number($("fPres").value) || 0,
    frequency_penalty: Number($("fFreq").value) || 0,
    timeout_seconds: Number($("fTimeout").value) || 180,
  };

  setStatus("formStatus", "正在保存...");
  try {
    if (id) {
      const payload = { name, base_url, models, params };
      if (api_key) payload.api_key = api_key;
      await api(`/api/providers/${encodeURIComponent(id)}`, {
        method: "PUT",
        body: JSON.stringify(payload),
      });
    } else {
      await api("/api/providers", {
        method: "POST",
        body: JSON.stringify({ name, base_url, api_key, models, params, enabled: true }),
      });
    }
    closeProviderForm();
    setStatus("providerListStatus", "✅ 平台配置已保存，模型列表已即时同步到 App！", true);
    await Promise.allSettled([loadProviders(), loadModelsAndPrefs()]);
  } catch (e) {
    setStatus("formStatus", "保存失败：" + e.message, false);
  }
}

async function loadProviders() {
  const list = await api("/api/providers");
  state.providers = list || [];
  if (!state.providers.length) {
    $("providerList").innerHTML = `
      <div class="provider-card" style="text-align:center; padding:28px 16px">
        <div style="font-size:15px; font-weight:600; margin-bottom:6px">尚未配置任何大模型平台</div>
        <div class="muted" style="margin-bottom:14px">点击右上角「+ 添加模型平台」，填入 DeepSeek / OpenAI / 硅基流动等密钥后，手机 App 即可直接选模型。</div>
        <button class="btn-gold" onclick="openProviderForm()">立即添加第一个平台</button>
      </div>`;
    return;
  }

  $("providerList").innerHTML = state.providers.map((p) => {
    const mt = p.params.max_tokens === 0 ? "不限" : p.params.max_tokens;
    const modelsHtml = (p.models || []).length
      ? p.models.map((m) => `<span class="badge">${escapeHtml(m)}</span>`).join(" ")
      : `<span class="muted">未指定模型（请编辑添加或点击拉取）</span>`;
    return `
      <div class="provider-card ${p.enabled ? "" : "disabled"}">
        <div class="card-head" style="margin-bottom:8px">
          <div class="provider-title">
            <strong>${escapeHtml(p.name)}</strong>
            <span class="badge ${p.enabled ? "badge-ok" : ""}">${p.enabled ? "已启用" : "已停用"}</span>
            <span class="badge badge-gold">密钥 ${escapeHtml(p.api_key_masked || "未设")}</span>
          </div>
          <div class="row">
            <button class="btn-ghost btn-sm" onclick="chatTestProvider('${p.id}')">⚡ 对话真测</button>
            <button class="btn-ghost btn-sm" onclick="toggleProvider('${p.id}', ${!p.enabled})">${p.enabled ? "停用" : "启用"}</button>
            <button class="btn-ghost btn-sm" onclick="editProviderById('${p.id}')">编辑</button>
            <button class="btn-danger btn-sm" data-id="${escapeHtml(p.id)}" data-name="${escapeHtml(p.name)}" onclick="deleteProvider(this.dataset.id, this.dataset.name)">删除</button>
          </div>
        </div>
        <div class="muted" style="margin-bottom:6px">
          接口：<code>${escapeHtml(p.base_url)}</code> ·
          参数：上下文 <b>${formatK(p.params.context_window)}</b> / 最大输出 <b>${mt}</b> / 温度 <b>${Number(p.params.temperature).toFixed(2)}</b> / Top-P <b>${Number(p.params.top_p).toFixed(2)}</b> / 超时 <b>${p.params.timeout_seconds}s</b>
        </div>
        <div class="chips" style="margin-top:4px">${modelsHtml}</div>
        <div id="test-res-${p.id}" class="status" style="margin-top:6px"></div>
      </div>`;
  }).join("");
}

function editProviderById(id) {
  const p = state.providers.find((x) => x.id === id);
  if (p) openProviderForm(p);
}

async function toggleProvider(id, enabled) {
  try {
    await api(`/api/providers/${encodeURIComponent(id)}`, {
      method: "PUT",
      body: JSON.stringify({ enabled }),
    });
    await Promise.allSettled([loadProviders(), loadModelsAndPrefs()]);
  } catch (e) {
    setStatus("providerListStatus", "切换失败：" + e.message, false);
  }
}

async function deleteProvider(id, name) {
  if (!confirm(`确认删除平台「${name}」及其加密保存的 API Key 吗？`)) return;
  try {
    await api(`/api/providers/${encodeURIComponent(id)}`, { method: "DELETE" });
    setStatus("providerListStatus", `已删除平台「${name}」`, true);
    await Promise.allSettled([loadProviders(), loadModelsAndPrefs()]);
  } catch (e) {
    setStatus("providerListStatus", "删除失败：" + e.message, false);
  }
}

async function chatTestProvider(id) {
  const elId = "test-res-" + id;
  setStatus(elId, "正在向真实模型发送测试对话...");
  try {
    const res = await api(`/api/providers/${encodeURIComponent(id)}/chat-test`, {
      method: "POST",
      body: JSON.stringify({ prompt: "请简短回复：连接正常" }),
    });
    if (res.ok) {
      setStatus(elId, `✅ [${res.model}] ${res.latency_ms}ms · 回复：「${res.reply.slice(0, 80)}」 · 下发参数 ${JSON.stringify(res.applied_params)}`, true);
    } else {
      setStatus(elId, `❌ 测试失败 (${res.latency_ms}ms)：${res.error}`, false);
    }
  } catch (e) {
    setStatus(elId, "❌ 测试请求失败：" + e.message, false);
  }
}

async function loadGatewayKey() {
  try {
    const res = await api("/api/providers/gateway-key");
    $("gwUrl").textContent = res.openai_base_url || (location.origin + "/v1");
    $("gwKey").textContent = res.key_preview + "（点击右侧按钮重置可查看完整新密钥）";
  } catch {}
}

async function rotateGatewayKey() {
  if (!confirm("生成新的聚合密钥后，旧的聚合密钥将立即失效。确定继续？")) return;
  try {
    const res = await api("/api/providers/gateway-key/rotate", { method: "POST" });
    $("gwUrl").textContent = res.openai_base_url;
    $("gwKey").textContent = res.full_key;
    setStatus("gwStatus", "✅ 已生成新聚合密钥（请立即复制保存，刷新页面后将只显示脱敏掩码）", true);
  } catch (e) {
    setStatus("gwStatus", "重置失败：" + e.message, false);
  }
}

async function loadModelsAndPrefs() {
  try {
    const [mRes, pRes] = await Promise.all([api("/api/models"), api("/api/preferences/models")]);
    state.availableModels = mRes.models || [];
    const fillSelect = (id, current) => {
      const sel = $(id);
      const opts = [`<option value="">（未指定 / 随工作台默认）</option>`];
      let found = !current;
      state.availableModels.forEach((m) => {
        if (m.id === current) found = true;
        const label = `${m.id}  [${m.owned_by || "平台"} · ${formatK(m.context_window)}/${m.max_tokens || "不限"}]`;
        opts.push(`<option value="${escapeHtml(m.id)}" ${m.id === current ? "selected" : ""}>${escapeHtml(label)}</option>`);
      });
      if (!found && current) {
        opts.push(`<option value="${escapeHtml(current)}" selected>${escapeHtml(current)}（当前已保存）</option>`);
      }
      sel.innerHTML = opts.join("");
    };
    fillSelect("prefPlan", pRes.planning_model || "");
    fillSelect("prefWrite", pRes.writing_model || "");
    fillSelect("prefRoleplay", pRes.roleplay_model || "");
    fillSelect("prefEmbed", pRes.embedding_model || "");
  } catch (e) {
    setStatus("prefsStatus", "拉取模型列表失败：" + e.message, false);
  }
}

async function savePrefs() {
  setStatus("prefsStatus", "正在保存...");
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
    setStatus("prefsStatus", "✅ 已保存，手机 App 下次打开/刷新设置页即刻生效", true);
  } catch (e) {
    setStatus("prefsStatus", "保存失败：" + e.message, false);
  }
}

async function loadAssetCounts() {
  try {
    const [w, c, s, p] = await Promise.all([
      api("/api/worldbooks"),
      api("/api/characters"),
      api("/api/scripts"),
      api("/api/presets"),
    ]);
    $("cntWb").textContent = w.length;
    $("cntChar").textContent = c.length;
    $("cntScript").textContent = s.length;
    $("cntPreset").textContent = p.length;
  } catch {}
}

async function openWorkbench(target) {
  setStatus("ssoStatus", `正在签发一次性票据...`);
  try {
    const t = await api("/api/sso/tickets", { method: "POST", body: JSON.stringify({ target }) });
    setStatus("ssoStatus", `✅ 已打开 ${target === "novel" ? "小说工坊" : "私密酒馆"}`, true);
    window.open(t.callback_url || t.callback_path, "_blank");
  } catch (e) {
    setStatus("ssoStatus", "SSO 失败：" + e.message, false);
  }
}

document.addEventListener("keydown", (e) => {
  if (e.key === "Enter" && !$("loginView").classList.contains("hidden")) {
    doLogin();
  }
});

initPanel();
</script>
</body>
</html>
"""
