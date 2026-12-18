# 技术分析与开源选型文档：拾光 · FindVideo

> **文档版本**：v2.0（覆盖 Python Plan A+ 后端 + Android Kotlin 混合双模 APK）  
> **编写原则**：最大化复用 GitHub / PyPI / Android Jetpack 成熟开源组件；拒绝重复造轮子，将自研代码严格收敛在「统一适配器胶水层、密码鉴权与防 SSRF 令牌代理、X WebView 轻量拦截脚本、无广告原生交互壳」上。

---

## 1. 总体技术路线：混合双模架构

结合需求对齐结果，整个系统采用 **「服务端开源库聚合（Plan A+） + 客户端 X 浏览器本地直采（Android APK）」** 的混合双模架构：

1. **服务端（Python / FastAPI）**：负责 Web 端全功能 + APK 端的 **YouTube、B站、抖音、小红书** 解析与流式转发。内部优先调用 PyPI 开源解析库，同时预留标准 HTTP 接口可随时外接官方开源 Docker 微服务容器（`XHS-Downloader`、`Douyin_TikTok_Download_API`）。
2. **Android APK（Kotlin + Jetpack Compose）**：
   - **X 浏览器模块**：完全在手机本地运行。利用 AndroidX `WebViewCompat` 在页面启动前注入轻量 JS 拦截器，直接旁路获取用户已登录 X 会话的 GraphQL 媒体元数据（多清晰度 MP4 + `:orig` 原图），再用 `OkHttp` 携带本地 Cookie 与手机系统代理直接下载到 `Download/FindVideo/X/`。**不依赖后端、不上传 X Cookie、可看关注/锁推内容。**
   - **解析台模块**：复用手机 `ClipboardManager` 与 `ACTION_SEND` 分享接收，调用 FindVideo 后端 API 解析另外 4 个平台并并发将原文件直存至对应平台目录。

```mermaid
flowchart LR
    subgraph Phone["Android 手机端（拾光 APK · 无广告 4 Tab）"]
        T1["Tab 1 浏览: X 内置 WebView<br/>addDocumentStartJavaScript 拦截 GraphQL<br/>+ 推文右下角注入下载按钮"]
        T2["Tab 2 解析: 剪贴板读取 / 系统分享<br/>调用后端 /api/parse + 大图勾选"]
        T3["Tab 3 下载中 / Tab 4 已下载<br/>OkHttp 队列 + Room 记录 + Media3 预览"]
        T1 -->|X 多清晰度 MP4 / :orig 原图| T3
        T2 -->|原图 / BGM / 视频令牌直链| T3
        T3 -->|平铺写入 + .nomedia 屏蔽相册| FS["Download/FindVideo/<平台>/<原作品名称>_01.ext"]
    end

    subgraph Server["FindVideo 后端服务（Windows 本地 / VPS · Plan A+）"]
        API["FastAPI 网关<br/>密码签发 30d Cookie / Token 防 SSRF / zipstream-ng"]
        P_YT["YouTube: yt-dlp + FFmpeg"]
        P_BL["B站: yt-dlp + bilibili-api-python / gallery-dl"]
        P_X["X (Web端用): FxTwitter API + gallery-dl"]
        P_DY["抖音: f2 / _ROUTER_DATA<br/>(图文拆原图 + BGM)"]
        P_XHS["小红书: __INITIAL_STATE__<br/>(原图 + 视频 + LivePhoto)"]
        API --> P_YT
        API --> P_BL
        API --> P_X
        API --> P_DY
        API --> P_XHS
    end

    subgraph OptionalDocker["可选开源容器热插拔"]
        D_DY["Evil0ctal/Douyin_TikTok_Download_API"]
        D_XHS["JoeanAmier/XHS-Downloader (API模式)"]
    end

    T2 -->|LAN HTTP / VPS HTTPS| API
    WebBrowser["电脑 / 手机网页浏览器"] -->|HTTPS / Localhost| API
    P_DY -.->|可选环境变量切换| D_DY
    P_XHS -.->|可选环境变量切换| D_XHS
```

---

## 2. 服务端开源项目与依赖选型（五大平台全覆盖）

### 2.1 五大平台开源组件对照表

| 平台 | 首选开源依赖 | 补充 / 容器化升级路径 | 技术要点与特殊形态处理 |
| :--- | :--- | :--- | :--- |
| **YouTube** | **`yt-dlp`** (PyPI, Unlicense) + **`FFmpeg`** | **`imputnet/cobalt`** | 解析阶段 `download=False` 秒拿封面与格式；下载阶段按需触发 `yt-dlp` + `FFmpeg` 混流 1080P/4K MP4 或提取 M4A 音频 |
| **哔哩哔哩** | **`yt-dlp`** (视频) + **`bilibili-api-python`** / **`gallery-dl`** (图文动态) | 官方 Web Dynamic API 轻量回退 | 视频走 DASH 合并；`/opus/` 与 `t.bilibili.com/` 动态抽取全部原图（去掉 `@...` 缩放参数）；下载流注入 `Referer: https://www.bilibili.com/` |
| **X (Web 端)** | **`FxTwitter API`** (`api.fxtwitter.com`) + **`gallery-dl`** | **`yt-dlp`** 视频兜底 | 免 Cookie 解公开推文多图（`name=orig`）和视频/GIF；受限内容支持通过 `X_COOKIE` 走 `gallery-dl` |
| **抖音** | **`f2`** (PyPI, Apache-2.0) + 分享页 `window._ROUTER_DATA` | **`Evil0ctal/Douyin_TikTok_Download_API`** Docker 容器 | **图文/图片形式视频拆解**：优先识别 `images[]` 数组拉取全套原图，同时提取 `music.play_url` 作为独立 BGM 音频；普通视频将 `/playwm/` 替换为 `/play/` 去水印 |
| **小红书** | 内嵌 `__INITIAL_STATE__` 轻量适配器 | **`JoeanAmier/XHS-Downloader`** Docker API 模式 (`5556` 端口) | 解析 `xsec_token` 与含 JS `undefined` 的状态 JSON；区分普通图集、视频（`originVideoKey`）与 **LivePhoto（同时输出静态原图 + 动图 `.mp4`）** |

### 2.2 公共后端基础栈
- **Web 框架**：`FastAPI` + `Uvicorn` + `pydantic-settings` + `python-dotenv`
- **异步 HTTP 与代理**：`httpx[http2]`（同时支持 HTTP 与 SOCKS5 代理透传）
- **流式打包 ZIP（Web 端批量下载用）**：**`zipstream-ng`** (PyPI) —— 支持边从上游 CDN 拉取图片字节流边向浏览器吐出 ZIP 分块，**零临时 ZIP 磁盘写入**，避免 Windows 文件占用锁并把内存维持在极低水平。
- **文件名编码兼容**：所有下载响应头严格生成 RFC 5987 格式：
  `Content-Disposition: attachment; filename="ascii_fallback.ext"; filename*=UTF-8''<percent_encoded_utf8>`，彻底避免中文标题导致 Starlette `latin-1` 编码报错。

---

## 3. Web 前端开源选型

- **基础形态**：原生 HTML5 + CSS3 + ES Modules（零构建依赖，与 FastAPI 同源静态托管）。
- **大图灯箱预览**：采用原生 **`<dialog closedby="any">`** 结合 `modern-web-guidance` 规范（含 Safari `closedby` 点击遮罩回退与 `overscroll-behavior: contain` 防背景滚动穿透），或直接引入轻量开源库 **`PhotoSwipe` (`dimsemenov/Photoswipe`)** 提供移动端捏合缩放手势。
- **密码验证表单**：遵循标准 `autocomplete="current-password"`、允许密码粘贴、含显示/隐藏密码按钮；校验后服务端签发 30 天 `HttpOnly`、`SameSite=Lax` HMAC-SHA256 会话 Cookie。

---

## 4. Android APK 技术架构与关键实现剖析

### 4.1 开源技术栈选型（Kotlin 原生轻量架构）

| 层级 | 开源组件 | 选型理由 |
| :--- | :--- | :--- |
| **语言与 UI** | **Kotlin + Jetpack Compose + Material 3** | 声明式 UI 实现参考图中的圆角 BottomSheet、多标签左侧抽屉、红点角标与 4 Tab 导航最为简洁，零广告、易维护 |
| **增强型 WebView** | **`androidx.webkit:webkit`** (`WebViewCompat`) | 提供关键的 `addDocumentStartJavaScript`，可在 X 页面 JS 执行前注入 `fetch/XHR` 钩子 |
| **网络与流下载** | **OkHttp 4 + Kotlin Coroutines** | 自动继承手机系统代理（Clash/v2rayNG），支持多任务并发下载、断点/进度回调、Cookie 同步 |
| **本地记录数据库** | **AndroidX Room (SQLite)** | 持久化「下载中 / 已下载」任务列表、文件路径、媒体类型、大小与未读红点状态 |
| **图片/视频缩略图** | **Coil (`coil-compose` + `coil-video`)** | 异步加载缩略图与本地视频首帧预览 |
| **内置视频预览** | **AndroidX Media3 (`media3-exoplayer`)** | 在「已下载」列表点击视频时直接 App 内流畅播放（图片用手势缩放预览组件） |
| **后端通信** | **OkHttp + kotlinx.serialization** | 调 FindVideo 后端 `/api/auth/login`、`/api/parse`、流式下载 `/api/download/{token}` |

---

### 4.2 核心模块 1：X 内置浏览器与媒体拦截原理

参考开源脚本 [`immerzu/xLoader`](https://github.com/immerzu/xLoader) 与社区版 Twitter Media Downloader 的验证思路，在 Android `WebView` 中按 4 步落地：

1. **WebView 环境伪装与持久化**：
   - 修改 `settings.userAgentString`，剥离 `; wv)` 标记使其接近标准手机 Chrome，避免触发部分前端降级。
   - 开启 `CookieManager.getInstance().setAcceptCookie(true)` 与 `setAcceptThirdPartyCookies(webView, true)`，用户用 **X 用户名/邮箱 + 密码** 登录一次即可在本机长期保持会话。（注：Google 明确封禁嵌入式 WebView 的 Google OAuth 弹窗，UI 上需在登录提示中注明使用 X 账密登录）。
2. **启动前被动 GraphQL 截获（零额外发包、零风控）**：
   - 通过 `WebViewCompat.addDocumentStartJavaScript(webView, setOf("https://x.com", "https://mobile.x.com"), injectJs)` 注册脚本：
   - 重写 `window.fetch` 和 `XMLHttpRequest.prototype.open/send`，拦截包含 `/i/api/graphql/` 的响应体（如 `HomeTimeline`、`TweetDetail`、`UserTweets`、`SearchTimeline`）。
   - 解析 JSON 中的 `tweet_results.result`（兼容 `TweetWithVisibilityResults` 包装层），提取并缓存 `tweetId -> TweetMediaBundle` 到内存 `Map`：
     - **推文文本**（用于生成干净可读的中文/原文文件名，剥离 `t.co` 短链）；
     - **图片列表**：提取 `media_url_https`，改写或附加 `?format=...&name=orig` 获取最高清原图；
     - **视频 / GIF**：读取 `video_info.variants` 中 `content_type == "video/mp4"` 的全部变体，按 `bitrate` 从高到低排序，从 URL 路径提取分辨率（如 `1280x720` → `720P`）并记录时长 `duration_millis`；
     - **体积预估**：在用户点击视频下载按钮弹出 BottomSheet 时，Native 端并发向选中的 2~3 个 MP4 URL 发轻量 `HEAD` 请求读取 `Content-Length`，实时在卡片上渲染出如 `720P · 4.77 MB`、`480P · 2.28 MB`、`320P · 1.21 MB`（与参考图 2 一致）。
3. **无干扰 DOM 按钮注入**：
   - 脚本内使用 `MutationObserver` 监听 `article[data-testid="tweet"]` 节点渲染。
   - 对包含媒体容器（`div[data-testid="tweetPhoto"]` 或 `div[data-testid="videoComponent"]`）的卡片，在其**右下角**注入一个独立、高对比度圆形悬浮按钮（`pointer-events: auto`，阻止事件冒泡到推文跳转），与左下角播放/时长角标及下方互动栏保持安全间距。
   - 若推文为纯图片或图+视频组合，同样统一给出该入口按钮；点击后通过 `@JavascriptInterface` 调用 `AndroidBridge.onTweetDownloadClick(jsonPayload)`。
4. **外链识别转交**：
   - 在 `WebViewClient.shouldOverrideUrlLoading` 或 `doUpdateVisitedHistory` 检测当前 URL 域名：当离开 `x.com` / `twitter.com` / `t.co` 进入外链（如 `youtube.com` / `bilibili.com`）时，底部自动浮现「发送到『解析』Tab」按钮。

---

### 4.3 核心模块 2：多标签浏览器状态管理

参考图 3 中的左侧 `标签` 抽屉实现方式：
- 在 `BrowserViewModel` 维护标签列表 `List<BrowserTab>`（`id`, `title`, `url`），并持有对应的 `Map<String, WebView>` 实例池（切换标签时不销毁已打开的页面和滚动位置）。
- 抽屉关闭当前标签时主动调用 `webView.destroy()` 释放内存；切换前后台生命周期绑定 `onResume()` / `onPause()`；系统返回键优先走当前活跃 `WebView.canGoBack()`。

---

### 4.4 核心模块 3：存储路径、平铺命名与 `.nomedia` 相册屏蔽

Android 10–15 存在分区存储（Scoped Storage）限制，**`MediaStore.Downloads` 会拦截或重命名以 `.` 开头的隐藏文件（如 `.nomedia`）**。因为本 App 是个人自用侧载 APK（不上 Google Play），工程上采取最可靠的方案：

1. **存储权限策略**：
   - 声明 `MANAGE_EXTERNAL_STORAGE`（Android 11+ 所有文件访问权限，在首次引导清晰说明用途并跳转系统授权页，一键开启）；Android 10 及以下申请 `WRITE_EXTERNAL_STORAGE`。
   - 授权后直接操作标准公共路径：`/storage/emulated/0/Download/FindVideo/<平台>/`。
   - 初始化根目录时自动写入 `/storage/emulated/0/Download/FindVideo/.nomedia`，**系统相册（Gallery / Photos）将完全忽略该目录及全部平台子目录**。
   - *兜底降级*：若用户暂未授予所有文件权限，自动回退到 `MediaStore.Downloads` 写入 `Download/FindVideo/<平台>/` 并提示部分系统可能需要授权后才能生效 `.nomedia`。
2. **文件命名与去重器 (`FilenameGenerator`)**：
   - 清洗非法字符（`/ \ : * ? " < > |` 与换行符），截取作品标题/推文正文前 30 个字符；
   - 单图/单视频：`<标题>.<ext>`；
   - 多图/混合批量：`<标题>_01.<ext>`、`<标题>_02.<ext>`……；
   - 独立 BGM：`<标题>_BGM.<ext>`；
   - 磁盘查重：若同名文件已存在，自动生成 `<标题> (2).<ext>`，确保永远不覆盖旧下载。

---

### 4.5 核心模块 4：网络兼容与局域网/公网双切换

- **系统代理复用**：Android `WebView` 与默认 `OkHttpClient` 均会自动遵守手机系统 VPN / 代理规则（如 Clash / v2rayNG 的 VPN 模式或系统 HTTP 代理），访问 X 无需在 App 内重复配置节点。
- **局域网 HTTP + 公网 HTTPS 双模连接**：
  - 在 `res/xml/network_security_config.xml` 中配置 `<base-config cleartextTrafficPermitted="false">` 并显式放行私有局域网网段与本地回环（或允许用户配置的本地内网 IP HTTP 访问），兼顾：
    - 在家连接电脑后端 `http://192.168.1.x:8000`；
    - 外出连接带 SSL 证书的公网 VPS `https://dl.example.com`。
  - 针对自建局域网服务的鉴权 Cookie，使用 OkHttp `CookieJar` + `EncryptedSharedPreferences` 安全持久化，保持 30 天免重登。

---

## 5. APK 构建与交付流水线（免本地装 Android Studio）

由于当前开发机仅有 `java/javac`，未安装完整 Android SDK，最轻量的构建交付方案如下：

1. **云端自动打包（推荐 · 零本机体积负担）**：
   - 在仓库提供标准 Gradle Wrapper 与 `.github/workflows/build-apk.yml`。
   - GitHub 官方 `ubuntu-latest` Runner 已预装完整 Android SDK 与 Build-Tools，配合 `actions/setup-java@v4`（JDK 17），代码推送到你的私人 GitHub 仓库后约 3 分钟即可在 Actions Artifacts 中直接下载可安装的 `.apk` 文件。
2. **本机打包备选**：
   - 如你后续希望纯本地编译，只需下载约 150 MB 的官方 `Android Command-Line Tools` 并设置 `ANDROID_HOME`，执行 `.\gradlew assembleRelease` 即可本地产出 APK（无需安装数 GB 的 Android Studio）。

---

## 6. 开源协议与合规说明

- **服务端开源协议**：`FastAPI` (MIT)、`httpx` (BSD)、`yt-dlp` (Unlicense)、`f2` (Apache-2.0)、`zipstream-ng` (LGPL-3.0)、`gallery-dl` (GPL-2.0)、`bilibili-api-python` (GPL-3.0)、`PhotoSwipe` (MIT)。
- **Android 端开源协议**：Jetpack Compose / AndroidX WebKit / Room / Media3 (Apache-2.0)、OkHttp (Apache-2.0)、Coil (Apache-2.0)。
- **个人使用与风控说明**：X 浏览器与后台下载均以个人正常浏览速率触发，Cookie 仅保留在个人设备与个人自建服务中；请勿将工具用于高频批量爬取或商业分发侵权内容。

---

## 7. 当前工作区现状与待办

目前工作区已完成：
- Python 项目骨架与 `uv` 3.12 虚拟环境依赖初始化（`pyproject.toml`、`.env`、`start.ps1`、`Dockerfile`、`app/config.py`、`app/auth.py`、`app/models.py`、`app/token_store.py`、`app/utils.py`）；
- 本套 v2.0 规格文档（`docs/PRD.md`、`docs/TECHNICAL_ANALYSIS.md`）。

待你审阅确认后，将按 **M2（Python Plan A+ 后端 + Web 前端 + Pytest 测试）→ M3（Android Kotlin APK 全功能工程）→ M4（GitHub Actions 打包流与验证）** 顺序推进开发。
