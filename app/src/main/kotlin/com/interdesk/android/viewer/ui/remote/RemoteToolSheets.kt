package com.interdesk.android.viewer.ui.remote

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.AppCoordinator
import com.interdesk.android.viewer.transport.FileTransferDirection
import com.interdesk.android.viewer.transport.FileTransferTaskState
import com.interdesk.android.viewer.transport.PortForwardClientManager
import com.interdesk.android.viewer.transport.PreferencesSnapshot
import com.interdesk.android.viewer.transport.RemoteFileTransferClient
import com.interdesk.android.viewer.transport.RemoteSessionUiState
import com.interdesk.android.viewer.transport.ScreenOrientationPreference
import com.interdesk.android.viewer.transport.SessionRouteBadge
import com.interdesk.android.viewer.transport.TouchInteractionMode
import com.interdesk.android.viewer.transport.VideoFillMode
import com.interdesk.android.viewer.transport.VideoQualityPreset
import com.interdesk.android.viewer.transport.VideoTransportMode
import com.interdesk.android.viewer.transport.VirtualMouseButtonLayout
import com.interdesk.android.viewer.ui.components.LiquidGlassSwitch
import com.interdesk.android.viewer.ui.theme.InterDeskAccent
import com.interdesk.android.viewer.ui.theme.InterDeskGreen
import com.interdesk.android.viewer.ui.theme.InterDeskOrange
import com.interdesk.android.viewer.ui.theme.InterDeskRed
import com.interdesk.android.viewer.ui.theme.InterDeskSurface
import com.interdesk.android.viewer.ui.theme.InterDeskSurfaceElevated
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import com.interdesk.android.viewer.ui.theme.InterDeskTextSecondary
import com.interdesk.android.viewer.ui.theme.pushPopTransition
import com.interdesk.protocol.VideoDecoderMode
import com.interdesk.protocol.VoiceUplinkTargetMode
import com.interdesk.protocol.WindowsVirtualKey
import kotlin.math.roundToInt

fun latencyIndicatorColor(latencyMs: Int?): Color = when {
    latencyMs == null -> InterDeskGreen
    latencyMs < 100 -> InterDeskGreen
    latencyMs < 200 -> InterDeskOrange
    else -> InterDeskRed
}

fun routeBadgeTintColor(badge: SessionRouteBadge): Color = when (badge) {
    SessionRouteBadge.LAN_QUIC,
    SessionRouteBadge.LAN_UDP,
    SessionRouteBadge.WAN_P2P_QUIC,
    SessionRouteBadge.WAN_P2P -> Color(0xFF34C759)
    SessionRouteBadge.LAN_TCP -> Color(0xFF38BDF8)
    SessionRouteBadge.WAN_P2P_PROBING -> Color(0xFFFACC15)
    SessionRouteBadge.WAN_RELAY -> Color(0xFFFF9500)
}

private enum class OperationDrawerSubpage(val title: String) {
    QUALITY("画质"),
    SCREEN("屏幕"),
    PERIPHERALS("外设与触控"),
    SECURITY("安全"),
    TOOLS("工具"),
    SYSTEM_ACTIONS("系统快捷操作")
}

private val DrawerBg = Color(0xFF222327).copy(alpha = 0.93f)
private val DrawerCardBg = Color(0xFF34363C).copy(alpha = 0.94f)
private val DrawerTileBg = Color(0xFF45474D).copy(alpha = 0.95f)
private val DrawerActiveBlue = Color(0xFF3380FF)

/**
 * Exact iOS-aligned inline bottom slide-up "操作" drawer sitting flush above the 4-icon dock:
 * - Top live telemetry (已消耗流量 + 当前通路 + 对端地址 + Rust-FEC/QUIC)
 * - Horizontal rounded-square quick action tiles (退出远控 / 旋转屏幕 / 仅观看 / 全屏窗口 / 远端声音 ...)
 * - "操作" card: 屏幕触控 | 鼠标指针 blue segmented switcher with bottom indicator dash + 显示鼠标按键 switch
 * - Grouped drill-down list (画质 / 屏幕 / 外设与触控 / 安全 / 工具) + standalone 系统快捷操作 card
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteOperationDrawerPanel(
    coordinator: AppCoordinator,
    state: RemoteSessionUiState,
    prefs: PreferencesSnapshot,
    isLandscape: Boolean,
    isViewOnly: Boolean,
    showExpandedHud: Boolean,
    drawerOpenEpoch: Int,
    maxHeight: Dp,
    onToggleExpandedHud: (Boolean) -> Unit,
    onResetZoom: () -> Unit,
    onRequestVoiceToggle: () -> Unit,
    onOpenFileTransfer: () -> Unit,
    onOpenPortForward: () -> Unit,
    onOpenShortcutManager: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val session = coordinator.session
    var subpage by remember { mutableStateOf<OperationDrawerSubpage?>(null) }
    var pendingPowerConfirm by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(drawerOpenEpoch) {
        subpage = null
    }

    BackHandler {
        if (subpage != null) {
            subpage = null
        } else {
            onDismiss()
        }
    }

    val routeColor = routeBadgeTintColor(state.routeBadge)
    val peerAddress = remember(state.peerDisplayAddress, state.routeDetail) {
        state.peerDisplayAddress.ifBlank {
            val raw = state.routeDetail.trim()
            if (raw.contains(":") && !raw.contains("中继")) raw.substringBefore(":") else ""
        }
    }
    val shortCodec = when (state.activeDecoderMode) {
        VideoDecoderMode.H265_HARDWARE -> "H.265"
        VideoDecoderMode.AUTO_OR_JPEG -> "JPEG"
        else -> "H.264"
    }
    val screenSubtitle = buildString {
        append("${state.canvasWidth}×${state.canvasHeight}")
        state.remoteRefreshRateHz?.takeIf { it > 0 }?.let { append(" · ${it}Hz") }
        state.remoteDpiScaleState?.takeIf { it.supported && it.currentPercent > 0 }?.let { append(" · ${it.currentPercent}%") }
    }
    val securitySubtitle = listOfNotNull(
        if (state.privacyScreenEnabled) "隐私黑屏" else null,
        if (state.localInputBlocked) "已屏蔽键鼠" else null
    ).joinToString(" · ")

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .background(DrawerBg)
    ) {
        AnimatedContent(
            targetState = subpage,
            transitionSpec = { pushPopTransition(isForward = targetState != null) },
            label = "drawerSubpage"
        ) { currentSub ->
            if (currentSub != null) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Subpage Header: < 返回操作 | Title | 收起
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { subpage = null }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ChevronLeft,
                                contentDescription = "返回操作",
                                tint = Color(0xFF5AA6FF),
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "返回操作",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF5AA6FF)
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = currentSub.title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = "收起",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    subpage = null
                                    onDismiss()
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp)
                            .padding(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (currentSub) {
                            OperationDrawerSubpage.QUALITY -> {
                                DrawerSubpageCard("传输画质") {
                                    // Uniform 3-column equal-width grid (9 presets)
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        VideoQualityPreset.entries.chunked(3).forEach { rowPresets ->
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                rowPresets.forEach { preset ->
                                                    DrawerChoiceChip(
                                                        label = preset.displayName,
                                                        selected = state.activeQualityPreset == preset,
                                                        onClick = { session.switchQualityPreset(preset) },
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }
                                                repeat(3 - rowPresets.size) {
                                                    Spacer(modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    }
                                }
                                DrawerSubpageCard("视频编码") {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        listOf(
                                            VideoDecoderMode.H264_HARDWARE to "H.264 硬解",
                                            VideoDecoderMode.H265_HARDWARE to "H.265 硬解",
                                            VideoDecoderMode.AUTO_OR_JPEG to "自动 / JPEG"
                                        ).forEach { (mode, lbl) ->
                                            DrawerChoiceChip(
                                                label = lbl,
                                                selected = state.activeDecoderMode == mode,
                                                onClick = { session.switchDecoderMode(mode) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                                DrawerSubpageCard("目标帧率") {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        listOf(30, 60, 90, 120).forEach { fps ->
                                            DrawerChoiceChip(
                                                label = "$fps FPS",
                                                selected = state.activeTargetFps == fps,
                                                onClick = { session.switchTargetFps(fps) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                                DrawerSubpageCard("传输通路与协议") {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = state.routeBadge.detailLabel,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = routeColor
                                        )
                                        if (state.routeDetail.isNotBlank()) {
                                            Text(
                                                text = "(${state.routeDetail})",
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = Color.White.copy(alpha = 0.6f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (!state.isWanRelaySession) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                            DrawerChoiceChip(
                                                label = "安全 UDP (超低延迟)",
                                                selected = state.activeTransportMode == VideoTransportMode.SECURE_UDP,
                                                onClick = { session.switchTransportMode(VideoTransportMode.SECURE_UDP) },
                                                modifier = Modifier.weight(1f)
                                            )
                                            DrawerChoiceChip(
                                                label = "TCP 视频流 (稳健)",
                                                selected = state.activeTransportMode == VideoTransportMode.TCP_V1,
                                                onClick = { session.switchTransportMode(VideoTransportMode.TCP_V1) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }

                            OperationDrawerSubpage.SCREEN -> {
                                if (state.monitors.isNotEmpty()) {
                                    DrawerSubpageCard("多显示器切换") {
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            state.monitors.forEach { m ->
                                                DrawerChoiceChip(
                                                    label = "屏${m.index + 1} ${m.width}×${m.height}",
                                                    selected = state.activeMonitorSelection == m.index,
                                                    onClick = { session.selectMonitor(m.index) }
                                                )
                                            }
                                            if (state.monitors.size >= 2) {
                                                DrawerChoiceChip(
                                                    label = "全部同屏",
                                                    selected = state.activeMonitorSelection == -1,
                                                    onClick = { session.selectMonitor(-1) }
                                                )
                                            }
                                        }
                                    }
                                }
                                if (state.remoteDisplayControlSupported) {
                                    DrawerSubpageCard("远端分辨率") {
                                        val resChoices = listOf(
                                            Triple("1920×1080", 1920, 1080),
                                            Triple("2560×1440", 2560, 1440),
                                            Triple("1600×900", 1600, 900),
                                            Triple("1280×720", 1280, 720),
                                            Triple("恢复原始", -1, -1)
                                        )
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            resChoices.chunked(3).forEach { chunk ->
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    chunk.forEach { (lbl, w, h) ->
                                                        if (w < 0) {
                                                            DrawerChoiceChip(
                                                                label = lbl,
                                                                selected = false,
                                                                accentText = Color(0xFF38BDF8),
                                                                onClick = { session.restoreRemoteResolution() },
                                                                modifier = Modifier.weight(1f)
                                                            )
                                                        } else {
                                                            DrawerChoiceChip(
                                                                label = lbl,
                                                                selected = state.canvasWidth == w && state.canvasHeight == h,
                                                                onClick = { session.switchRemoteResolution(w, h) },
                                                                modifier = Modifier.weight(1f)
                                                            )
                                                        }
                                                    }
                                                    repeat(3 - chunk.size) {
                                                        Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                state.remoteRefreshRateHz?.takeIf { it > 0 }?.let { hz ->
                                    DrawerSubpageCard("远端物理刷新率") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("当前显示器刷新率", fontSize = 13.sp, color = Color.White, modifier = Modifier.weight(1f))
                                            Text(
                                                text = "${hz} Hz",
                                                fontSize = 13.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFF38BDF8)
                                            )
                                        }
                                    }
                                }
                                val dpi = state.remoteDpiScaleState
                                if (dpi != null && dpi.supported && dpi.supportedPercents.isNotEmpty()) {
                                    DrawerSubpageCard("远端 DPI 缩放（推荐 ${dpi.recommendedPercent}%）") {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            dpi.supportedPercents.chunked(3).forEach { chunk ->
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    chunk.forEach { pct ->
                                                        DrawerChoiceChip(
                                                            label = "$pct%",
                                                            selected = dpi.currentPercent == pct,
                                                            onClick = { session.setRemoteDpiScale(pct) },
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                    }
                                                    repeat(3 - chunk.size) {
                                                        Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                DrawerSubpageCard("旋转方向与画面适配") {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        ScreenOrientationPreference.entries.forEach { ori ->
                                            DrawerChoiceChip(
                                                label = ori.displayName,
                                                selected = prefs.screenOrientation == ori,
                                                onClick = { coordinator.preferences.update { it.copy(screenOrientation = ori) } },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        VideoFillMode.entries.forEach { fm ->
                                            DrawerChoiceChip(
                                                label = fm.displayName,
                                                selected = prefs.videoFillMode == fm,
                                                onClick = {
                                                    coordinator.preferences.update { it.copy(videoFillMode = fm) }
                                                    if (fm == VideoFillMode.ASPECT_FIT) onResetZoom()
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }

                            OperationDrawerSubpage.PERIPHERALS -> {
                                val connectedGamepads by session.gamepadManager.connectedControllerNames.collectAsState()
                                DrawerSubpageCard("触控板与指针手感") {
                                    DrawerSlider("指针灵敏度", String.format("%.2fx", prefs.trackpadSensitivity), prefs.trackpadSensitivity, 0.5f..2.5f) { v ->
                                        val snapped = (v * 20f).roundToInt() / 20f
                                        coordinator.preferences.update { it.copy(trackpadSensitivity = snapped.coerceIn(0.5f, 2.5f)) }
                                    }
                                    DrawerSlider("鼠标指针大小", "${(prefs.cursorScale * 100).roundToInt()}%", prefs.cursorScale, 0.5f..1.6f) { v ->
                                        coordinator.preferences.update { it.copy(cursorScale = v.coerceIn(0.5f, 1.6f)) }
                                    }
                                    DrawerSlider("滚轮速度", "${prefs.mouseWheelSpeedPercent}%", prefs.mouseWheelSpeedPercent.toFloat(), 50f..200f) { v ->
                                        coordinator.preferences.update { it.copy(mouseWheelSpeedPercent = v.roundToInt()) }
                                    }
                                    DrawerSwitchRow("指针动态加速", prefs.trackpadAccelerationEnabled) { v ->
                                        coordinator.preferences.update { it.copy(trackpadAccelerationEnabled = v) }
                                    }
                                    DrawerSwitchRow("自然滚动方向", prefs.naturalScrollDirection) { v ->
                                        coordinator.preferences.update { it.copy(naturalScrollDirection = v) }
                                    }
                                    DrawerSwitchRow(
                                        title = "显示本地零延迟光标",
                                        subtitle = if (state.isSingleCursorModeActive) "已自动启用 0ms 单指针" else null,
                                        checked = prefs.showLocalTrackpadCursor
                                    ) { v ->
                                        coordinator.preferences.update { it.copy(showLocalTrackpadCursor = v) }
                                    }
                                    DrawerActionButton("重置鼠标按键与滑块位置") {
                                        coordinator.preferences.update { it.copy(virtualMouseLayout = VirtualMouseButtonLayout()) }
                                        session.showToast("已恢复鼠标按键默认位置")
                                    }
                                }
                                DrawerSubpageCard("鼠标扩展侧键") {
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                        DrawerActionButton("后退 (X1)", modifier = Modifier.weight(1f)) {
                                            session.sendMouseXButton1Click()
                                        }
                                        DrawerActionButton("前进 (X2)", modifier = Modifier.weight(1f)) {
                                            session.sendMouseXButton2Click()
                                        }
                                    }
                                }
                                DrawerSubpageCard("游戏手柄透传") {
                                    DrawerSwitchRow("启用蓝牙手柄透传", prefs.gamepadPassthroughEnabled) { v ->
                                        coordinator.preferences.update { it.copy(gamepadPassthroughEnabled = v) }
                                        if (v) session.gamepadManager.scanConnectedControllers()
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(if (state.hostSupportsGamepad) InterDeskGreen else InterDeskOrange)
                                        )
                                        Text(
                                            text = if (state.hostSupportsGamepad) "被控端 ViGEmBus 虚拟手柄就绪" else "被控端未启用 ViGEmBus 驱动",
                                            fontSize = 12.sp,
                                            color = Color.White.copy(alpha = 0.78f)
                                        )
                                    }
                                    Text(
                                        text = if (connectedGamepads.isEmpty()) {
                                            "当前未检测到已连接手柄"
                                        } else {
                                            "已连接 (${connectedGamepads.size})：${connectedGamepads.joinToString("、")}"
                                        },
                                        fontSize = 11.5.sp,
                                        color = if (connectedGamepads.isEmpty()) Color.White.copy(alpha = 0.52f) else Color(0xFF38BDF8)
                                    )
                                }
                                DrawerSubpageCard(
                                    if (prefs.touchInteractionMode == TouchInteractionMode.TRACKPAD) "鼠标指针模式手势" else "屏幕触控模式手势"
                                ) {
                                    val cheats = if (prefs.touchInteractionMode == TouchInteractionMode.TRACKPAD) {
                                        listOf(
                                            "单指滑动" to "相对移动指针",
                                            "单指轻点" to "左键点击",
                                            "长按 260ms / 双击拖" to "左键拖拽",
                                            "单指瞄准 + 副指快点" to "无停顿左键点击",
                                            "双指轻点 / 双指滑" to "右键 / 滚轮或拖视野",
                                            "双指捏合" to "锚点缩放 1.0–4.5×",
                                            "三指轻点 / 三指滑" to "中键 / 切窗口与桌面",
                                            "四指轻点 / 四指下滑" to "键盘 / 一键还原视野"
                                        )
                                    } else {
                                        listOf(
                                            "单指轻点" to "落点左键点击",
                                            "单指长按 420ms" to "落点右键菜单",
                                            "双击拖" to "左键拖拽 + 触边滚屏",
                                            "单指滑 (放大后)" to "阻尼拖动视野",
                                            "双指轻点 / 双指滑" to "右键 / 平滑滚轮",
                                            "双指捏合" to "锚点缩放 1.0–4.5×",
                                            "三指轻点 / 三指滑" to "中键 / 切窗口与桌面",
                                            "四指轻点 / 四指下滑" to "键盘 / 一键还原视野"
                                        )
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        cheats.forEach { (gesture, action) ->
                                            Row(modifier = Modifier.fillMaxWidth()) {
                                                Text(gesture, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.weight(1f))
                                                Text(action, fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.58f))
                                            }
                                        }
                                    }
                                }
                            }

                            OperationDrawerSubpage.SECURITY -> {
                                DrawerSubpageCard("被控端隐私与安全") {
                                    if (state.hostSupportsPrivacyScreen) {
                                        DrawerSwitchRow("隐私防窥黑屏", state.privacyScreenEnabled) {
                                            session.togglePrivacyScreen()
                                        }
                                    }
                                    DrawerSwitchRow("屏蔽被控端实体键鼠", state.localInputBlocked) { v ->
                                        session.setLocalInputBlocked(v)
                                    }
                                    DrawerActionButton(
                                        label = if (state.isMacHost) "立即锁定远端 Mac" else "立即锁定远端 Windows",
                                        containerColor = InterDeskOrange.copy(alpha = 0.22f),
                                        contentColor = InterDeskOrange
                                    ) {
                                        if (state.isMacHost) {
                                            session.sendKeyCombo(listOf(WindowsVirtualKey.CONTROL, WindowsVirtualKey.LEFT_WIN), 0x51u)
                                        } else {
                                            session.lockRemoteComputer()
                                        }
                                        onDismiss()
                                    }
                                }
                            }

                            OperationDrawerSubpage.TOOLS -> {
                                DrawerSubpageCard("文件传输与端口转发") {
                                    DrawerActionButton(
                                        label = "远端文件传输（浏览 / 上传 / 下载）",
                                        containerColor = DrawerActiveBlue.copy(alpha = 0.24f),
                                        contentColor = Color(0xFF60A5FA)
                                    ) {
                                        session.attachFileTransfer()
                                        onOpenFileTransfer()
                                    }
                                    DrawerActionButton(
                                        label = if (session.portForwardManager.isTunnelConnected.collectAsState().value) {
                                            "TCP 端口转发（隧道已连接）"
                                        } else "TCP 端口转发管理器",
                                        containerColor = Color(0xFF5856D6).copy(alpha = 0.28f),
                                        contentColor = Color.White
                                    ) {
                                        onOpenPortForward()
                                    }
                                }
                                DrawerSubpageCard("麦克风语音上行") {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        VoiceUplinkTargetMode.entries.forEach { mode ->
                                            DrawerChoiceChip(
                                                label = mode.displayName,
                                                selected = state.voiceUplinkTargetMode == mode,
                                                onClick = {
                                                    if (state.isVoiceUplinkActive) {
                                                        session.stopVoiceUplink(showToast = false)
                                                        session.toggleVoiceUplink(mode)
                                                    } else {
                                                        coordinator.preferences.update { it.copy(voiceUplinkTargetMode = mode) }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                    if (state.isVoiceUplinkActive) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = if (state.voiceUplinkMuted) "已静音" else state.voiceUplinkStatusText.ifBlank { "麦克风采集中" },
                                                    fontSize = 11.5.sp,
                                                    color = if (state.voiceUplinkMuted) InterDeskOrange else InterDeskGreen,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = "${(state.voiceUplinkLevel * 100).roundToInt()}%",
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = Color.White.copy(alpha = 0.65f)
                                                )
                                            }
                                            LinearProgressIndicator(
                                                progress = { state.voiceUplinkLevel.coerceIn(0f, 1f) },
                                                color = if (state.voiceUplinkMuted) InterDeskOrange else InterDeskGreen,
                                                trackColor = Color.White.copy(alpha = 0.14f),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(5.dp)
                                                    .clip(CircleShape)
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                        DrawerActionButton(
                                            label = if (state.isVoiceUplinkActive) "停止语音" else "开启麦克风",
                                            containerColor = (if (state.isVoiceUplinkActive) InterDeskRed else InterDeskGreen).copy(alpha = 0.24f),
                                            contentColor = if (state.isVoiceUplinkActive) InterDeskRed else InterDeskGreen,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            onRequestVoiceToggle()
                                        }
                                        if (state.isVoiceUplinkActive) {
                                            DrawerActionButton(
                                                label = if (state.voiceUplinkMuted) "取消静音" else "临时静音",
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                session.setVoiceUplinkMuted(!state.voiceUplinkMuted)
                                            }
                                        }
                                    }
                                }
                                DrawerSubpageCard("文本剪贴板同步") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(if (state.clipboardConnected) InterDeskGreen else InterDeskOrange)
                                        )
                                        Text(
                                            text = if (state.clipboardConnected) "剪贴板通道已连接" else "剪贴板通道未连接",
                                            fontSize = 12.sp,
                                            color = Color.White.copy(alpha = 0.80f),
                                            modifier = Modifier.weight(1f)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color.White.copy(alpha = 0.12f))
                                                .clickable { session.reconnectClipboardChannel() }
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Text("重连", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = Color(0xFF60A5FA))
                                        }
                                    }
                                    DrawerSwitchRow("自动双向同步剪贴板", prefs.autoSyncClipboard) { v ->
                                        coordinator.preferences.update { it.copy(autoSyncClipboard = v) }
                                        if (v) session.syncLocalClipboardIfChanged(showFeedback = false)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                        DrawerActionButton(
                                            label = "发送本机剪贴板",
                                            containerColor = DrawerActiveBlue.copy(alpha = 0.24f),
                                            contentColor = Color(0xFF60A5FA),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            session.sendLocalClipboardToRemote()
                                        }
                                        DrawerActionButton(
                                            label = "从远端拉取",
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            session.copyRemoteClipboardToLocal()
                                        }
                                    }
                                }
                                DrawerSubpageCard("快捷键与状态栏") {
                                    DrawerActionButton(
                                        label = "管理自定义快捷键",
                                        containerColor = DrawerActiveBlue.copy(alpha = 0.20f),
                                        contentColor = Color(0xFF60A5FA)
                                    ) {
                                        onOpenShortcutManager()
                                    }
                                    DrawerSwitchRow("展开左上角帧率与码率信息", showExpandedHud) { v ->
                                        onToggleExpandedHud(v)
                                    }
                                }
                            }

                            OperationDrawerSubpage.SYSTEM_ACTIONS -> {
                                DrawerSubpageCard(if (state.isMacHost) "macOS 系统快捷操作" else "Windows 系统快捷操作") {
                                    if (state.isMacHost) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            DrawerActionButton(
                                                label = "锁定屏幕 ⌃⌘Q",
                                                containerColor = Color(0xFF5856D6).copy(alpha = 0.28f),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                session.sendKeyCombo(listOf(WindowsVirtualKey.CONTROL, WindowsVirtualKey.LEFT_WIN), 0x51u)
                                                onDismiss()
                                            }
                                            DrawerActionButton(
                                                label = "聚焦搜索 ⌘Space",
                                                containerColor = DrawerActiveBlue.copy(alpha = 0.28f),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                session.sendKeyCombo(listOf(WindowsVirtualKey.LEFT_WIN), WindowsVirtualKey.SPACE)
                                                onDismiss()
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            DrawerActionButton(
                                                label = "调度中心 ⌃↑",
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                session.sendKeyCombo(listOf(WindowsVirtualKey.CONTROL), WindowsVirtualKey.UP)
                                                onDismiss()
                                            }
                                            DrawerActionButton(
                                                label = "强制退出 ⌥⌘Esc",
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                session.sendKeyCombo(listOf(WindowsVirtualKey.ALT, WindowsVirtualKey.LEFT_WIN), WindowsVirtualKey.ESCAPE)
                                                onDismiss()
                                            }
                                        }
                                    } else {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            DrawerActionButton(
                                                label = "Ctrl+Alt+Del",
                                                containerColor = DrawerActiveBlue.copy(alpha = 0.28f),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                session.sendCtrlAltDel()
                                                onDismiss()
                                            }
                                            DrawerActionButton(
                                                label = "任务管理器",
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                session.sendKeyCombo(listOf(WindowsVirtualKey.CONTROL, WindowsVirtualKey.SHIFT), WindowsVirtualKey.ESCAPE)
                                                onDismiss()
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            DrawerActionButton(
                                                label = "锁定电脑",
                                                containerColor = Color(0xFF5856D6).copy(alpha = 0.28f),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                session.lockRemoteComputer()
                                                onDismiss()
                                            }
                                            DrawerActionButton(
                                                label = "运行 (Win+R)",
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                session.sendKeyCombo(listOf(WindowsVirtualKey.LEFT_WIN), 0x52u)
                                                onDismiss()
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                        DrawerActionButton(
                                            label = "重启电脑",
                                            containerColor = InterDeskOrange.copy(alpha = 0.24f),
                                            contentColor = InterDeskOrange,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            pendingPowerConfirm = "restart"
                                        }
                                        DrawerActionButton(
                                            label = "关闭电脑",
                                            containerColor = InterDeskRed.copy(alpha = 0.24f),
                                            contentColor = InterDeskRed,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            pendingPowerConfirm = "shutdown"
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // =========================================================================
                // MAIN OPERATION DRAWER (1:1 match to iOS screenshot!)
                // =========================================================================
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp)
                        .padding(top = 12.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Live Telemetry Block: 已消耗流量 + 局域网直连 · UDP · 0.0 Mbps + 当前通路 + 对端地址 + Rust-FEC
                    Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF38BDF8)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapVert,
                                    contentDescription = null,
                                    tint = Color.Black,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "已消耗流量",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White.copy(alpha = 0.72f)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = state.formattedTotalTraffic,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            if (state.localInputBlocked) {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = InterDeskGreen,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Text(
                                text = state.routeBadge.detailLabel,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = routeColor,
                                maxLines = 1
                            )
                            Text(
                                text = " · ",
                                fontSize = 11.5.sp,
                                color = Color.White.copy(alpha = 0.35f)
                            )
                            Text(
                                text = String.format("%.1f Mbps", state.bandwidthMbps),
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color.White.copy(alpha = 0.70f),
                                maxLines = 1
                            )
                        }

                        if (state.routeDetail.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(routeColor)
                                )
                                Text(
                                    text = "当前通路：${state.routeDetail}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.White.copy(alpha = 0.56f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (peerAddress.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Language,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.50f),
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "对端地址：$peerAddress",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.White.copy(alpha = 0.60f),
                                    maxLines = 1
                                )
                            }
                        }

                        if (state.rustMediaFecActive || state.rustQuicActive) {
                            val rustTag = buildString {
                                if (state.rustMediaFecActive) append("Rust-FEC")
                                if (state.rustQuicActive) {
                                    if (isNotEmpty()) append(" | ")
                                    append("QUIC 低延迟通道")
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = rustTag,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF38BDF8).copy(alpha = 0.92f),
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    // 2. Horizontal Scrollable Rounded-Square Action Tiles (退出远控 / 旋转屏幕 / 仅观看 / 全屏窗口 / 远端声音 ...)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SquareQuickActionTile(
                            title = "退出远控",
                            icon = Icons.AutoMirrored.Rounded.ExitToApp,
                            active = false,
                            onClick = onDisconnect
                        )
                        SquareQuickActionTile(
                            title = "旋转屏幕",
                            icon = Icons.Rounded.ScreenRotation,
                            active = isLandscape,
                            onClick = {
                                val nextOri = if (isLandscape) {
                                    ScreenOrientationPreference.PORTRAIT
                                } else {
                                    ScreenOrientationPreference.LANDSCAPE
                                }
                                coordinator.preferences.update { it.copy(screenOrientation = nextOri) }
                            }
                        )
                        SquareQuickActionTile(
                            title = "仅观看",
                            icon = Icons.Rounded.Visibility,
                            active = isViewOnly,
                            onClick = {
                                val next = !isViewOnly
                                coordinator.setViewOnlySession(next)
                                session.showToast(if (next) "已开启仅观看模式" else "已恢复远控操作")
                            }
                        )
                        SquareQuickActionTile(
                            title = "全屏窗口",
                            icon = Icons.Rounded.OpenInFull,
                            active = prefs.videoFillMode == VideoFillMode.ASPECT_FILL,
                            onClick = {
                                val next = if (prefs.videoFillMode == VideoFillMode.ASPECT_FIT) {
                                    VideoFillMode.ASPECT_FILL
                                } else VideoFillMode.ASPECT_FIT
                                coordinator.preferences.update { it.copy(videoFillMode = next) }
                                if (next == VideoFillMode.ASPECT_FIT) {
                                    onResetZoom()
                                    session.showToast("已恢复完整画面显示")
                                } else {
                                    session.showToast("全屏窗口：可拖动画布浏览")
                                }
                            }
                        )
                        SquareQuickActionTile(
                            title = if (state.remoteAudioEnabled) "声音已开" else "远端声音",
                            icon = if (state.remoteAudioEnabled) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                            active = state.remoteAudioEnabled,
                            onClick = { session.toggleRemoteAudio() }
                        )
                        SquareQuickActionTile(
                            title = if (state.isVoiceUplinkActive) "关闭麦" else "语音通话",
                            icon = if (state.isVoiceUplinkActive) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                            active = state.isVoiceUplinkActive,
                            onClick = onRequestVoiceToggle
                        )
                        if (state.hostSupportsPrivacyScreen) {
                            SquareQuickActionTile(
                                title = if (state.privacyScreenEnabled) "黑屏已开" else "隐私黑屏",
                                icon = Icons.Rounded.VisibilityOff,
                                active = state.privacyScreenEnabled,
                                onClick = { session.togglePrivacyScreen() }
                            )
                        }
                        SquareQuickActionTile(
                            title = "刷新画面",
                            icon = Icons.Rounded.Refresh,
                            active = false,
                            onClick = {
                                onResetZoom()
                                session.requestKeyFrame()
                                session.showToast("已刷新关键帧并重置视野")
                            }
                        )
                        SquareQuickActionTile(
                            title = "文件传输",
                            icon = Icons.Rounded.FolderOpen,
                            active = false,
                            onClick = {
                                session.attachFileTransfer()
                                onOpenFileTransfer()
                            }
                        )
                        SquareQuickActionTile(
                            title = "端口转发",
                            icon = Icons.Rounded.Router,
                            active = session.portForwardManager.isTunnelConnected.collectAsState().value,
                            onClick = onOpenPortForward
                        )
                        SquareQuickActionTile(
                            title = "剪贴板",
                            icon = Icons.Rounded.ContentPaste,
                            active = false,
                            onClick = { subpage = OperationDrawerSubpage.TOOLS }
                        )
                    }

                    // 3. "操作" Section: 屏幕触控 / 鼠标指针 Segmented Card + 显示鼠标按键 Toggle
                    Text(
                        text = "操作",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.padding(top = 2.dp, start = 2.dp)
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(DrawerCardBg)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp)
                                .height(46.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF33353A))
                        ) {
                            DrawerModeSegmentTab(
                                title = "屏幕触控",
                                selected = prefs.touchInteractionMode == TouchInteractionMode.DIRECT_TOUCH,
                                onClick = {
                                    coordinator.preferences.update { it.copy(touchInteractionMode = TouchInteractionMode.DIRECT_TOUCH) }
                                    session.showToast("已切换为屏幕触控模式")
                                },
                                modifier = Modifier.weight(1f)
                            )
                            DrawerModeSegmentTab(
                                title = "鼠标指针",
                                selected = prefs.touchInteractionMode == TouchInteractionMode.TRACKPAD,
                                onClick = {
                                    coordinator.preferences.update { it.copy(touchInteractionMode = TouchInteractionMode.TRACKPAD) }
                                    session.showToast("已切换为鼠标指针模式")
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "显示鼠标按键",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White,
                                modifier = Modifier.weight(1f)
                            )
                            LiquidGlassSwitch(
                                checked = prefs.showVirtualMouseControls,
                                onCheckedChange = { v ->
                                    coordinator.preferences.update { it.copy(showVirtualMouseControls = v) }
                                },
                                surroundingColor = DrawerCardBg,
                                activeTrackColor = DrawerActiveBlue
                            )
                        }
                    }

                    // 4. Grouped Navigation Card (画质 / 屏幕 / 外设与触控 / 安全 / 工具)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(DrawerCardBg)
                    ) {
                        DrawerNavRow(
                            icon = Icons.Rounded.Image,
                            title = "画质",
                            subtitle = "${state.activeQualityPreset.shortLabel} · $shortCodec · ${state.activeTargetFps} FPS",
                            tint = Color.White
                        ) { subpage = OperationDrawerSubpage.QUALITY }
                        DrawerInsetDivider()
                        DrawerNavRow(
                            icon = Icons.Rounded.DesktopWindows,
                            title = "屏幕",
                            subtitle = screenSubtitle,
                            tint = Color.White
                        ) { subpage = OperationDrawerSubpage.SCREEN }
                        DrawerInsetDivider()
                        DrawerNavRow(
                            icon = Icons.Rounded.Mouse,
                            title = "外设与触控",
                            subtitle = String.format("%.2fx", prefs.trackpadSensitivity),
                            tint = Color.White
                        ) { subpage = OperationDrawerSubpage.PERIPHERALS }
                        DrawerInsetDivider()
                        DrawerNavRow(
                            icon = Icons.Rounded.Shield,
                            title = "安全",
                            subtitle = securitySubtitle,
                            tint = InterDeskOrange
                        ) { subpage = OperationDrawerSubpage.SECURITY }
                        DrawerInsetDivider()
                        DrawerNavRow(
                            icon = Icons.Rounded.Inventory2,
                            title = "工具",
                            subtitle = "剪贴板 · 语音 · 端口转发",
                            tint = Color.White
                        ) { subpage = OperationDrawerSubpage.TOOLS }
                    }

                    // 5. Standalone Bottom Card: 系统快捷操作
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(DrawerCardBg)
                    ) {
                        DrawerNavRow(
                            icon = Icons.Rounded.GridView,
                            title = "系统快捷操作",
                            subtitle = if (state.isMacHost) "锁屏 · 聚焦 · 电源" else "Ctrl+Alt+Del · 锁屏 · 电源",
                            tint = Color.White
                        ) { subpage = OperationDrawerSubpage.SYSTEM_ACTIONS }
                    }
                }
            }
        }
    }

    pendingPowerConfirm?.let { action ->
        val isShutdown = action == "shutdown"
        AlertDialog(
            onDismissRequest = { pendingPowerConfirm = null },
            containerColor = InterDeskSurface,
            title = { Text(if (isShutdown) "确认关闭远端电脑" else "确认重启远端电脑") },
            text = { Text(if (isShutdown) "关闭后当前远控连接将中断，确认执行关机吗？" else "重启期间远控连接将暂时断开，确认重启吗？") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = if (isShutdown) InterDeskRed else InterDeskOrange),
                    onClick = {
                        if (isShutdown) session.shutdownRemoteComputer() else session.restartRemoteComputer()
                        pendingPowerConfirm = null
                    }
                ) { Text("确认执行") }
            },
            dismissButton = { TextButton(onClick = { pendingPowerConfirm = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun SquareQuickActionTile(
    title: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(74.dp)
            .height(74.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) DrawerActiveBlue else DrawerTileBg)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = Color.White,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = title,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White,
            maxLines = 1
        )
    }
}

@Composable
private fun DrawerModeSegmentTab(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) DrawerActiveBlue else Color.Transparent)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.72f)
        )
        Spacer(modifier = Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .width(14.dp)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(if (selected) Color.White else Color.Transparent)
        )
    }
}

@Composable
private fun DrawerNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            color = tint
        )
        Spacer(modifier = Modifier.weight(1f))
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = Color.White.copy(alpha = 0.56f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.45f),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun DrawerInsetDivider() {
    HorizontalDivider(
        color = Color.White.copy(alpha = 0.10f),
        thickness = 0.6.dp,
        modifier = Modifier.padding(start = 46.dp)
    )
}

@Composable
private fun DrawerSubpageCard(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DrawerCardBg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(alpha = 0.65f)
        )
        content()
    }
}

@Composable
private fun DrawerChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentText: Color = Color.White
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) DrawerActiveBlue else Color.White.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else accentText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DrawerSwitchRow(
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                color = Color.White
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = Color(0xFF38BDF8)
                )
            }
        }
        LiquidGlassSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            surroundingColor = DrawerCardBg,
            activeTrackColor = DrawerActiveBlue
        )
    }
}

@Composable
private fun DrawerActionButton(
    label: String,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.White.copy(alpha = 0.12f),
    contentColor: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileTransferSheet(
    client: RemoteFileTransferClient,
    onDismiss: () -> Unit
) {
    val currentPath by client.currentPath.collectAsState()
    val items by client.items.collectAsState()
    val quickPaths by client.quickPaths.collectAsState()
    val isLoading by client.isLoading.collectAsState()
    val error by client.error.collectAsState()
    val tasks by client.tasks.collectAsState()

    val pickUploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) client.uploadUri(uri)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = InterDeskSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (currentPath.isNotEmpty()) {
                    IconButton(onClick = { client.navigateUp() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "上级目录")
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("远端文件传输", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = currentPath.ifEmpty { "此电脑 / 驱动器" },
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = InterDeskTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { client.navigateTo(currentPath) }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
                }
                Button(
                    enabled = currentPath.isNotBlank(),
                    onClick = { pickUploadLauncher.launch(arrayOf("*/*")) }
                ) {
                    Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("上传", fontSize = 12.sp)
                }
            }

            if (quickPaths.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = currentPath.isEmpty(),
                        onClick = { client.navigateTo("") },
                        label = { Text("驱动器", fontSize = 11.sp) }
                    )
                    quickPaths.forEach { qp ->
                        FilterChip(
                            selected = currentPath.equals(qp.path, ignoreCase = true),
                            onClick = { client.navigateTo(qp.path) },
                            label = { Text(qp.displayName, fontSize = 11.sp) }
                        )
                    }
                }
            }

            error?.let { Text(it, fontSize = 12.sp, color = InterDeskRed) }

            // Active transfers summary
            if (tasks.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    tasks.take(3).forEach { task ->
                        Card(
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(containerColor = InterDeskSurfaceElevated)
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "[${task.direction.label}] ${task.fileName}",
                                        fontSize = 12.sp,
                                        color = InterDeskTextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    val statusText = when (val st = task.state) {
                                        FileTransferTaskState.Queued -> "等待中"
                                        FileTransferTaskState.Transferring -> "${(task.progress * 100).roundToInt()}%"
                                        FileTransferTaskState.Completed -> "已完成"
                                        FileTransferTaskState.Cancelled -> "已取消"
                                        is FileTransferTaskState.Failed -> st.reason
                                    }
                                    Text(
                                        text = statusText,
                                        fontSize = 11.sp,
                                        color = when (task.state) {
                                            FileTransferTaskState.Completed -> InterDeskGreen
                                            is FileTransferTaskState.Failed -> InterDeskRed
                                            else -> InterDeskAccent
                                        }
                                    )
                                    if (task.state is FileTransferTaskState.Transferring) {
                                        IconButton(onClick = { client.cancelTask(task.id) }, modifier = Modifier.size(24.dp)) {
                                            Icon(Icons.Rounded.Cancel, contentDescription = "取消", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                                if (task.state is FileTransferTaskState.Transferring) {
                                    LinearProgressIndicator(
                                        progress = { task.progress },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isLoading) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = InterDeskAccent)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(items, key = { it.id }) { item ->
                        Surface(
                            color = InterDeskSurfaceElevated.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (item.isFolder) {
                                        client.navigateTo(joinRemoteBrowserPath(currentPath, item.fileName))
                                    } else {
                                        client.downloadFile(item)
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (item.isFolder) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                                    contentDescription = null,
                                    tint = if (item.isFolder) InterDeskOrange else InterDeskAccent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.fileName,
                                        fontSize = 13.sp,
                                        color = InterDeskTextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (item.isFolder) item.modifiedDate else "${formatByteSize(item.fileSize)} · ${item.modifiedDate}",
                                        fontSize = 11.sp,
                                        color = InterDeskTextSecondary
                                    )
                                }
                                if (!item.isFolder) {
                                    IconButton(onClick = { client.downloadFile(item) }) {
                                        Icon(Icons.Rounded.Download, contentDescription = "下载", tint = InterDeskAccent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortForwardSheet(
    manager: PortForwardClientManager,
    onDismiss: () -> Unit
) {
    val rules by manager.ruleStates.collectAsState()
    val tunnelConnected by manager.isTunnelConnected.collectAsState()
    var showAddDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = InterDeskSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.75f)
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("TCP 端口转发", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (tunnelConnected) "多路复用隧道已连接" else "开启任意规则后自动建立隧道",
                        fontSize = 12.sp,
                        color = if (tunnelConnected) InterDeskGreen else InterDeskTextSecondary
                    )
                }
                Button(onClick = { showAddDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("新增规则", fontSize = 12.sp)
                }
            }

            if (rules.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text("尚未配置端口转发规则，可映射远端服务到本机 127.0.0.1。", fontSize = 13.sp, color = InterDeskTextSecondary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(rules, key = { it.rule.id }) { item ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = InterDeskSurfaceElevated)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.rule.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = InterDeskTextPrimary)
                                    Text(
                                        text = "127.0.0.1:${item.rule.localPort} → ${item.rule.remoteHost}:${item.rule.remotePort}",
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = InterDeskAccent
                                    )
                                    Text(
                                        text = "${item.statusText} · 连接 ${item.activeConnections} · ↑${formatByteSize(item.bytesSent)} ↓${formatByteSize(item.bytesReceived)}",
                                        fontSize = 11.sp,
                                        color = if (item.lastError.isNotEmpty()) InterDeskRed else InterDeskTextSecondary
                                    )
                                }
                                LiquidGlassSwitch(
                                    checked = item.rule.enabled,
                                    onCheckedChange = { manager.setRuleEnabled(item.rule.id, it) },
                                    surroundingColor = InterDeskSurfaceElevated
                                )
                                IconButton(onClick = { manager.removeRule(item.rule.id) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = InterDeskRed.copy(alpha = 0.85f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var localPort by remember { mutableStateOf("8080") }
        var remoteHost by remember { mutableStateOf("127.0.0.1") }
        var remotePort by remember { mutableStateOf("8080") }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = InterDeskSurface,
            title = { Text("新增端口转发规则") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("规则名称（选填）") }, singleLine = true)
                    OutlinedTextField(
                        value = localPort,
                        onValueChange = { localPort = it.filter { c -> c.isDigit() }.take(5) },
                        label = { Text("本机监听端口 (127.0.0.1)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(value = remoteHost, onValueChange = { remoteHost = it }, label = { Text("远端目标主机") }, singleLine = true)
                    OutlinedTextField(
                        value = remotePort,
                        onValueChange = { remotePort = it.filter { c -> c.isDigit() }.take(5) },
                        label = { Text("远端目标端口") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    err?.let { Text(it, fontSize = 12.sp, color = InterDeskRed) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val res = manager.addRule(
                        name = name,
                        localPort = localPort.toIntOrNull() ?: 0,
                        remoteHost = remoteHost,
                        remotePort = remotePort.toIntOrNull() ?: 0
                    )
                    if (res != null) err = res else showAddDialog = false
                }) { Text("添加") }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun DrawerSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(label, fontSize = 12.sp, color = InterDeskTextPrimary, modifier = Modifier.weight(1f))
            Text(valueText, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = InterDeskAccent)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

private fun joinRemoteBrowserPath(base: String, name: String): String {
    if (base.isEmpty()) return name
    val sep = if (base.contains('\\') || (base.length >= 2 && base[1] == ':')) '\\' else '/'
    return if (base.endsWith(sep)) "$base$name" else "$base$sep$name"
}

private fun formatByteSize(bytes: Long): String {
    val b = bytes.toDouble()
    return when {
        b < 1024 -> "$bytes B"
        b < 1024 * 1024 -> String.format("%.1f KB", b / 1024.0)
        b < 1024 * 1024 * 1024 -> String.format("%.1f MB", b / (1024.0 * 1024.0))
        else -> String.format("%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
    }
}
