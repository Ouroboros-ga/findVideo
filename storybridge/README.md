# StoryBridge · 小说工坊 & 私密酒馆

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
├── android/                # 单工程双风味 Kotlin + Jetpack Compose + Room 客户端
│   ├── novel 风味          # 「小说工坊」独立包名 com.storybridge.app.novel
│   └── tavern 风味         # 「私密酒馆」独立包名 com.storybridge.app.tavern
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
- **本地联调控制台**：`http://127.0.0.1:8080/`（可直接登录并一键跳转小说工坊 `/novel/`、私密酒馆 `/tavern/` 与查看共享资产）
- **OpenAPI / Swagger 文档**：`http://127.0.0.1:8080/docs`
- **本地模拟上游**：SillyTavern (`18001`)、MuMuAINovel 槽位 1/2/3 (`18101`-`18103`)、new-api (`18200`)
- **预置测试账号**（槽位严格隔离）：
  - `alice` / `alice123`（槽位 1，预置示范世界书、角色卡、剧本、文风预设与酒馆示例对话）
  - `bob` / `bob123`（槽位 2，空白隔离槽位）
  - `carol` / `carol123`（槽位 3，空白隔离槽位）

### 3. Android 双风味构建与接缝 2 测试
在安装 Android SDK（或 GitHub Actions `storybridge-build-apk.yml`）环境中执行：
```bash
gradle -p storybridge/android testNovelDebugUnitTest testTavernDebugUnitTest --no-daemon
gradle -p storybridge/android assembleNovelDebug assembleTavernDebug --no-daemon
```
在 Android 模拟器中连接本机 `start-local.ps1` 时，API 地址默认已配置为 `http://10.0.2.2:8080`。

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
