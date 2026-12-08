# Kazumi Spatial

Kazumi Spatial 是面向 PICO Space Pro 和 PICO OS 6 的 Kazumi 移植版。项目以 Kazumi 2.4.7 为起点，保留上游提交历史，并通过 Flutter 桥接复用番剧目录、规则解析、分集和播放源解析等 Dart 逻辑。PICO 界面、空间播放和影院由原生 Android Host 提供。[Kazumi 上游](https://github.com/Predidit/Kazumi) · [移植基线 `66caffa2`](https://github.com/Predidit/Kazumi/tree/66caffa212ef152f6420c869bca9aaefc17c3b3c)

## PICO 版功能

- 浏览番剧目录、搜索、周播时间表和追番列表，从观看历史续播。
- 导入内置或自定义规则，自动搜索播放源，并在播放器里切换分集和来源。
- 在共享空间窗口或沉浸影院播放，影院内可调整银幕大小、距离和环境。
- 支持实时 2D 转 3D、Anime4K 画质增强、字幕和空间弹幕。开启 2D 转 3D 时，播放器会暂停 Anime4K，关闭后自动恢复。在线弹幕需要配置授权的 DanDanPlay 凭据。见 [弹幕配置](spatial_bridge/README.md#configure-dandanplay-for-an-authorized-deployment)。
- 可用 PICO 官方播放器打开本地文件和 MP4 直链。
- 支持简体中文、English、日本語或跟随系统。

## 构建与安装

完整的 PICO 版需要 Flutter 3.50.1、JDK 21、Android SDK 36 和 PICO Spatial SDK 6.3.4。从仓库根目录构建 ARM64 桥接 AAR 和调试 APK。

```sh
cd spatial_bridge
flutter pub get --enforce-lockfile
GRADLE_OPTS="${GRADLE_OPTS:+$GRADLE_OPTS }-Dorg.gradle.project.android.r8.proguardAndroidTxt.disallowed=false" \
  flutter build aar --no-debug --no-profile --target-platform android-arm64

cd ../pico
./gradlew -PkazumiSpatialBridge=true :app:assembleDebug
```

连接头显并授权 ADB 后，在 `pico/` 下覆盖安装。用 `adb devices` 查询设备序列号，无线调试时使用列表中的无线设备标识。

```sh
adb -s "设备序列号" install -r app/build/outputs/apk/debug/app-debug.apk
```

在头显的应用库打开 **Kazumi Spatial**。桥接配置、测试样片和开发验证见 [PICO 开发记录](pico/README.md) 和 [Flutter 桥接说明](spatial_bridge/README.md)。

## 仓库结构

| 路径 | 用途 |
| --- | --- |
| [`pico/`](pico/) | PICO Android Host、空间界面、播放器与影院 |
| [`spatial_bridge/`](spatial_bridge/) | Dart 服务与 Android 的 Pigeon 接口和 ARM64 AAR |
| [`lib/`](lib/) | Kazumi 上游 Flutter 客户端及复用的 Dart 逻辑 |

原版 Kazumi 的 Android、Windows、macOS、Linux 和 iOS 等平台说明、下载地址及贡献指引见 [上游 README](https://github.com/Predidit/Kazumi#readme)。

## 许可证与致谢

项目代码沿用 [GPL-3.0](LICENSE)。感谢 [Predidit 与 Kazumi 贡献者](https://github.com/Predidit/Kazumi/graphs/contributors)。随包 Anime4K 着色器保留 [MIT 许可和作者声明](assets/shaders/LICENSE)。原版插画和字体的署名及使用条款见 [上游美术资源说明](https://github.com/Predidit/Kazumi#美术资源)。
