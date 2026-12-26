# ArcDeck Android

ArcDeck 原生高性能 Android 远程桌面客户端，基于 Kotlin、Jetpack Compose（Material 3）、MediaCodec 硬件解码与 Rust 传输内核构建，面向低延迟、高刷新率与跨平台一致交互体验。

> 对外品牌名为 **ArcDeck**；为保障旧版覆盖升级、本地信任存储与跨端协议兼容，内部包名（`com.interdesk.android.viewer`）及模块命名暂保持不变。

## 核心特性

- **统一连接入口**：自动识别 10 位外网设备码与局域网 IPv4 / IPv6 / 域名（支持可选 `:端口`，默认 `50002`），外网默认优先 IPv6 并自动回退 IPv4。
- **高刷硬件渲染**：基于 `MediaCodec` + `SurfaceView` 的 H.264 / H.265 硬解管线，支持 Android 11+ `120Hz` 刷新率协商、后台恢复瞬时关键帧重放与实时画质/码率切换。
- **精细触控与虚拟键鼠**：支持屏幕触控与鼠标指针双模式、S 曲线加速度与边缘阻力惯性平移、双指锚点缩放（`1.0x–4.5x`）、悬浮左/右/中键与滚轮条、零遮挡系统输入法直传、快捷键组合栏与两页式 PC 虚拟键盘。
- **安全与媒体加速**：TLS 1.3 加密通道、TOFU 主机指纹校验与变更提醒、局域网 UDP/TCP 实时切换、Rust FEC/NACK 媒体传输引擎与前台保活服务。
- **设备与远端管理**：支持云账号设备列表同步、设备硬件配置展示、远端应用快捷启动、双向剪贴板同步、远端音频/麦克风语音通话、隐私黑屏、屏幕方向切换与电源/系统操作。
- **现代化视觉**：支持跟随系统 / 浅色 / 深色主题，并在高版本 Android 上采用 AGSL 液态玻璃交互组件。

## 模块结构

- `:app` — Jetpack Compose UI、远控会话与手势引擎、`MediaCodec` / 音频管线、本地存储与前台服务。
- `:protocol` — ArcDeck 跨端二进制帧编解码、TLS 握手、剪贴板/输入/设备配置/远端应用/AV1 协议模型与单元测试。
- `:rustcore` — Rust 核心网络与媒体加速库（JNI / NDK 集成）。

## 构建说明

- **环境要求**：Android SDK（`compileSdk = 36`，`minSdk = 26`，`targetSdk = 36`）、NDK `27.3.13750724`、Android Studio 内置 JetBrains Runtime（JDK 25 用于 Gradle 9.6 Daemon，编译目标 JVM 17）。
- **运行协议测试**：
  ```bash
  ./gradlew :protocol:test
  ```
- **打包 Debug / Release APK**：
  ```bash
  ./gradlew :app:assembleDebug
  ./gradlew :app:assembleRelease
  ```
- **Release 签名配置**：在本地 `local.properties`（已忽略，不入库）或环境变量中提供以下参数即可自动启用正式签名：
  - `interdesk.release.storeFile` / `INTERDESK_RELEASE_STORE_FILE`
  - `interdesk.release.storePassword` / `INTERDESK_RELEASE_STORE_PASSWORD`
  - `interdesk.release.keyAlias` / `INTERDESK_RELEASE_KEY_ALIAS`
  - `interdesk.release.keyPassword` / `INTERDESK_RELEASE_KEY_PASSWORD`
