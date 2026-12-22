# InterDesk Android — 项目交接与开发架构蓝图

> 本文档用于新对话无缝接手 **InterDesk Android** 客户端开发，包含已就绪的本机工具链、实机测试环境、全部只读参考源码路径、完整协议清单、用户偏好约束与分阶段实施计划。
> **新对话开场提示**：直接阅读本文件即可立即开始架构与编码，无需向用户重复询问背景信息。

---

## 1. 项目目标

在 `/Users/xx/InterDesk-Android` 目录从零开发原生 **InterDesk Android** 远控客户端（推荐包名：`com.interdesk.android.viewer`，`minSdk = 26`，`targetSdk = 36`，`compileSdk = 36`），采用 **Kotlin + Jetpack Compose + Coroutines + MediaCodec (SurfaceView 零拷贝硬解) + Rust Core JNI (`libinterdesk_ffi.so`)**，在传输协议、性能与功能上 **100% 对齐** 现有全平台生态：

- **Windows 端 (`InterDesk-WinUI3`)**：`v1.0.1642.1+`
- **Rust 传输核心 (`InterDesk-rust`)**：`v1.3.2`（QUIC + 交织 XOR FEC / 位图 NACK + `RustRouteCoordinator`）
- **macOS 端 (`/Users/xx/InterDesk-WinUI3/macOS`)**：含 macOS 被控端与主控端最新协议
- **iOS 端 (`/Users/xx/InterDesk-WinUI3/iOS`)**：`1.0.37` Build `37`（最贴近移动端的完整参考实现）

---

## 2. 已安装并验证就绪的本机环境（无需重装）

### 2.1 宿主机与工具链
- **宿主机**：macOS `26.7.3` (`x86_64`，**AMD Ryzen 9 8945HX**，`kern.hv_support = 0`)
- **环境变量**（已写入 `/Users/xx/.zshrc`）：
  ```bash
  export JAVA_HOME="/Users/xx/Library/Java/JavaVirtualMachines/jdk-17.0.21.1+2/Contents/Home"
  export ANDROID_HOME="$HOME/Library/Android/sdk"
  export ANDROID_SDK_ROOT="$ANDROID_HOME"
  export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.3.13750724"
  export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$HOME/.cargo/bin:$HOME/.local/bin:$PATH"
  ```
- **JDK**：Eclipse Temurin OpenJDK **17.0.21.1+2**
- **Android Studio**：`2026.2.3` (`AI-262.10968.63`)，已汉化（`localization-zh-262.jar`）
- **Android CLI**：`/Users/xx/.local/bin/android` (`1.1.17205650`)，并已安装官方 **Android CLI** Antigravity 插件（含 `android-cli`、`android-device-hub`、`compose-preview` 技能）
- **Android SDK**（`/Users/xx/Library/Android/sdk`，协议许可已全部接受）：
  - `platforms/android-35`、`platforms/android-36`
  - `build-tools/35.0.1`、`build-tools/36.0.0`
  - `platform-tools` (`37.0.3`, `adb`)、`cmdline-tools/latest` (`24.0.0`)
  - **`ndk/27.3.13750724`**（NDK r27d LTS，`clang 18.0.4`，原生支持 Android 15/16 的 16KB 页对齐）
  - `cmake/3.31.6`、`emulator` (`37.3.10`)
- **Rust 交叉编译工具链**（`/Users/xx/.cargo/bin`, `rustc 1.100.1`）：
  - 已安装 Android 目标：`aarch64-linux-android`、`armv7-linux-androideabi`、`x86_64-linux-android`

### 2.2 实机与模拟器状态
- **首选实机（已 USB 直连并完成调试授权）**：
  - **Samsung Galaxy S25 Ultra**（`samsung SM-S9380`）
  - 序列号：`R5CY305MJWK`
  - 系统：**Android 16（API 36）**
  - ABI：**`arm64-v8a`**
  - 屏幕：`1440 × 3120`（600 dpi，高刷 120Hz，实测高刷硬解与触控绝佳）
- **本地模拟器说明（重要）**：
  - 已创建 `medium_phone`（Android 16 API 36 `x86_64`）位于 `~/.android/avd/medium_phone.avd`。
  - 但由于宿主机为 **AMD CPU + macOS**，苹果 `Hypervisor.framework (HVF)` 仅支持 Intel VT-x（`kern.hv_support = 0`），模拟器无法使用 HVF 硬件加速（纯软件模式极慢，仅可通过 `ANDROID_I_WANT_MY_TCG=yes emulator -avd medium_phone -feature -HVF -accel off -gpu swiftshader_indirect` 强启）。
  - **开发与验收优先直接部署到 USB 真机 `R5CY305MJWK`**（或用户局域网 Windows 主机模拟器通过 `adb connect` 连接）。

---

## 3. 只读参考源码位置（严禁修改！）

> **红线规则**：以下目录均为只读参考，**绝对不要修改**其中任何文件！

1. **iOS v1.0.37 完整源码（本地磁盘，最直接的移动端协议与交互对照）**：
   - 协议编解码与 24 个单元测试：`/Users/xx/InterDesk-WinUI3/iOS/InterDeskProtocol/Sources/InterDeskProtocol/`
     - `BinaryCodec.swift`、`DeviceCertificate.swift`、`LanDiscoveryProtocol.swift`
     - `SecureControlProtocol.swift`、`ControlCommands.swift`、`WindowsVirtualKey.swift`、`MacKeyMapping.swift`
     - `VideoStreamProtocol.swift`、`SecureUdpProtocol.swift`、`RustQuicChannelProtocol.swift`
     - `InternetRegistryProtocol.swift`、`CloudAccountProtocol.swift`
     - `ClipboardProtocol.swift`、`FileTransferV2Protocol.swift`、`PortForwardProtocol.swift`
     - `SystemAudioProtocol.swift`、`VoiceUplinkProtocol.swift`
   - Rust FFI C 头文件与封装参考：`/Users/xx/InterDesk-WinUI3/iOS/InterDeskRustCore/`（内含 `interdesk_ffi.h` 与完整 Swift 封装 `InterDeskRustCore.swift`）
   - 移动端传输与会话核心：`/Users/xx/InterDesk-WinUI3/iOS/InterDeskApp/Sources/Transport/`
     - `RemoteSessionClient.swift`（全功能会话状态机：LAN/WAN、P2P、Rust QUIC/FEC、`IDUQ` 隧道、RouteCoordinator、Unicode 直输、语音上行、手柄、端口转发）
     - `InternetRegistryClient.swift`（外网 39720 信令、39711 中继、P2P 打洞、`QUIC_TRANSPORT_V1` / `AUDIO_TCP_RELAY` 能力上报）
     - `RustCoreEngine.swift`、`RustQuicUdpTunnelBridge.swift`、`RelayVideoHealthSwitchPolicy.swift`
     - `TlsFramedConnection.swift`、`LanDiscoveryMonitor.swift`、`RemoteFileTransferClient.swift`
     - `PortForwardClientManager.swift`、`CloudAccountClient.swift`、`IosGamepadManager.swift`
   - 移动端媒体与 UI 参考：`/Users/xx/InterDesk-WinUI3/iOS/InterDeskApp/Sources/{Media,UI}/`
2. **macOS 端参考（本地磁盘）**：`/Users/xx/InterDesk-WinUI3/macOS/`
3. **Windows 端与 Rust Core 源码（WebDAV，编译 `libinterdesk_ffi.so` 时需确保已挂载）**：
   - 之前挂载路径：`/Volumes/ff1b5d08b562076257c62dfd23feb1a583f2ea66368c210c/{InterDesk-WinUI3,InterDesk-rust}`
   - 如编译 `libinterdesk_ffi.so` 时发现 WebDAV 未挂载，请提示用户先挂载 WebDAV，然后拷贝 `InterDesk-rust` 到临时目录构建（**严禁直接修改 WebDAV 源文件**）。
   - 编译 Android `.so` 注意事项：
     - 目标：`aarch64-linux-android`（必需，对应 `jniLibs/arm64-v8a/libinterdesk_ffi.so`），可按需补 `x86_64-linux-android`。
     - 使用 NDK r27d 链接器 `$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android26-clang`。
     - 链接标志务必携带 `-C link-arg=-Wl,-z,max-page-size=16384`，确保 Android 15 / Android 16（16KB 页大小）完全兼容！
     - 通过 CMake + 轻量 JNI C 桥接库（`libinterdesk_jni.so` 链接 `libinterdesk_ffi.so`）暴露给 Kotlin，与 `InterDeskRustCore.swift` API 一一对应。

---

## 4. 必须对齐的完整协议与功能清单

### 4.1 端口与通道架构
| 端口 / 协议 | 用途 | 关键协议细节 |
| :--- | :--- | :--- |
| UDP `49999` | 局域网广播发现 | `LanDiscoveryProtocol`（接收局域网 Windows/macOS 主机广播，支持 WifiManager MulticastLock） |
| TCP `50002` (TLS 1.3) | 安全控制通道 | `ISC1` 握手、`ServerHello`（证书指纹校验）、密码/重连票据认证、`[cap:rust-quic-v1:<port>:<fp>]`、`[ctrl2cmd=0/1]`、单字节能力协商、键鼠/显示/光标/心跳/自适应控制命令 |
| UDP `50001` | 安全 UDP 视频流 | `IDU1` AES-256-GCM + 512 重放窗 + 传统 XOR FEC + **Rust 媒体引擎**（`rustMediaData=4` / `rustMediaControl=5`、心跳 `rustMediaCapabilityFlag=1`、5ms 轮询、500ms 反馈、3s 零出帧熔断热回退） |
| TCP `50001` (TLS 1.3) | TCP V1 视频回退 | `ICH1` 票据握手 + `TcpVideoV1Frame`（Annex-B H.264 / H.265 / JPEG） |
| UDP `50003` | LAN Rust QUIC 影子升级 | `RustCoreRuntime.connectQuic` + SHA-256 指纹 Pinning + `IDQ1`/`IDQK` HMAC-SHA256 认证，无感升级 `局域网·QUIC` 与中断热回退 Secure UDP |
| TCP `50003` (TLS 1.3) | 双向文件传输 V2 | `ICH1` + `FileTransferV2Protocol`（目录浏览、上传、下载、断点/进度） |
| TCP `50004` (TLS 1.3) | 剪贴板 & TCP 端口转发 | `ICH1` + 持久文本剪贴板 `ICLP`；以及子命令 `33` + `PortForwardProtocol` 多路复用 TCP 端口转发（本地 `127.0.0.1` 监听） |
| TCP `50006` (TLS 1.3) | 双向 Opus 48kHz 音频 | `ICH1` + 下行 `IAS1`（`MediaCodec` Opus 解码 + `AudioTrack` 低延迟播放）+ 上行 `IAU1`/`IAUA`（`AudioRecord` + `AcousticEchoCanceler` + Opus 编码，`VoiceUplinkTargetMode`） |
| TCP `39720` (TLS) | 外网自建信令服务 | `InternetRegistryProtocol`（设备 ECDSA P-256 签名认证、10 位设备码、在线设备列表、壁纸同步、P2P 打洞协调、声明 `AUDIO_TCP_RELAY = 1<<9` 与 `QUIC_TRANSPORT_V1 = 1<<11`） |
| TCP `39711` (TLS) | 外网中继隧道 | `IRL1` Attach（承载 Control / VideoTcp / File / Clipboard / AudioTcp） |
| UDP `39711` | 外网 P2P 打洞 + `IDUQ` QUIC | `IDP1` 双轨打洞 + Probe RTT 追踪 + `IDU1` Rust-FEC + **`RustQuicP2pTunnelBridge`（本地回环 UDP 复用 `"IDUQ"` 零额外打洞升级 `P2P·QUIC`）** + `RustRouteCoordinator` + L5 质量降级与无黑屏恢复 |
| HTTPS `39723` / HTTP `39713` | 云端账号 REST API | `/api/v1/auth/{capabilities,register,login,email/send-code,email/login,refresh,logout,reset-password}`、`/api/v1/account/{me,devices,devices/bind-challenge,devices/bind,email/bind,totp/*}`、HTTP `Date` 时钟偏差同步、纯域名/LAN端口自动补全 |

### 4.2 关键控制命令对齐（详见 iOS `ControlCommands.swift`）
- **原生 Unicode 文本直输**：服务端能力 `188` -> 客户端发送 `cmd=189`（UTF-8 <=4096B 安全分片，Enter/Tab 保持硬件 VK 键；旧版主机自动回退剪贴板粘贴）
- **0ms 单指针光标渲染**：能力 `107 / 109 / 111`，命令 `14 / 17 / 19`，解析 `110 / 112` 矢量与位图光标，避免双指针
- **隐私防窥黑屏**：能力 `199`，命令 `198`
- **多屏拓扑、分辨率、刷新率与 DPI 缩放**：`185/186/187`、`113/27/28/29/114`、`190/191/192`、`193/194/195/196`
- **鼠标扩展**：侧键 X1 (`205/206`)、X2 (`207/208`)、横向滚轮 (`209`)
- **蓝牙 / USB-C 游戏手柄透传**：`210`（Xbox 360 14B 状态）、`211`（插拔）、`212`（ViGEmBus 就绪能力）、`213`（双马达震动回传 -> Android `InputDevice.vibratorManager` / 手机震动）
- **WAN 自适应码率与高刷解锁**：`115/116/119/160/161/162/163/165/166/169/170/171/172/173/175/176`（WAN 务必保持 `VideoAdaptive=true`，>60 FPS 时发送 `cmd=176` `lockTargetFps=true, highRefresh=true` 与初测带宽探测 `170/171/172/173`）

---

## 5. 用户明确要求的产品与交互规范（务必遵守）

1. **延迟信号图标颜色判定**：`< 100ms` 绿色、`100–199ms` 橙色、`>= 200ms` 红色。
2. **文案与视觉**：
   - 界面需简洁现代美观（Material 3 暗色远控交互 + 清晰主页/连接卡片），**禁止**在 UI 中出现竞品名称或啰嗦的说明括号文字。
   - **首次连接静默信任证书**（跳过多余的信任确认弹窗，后台仍严格保存并 Pinning 校验所有子通道证书）。
3. **操控手感与键鼠**：
   - 支持**鼠标指针模式（触控板）**与**屏幕触控模式**；**两种模式下均支持显示悬浮鼠标辅助键**（左/右/中键 + 竖向滚轮滑块，长按可自由拖动定位）。
   - 画面放大/铺满后的视野拖动需带合理阻尼感，不可过于灵敏。
   - 指针大小支持滑块调节（默认偏精致，避免 Windows 指针过大），开启 0ms 单指针时绝不能出现双指针。
   - **统一三标签键盘栏**（`输入法` | `快捷键` | `电脑键盘`）：
     - `输入法`直接内联透传到被控端（不额外弹出独立输入框），支持长按退格键连续删除；
     - `电脑键盘`支持组合键模式（锁存 Ctrl / Shift / Alt / Win 后点击主键触发快捷键）。
4. **画质与帧率控制**：控制菜单内提供**画质档位**（自动 / 原画 / 4K / 2K / 1080P / 900P / 768P / XGA / 低带宽）、编码（H.264 / H.265 / 自动）、目标帧率（30 / 60 / 90 / 120 FPS）与通路状态详情。
5. **稳健性与后台恢复**：
   - 短暂网络波动重连时，**不要强制收起用户正在打开的操作菜单**。
   - 切到后台再返回前台时，通过前台保活（可选 Foreground Service）+ 回到前台即时探活控制与视频通道，自动无感重建连接（不能出现退桌面回来就彻底断联必须杀后台的情况）。
6. **Git 与发布规范**：
   - 未经用户明确要求，**不要**执行 `git commit` / `git push` / 发布 GitHub Release。
   - 每次重大阶段完成后，在真机 `R5CY305MJWK`（或对应构建任务）上完成编译、安装、启动与单元测试验证。

---

## 6. 建议的分阶段实施路线（可按阶段推进或全量执行）

- **Phase 1 — 工程骨架 + 协议层 + Rust Core JNI**
  1. 在 `/Users/xx/InterDesk-Android` 创建标准 Gradle Kotlin DSL 多模块工程（`:protocol` 纯 Kotlin JVM 模块可跑快速 JUnit 单元测试；`:rustcore` Android Library 封装 `libinterdesk_ffi.so` + JNI；`:app` Jetpack Compose 主应用）。
  2. 完整移植 `InterDeskProtocol` 二进制编解码并补齐全部 JUnit 单元测试（对标 iOS 24 个测试用例）。
  3. 交叉编译 `InterDesk-rust` -> `arm64-v8a` `libinterdesk_ffi.so`（16KB 页对齐）+ CMake JNI 桥接并验证 FFI 探活。
- **Phase 2 — 核心远控通路 + MediaCodec 高刷硬解 + 键鼠/Unicode 输入**
  1. 实现 TLS 1.3 连接器（自签证书 ECDSA P-256 + 静默 TOFU + 子通道严格 Pinning）、LAN UDP 发现、WAN 39720 信令 + 39711 中继 + P2P 打洞 + `RustQuicP2pTunnelBridge` + `RustMediaReceiver` FEC/NACK + LAN/WAN QUIC 影子升级 + `RustRouteCoordinator`。
  2. 实现 `MediaCodec` 零拷贝 `SurfaceView` H.264/H.265 硬解（120Hz 高刷低延迟 + 首帧抗死锁 IDR 调度）与 0ms 单指针光标叠加层。
  3. 实现多点触控（触控板/直触/双指滚轮与横向滚轮/三指四指手势/悬浮鼠标辅助键）、统一三标签键盘（含 `cmd=188/189` 原生 Unicode 直输与组合键模式）与底部操作抽屉。
- **Phase 3 — 全量扩展能力 + 云端账号 + 真机实测打包**
  1. 补齐：双向剪贴板（TCP 50004）、双向文件传输 V2（TCP 50003）、TCP 端口转发（TCP 50004 `cmd=33`）、双向 Opus 音频（下行播放 + 麦克风上行 `IAU1`/`IAUA`）、隐私黑屏（`198/199`）、刷新率与 DPI 缩放（`190–196`）、鼠标侧键（`205–208`）、蓝牙/USB 手柄透传与震动回传（`210–213`）。
  2. 实现云端账号系统（邮箱验证码登录/绑定/找回密码、TOTP、设备绑定与备注、HTTP `Date` 时钟补偿）与外网设置页。
  3. 跑通全部 `:protocol` 单元测试、编译 Release `arm64-v8a` APK，并在已连接的 **Galaxy S25 Ultra (`R5CY305MJWK`)** 上安装实机验证与调优。
