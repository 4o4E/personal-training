# 开始使用与本地构建

## 安装应用

在 [GitHub Releases](https://github.com/4o4E/personal-training/releases) 查看是否有可用 APK；如有，下载后在 Android 设备上安装。Android 8.0 及以上。覆盖升级会保留应用资料；升级前应另行备份，不要卸载或清空应用数据。若没有可用发行版，请参考下方本地构建步骤。

首次使用可按应用教程配置后端及通知权限。后端不是离线训练的前置条件；连接后端后可同步资料、访问服务端素材及健康数据。

## 本地构建 APK

从项目根目录执行。需要 JDK 21、Android SDK 36 和 Build Tools 36.0.0，并设置 `JAVA_HOME` 与 `ANDROID_HOME`。正式签名构建还需准备仓库外的签名密钥：

```powershell
$env:ANDROID_KEYSTORE_PATH = 'D:\private\release.keystore'
$env:ANDROID_KEYSTORE_PASSWORD = '...'
$env:ANDROID_KEY_ALIAS = '...'
.\gradlew.bat :android:assembleRelease
```

APK 输出在 `android\build\outputs\apk\release\android-release.apk`。不要将密钥或密码提交到仓库。覆盖安装必须使用与已安装版本相同的签名证书。

正式版本使用 `vMAJOR.MINOR.PATCH` 标签。指定发布版本构建时，例如：

```powershell
.\gradlew.bat -PreleaseVersion=1.2.3 :android:assembleRelease
```

内部版本号为 `MAJOR × 1000000 + MINOR × 1000 + PATCH + 1`，次版本与修订号不超过 999。CI 签名使用 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD` 与 `ANDROID_KEY_ALIAS` 对应的 Secrets。

## 手机自动化录屏验证

连接已解锁的 Android 设备，安装 Python 3、ADB、scrcpy、FFmpeg，并将它们加入 PATH；使用 JDK 21：

```powershell
py -3 tools/record-round-flow.py --java-home 'D:\Jdk\dragonwell-21.0.4.0.4+7-GA'
```

脚本构建并安装独立的 `top.e404.training.e2e` 应用，离线完成首次配置、三分化编排、训练及计划编辑，输出 MP4 视频。视频按自动化操作记录标记点击位置，并在手机画面下方显示说明字幕，不遮挡界面。它不读取或覆盖正式 App 的数据。验证应用默认保留；再次运行时，确认可丢弃其测试数据后传入 `--reset-e2e`。如需完成后移除验证应用，传入 `--remove-after`；多设备时通过 `--serial` 指定设备。视频默认保存在 `.workspace/tmp/`，也可通过 `--output` 指定新文件路径。

## 服务器发行物

服务器端构建可跳过 Android 工程，不需要 Android SDK：

```sh
./gradlew -PserverOnly :server:distZip :collector:distZip
```

Windows 可用 `.\gradlew.bat` 替代 `./gradlew` 并运行相同任务。后端与采集器分别由 `:server:distZip` 和 `:collector:distZip` 生成；采集器发行包名为 `personal-training-collector-<version>.zip`。正式版本构建示例：

```powershell
.\gradlew.bat -PreleaseVersion=1.2.3 :server:distZip :collector:distZip :android:assembleRelease
```

详细服务器运行和持久化要求见[部署指南](deployment.md)。
