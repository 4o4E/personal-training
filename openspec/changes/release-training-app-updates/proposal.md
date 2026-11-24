# Proposal

## Why

正式标签统一发布应用和后端，GHCR 镜像复用 Release 产物。应用打开时应自动发现正式更新，让用户一次点击即可进入下载、校验和 Android 安装确认流程。

## What Changes

- 用户要求 CI 同时打包安卓应用和后端，在 GitHub Release 发布，再复用 Release 产物构建 GHCR 镜像，通过 Git 标签控制正式发布。
- 沿用现有 `4o4E/personal-training` 的可匿名访问 Release 和公开 GHCR 镜像，不修改仓库可见性。
- 用户选择“沿用当前签名密钥”：正式 APK 沿用已安装应用的签名身份，关闭调试功能，后续覆盖安装保留已有资料。
- 统一标签、安卓显示版本与内部版本号、后端运行包和镜像版本；普通提交不发布正式产物。
- 打开应用时检查正式版本，有新版弹窗展示中文说明及「安装更新」「取消」入口；接受后下载并校验，交由 Android 确认安装。设置保留手动检查，更新与训练后端独立。
- 保留手动部署及 Compose `latest` 使用方式，复用 Gradle 缓存、共享模块构建结果和镜像依赖及素材分层。

## Capabilities

### New Capabilities

- `release-distribution`：标签控制的同版本 APK、后端运行包与 GHCR 镜像发布。
- `android-app-updates`：打开手机应用时自动检查，用户确认后下载并验证新版，再发起保留资料的系统更新。

### Modified Capabilities

无。主规范目录尚无已归档规范；现有安卓训练与提醒行为保持不变。

## Impact

- 现有 GitHub Actions 发布工作流与签名 Secrets。
- Gradle 版本与正式签名配置、服务端分发包、Dockerfile 和部署文档。
- 安卓入口、设置和更新下载与安装实现；保留系统安装授权与文件分享。
- 不改变单人使用、训练后端凭据、训练数据库或现有训练行为。
