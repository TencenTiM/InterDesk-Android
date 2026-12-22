# InterDesk 远端应用列表与快速启动协议适配文档（`RemoteInstalledApps v1`）

> 本文档定义 InterDesk 全平台统一的 **远端已安装应用枚举、图标拉取与一键远程启动协议（`cmd = 217..220`）**，供 **Windows 被控端（`InterDesk-WinUI3`）** 与 **macOS 被控端（`InterDeskMac`）** 直接接入。
> **Android 客户端已完整实现**（包含多选「添加应用」列表、搜索过滤、真实 PNG 图标渲染、本地磁盘缓存、未进桌面前的静默探针拉取，以及点击快速启动自动进入桌面并拉起目标应用）。

---

## 1. 统一数据结构（JSON Schema）

### 1.1 应用条目 `RemoteAppEntry`
```json
{
  "id": "c7a91e4f",
  "name": "Google Chrome",
  "launchTarget": "C:\\ProgramData\\Microsoft\\Windows\\Start Menu\\Programs\\Google Chrome.lnk",
  "arguments": "",
  "iconPngBase64": "iVBORw0KGgoAAAANSUhEUgAA..."
}
```

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `string` | 应用稳定唯一标识（Windows 可取 `launchTarget` 小写 SHA-256 前 16 位；macOS 可取 Bundle ID 或 `.app` 路径） |
| `name` | `string` | 应用显示名称（如 `Google Chrome`、`Clash Verge`、`Notepad3`） |
| `launchTarget` | `string` | 远端启动目标（Windows：`.lnk` / `.exe` 路径或 `shell:AppsFolder\<AUMID>`；macOS：`/Applications/xxx.app`） |
| `arguments` | `string` | 可选启动参数，默认 `""` |
| `iconPngBase64` | `string` | 可选 **48×48 PNG 图标 Base64**（不含 `data:image/png;base64,` 前缀；单图标建议压缩至 1–5 KB） |

### 1.2 启动请求 `LaunchRemoteAppRequest`
```json
{
  "id": "c7a91e4f",
  "launchTarget": "C:\\ProgramData\\Microsoft\\Windows\\Start Menu\\Programs\\Google Chrome.lnk",
  "arguments": ""
}
```

---

## 2. 控制通道（TCP 50002）向后兼容握手协议

紧接硬件配置协议（`214/215/216`）之后分配 `217..220`，100% 兼容老版本客户端与被控端：

| 命令字节 | 方向 | 名称 | 载荷格式 | 兼容性说明 |
| :--- | :--- | :--- | :--- | :--- |
| **`217`** (`0xD9`) | Server → Client | `HostInstalledAppsCapability` | 无载荷（单字节） | 认证成功后随初始能力字节发送；旧客户端自动忽略 |
| **`218`** (`0xDA`) | Client → Server | `ClientRequestInstalledApps` | 无载荷（单字节） | 客户端在收到 `217` 后主动请求远端应用列表 |
| **`219`** (`0xDB`) | Server → Client | `ServerInstalledApps` | `ver: UInt8 (1)` + `len: Int32LE (2..4194304)` + `utf8Json` (`RemoteAppEntry[]`) | 返回已安装应用及 PNG 图标数组 |
| **`220`** (`0xDC`) | Client → Server | `ClientLaunchRemoteApp` | `ver: UInt8 (1)` + `len: Int32LE (1..4096)` + `utf8Json` (`LaunchRemoteAppRequest`) | 被控端校验 `id`/`launchTarget` 在已枚举白名单内后启动对应应用 |

> [!IMPORTANT]
> **安全白名单约束**：被控端收到 `cmd = 220` 时，应校验 `id` 或 `launchTarget` 属于已扫描的本地已安装应用列表（不允许随意执行任意命令行字符串），再执行 `ShellExecute` / `Process.Start` / `NSWorkspace.openApplication`。

---

## 3. Windows 被控端（`InterDesk-WinUI3` / C#）接入指南

### 3.1 采集已安装应用 + 提取 48×48 PNG 图标
1. 扫描开始菜单快捷方式目录（去重并过滤 `Uninstall` / `卸载` / `Help` / `Readme` 等维护项）：
   - `Environment.GetFolderPath(Environment.SpecialFolder.CommonStartMenu)` + `\Programs`
   - `Environment.GetFolderPath(Environment.SpecialFolder.StartMenu)` + `\Programs`
   - 可选：遍历 `shell:AppsFolder`（包含 Calculator / Snipping Tool / Paint / Microsoft Edge 等 UWP/系统应用）
2. 图标提取（`SHGetFileInfo` 或 `Icon.ExtractAssociatedIcon` -> 缩放至 `48×48` 32bpp ARGB -> `MemoryStream` 保存为 PNG -> `Convert.ToBase64String`）。
3. 进程内缓存扫描结果（如缓存 5 分钟，启动后后台预热一次），确保收到 `cmd = 218` 时毫秒级返回。

### 3.2 接入控制通道 `TcpServer`
1. 认证成功后发送初始能力字节时，追加单字节 **`217`**（`HostInstalledAppsCapability`）。
2. 在控制命令 `switch (command)` 中新增：
   ```csharp
   case 218: // ClientRequestInstalledApps
       await SendControlBytesAsync(RemoteInstalledAppsService.BuildAppsFrame(), ct);
       break;

   case 220: // ClientLaunchRemoteApp
   {
       byte ver = await ReadByteAsync(stream, ct);
       int len = await ReadInt32LEAsync(stream, ct);
       if (ver != 1 || len < 2 || len > 4096) throw new InvalidDataException();
       byte[] jsonBytes = await ReadExactlyAsync(stream, len, ct);
       RemoteInstalledAppsService.TryLaunchFromJson(jsonBytes);
       break;
   }
   ```
3. **帧打包 (`cmd = 219`)**：
   ```csharp
   byte[] json = JsonSerializer.SerializeToUtf8Bytes(apps);
   byte[] frame = new byte[6 + json.Length];
   frame[0] = 219; // ServerInstalledApps
   frame[1] = 1;   // Version = 1
   BitConverter.TryWriteBytes(frame.AsSpan(2, 4), json.Length);
   Buffer.BlockCopy(json, 0, frame, 6, json.Length);
   ```
4. **启动应用**：校验请求命中已扫描列表后：
   ```csharp
   Process.Start(new ProcessStartInfo
   {
       FileName = matched.LaunchTarget,
       Arguments = matched.Arguments ?? "",
       UseShellExecute = true
   });
   ```

---

## 4. macOS 被控端（`InterDeskMac` / Swift）接入指南

1. **枚举应用**：扫描 `/Applications`、`/System/Applications` 与 `~/Applications` 下所有 `.app` 目录，读取 `Bundle(url:)?.object(forInfoDictionaryKey: "CFBundleDisplayName")` / `CFBundleName` 作为名称，`bundleIdentifier` 作为 `id`。
2. **提取 48×48 PNG 图标**：
   ```swift
   let icon = NSWorkspace.shared.icon(forFile: appUrl.path)
   icon.size = NSSize(width: 48, height: 48)
   // 渲染到 48x48 NSBitmapImageRep -> representation(using: .png, properties: [:])?.base64EncodedString()
   ```
3. **控制通道 `MacHostServer.swift`**：
   - 认证成功后追加发送单字节 **`217`**。
   - 收到 **`218`** 后发送 `219` + `ver(1)` + `Int32LE(json.count)` + `json`。
   - 收到 **`220`** 后读取 `ver(1)` + `Int32LE(len)` + `json`，校验命中应用列表后调用 `NSWorkspace.shared.openApplication(at: url, configuration: .init())`。

---

## 5. 联调验证步骤

1. 在 Windows / macOS 被控端合入 `217 / 218 / 219 / 220` 并重启被控端。
2. 在 Android 端点击任意在线设备的右侧进入快捷操作页 → 点击「快速启动」下的 **`+ 添加应用`**。
3. Android 会静默拉取对方应用列表及真实图标（无需先进入远程桌面），勾选所需应用点击右上角 **`添加`**。
4. 返回快捷操作页后即可看到真实应用图标网格，点击任一图标将直接进入远程桌面并自动启动该应用；点击 **`应用管理`** 可随时移除已添加的应用。
