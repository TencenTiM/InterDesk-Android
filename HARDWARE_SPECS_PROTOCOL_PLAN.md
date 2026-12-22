# InterDesk 设备硬件配置上报与展示跨端改造方案

本方案用于在 **设备详情页** 展示被控端的真实硬件配置（**主板、处理器、网卡、总内存、系统版本、显卡**），支持**未连接状态与离线状态下持久化查看**，并**100% 向后兼容**所有旧版被控端、控制端与服务端。

> [!TIP]
> **Android 端已提前就绪**：`CloudBoundDevice` 与 `DeviceDetailScreen` 已接入全部 5 个新增 JSON 字段。只要按本方案完成 **服务端 (`IntraDesk.Server`)** 与 **Windows / macOS 被控端** 改造，Android 客户端无需再改代码即可实时展示真实硬件配置。

---

## 1. 整体数据流

```mermaid
sequenceDiagram
    participant Host as Windows / macOS 被控端
    participant Reg as IntraDesk.Server (TCP 39720 ITN1)
    participant DB as Server DB (Devices 表)
    participant API as Cloud Account API (39723)
    participant App as Android / iOS / 桌面控制端

    Host->>Reg: TCP 39720 认证成功
    Reg-->>Host: AuthenticationResult (含 [cap:device-hardware-v1])
    Host->>Host: 采集主板 / CPU / MAC / 总内存MB / 显卡 / 完整系统版本
    Host->>Reg: ITN1 Frame (type=29, DEVICE_HARDWARE_UPDATE)
    Reg->>DB: UPDATE Devices SET Motherboard, Processor, MacAddress, TotalMemoryMb, Gpu, OsVersionTag
    Reg-->>Host: ITN1 Frame (type=30, DEVICE_HARDWARE_UPDATE_ACK)
    App->>API: GET /api/v1/account/devices
    API->>DB: 查询名下绑定设备 (含硬件列)
    API-->>App: 返回 CloudBoundDevice[] JSON (含 5 个可选硬件字段)
```

---

## 2. 协议扩展规范（零冲突、向后兼容）

### 2.1 `ITN1`（TCP 39720）新增能力位与消息号

当前已占用的能力位到 `1 << 11`（`QUIC_TRANSPORT_V1`），已占用消息号到 `28`（`DEVICE_WALLPAPER_RESULT`）。新增定义如下：

| 项目 | 值 | 说明 |
| :--- | :--- | :--- |
| 服务端能力标记（`AuthenticationResult.message`） | `[cap:device-hardware-v1]` | 服务端在认证成功消息中追加此标记 |
| 客户端能力位（`CLIENT_CAPABILITIES`） | `1u << 12` (`0x1000`) | `CAPABILITY_DEVICE_HARDWARE_INFO` |
| 上行消息号 `DEVICE_HARDWARE_UPDATE` | `29` (`0x1D`) | 被控端上报硬件配置 |
| 确认消息号 `DEVICE_HARDWARE_UPDATE_ACK` | `30` (`0x1E`) | 服务端确认落库（空载荷或 1 字节 `0x01`） |

### 2.2 `DEVICE_HARDWARE_UPDATE` (`type = 29`) 二进制载荷格式

采用「1 字节版本号 + Len32 UTF-8 JSON」封装，既保持 `ITN1` 帧格式一致，又方便未来无痛扩展新字段（如硬盘、分辨率、SN）：

| 偏移 | 类型 | 说明 |
| :--- | :--- | :--- |
| `0` | `UInt8` | 载荷版本号，固定为 `1` |
| `1..4` | `Int32LE` | JSON UTF-8 字节长度 `len`（限制 `1..4096`） |
| `5..5+len` | `UTF-8 Bytes` | JSON 对象字节流（字段名统一 camelCase） |

JSON 示例：
```json
{
  "motherboard": "ASUS PRIME B760M-A D4",
  "processor": "13th Gen Intel(R) Core(TM) i5-13500",
  "macAddress": "90:E2:BA:84:37:39",
  "totalMemoryMb": 16379,
  "osVersion": "Windows 11 Pro 64-bit (Build 26100)",
  "gpu": "NVIDIA GeForce RTX 4060"
}
```

**字段长度与清洗规则**（服务端与被控端共同遵守）：
- `motherboard`：`string?`，trim 后上限 `160` 字符（空则 `null`）
- `processor`：`string?`，trim 后上限 `160` 字符
- `macAddress`：`string?`，统一大写冒号分隔（如 `90:E2:BA:84:37:39`），上限 `64` 字符
- `totalMemoryMb`：`long?`，单位 **MB**，范围 `1..16777216`（无效则 `null`）
- `osVersion`：`string?`，可选，完整系统版本字符串，上限 `128` 字符
- `gpu`：`string?`，多显卡用 `" | "` 拼接，上限 `512` 字符

---

## 3. 服务端改造清单（`IntraDesk.Server`）

### 3.1 数据库表扩展（幂等迁移）
在设备表（如 `Devices` / `RegisteredDevices`）启动初始化时幂等执行 `ALTER TABLE`（若列已存在则忽略）：
```sql
ALTER TABLE Devices ADD COLUMN Motherboard TEXT NULL;
ALTER TABLE Devices ADD COLUMN Processor TEXT NULL;
ALTER TABLE Devices ADD COLUMN MacAddress TEXT NULL;
ALTER TABLE Devices ADD COLUMN TotalMemoryMb INTEGER NULL;
ALTER TABLE Devices ADD COLUMN Gpu TEXT NULL;
ALTER TABLE Devices ADD COLUMN HardwareUpdatedUtc TEXT NULL;
```

### 3.2 TCP 39720 信令处理
1. **`AuthenticationResult.message`** 追加能力标记：`[cap:device-hardware-v1]`。
2. **`InternetMessageType`** 枚举增加：
   ```csharp
   DeviceHardwareUpdate = 29,
   DeviceHardwareUpdateAck = 30
   ```
3. 收到 `DeviceHardwareUpdate` (`29`) 时：
   - 校验版本号 `== 1`，读取 `Len32String(maxBytes: 4096)` 并反序列化 `DeviceHardwarePayload`。
   - 对字符串做 trim + 长度截断，将 `Motherboard / Processor / MacAddress / TotalMemoryMb / Gpu` 更新到当前已认证 `DeviceId` 对应的数据库记录（若 `osVersion` 非空也可同步更新 `OsVersionTag` 或单独保存）。
   - 回复同 `requestId` 的 `DeviceHardwareUpdateAck` (`30`)。

### 3.3 Cloud Account REST API 响应扩展
在 `GET /api/v1/account/devices` 返回的 `CloudBoundDeviceDto` 中新增 5 个可空字段（camelCase，与 Android 端已写好的 DTO 100% 对齐）：
```csharp
public sealed record CloudBoundDeviceDto(
    string DeviceId,
    string PublicId,
    string DeviceName,
    string? Alias,
    string Fingerprint,
    bool Enabled,
    bool Online,
    DateTime? CreatedUtc,
    DateTime? LastSeenUtc,
    DateTime? BoundUtc,
    string? DiscoveryKey,
    string? OsVersionTag,
    // 新增 5 个硬件配置字段（旧数据为 null）
    string? Motherboard = null,
    string? Processor = null,
    string? MacAddress = null,
    long? TotalMemoryMb = null,
    string? Gpu = null
);
```

---

## 4. Windows 被控端改造清单（`InterDesk-WinUI3` / C#）

### 4.1 硬件信息采集器（启动后异步采集一次并缓存，避免阻塞 UI）
新建 `Core/DeviceHardwareInfoCollector.cs`（建议使用 `System.Management` WMI + `NetworkInterface`，所有查询单独 `try/catch` 降级，不抛异常）：

| 字段 | 采集来源 | 备注 |
| :--- | :--- | :--- |
| `motherboard` | WMI `SELECT Manufacturer, Product FROM Win32_BaseBoard` | 过滤 `"To be filled by O.E.M."` / `"Default string"` 等无效占位，拼接 `Manufacturer Product` |
| `processor` | WMI `SELECT Name FROM Win32_Processor`（兜底注册表 `HKLM\HARDWARE\DESCRIPTION\System\CentralProcessor\0\ProcessorNameString`） | 压缩多余空格 |
| `macAddress` | `NetworkInterface.GetAllNetworkInterfaces()` | 优先选择 `OperationalStatus == Up`、非 Loopback/Tunnel、非虚拟网卡（排除 Hyper-V / VMware / Tailscale / WireGuard / vEthernet）的物理以太网或 Wi-Fi 网卡，格式化为 `XX:XX:XX:XX:XX:XX` |
| `totalMemoryMb` | P/Invoke `GlobalMemoryStatusEx` (`ullTotalPhys / (1024 * 1024)`) | 比 WMI 更快且 100% 准确 |
| `osVersion` | `Environment.OSVersion` + 注册表 `CurrentVersion` (`ProductName` / `CurrentBuildNumber` / `UBR`) | 如 `Windows 11 Pro 64-bit (Build 26100)` 或 `Windows Server 2025 64-bit` |
| `gpu` | WMI `SELECT Name FROM Win32_VideoController` | 去重后用 `" | "` 拼接 |

### 4.2 上报时机
在 Windows `InternetClient` 完成 TCP `39720` 认证成功后：
1. 若 `authResult.Message.Contains("[cap:device-hardware-v1]")`，在 `CLIENT_CAPABILITIES` 中置位 `1u << 12`。
2. 紧跟 `DEVICE_METADATA` (`23`) 之后，后台发送一次 `DEVICE_HARDWARE_UPDATE` (`29`)。
3. 同一进程内缓存采集结果（重连 39720 时直接复用缓存快速重发，不重复查 WMI）。

---

## 5. macOS 被控端改造清单（`InterDeskMac` / Swift）

### 5.1 硬件信息采集器
在 `InterDeskMacCore` 新增 `DeviceHardwareInfoCollector.swift`（零外部依赖，全原生 Darwin / Foundation / Metal）：

| 字段 | 采集方式 | 示例输出 |
| :--- | :--- | :--- |
| `motherboard` | `sysctlbyname("hw.model")`（可选 `IOPlatformExpertDevice` 型号名） | `Mac15,4 (iMac)` |
| `processor` | `sysctlbyname("machdep.cpu.brand_string")` | `Apple M3` / `Intel(R) Core(TM) i9-...` |
| `macAddress` | `getifaddrs` 遍历 `AF_LINK`，优先取活跃物理口 `en0`（其次 `en1`）的 6 字节 MAC | `A4:83:E7:12:34:56` |
| `totalMemoryMb` | `ProcessInfo.processInfo.physicalMemory / (1024 * 1024)` | `24576` |
| `osVersion` | `ProcessInfo.processInfo.operatingSystemVersionString` | `macOS 26.7.3` |
| `gpu` | `MTLCopyAllDevices().map(\.name)` 去重后 `" | "` 拼接（Apple Silicon 兜底 `MTLCreateSystemDefaultDevice()?.name`） | `Apple M3` |

### 5.2 协议与上报时机
1. `InterDeskProtocol/InternetRegistryProtocol.swift` 新增：
   - `InternetMessageType.deviceHardwareUpdate = 29` / `deviceHardwareUpdateAck = 30`
   - `InternetAuthResult.supportsDeviceHardwareInfo`: `message.contains("[cap:device-hardware-v1]")`
   - `capabilityDeviceHardwareInfo: UInt32 = 1 << 12`
   - `encodeDeviceHardwareUpdate(_ payload: DeviceHardwarePayload) throws -> Data`
2. `WanRegistryService.swift` 在 `39720` 认证成功后，如果 `authResult.supportsDeviceHardwareInfo`，随 `DEVICE_METADATA` 一起异步发送一次 `deviceHardwareUpdate`（同样进程内缓存一次采集结果）。
3. `CloudAccountModels.swift` 中的 `CloudBoundDeviceDto` 增加同样的 5 个可选字段，以便 macOS 控制端也可展示。

---

## 6. 兼容性与联调检查清单

1. **老版本兼容**：
   - 旧服务端不发 `[cap:device-hardware-v1]` → 新被控端**不发送** `type=29`，零报错。
   - 旧被控端不上报 `type=29` → 服务端数据库 5 列保持 `NULL`，接口返回 `null`，Android 端显示「暂未上报」。
   - 旧控制端收到 `GET /api/v1/account/devices` 里的 5 个新字段 → JSON 解码器自动忽略未知字段，零崩溃。
2. **快速联调验证**：
   - 升级 `IntraDesk.Server` 后重启服务。
   - 升级一台 Windows（如 `SERVER-2025`）或 macOS（`iMac`）并保持外网在线。
   - 调用 `curl -H "Authorization: Bearer <token>" https://ccvcv.top:39723/api/v1/account/devices`，确认返回体中已出现 `motherboard / processor / macAddress / totalMemoryMb / gpu`。
   - 在 S25 Ultra 上打开 InterDesk → 点进该设备快捷操作页 → 右上角 `⋮` → `设备详情`，即可直接看到真实硬件配置，**无需重新编译 Android APK**。
