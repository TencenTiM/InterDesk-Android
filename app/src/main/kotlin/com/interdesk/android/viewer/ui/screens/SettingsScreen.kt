package com.interdesk.android.viewer.ui.screens

import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.AppCoordinator
import com.interdesk.android.viewer.BuildConfig
import com.interdesk.android.viewer.media.AndroidDeviceCapabilities
import com.interdesk.android.viewer.transport.AndroidDiagnosticSkillExporter
import com.interdesk.android.viewer.transport.AppAppearanceMode
import com.interdesk.android.viewer.transport.AppUpdateState
import com.interdesk.android.viewer.transport.ScreenOrientationPreference
import com.interdesk.android.viewer.transport.TouchInteractionMode
import com.interdesk.android.viewer.transport.VideoFillMode
import com.interdesk.android.viewer.transport.VideoQualityPreset
import com.interdesk.android.viewer.transport.VideoTransportMode
import com.interdesk.android.viewer.transport.WanRegistryConnectionState
import com.interdesk.android.viewer.ui.components.LiquidGlassMenuOption
import com.interdesk.android.viewer.ui.components.LiquidGlassSegmentedControl
import com.interdesk.android.viewer.ui.components.LiquidGlassSwitch
import com.interdesk.android.viewer.ui.components.LocalLiquidGlassMenuController
import com.interdesk.android.viewer.ui.theme.InterDeskAccent
import com.interdesk.android.viewer.ui.theme.InterDeskBg
import com.interdesk.android.viewer.ui.theme.InterDeskGreen
import com.interdesk.android.viewer.ui.theme.InterDeskOrange
import com.interdesk.android.viewer.ui.theme.InterDeskRed
import com.interdesk.android.viewer.ui.theme.InterDeskSurface
import com.interdesk.android.viewer.ui.theme.InterDeskSurfaceElevated
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import com.interdesk.android.viewer.ui.theme.InterDeskTextSecondary
import com.interdesk.android.viewer.ui.theme.LocalInterDeskColors
import com.interdesk.android.viewer.ui.theme.bouncyPressScale
import com.interdesk.android.viewer.ui.theme.pushPopTransition
import com.interdesk.protocol.VideoDecoderMode
import com.interdesk.rustcore.InterDeskCore
import kotlin.math.roundToInt

private enum class SettingsPickerSheet {
    DISPLAY_ORIENTATION,
    SENSITIVITY_AND_ADVANCED,
    TRUSTED_DEVICES
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(coordinator: AppCoordinator) {
    val showCloudPage by coordinator.showCloudAccountPage.collectAsState()

    AnimatedContent(
        targetState = showCloudPage,
        transitionSpec = { pushPopTransition(isForward = targetState) },
        label = "settingsToCloud"
    ) { inCloud ->
        if (inCloud) {
            CloudAccountScreen(
                coordinator = coordinator,
                onBack = { coordinator.closeCloudAccount() }
            )
        } else {
            SettingsMainContent(coordinator)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsMainContent(coordinator: AppCoordinator) {
    val prefs by coordinator.preferences.state.collectAsState()
    val cloudSession by coordinator.cloudAccount.session.collectAsState()
    val boundDevices by coordinator.cloudAccount.boundDevices.collectAsState()
    val wanState by coordinator.wanRegistry.state.collectAsState()
    val wanOnlineDevices by coordinator.wanRegistry.onlineDevices.collectAsState()
    val trustedDevices by coordinator.trustStore.trustedDevices.collectAsState()
    val updateState by coordinator.updater.state.collectAsState()
    val accountCardInteraction = remember { MutableInteractionSource() }

    var activeSheet by remember { mutableStateOf<SettingsPickerSheet?>(null) }
    var showClearPwdConfirm by remember { mutableStateOf(false) }

    val localIdentity = remember { coordinator.trustStore.localDeviceIdentityCertificate() }
    val context = LocalContext.current
    val deviceCaps = remember(context) { AndroidDeviceCapabilities.probe(context) }
    var isExportingSkill by remember { mutableStateOf(false) }
    val ffiAvailable = remember { InterDeskCore.isFfiAvailable }
    val isDark = LocalInterDeskColors.current.isDark
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
    val menuController = LocalLiquidGlassMenuController.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterDeskBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text(
            text = "设置",
            fontSize = 31.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
            color = InterDeskTextPrimary,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp)
        )

        // 1. Account Entry Card (aligned with iOS SettingsCloudAccountEntryRow, no avatar letter)
        val indigoAccent = Color(0xFF5856D6)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .bouncyPressScale(accountCardInteraction, pressedScale = 0.97f)
                .clip(RoundedCornerShape(22.dp))
                .clickable(
                    interactionSource = accountCardInteraction,
                    indication = androidx.compose.material3.ripple(),
                    onClick = { coordinator.openCloudAccount() }
                ),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(0.7.dp, cardBorder),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            val activeUser = cloudSession?.user
            val signedIn = activeUser != null
            val controllableCount = remember(boundDevices, localIdentity.deviceId) {
                boundDevices.count { !it.deviceId.equals(localIdentity.deviceId, ignoreCase = true) }
            }
            val (badgeText, badgeColor) = when {
                !signedIn -> "未登录" to InterDeskTextSecondary
                wanState is WanRegistryConnectionState.Online -> {
                    val count = maxOf(controllableCount, wanOnlineDevices.size)
                    (if (count > 0) "已在线 · $count 台" else "已在线") to InterDeskGreen
                }
                wanState is WanRegistryConnectionState.Connecting -> "同步外网中…" to InterDeskAccent
                wanState is WanRegistryConnectionState.Failed -> "外网重试中" to InterDeskOrange
                else -> "已登录" to InterDeskGreen
            }
            val subtitle = if (activeUser != null) {
                val nameLabel = if (activeUser.effectiveDisplayName.equals(activeUser.username, ignoreCase = true)) {
                    activeUser.effectiveDisplayName
                } else {
                    "${activeUser.effectiveDisplayName} (@${activeUser.username})"
                }
                "$nameLabel · 名下 ${boundDevices.size} 台设备"
            } else {
                "登录后自动配置外网穿透并同步名下设备"
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(indigoAccent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AccountCircle,
                        contentDescription = null,
                        tint = indigoAccent,
                        modifier = Modifier.size(25.dp)
                    )
                    if (signedIn) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .offset(x = 5.dp, y = (-5).dp)
                                .size(13.dp)
                                .clip(CircleShape)
                                .background(InterDeskSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = indigoAccent,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = "云端账号",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = InterDeskTextPrimary
                        )
                        Surface(
                            color = badgeColor.copy(alpha = 0.16f),
                            shape = CircleShape
                        ) {
                            Text(
                                text = badgeText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = subtitle,
                        fontSize = 12.5.sp,
                        color = if (signedIn) indigoAccent else InterDeskTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = InterDeskTextSecondary.copy(alpha = 0.45f),
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        // 2. Appearance & Theme (Exact iOS 26.5 Segmented Control: 跟随系统 | 浅色 | 暗色)
        SettingsGroup(title = "外观与主题") {
            LiquidGlassSegmentedControl(
                options = listOf("跟随系统", "浅色", "暗色"),
                selectedIndex = AppAppearanceMode.entries.indexOf(prefs.appearanceMode).coerceAtLeast(0),
                onSelect = { idx ->
                    AppAppearanceMode.entries.getOrNull(idx)?.let { mode ->
                        coordinator.preferences.update { it.copy(appearanceMode = mode) }
                    }
                },
                surroundingColor = InterDeskSurface,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }

        // 3. Display & Transport (iOS 26 Anchored Liquid Glass Popover Menus for pickers)
        SettingsGroup(title = "画面与传输") {
            SettingsPickerRow(
                title = "默认画质",
                value = prefs.defaultQualityPreset.displayName,
                onOpenMenu = { bounds ->
                    menuController?.show(
                        anchorBoundsInRoot = bounds,
                        options = VideoQualityPreset.entries.map { preset ->
                            LiquidGlassMenuOption(
                                label = preset.displayName,
                                selected = prefs.defaultQualityPreset == preset,
                                onClick = { coordinator.preferences.update { it.copy(defaultQualityPreset = preset) } }
                            )
                        }
                    )
                }
            )
            SettingsDivider()
            SettingsPickerRow(
                title = "视频编码",
                value = decoderShortLabel(prefs.defaultDecoderMode),
                onOpenMenu = { bounds ->
                    val modes = listOf(
                        VideoDecoderMode.H264_HARDWARE,
                        VideoDecoderMode.H265_HARDWARE,
                        VideoDecoderMode.AUTO_OR_JPEG
                    )
                    menuController?.show(
                        anchorBoundsInRoot = bounds,
                        options = modes.map { mode ->
                            LiquidGlassMenuOption(
                                label = decoderShortLabel(mode),
                                selected = prefs.defaultDecoderMode == mode,
                                onClick = { coordinator.preferences.update { it.copy(defaultDecoderMode = mode) } }
                            )
                        }
                    )
                }
            )
            SettingsDivider()
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsSwitchRow(
                    title = "AV1 硬件解码优先",
                    checked = prefs.av1HardwareDecodeEnabled && deviceCaps.av1HardwareDecode,
                    onCheckedChange = { v ->
                        if (deviceCaps.av1HardwareDecode) {
                            coordinator.preferences.update { it.copy(av1HardwareDecodeEnabled = v) }
                        } else {
                            Toast.makeText(context, "当前设备不支持 AV1 硬件解码，将自动使用 HEVC / H.264", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                Text(
                    text = if (deviceCaps.av1HardwareDecode) {
                        "已检测到硬解器 ${deviceCaps.av1DecoderName}，支持 AV1 的被控端可省约 15%~20% 带宽"
                    } else {
                        "当前设备无 AV1 硬解器，将自动无感使用 HEVC / H.264"
                    },
                    fontSize = 11.5.sp,
                    color = InterDeskTextSecondary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                )
            }
            SettingsDivider()
            SettingsPickerRow(
                title = "目标帧率",
                value = "${prefs.defaultTargetFps} FPS",
                onOpenMenu = { bounds ->
                    menuController?.show(
                        anchorBoundsInRoot = bounds,
                        options = listOf(30, 60, 90, 120).map { fps ->
                            LiquidGlassMenuOption(
                                label = "$fps FPS",
                                selected = prefs.defaultTargetFps == fps,
                                onClick = { coordinator.preferences.update { it.copy(defaultTargetFps = fps) } }
                            )
                        }
                    )
                }
            )
            SettingsDivider()
            SettingsPickerRow(
                title = "局域网传输",
                value = prefs.defaultTransportMode.displayName,
                onOpenMenu = { bounds ->
                    menuController?.show(
                        anchorBoundsInRoot = bounds,
                        options = VideoTransportMode.entries.map { tm ->
                            LiquidGlassMenuOption(
                                label = tm.displayName,
                                selected = prefs.defaultTransportMode == tm,
                                onClick = { coordinator.preferences.update { it.copy(defaultTransportMode = tm) } }
                            )
                        }
                    )
                }
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = "QUIC 低延迟通道",
                checked = prefs.rustQuicEnabled,
                onCheckedChange = { v -> coordinator.preferences.update { it.copy(rustQuicEnabled = v) } }
            )
        }

        // 4. Controls & Audio
        SettingsGroup(title = "操控与声音") {
            SettingsPickerRow(
                title = "默认触控模式",
                value = prefs.touchInteractionMode.displayName,
                onOpenMenu = { bounds ->
                    menuController?.show(
                        anchorBoundsInRoot = bounds,
                        options = TouchInteractionMode.entries.map { mode ->
                            LiquidGlassMenuOption(
                                label = mode.displayName,
                                selected = prefs.touchInteractionMode == mode,
                                onClick = { coordinator.preferences.update { it.copy(touchInteractionMode = mode) } }
                            )
                        }
                    )
                }
            )
            SettingsDivider()
            SettingsValueRow("画面比例与方向", "${prefs.videoFillMode.displayName} · ${prefs.screenOrientation.displayName}") {
                activeSheet = SettingsPickerSheet.DISPLAY_ORIENTATION
            }
            SettingsDivider()
            SettingsValueRow(
                "指针、灵敏度与手势",
                "${(prefs.cursorScale * 100).roundToInt()}% · ${String.format("%.1fx", prefs.trackpadSensitivity)}"
            ) {
                activeSheet = SettingsPickerSheet.SENSITIVITY_AND_ADVANCED
            }
            SettingsDivider()
            SettingsSwitchRow(
                title = "悬浮鼠标辅助键",
                checked = prefs.showVirtualMouseControls,
                onCheckedChange = { v -> coordinator.preferences.update { it.copy(showVirtualMouseControls = v) } }
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = "默认开启远端声音",
                checked = prefs.remoteAudioEnabled,
                onCheckedChange = { v -> coordinator.preferences.update { it.copy(remoteAudioEnabled = v) } }
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = "物理手柄透传",
                checked = prefs.gamepadPassthroughEnabled,
                onCheckedChange = { v -> coordinator.preferences.update { it.copy(gamepadPassthroughEnabled = v) } }
            )
        }

        // 4. Security
        SettingsGroup(title = "安全") {
            SettingsValueRow("已信任主机", "${trustedDevices.size} 台") {
                activeSheet = SettingsPickerSheet.TRUSTED_DEVICES
            }
            SettingsDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showClearPwdConfirm = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "清除已保存的连接密码",
                    fontSize = 14.sp,
                    color = InterDeskRed,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 5. About & GitHub Releases Update
        SettingsGroup(title = "关于与更新") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { coordinator.updater.openDialogIfUpdateReady() }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "检查更新",
                    fontSize = 14.sp,
                    color = InterDeskTextPrimary,
                    modifier = Modifier.weight(1f)
                )
                when (val us = updateState) {
                    is AppUpdateState.Checking -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.8.dp,
                            color = InterDeskAccent
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("检查中…", fontSize = 13.sp, color = InterDeskTextSecondary)
                    }
                    is AppUpdateState.UpdateAvailable -> {
                        Surface(
                            color = InterDeskAccent.copy(alpha = 0.14f),
                            shape = CircleShape
                        ) {
                            Text(
                                text = "发现 ${us.release.tagName}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = InterDeskAccent,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }
                    is AppUpdateState.Downloading -> {
                        val pct = if (us.progress >= 0f) "${(us.progress * 100f).roundToInt()}%" else ""
                        Text(
                            text = "下载中 $pct".trim(),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = InterDeskAccent
                        )
                    }
                    is AppUpdateState.ReadyToInstall, is AppUpdateState.PermissionRequired -> {
                        Surface(
                            color = InterDeskGreen.copy(alpha = 0.14f),
                            shape = CircleShape
                        ) {
                            Text(
                                text = "点击安装更新",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = InterDeskGreen,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }
                    is AppUpdateState.UpToDate -> {
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} · 已是最新",
                            fontSize = 13.sp,
                            color = InterDeskGreen
                        )
                    }
                    else -> {
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            fontSize = 13.5.sp,
                            color = InterDeskTextSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = InterDeskTextSecondary.copy(alpha = 0.65f),
                    modifier = Modifier.size(18.dp)
                )
            }
            SettingsDivider()
            SettingsSwitchRow(
                title = "启动时自动检查更新",
                checked = prefs.autoCheckUpdates,
                onCheckedChange = { v -> coordinator.preferences.update { it.copy(autoCheckUpdates = v) } }
            )
            SettingsDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("本机硬件解码能力", fontSize = 14.sp, color = InterDeskTextPrimary)
                    Text(
                        text = "${deviceCaps.maxRefreshRateHz}Hz · MediaCodec (${deviceCaps.supportedHardwareDecodeSummary})",
                        fontSize = 12.sp,
                        color = InterDeskTextSecondary
                    )
                }
            }
            SettingsDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isExportingSkill) {
                        isExportingSkill = true
                        Thread {
                            val result = runCatching {
                                AndroidDiagnosticSkillExporter.exportDiagnosticSkillZip(context, coordinator)
                            }
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                isExportingSkill = false
                                result.onSuccess { zipFile ->
                                    val uri = FileProvider.getUriForFile(
                                        context,
                                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                                        zipFile
                                    )
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/zip"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_SUBJECT, zipFile.name)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "导出脱敏诊断 Skill 包"))
                                }.onFailure { err ->
                                    Toast.makeText(context, "导出失败：${err.message}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }.start()
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isExportingSkill) "正在打包脱敏诊断 Skill…" else "一键导出脱敏诊断 Skill 包 (.zip)",
                    fontSize = 14.sp,
                    color = InterDeskAccent,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = InterDeskTextSecondary.copy(alpha = 0.65f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Minimal Footer
        Text(
            text = "ArcDeck v${BuildConfig.VERSION_NAME} · ${Build.MODEL} · ${if (ffiAvailable) "Rust Core v${InterDeskCore.protocolVersion}" else "TLS/UDP"} · ID ${localIdentity.deviceId.take(8)}",
            fontSize = 11.sp,
            color = InterDeskTextSecondary.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
        )

        Spacer(modifier = Modifier.navigationBarsPadding().height(92.dp))
    }

    // Sub-sheets for clean option selection
    val sheet = activeSheet
    if (sheet != null) {
        ModalBottomSheet(
            onDismissRequest = { activeSheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = InterDeskSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (sheet) {
                    SettingsPickerSheet.DISPLAY_ORIENTATION -> {
                        SheetTitle("画面比例")
                        VideoFillMode.entries.forEach { fm ->
                            OptionRow(fm.displayName, prefs.videoFillMode == fm) {
                                coordinator.preferences.update { it.copy(videoFillMode = fm) }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        SheetTitle("远控屏幕方向")
                        ScreenOrientationPreference.entries.forEach { ori ->
                            OptionRow(ori.displayName, prefs.screenOrientation == ori) {
                                coordinator.preferences.update { it.copy(screenOrientation = ori) }
                            }
                        }
                    }

                    SettingsPickerSheet.SENSITIVITY_AND_ADVANCED -> {
                        SheetTitle("指针、灵敏度与手势")
                        SliderSetting(
                            label = "触控板灵敏度",
                            valueText = String.format("%.2fx", prefs.trackpadSensitivity),
                            value = prefs.trackpadSensitivity,
                            range = 0.6f..2.5f
                        ) { v -> coordinator.preferences.update { it.copy(trackpadSensitivity = v) } }

                        SliderSetting(
                            label = "指针大小",
                            valueText = "${(prefs.cursorScale * 100).roundToInt()}%",
                            value = prefs.cursorScale,
                            range = 0.45f..1.6f
                        ) { v -> coordinator.preferences.update { it.copy(cursorScale = v) } }

                        SliderSetting(
                            label = "滚轮速度",
                            valueText = "${prefs.mouseWheelSpeedPercent}%",
                            value = prefs.mouseWheelSpeedPercent.toFloat(),
                            range = 50f..200f
                        ) { v -> coordinator.preferences.update { it.copy(mouseWheelSpeedPercent = v.roundToInt()) } }

                        HorizontalDivider(color = InterDeskSurfaceElevated)
                        SettingsSwitchRow(
                            title = "触觉反馈震动",
                            checked = prefs.hapticFeedbackEnabled,
                            horizontalPadding = 0
                        ) { v -> coordinator.preferences.update { it.copy(hapticFeedbackEnabled = v) } }
                        SettingsSwitchRow(
                            title = "自然滚动方向",
                            checked = prefs.naturalScrollDirection,
                            horizontalPadding = 0
                        ) { v -> coordinator.preferences.update { it.copy(naturalScrollDirection = v) } }
                        SettingsSwitchRow(
                            title = "macOS 主机 Ctrl 映射为 Command",
                            checked = prefs.macHostMapsControlToCommand,
                            horizontalPadding = 0
                        ) { v -> coordinator.preferences.update { it.copy(macHostMapsControlToCommand = v) } }
                    }

                    SettingsPickerSheet.TRUSTED_DEVICES -> {
                        SheetTitle("已信任主机 (${trustedDevices.size})")
                        if (trustedDevices.isEmpty()) {
                            Text(
                                text = "首次连接主机时将自动记录其安全证书指纹。",
                                fontSize = 13.sp,
                                color = InterDeskTextSecondary,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        } else {
                            trustedDevices.forEach { rec ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rec.deviceName, fontSize = 14.sp, color = InterDeskTextPrimary)
                                        Text(
                                            text = rec.formattedFingerprint.take(28) + "…",
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = InterDeskTextSecondary
                                        )
                                    }
                                    IconButton(onClick = { coordinator.trustStore.removeTrustedDevice(rec.deviceId) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "移除", tint = InterDeskRed)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearPwdConfirm) {
        AlertDialog(
            onDismissRequest = { showClearPwdConfirm = false },
            containerColor = InterDeskSurface,
            title = { Text("清除已保存密码") },
            text = { Text("将清除本地保存的所有远端设备连接密码，下次连接时需重新输入。") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = InterDeskRed),
                    onClick = {
                        coordinator.trustStore.clearAllSavedPasswords()
                        showClearPwdConfirm = false
                    }
                ) { Text("确认清除") }
            },
            dismissButton = { TextButton(onClick = { showClearPwdConfirm = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable () -> Unit
) {
    val isDark = LocalInterDeskColors.current.isDark
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = InterDeskTextSecondary,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(0.7.dp, cardBorder),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsPickerRow(
    title: String,
    value: String,
    onOpenMenu: (Rect) -> Unit
) {
    var pickerBounds by remember { mutableStateOf(Rect.Zero) }
    val pickerInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            color = InterDeskTextPrimary,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
        )
        Row(
            modifier = Modifier
                .onGloballyPositioned { pickerBounds = it.boundsInRoot() }
                .bouncyPressScale(pickerInteraction, pressedScale = 0.94f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = pickerInteraction,
                    indication = androidx.compose.material3.ripple(),
                    onClick = { onOpenMenu(pickerBounds) }
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value,
                fontSize = 13.5.sp,
                color = InterDeskTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.UnfoldMore,
                contentDescription = null,
                tint = InterDeskTextSecondary.copy(alpha = 0.65f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun SettingsValueRow(
    title: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, fontSize = 14.sp, color = InterDeskTextPrimary, modifier = Modifier.weight(1f))
        Text(
            text = value,
            fontSize = 13.5.sp,
            color = InterDeskTextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = InterDeskTextSecondary.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    horizontalPadding: Int = 16,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, fontSize = 14.sp, color = InterDeskTextPrimary, modifier = Modifier.weight(1f))
        LiquidGlassSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            surroundingColor = InterDeskSurface
        )
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        color = InterDeskSurfaceElevated.copy(alpha = 0.8f),
        thickness = 0.6.dp,
        modifier = Modifier.padding(horizontal = 16.dp)
    )
}

@Composable
private fun SheetTitle(text: String) {
    Text(
        text = text,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        color = InterDeskTextPrimary,
        modifier = Modifier.padding(bottom = 4.dp)
    )
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) InterDeskAccent.copy(alpha = 0.14f) else Color.Transparent,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                fontSize = 14.sp,
                color = if (selected) InterDeskAccent else InterDeskTextPrimary,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = InterDeskAccent, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun SliderSetting(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(label, fontSize = 13.sp, color = InterDeskTextPrimary, modifier = Modifier.weight(1f))
            Text(valueText, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = InterDeskAccent)
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
    }
}

private fun decoderShortLabel(mode: VideoDecoderMode): String = when (mode) {
    VideoDecoderMode.H264_HARDWARE -> "H.264 硬解"
    VideoDecoderMode.H265_HARDWARE -> "H.265 硬解"
    VideoDecoderMode.H264_SOFTWARE -> "H.264 软编"
    VideoDecoderMode.AUTO_OR_JPEG -> "自动"
}
