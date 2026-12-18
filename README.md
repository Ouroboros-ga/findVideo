# 拾光 · FindVideo

个人自用的无广告多平台媒体解析与下载系统，包含 **5 平台 Python Web 工作台** 与 **Android 混合双模 APK**。

## 支持平台与架构模式

| 平台 | Web 工作台（FastAPI + 开源库） | Android 拾光 APK |
| :--- | :--- | :--- |
| **X (Twitter)** | FxTwitter API + `yt-dlp`（原图 `:orig`、多清晰度视频、引用推文） | **内置 X 浏览器本地直采**（登录自己账号直接刷，点推文右下角即下，无需后端开机） |
| **YouTube** | `yt-dlp` + FFmpeg（1080P/4K MP4 混流、Shorts、M4A 音频、高清封面） | 对接 FindVideo 后端（剪贴板识别 / 系统分享直达） |
| **哔哩哔哩 (B站)** | `yt-dlp` DASH 合并 + 图文/Opus 动态原图 + `b23.tv` 短链 | 对接 FindVideo 后端 |
| **抖音** | 无水印视频（`/play/`）、**图文+BGM 自动拆解为多张原图 + 独立音频**、LivePhoto | 对接 FindVideo 后端，原文件直接存盘无需解压 |
| **小红书** | 无水印图集、视频原片、**实况 LivePhoto（原图 + 动图 MP4）**、`xsec_token` 保留 | 对接 FindVideo 后端 |

## 存储与隐私特性（Android APK）
- **平铺分夹**：`Download/FindVideo/{X, YouTube, Bilibili, 抖音, 小红书}/`，不创建作品子文件夹。
- **默认不进系统相册**：自动在 `Download/FindVideo/` 创建 `.nomedia`；需要分享时可在「已下载」单条点 `⋮ → 导出到系统相册`。
- **智能文件名清洗**：自动剥离 `t.co` 短链与非法字符，避免随机 hash 命名；多图自动编号 `_01`、`_02`，独立 BGM 命名 `_BGM`。
- **局域网 / 公网双模切换**：支持家里电脑 `http://192.168.x.x:8000` 与公网 VPS `https://...` 随时切换。

## 快速启动 Web 后端（Windows）
确保已安装 `uv` 与 `ffmpeg`：
```powershell
uv sync --python 3.12
.\start.ps1
```
访问 `http://127.0.0.1:8000`，默认密码 `findvideo2026`（可在 `.env` 修改 `APP_PASSWORD`）。

运行后端测试：
```powershell
uv run pytest -v
```

## Android APK 云端自动打包（GitHub Actions）
仓库内置 `.github/workflows/build-apk.yml`，无需本地安装 Android Studio：
1. 推送代码到 GitHub 仓库（或手动触发 `workflow_dispatch`）；
2. 在仓库 **Actions → Build Android APK → Artifacts** 下载 `FindVideo-debug.apk` 或 `FindVideo-release.apk` 直接侧载安装。
- 如需自定义正式签名，可在仓库 Secrets 配置 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`；未配置时自动回退调试签名，不影响侧载安装。
