package com.interdesk.android.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.AppCoordinator
import com.interdesk.android.viewer.transport.AppUpdateRelease
import com.interdesk.android.viewer.transport.AppUpdateState
import com.interdesk.android.viewer.ui.theme.InterDeskAccent
import com.interdesk.android.viewer.ui.theme.InterDeskGreen
import com.interdesk.android.viewer.ui.theme.InterDeskOrange
import com.interdesk.android.viewer.ui.theme.InterDeskRed
import com.interdesk.android.viewer.ui.theme.InterDeskSurface
import com.interdesk.android.viewer.ui.theme.InterDeskSurfaceElevated
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import com.interdesk.android.viewer.ui.theme.InterDeskTextSecondary
import kotlin.math.roundToInt

@Composable
fun AppUpdateDialogHost(coordinator: AppCoordinator) {
    val visible by coordinator.updater.dialogVisible.collectAsState()
    val state by coordinator.updater.state.collectAsState()
    if (!visible) return

    when (val s = state) {
        is AppUpdateState.Checking -> {
            AlertDialog(
                onDismissRequest = { coordinator.updater.dismissDialog() },
                containerColor = InterDeskSurface,
                shape = RoundedCornerShape(22.dp),
                title = { Text("正在检查更新", color = InterDeskTextPrimary, fontWeight = FontWeight.SemiBold) },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(vertical = 6.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.2.dp,
                            color = InterDeskAccent
                        )
                        Text(
                            text = "正在从 GitHub 获取最新版本信息…",
                            fontSize = 13.5.sp,
                            color = InterDeskTextSecondary
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { coordinator.updater.dismissDialog() }) {
                        Text("后台运行")
                    }
                }
            )
        }

        is AppUpdateState.UpdateAvailable -> {
            val rel = s.release
            AlertDialog(
                onDismissRequest = { coordinator.updater.dismissDialog() },
                containerColor = InterDeskSurface,
                shape = RoundedCornerShape(22.dp),
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = InterDeskAccent,
                        modifier = Modifier.size(28.dp)
                    )
                },
                title = {
                    Text(
                        text = "发现新版本 ${rel.tagName}",
                        color = InterDeskTextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        VersionDiffBadge(
                            currentVersion = coordinator.updater.currentVersionName,
                            release = rel
                        )
                        ReleaseNotesBox(rel.releaseNotes)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            TextButton(onClick = { coordinator.updater.ignoreRelease(rel.tagName) }) {
                                Text("忽略此版本", fontSize = 12.sp, color = InterDeskTextSecondary)
                            }
                            TextButton(onClick = { coordinator.updater.openReleaseInBrowser(rel.htmlUrl) }) {
                                Icon(
                                    imageVector = Icons.Rounded.OpenInBrowser,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = InterDeskTextSecondary
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("GitHub 页面", fontSize = 12.sp, color = InterDeskTextSecondary)
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { coordinator.updater.startDownload(rel) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InterDeskAccent)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("立即更新")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { coordinator.updater.dismissDialog() }) {
                        Text("稍后再说")
                    }
                }
            )
        }

        is AppUpdateState.Downloading -> {
            val rel = s.release
            val pct = if (s.progress >= 0f) (s.progress * 100f).roundToInt() else -1
            AlertDialog(
                onDismissRequest = { coordinator.updater.dismissDialog() },
                containerColor = InterDeskSurface,
                shape = RoundedCornerShape(22.dp),
                title = {
                    Text(
                        text = "正在下载 ${rel.tagName}",
                        color = InterDeskTextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (s.progress >= 0f) {
                            LinearProgressIndicator(
                                progress = { s.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = InterDeskAccent,
                                trackColor = InterDeskSurfaceElevated
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = InterDeskAccent,
                                trackColor = InterDeskSurfaceElevated
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatTransferProgress(s.downloadedBytes, s.totalBytes),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = InterDeskTextSecondary
                            )
                            if (pct >= 0) {
                                Text(
                                    text = "$pct%",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    color = InterDeskAccent
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { coordinator.updater.dismissDialog() }) {
                        Text("后台下载")
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        coordinator.updater.cancelDownload()
                        coordinator.updater.dismissDialog()
                    }) {
                        Text("取消", color = InterDeskRed)
                    }
                }
            )
        }

        is AppUpdateState.ReadyToInstall -> {
            val rel = s.release
            AlertDialog(
                onDismissRequest = { coordinator.updater.dismissDialog() },
                containerColor = InterDeskSurface,
                shape = RoundedCornerShape(22.dp),
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = InterDeskGreen,
                        modifier = Modifier.size(28.dp)
                    )
                },
                title = {
                    Text(
                        text = "安装包已就绪",
                        color = InterDeskTextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                },
                text = {
                    Text(
                        text = "InterDesk ${rel.tagName} 已下载完成" +
                            if (!rel.expectedSha256.isNullOrBlank()) "并通过 SHA-256 完整性校验，点击即可覆盖升级安装。"
                            else "，点击即可覆盖升级安装。",
                        fontSize = 13.5.sp,
                        color = InterDeskTextSecondary
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { coordinator.updater.installNow() },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InterDeskGreen)
                    ) {
                        Text("立即安装", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { coordinator.updater.dismissDialog() }) {
                        Text("稍后安装")
                    }
                }
            )
        }

        is AppUpdateState.PermissionRequired -> {
            AlertDialog(
                onDismissRequest = { coordinator.updater.dismissDialog() },
                containerColor = InterDeskSurface,
                shape = RoundedCornerShape(22.dp),
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = InterDeskOrange,
                        modifier = Modifier.size(28.dp)
                    )
                },
                title = {
                    Text(
                        text = "需要安装应用权限",
                        color = InterDeskTextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                },
                text = {
                    Text(
                        text = "请在系统设置中开启「允许安装来自此来源的应用」，授权后返回 InterDesk 将自动继续安装 ${s.release.tagName}。",
                        fontSize = 13.5.sp,
                        color = InterDeskTextSecondary
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { coordinator.updater.openInstallPermissionSettings() },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InterDeskAccent)
                    ) {
                        Text("前往授权")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { coordinator.updater.dismissDialog() }) {
                        Text("取消")
                    }
                }
            )
        }

        is AppUpdateState.Error -> {
            val rel = s.release
            AlertDialog(
                onDismissRequest = { coordinator.updater.dismissDialog() },
                containerColor = InterDeskSurface,
                shape = RoundedCornerShape(22.dp),
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = InterDeskRed,
                        modifier = Modifier.size(28.dp)
                    )
                },
                title = {
                    Text(
                        text = "更新失败",
                        color = InterDeskTextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp
                    )
                },
                text = {
                    Text(text = s.message, fontSize = 13.5.sp, color = InterDeskTextSecondary)
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (rel != null) coordinator.updater.startDownload(rel)
                            else coordinator.updater.checkForUpdates(manual = true)
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InterDeskAccent)
                    ) {
                        Text("重试")
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            coordinator.updater.openReleaseInBrowser(rel?.htmlUrl.orEmpty())
                        }) {
                            Text("浏览器打开")
                        }
                        TextButton(onClick = { coordinator.updater.dismissDialog() }) {
                            Text("关闭")
                        }
                    }
                }
            )
        }

        else -> Unit
    }
}

@Composable
private fun VersionDiffBadge(currentVersion: String, release: AppUpdateRelease) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            color = InterDeskAccent.copy(alpha = 0.14f),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(
                text = "v$currentVersion → v${release.versionName}",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                color = InterDeskAccent,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        if (release.formattedSize.isNotEmpty()) {
            Text(
                text = release.formattedSize,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = InterDeskTextSecondary
            )
        }
    }
}

@Composable
private fun ReleaseNotesBox(rawNotes: String) {
    val cleaned = rawNotes
        .lineSequence()
        .map { line ->
            line.trim()
                .removePrefix("### ")
                .removePrefix("## ")
                .removePrefix("# ")
                .replace("**", "")
                .replace("`", "")
        }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
        .ifBlank { "包含稳定性与体验优化，建议更新至最新版本。" }

    Surface(
        color = InterDeskSurfaceElevated.copy(alpha = 0.65f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.6.dp, InterDeskTextSecondary.copy(alpha = 0.14f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 200.dp)
    ) {
        Text(
            text = cleaned,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = InterDeskTextPrimary,
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(12.dp)
        )
    }
}

private fun formatTransferProgress(downloaded: Long, total: Long): String {
    val dMb = downloaded / (1024.0 * 1024.0)
    return if (total > 0L) {
        val tMb = total / (1024.0 * 1024.0)
        String.format("%.1f MB / %.1f MB", dMb, tMb)
    } else {
        String.format("%.1f MB", dMb)
    }
}
