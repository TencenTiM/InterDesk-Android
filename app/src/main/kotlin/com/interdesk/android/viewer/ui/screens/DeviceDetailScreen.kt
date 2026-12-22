package com.interdesk.android.viewer.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RemoveCircle
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.AppCoordinator
import com.interdesk.android.viewer.UnifiedDeviceItem
import com.interdesk.android.viewer.transport.HostRouteKind
import com.interdesk.android.viewer.ui.theme.InterDeskAccent
import com.interdesk.android.viewer.ui.theme.InterDeskBg
import com.interdesk.android.viewer.ui.theme.InterDeskGreen
import com.interdesk.android.viewer.ui.theme.InterDeskRed
import com.interdesk.android.viewer.ui.theme.InterDeskSurface
import com.interdesk.android.viewer.ui.theme.InterDeskSurfaceElevated
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import com.interdesk.android.viewer.ui.theme.InterDeskTextSecondary
import com.interdesk.android.viewer.ui.theme.bouncyPressScale
import com.interdesk.android.viewer.ui.theme.pushPopTransition
import com.interdesk.protocol.RemoteAppEntry
import kotlinx.coroutines.launch

/**
 * Displays the device's cached Windows/macOS desktop wallpaper, or a procedural
 * OS wallpaper (Windows 11 Bloom / Server 2025 Wave / Win10 / macOS).
 */
@Composable
fun OsWallpaperPreview(
    wallpaper: Bitmap?,
    osTag: String,
    deviceName: String,
    isOnline: Boolean,
    modifier: Modifier = Modifier
) {
    val lower = remember(osTag, deviceName) { "$osTag $deviceName".lowercase() }

    Box(modifier = modifier.clip(RoundedCornerShape(0.dp))) {
        if (wallpaper != null) {
            Image(
                bitmap = wallpaper.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = if (isOnline) 1f else 0.65f,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val alphaMul = if (isOnline) 1f else 0.6f

                when {
                    lower.contains("android") || lower.contains("ios") ||
                        lower.contains("iphone") || lower.contains("ipad") ||
                        lower.contains("sm-") || lower.contains("pixel") -> {
                        val bgTop = if (isOnline) Color(0xFFD6E6FB) else Color(0xFFD4DBE5)
                        val bgBot = if (isOnline) Color(0xFF9AC2F6) else Color(0xFFB5C0CF)
                        drawRect(
                            brush = Brush.linearGradient(
                                listOf(bgTop, bgBot),
                                start = Offset.Zero,
                                end = Offset(w, h)
                            )
                        )
                        val ring1 = if (isOnline) listOf(Color(0xFF2188FF), Color(0xFF0055D4)) else listOf(Color(0xFF8B9AB0), Color(0xFF6B7B93))
                        val ring2 = if (isOnline) listOf(Color(0xFF56B0FF), Color(0xFF1A73E8)) else listOf(Color(0xFFA7B5C8), Color(0xFF8292A8))
                        drawCircle(
                            brush = Brush.linearGradient(ring1, start = Offset(w * 0.15f, 0f), end = Offset(w * 0.85f, h)),
                            center = Offset(w * 0.42f, h * 0.52f),
                            radius = minOf(w, h) * 0.56f
                        )
                        drawCircle(
                            brush = Brush.linearGradient(ring2, start = Offset(w * 0.35f, 0f), end = Offset(w * 0.9f, h)),
                            center = Offset(w * 0.56f, h * 0.52f),
                            radius = minOf(w, h) * 0.44f
                        )
                    }

                    lower.contains("mac") -> {
                        drawRect(
                            brush = Brush.linearGradient(
                                listOf(
                                    Color(0xFF1A2A6C).copy(alpha = alphaMul),
                                    Color(0xFF3A7BD5).copy(alpha = alphaMul),
                                    Color(0xFF6DD5FA).copy(alpha = alphaMul)
                                ),
                                start = Offset.Zero,
                                end = Offset(w, h)
                            )
                        )
                        val wave = Path().apply {
                            moveTo(0f, h * 0.68f)
                            cubicTo(w * 0.3f, h * 0.42f, w * 0.68f, h * 0.88f, w, h * 0.56f)
                            lineTo(w, h)
                            lineTo(0f, h)
                            close()
                        }
                        drawPath(
                            wave,
                            brush = Brush.horizontalGradient(
                                listOf(Color(0xFF0F2027).copy(alpha = 0.45f), Color(0xFF2C5364).copy(alpha = 0.55f))
                            )
                        )
                    }

                    lower.contains("2025") || lower.contains("server") -> {
                        drawRect(
                            brush = Brush.linearGradient(
                                listOf(Color(0xFF5D89C8).copy(alpha = alphaMul), Color(0xFF1C479E).copy(alpha = alphaMul)),
                                start = Offset.Zero,
                                end = Offset(w, h)
                            )
                        )
                        val ribbon = Path().apply {
                            moveTo(-w * 0.08f, h * 0.74f)
                            cubicTo(w * 0.18f, h * 0.98f, w * 0.34f, h * 0.06f, w * 0.58f, h * 0.28f)
                            cubicTo(w * 0.80f, h * 0.46f, w * 0.92f, h * 0.92f, w * 1.1f, h * 0.76f)
                            lineTo(w * 1.1f, h * 1.1f)
                            lineTo(-w * 0.08f, h * 1.1f)
                            close()
                        }
                        drawPath(
                            ribbon,
                            brush = Brush.horizontalGradient(
                                listOf(Color(0xFF0A2B91), Color(0xFF3388FF), Color(0xFF071B66))
                            )
                        )
                    }

                    lower.contains("10") -> {
                        drawRect(
                            brush = Brush.linearGradient(
                                listOf(Color(0xFF2E86DE).copy(alpha = alphaMul), Color(0xFF123F87).copy(alpha = alphaMul)),
                                start = Offset.Zero,
                                end = Offset(w, h)
                            )
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF74B9FF).copy(alpha = 0.42f), Color.Transparent),
                                center = Offset(w * 0.65f, h * 0.45f),
                                radius = w * 0.55f
                            ),
                            center = Offset(w * 0.65f, h * 0.45f),
                            radius = w * 0.55f
                        )
                    }

                    else -> {
                        drawRect(
                            brush = Brush.linearGradient(
                                listOf(Color(0xFF9AC2EC).copy(alpha = alphaMul), Color(0xFF6D9CE0).copy(alpha = alphaMul)),
                                start = Offset.Zero,
                                end = Offset(w, h)
                            )
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF216BF6), Color(0xFF0A32A6)),
                                center = Offset(w * 0.44f, h * 0.58f),
                                radius = minOf(w, h) * 0.56f
                            ),
                            center = Offset(w * 0.44f, h * 0.58f),
                            radius = minOf(w, h) * 0.52f
                        )
                        drawCircle(
                            brush = Brush.linearGradient(
                                listOf(Color(0xFF42A5FF), Color(0xFF1146C4)),
                                start = Offset(w * 0.4f, h * 0.15f),
                                end = Offset(w * 0.72f, h * 0.85f)
                            ),
                            center = Offset(w * 0.58f, h * 0.50f),
                            radius = minOf(w, h) * 0.42f
                        )
                        drawCircle(
                            brush = Brush.linearGradient(
                                listOf(Color(0xFF72CAFF), Color(0xFF1E66EC)),
                                start = Offset(w * 0.38f, h * 0.35f),
                                end = Offset(w * 0.65f, h * 0.85f)
                            ),
                            center = Offset(w * 0.50f, h * 0.64f),
                            radius = minOf(w, h) * 0.32f
                        )
                    }
                }
            }
        }
    }
}

private enum class DeviceSubRoute {
    HUB,
    MORE_TOOLS,
    PICK_APPS,
    DEVICE_INFO,
    EDIT_NAME
}

/**
 * Device Quick-Actions Hub:
 * - `HUB`: Wallpaper + "进入桌面 >" + 4-column strip (`文件传输 / 观看模式 / 终端 / 更多`) + `快速启动`
 * - Top-right `⋮` -> `(i) 设备详情` -> pushes `DEVICE_INFO` -> tapping `名称 >` pushes `EDIT_NAME`
 * - Strip `更多` -> pushes `MORE_TOOLS` (quick tools + remote power only)
 * - Quick Launch `+ 添加应用` -> pushes `PICK_APPS` (remote PC installed apps multi-select picker)
 */
@Composable
fun DeviceDetailScreen(
    coordinator: AppCoordinator,
    device: UnifiedDeviceItem,
    onBack: () -> Unit
) {
    var route by remember { mutableStateOf(DeviceSubRoute.HUB) }

    BackHandler {
        route = when (route) {
            DeviceSubRoute.EDIT_NAME -> DeviceSubRoute.DEVICE_INFO
            DeviceSubRoute.DEVICE_INFO -> DeviceSubRoute.HUB
            DeviceSubRoute.MORE_TOOLS -> DeviceSubRoute.HUB
            DeviceSubRoute.PICK_APPS -> DeviceSubRoute.HUB
            DeviceSubRoute.HUB -> {
                onBack()
                DeviceSubRoute.HUB
            }
        }
    }

    AnimatedContent(
        targetState = route,
        transitionSpec = { pushPopTransition(isForward = targetState.ordinal >= initialState.ordinal) },
        label = "deviceSubRoute"
    ) { current ->
        when (current) {
            DeviceSubRoute.HUB -> DeviceQuickActionsHub(
                coordinator = coordinator,
                device = device,
                onBack = onBack,
                onOpenMoreTools = { route = DeviceSubRoute.MORE_TOOLS },
                onOpenPickApps = { route = DeviceSubRoute.PICK_APPS },
                onOpenDeviceInfo = { route = DeviceSubRoute.DEVICE_INFO }
            )

            DeviceSubRoute.MORE_TOOLS -> MoreToolsSubPage(
                coordinator = coordinator,
                device = device,
                onBack = { route = DeviceSubRoute.HUB }
            )

            DeviceSubRoute.PICK_APPS -> PickRemoteAppsSubPage(
                coordinator = coordinator,
                device = device,
                onBack = { route = DeviceSubRoute.HUB }
            )

            DeviceSubRoute.DEVICE_INFO -> DeviceInfoSubPage(
                coordinator = coordinator,
                device = device,
                onBack = { route = DeviceSubRoute.HUB },
                onEditName = { route = DeviceSubRoute.EDIT_NAME },
                onEnterHub = { route = DeviceSubRoute.HUB },
                onDeleted = onBack
            )

            DeviceSubRoute.EDIT_NAME -> EditDeviceNameSubPage(
                coordinator = coordinator,
                device = device,
                onBack = { route = DeviceSubRoute.DEVICE_INFO }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceQuickActionsHub(
    coordinator: AppCoordinator,
    device: UnifiedDeviceItem,
    onBack: () -> Unit,
    onOpenMoreTools: () -> Unit,
    onOpenPickApps: () -> Unit,
    onOpenDeviceInfo: () -> Unit
) {
    var showTopMenu by remember { mutableStateOf(false) }
    var isManagingApps by remember { mutableStateOf(false) }
    var infoBanner by remember { mutableStateOf<String?>(null) }

    val quickLaunchMap by coordinator.trustStore.quickLaunchAppsByDevice.collectAsState()
    val pinnedApps = remember(device.id, quickLaunchMap) {
        coordinator.loadPinnedQuickLaunchApps(device)
    }

    val enterInteraction = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterDeskBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Top Bar: (<)   [● 在线] DeviceName   (⋮ -> 设备详情)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = InterDeskSurface,
                shape = CircleShape,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = InterDeskTextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = InterDeskSurfaceElevated,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (device.isOnline) InterDeskGreen else InterDeskTextSecondary)
                        )
                        Text(
                            text = if (device.isOnline) "在线" else "离线",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = InterDeskTextPrimary
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = device.displayName,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = InterDeskTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box {
                Surface(
                    color = InterDeskSurface,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable { showTopMenu = true }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "设备菜单",
                            tint = InterDeskTextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                DropdownMenu(
                    expanded = showTopMenu,
                    onDismissRequest = { showTopMenu = false },
                    shape = RoundedCornerShape(14.dp),
                    containerColor = InterDeskSurfaceElevated
                ) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = InterDeskTextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        text = {
                            Text(
                                text = "设备详情",
                                fontSize = 14.sp,
                                color = InterDeskTextPrimary
                            )
                        },
                        onClick = {
                            showTopMenu = false
                            onOpenDeviceInfo()
                        }
                    )
                }
            }
        }

        // 2. Hero Combined Wallpaper + 4-Button Quick Action Strip Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(196.dp)
                        .bouncyPressScale(enterInteraction, pressedScale = 0.985f)
                        .clickable(
                            interactionSource = enterInteraction,
                            indication = androidx.compose.material3.ripple(color = Color.White),
                            onClick = { coordinator.connectDevice(device, viewOnly = false) }
                        )
                ) {
                    OsWallpaperPreview(
                        wallpaper = device.wallpaper,
                        osTag = device.osVersionTag,
                        deviceName = device.displayName,
                        isOnline = device.isOnline,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f))
                                )
                            )
                    )

                    Surface(
                        color = Color.Black.copy(alpha = 0.34f),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp)
                            .border(0.8.dp, Color.White.copy(alpha = 0.32f), RoundedCornerShape(24.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "进入桌面",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // 4-Column Quick Action Strip: 文件传输 | 观看模式 | 终端 | 更多
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(InterDeskSurface)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ToolStripButton(
                        icon = Icons.Rounded.FolderOpen,
                        label = "文件传输",
                        modifier = Modifier.weight(1f)
                    ) {
                        coordinator.connectDevice(device, viewOnly = false, openFileTransfer = true)
                    }
                    VerticalDivider(modifier = Modifier.height(26.dp), color = InterDeskSurfaceElevated)
                    ToolStripButton(
                        icon = Icons.Rounded.SmartDisplay,
                        label = "观看模式",
                        modifier = Modifier.weight(1f)
                    ) {
                        coordinator.connectDevice(device, viewOnly = true)
                    }
                    VerticalDivider(modifier = Modifier.height(26.dp), color = InterDeskSurfaceElevated)
                    ToolStripButton(
                        icon = Icons.Rounded.Terminal,
                        label = "终端",
                        modifier = Modifier.weight(1f)
                    ) {
                        infoBanner = "独立远程终端通道规划中，当前可在桌面内使用系统终端。"
                    }
                    VerticalDivider(modifier = Modifier.height(26.dp), color = InterDeskSurfaceElevated)
                    ToolStripButton(
                        icon = Icons.Rounded.GridView,
                        label = "更多",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenMoreTools
                    )
                }
            }
        }

        // 3. Connection Metadata Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val showLan = device.hasLanRoute && (device.isLanOnline || !device.hasWanRoute)
            Icon(
                imageVector = if (showLan) Icons.Rounded.Wifi else Icons.Rounded.Public,
                contentDescription = null,
                tint = InterDeskTextSecondary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (showLan) "局域网" else "外网",
                fontSize = 12.sp,
                color = InterDeskTextSecondary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (device.effectiveOsVersion.isNotBlank()) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = device.effectiveOsVersion,
                    fontSize = 12.sp,
                    color = InterDeskTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        AnimatedVisibility(visible = infoBanner != null, enter = fadeIn(), exit = fadeOut()) {
            infoBanner?.let { msg ->
                Surface(
                    color = InterDeskAccent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        fontSize = 12.sp,
                        color = InterDeskAccent,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }
        }

        // 4. Quick Launch Section (快速启动)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "快速启动",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = InterDeskTextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = if (isManagingApps) InterDeskAccent.copy(alpha = 0.2f) else InterDeskSurfaceElevated,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable {
                            if (pinnedApps.isEmpty()) onOpenPickApps()
                            else isManagingApps = !isManagingApps
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            Icons.Rounded.GridView,
                            contentDescription = null,
                            tint = if (isManagingApps) InterDeskAccent else InterDeskTextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (isManagingApps) "完成" else "应用管理",
                            fontSize = 12.sp,
                            color = if (isManagingApps) InterDeskAccent else InterDeskTextSecondary
                        )
                    }
                }
            }

            if (pinnedApps.isEmpty()) {
                val addInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(172.dp)
                        .bouncyPressScale(addInteraction, pressedScale = 0.98f)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(
                            interactionSource = addInteraction,
                            indication = androidx.compose.material3.ripple(),
                            onClick = onOpenPickApps
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val dashedBorderColor = InterDeskTextSecondary.copy(alpha = 0.28f)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRoundRect(
                            color = dashedBorderColor,
                            cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                            style = Stroke(
                                width = 1.2.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f), 0f)
                            )
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(InterDeskSurfaceElevated),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = InterDeskTextSecondary, modifier = Modifier.size(22.dp))
                        }
                        Text("添加应用", fontSize = 13.sp, color = InterDeskTextSecondary)
                    }
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pinnedApps.forEach { app ->
                        Box(modifier = Modifier.width(102.dp)) {
                            Surface(
                                color = InterDeskSurface,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        if (isManagingApps) {
                                            coordinator.savePinnedQuickLaunchApps(
                                                device,
                                                pinnedApps.filterNot { it.stableId.equals(app.stableId, ignoreCase = true) }
                                            )
                                        } else {
                                            coordinator.connectDevice(device, launchApp = app)
                                        }
                                    }
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    RemoteAppIconView(app = app, sizeDp = 42)
                                    Text(
                                        text = app.name,
                                        fontSize = 12.sp,
                                        color = InterDeskTextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (isManagingApps) {
                                Icon(
                                    imageVector = Icons.Rounded.RemoveCircle,
                                    contentDescription = "移除",
                                    tint = InterDeskRed,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(18.dp)
                                )
                            }
                        }
                    }
                    Surface(
                        color = InterDeskSurfaceElevated.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .width(102.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onOpenPickApps)
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(InterDeskSurface),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, tint = InterDeskTextSecondary)
                            }
                            Text("添加应用", fontSize = 12.sp, color = InterDeskTextSecondary)
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

/**
 * Full-screen Remote Installed Applications multi-select picker:
 * Top bar (`取消` | `添加应用` | `添加`) + `查找应用` search bar + checkbox list with real remote icons.
 */
@Composable
private fun PickRemoteAppsSubPage(
    coordinator: AppCoordinator,
    device: UnifiedDeviceItem,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val installedMap by coordinator.trustStore.installedAppsByDevice.collectAsState()
    val cachedApps = remember(device.id, installedMap) { coordinator.loadCachedRemoteApps(device) }
    val initialPinned = remember(device.id) { coordinator.loadPinnedQuickLaunchApps(device) }

    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val selectedIds = remember(device.id) {
        mutableStateListOf<String>().apply {
            addAll(initialPinned.map { it.stableId.lowercase() })
        }
    }

    fun triggerFetch() {
        if (isLoading) return
        scope.launch {
            isLoading = true
            errorMsg = null
            coordinator.fetchRemoteInstalledApps(device)
                .onFailure { err -> errorMsg = err.message ?: "获取远端应用列表失败" }
            isLoading = false
        }
    }

    LaunchedEffect(device.id) {
        triggerFetch()
    }

    val filteredApps = remember(cachedApps, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) cachedApps else cachedApps.filter { it.name.lowercase().contains(q) }
    }

    val canConfirm = cachedApps.isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterDeskBg)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Top Bar: 取消   添加应用   添加
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
        ) {
            TextButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                Text("取消", fontSize = 15.sp, color = InterDeskAccent)
            }
            Text(
                text = "添加应用",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = InterDeskTextPrimary,
                modifier = Modifier.align(Alignment.Center)
            )
            TextButton(
                enabled = canConfirm,
                onClick = {
                    val chosen = cachedApps.filter { it.stableId.lowercase() in selectedIds }
                    coordinator.savePinnedQuickLaunchApps(device, chosen)
                    onBack()
                },
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Text(
                    text = if (selectedIds.isNotEmpty()) "添加(${selectedIds.size})" else "添加",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (canConfirm) InterDeskAccent else InterDeskTextSecondary.copy(alpha = 0.5f)
                )
            }
        }

        // Rounded Search Bar: 查找应用
        Surface(
            color = InterDeskSurface,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = InterDeskTextSecondary,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    textStyle = TextStyle(color = InterDeskTextPrimary, fontSize = 14.sp),
                    cursorBrush = SolidColor(InterDeskAccent),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (searchQuery.isEmpty()) {
                                Text("查找应用", fontSize = 14.sp, color = InterDeskTextSecondary)
                            }
                            inner()
                        }
                    }
                )
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Rounded.Cancel, contentDescription = "清除", tint = InterDeskTextSecondary, modifier = Modifier.size(18.dp))
                    }
                } else if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = InterDeskAccent)
                } else {
                    IconButton(onClick = { triggerFetch() }, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新应用列表", tint = InterDeskTextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        if (errorMsg != null && cachedApps.isEmpty() && !isLoading) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Apps, contentDescription = null, tint = InterDeskTextSecondary, modifier = Modifier.size(34.dp))
                    Text(
                        text = "未获取到远端应用列表",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InterDeskTextPrimary
                    )
                    Text(
                        text = errorMsg!!,
                        fontSize = 12.sp,
                        color = InterDeskTextSecondary,
                        textAlign = TextAlign.Center
                    )
                    TextButton(onClick = { triggerFetch() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("重新拉取")
                    }
                }
            }
        } else if (cachedApps.isEmpty() && isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(color = InterDeskAccent)
                    Text("正在拉取对方已安装应用…", fontSize = 13.sp, color = InterDeskTextSecondary)
                }
            }
        } else {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
            ) {
                if (filteredApps.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("未找到匹配的应用", fontSize = 13.sp, color = InterDeskTextSecondary)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(filteredApps, key = { _, app -> app.stableId }) { index, app ->
                            val key = app.stableId.lowercase()
                            val checked = key in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (checked) selectedIds.remove(key) else selectedIds.add(key)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        if (isChecked) {
                                            if (key !in selectedIds) selectedIds.add(key)
                                        } else {
                                            selectedIds.remove(key)
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = InterDeskAccent,
                                        uncheckedColor = InterDeskTextSecondary.copy(alpha = 0.6f)
                                    )
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                RemoteAppIconView(app = app, sizeDp = 34)
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = app.name,
                                    fontSize = 15.sp,
                                    color = InterDeskTextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (index < filteredApps.lastIndex) {
                                MoreDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteAppIconView(app: RemoteAppEntry, sizeDp: Int) {
    val bmp = remember(app.iconPngBase64) {
        if (app.iconPngBase64.isBlank()) null
        else runCatching {
            val bytes = Base64.decode(app.iconPngBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = app.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(InterDeskAccent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = app.name.trim().take(1).uppercase().ifEmpty { "A" },
                fontSize = (sizeDp * 0.42f).sp,
                fontWeight = FontWeight.Bold,
                color = InterDeskAccent
            )
        }
    }
}

/**
 * Clean "更多工具" sub-page (quick tools + remote power only, no device details).
 */
@Composable
private fun MoreToolsSubPage(
    coordinator: AppCoordinator,
    device: UnifiedDeviceItem,
    onBack: () -> Unit
) {
    val cloudSession by coordinator.cloudAccount.session.collectAsState()
    var noticeText by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterDeskBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = InterDeskTextPrimary)
            }
            Text(
                text = "更多工具",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = InterDeskTextPrimary
            )
        }

        MoreGroup(title = "快捷工具") {
            MoreToolRow(Icons.Rounded.FolderOpen, "文件传输") {
                coordinator.connectDevice(device, viewOnly = false, openFileTransfer = true)
            }
            MoreDivider()
            MoreToolRow(Icons.Rounded.SmartDisplay, "观看模式") {
                coordinator.connectDevice(device, viewOnly = true)
            }
            MoreDivider()
            MoreToolRow(Icons.Rounded.Terminal, "终端") {
                noticeText = "独立远程终端通道规划中，当前可在桌面内使用系统终端。"
            }
            if (device.hasLanRoute && device.hasWanRoute) {
                MoreDivider()
                MoreToolRow(Icons.Rounded.Lan, "通过局域网直连") {
                    coordinator.connectDevice(device, forceRoute = HostRouteKind.LAN)
                }
                MoreDivider()
                MoreToolRow(Icons.Rounded.Public, if (cloudSession != null) "通过外网连接" else "外网连接（需先登录）") {
                    coordinator.connectDevice(device, forceRoute = HostRouteKind.WAN_RELAY)
                }
            }
        }

        MoreGroup(title = "远程电源") {
            MoreToolRow(Icons.Rounded.PowerSettingsNew, "远程开机", enabled = false) {}
            MoreDivider()
            MoreToolRow(Icons.Rounded.RestartAlt, "重启") {
                noticeText = "请在进入桌面后，通过底部「控制 › 远端系统指令」安全执行重启。"
            }
            MoreDivider()
            MoreToolRow(Icons.Rounded.PowerSettingsNew, "关机") {
                noticeText = "请在进入桌面后，通过底部「控制 › 远端系统指令」安全执行关机。"
            }
        }

        AnimatedVisibility(visible = noticeText != null, enter = fadeIn(), exit = fadeOut()) {
            noticeText?.let { msg ->
                Surface(
                    color = InterDeskAccent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        fontSize = 12.sp,
                        color = InterDeskAccent,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

/**
 * Dedicated "设备详情" page opened from the top-right `⋮` -> `设备详情` menu.
 * Displays clean hardware configuration rows: 主板 / 处理器 / 网卡 / 总内存 / 系统版本 / 显卡.
 */
@Composable
private fun DeviceInfoSubPage(
    coordinator: AppCoordinator,
    device: UnifiedDeviceItem,
    onBack: () -> Unit,
    onEditName: () -> Unit,
    onEnterHub: () -> Unit,
    onDeleted: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(device.id) {
        if (coordinator.cloudAccount.isSignedIn) {
            runCatching { coordinator.cloudAccount.refreshBoundDevices() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterDeskBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Centered-title top bar: <   DeviceName
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = InterDeskTextPrimary)
            }
            Text(
                text = device.displayName,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = InterDeskTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 48.dp)
            )
        }

        // Card 1: 名称 >
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onEditName),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("名称", fontSize = 14.sp, color = InterDeskTextPrimary, modifier = Modifier.weight(1f))
                Text(
                    text = device.displayName,
                    fontSize = 14.sp,
                    color = InterDeskTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = InterDeskTextSecondary.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Card 2: Hardware Configuration Specs (主板 / 处理器 / 网卡 / 总内存 / 系统版本 / 显卡)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HardwareSpecRow(
                    label = "主板",
                    value = device.motherboard.ifBlank { "暂未上报" }
                )
                MoreDivider()
                HardwareSpecRow(
                    label = "处理器",
                    value = device.processor.ifBlank { "暂未上报" }
                )
                MoreDivider()
                HardwareSpecRow(
                    label = "网卡",
                    value = device.macAddress.ifBlank { "暂未上报" },
                    monospace = device.macAddress.isNotBlank()
                )
                MoreDivider()
                HardwareSpecRow(
                    label = "总内存",
                    value = device.hardwareProfile?.formattedTotalMemory?.ifBlank { null } ?: "暂未上报"
                )
                MoreDivider()
                HardwareSpecRow(
                    label = "系统版本",
                    value = device.effectiveOsVersion.ifBlank { "暂未上报" }
                )
                MoreDivider()
                HardwareSpecRow(
                    label = "显卡",
                    value = device.gpu.ifBlank { "暂未上报" }
                )
            }
        }

        // Card 3: Centered blue "进入设备主页" button
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onEnterHub),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            Text(
                text = "进入设备主页",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = InterDeskAccent,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 15.dp)
            )
        }

        // Card 4: Centered red "删除设备" button
        if (device.savedHostId != null || device.isCloudBound) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { showDeleteConfirm = true },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
            ) {
                Text(
                    text = "删除设备",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = InterDeskRed,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 15.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = InterDeskSurface,
            title = { Text("删除设备") },
            text = {
                Text(
                    if (device.isCloudBound) "将移除「${device.displayName}」的本地记录并从当前云账号解绑，确定继续吗？"
                    else "将移除「${device.displayName}」的本地记录与已保存密码，确定继续吗？"
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = InterDeskRed),
                    onClick = {
                        showDeleteConfirm = false
                        coordinator.removeSavedDevice(device)
                        if (device.isCloudBound && device.deviceId.isNotBlank()) {
                            scope.launch {
                                runCatching { coordinator.cloudAccount.unbindDevice(device.deviceId) }
                            }
                        }
                        onDeleted()
                    }
                ) { Text("确认删除") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun HardwareSpecRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            color = InterDeskTextPrimary,
            modifier = Modifier.width(76.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            fontSize = 13.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = InterDeskTextSecondary,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Dedicated full-screen rename page: `<   CurrentName   保存` + clean rounded input with clear `×`.
 */
@Composable
private fun EditDeviceNameSubPage(
    coordinator: AppCoordinator,
    device: UnifiedDeviceItem,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    var textValue by remember(device.displayName) { mutableStateOf(device.displayName) }
    val trimmed = textValue.trim()
    val canSave = trimmed.isNotEmpty() && trimmed != device.displayName

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterDeskBg)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Top Bar: <   CurrentTitle   保存
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = InterDeskTextPrimary)
            }
            Text(
                text = device.displayName,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = InterDeskTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 64.dp)
            )
            TextButton(
                enabled = canSave,
                onClick = {
                    coordinator.saveDeviceMetadata(device, trimmed, "", updatePassword = false)
                    if (device.isCloudBound && device.deviceId.isNotBlank()) {
                        scope.launch {
                            runCatching { coordinator.cloudAccount.updateDeviceAlias(device.deviceId, trimmed) }
                        }
                    }
                    onBack()
                },
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Text(
                    text = "保存",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (canSave) InterDeskAccent else InterDeskTextSecondary.copy(alpha = 0.55f)
                )
            }
        }

        // Single clean rounded input card with circular clear `×`
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = textValue,
                    onValueChange = { textValue = it.take(64) },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = InterDeskTextPrimary,
                        fontSize = 15.sp
                    ),
                    cursorBrush = SolidColor(InterDeskAccent),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (textValue.isEmpty()) {
                                Text("请输入设备名称", fontSize = 15.sp, color = InterDeskTextSecondary.copy(alpha = 0.6f))
                            }
                            inner()
                        }
                    }
                )
                if (textValue.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(
                        onClick = { textValue = "" },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cancel,
                            contentDescription = "清除",
                            tint = InterDeskTextSecondary.copy(alpha = 0.7f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolStripButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .bouncyPressScale(interaction, pressedScale = 0.92f)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick
            )
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = InterDeskTextPrimary, modifier = Modifier.size(20.dp))
        Text(text = label, fontSize = 11.sp, color = InterDeskTextPrimary)
    }
}

@Composable
private fun MoreGroup(title: String, content: @Composable () -> Unit) {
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
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) { content() }
        }
    }
}

@Composable
private fun MoreToolRow(icon: ImageVector, title: String, enabled: Boolean = true, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = InterDeskTextPrimary.copy(alpha = alpha), modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Text(title, fontSize = 14.sp, color = InterDeskTextPrimary.copy(alpha = alpha), modifier = Modifier.weight(1f))
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = InterDeskTextSecondary.copy(alpha = alpha * 0.7f), modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun MoreValueRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 14.sp, color = InterDeskTextPrimary, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, color = InterDeskTextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(modifier = Modifier.width(4.dp))
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = InterDeskTextSecondary.copy(alpha = 0.65f), modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun MoreCopyRow(title: String, value: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCopy)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 14.sp, color = InterDeskTextPrimary, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = InterDeskAccent)
        Spacer(modifier = Modifier.width(6.dp))
        Icon(Icons.Rounded.ContentCopy, contentDescription = "复制", tint = InterDeskTextSecondary, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun MoreStaticRow(title: String, value: String, monospace: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 14.sp, color = InterDeskTextPrimary, modifier = Modifier.weight(1f))
        Text(
            text = value,
            fontSize = 13.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = InterDeskTextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MoreDivider() {
    HorizontalDivider(
        color = InterDeskSurfaceElevated.copy(alpha = 0.8f),
        thickness = 0.6.dp,
        modifier = Modifier.padding(horizontal = 16.dp)
    )
}

private fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
}
