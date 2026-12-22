package com.interdesk.android.viewer.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.AppCoordinator
import com.interdesk.android.viewer.transport.InternetServiceSettings
import com.interdesk.android.viewer.ui.theme.InterDeskAccent
import com.interdesk.android.viewer.ui.theme.InterDeskBg
import com.interdesk.android.viewer.ui.theme.InterDeskGreen
import com.interdesk.android.viewer.ui.theme.InterDeskOrange
import com.interdesk.android.viewer.ui.theme.InterDeskRed
import com.interdesk.android.viewer.ui.theme.InterDeskSurface
import com.interdesk.android.viewer.ui.theme.InterDeskSurfaceElevated
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import com.interdesk.android.viewer.ui.theme.InterDeskTextSecondary
import com.interdesk.protocol.CloudBoundDevice
import com.interdesk.protocol.CloudPasswordResetMethod
import com.interdesk.protocol.CloudTotpSetupResponse
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CloudAccountScreen(
    coordinator: AppCoordinator,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }
    val session by coordinator.cloudAccount.session.collectAsState()
    val boundDevices by coordinator.cloudAccount.boundDevices.collectAsState()

    if (session == null) {
        CloudAuthFormView(coordinator, onBack)
    } else {
        CloudSignedInView(coordinator, session!!, boundDevices, onBack)
    }
}

@Composable
private fun CloudAuthFormView(coordinator: AppCoordinator, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var apiUrl by remember { mutableStateOf(coordinator.cloudAccount.defaultApiBaseUrl()) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0=密码登录, 1=邮箱登录, 2=注册, 3=找回密码
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var emailCode by remember { mutableStateOf("") }
    var resetMethod by remember { mutableStateOf(CloudPasswordResetMethod.EMAIL_CODE) }
    var resetCode by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    var isBusy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var infoMsg by remember { mutableStateOf<String?>(null) }
    var emailCooldown by remember { mutableIntStateOf(0) }

    LaunchedEffect(emailCooldown) {
        if (emailCooldown > 0) {
            delay(1000L)
            emailCooldown--
        }
    }

    val tabs = listOf("密码登录", "邮箱登录", "注册账号", "找回密码")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterDeskBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = InterDeskTextPrimary)
                }
            }
            Text(
                text = "云端账号",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = InterDeskTextPrimary
            )
        }

        OutlinedTextField(
            value = apiUrl,
            onValueChange = { apiUrl = it },
            label = { Text("云端服务地址") },
            placeholder = { Text("https://ccvcv.top:39723") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = cloudFieldColors()
        )

        ScrollableTabRow(
            selectedTabIndex = selectedTab,
            containerColor = InterDeskSurface,
            edgePadding = 4.dp,
            modifier = Modifier.clip(RoundedCornerShape(12.dp))
        ) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = {
                        selectedTab = idx
                        errorMsg = null
                        infoMsg = null
                    },
                    text = { Text(label, fontSize = 13.sp) }
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (selectedTab) {
                    0 -> {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it; errorMsg = null },
                            label = { Text("用户名或邮箱") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = cloudFieldColors()
                        )
                        PasswordField(
                            value = password,
                            onValueChange = { password = it; errorMsg = null },
                            label = "登录密码",
                            showPassword = showPassword,
                            onToggleVisibility = { showPassword = !showPassword }
                        )
                        SubmitButton(text = "登录", isBusy = isBusy) {
                            scope.launch {
                                isBusy = true; errorMsg = null; infoMsg = null
                                runCatching {
                                    coordinator.cloudAccount.login(apiUrl, username, password)
                                }.onSuccess {
                                    launch { coordinator.provisionInternetFromCloud(forceReconfigure = false) }
                                }.onFailure { errorMsg = it.message ?: "登录失败" }
                                isBusy = false
                            }
                        }
                    }

                    1 -> {
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it; errorMsg = null },
                            label = { Text("邮箱地址") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.fillMaxWidth(),
                            colors = cloudFieldColors()
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = emailCode,
                                onValueChange = { emailCode = it.take(10); errorMsg = null },
                                label = { Text("6 位验证码") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                colors = cloudFieldColors()
                            )
                            OutlinedButton(
                                enabled = !isBusy && emailCooldown == 0,
                                onClick = {
                                    scope.launch {
                                        isBusy = true; errorMsg = null; infoMsg = null
                                        runCatching {
                                            val res = coordinator.cloudAccount.sendEmailCode(apiUrl, email, "login")
                                            emailCooldown = res.cooldownSeconds.coerceAtLeast(30)
                                            infoMsg = res.message.ifBlank { "验证码已发送，请查收邮件" }
                                        }.onFailure { errorMsg = it.message ?: "发送失败" }
                                        isBusy = false
                                    }
                                }
                            ) {
                                Text(if (emailCooldown > 0) "${emailCooldown}s" else "发送验证码", fontSize = 12.sp)
                            }
                        }
                        SubmitButton(text = "验证码登录", isBusy = isBusy) {
                            scope.launch {
                                isBusy = true; errorMsg = null; infoMsg = null
                                runCatching {
                                    coordinator.cloudAccount.loginWithEmailCode(apiUrl, email, emailCode)
                                }.onSuccess {
                                    launch { coordinator.provisionInternetFromCloud(forceReconfigure = false) }
                                }.onFailure { errorMsg = it.message ?: "登录失败" }
                                isBusy = false
                            }
                        }
                    }

                    2 -> {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it; errorMsg = null },
                            label = { Text("用户名") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = cloudFieldColors()
                        )
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text("显示昵称（选填）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = cloudFieldColors()
                        )
                        PasswordField(
                            value = password,
                            onValueChange = { password = it; errorMsg = null },
                            label = "设置密码",
                            showPassword = showPassword,
                            onToggleVisibility = { showPassword = !showPassword }
                        )
                        SubmitButton(text = "注册并登录", isBusy = isBusy) {
                            scope.launch {
                                isBusy = true; errorMsg = null; infoMsg = null
                                runCatching {
                                    coordinator.cloudAccount.register(apiUrl, username, password, displayName)
                                }.onSuccess {
                                    launch { coordinator.provisionInternetFromCloud(forceReconfigure = false) }
                                }.onFailure { errorMsg = it.message ?: "注册失败" }
                                isBusy = false
                            }
                        }
                    }

                    3 -> {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it; errorMsg = null },
                            label = { Text("账号用户名") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = cloudFieldColors()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CloudPasswordResetMethod.entries.forEach { method ->
                                FilterChip(
                                    selected = resetMethod == method,
                                    onClick = { resetMethod = method },
                                    label = { Text(method.label, fontSize = 11.sp) }
                                )
                            }
                        }
                        if (resetMethod == CloudPasswordResetMethod.EMAIL_CODE) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = email,
                                    onValueChange = { email = it },
                                    label = { Text("已绑定邮箱") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    colors = cloudFieldColors()
                                )
                                OutlinedButton(
                                    enabled = !isBusy && emailCooldown == 0,
                                    onClick = {
                                        scope.launch {
                                            isBusy = true; errorMsg = null; infoMsg = null
                                            runCatching {
                                                val res = coordinator.cloudAccount.sendEmailCode(apiUrl, email, "reset_password")
                                                emailCooldown = res.cooldownSeconds.coerceAtLeast(30)
                                                infoMsg = res.message.ifBlank { "重置验证码已发送" }
                                            }.onFailure { errorMsg = it.message ?: "发送失败" }
                                            isBusy = false
                                        }
                                    }
                                ) {
                                    Text(if (emailCooldown > 0) "${emailCooldown}s" else "发码", fontSize = 12.sp)
                                }
                            }
                        }
                        OutlinedTextField(
                            value = resetCode,
                            onValueChange = { resetCode = it; errorMsg = null },
                            label = { Text(resetMethod.placeholder) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = cloudFieldColors()
                        )
                        PasswordField(
                            value = newPassword,
                            onValueChange = { newPassword = it; errorMsg = null },
                            label = "新密码",
                            showPassword = showPassword,
                            onToggleVisibility = { showPassword = !showPassword }
                        )
                        SubmitButton(text = "重置密码", isBusy = isBusy) {
                            scope.launch {
                                isBusy = true; errorMsg = null; infoMsg = null
                                runCatching {
                                    coordinator.cloudAccount.resetPassword(
                                        apiUrl, username, resetMethod.rawValue, resetCode, newPassword
                                    )
                                    infoMsg = "密码重置成功，请使用新密码登录。"
                                    selectedTab = 0
                                }.onFailure { errorMsg = it.message ?: "重置失败" }
                                isBusy = false
                            }
                        }
                    }
                }

                if (errorMsg != null) {
                    Text(text = errorMsg!!, fontSize = 12.sp, color = InterDeskRed)
                }
                if (infoMsg != null) {
                    Text(text = infoMsg!!, fontSize = 12.sp, color = InterDeskGreen)
                }
            }
        }
    }
}

@Composable
private fun CloudSignedInView(
    coordinator: AppCoordinator,
    session: com.interdesk.protocol.CloudStoredSession,
    boundDevices: List<CloudBoundDevice>,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localDeviceId = remember { coordinator.trustStore.localControllerDeviceId() }
    val isSyncingInternet by coordinator.isSyncingInternet.collectAsState()
    val internetSyncHint by coordinator.internetSyncHint.collectAsState()
    val internetSyncIsError by coordinator.internetSyncIsError.collectAsState()
    val wanState by coordinator.wanRegistry.state.collectAsState()

    var isBusy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    var aliasTarget by remember { mutableStateOf<CloudBoundDevice?>(null) }
    var unbindTarget by remember { mutableStateOf<CloudBoundDevice?>(null) }
    var showBindEmailDialog by remember { mutableStateOf(false) }
    var totpSetupData by remember { mutableStateOf<CloudTotpSetupResponse?>(null) }
    var showDisableTotpDialog by remember { mutableStateOf(false) }

    val user = session.user
    val localBound = boundDevices.any { it.deviceId.equals(localDeviceId, ignoreCase = true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterDeskBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = InterDeskTextPrimary)
                }
            }
            Text(
                text = "云端账号",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = InterDeskTextPrimary,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                enabled = !isBusy && !isSyncingInternet,
                onClick = {
                    scope.launch {
                        isBusy = true
                        if (!wanState.isOnline) {
                            coordinator.provisionInternetFromCloud(forceReconfigure = false)
                        } else {
                            runCatching { coordinator.cloudAccount.refreshProfileAndDevices() }
                                .onSuccess { statusMsg = "已刷新账号与设备列表"; isError = false }
                                .onFailure { statusMsg = it.message; isError = true }
                        }
                        isBusy = false
                    }
                }
            ) {
                if (isBusy || isSyncingInternet) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = InterDeskTextSecondary)
            }
            IconButton(
                onClick = { scope.launch { coordinator.logoutCloudAccount() } }
            ) {
                Icon(Icons.Rounded.Logout, contentDescription = "退出登录", tint = InterDeskRed)
            }
        }

        // User Profile Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val indigoAccent = Color(0xFF5856D6)
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(indigoAccent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            tint = indigoAccent,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                text = user.effectiveDisplayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = InterDeskTextPrimary
                            )
                            Surface(
                                color = InterDeskGreen.copy(alpha = 0.16f),
                                shape = CircleShape
                            ) {
                                Text(
                                    text = "已登录",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = InterDeskGreen,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "@${user.username} · ${session.normalizedApiBaseUrl}",
                            fontSize = 12.sp,
                            color = InterDeskTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showBindEmailDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Email, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (user.effectiveEmail.isEmpty()) "绑定邮箱" else "更换邮箱",
                            fontSize = 12.sp
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            if (user.totpEnabled) {
                                showDisableTotpDialog = true
                            } else {
                                scope.launch {
                                    isBusy = true
                                    runCatching { coordinator.cloudAccount.setupTotp() }
                                        .onSuccess { totpSetupData = it }
                                        .onFailure { statusMsg = it.message; isError = true }
                                    isBusy = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Rounded.Security,
                            contentDescription = null,
                            tint = if (user.totpEnabled) InterDeskGreen else InterDeskAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (user.totpEnabled) "已开 2FA" else "开启 2FA",
                            fontSize = 12.sp
                        )
                    }
                }
                if (user.effectiveEmail.isNotEmpty()) {
                    Text(text = "绑定邮箱：${user.effectiveEmail}", fontSize = 12.sp, color = InterDeskTextSecondary)
                }
            }
        }

        if (internetSyncHint != null) {
            Surface(
                color = (if (internetSyncIsError) InterDeskRed else InterDeskAccent).copy(alpha = 0.12f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isSyncingInternet) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = InterDeskAccent)
                    }
                    Text(
                        text = internetSyncHint!!,
                        fontSize = 12.sp,
                        color = if (internetSyncIsError) InterDeskRed else InterDeskTextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (!isSyncingInternet && !wanState.isOnline) {
                        TextButton(onClick = {
                            scope.launch { coordinator.provisionInternetFromCloud(forceReconfigure = true) }
                        }) {
                            Text("重试", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (statusMsg != null) {
            Text(
                text = statusMsg!!,
                fontSize = 12.sp,
                color = if (isError) InterDeskRed else InterDeskGreen
            )
        }

        // Bind current Android device card
        if (!localBound) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("本机尚未绑定到云账号", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = InterDeskTextPrimary)
                        Text(
                            text = if (wanState.isOnline) "外网已在线，点击即可绑定本机" else "点击将自动拉取外网配置、注册并绑定本机",
                            fontSize = 12.sp,
                            color = InterDeskTextSecondary
                        )
                    }
                    Button(
                        enabled = !isBusy && !isSyncingInternet,
                        onClick = {
                            scope.launch {
                                isBusy = true
                                coordinator.bindCurrentDeviceWithAutoProvision()
                                    .onSuccess { statusMsg = it; isError = false }
                                    .onFailure { statusMsg = it.message; isError = true }
                                isBusy = false
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.AddLink, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("绑定", fontSize = 12.sp)
                    }
                }
            }
        }

        // Bound devices list
        Text(
            text = "已绑定设备 (${boundDevices.size})",
            style = MaterialTheme.typography.labelLarge,
            color = InterDeskTextSecondary
        )

        if (boundDevices.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
            ) {
                Text(
                    text = "当前账号暂无绑定设备。",
                    fontSize = 13.sp,
                    color = InterDeskTextSecondary,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            boundDevices.forEach { dev ->
                val isSelf = dev.deviceId.equals(localDeviceId, ignoreCase = true)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = InterDeskSurface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (dev.online) InterDeskGreen else InterDeskTextSecondary.copy(alpha = 0.45f))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = dev.effectiveDisplayName,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = InterDeskTextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isSelf) {
                                    Surface(color = InterDeskAccent.copy(alpha = 0.18f), shape = RoundedCornerShape(4.dp)) {
                                        Text(
                                            text = "本机",
                                            fontSize = 10.sp,
                                            color = InterDeskAccent,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = InternetServiceSettings.formatPublicId(dev.publicId).ifEmpty { dev.deviceId.take(12) },
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = InterDeskTextSecondary
                            )
                        }
                        if (!isSelf && dev.publicId.filter { it.isDigit() }.length == 10) {
                            IconButton(
                                onClick = {
                                    val digits = dev.publicId.filter { it.isDigit() }
                                    val savedPwd = coordinator.trustStore.loadPassword("wan:$digits")
                                    coordinator.connectWan(digits, dev.effectiveDisplayName, savedPwd, true)
                                }
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "连接", tint = InterDeskAccent)
                            }
                        }
                        IconButton(onClick = { aliasTarget = dev }) {
                            Icon(Icons.Rounded.Edit, contentDescription = "修改备注", tint = InterDeskTextSecondary)
                        }
                        IconButton(onClick = { unbindTarget = dev }) {
                            Icon(Icons.Rounded.LinkOff, contentDescription = "解绑", tint = InterDeskRed.copy(alpha = 0.85f))
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    // Alias edit dialog
    aliasTarget?.let { target ->
        var input by remember(target.deviceId) { mutableStateOf(target.trimmedAlias.ifEmpty { target.deviceName }) }
        AlertDialog(
            onDismissRequest = { aliasTarget = null },
            containerColor = InterDeskSurface,
            title = { Text("修改设备备注") },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(64) },
                    label = { Text("备注名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        runCatching { coordinator.cloudAccount.updateDeviceAlias(target.deviceId, input) }
                            .onSuccess { statusMsg = "备注已更新"; isError = false }
                            .onFailure { statusMsg = it.message; isError = true }
                    }
                    aliasTarget = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { aliasTarget = null }) { Text("取消") } }
        )
    }

    // Unbind confirm dialog
    unbindTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { unbindTarget = null },
            containerColor = InterDeskSurface,
            title = { Text("解除设备绑定") },
            text = { Text("确定要从当前账号解绑「${target.effectiveDisplayName}」吗？") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = InterDeskRed),
                    onClick = {
                        scope.launch {
                            runCatching { coordinator.cloudAccount.unbindDevice(target.deviceId) }
                                .onSuccess { statusMsg = "已解除绑定"; isError = false }
                                .onFailure { statusMsg = it.message; isError = true }
                        }
                        unbindTarget = null
                    }
                ) { Text("确认解绑") }
            },
            dismissButton = { TextButton(onClick = { unbindTarget = null }) { Text("取消") } }
        )
    }

    // Bind email dialog
    if (showBindEmailDialog) {
        var emailInput by remember { mutableStateOf(user.effectiveEmail) }
        var codeInput by remember { mutableStateOf("") }
        var dialogErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showBindEmailDialog = false },
            containerColor = InterDeskSurface,
            title = { Text("绑定邮箱") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = emailInput,
                        onValueChange = { emailInput = it },
                        label = { Text("邮箱地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = { codeInput = it.take(10) },
                            label = { Text("验证码") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    coordinator.cloudAccount.sendEmailCode(session.apiBaseUrl, emailInput, "bind_email")
                                    dialogErr = "验证码已发送"
                                }.onFailure { dialogErr = it.message }
                            }
                        }) { Text("发码") }
                    }
                    dialogErr?.let { Text(it, fontSize = 12.sp, color = InterDeskOrange) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        runCatching { coordinator.cloudAccount.bindEmail(emailInput, codeInput) }
                            .onSuccess {
                                statusMsg = "邮箱绑定成功"; isError = false
                                showBindEmailDialog = false
                            }
                            .onFailure { dialogErr = it.message }
                    }
                }) { Text("确认绑定") }
            },
            dismissButton = { TextButton(onClick = { showBindEmailDialog = false }) { Text("取消") } }
        )
    }

    // TOTP Setup dialog
    totpSetupData?.let { setup ->
        var verifyCode by remember { mutableStateOf("") }
        var dialogErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { totpSetupData = null },
            containerColor = InterDeskSurface,
            title = { Text("启用动态口令 (2FA)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("请在验证器应用中手动添加以下密钥，并输入 6 位动态口令验证：", fontSize = 12.sp, color = InterDeskTextSecondary)
                    Surface(color = InterDeskSurfaceElevated, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = setup.secret,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                color = InterDeskTextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("TOTP", setup.secret))
                                dialogErr = "已复制密钥"
                            }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "复制", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    OutlinedTextField(
                        value = verifyCode,
                        onValueChange = { verifyCode = it.filter { c -> c.isDigit() }.take(6) },
                        label = { Text("6 位动态口令") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    dialogErr?.let { Text(it, fontSize = 12.sp, color = InterDeskOrange) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        runCatching { coordinator.cloudAccount.enableTotp(verifyCode) }
                            .onSuccess {
                                statusMsg = "动态口令已启用"; isError = false
                                totpSetupData = null
                            }
                            .onFailure { dialogErr = it.message }
                    }
                }) { Text("验证并启用") }
            },
            dismissButton = { TextButton(onClick = { totpSetupData = null }) { Text("取消") } }
        )
    }

    // Disable TOTP dialog
    if (showDisableTotpDialog) {
        var pwd by remember { mutableStateOf("") }
        var dialogErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showDisableTotpDialog = false },
            containerColor = InterDeskSurface,
            title = { Text("关闭动态口令") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it },
                        label = { Text("请输入账号密码确认") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    dialogErr?.let { Text(it, fontSize = 12.sp, color = InterDeskRed) }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = InterDeskRed),
                    onClick = {
                        scope.launch {
                            runCatching { coordinator.cloudAccount.disableTotp(pwd) }
                                .onSuccess {
                                    statusMsg = "已关闭动态口令"; isError = false
                                    showDisableTotpDialog = false
                                }
                                .onFailure { dialogErr = it.message }
                        }
                    }
                ) { Text("确认关闭") }
            },
            dismissButton = { TextButton(onClick = { showDisableTotpDialog = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    showPassword: Boolean,
    onToggleVisibility: () -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = onToggleVisibility) {
                Icon(
                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = null
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
        colors = cloudFieldColors()
    )
}

@Composable
private fun SubmitButton(text: String, isBusy: Boolean, onClick: () -> Unit) {
    Button(
        enabled = !isBusy,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = InterDeskAccent)
    ) {
        if (isBusy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
        } else {
            Text(text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
    }
}

@Composable
private fun cloudFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = InterDeskAccent,
    unfocusedBorderColor = InterDeskSurfaceElevated,
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent
)
