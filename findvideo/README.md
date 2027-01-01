# 拾光 · FindVideo

FindVideo 是一个可自托管的媒体解析工具。把作品链接粘贴到 Web 工作台，就能预览媒体、选择清晰度，或将多张图片打包成 ZIP。Android 客户端还提供内置浏览器、下载队列和按平台分类的本地文件管理。

[启动 Web 工作台](#启动-web-工作台) · [使用 Android 客户端](#使用-android-客户端) · [开发与测试](#开发与测试)

## 支持的平台

| 平台 | Web 工作台 | Android 使用方式 |
| --- | --- | --- |
| X（Twitter） | 图片、视频、引用帖、外链/广告卡片视频与 HLS | 在内置浏览器中直接处理（支持卡片视频与 HLS 合并下载） |
| 哔哩哔哩 | 视频、短链接、动态和 Opus 图文 | 在内置浏览器中处理视频，也可连接后端解析链接 |
| YouTube | 视频、Shorts、音频和封面 | 连接后端 |
| 抖音 | 视频、图集和实况照片 | 连接后端 |
| 小红书 | 视频、图文笔记、实况照片的静态图和 MP4 片段 | 连接后端 |

实际可用的格式与清晰度取决于原作品和平台返回的内容。请仅保存自己拥有或已获授权的媒体，遵守来源平台的使用规则。

## 启动 Web 工作台

### 本地运行

准备 Git、uv 和 FFmpeg。后端支持 Python 3.12 和 3.13，下面与[后端 CI](../.github/workflows/findvideo-ci-backend.yml) 一样使用 3.12。

```bash
git clone https://github.com/Ouroboros-ga/palmcraft.git
cd palmcraft/findvideo
uv sync --frozen --python 3.12
```

在 `findvideo/` 目录将 [.env.example](./.env.example) 复制为 `.env`。首次配置可在 PowerShell 中运行 `Copy-Item .env.example .env`，在 macOS 或 Linux 中运行 `cp .env.example .env`。已有配置时直接编辑原文件。

**启动前先将 `APP_PASSWORD` 改为自己的访问密码。** 请勿沿用示例密码或公开 `.env` 与 `data/`。以下命令仅在本机监听。

```bash
uv run uvicorn app.main:app --host 127.0.0.1 --port 8000
```

1. 打开 [工作台](http://127.0.0.1:8000/)，输入刚设置的访问密码。
2. 粘贴有权保存的作品链接，点击「开始解析」。
3. 预览结果，选择所需格式。多张图片可勾选后点击「打包下载选中 (ZIP)」。

Windows 也可以使用 [start.ps1](./start.ps1)。脚本从 PowerShell 环境变量读取 `HOST` 和 `PORT`，默认监听所有网络接口。本机使用时先运行 `$env:HOST = "127.0.0.1"`，再运行 `.\start.ps1`。

### 使用 Docker Compose

仓库提供的 [Dockerfile](./Dockerfile) 已包含 FFmpeg。先按上面的步骤准备 `.env` 并更改密码，再从 `findvideo/` 目录启动。

```bash
docker compose up -d --build
docker compose ps
```

[Compose 配置](./docker-compose.yml) 将宿主机的 `./data` 挂载到容器的 `/app/data`，并发布 `8000:8000` 端口。若只在本机使用，请在启动前把端口映射改为 `127.0.0.1:8000:8000`。停止服务可运行 `docker compose down`。

## 使用 Android 客户端

### 获取 APK

打开 [Build Android APK](https://github.com/Ouroboros-ga/palmcraft/actions/workflows/findvideo-build-apk.yml)，选择一次成功的构建，在 **Artifacts** 中下载对应版本的 Debug 或 Release 产物。解压后安装其中的 APK。客户端最低支持 Android API 26。

> [!NOTE]
> [构建配置](./android/app/build.gradle.kts) 未配置签名时会回退临时调试签名，导致新版本覆盖安装提示签名不一致。若在 GitHub 仓库 **Settings → Secrets and variables → Actions** 配置 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`，`Debug` 与 `Release` APK 将共用同一把固定证书，支持后续直接覆盖升级（**请勿将 `.jks` 文件提交到公开仓库**）。
>
> 本地生成证书并复制 Base64（PowerShell）：
> ```powershell
> keytool -genkeypair -v -keystore findvideo-release.jks -alias findvideo -keyalg RSA -keysize 2048 -validity 9125
> [Convert]::ToBase64String([IO.File]::ReadAllBytes("findvideo-release.jks")) | Set-Clipboard
> ```

### 选择使用方式

- **只使用内置浏览器**。首次启动选择「先跳过后端，仅使用内置浏览器」，在「浏览」页打开 X 或哔哩哔哩。此模式无需运行 Python 服务。
- **连接自己的后端**。在首次启动页或「解析」页的服务器设置中，填入手机可以访问的服务地址和 `APP_PASSWORD`，点击「验证连接并进入」。之后可粘贴链接或通过系统分享打开。手机上的 `127.0.0.1` 指向手机自身。若服务运行在电脑上，请使用手机能访问的电脑地址，并确认服务正在相应的网络接口上监听。
- **会话恢复与首页快捷页**。内置浏览器在退出后会自动保存当前打开的所有标签页与所在页面，下次启动时懒加载恢复；首页支持 4 列可自定义快捷页（长按可编辑或删除，删除支持撤销），可通过标签页抽屉或首页 `+ 添加` 弹窗将常用标签钉选到首页。

### 找到下载的文件

文件按平台放在 `Download/FindVideo/<平台>/`。应用在具备目录写入权限时创建 `.nomedia`，减少媒体自动出现在系统相册中的情况。可在「已下载」中按平台筛选或搜索，打开单项菜单选择「系统分享」或「导出到系统相册」。导出会创建副本。

## 常见问题

| 现象 | 检查方法 |
| --- | --- |
| 不确定后端是否启动 | 在服务所在电脑打开 [健康检查](http://127.0.0.1:8000/api/health)，正常响应包含 `"status": "ok"` |
| 音视频无法合并 | 查看健康检查中的 `ffmpeg` 字段。若为 `false`，确认启动服务的环境能执行 `ffmpeg -version`，再重启服务 |
| 旧的下载链接失效 | 回到工作台重新解析原作品，再从新结果中选择媒体 |

## 开发与测试

[FastAPI 入口](./app/main.py) 负责请求处理，[平台解析器](./app/parsers/) 处理不同来源，[Web 界面](./app/static/) 使用静态页面和脚本。[Android 客户端](./android/) 使用 Kotlin 和 Jetpack Compose。

在 `findvideo/` 目录运行[后端测试](./tests/)。

```bash
uv run pytest -v
```

本地构建 Android 客户端需准备 JDK 17、Android SDK 35 和 Gradle 8.11.1。以下命令与 [Android 构建工作流](../.github/workflows/findvideo-build-apk.yml) 一致。

```bash
gradle -p android testDebugUnitTest --no-daemon
gradle -p android assembleDebug assembleRelease --no-daemon
```

### 反馈与贡献

在 [Issues](https://github.com/Ouroboros-ga/palmcraft/issues) 中说明平台、客户端版本、复现步骤和预期结果。请使用可公开分享的样例，移除日志和截图中的个人信息、访问密码和登录凭据。提交解析器改动时，请附上可重复运行的测试。

## 许可证

本仓库尚未指定开源许可证。
