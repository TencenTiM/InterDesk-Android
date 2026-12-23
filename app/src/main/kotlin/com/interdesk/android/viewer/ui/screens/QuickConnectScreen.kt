package com.interdesk.android.viewer.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.AppCoordinator
import com.interdesk.android.viewer.transport.InternetServiceSettings
import com.interdesk.android.viewer.transport.WanRegistryConnectionState
import com.interdesk.android.viewer.ui.components.LiquidGlassSwitch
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

private sealed class ParsedQuickTarget {
    data object Empty : ParsedQuickTarget()
    data class WanCode(val digits: String) : ParsedQuickTarget()
    data class IncompleteWanCode(val digits: String) : ParsedQuickTarget()
    data class LanHost(val host: String, val port: Int) : ParsedQuickTarget()
}

private fun parseQuickTarget(raw: String): ParsedQuickTarget {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ParsedQuickTarget.Empty

    // Digits + spaces/hyphens only -> treat as WAN 10-digit public device code
    val looksLikeDeviceCode = trimmed.all { it.isDigit() || it == ' ' || it == '-' }
    if (looksLikeDeviceCode) {
        val digits = trimmed.filter { it.isDigit() }
        return when {
            digits.isEmpty() -> ParsedQuickTarget.Empty
            digits.length == 10 -> ParsedQuickTarget.WanCode(digits)
            else -> ParsedQuickTarget.IncompleteWanCode(digits)
        }
    }

    val (host, port) = parseHostAndOptionalPort(trimmed)
    return if (host.isEmpty()) ParsedQuickTarget.Empty else ParsedQuickTarget.LanHost(host, port)
}

@Composable
fun QuickConnectScreen(coordinator: AppCoordinator) {
    val cloudSession by coordinator.cloudAccount.session.collectAsState()
    val wanState by coordinator.wanRegistry.state.collectAsState()
    val recentHosts by coordinator.trustStore.recentHosts.collectAsState()
    val unifiedDevices by coordinator.unifiedDevices.collectAsState()
    val prefillHost by coordinator.quickConnectHost.collectAsState()
    val prefillPub by coordinator.quickConnectPublicId.collectAsState()

    var targetInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var rememberPassword by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val parsedTarget = remember(targetInput) { parseQuickTarget(targetInput) }

    LaunchedEffect(prefillHost) {
        if (prefillHost.isNotBlank()) {
            targetInput = prefillHost
            val (parsedHost, parsedPort) = parseHostAndOptionalPort(prefillHost)
            val saved = coordinator.trustStore.loadPassword("$parsedHost:$parsedPort")
            if (saved.isNotEmpty()) passwordInput = saved
        }
    }
    LaunchedEffect(prefillPub) {
        if (prefillPub.isNotBlank()) {
            val digits = prefillPub.filter { it.isDigit() }
            targetInput = if (digits.length == 10) InternetServiceSettings.formatPublicId(digits) else prefillPub
            val saved = coordinator.trustStore.loadPassword("wan:$digits")
            if (saved.isNotEmpty()) passwordInput = saved
        }
    }

    val isDark = LocalInterDeskColors.current.isDark
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
    val signedIn = cloudSession != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterDeskBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Top-right TLS 1.3 pill + Large Title
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(modifier = Modifier.weight(1f))
            Surface(
                shape = CircleShape,
                color = InterDeskSurface,
                border = BorderStroke(0.7.dp, cardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = InterDeskTextSecondary,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "TLS 1.3",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InterDeskTextSecondary
                    )
                }
            }
        }

        Text(
            text = "发起连接",
            fontSize = 31.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
            color = InterDeskTextPrimary
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = InterDeskSurface,
            border = BorderStroke(0.7.dp, cardBorder),
            shadowElevation = if (isDark) 0.dp else 1.5.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Unified smart input supporting BOTH 10-digit WAN device code and LAN IP/hostname
                OutlinedTextField(
                    value = targetInput,
                    onValueChange = { raw ->
                        targetInput = raw
                        errorMessage = null
                        when (val parsed = parseQuickTarget(raw)) {
                            is ParsedQuickTarget.WanCode -> {
                                val matched = unifiedDevices.firstOrNull {
                                    it.publicId.filter { c -> c.isDigit() } == parsed.digits
                                }
                                val saved = coordinator.trustStore.loadDevicePassword(
                                    hostKey = "wan:${parsed.digits}",
                                    deviceId = matched?.deviceId.orEmpty(),
                                    publicId = parsed.digits
                                )
                                if (saved.isNotEmpty() && passwordInput.isEmpty()) passwordInput = saved
                            }
                            is ParsedQuickTarget.LanHost -> {
                                val matched = unifiedDevices.firstOrNull {
                                    it.lanHost.equals(parsed.host, ignoreCase = true) && it.lanPort == parsed.port
                                }
                                val saved = coordinator.trustStore.loadDevicePassword(
                                    hostKey = "${parsed.host}:${parsed.port}",
                                    deviceId = matched?.deviceId.orEmpty(),
                                    publicId = matched?.publicId.orEmpty()
                                )
                                if (saved.isNotEmpty() && passwordInput.isEmpty()) passwordInput = saved
                            }
                            else -> Unit
                        }
                    },
                    label = { Text("设备码 / IP 或域名") },
                    placeholder = { Text("10 位外网设备码 或 192.168.1.100") },
                    singleLine = true,
                    trailingIcon = {
                        val badge: Pair<String, Color>? = when (parsedTarget) {
                            is ParsedQuickTarget.WanCode -> "外网" to InterDeskGreen
                            is ParsedQuickTarget.LanHost -> "局域网" to InterDeskAccent
                            else -> null
                        }
                        if (badge != null) {
                            Surface(
                                color = badge.second.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.padding(end = 10.dp)
                            ) {
                                Text(
                                    text = badge.first,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = badge.second,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                    },
                    supportingText = {
                        when (parsedTarget) {
                            is ParsedQuickTarget.WanCode -> Text(
                                text = "外网设备码 · ${InternetServiceSettings.formatPublicId(parsedTarget.digits)}",
                                fontFamily = FontFamily.Monospace,
                                color = InterDeskGreen
                            )
                            is ParsedQuickTarget.IncompleteWanCode -> Text(
                                text = if (parsedTarget.digits.length < 10) {
                                    "设备码 ${parsedTarget.digits.length}/10 位（或输入带小数点的局域网 IP）"
                                } else {
                                    "设备码为 10 位数字（当前 ${parsedTarget.digits.length} 位）"
                                },
                                color = InterDeskTextSecondary
                            )
                            is ParsedQuickTarget.LanHost -> Text(
                                text = if (parsedTarget.port == 50002) "局域网直连 · ${parsedTarget.host}"
                                else "局域网直连 · ${parsedTarget.host}:${parsedTarget.port}",
                                fontFamily = FontFamily.Monospace,
                                color = InterDeskAccent
                            )
                            ParsedQuickTarget.Empty -> Unit
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )

                // Show WAN account status banner only when user enters a device code and account/WAN is not ready
                val enteringWanCode = parsedTarget is ParsedQuickTarget.WanCode || parsedTarget is ParsedQuickTarget.IncompleteWanCode
                if (enteringWanCode && (!signedIn || wanState !is WanRegistryConnectionState.Online)) {
                    val statusColor = when {
                        !signedIn -> InterDeskOrange
                        wanState is WanRegistryConnectionState.Connecting -> InterDeskOrange
                        else -> InterDeskRed
                    }
                    Surface(
                        color = statusColor.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = when {
                                    !signedIn -> "使用外网设备码需先登录云端账号"
                                    wanState is WanRegistryConnectionState.Connecting -> "正在连接外网服务…"
                                    wanState is WanRegistryConnectionState.Failed -> (wanState as WanRegistryConnectionState.Failed).message
                                    else -> "正在同步账号外网服务…"
                                },
                                fontSize = 12.sp,
                                color = statusColor,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { coordinator.openCloudAccount() }) {
                                Text(if (!signedIn) "去登录" else "账号状态", fontSize = 12.sp)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = passwordInput,
                    onValueChange = { passwordInput = it },
                    label = { Text("连接密码（无密码可留空）") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "记住连接密码",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InterDeskTextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    LiquidGlassSwitch(
                        checked = rememberPassword,
                        onCheckedChange = { rememberPassword = it },
                        surroundingColor = InterDeskSurface
                    )
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        fontSize = 12.sp,
                        color = InterDeskRed
                    )
                }

                Button(
                    onClick = {
                        when (val target = parseQuickTarget(targetInput)) {
                            ParsedQuickTarget.Empty -> {
                                errorMessage = "请输入 10 位外网设备码、局域网 IP 或域名"
                            }
                            is ParsedQuickTarget.IncompleteWanCode -> {
                                errorMessage = "请输入完整的 10 位外网设备码，或输入正确的局域网 IP 地址"
                            }
                            is ParsedQuickTarget.WanCode -> {
                                if (!signedIn) {
                                    errorMessage = "请先登录云端账号以使用外网设备码连接"
                                    coordinator.openCloudAccount()
                                    return@Button
                                }
                                coordinator.connectWan(target.digits, "", passwordInput, rememberPassword)
                            }
                            is ParsedQuickTarget.LanHost -> {
                                coordinator.connectLan(target.host, target.port, passwordInput, rememberPassword)
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = InterDeskAccent)
                ) {
                    Text("立即连接", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }

        if (recentHosts.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.History, contentDescription = null, tint = InterDeskTextSecondary, modifier = Modifier.size(16.dp))
                Text(
                    text = "最近连接",
                    style = MaterialTheme.typography.labelLarge,
                    color = InterDeskTextSecondary
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recentHosts.take(6).forEach { entry ->
                    val entryPubDigits = entry.publicId.filter { it.isDigit() }
                    val liveMatch = unifiedDevices.firstOrNull { item ->
                        (entry.deviceId.isNotEmpty() && item.deviceId.equals(entry.deviceId, ignoreCase = true)) ||
                            (entryPubDigits.length == 10 && item.publicId.filter { it.isDigit() } == entryPubDigits) ||
                            (item.savedHostId != null && item.savedHostId == entry.id)
                    }
                    Surface(
                        onClick = {
                            if (liveMatch != null) {
                                coordinator.connectDevice(liveMatch)
                            } else if (entry.routeKind != com.interdesk.android.viewer.transport.HostRouteKind.LAN && entryPubDigits.length == 10) {
                                val pwd = coordinator.trustStore.loadDevicePassword(
                                    hostKey = "wan:$entryPubDigits",
                                    deviceId = entry.deviceId,
                                    publicId = entryPubDigits
                                )
                                coordinator.connectWan(entryPubDigits, entry.name, pwd, true)
                            } else if (entry.host.isNotBlank()) {
                                val pwd = coordinator.trustStore.loadDevicePassword(
                                    hostKey = "${entry.host}:${entry.port}",
                                    deviceId = entry.deviceId,
                                    publicId = entryPubDigits
                                )
                                coordinator.connectLan(entry.host, entry.port, pwd, true)
                            } else if (entryPubDigits.length == 10) {
                                val pwd = coordinator.trustStore.loadDevicePassword(
                                    hostKey = "wan:$entryPubDigits",
                                    deviceId = entry.deviceId,
                                    publicId = entryPubDigits
                                )
                                coordinator.connectWan(entryPubDigits, entry.name, pwd, true)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = InterDeskSurface,
                        border = BorderStroke(0.7.dp, cardBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = liveMatch?.displayName?.ifBlank { null }
                                        ?: entry.name.ifBlank { entry.host.ifBlank { entry.publicId } },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = InterDeskTextPrimary
                                )
                                Text(
                                    text = liveMatch?.primarySubtitle?.ifBlank { null } ?: if (entry.host.isNotBlank()) {
                                        if (entry.port == 50002) entry.host else "${entry.host}:${entry.port}"
                                    } else InternetServiceSettings.formatPublicId(entry.publicId),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = InterDeskTextSecondary
                                )
                            }
                            Surface(
                                color = InterDeskSurfaceElevated,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = liveMatch?.routeLabel ?: entry.routeKind.badgeLabel,
                                    fontSize = 11.sp,
                                    color = InterDeskTextSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.navigationBarsPadding().height(92.dp))
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = InterDeskAccent,
    unfocusedBorderColor = InterDeskSurfaceElevated,
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent
)

private fun parseHostAndOptionalPort(raw: String, defaultPort: Int = 50002): Pair<String, Int> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "" to defaultPort
    // Bracketed IPv6 with optional port: [::1]:50002
    if (trimmed.startsWith("[")) {
        val closeIdx = trimmed.indexOf(']')
        if (closeIdx > 1) {
            val host = trimmed.substring(1, closeIdx).trim()
            val rest = trimmed.substring(closeIdx + 1)
            val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } else null
            return host to (port ?: defaultPort)
        }
    }
    // Single colon (IPv4 or hostname with explicit :port)
    val colonIdx = trimmed.lastIndexOf(':')
    if (colonIdx > 0 && trimmed.indexOf(':') == colonIdx) {
        val port = trimmed.substring(colonIdx + 1).toIntOrNull()
        if (port != null && port in 1..65535) {
            return trimmed.substring(0, colonIdx).trim() to port
        }
    }
    return trimmed to defaultPort
}
