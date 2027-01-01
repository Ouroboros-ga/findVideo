# 掌间 · PalmCraft

个人手机小工具集（公开仓库）。每个小应用独立存放在仓库根目录下的同名子目录中，互不干扰。

后续将陆续加入更多自用手机小工具。

## 应用列表

| 目录 | 名称 | 简介 | 文档 |
| --- | --- | --- | --- |
| [`findvideo/`](./findvideo/) | 拾光 · FindVideo | 可自托管的 5 平台媒体解析工作台（Web + Android 混合双模客户端），支持预览、清晰度选择、多图 ZIP 打包及内置浏览器下载 | [README](./findvideo/README.md) |
| [`storybridge/`](./storybridge/) | StoryBridge · 小说工坊 & 私密酒馆 | 结合 MuMuAINovel、SillyTavern 与 new-api 的跨端资产枢纽（FastAPI 胶水服务 + 双风味 Android 客户端），支持三账号隔离、无损 PNG/World Info 同步、离线阅读与三大跨端联动 | [README](./storybridge/README.md) |

## 仓库约定

- **目录结构**：每个小应用独立位于仓库根目录下的一级子目录中（如 `findvideo/`），各自维护依赖、配置、文档与测试。
- **CI / 构建**：所有 GitHub Actions 工作流统一放在 `.github/workflows/` 下，并以应用前缀命名，按对应子目录路径触发。

## 许可证

本仓库尚未指定开源许可证。
