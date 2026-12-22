package com.interdesk.android.viewer.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.AppCoordinator
import com.interdesk.android.viewer.DeviceFilter
import com.interdesk.android.viewer.MainTab
import com.interdesk.android.viewer.UnifiedDeviceItem
import com.interdesk.android.viewer.transport.HostRouteKind
import com.interdesk.android.viewer.ui.theme.InterDeskAccent
import com.interdesk.android.viewer.ui.theme.InterDeskBg
import com.interdesk.android.viewer.ui.theme.InterDeskGreen
import com.interdesk.android.viewer.ui.theme.InterDeskOrange
import com.interdesk.android.viewer.ui.theme.InterDeskSurface
import com.interdesk.android.viewer.ui.theme.InterDeskSurfaceElevated
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import com.interdesk.android.viewer.ui.theme.InterDeskTextSecondary
import com.interdesk.android.viewer.ui.theme.LocalInterDeskColors
import com.interdesk.android.viewer.ui.theme.bouncyPressScale
import com.interdesk.android.viewer.ui.theme.pushPopTransition

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(coordinator: AppCoordinator) {
    val allDevices by coordinator.unifiedDevices.collectAsState()
    val isRefreshing by coordinator.isRefreshing.collectAsState()
    val cloudSession by coordinator.cloudAccount.session.collectAsState()
    val lanListening by coordinator.lanDiscovery.isListening.collectAsState()
    val inspectingDeviceId by coordinator.inspectingDeviceId.collectAsState()

    var filter by remember { mutableStateOf(DeviceFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var showTopMenu by remember { mutableStateOf(false) }
    var onlineExpanded by remember { mutableStateOf(true) }
    var offlineExpanded by remember { mutableStateOf(true) }

    val selectedDetailDevice = remember(allDevices, inspectingDeviceId) {
        inspectingDeviceId?.let { id -> allDevices.firstOrNull { it.id == id } }
    }

    AnimatedContent(
        targetState = selectedDetailDevice,
        transitionSpec = { pushPopTransition(isForward = targetState != null) },
        contentKey = { it != null },
        label = "homeToDetail"
    ) { detailTarget ->
        if (detailTarget != null) {
            DeviceDetailScreen(
                coordinator = coordinator,
                device = detailTarget,
                onBack = { coordinator.closeDeviceDetail() }
            )
        } else {
            val isDark = LocalInterDeskColors.current.isDark
            val cardBorderColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)

            val allCount = allDevices.size
            val lanCount = remember(allDevices) { allDevices.count { it.hasLanRoute || it.isLanOnline } }
            val wanCount = remember(allDevices) { allDevices.count { it.hasWanRoute || it.isWanOnline } }

            val filtered = remember(allDevices, filter, searchQuery) {
                val q = searchQuery.trim().lowercase()
                allDevices.filter { dev ->
                    val matchFilter = when (filter) {
                        DeviceFilter.ALL -> true
                        DeviceFilter.LAN -> dev.hasLanRoute || dev.isLanOnline
                        DeviceFilter.WAN -> dev.hasWanRoute || dev.isWanOnline
                    }
                    val matchQuery = q.isEmpty() ||
                        dev.displayName.lowercase().contains(q) ||
                        dev.lanHost.lowercase().contains(q) ||
                        dev.publicId.contains(q)
                    matchFilter && matchQuery
                }
            }
            val onlineDevices = remember(filtered) { filtered.filter { it.isOnline } }
            val offlineDevices = remember(filtered) { filtered.filter { !it.isOnline } }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(InterDeskBg)
            ) {
                // iOS Top Navigation Row: top-right floating filter/actions capsule
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(modifier = Modifier.weight(1f))
                    Box {
                        Surface(
                            onClick = { showTopMenu = true },
                            shape = CircleShape,
                            color = InterDeskSurface,
                            border = BorderStroke(0.7.dp, cardBorderColor),
                            shadowElevation = if (isDark) 0.dp else 2.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = filterIcon(filter),
                                    contentDescription = null,
                                    tint = InterDeskTextPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = filter.menuTitle,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = InterDeskTextPrimary
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showTopMenu,
                            onDismissRequest = { showTopMenu = false },
                            containerColor = InterDeskSurface,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            DeviceFilter.entries.forEach { cat ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = cat.menuTitle,
                                            fontSize = 14.sp,
                                            fontWeight = if (filter == cat) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (filter == cat) InterDeskAccent else InterDeskTextPrimary
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (filter == cat) Icons.Rounded.Check else filterIcon(cat),
                                            contentDescription = null,
                                            tint = if (filter == cat) InterDeskAccent else InterDeskTextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        filter = cat
                                        showTopMenu = false
                                    }
                                )
                            }
                            HorizontalDivider(color = InterDeskSurfaceElevated)
                            DropdownMenuItem(
                                text = { Text(if (showSearch) "隐藏搜索" else "搜索设备", fontSize = 14.sp, color = InterDeskTextPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Search, contentDescription = null, tint = InterDeskTextSecondary, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showSearch = !showSearch
                                    if (!showSearch) searchQuery = ""
                                    showTopMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("手动发起连接", fontSize = 14.sp, color = InterDeskTextPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Bolt, contentDescription = null, tint = InterDeskTextSecondary, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showTopMenu = false
                                    coordinator.selectTab(MainTab.CONNECT)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("刷新在线状态与外网目录", fontSize = 14.sp, color = InterDeskTextPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = InterDeskTextSecondary, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showTopMenu = false
                                    coordinator.refreshAllDevices()
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    val labelText = cloudSession?.user?.let { "云端账号 (${it.effectiveDisplayName})" } ?: "云端账号 (未登录)"
                                    Text(labelText, fontSize = 14.sp, color = InterDeskTextPrimary)
                                },
                                leadingIcon = {
                                    Icon(Icons.Rounded.AccountCircle, contentDescription = null, tint = InterDeskTextSecondary, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showTopMenu = false
                                    coordinator.openCloudAccount()
                                }
                            )
                        }
                    }
                }

                // Large iOS Title
                Text(
                    text = "可控设备",
                    fontSize = 31.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                    color = InterDeskTextPrimary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp)
                )

                // Optional Search Bar
                AnimatedVisibility(
                    visible = showSearch,
                    enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(140))
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("搜索设备名、IP 或 10 位设备码", fontSize = 13.sp, color = InterDeskTextSecondary) },
                        singleLine = true,
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "清除", modifier = Modifier.size(18.dp))
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 10.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = InterDeskAccent,
                            unfocusedBorderColor = cardBorderColor,
                            focusedContainerColor = InterDeskSurface,
                            unfocusedContainerColor = InterDeskSurface
                        )
                    )
                }

                // 3 Equal-Width iOS Category Filter Pills (全部 N | 局域网 N | 外网 N)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val counts = mapOf(
                        DeviceFilter.ALL to allCount,
                        DeviceFilter.LAN to lanCount,
                        DeviceFilter.WAN to wanCount
                    )
                    DeviceFilter.entries.forEach { cat ->
                        CategoryFilterPill(
                            filter = cat,
                            count = counts[cat] ?: 0,
                            selected = filter == cat,
                            borderColor = cardBorderColor,
                            onClick = { filter = cat },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Pull-to-refresh Device List
                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = { coordinator.refreshAllDevices() },
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (filtered.isEmpty()) {
                        EmptyDeviceState(
                            isScanning = lanListening,
                            onQuickConnect = { coordinator.selectTab(MainTab.CONNECT) }
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 100.dp),
                            verticalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            if (onlineDevices.isNotEmpty()) {
                                item(key = "header_online") {
                                    SectionHeader(
                                        title = "在线设备 ${onlineDevices.size}",
                                        expanded = onlineExpanded,
                                        onToggle = { onlineExpanded = !onlineExpanded }
                                    )
                                }
                                if (onlineExpanded) {
                                    items(onlineDevices, key = { "on_${it.id}" }) { item ->
                                        DeviceCard(
                                            item = item,
                                            activeFilter = filter,
                                            isDark = isDark,
                                            borderColor = cardBorderColor,
                                            onConnectClick = {
                                                val forceRoute = if (filter == DeviceFilter.WAN && item.hasWanRoute) {
                                                    HostRouteKind.WAN_RELAY
                                                } else {
                                                    null
                                                }
                                                coordinator.connectDevice(item, forceRoute = forceRoute)
                                            },
                                            onDetailClick = { coordinator.openDeviceDetail(item.id) },
                                            modifier = Modifier.animateItem()
                                        )
                                    }
                                }
                            }

                            if (offlineDevices.isNotEmpty()) {
                                item(key = "header_offline") {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    SectionHeader(
                                        title = "离线设备 ${offlineDevices.size}",
                                        expanded = offlineExpanded,
                                        onToggle = { offlineExpanded = !offlineExpanded }
                                    )
                                }
                                if (offlineExpanded) {
                                    items(offlineDevices, key = { "off_${it.id}" }) { item ->
                                        DeviceCard(
                                            item = item,
                                            activeFilter = filter,
                                            isDark = isDark,
                                            borderColor = cardBorderColor,
                                            onConnectClick = {
                                                val forceRoute = if (filter == DeviceFilter.WAN && item.hasWanRoute) {
                                                    HostRouteKind.WAN_RELAY
                                                } else {
                                                    null
                                                }
                                                coordinator.connectDevice(item, forceRoute = forceRoute)
                                            },
                                            onDetailClick = { coordinator.openDeviceDetail(item.id) },
                                            modifier = Modifier.animateItem()
                                        )
                                    }
                                }
                            }

                            item(key = "nav_bar_clearance") {
                                Spacer(modifier = Modifier.navigationBarsPadding().height(8.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun filterIcon(filter: DeviceFilter): ImageVector = when (filter) {
    DeviceFilter.ALL -> Icons.Rounded.GridView
    DeviceFilter.LAN -> Icons.Rounded.Wifi
    DeviceFilter.WAN -> Icons.Rounded.Language
}

@Composable
private fun CategoryFilterPill(
    filter: DeviceFilter,
    count: Int,
    selected: Boolean,
    borderColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val bgColor by animateColorAsState(
        targetValue = if (selected) InterDeskAccent else InterDeskSurface,
        animationSpec = tween(180),
        label = "filterBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) Color.White else InterDeskTextSecondary,
        animationSpec = tween(180),
        label = "filterFg"
    )
    val badgeBg = if (selected) Color.White.copy(alpha = 0.22f) else InterDeskTextPrimary.copy(alpha = 0.08f)

    Surface(
        modifier = modifier
            .height(38.dp)
            .bouncyPressScale(interaction, pressedScale = 0.96f),
        shape = RoundedCornerShape(11.dp),
        color = bgColor,
        border = if (selected) null else BorderStroke(0.7.dp, borderColor),
        onClick = onClick,
        interactionSource = interaction
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = filterIcon(filter),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = filter.title,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                softWrap = false
            )
            Spacer(modifier = Modifier.width(5.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(badgeBg)
                    .padding(horizontal = 5.5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$count",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 0f else 180f,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "sectionChevronRotate"
    )
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = InterDeskTextSecondary
        )
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowUp,
            contentDescription = null,
            tint = InterDeskTextSecondary,
            modifier = Modifier
                .size(16.dp)
                .rotate(rotation)
        )
    }
}

/**
 * iOS-aligned Horizontal Wallpaper Card:
 * - Full-bleed left wallpaper thumbnail with compact "[● 在线]" badge -> tap directly connects.
 * - Clean right 2-line info + OS badge + route pill + subtle chevron -> tap pushes DeviceDetailScreen.
 */
@Composable
private fun DeviceCard(
    item: UnifiedDeviceItem,
    activeFilter: DeviceFilter,
    isDark: Boolean,
    borderColor: Color,
    onConnectClick: () -> Unit,
    onDetailClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val leftInteraction = remember { MutableInteractionSource() }
    val rightInteraction = remember { MutableInteractionSource() }

    val lowerOs = remember(item.osVersionTag, item.displayName) {
        "${item.osVersionTag} ${item.displayName}".lowercase()
    }
    val isMacItem = lowerOs.contains("mac")
    val isMobileItem = lowerOs.contains("android") || lowerOs.contains("ios") ||
        lowerOs.contains("iphone") || lowerOs.contains("ipad") ||
        lowerOs.contains("sm-") || lowerOs.contains("pixel")

    val subtitleText = when (activeFilter) {
        DeviceFilter.WAN -> item.formattedPublicId.ifEmpty { item.lanHost }
        DeviceFilter.LAN, DeviceFilter.ALL -> item.lanHost.ifEmpty { item.formattedPublicId }
    }

    val isLanPrimary = item.isLanOnline || (item.hasLanRoute && !item.isWanOnline)
    val routePillText = if (isLanPrimary) "局域网" else "外网"
    val routePillColor = if (isLanPrimary) Color(0xFF007AFF) else Color(0xFFFF9500)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = InterDeskSurface,
        border = BorderStroke(0.7.dp, borderColor),
        shadowElevation = if (isDark) 0.dp else 1.5.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(78.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // LEFT: Full-bleed Wallpaper Thumbnail -> Tap directly connects!
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .fillMaxHeight()
                    .bouncyPressScale(leftInteraction, pressedScale = 0.96f)
                    .clickable(
                        interactionSource = leftInteraction,
                        indication = androidx.compose.material3.ripple(color = Color.White),
                        onClick = onConnectClick
                    )
            ) {
                OsWallpaperPreview(
                    wallpaper = item.wallpaper,
                    osTag = item.osVersionTag,
                    deviceName = item.displayName,
                    isOnline = item.isOnline,
                    modifier = Modifier.fillMaxSize()
                )

                if (!item.isOnline) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                if (isDark) Color.Black.copy(alpha = 0.34f)
                                else Color(0xFFE5EAF2).copy(alpha = 0.32f)
                            )
                    )
                }

                if (item.isOnline) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(7.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.48f))
                            .padding(horizontal = 6.5.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.5.dp)
                                .clip(CircleShape)
                                .background(InterDeskGreen)
                        )
                        Text(
                            text = "在线",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            lineHeight = 12.sp
                        )
                    }
                }
            }

            // RIGHT: Clean 2-Line Device Info + Chevron -> Tap enters Device Detail!
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .bouncyPressScale(rightInteraction, pressedScale = 0.985f)
                    .clickable(
                        interactionSource = rightInteraction,
                        indication = androidx.compose.material3.ripple(),
                        onClick = onDetailClick
                    )
                    .padding(start = 13.dp, end = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = item.displayName,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (item.isOnline) InterDeskTextPrimary else InterDeskTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (item.isFavorite) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = InterDeskOrange,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(7.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Compact colored OS badge (18x18dp)
                        val badgeColor = when {
                            !item.isOnline -> InterDeskTextSecondary.copy(alpha = 0.42f)
                            isMacItem -> Color(0xFF5856D6)
                            else -> Color(0xFF007AFF)
                        }
                        val osIcon = when {
                            isMacItem -> Icons.Rounded.LaptopMac
                            isMobileItem -> Icons.Rounded.Smartphone
                            else -> Icons.Rounded.GridView
                        }
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(4.5.dp))
                                .background(badgeColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = osIcon,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(11.dp)
                            )
                        }

                        if (subtitleText.isNotEmpty()) {
                            Text(
                                text = subtitleText,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = InterDeskTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }

                        if (activeFilter == DeviceFilter.ALL) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(routePillColor.copy(alpha = 0.13f))
                                    .padding(horizontal = 5.5.dp, vertical = 1.5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = routePillText,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = routePillColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    lineHeight = 12.sp
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "设备详情",
                    tint = InterDeskTextSecondary.copy(alpha = 0.42f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun EmptyDeviceState(
    isScanning: Boolean,
    onQuickConnect: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = InterDeskSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Devices,
                    contentDescription = null,
                    tint = InterDeskTextSecondary,
                    modifier = Modifier.size(38.dp)
                )
                Text(
                    text = if (isScanning) "正在扫描局域网可控设备…" else "暂无设备",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InterDeskTextPrimary
                )
                Text(
                    text = "请确认被控端 InterDesk 已启动并与本机处于同一局域网，或切换到「快速连接」手动连接。",
                    fontSize = 12.5.sp,
                    color = InterDeskTextSecondary,
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = onQuickConnect,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = InterDeskAccent)
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("前往快速连接", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
