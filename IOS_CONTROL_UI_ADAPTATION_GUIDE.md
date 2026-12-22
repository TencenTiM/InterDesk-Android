# InterDesk Android 端控制界面 1:1 适配指南（严格对齐 iOS v1.0.46 + 历史避坑红线）

> **目标读者**：Android 端开发者 / 后续接手开发会话的 AI 代理  
> **基准源码（权威参照）**：
> - `/Users/xx/InterDesk-WinUI3/iOS/InterDeskApp/Sources/UI/RemoteDesktopView.swift`
> - `/Users/xx/InterDesk-WinUI3/iOS/InterDeskApp/Sources/UI/PCVirtualKeyboardView.swift`
> - `/Users/xx/InterDesk-WinUI3/iOS/InterDeskApp/Sources/UI/KeyCaptureField.swift`
> - `/Users/xx/InterDesk-WinUI3/iOS/InterDeskApp/Sources/Media/VideoToolboxDisplayView.swift`
> - `/Users/xx/InterDesk-WinUI3/iOS/InterDeskApp/Sources/Transport/RemoteSessionClient.swift`
> - `/Users/xx/InterDesk-WinUI3/iOS/InterDeskApp/Sources/Transport/AppPreferences.swift`
> - `/Users/xx/InterDesk-WinUI3/macOS/docs/ios-single-cursor-adaptation.md`
>
> **Android 待改造文件范围**：
> - `app/src/main/kotlin/com/interdesk/android/viewer/ui/remote/RemoteDesktopScreen.kt`
> - `app/src/main/kotlin/com/interdesk/android/viewer/ui/remote/RemoteCursorAndMouseOverlay.kt`
> - `app/src/main/kotlin/com/interdesk/android/viewer/ui/remote/RemoteKeyboardBar.kt`
> - `app/src/main/kotlin/com/interdesk/android/viewer/ui/remote/RemoteToolSheets.kt`
> - `app/src/main/kotlin/com/interdesk/android/viewer/transport/RemoteSessionClient.kt`
> - `app/src/main/kotlin/com/interdesk/android/viewer/transport/PreferencesStore.kt`
> - `app/src/main/kotlin/com/interdesk/android/viewer/MainActivity.kt`

---

## 1. 现状差距总览（Android 现状 vs iOS v1.0.46 目标）

通过逐行比对 Android 现有 `ui/remote/*.kt` 与 iOS 生产版本源码，当前 Android 控制界面存在 **12 类核心缺陷/体验断层**，必须全部按本指南重写或补齐：

| # | 模块 | Android 现有代码问题（定位到具体文件） | iOS v1.0.46 真实实现（目标标准） | 优先级 |
| :-: | :--- | :--- | :--- | :-: |
| 1 | **输入法直输（IME）** | `RemoteKeyboardBar.kt:171-258` 仍在底部渲染独立的 `OutlinedTextField` +「发送」按钮，需打完点发送才能上屏，遮挡画面且不支持原生键盘长按退格连删 | **零独立输入框**：用隐形透明桥接输入域直接承接系统输入法，**增量 LCP 差分直发**（`cmd=189` Unicode 直输）+ **8 个 `U+200B` 零宽哨兵**实现长按退格连续删字，不吞字、不挡画面 | **P0** |
| 2 | **电脑键盘 & 组合键模式** | `RemoteKeyboardBar.kt:334-489` 把 7 排硬挤在一屏、顶部 2 排需横滑；修饰键只是单次粘滞、无真正的按住锁定；`RemoteSessionClient.kt:1689` 把 `keyDown+keyUp` 0ms 打包发导致快捷键失效 | **双页左右滑动大键布局**（Page 0 字母数字 / Page 1 功能·11标点·导航·方向）+ 顶部 `[☐ 组合键模式 \| Ctrl \| Shift \| Alt \| ⊞]` 真正下发 `keyDown` 锁定按住 + **严格串行化时序队列（28ms/30ms/22ms）** + 退格/Del/方向键长按连发 + 透明模式切换 | **P0** |
| 3 | **触控手感与视野阻尼** | `RemoteDesktopScreen.kt:284-457` 缩放无双指锚点会跳屏；拖动阻尼 `0.88f` 太滑无阻力感；触控板无 S 型速度曲线与各向同性映射；缺长按拖拽、单指瞄准+副指点按、三指/四指手势、拖拽边缘自动滚屏、键盘遮挡自动抬升视野 | 完整多点触控状态机：S 型速度加速（`0.62x→1.38x→2.55x`）、加重拖动阻尼（`0.68x` + `36dp` 边缘渐进阻力 + 摩擦惯性）、双指锚点缩放（`1.0–4.5x` 防 120Hz 锁死）、三/四指手势、边缘自动跟屏、**打开键盘不锁上方画布并自动抬升光标至键盘上方** | **P0** |
| 4 | **鼠标指针过大 & 防双指针** | `RemoteCursorAndMouseOverlay.kt:78,101` 写死 `24dp / 22dp * scale` 没乘视频显示缩放比，手机上指针巨大；缺点击波纹/拖拽脉冲环/工字光晕；`RemoteSessionClient.kt:996` 缺首帧后 `cmd=14(true)` 二次确认、缺 `isViewOnly` 实时切换 `cmd=14` | 按 `effectiveLogicalDim * videoDisplayScale`（矢量再乘 `0.58`）精准缩放至手机 `6.2–16.5dp`；支持 macOS Retina `logicalSize`、Premultiplied Alpha、点击波纹、拖拽脉冲环；首帧+400ms+回前台均重申 `cmd=14(true)` 彻底消灭双指针 | **P0** |
| 5 | **悬浮鼠标四键误触 Bug** | `RemoteCursorAndMouseOverlay.kt:355-388,535-589` 把 `detectTapGestures` 与 `detectDragGesturesAfterLongPress` 拆成**两个独立 `pointerInput`**，导致长按拖按钮调位置时会立刻误发远端左键按下/右键点击！ | **单一统一手势状态机**：按下先进入 pending，静止满 `400ms`（滚轮 `420ms`）震动后进入拖动定位；未超时移动/抬起才发点击或滚轮；**触控板与屏幕触控双模式均显示** | **P0** |
| 6 | **菜单收起防误触 & 不丢抬起事件** | `RemoteDesktopScreen.kt:664-675` 点击遮罩收起抽屉后无防误触锁定窗，抬指容易误点远端；打开抽屉瞬间没强制放开远端左键/键盘按键 | 收起抽屉触发 **`320ms` 触控防误触护栏**；画布锁定期间**绝不拦截 `onLeftUp` / `onRightUp` / `onKeyUp`**，避免远端卡死按住状态 | **P0** |
| 7 | **网络波动/断连保活菜单** | `RemoteDesktopScreen.kt:803` 底栏仅在 `phase is Connected` 显示，轻微波动就瞬间消失；缺少键盘打开/关闭与抽屉互斥的细腻控制 | 断连/重连时**绝不收起已打开的「操作」抽屉**，且当 `showOperationDrawer == true` 时底栏保持常驻，仅自动收起键盘防止挡住重连卡片 | **P1** |
| 8 | **顶部 HUD 与状态胶囊** | `RemoteDesktopScreen.kt:136` 默认 `showExpandedHud = true` 进画面就占一整条；缺「隐私黑屏中」「通话中/静音」「拖拽中」胶囊；缩放还原藏在展开 HUD 里 | 默认**折叠为极简信号条 + 通路缩写**；点击展开完整信息；右侧按需展示 `仅观看`、`隐私黑屏中`、`通话中/静音`、`拖拽中`、`1.5× 还原` 独立胶囊 | **P1** |
| 9 | **密码弹窗 & 信任确认体验** | `RemoteDesktopScreen.kt:893-942` 用原生 `AlertDialog` 样式粗糙，且与底层 `Connecting/Disconnected` 全屏黑遮罩叠压 | 暗石墨色（`#17181D`）现代底部 Sheet（大图标徽章 + 绿点 + 聚焦高亮密码框 + 记住开关 + 满宽蓝色主按钮）；弹窗可见时**隐藏底层连接遮罩**；**首次 TOFU 证书静默自动信任**，仅指纹变更才告警 | **P1** |
| 10 | **快捷键 Tab 与自定义管理** | `RemoteKeyboardBar.kt:262-331` 仅 `FlowRow` 堆芯片，无粘滞修饰键条、无自定义快捷键增删测试 Sheet、无长按删除 | 顶部横向粘滞修饰键+常用功能键条 + 整齐网格（竖屏 3 列 / 横屏 5 列）+ 虚线 `+ 添加自定义` 卡片 + 完整 `CustomShortcutManagerSheet`（支持测试发送、左滑/长按删除、恢复默认） | **P1** |
| 11 | **操作抽屉子页完整度** | `RemoteToolSheets.kt` 画质档位 `FlowRow` 参差不齐且缺 LAN `安全 UDP / TCP` 切换；外设子页缺「指针动态加速」开关、手柄状态卡与手势速查卡；工具子页剪贴板缺状态圆点/重连/自动同步/拉取、缺麦克风实时电平条和自定义快捷键入口；系统操作缺「任务管理器」「运行 Win+R」「调度中心」「强制退出」 | 严格对齐 iOS 主页 5 段 + 全部 6 个二级子页内容与视觉层级，文案零冗余说明 | **P1** |
| 12 | **120Hz 高刷 & 后台恢复 & 系统手势** | 缺 `Surface.setFrameRate` / 高刷保活；边缘悬浮按键未注册 `systemGestureExclusionRects` 易触发 Android 侧滑返回；`BottomBar` 放在外层 `Column` 导致视频与底栏/键盘遮挡关系和 iOS 不一致 | 全屏 `Box` 叠层架构 + `bottomChromeInset` / `keyboardOcclusionHeight` 精确驱动视口布局 + `120Hz` 渲染帧率提示 + 边缘手势排斥区 + 前后台完整恢复链路 | **P1** |

---

## 2. 整体视觉体系与 Z-Index 叠层架构

### 2.1 禁止外层 `Column` 挤压画布：必须采用全屏 `Box`（ZStack）叠层

> **为什么不能用 Android 现有的 `Column { VideoBox(weight(1f)); BottomBar }`？**
> 1. iOS 视频画布始终铺满整个物理屏幕（`fillMaxSize()` + 忽略安全区），通过显式传入 **`bottomChromeInset`**（底栏高度：竖屏 `60dp` / 横屏 `32dp`，键盘打开或断连为 `0`）和 **`keyboardOcclusionHeight`**（键盘顶部到屏幕底部的实时遮挡高度）计算 `normalViewportRect` 与 `visibleViewportRect`。
> 2. 这样打开键盘时，**画布本身保持原始高清尺寸不缩成一条缝**，只自动把视频向上平滑平移使光标/输入框居中落在键盘上方可见区；同时手指在键盘上方可以继续 100% 自由移动鼠标、点击、缩放、拖视野，无需关闭键盘！

### 2.2 严格 Z-Index 叠层顺序（从底到顶）

```text
Layer 0: 纯黑背景 (#000000, fillMaxSize, 穿透状态栏/导航栏/挖孔区)
Layer 1: 硬件零拷贝视频画布 (SurfaceView / TextureView) + 统一多点触控手势层
         └─ 子层: 0ms 单指针覆盖层 (RemoteCursorOverlay，含点击波纹与拖拽脉冲环)
Layer 2: 悬浮可拖动鼠标四键层 (FloatingMouseAssistOverlay)
         └─ 显示条件: !isViewOnly && connected && showVirtualMouseControls
                      && keyboardMode == NONE && !isCanvasInteractionLocked
         └─ 注意：触控板模式 和 屏幕触控模式 都必须显示！
Layer 3: 顶部状态浮标与 Toast 层 (Alignment.TopStart + Alignment.TopCenter)
         ├─ 左上角信号 HUD 胶囊 + 相邻状态胶囊 (仅观看 / 隐私黑屏中 / 通话中 / 拖拽中 / 缩放还原)
         └─ 顶部居中悬浮胶囊 Toast (session.toastMessage)
Layer 4: 主底部 Chrome 叠层 (Column, Alignment.BottomCenter)
         ├─ [仅 showOperationDrawer == true 时] 上方全屏拦截遮罩 Color.Black.copy(alpha = 0.28f)
         │   └─ 点击调用 dismissMenusWithGuard()（收起抽屉 + 激活 320ms 防误触锁）
         ├─ [当 keyboardMode != NONE 时] 上方绝不放拦截遮罩！（保持画布 100% 可交互）
         ├─ [showOperationDrawer == true] 内联上滑「操作」抽屉（紧贴 4 键底栏正上方）
         ├─ [keyboardMode != NONE] 统一三标签键盘容器（带 imePadding，并上报自身顶部 Y 给 keyboardOcclusionHeight）
         └─ [keyboardMode == NONE && (connected || showOperationDrawer)] 底部常驻 4 键深色操作栏
Layer 5: 连接中 / 已断开状态覆层 (Connecting / Disconnected Overlay)
         └─ 关键：当 pendingPasswordPrompt != null 或 pendingTrustPrompt != null 时必须隐藏！
Layer 6: 模态弹窗 / Sheet 层
         ├─ 暗色现代密码输入 BottomSheet (RemotePasswordPromptSheet)
         ├─ 证书指纹变更安全警告 Sheet (仅指纹变更触发，首次自动信任)
         ├─ 远端文件传输 Sheet / TCP 端口转发 Sheet / 自定义快捷键管理 Sheet
         └─ 关机/重启二次确认弹窗、退出远控确认弹窗
```

### 2.3 iOS 统一暗色色板（Hex 精确值）

| 元素 | iOS SwiftUI 色值 | Android Hex | 说明 |
| :--- | :--- | :--- | :--- |
| 画布底色 | `Color.black` | `#FF000000` | 全屏纯黑 |
| 底部 4 键栏背景 | `rgb(0.04, 0.04, 0.05)` | `#FF0A0A0D` | 顶部 `0.6dp` 白色 `8%` 分割线 |
| 操作抽屉主背景 | `rgb(0.16, 0.17, 0.19) @ 96%` | `#F5292B30` | 顶部圆角 `18dp` |
| 操作抽屉卡片/行容器 | `rgb(0.24, 0.25, 0.28) @ 92%` | `#EB3D4047` | 圆角 `12dp` |
| 快捷磁贴未激活 | `rgb(0.32, 0.32, 0.32) @ 95%` | `#F2525252` | 圆角 `12dp`，尺寸 `78×74dp` |
| 主强调蓝（选中/激活） | `rgb(0.20, 0.50, 1.00)` | `#FF3380FF` | 模式切换/磁贴激活/按钮主色 |
| 键盘标题栏背景 | `rgb(0.11, 0.12, 0.15) @ 92%/48%` | `#EB1C1F26` | 半透明模式切换为 `48%` |
| PC 虚拟键盘面板背景 | `rgb(0.06, 0.08, 0.12) @ 80%/48%` | `#CC0F141F` | 顶部 `0.8dp` 白色 `14%` 细线 |
| 快捷键面板背景 | `rgb(0.10, 0.11, 0.14) @ 82%/48%` | `#D11A1C24` | 同上支持半透明护眼切换 |
| 悬浮鼠标圆形底色 | `rgb(0.15, 0.15, 0.165) @ 92%` | `#EB26262A` | 按下 `#F047474D`，拖动 `#F0424247` |
| 悬浮滚轮槽底色 | `rgb(0.12, 0.12, 0.14) @ 92%` | `#EB1F1F24` | 滑块 `#FFC8C8CE`，三角/圆点 `#FF3380FA` |
| 密码 Sheet 背景 | `rgb(0.09, 0.095, 0.115)` | `#FF17181D` | 卡片内槽 `#FF202229`，聚焦描边 `#FF388AFF` |
| 信号优/中/差 | 绿 / 橙 / 红 | `#FF34C759` / `#FFFF9500` / `#FFFF3B30` | **严格按 RTT 判定** |

---

## 3. 顶部状态浮标与悬浮 Toast

### 3.1 左上角信号 HUD 胶囊（`signalStatusTrigger`）

1. **默认状态**：**折叠态（`showExpandedHud = false`）**，仅占左上角极小面积，不遮挡 Windows/macOS 菜单栏。
2. **三格信号条颜色与格数判定（红线规则！）**：
   - **必须严格只看真实网络 RTT（`latencyMs`）**，**严禁把桌面实时帧率 FPS 纳入信号判定**！（原因：Windows WGC / macOS SCK 均为变化驱动采集，静态桌面帧率会自然降到 `0–3 FPS`，把 FPS 算进信号会导致局域网误报红灯！）
   - 阈值：
     - `latencyMs == null`（等待首个 Pong）→ **3 格绿色**
     - `latencyMs < 100` → **3 格绿色** (`#34C759`)
     - `100 <= latencyMs < 200` → **2 格橙色** (`#FF9500`)
     - `latencyMs >= 200` → **1 格红色** (`#FF3B30`)
   - 图标尺寸：3 根圆角竖条，宽 `3dp`，高分别为 `5dp / 8dp / 11dp`，间距 `2dp`，底对齐，未点亮格为 `Color.White.copy(alpha = 0.25f)`。
3. **通路徽章颜色规则（与 iOS 对齐）**：
   - `LAN_QUIC` / `LAN_UDP` / `WAN_P2P_QUIC` / `WAN_P2P` → 绿色 `#34C759`
   - `LAN_TCP` → 青色 `#38BDF8`
   - `WAN_P2P_PROBING` → 黄色 `#FACC15`
   - `WAN_RELAY` → 橙色 `#FF9500`
4. **折叠态 vs 展开态内容（点击胶囊切换）**：
   - **折叠态**：`[3格信号条] [紧凑通路短标: LAN / P2P / 中继 / QUIC]`
   - **展开态**：`[3格信号条] [设备名] [通路标签胶囊] [RTT ms] · [编解码器 FPSfps MbpsM] [· 缩放倍]`
5. **右侧独立状态胶囊（即使 HUD 折叠也必须可见！）**：
   - **仅观看**（蓝色 `#3380FF` 90%）：点击可快速恢复远控（或弹出提示）。
   - **隐私黑屏中**（紫色 `#8B5CF6` 88%）：点击立即关闭隐私黑屏。
   - **通话中 / 麦克风静音**（绿 `#34C759` / 橙 `#FF9500`）：点击快速切换静音/取消静音。
   - **拖拽中**（蓝色 `#3380FF` 85%）：仅在触控左键拖拽或虚拟左键锁定时显示。
   - **`1.5× 还原`**（黑底 `75%` + 细白边）：**当 `zoomScale > 1.05f` 时独立常驻在顶部，点击一键 `resetZoomAndPan()`**（不要藏在展开 HUD 里！）。

### 3.2 悬浮 Toast 胶囊
- 位置：`Alignment.TopCenter`，位于状态栏与信号栏下方（`top = 46dp`）。
- 样式：圆角胶囊 `CircleShape`，背景 `#E01F2024`（`0.12 @ 88%`），`0.6dp` 白色 `14%` 细描边，白字 `12sp` medium，淡入淡出。

---

## 4. 底部常驻 4 键栏 & 上滑「操作」抽屉

### 4.1 底部常驻 4 键深色操作栏

- **显示条件**：`keyboardMode == NONE && (phase is Connected || showOperationDrawer)`  
  > **避坑**：绝不能只在 `phase is Connected` 时显示！网络抖动短暂重连时，如果用户正开着操作抽屉，底栏必须保留以免布局剧烈跳变。
- **尺寸与布局**：
  - 竖屏高度约 `60dp`（不含系统导航条安全区）：图标 `21dp` 在上 + `10.5sp` 文字在下，间距 `4dp`。
  - 横屏紧凑高度约 `32dp`：图标 `17dp` 在左 + `11.5sp` 文字在右，水平排布。
  - 4 个等分按钮（矢量线条风格对齐 SF Symbols）：
    1. **展开所有窗口**（四宫格空心圆角方框）：Windows 发 `Win + Tab`，macOS 发 `Ctrl + Up`。
    2. **显示桌面**（带左上 3 点窗口框）：Windows 发 `Win + D` (`0x44`)，macOS 发 `F11` (`0x7A`)。
    3. **键盘**（细线圆角键盘）：点击收起操作抽屉，直接打开统一三标签键盘并默认定位到 `输入法` Tab。
    4. **操作**（双滑块方框）：点击收起键盘，切换 `showOperationDrawer` 开关，并在打开时重置 `drawerSubpage = null`；激活时图标和文字变 `#3D8FFF`。

### 4.2 上滑「操作」抽屉（主页 + 6 个内联二级子页）

- **容器规范**：
  - 紧贴底部 4 键栏正上方弹出，顶部圆角 `18dp`，最大高度：竖屏 `56%` 屏高、横屏 `68%` 屏高（实机可按内容微调至 `56%–64%`）。
  - 抽屉上方由 `Color.Black.copy(alpha = 0.28f)` 拦截遮罩覆盖，点击遮罩调用 `dismissMenusWithGuard()`。
  - **切忌写任何冗长说明段落**（如“提示：xxxx 将自动切换……”），保持界面极简利落。
- **主页 5 大区块（从上到下严格顺序）**：
  1. **顶部实时遥测区**：
     - 第 1 行：`[蓝圆上下箭头] 已消耗流量 12.4 MB`（左） + `[若屏蔽键鼠显示绿盾] 局域网直连 · UDP · 8.2 Mbps`（右）
     - 第 2 行（有值才显示）：`● 当前通路：192.168.x.x:50002`（或中继地址）
     - 第 3 行（有值才显示）：`🌐 对端地址：<peerIp>`（解析 `INTRADESK_RELAY_ENDPOINTS_V1` 公网 IP 或局域网 IP）
     - 第 4 行（开启时显示）：`⚡ Rust-FEC | QUIC 低延迟通道`
  2. **横向滚动圆角方块快捷磁贴**（每个 `78×74dp`，圆角 `12dp`，间距 `10dp`，激活 `#3380FF` / 未激活 `#525252`）：
     1. `退出远控`
     2. `旋转屏幕`（横屏时蓝色激活，一键切换竖屏/横屏）
     3. `仅观看`（切换时联动调用 `session.setViewOnlyCursorMode(next)`）
     4. `全屏窗口`（切换 `ASPECT_FIT / ASPECT_FILL`，切回完整显示时自动 `resetZoom()`）
     5. `远端声音` / `声音已开`
     6. `语音通话` / `关闭麦`（自动申请 `RECORD_AUDIO` 权限）
     7. `隐私黑屏` / `黑屏已开`（仅 `hostSupportsPrivacyScreen == true` 显示）
     8. `刷新画面`（`resetZoom()` + `requestKeyFrame()`）
     9. `文件传输`
     10. `端口转发`（隧道已连时蓝色激活）
     11. `剪贴板`（点击直接进入 `工具` 子页）
  3. **「操作」分段卡片**（标题 `操作`，卡片圆角 `12dp`）：
     - 上半部：双段切换器（高 `46dp`，内边距 `4dp`）：`屏幕触控` | `鼠标指针`；选中项蓝色高亮，文字正下方带 `14×2.5dp` 白色短指示条。
     - 下半部：同卡片内直接放 `显示鼠标按键` 开关行（控制悬浮四键在**两种模式**下的显示）。
  4. **分组二级导航卡片**（每行左图标 + 标题 + 右灰副标题 + `>` 箭头，内嵌分割线 `start = 46dp`）：
     - `画质`（副标题：`<档位短标> · <H.264/H.265/JPEG> · <fps> FPS`）
     - `屏幕`（副标题：`<W>×<H> · <Hz> · <DPI%>`）
     - `外设与触控`（副标题：`<灵敏度>x`）
     - `安全`（橙色图标与文字；副标题：`隐私黑屏 · 已屏蔽键鼠`）
     - `工具`（副标题：`剪贴板 · 语音 · 端口转发`）
  5. **底部独立卡片**：`系统快捷操作`（副标题：Windows `Ctrl+Alt+Del · 锁屏 · 电源` / macOS `锁屏 · 聚焦 · 电源`）。

### 4.3 全部 6 个二级子页内容对照（补齐 Android 缺项）

所有子页共用统一顶栏：左 `< 返回操作`（蓝色）｜ 中 `子页标题`（粗白）｜ 右 `收起`（灰白）。

1. **画质 (`QUALITY`)**：
   - **传输画质（必须是整齐 3 列等宽网格，不要参差 `FlowRow`！）**：完整 9 档（`自动 (0×0)`、`原画 (4096×4096)`、`极清 4K (3840×2160)`、`超清 2K (2560×1440)`、`高清 1080P (1920×1080)`、`流畅 900P (1600×900)`、`极速 768P (1366×768)`、`基础 XGA (1024×768)`、`低带宽 (800×600)`）。
   - **视频编码（3 等分胶囊）**：`H.264 硬解` | `H.265 硬解` | `自动 / JPEG`。
   - **目标帧率（4 等分胶囊）**：`30 FPS` | `60 FPS` | `90 FPS` | `120 FPS`（切换 90/120 时同步调用高刷帧率设置与 `lockTargetFps`）。
   - **传输通路与协议**：展示当前通路详情，若为局域网会话，提供 **`安全 UDP (超低延迟)` | `TCP 视频流 (稳健)`** 实时切换器（Android 现有缺失！）。
2. **屏幕 (`SCREEN`)**：
   - 多显示器切换 Chips（`屏1 W×H` … + 多屏时 `全部同屏 (-1)`）。
   - 远端分辨率（整齐网格：`1920×1080`、`2560×1440`、`1600×900`、`1280×720`、`恢复原始`）。
   - **物理刷新率只读展示行**（若被控端上报 `remoteRefreshRateHz`，Android 现有缺失！）。
   - 远端 DPI 缩放网格（显示推荐百分比 + `supportedPercents`）。
   - 旋转方向（`跟随系统 / 横屏 / 竖屏`）与画面适配（`完整显示 / 铺满全屏`）。
3. **外设与触控 (`PERIPHERALS`)**：
   - 滑块 `指针灵敏度`：`0.5x – 2.5x`（默认 `1.25x`，步进 `0.05`）。
   - 滑块 `鼠标指针大小`：`50% – 160%`（`0.5 – 1.6`，默认 `1.0`）。
   - 滑块 `滚轮速度`：`50% – 200%`（默认 `100%`）。
   - 开关 **`指针动态加速`**（默认开，控制 S 型速度曲线，Android 现有缺失！）。
   - 开关 `自然滚动方向`（默认开）。
   - 开关 `显示本地零延迟光标`（默认关；当 `isSingleCursorModeActive == true` 时在旁标注小字“已自动启用 0ms 单指针”，避免用户误解）。
   - 按钮 `重置鼠标按键与滑块位置`。
   - 鼠标扩展侧键：`后退 (X1)` | `前进 (X2)`。
   - **游戏手柄透传卡片**（蓝牙手柄透传开关 + 远端 ViGEmBus 状态 + 已连接手柄数量/名称，Android 现有仅有开关无状态卡！）。
   - **当前模式手势速查卡**（根据 `触控板 / 屏幕触控` 动态列出简明手势表，Android 现有缺失！）。
4. **安全 (`SECURITY`)**：
   - `隐私防窥黑屏` 开关（仅支持时显示）。
   - `屏蔽被控端实体键鼠` 开关。
   - `立即锁定远端 Windows / Mac` 橙色按钮（Windows 发 `lockRemoteComputer()`，macOS 发 `Ctrl + Cmd(LEFT_WIN) + Q (0x51)`）。
5. **工具 (`TOOLS`)**：
   - 双向文件传输入口、TCP 端口转发入口（显示隧道状态）。
   - 麦克风语音上行：输出路由选择器 + **实时麦克风电平进度条（`voiceInputLevel`）** + `开启/停止语音` + `临时静音`。
   - **文本剪贴板同步（补齐 Android 缺失项！）**：
     - 连接状态指示点（绿“已连接”/橙“未连接”）+ **`重连` 按钮**；
     - `自动同步剪贴板` 开关；
     - 双按钮并排：**`发送本机剪贴板`** + **`从远端拉取`**（Android 现有只有发送！）。
   - **`管理自定义快捷键`** 入口按钮（打开 `CustomShortcutManagerSheet`）+ `展开左上角帧率与码率信息` 开关。
6. **系统快捷操作 (`SYSTEM_ACTIONS`)**（**2 列整齐网格，补齐缺项！**）：
   - **Windows 被控端（6 项）**：`Ctrl+Alt+Del`、`任务管理器 (Ctrl+Shift+Esc)`、`锁定电脑`、`运行 (Win+R)`、`重启`、`关机`。
   - **macOS 被控端（6 项）**：`锁定屏幕 ⌃⌘Q`、`聚焦搜索 ⌘Space`、`调度中心 ⌃↑`、`强制退出 ⌥⌘Esc`、`重启`、`关机`。
   - 点击 `重启 / 关机` 必须弹出二次确认弹窗。

---

## 5. 悬浮可拖动鼠标四键（左 / 右 / 中键 + 竖向滚轮滑块）

### 5.1 核心规则（已踩坑确认）
1. **双模式均显示**：只要 `showVirtualMouseControls && !isViewOnly && connected && keyboardMode == NONE && !isCanvasInteractionLocked`，无论在**鼠标指针（触控板）模式**还是**屏幕触控模式**都必须显示！
2. **默认归一化坐标（与 iOS `VirtualMouseButtonLayout.defaultLayout` 一致）**：
   - 左键：`(0.38, 0.88)`，直径 竖屏 `54dp` / 横屏 `48dp`
   - 右键：`(0.60, 0.88)`，直径 竖屏 `54dp` / 横屏 `48dp`
   - 中键：`(0.80, 0.72)`，直径 竖屏 `48dp` / 横屏 `44dp`
   - 滚轮滑块：`(0.92, 0.72)`，槽宽 `34dp × 高 114dp`，内滑块 `24dp × 34dp`
3. **矢量鼠标图标画法**：保持现有 `MouseButtonVectorGlyph`（灰白鼠标轮廓 + 蓝色高亮左/右/滚轮区域），尺寸 `19×25dp`。

### 5.2 修复 Android 现有致命 Bug：用单一手势状态机替代两个 `pointerInput`

> **现有 Bug 根因**：Android `RemoteCursorAndMouseOverlay.kt` 对同一个按钮叠加了 `.pointerInput { detectTapGestures(onPress = { onPressDown() ... }) }` 和 `.pointerInput { detectDragGesturesAfterLongPress(...) }`。长按拖按钮调位置时，`onPress` 会第一时间触发 `onLeftDown()` / `onRightClick()`，在远端电脑上误点或锁住拖拽！

**正确实现（完全复刻 iOS 单一状态机）**：

1. **左 / 右 / 中键（单个 `pointerInput` + `awaitEachGesture`）**：
   - 手指按下（`awaitFirstDown`）：视觉缩放到 `0.93f`，**此时绝不发送任何鼠标点击！** 启动一个 **`400ms` 协程计时器**。
   - 在 `400ms` 内若手指移动超过 `10dp`：取消长按计时器（避免误拖动）。
   - 若静止满 `400ms`：触发中等震动（`LongPress`），进入 **`isRepositioning = true`**（放大到 `1.12f` + 青色边框），后续手指移动直接更新位置；松手时持久化归一化坐标，**全程不发任何远端鼠标事件**！
   - 若未进入拖动定位且手指抬起时总位移 `<= 14dp`：触发轻震动并立即发送单次点击（`LeftClick` / `RightClick` / `MiddleClick`）。
   - **支持左键长按拖拽的可选区分**（如仅用悬浮左键拖拽）：iOS 悬浮左键采用短按单机 + 长按 `400ms` 挪动按钮本身（拖拽靠触控板长按 `260ms` 或双击拖），彻底杜绝调位置与拖拽冲突。
   - **安全清理**：协程 cancel / `DisposableEffect.onDispose` 时重置所有按下与拖动视觉状态，防止卡死。

2. **竖向滚轮滑块（单个 `pointerInput` + `awaitEachGesture`）**：
   - 手指按下：启动 **`420ms` 静止计时器**。
   - 在 `420ms` 内一旦移动距离 **`> 6dp`**：立即取消长按计时器，进入 **`SCROLLING` 模式**：
     - 滑块位移：`thumbOffsetY = (dy * 0.48f).coerceIn(-32dp, +32dp)`（松手弹簧回弹到 `0`）。
     - 滚轮累加：`accum += deltaY * (if (naturalScroll) 1f else -1f) * scrollSensitivity * 5.2f`；每满 `18dp` 触发一档 `notches * 45` 滚轮事件并轻震动。
   - 若静止满 `420ms`（未移动 `> 6dp`）：震动进入 **`REPOSITIONING` 模式**，自由拖动整个滚轮条并持久化坐标。
3. **Android 边缘防系统返回冲突**：对靠近屏幕左右边缘（如 `x < 0.15` 或 `x > 0.85`）的悬浮按钮与滚轮滑块，使用 Compose `Modifier.systemGestureExclusion()`，防止手指在屏幕右边缘滑滚轮时触发 Android 系统侧滑返回！

---

## 6. 统一三标签键盘系统（输入法 | 快捷键 | 电脑键盘）

### 6.1 容器架构与顶部标签栏（绝不锁死上方画布！）

- **上方画布持续可交互**：键盘打开时，上方区域**严禁放拦截点击的 scrim 遮罩**，用户可以直接在键盘上方移动鼠标光标、点击切换目标输入框、双指缩放或拖动视野。
- **动态上报 `keyboardOcclusionHeight`**：用 `Modifier.onGloballyPositioned` 记录整个键盘容器顶边在屏幕根坐标系的 `topY`，算出 `keyboardOcclusionHeight = (screenHeight - topY).coerceAtLeast(0f)`，实时喂给视频画布引擎，由画布自动将光标/目标输入框抬升到键盘上方可见区正中（见第 7 节）！
- **顶部标题栏（紧凑深色 `#1C1F26`）**：
  - 左侧 3 个等宽 Tab：`输入法` | `快捷键` | `电脑键盘`（选中变 `#408FFF` + 底部 `42×2.2dp` 蓝色胶囊下划线）。
  - 右侧上下文功能胶囊（根据当前 Tab 切换）：
    - **`输入法` Tab**：
      - 若 `hostSupportsUnicodeText == true`：显示绿色小胶囊 `Unicode 直输`（不可点状态指示）；
      - 若旧主机不支持 `cmd=188/189`：显示可切换胶囊 `直输` / `同步发` +（仅 macOS）`⌘映射` 切换胶囊。
    - **`电脑键盘` Tab**：显示 `1/2` 或 `2/2` 切页小胶囊 + 护眼半透明切换按钮（眼睛图标，切换面板透明度 `0.82` ↔ `0.48`）。
    - **`快捷键` Tab**：显示护眼半透明切换按钮（`0.82` ↔ `0.48`）。
  - 最右侧：`✕` 关闭按钮（收起键盘，并调用 `releaseAllTrackedKeys(includeAutomated = false)`）。

### 6.2 Tab 0：无独立输入框的「防吞字」系统输入法直输桥接（P0 核心！）

> **用户明确要求**：「输入法优化一下 直接输入到被控端 不需要加一个专门输入的输入框」「还有输入法吞字问题」「不能长按 x 删除已输入文字」「连进 mac 不能用手机输入法打字，连 Windows 不能穿透虚拟机或者模拟器打字」

**彻底删掉 Android 现有的 `OutlinedTextField` + 发送按钮！** 改用自定义不可见 `AndroidView`（继承 `View` 并重写 `onCreateInputConnection` / 或 `EditText` 设为 `alpha = 0.02f`、`160×26dp` 嵌在键盘顶栏隐藏位）实现与 iOS `KeyCaptureField.swift` 100% 等价的防吞字引擎：

#### 必须完整实现的 6 条防吞字与连删核心算法

```kotlin
// 核心算法伪代码规范（严格对应 iOS KeyCaptureField.swift）
private const val SENTINEL: Char = '\u200B'   // 零宽空格，用户不可见、绝不发往远端
private const val SENTINEL_COUNT = 8          // 预填 8 个前导哨兵
private const val SENTINEL_LOW_WATER = 3      // 少于 3 个时在空闲/非 composing 时补满
private const val HARD_CAP = 256              // 缓冲区硬上限，防止超长段落卡顿
private const val IDLE_COMPACT_MS = 850L      // 停止输入 850ms 后才静默重置缓冲区
```

1. **为什么绝不能在 `onTextChanged` 里同步清空 `EditText`（吞字罪魁祸首）？**
   - 搜狗、百度、微信、Gboard 等拼音输入法依赖 `InputConnection` 里的上下文与 `composingSpan`。如果在收到字符回调时同步 `setText("")`，会当场强杀输入法正在进行的组词上下文，导致紧接着的字母/候选词直接被吞掉或重复上屏！
2. **只追加不清空的增量 LCP（最长公共前缀）差分法**：
   - 维护本地镜像 `syncedCommitted: String`（已经发给远端的已提交前缀，不含哨兵）。
   - 每次文本变化时，先检查当前 `Editable` 的 `BaseInputConnection.getComposingSpanStart(editable)`：
     - 取 `committedPrefix = fullText.substring(0, composingStart)`（若无 composing，则取全部文本），再剥离所有 `\u200B` 哨兵字符。
     - **正在拼音组词期间（`composingStart >= 0`）**：绝不对 `syncedCommitted` 缩短发多余的 Backspace（防止输入法内部改候选词误删远端已输入文字！）；仅当 `committedPrefix` 比 `syncedCommitted` 新增了已定稿文本（如用户连续按空格/选词确认）时，只发送新增部分。
     - **非组词期间（`composingStart < 0`）**：计算 `syncedCommitted` 与 `committedPrefix` 的最长公共前缀长度 `lcp`：
       - 需要删除字数：`delCount = syncedCommitted.length - lcp` → 连续发 `delCount` 次 `Backspace`；
       - 需要追加文本：`added = committedPrefix.substring(lcp)` → 发送 `added`；
       - 更新 `syncedCommitted = committedPrefix`。
3. **8 个 `\u200B` 零宽哨兵实现「原生键盘长按退格连续删除」**：
   - 焦点进入或缓冲区重置时，将 `EditText` 内容设为 `"\u200B".repeat(8)`，光标置于末尾 `8`。
   - 当用户按住手机输入法的 `⌫` 键时：
     - 若有未删除的已输入字符，优先通过上述 LCP 差分删字符；
     - 一旦已输入字符删完，手机输入法看到前面还有 `\u200B` 哨兵，会**持续高频触发系统原生 `deleteSurroundingText(1, 0)` / `KEYCODE_DEL` 连发**！
     - 每检测到哨兵数量减少 `k` 个，就向远端发 `k` 次 `Backspace`；当剩余哨兵 `< 3` 且当前无 composing 时，在 `post { ... }` 中无痕补回至 8 个（并把光标移到末尾），**长按退格可以无限连续删除远端成段文字，永远不会因为输入框为空而停住！**
4. **拦截中文输入法直接提交的 `\n` / `\r`**：
   - 很多第三方输入法点「换行/回车」不会走 `IME_ACTION_SEND`，而是直接往 `commitText("\n", 1)` 塞换行符。必须在差分输出时把 `\n` / `\r` 拆出并单独触发硬件 `ENTER` 键（`WindowsVirtualKey.ENTER`），确保能触发搜索、发送聊天消息、终端执行命令。
5. **延迟静默回收与收起前落盘**：
   - 每次提交非空文字后重启 `850ms` 防抖定时器；满 `850ms` 无输入且当前无 composing（或长度 `>= 256`、或按了回车、或失焦）时，才重置缓冲区为 8 个哨兵并清空 `syncedCommitted`。
   - 用户点击 `✕` 关闭键盘前，先主动 `finishComposingText()` 冲刷最后未定稿拼音，避免最后一两个字丢失！
6. **远端文本注入通道优先级（兼容 Windows + macOS + 虚拟机/模拟器！）**：
   - **第一优先（默认）**：只要被控端通告能力 `188`（`hostSupportsUnicodeText == true`，新版 Windows 和新版 macOS 均已支持），**全部文字（含中文、英文、符号、Emoji）统一走 `cmd = 189` Unicode 直输**（UTF-8 分片 `<= 512` 字符）。它绕过远程输入法状态，**完美支持 macOS 本机打字，并能穿透 Windows 里的 VMware/VirtualBox/安卓模拟器**！
   - **旧主机回退**：不支持 `188` 时，纯 ASCII 走硬件 VK 按键（严格串行队列），含非 ASCII 字符走剪贴板同步 + 粘贴（macOS 尊重 `macHostMapsControlToCommand` / 主机 `[ctrl2cmd=...]` 通告）。

### 6.3 Tab 1：快捷键（`shortcutsTabPanel`）

完全对齐 iOS `RemoteDesktopView.swift:983-1073`：
1. **顶部横向滚动粘滞条**：
   - 4 个粘滞修饰键：`Ctrl` | `Alt` | `Win` | `Shift`（选中蓝底高亮，可多选组合）
   - 竖向分隔线 `18dp`
   - 8 个常用功能键：`Esc` | `Tab` | `Del` | `Enter` | `←` | `↑` | `↓` | `→`（点击时自动带上已选粘滞修饰键，发完清空粘滞）
2. **自定义快捷键等宽网格**（`LazyVerticalGrid`，竖屏 **3 列** / 横屏 **5 列**，间距 `8dp`，限高竖屏 `176dp` / 横屏 `104dp`）：
   - 默认 8 项：`复制 (Ctrl+C)`、`粘贴 (Ctrl+V)`、`全选 (Ctrl+A)`、`撤销 (Ctrl+Z)`、`保存 (Ctrl+S)`、`Alt+Tab`、`Win+D`、`任务管理器 (Ctrl+Shift+Esc)`。
   - 每张卡片圆角 `10dp`，背景白色 `10%`，主标题 `14sp` 粗白 + 副标题等宽 `11sp` 灰白。
   - **长按弹窗菜单**：`发送 <组合>` / `管理快捷键` / `删除`。
   - 末尾固定蓝虚线边框卡片：`+ 添加自定义`（点击打开 `CustomShortcutManagerSheet`，支持选择修饰键 + 按键分组[字母/功能/F1-F12/数字] + 实时预览 + `测试发送` + `保存添加` + 列表删除 + `恢复默认`）。

### 6.4 Tab 2：双页大键电脑键盘 + 真正生效的「组合键模式」（P0 核心！）

完全对齐 iOS `PCVirtualKeyboardView.swift`：

1. **顶部专用组合键锁定栏（高 竖屏 `38dp` / 横屏 `30dp`）**：
   - 左：`[☐ 组合键模式]` 勾选按钮（开启时变蓝色实心勾选框 `☑ 组合键模式`）。
   - 右 4 个等宽按键：`Ctrl` | `Shift` | `Alt` | `⊞ (Win)`。
   - **关键行为逻辑（避坑！）**：
     - **当 `comboModeEnabled == true`（开启组合键模式）**：
       - 点击任意修饰键（`Ctrl/Shift/Alt/Win`）切换选中态：**选中立即调用 `session.sendKeyDown(vk)`** 让远端真正按住该键；再次点击取消选中时调用 `session.sendKeyUp(vk)` 放开！
       - 此时点击其他普通键（如 `Tab`、`C`、`V`、`D`、方向键），只发干净的 `sendKeyTap(vk, modifiers = emptyList())`，**绝不自动清掉修饰键**！这样 `Alt + Tab + Tab` 连续切窗口、`Ctrl + C` 接 `Ctrl + V`、`Win + Shift + S` 截图、`Shift + 方向键` 连续选字都能 100% 原生触发！
       - 当关闭 `组合键模式`、切换 Tab 或收起键盘（`onDispose`）时，统一按逆序 `sendKeyUp` 释放所有按住的修饰键（`Win -> Alt -> Shift -> Ctrl`），绝不卡键！
     - **当 `comboModeEnabled == false`（关闭组合键模式）**：
       - `Shift` 为单次粘滞（点亮后字母和符号键帽自动切为大写/上档符号如 `!@#$%`，打完一个键自动取消）；
       - `Ctrl / Alt / Win` 单击直接触发一次单键敲击（如直接点 `⊞` 弹出 Windows 开始菜单）。
2. **双页水平滑动翻页（`HorizontalPager(pageCount = 2)`）+ 底部页标胶囊（`● 字母数字` | `● 功能 · 符号 · 方向`）**：
   - 键高：竖屏 `40dp` / 横屏 `31dp`；行距：竖屏 `6dp` / 横屏 `5dp`；键距 `4.5–5dp`；圆角 `7dp`；普通键白 `13%`，功能键白 `20%`，激活态蓝底 + 青边。
   - **Page 0（字母数字，5 排等比例权重布局）**：
     - Row 1：`1 2 3 4 5 6 7 8 9 0`（Shift 时显示 `! @ # $ % ^ & * ( )`）
     - Row 2：`q w e r t y u i o p`
     - Row 3（左右内缩 `12dp` / 横屏 `18dp`）：`a s d f g h j k l`
     - Row 4：`⇧ Shift (1.55)` + `z x c v b n m (各 1.0)` + `⌫ (1.55, 支持长按连发!)`
     - Row 5：`Ctrl (1.25)` + `Alt (1.15)` + `Space (4.3)` + `Enter ↵ (1.85)` + `符号/Fn › (1.55)`
   - **Page 1（功能·符号·方向，5 排等比例权重布局）**：
     - Row 1：`Esc (1.15)` + `F1 F2 F3 F4 F5 F6`
     - Row 2：`F7 F8 F9 F10 F11 F12` + `Del (1.15, 支持长按连发!)`
     - Row 3（11 个全标点，响应 Shift）：`` ` - = [ ] \ ; ' , . / ``（上档 `~ _ + { } | : " < > ?`）
     - Row 4：`Caps (1.15, 锁定亮蓝)` + `Tab (1.1)` + `Ins` + `PrtSc (1.1, 0x2C)` + `Home` + `End` + `PgUp` + `PgDn`
     - Row 5：`‹ 字母 (1.45)` + `⇧` + `Ctrl (1.05)` + `Win (1.05)` + `Alt` + `← (1.05, 连发)` + `↑ (1.05, 连发)` + `↓ (1.05, 连发)` + `→ (1.05, 连发)`
3. **长按连发按键规范（`RepeatablePCKeyButton`）**：
   - 应用于：`⌫`、`Del`、`←`、`↑`、`↓`、`→`。
   - 按下立刻触发第 1 次 → 延迟 **`340ms`** 起步 → 每 **`65ms`** 持续连发；
   - **防卡键红线**：手指滑出按键外扩 `14dp` 范围、或手势被取消、或组件销毁时，**立即停止连发协程**！

### 6.5 修复 Android 底层按键发送时序（解决「触发不到快捷键」血泪坑！）

> **Android 现有致命 Bug（`RemoteSessionClient.kt:1689-1697`）**：
> 当前把 `keyDown(mods) + keyDown(vk) + keyUp(vk) + keyUp(mods)` 拼在同一个 `ByteArrayOutputStream` 里 0ms 瞬发！Windows 的 `SendInput` / macOS 的 `CGEvent` / 虚拟机在 0ms 内收到按下与抬起，极易把组合键漏判为无效或只识别到单键！

**必须改造为与 iOS `RemoteSessionClient.swift:1588-1681` 一致的严格串行化输入协程队列（`Channel` / `ArrayDeque`）**：
- **单键敲击**：`keyDown(vk)` → `delay(16ms)` → `keyUp(vk)` → 若队列还有待发项再 `delay(10ms)`。
- **带修饰键的组合键**：
  1. 依次 `keyDown(mod)` → **`delay(28ms)`**
  2. `keyDown(vk)` → **`delay(30ms)`**
  3. `keyUp(vk)` → **`delay(22ms)`**
  4. 逆序 `keyUp(mod)` → 若队列还有待发项再 `delay(12ms)`
- **防连删堆积**：队列中待发的连续 `Backspace / Delete` 最多积压 **6 个**，超出直接丢弃，保证手指一抬就立刻停删，不会继续狂删好几个字。
- **防误杀进行中的自动组合键**：区分 `manualPressedKeys` 与 `automatedPressedKeys`；关闭键盘时调用 `releaseAllTrackedKeys(includeAutomated = false)`，避免刚打完最后一个字点关闭就把正在进行的自动化粘贴 `Ctrl+V` 提前放开 `Ctrl` 变成输入字母 `"v"`！

---

## 7. 多点触控引擎、视野缩放阻尼、跟屏与 0ms 单指针渲染

### 7.1 完整手势交互对照表（对齐 `VideoToolboxDisplayView.swift`）

| 手势 | 鼠标指针（触控板 `TRACKPAD`）模式 | 屏幕触控（`DIRECT_TOUCH`）模式 |
| :--- | :--- | :--- |
| 单指短按 (`<420ms`, 位移 `<5.5dp`) | 在当前光标处左键点击（若左键已拖拽锁定则解除锁定） | 光标跳至落点并左键点击 |
| 单指滑动 (`>=5.5dp`) | 相对移动光标（应用 S 型速度加速 + 边缘自动跟屏） | 若画面超出可视区（放大或铺满）：**单指拖动视野（带阻尼与惯性）**；否则直接左键拖拽 |
| 单指长按 | 静止 **`260ms`** → 中震动进入**左键拖拽**（边拖边移动光标） | 静止 **`420ms`** → 中震动触发落点**右键菜单** |
| 轻点后再按住滑动（双击拖） | 距上次轻点 `<260ms` 立即滑动 → 进入**左键拖拽** | 距上次轻点 `<280ms` 立即滑动 → 进入**左键拖拽**（画面放大时也能拖窗口，触边 `46dp` 自动滚屏！） |
| 单指移动 + 副指快点 (`<240ms`) | **单指瞄准不中断 + 另一指轻点瞬间左键点击**（高阶效率手势！） | 升级为双指手势 |
| 双指轻点 (`<380ms`) | 当前光标处**右键点击** | 双指中点处**右键点击** |
| 双指捏合/张开 | 以**双指中点为锚点**平滑缩放 `1.0x – 4.5x`（伴随 `0.72x` 轻度跟手平移） | 同左 |
| 双指同向滑动 | 若画面超出可视区：**双指平移视野**；否则平滑垂直/水平滚轮（`|dx| > |dy|*1.35` 触发横向滚轮 `cmd=209`） | **平滑垂直/水平滚轮**（因为单指已负责拖视野！） |
| 三指轻点 (`<360ms`) | **中键点击** | 落点**中键点击** |
| 三指滑（位移 `>=48dp`） | 上：`Win+Tab` / `⌃↑`；下：`Win+D` / `F11`；左/右：切换窗口/桌面 | 同左 |
| 四指轻点 (`<380ms`) | 呼出/收起键盘 | 同左 |
| 四指下滑 (`dy >= 52dp`) | 一键还原缩放与视野 (`resetZoomAndPan`) | 同左 |

### 7.2 精确物理参数与公式（直接照抄，避免凭感觉调偏！）

1. **触控板 S 型动态加速曲线 + 各向同性缩放**：
   ```kotlin
   // 1) 速度平滑（单位 dp/s，dt 下限 1/240s）
   val instantSpeedDp = distDp / dtSec
   smoothedSpeed = if (smoothedSpeed == 0f) instantSpeedDp else smoothedSpeed * 0.55f + instantSpeedDp * 0.45f

   // 2) S 型加速倍率（可由「指针动态加速」开关控制）
   val accelGain = if (!trackpadAccelerationEnabled) 1.0f else when {
       smoothedSpeed <= 80f   -> 0.62f                                       // 慢速微操防抖，精准点小关闭按钮
       smoothedSpeed <= 380f  -> 0.62f + ((smoothedSpeed - 80f) / 300f) * (1.38f - 0.62f)
       smoothedSpeed <= 1150f -> 1.38f + ((smoothedSpeed - 380f) / 770f) * (2.55f - 1.38f)
       else                   -> 2.55f                                       // 快速甩动一划跨 2K/4K 屏
   }

   // 3) 各向同性 + 放大自动降速（放大后更稳）
   val baseSpan = minOf(containerW, containerH).coerceAtLeast(1f)
   val remoteMinDim = minOf(remoteW, remoteH).coerceAtLeast(1f)
   val remotePerPx = remoteMinDim / baseSpan
   val zoomDamp = if (zoomScale > 1.02f) zoomScale.pow(0.72f) else 1.0f
   val totalGain = trackpadSensitivity * accelGain / zoomDamp

   cursorX = (cursorX + (dx * totalGain * remotePerPx) / remoteW).coerceIn(0f, 1f)
   cursorY = (cursorY + (dy * totalGain * remotePerPx) / remoteH).coerceIn(0f, 1f)
   ```

2. **放大后视野拖动阻力与惯性（解决「灵敏度太高、没阻力感」！）**：
   ```kotlin
   // 加权拖动阻尼：基础 0.68x + 距边缘 36dp 内渐进阻力 0.52..1.0
   val baseGain = 0.68f
   val edgeZonePx = with(density) { 36.dp.toPx() }
   fun axisResistance(current: Float, delta: Float, minVal: Float, maxVal: Float): Float {
       if (delta == 0f) return 1f
       val distToEdge = if (delta > 0f) (maxVal - current) else (current - minVal)
       return if (distToEdge < edgeZonePx) {
           0.52f + 0.48f * (distToEdge / edgeZonePx).coerceIn(0f, 1f)
       } else 1f
   }
   // 抬手惯性：
   // - 抬手前停顿 > 65ms 或速度 <= 160 dp/s：立即稳停不滑行
   // - 否则初速乘 0.62f（上限 900 dp/s），每帧按 pow(0.0018, dt) 强阻力衰减，速度 < 28 dp/s 停止
   ```

3. **双指锚点缩放 & 120Hz 高刷防锁死公式（血泪坑！）**：
   ```kotlin
   val oldZoom = zoomScale
   val newZoom = (oldZoom * scaleDelta).coerceIn(1.0f, 4.5f)
   // 红线：仅当「正在缩小 (scaleDelta < 1f)」且 <= 1.02f 时才吸附 1.0f！
   // 120Hz 屏幕上单帧放大 scaleDelta 只有 1.004..1.015，如果无条件 <= 1.02f 吸附 1.0f，
   // 双指永远拉不开放大！
   if ((scaleDelta < 1.0f && newZoom <= 1.02f) || newZoom <= 1.0005f) {
       zoomScale = 1.0f
       if (fillMode == VideoFillMode.ASPECT_FIT && keyboardOcclusionHeight <= 1f) panOffset = Offset.Zero
   } else {
       val ratio = newZoom / oldZoom
       val offsetFromCenter = Offset(anchor.x - normalCenter.x, anchor.y - normalCenter.y)
       panOffset = Offset(
           offsetFromCenter.x - (offsetFromCenter.x - panOffset.x) * ratio,
           offsetFromCenter.y - (offsetFromCenter.y - panOffset.y) * ratio
       )
       zoomScale = newZoom
   }
   ```

4. **光标边缘跟屏 & 键盘遮挡自动抬升视野**：
   - `normalViewportRect` = 屏幕除去状态栏、挖孔区、底栏高度（`bottomChromeInset`）。
   - `visibleViewportRect` = 当 `keyboardOcclusionHeight > 1px` 时，底边再收缩至 `max(navBar + bottomChromeInset, keyboardOcclusionHeight)`，确保高度下限 `72dp`。
   - 计算 `panRange` 时，如果竖屏整个视频高度已经小于 `visibleViewportRect.height`，直接把视频垂直居中抬到键盘上方！如果视频比可见区高（横屏或已放大），则在键盘刚打开那一帧（`!wasOpen && isOpen`）调用 `autoPanViewportForCursor(centerVerticallyIfClipped = true)`，瞬间把当前光标/输入框居中抬到键盘上方可见区域！
   - 正常移动光标时，若光标距离 `visibleViewportRect` 左右 `< min(56dp, W*0.16)` 或上下 `< min(44dp, H*0.22)`，自动反向微调 `panOffset` 让视野跟着光标平滑滑动。
   - 直触模式左键拖拽到 `visibleViewportRect` 边缘 `46dp` 内时，按 `Choreographer` / `withFrameNanos` 以最高 `240 dp/s` 自动滚动视野并持续上报新光标坐标！

### 7.3 0ms 单指针尺寸缩放公式与防双指针铁律

1. **精准缩放公式（解决手机上 Windows 指针过大！）**：
   - `videoDisplayScale = scaledVideoWidthPx / remoteCanvasWidthPx`（反映桌面像素在手机屏幕上的真实缩放比例）。
   - **自定义位图指针（`cmd = 110 / 112`）**：
     - 必须在 `RemoteCursorVisual` 中增加 `logicalWidth / logicalHeight`（取自 `RemoteNativeCursorPacket.hostCursorWidth / hostCursorHeight`，为 0 则回退 `pixelWidth / pixelHeight`），兼容 macOS Retina 2x 位图！
     - `baseDesiredDp = (effectiveLogicalDim * videoDisplayScale) / density`
     - 手机端 `baseClampedDp = baseDesiredDp.coerceIn(9.5f, 16.5f)`（平板 `14f..24f`）
     - `clampedMaxDp = (baseClampedDp * userCursorScale).coerceIn(6f, if (isTablet) 38f else 26f)`
     - `renderScale = clampedMaxPx / max(pixelWidth, pixelHeight)` → `drawW = pixelWidth * renderScale`、`drawH = pixelHeight * renderScale`、热点偏移 `(-hotspotX * renderScale, -hotspotY * renderScale)`（0 像素偏移！）。
     - **Premultiplied Alpha**：macOS `cmd=112` BGRA 为预乘 Alpha，Android `Bitmap.createBitmap(..., Config.ARGB_8888)` 默认就是 Premultiplied，拷贝像素时请直接保留预乘值，不要做二次预乘，以免边缘阴影发黑。
   - **标准矢量指针**：
     - Windows 32×32 图标内可见箭头仅占约 `58%`，所以 `baseVisualHeightDp = ((max(pixelHeight, 32) * videoDisplayScale * 0.58f) / density).coerceIn(6.2f, 13.5f)`（平板 `10.5f..20f`），再乘 `userCursorScale` 限幅 `4.5..22dp`（平板 `32dp`）。
     - **`I_BEAM` 与 `CROSS` 必须加粗白色外光晕描边**，防止在深色终端/IDE 里消失。
     - **补齐点击波纹与拖拽脉冲环**：左键蓝波纹 / 右键橙波纹 / 中键紫波纹（`240ms`，半径 `3dp → 11dp` 渐隐）；拖拽中在热点外围显示 `12dp` 脉冲蓝环（`0.88 ↔ 1.24`，`550ms` 往复），箭头填充淡蓝 `#B8DEFF`。

2. **彻底消灭双指针的 4 条强制保障（对齐 `ios-single-cursor-adaptation.md` + iOS 实战补丁）**：
   - **保障 1（统一显示条件）**：
     ```kotlin
     val forceShowRemoteCursor = !isViewOnly && (
         state.isSingleCursorModeActive ||
         state.remoteCursorEmbeddedInVideo == false ||
         (!state.isMacHost && state.remoteCursorEmbeddedInVideo != true)
     )
     val showLocalCursorArrow = when (prefs.touchInteractionMode) {
         TouchInteractionMode.TRACKPAD -> prefs.showLocalTrackpadCursor || forceShowRemoteCursor
         TouchInteractionMode.DIRECT_TOUCH -> forceShowRemoteCursor && state.remoteCursorVisual.isVisible
     }
     ```
   - **保障 2（首帧后二次重申 + 400ms 延迟确认，解决 macOS 竞态双指针！）**：
     - 原因：macOS `SCStream.startCapture()` 初始化与早期 `cmd=14(true)` 存在竞态，有时首帧仍带 `showsCursor=true` 导致出现一真一假双指针！
     - 解法：收到首个视频帧时，若 `hostSupportsCursorSuppression && isSingleCursorModeActive && !isViewOnly`，**立即补发一次 `setSuppressCapturedCursor(true)`，并在 `400ms` 后再补发一次**！
   - **保障 3（切前台重申）**：App 从后台切回前台恢复会话后，若处于单指针模式，补发 `setSuppressCapturedCursor(true)`。
   - **保障 4（观看模式实时联动）**：切换「仅观看」时立即调用 `session.setViewOnlyCursorMode(enabled)`：开启观看发 `cmd=14(false)` + `remoteCursorEmbeddedInVideo = true`（让画面显示远端鼠标）；退出观看发 `cmd=14(true)` + `remoteCursorEmbeddedInVideo = false`（恢复 0ms 单指针）。
   - **mouseMove 节流尾包合并**：本地指针坐标 `0ms` 随 120Hz 触摸立即渲染；网络发包按 `12ms`（外网中继 `16ms`）合并节流，停手必发最后尾包，且每次点击/滚轮前先立即 flush `pendingMouseMove`！

---

## 8. 连接态浮层与暗色现代密码/信任弹窗

1. **避免双层遮罩叠压**：
   - 当 `state.pendingPasswordPrompt != null` 或 `state.pendingTrustPrompt != null` 时，**隐藏** `Connecting` / `Disconnected` 全屏遮罩，只显示底部弹窗。
2. **现代暗石墨色密码输入 BottomSheet（替换丑陋的 `AlertDialog`！）**：
   - 容器：圆角 `24dp` 底部 Sheet，背景 `#17181D`，顶部居中拖拽条 `36×4dp` 白 `18%`。
   - 头部居中区域：
     - `52×52dp` 圆角 `15dp` 深蓝渐变徽章（内含锁/连接图标）；
     - 标题 `输入连接密码`（`18sp` 粗白）；
     - 胶囊设备标签（绿点 + 设备名 + Endpoint，底色 `#202229`）。
   - 错误横幅（仅 `errorMessage != null` 显示）：淡红底 `#FF3B30 @ 14%` + 红描边 + 警告图标 + 精简文案。
   - 密码输入槽：高 `50dp`、圆角 `13dp`、底色 `#202229`，聚焦时 `1.2dp` 亮蓝描边 `#388AFF`（未聚焦白 `10%`），内置明文/密文切换眼睛按钮；进入自动聚焦并弹出软键盘，支持回车直接提交。
   - 记住密码行：同宽卡片行 `#202229`，圆角 `13dp`，左「记住此设备密码」+ 右开关。
   - 底部按钮：满宽主按钮 `连接`（高 `48dp`，圆角 `13dp`，`#3380FF`，密码为空置灰不可点）+ 下方次要纯文字按钮 `取消连接`。
3. **TOFU 证书信任规则（跳过冗余弹窗！）**：
   - 首次连接陌生主机收到证书指纹时：**自动静默写入本地受信任列表并继续连接，不再弹「信任确认」打断用户！**
   - 仅当**已保存过的同设备指纹突然发生不匹配**（潜在中间人攻击或重装主机）时，才弹出红色安全警告 Sheet 让用户确认。

---

## 9. iOS 历史踩坑与避坑红线汇总（14 条血泪教训）

以下每一条均来自 iOS 真机实测中用户反馈并已修复的真实事故，Android 端必须**一次性避开**：

| # | 血泪事故现象 | 根本原因 | Android 强制避坑规范 |
| :-: | :--- | :--- | :--- |
| 1 | **「没实际效果，触发不到快捷键」** | 把 `keyDown(mod)+keyDown(vk)+keyUp(vk)+keyUp(mod)` 0ms 拼在一个包里瞬发；组合键模式没真正按住 `keyDown` | 严格串行队列 + `28ms / 30ms / 22ms` 间隔；开启「组合键模式」时对修饰键发真实 `keyDown`，关模式/收键盘再 `keyUp` |
| 2 | **「输入法吞字 / 不能长按退格连续删字」** | `onValueChange` 里同步清空 `TextField` 杀掉了拼音 IME 上下文；输入框删空后系统停止连发退格 | 无独立可见输入框；增量 LCP 差分只读 `composingStart` 之前；8 个 `\u200B` 零宽哨兵（`<3` 补满）；延迟 `850ms` 才回收缓冲区 |
| 3 | **「连进 Mac 不能打字 / Windows 穿透不了虚拟机或模拟器」** | 依赖本地剪贴板粘贴或错误的 Ctrl/Cmd 映射，模拟器/macOS 不吃纯剪贴板或没切 `cmd=189` | 只要主机支持 `cap=188`，全部文本优先走 `cmd=189` UTF-8 Unicode 直输；macOS 快捷键默认 `Ctrl -> Cmd`（尊重主机通告） |
| 4 | **「鼠标指针很大 / 连 Mac 有双指针」** | 写死固定 `dp` 没乘 `videoDisplayScale`；macOS `SCStream` 启流与早期 `cmd=14` 竞态导致 `showsCursor` 没关掉 | 按 `logicalDim * videoDisplayScale`（矢量再乘 `0.58`）限幅缩放；首帧到达立刻重发 `cmd=14(true)` + `400ms` 再确认一次 |
| 5 | **「拖动移动视野灵敏度太高、没有阻力感」** | 1:1 原始手指位移直接加到 `panOffset`，无加权衰减、无边缘阻力、无摩擦刹停 | 平移乘 `0.68f`，距边缘 `36dp` 施加 `0.52..1.0` 渐进阻力，惯性初速乘 `0.62f` 且强摩擦 `pow(0.0018, dt)` |
| 6 | **「120Hz 高刷屏双指放大拉不动」** | 缩放代码无条件写了 `if (newZoom <= 1.02f) zoom = 1.0f`，而 120Hz 单帧 `scaleDelta` 只有 `1.004–1.015`，每帧都被拉回 `1.0` | **仅当 `scaleDelta < 1.0f`（缩小方向）且 `<= 1.02f` 时才吸附回 `1.0f`** |
| 7 | **「触摸模式下鼠标按键消失了」** | 把悬浮四键显示条件错绑在了 `mode == TRACKPAD` 上 | 显示条件严禁判断 `touchInteractionMode`，**触控板和屏幕触控双模式都要显示** |
| 8 | **「长按拖动悬浮鼠标按钮却误点了远端电脑」** | 在同一按钮上串了两个独立 `pointerInput`（点击 + 长按拖动）导致事件竞争 | 用**单一 `awaitEachGesture`** 统一判定：`400/420ms` 静止进拖动定位，抬起才发点击 |
| 9 | **「点空白处关菜单时误点到远程桌面 / 远端左键或 Ctrl 卡死」** | 关菜单的抬指残留穿透到画布；菜单打开锁画布时拦截了 `onLeftUp` / `onKeyUp` | 关抽屉启动 **`320ms` 防误触护栏**；锁定画布时**绝不拦截任何 `Up` 释放回调** |
| 10 | **「网络波动重连把正打开的操作菜单直接收起了」** | `onChange(phase)` 断连时粗暴重置了 `showOperationDrawer = false`；底栏仅 `Connected` 才显示 | 断连/重连**绝不收起 `showOperationDrawer`**，仅自动收起键盘；抽屉打开期间保持底栏可见 |
| 11 | **「局域网静置桌面时左上角信号变红」** | 把动态变化的桌面 FPS 掺进了网络质量灯判定 | 信号条颜色**严格只由真实 RTT (`latencyMs`) 决定**：`<100ms` 绿、`100–199ms` 橙、`>=200ms` 红 |
| 12 | **「切到后台再进桌面就彻底连不上了」** | Android 切后台未暂停 MediaCodec、回前台后沿用假死 Socket/DNS 缓存且没重发 IDR | `onPause` 暂停解码器送帧防崩溃；`onResume` 清 DNS/路由缓存、flush 解码器、发立即心跳+IDR 请求（超时无感重连）+ 重申 `cmd=14(true)` |
| 13 | **「120Hz 手机没有高刷 / 只有 60 或 100 帧」** | 未向系统声明 `Surface.setFrameRate(120f)`；外网未触发初始带宽探测或被低预算锁住；`lockTargetFps` 协议未协同 | 当 `targetFps > 60` 时对 `Surface` 调用 `setFrameRate(fps, FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)`（API 30+）并激活高刷显示模式，静态 `>1.2s` 可恢复自适应省电；首帧后按协议发起带宽探测 |
| 14 | **「剪贴板不能同步 / 来回死循环」** | 剪贴板通道断线后没重连入口、未在回前台主动同步、回推未做内容去重 | 独立 `clipboard` 通道 + 工具子页状态点/重连/自动同步/发送/拉取四件套；维护 `lastRemoteClipboardHash` 防回环 |

---

## 10. Android 逐文件改造清单与真机验收标准

### 10.1 逐文件改造任务拆解

1. **`RemoteDesktopScreen.kt`**（架构核心）
   - 改为全屏 `Box`（ZStack）叠层，计算 `bottomChromeInset` 与 `keyboardOcclusionHeight` 传给画布层。
   - 重写画布多点触控引擎（完整状态机、S 型加速、阻尼平移与惯性、双指锚点缩放、三/四指手势、边缘自动跟屏与拖拽滚屏）。
   - 补齐 `dismissMenusWithGuard()` `320ms` 护栏、锁定画布时不丢 `Up` 事件、断连不关抽屉。
   - 左上角 `showExpandedHud` 改默认 `false`；补全顶部 `隐私黑屏中 / 通话中 / 拖拽中 / 缩放还原` 独立胶囊。
   - 替换 `AlertDialog` 密码弹窗为暗石墨色 `#17181D` 现代 `ModalBottomSheet`，弹窗出现时隐藏底层 `Connecting/Disconnected` 遮罩。
2. **`RemoteCursorAndMouseOverlay.kt`**
   - 重写 `RemoteCursorOverlay` 尺寸缩放公式（引入 `videoDisplayScale` + `logicalWidth/Height` + 矢量 `0.58` 比例），补齐 `I_BEAM/CROSS` 白光晕、点击波纹、拖拽脉冲蓝环。
   - 重写 `DraggableMouseButton` 与 `DraggableScrollSlider` 为**单一 `awaitEachGesture` 状态机**，加入 `scrollSensitivity` 与 `Modifier.systemGestureExclusion()`。
3. **`RemoteKeyboardBar.kt`**
   - 顶栏增加上下文状态胶囊（`Unicode 直输` / `直输|同步发` / `⌘映射` / `1/2` / 护眼半透明切换）。
   - **删除** `InlineImeTab` 的独立输入框与发送按钮，替换为隐形零宽哨兵 + 增量 LCP 防吞字 IME 桥接组件。
   - 重写 `ShortcutsTab`（横向粘滞修饰键条 + 3/5 列整齐网格 + 长按菜单 + `+ 添加自定义` + `CustomShortcutManagerSheet`）。
   - 重写 `PcVirtualKeyboardTab`（顶部 `[☐ 组合键模式 | Ctrl | Shift | Alt | ⊞]` 真 `KeyDown` 锁定 + `HorizontalPager` 双页大键 + `⌫/Del/←↑↓→` 带外扩边界取消的连发键）。
4. **`RemoteToolSheets.kt`**
   - 画质子页改为 3 列等宽网格，补充 LAN `安全 UDP / TCP` 切换；
   - 屏幕子页补物理刷新率行；
   - 外设子页补「指针动态加速」开关、手柄连接状态卡、模式手势速查卡，修正范围（灵敏度 `0.5–2.5`，指针 `0.5–1.6`）；
   - 工具子页补剪贴板状态点/重连/自动同步/从远端拉取、麦克风实时电平条、`管理自定义快捷键` 入口；
   - 系统快捷操作补齐 6 项 2 列网格（Windows + macOS 分别对齐）。
5. **`RemoteSessionClient.kt` & `PreferencesStore.kt` & `MainActivity.kt`**
   - `RemoteSessionClient.kt`：实现严格串行化按键队列（`28ms/30ms/22ms`）、`manualPressedKeys / automatedPressedKeys` 分离释放、首帧+400ms+回前台 `cmd=14(true)` 重申、`setViewOnlyCursorMode`、TOFU 首次自动信任、`RemoteCursorVisual.logicalWidth/Height` 透传、前后台 MediaCodec 安全暂停与快速恢复。
   - `PreferencesStore.kt`：补齐 `trackpadAccelerationEnabled`（默认 `true`）、`scrollSensitivity`（默认 `1.0`）、修正 `cursorScale` 范围 `0.5–1.6`（默认 `1.0`）、`trackpadSensitivity` 默认 `1.25`。
   - `MainActivity.kt` / `SurfaceView`：接入 `Surface.setFrameRate(targetFps, ...)`（API 30+）与高刷屏幕保活；确保边缘手势不拦截底部 4 键栏与悬浮鼠标按键。

### 10.2 真机验收清单（Samsung Galaxy S25 Ultra / 120Hz 真机）

- [ ] **视觉与菜单**：进入画面左上角为折叠极简信号条；点「操作」弹出流畅暗色抽屉紧贴底栏，**无多余解释废话**；所有 6 个子页选项齐全、无遮挡、横竖屏均布局工整；密码弹窗为暗色现代 Sheet，无双层遮罩叠压，首次连接无多余信任确认弹窗。
- [ ] **悬浮四键**：切换到「屏幕触控」与「鼠标指针」两种模式，四键均显示；短按精准点击、长按 `400ms` 震动后拖动调位置**绝不误点远端**；在屏幕边缘上下拖滚轮条流畅滚动且不触发 Android 返回手势。
- [ ] **键盘与输入法**：切「输入法」**无额外输入框**，搜狗/Gboard/三星键盘高速中英文混输连打不吞字；按住 `⌫` 可连续删除一整行；连 macOS 本机与 Windows 虚拟机/模拟器均正常打字；键盘弹起时画面光标自动上移到键盘上方，且键盘上方仍可直接点击和拖画面。
- [ ] **电脑键盘组合键**：勾选「组合键模式」→ 点亮 `Ctrl` → 连点 `A`、`C`、`V`，或点亮 `Alt` → 连点 `Tab` `Tab`，均真实生效；取消勾选或关键盘后无卡键；`⌫ / Del / 方向键` 长按流畅连发。
- [ ] **触控手感与 0ms 单指针**：触控板慢滑微操精准、快甩一划跨屏；放大后（120Hz 能丝滑拉开）拖视野有明显沉稳阻力感；Windows/macOS 指针大小精致合比例、无双指针、切换「仅观看」远端鼠标立刻现身。
- [ ] **稳定性与保活**：模拟弱网抖动重连，已打开的「操作」抽屉**不自动收起**；切回桌面 30 秒再切回 App，自动恢复画面并可立即操作，无需杀后台；剪贴板双向收发正常。
