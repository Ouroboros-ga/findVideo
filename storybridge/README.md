# StoryBridge · 小说工坊 & NativeTavern

个人 AI 长篇小说创作（MuMuAINovel）与细腻互动推演（SillyTavern）的一体化本地验证、生产部署模板与双风味 Android 工程。

## 目录结构

```text
storybridge/
├── story_bridge/           # FastAPI + SQLite WAL 轻量胶水服务
│   ├── config.py           # 环境变量配置（支持本地单端口联调与生产子域名 HTTPS）
│   ├── crypto.py           # scrypt 密码哈希、Fernet 凭证加密、JWT 与 HMAC 槽位 Cookie
│   ├── db.py               # SQLite WAL + 外键约束 + 全表 account_id 强隔离
│   ├── png_chara.py        # 无损 PNG chara tEXt 读写（保留 V2 扩展字段）与原子替换落盘
│   ├── worldinfo.py        # SillyTavern World Info JSON 双向转换
│   ├── upstreams.py        # SillyTavern / 3 槽位 MuMuAINovel / new-api 轻量 HTTP 客户端
│   ├── sync.py             # 正向自动原子下发 + 反向差异扫描与勾选收录
│   ├── console_page.py     # 本地联调控制台（GET /，一键体验登录、SSO 跳转与资产概览）
│   ├── routers/            # auth/SSO、槽位与本地酒馆反代、模型偏好、四类资产、反向同步、三大联动
│   ├── cli.py              # 固定 1-3 槽位账号初始化 CLI（无公开注册，含幂等本地演示数据）
│   └── local_stubs.py      # 本地模拟上游（SillyTavern + 3 槽位 MuMu + new-api）
├── tests/                  # 接缝 1：HTTP/ASGI 边界全量集成测试
├── deploy/                 # 生产部署模板（Caddyfile + docker-compose.yml + PG 三库隔离脚本）
├── clients/                # 两个成熟开源客户端（保留各自原版 UI/UX）
│   ├── native_tavern/      # 「NativeTavern」基于 miaoxworld/NativeTavern (Flutter, GPL-3.0)
│   └── durian_writing/     # 「小说工坊」基于 0209cc/durian_writing (Kotlin/Compose, GPL-3.0)
├── android/                # 原有 Kotlin + Jetpack Compose 壳（历史归档参考）
└── start-local.ps1         # Windows 一键本地联调启动脚本
```

## 本地测试与验证

### 1. 运行后端全量集成测试（接缝 1）
```powershell
cd storybridge
uv sync
uv run pytest -v
```

### 2. 本地一键启动（含模拟上游 + 三账号种子数据）
```powershell
cd storybridge
.\start-local.ps1
```
启动后会提供：
- **本地联调控制台**：`http://127.0.0.1:8080/`（可直接登录并一键跳转小说工坊 `/novel/`、NativeTavern `/tavern/` 与查看共享资产）
- **OpenAPI / Swagger 文档**：`http://127.0.0.1:8080/docs`
- **本地模拟上游**：SillyTavern (`18001`)、MuMuAINovel 槽位 1/2/3 (`18101`-`18103`)、new-api (`18200`)
- **预置测试账号**（槽位严格隔离）：
  - `alice` / `alice123`（槽位 1，预置示范世界书、角色卡、剧本、文风预设与酒馆示例对话）
  - `bob` / `bob123`（槽位 2，空白隔离槽位）
  - `carol` / `carol123`（槽位 3，空白隔离槽位）

### 3. 双端客户端与登录地址
新客户端位于 [`clients/native_tavern`](clients/native_tavern) 与 [`clients/durian_writing`](clients/durian_writing)，**不改动上游原有 UI/UX**，仅在各自设置/我的页面增加 **StoryBridge 云同步** 入口：
- 登录后通过 `POST /api/providers/gateway-key/reveal` 自动获取当前账号稳定的 `sbk-...` 网关密钥（不轮换，双端共用）与 `/v1/models` 模型列表，一键接入后端 `/v1` OpenAI 兼容聚合网关。
- `NativeTavern`（`com.storybridge.tavern`）：在「设置」与「AI 配置」均可进入云同步，支持双向同步 PNG V2 / JSON 角色卡与世界书。
- `durian_writing`（小说工坊 / 榴莲写作，`com.storybridge.novel`）：在「我的 → 云端同步」进入，使用 Keystore AES-GCM 加密保存凭证，支持拉取云端角色/世界书/剧本/文风预设、拉取云端小说章节到书架分组、推送本地素材到云端。仓库内已排除 5 个超大运行时/字体二进制（总提交体积约 12.6 MB），CI 通过 `fetch_upstream_assets.sh` 按固定 commit SHA 自动拉取并经 `verifyRuntime` SHA-256 校验。
- **不写死任何后端域名**：两端登录页服务器地址默认预填 `https://`，首次登录后自动保存在本地；GitHub Actions [`storybridge-build-apk.yml`](../.github/workflows/storybridge-build-apk.yml) 无需配置任何 Variables 或 Secrets，推送后即可直接构建双端 APK。

### 4. 生产部署参考（2C2G 单槽位默认 + 可选多槽位扩展）
见 [`deploy/docker-compose.yml`](deploy/docker-compose.yml)、[`deploy/.env.prod.example`](deploy/.env.prod.example)、[`deploy/Caddyfile`](deploy/Caddyfile) 与 [`deploy/init-postgres.sql`](deploy/init-postgres.sql)：
- **2C2G 默认单槽位启动**（常驻约 1.0 GB，建议主机开启 2 GB Swap）：
  ```bash
  cd storybridge/deploy
  cp .env.prod.example .env   # 填入域名与强随机密钥
  docker compose up -d
  ```
- **未来升级 2C4G / 4C8G 扩展 2~3 号隔离槽位**：
  ```bash
  docker compose --profile multi-slot up -d
  ```
- 所有内部容器仅运行在 Docker 私有网络，仅 Caddy 暴露 80/443 自动 HTTPS；根路径子域名拆分：`api.<domain>`、`tavern.<domain>`、`novel.<domain>`、`llm.<domain>`。
- 启动后通过 `docker compose exec story-bridge uv run python -m story_bridge.cli provision --slot 1 ...` 预置 1 号固定槽位账号。
