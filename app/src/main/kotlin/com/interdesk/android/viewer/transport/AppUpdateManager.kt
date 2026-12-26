package com.interdesk.android.viewer.transport

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.interdesk.android.viewer.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

@Serializable
private data class GitHubReleaseAssetDto(
    val name: String = "",
    val size: Long = 0L,
    val digest: String? = null,
    @SerialName("browser_download_url") val browserDownloadUrl: String = ""
)

@Serializable
private data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubReleaseAssetDto> = emptyList()
)

data class AppUpdateRelease(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val publishedAt: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256: String? = null
) {
    val formattedSize: String
        get() = when {
            apkSizeBytes <= 0L -> ""
            apkSizeBytes < 1024L * 1024L -> String.format("%.1f KB", apkSizeBytes / 1024.0)
            else -> String.format("%.1f MB", apkSizeBytes / (1024.0 * 1024.0))
        }
}

sealed class AppUpdateState {
    data object Idle : AppUpdateState()
    data class Checking(val manual: Boolean) : AppUpdateState()
    data class UpToDate(val currentVersion: String, val latestTag: String) : AppUpdateState()
    data class UpdateAvailable(val release: AppUpdateRelease) : AppUpdateState()
    data class Downloading(
        val release: AppUpdateRelease,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateState() {
        val progress: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else -1f
    }
    data class ReadyToInstall(val release: AppUpdateRelease, val apkFile: File) : AppUpdateState()
    data class PermissionRequired(val release: AppUpdateRelease, val apkFile: File) : AppUpdateState()
    data class Error(val message: String, val release: AppUpdateRelease? = null) : AppUpdateState()
}

/**
 * In-app updater powered directly by GitHub Releases (`TencenTiM/InterDesk-Android`),
 * with unauthenticated rate-limit redirect fallback, SHA-256 verification, and Android FileProvider install.
 */
class AppUpdateManager(
    context: Context,
    private val preferences: AppPreferences
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val updatesDir: File = File(appContext.cacheDir, "updates").apply { mkdirs() }

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private val _dialogVisible = MutableStateFlow(false)
    val dialogVisible: StateFlow<Boolean> = _dialogVisible.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    val currentVersionName: String get() = BuildConfig.VERSION_NAME

    fun checkForUpdates(manual: Boolean) {
        val cur = _state.value
        if (cur is AppUpdateState.Downloading) {
            if (manual) _dialogVisible.value = true
            return
        }
        if (cur is AppUpdateState.ReadyToInstall || cur is AppUpdateState.PermissionRequired) {
            if (manual) _dialogVisible.value = true
            return
        }
        if (cur is AppUpdateState.Checking) {
            if (manual) _dialogVisible.value = true
            return
        }

        checkJob?.cancel()
        _state.value = AppUpdateState.Checking(manual = manual)
        checkJob = scope.launch {
            try {
                val latest = fetchLatestGitHubRelease()
                if (latest == null) {
                    if (manual) {
                        _state.value = AppUpdateState.Error("未在 GitHub 上找到可用版本。")
                        _dialogVisible.value = true
                    } else {
                        _state.value = AppUpdateState.Idle
                    }
                    return@launch
                }

                if (compareSemVer(latest.versionName, currentVersionName) > 0) {
                    val alreadyDownloaded = findVerifiedCachedApk(latest)
                    if (alreadyDownloaded != null) {
                        _state.value = AppUpdateState.ReadyToInstall(latest, alreadyDownloaded)
                    } else {
                        _state.value = AppUpdateState.UpdateAvailable(latest)
                    }
                    val ignored = preferences.current.ignoredUpdateTag.equals(latest.tagName, ignoreCase = true)
                    if (manual || !ignored) {
                        _dialogVisible.value = true
                    }
                } else {
                    if (manual) {
                        _state.value = AppUpdateState.UpToDate(currentVersionName, latest.tagName)
                    } else {
                        _state.value = AppUpdateState.Idle
                    }
                }
            } catch (_: CancellationException) {
                if (_state.value is AppUpdateState.Checking) _state.value = AppUpdateState.Idle
            } catch (e: Exception) {
                if (manual) {
                    _state.value = AppUpdateState.Error(e.message ?: "检查更新失败，请检查网络连接。")
                    _dialogVisible.value = true
                } else {
                    _state.value = AppUpdateState.Idle
                }
            }
        }
    }

    fun openDialogIfUpdateReady() {
        when (_state.value) {
            is AppUpdateState.UpdateAvailable,
            is AppUpdateState.Downloading,
            is AppUpdateState.ReadyToInstall,
            is AppUpdateState.PermissionRequired,
            is AppUpdateState.Error -> _dialogVisible.value = true
            else -> checkForUpdates(manual = true)
        }
    }

    fun dismissDialog() {
        _dialogVisible.value = false
        if (_state.value is AppUpdateState.Error) {
            val rel = (_state.value as AppUpdateState.Error).release
            _state.value = if (rel != null) AppUpdateState.UpdateAvailable(rel) else AppUpdateState.Idle
        }
    }

    fun ignoreRelease(tagName: String) {
        preferences.update { it.copy(ignoredUpdateTag = tagName) }
        _dialogVisible.value = false
    }

    fun startDownload(release: AppUpdateRelease) {
        if (release.apkDownloadUrl.isBlank()) {
            _state.value = AppUpdateState.Error("该版本未附带 Android APK 安装包，请前往 GitHub 页面查看。", release)
            return
        }
        downloadJob?.cancel()
        _dialogVisible.value = true
        _state.value = AppUpdateState.Downloading(release, 0L, release.apkSizeBytes)

        downloadJob = scope.launch {
            val safeName = release.apkName.ifBlank { "ArcDeck-Android-${release.versionName}-release.apk" }
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val finalFile = File(updatesDir, safeName)
            val partFile = File(updatesDir, "$safeName.part")
            try {
                // Clean old cached APKs so cache stays small
                updatesDir.listFiles()?.forEach { f ->
                    if (f.name != finalFile.name) runCatching { f.delete() }
                }

                // Reuse already-verified cached APK immediately
                if (finalFile.isFile && verifyApkDigestIfExpected(finalFile, release.expectedSha256)) {
                    _state.value = AppUpdateState.ReadyToInstall(release, finalFile)
                    launchInstallIntent(release, finalFile)
                    return@launch
                }

                downloadWithRedirects(
                    urlString = release.apkDownloadUrl,
                    destFile = partFile,
                    expectedTotal = release.apkSizeBytes
                ) { downloaded, total ->
                    _state.value = AppUpdateState.Downloading(release, downloaded, total)
                }

                if (!verifyApkDigestIfExpected(partFile, release.expectedSha256)) {
                    runCatching { partFile.delete() }
                    throw IllegalStateException("安装包 SHA-256 校验未通过，已中止安装，请重试。")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                _state.value = AppUpdateState.ReadyToInstall(release, finalFile)
                launchInstallIntent(release, finalFile)
            } catch (_: CancellationException) {
                runCatching { partFile.delete() }
                _state.value = AppUpdateState.UpdateAvailable(release)
            } catch (e: Exception) {
                runCatching { partFile.delete() }
                _state.value = AppUpdateState.Error(e.message ?: "安装包下载失败，请稍后重试。", release)
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun installNow() {
        val cur = _state.value
        val (release, file) = when (cur) {
            is AppUpdateState.ReadyToInstall -> cur.release to cur.apkFile
            is AppUpdateState.PermissionRequired -> cur.release to cur.apkFile
            else -> return
        }
        if (!file.isFile) {
            startDownload(release)
            return
        }
        launchInstallIntent(release, file)
    }

    fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { appContext.startActivity(intent) }
        }
    }

    fun openReleaseInBrowser(url: String) {
        val target = url.ifBlank { RELEASES_PAGE_URL }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(intent) }
    }

    fun onForegroundResume() {
        val cur = _state.value
        if (cur is AppUpdateState.PermissionRequired && canInstallPackages()) {
            _state.value = AppUpdateState.ReadyToInstall(cur.release, cur.apkFile)
            launchInstallIntent(cur.release, cur.apkFile)
        }
    }

    private fun canInstallPackages(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    private fun launchInstallIntent(release: AppUpdateRelease, apkFile: File) {
        if (!canInstallPackages()) {
            _state.value = AppUpdateState.PermissionRequired(release, apkFile)
            return
        }
        val uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            appContext.startActivity(intent)
        }.onFailure { err ->
            _state.value = AppUpdateState.Error("无法调起系统安装器：${err.message}", release)
        }
    }

    private suspend fun fetchLatestGitHubRelease(): AppUpdateRelease? = withContext(Dispatchers.IO) {
        val conn = (URL(LATEST_RELEASE_API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "ArcDeck-Android/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = conn.responseCode
            if (code == 403 || code == 429) {
                // Unauthenticated GitHub API rate limit fallback: follow web redirect on /releases/latest
                return@withContext fetchLatestReleaseViaWebRedirect()
            }
            if (code == 404) {
                throw IllegalStateException("未找到 GitHub Release（请确认仓库 $GITHUB_REPO 为公开状态且已发布版本）。")
            }
            if (code !in 200..299) {
                throw IllegalStateException("GitHub 更新接口返回异常（HTTP $code）。")
            }
            val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val dto = json.decodeFromString(GitHubReleaseDto.serializer(), body)
            if (dto.tagName.isBlank() || dto.draft) return@withContext null

            val chosenAsset = selectBestApkAsset(dto.assets)
            val versionName = normalizeVersionName(dto.tagName)
            val expectedSha = extractExpectedSha256(chosenAsset?.digest, dto.body)

            AppUpdateRelease(
                tagName = dto.tagName.trim(),
                versionName = versionName,
                title = dto.name.trim().ifEmpty { "ArcDeck Android ${dto.tagName.trim()}" },
                releaseNotes = dto.body.trim(),
                htmlUrl = dto.htmlUrl.ifBlank { "$RELEASES_PAGE_URL/tag/${dto.tagName.trim()}" },
                publishedAt = dto.publishedAt,
                apkName = chosenAsset?.name.orEmpty(),
                apkDownloadUrl = chosenAsset?.browserDownloadUrl.orEmpty(),
                apkSizeBytes = chosenAsset?.size ?: 0L,
                expectedSha256 = expectedSha
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchLatestReleaseViaWebRedirect(): AppUpdateRelease? {
        var currentUrl = "$RELEASES_PAGE_URL/latest"
        for (hop in 0 until 4) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", "ArcDeck-Android/${BuildConfig.VERSION_NAME}")
            }
            val loc = try {
                conn.getHeaderField("Location").orEmpty()
            } finally {
                conn.disconnect()
            }
            if (loc.isBlank()) return null
            val resolved = runCatching { URL(URL(currentUrl), loc).toString() }.getOrDefault(loc)
            val marker = "/releases/tag/"
            val idx = resolved.indexOf(marker)
            if (idx >= 0) {
                val tag = resolved.substring(idx + marker.length).substringBefore('?').substringBefore('#').trim()
                if (tag.isBlank()) return null
                val ver = normalizeVersionName(tag)
                val apkName = "ArcDeck-Android-$ver-release.apk"
                return AppUpdateRelease(
                    tagName = tag,
                    versionName = ver,
                    title = "ArcDeck Android $tag",
                    releaseNotes = "检测到新版本 $tag（当前通过 GitHub 备用通道获取）。",
                    htmlUrl = resolved,
                    publishedAt = "",
                    apkName = apkName,
                    apkDownloadUrl = "$RELEASES_PAGE_URL/download/$tag/$apkName",
                    apkSizeBytes = 0L,
                    expectedSha256 = null
                )
            }
            currentUrl = resolved
        }
        return null
    }

    private fun selectBestApkAsset(assets: List<GitHubReleaseAssetDto>): GitHubReleaseAssetDto? {
        val apks = assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) && it.browserDownloadUrl.isNotBlank()
        }
        if (apks.isEmpty()) return null
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty().lowercase()
        if (primaryAbi.isNotEmpty()) {
            apks.firstOrNull { it.name.lowercase().contains(primaryAbi) }?.let { return it }
        }
        return apks.firstOrNull { it.name.lowercase().contains("release") } ?: apks.first()
    }

    private fun extractExpectedSha256(assetDigest: String?, releaseNotes: String): String? {
        val fromDigest = assetDigest?.trim()?.removePrefix("sha256:")?.trim().orEmpty()
        if (fromDigest.length == 64 && fromDigest.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return fromDigest.lowercase()
        }
        val match = Regex("SHA-?256[^a-fA-F0-9]{1,8}([a-fA-F0-9]{64})").find(releaseNotes)
        return match?.groupValues?.getOrNull(1)?.lowercase()
    }

    private suspend fun downloadWithRedirects(
        urlString: String,
        destFile: File,
        expectedTotal: Long,
        onProgress: (Long, Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        var currentUrl = urlString
        var redirects = 0
        var conn: HttpURLConnection? = null
        try {
            while (redirects < 6) {
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "ArcDeck-Android/${BuildConfig.VERSION_NAME}")
                    setRequestProperty("Accept", "application/octet-stream")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val next = c.getHeaderField("Location")
                    c.disconnect()
                    if (next.isNullOrBlank()) throw IllegalStateException("下载重定向地址无效。")
                    currentUrl = URL(URL(currentUrl), next).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    c.disconnect()
                    throw IllegalStateException("安装包下载失败（HTTP $code）。")
                }
                conn = c
                break
            }
            val activeConn = conn ?: throw IllegalStateException("安装包下载重定向次数过多。")
            val total = activeConn.contentLengthLong.takeIf { it > 0L } ?: expectedTotal
            var downloaded = 0L
            var lastEmit = 0L
            val buf = ByteArray(32 * 1024)
            activeConn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (isActive) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n > 0) {
                            output.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 120L || (total > 0L && downloaded >= total)) {
                                lastEmit = now
                                onProgress(downloaded, total)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (!isActive) throw CancellationException("下载已取消")
            onProgress(downloaded, if (total > 0L) total else downloaded)
        } finally {
            conn?.disconnect()
        }
    }

    private fun findVerifiedCachedApk(release: AppUpdateRelease): File? {
        if (release.apkName.isBlank()) return null
        val safeName = release.apkName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val file = File(updatesDir, safeName)
        if (!file.isFile || file.length() <= 0L) return null
        if (release.apkSizeBytes > 0L && file.length() != release.apkSizeBytes) return null
        return if (verifyApkDigestIfExpected(file, release.expectedSha256)) file else null
    }

    private fun verifyApkDigestIfExpected(file: File, expectedSha256: String?): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        if (expectedSha256.isNullOrBlank()) return true
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expectedSha256, ignoreCase = true)
    }

    companion object {
        const val GITHUB_REPO = "TencenTiM/ArcDeck-Android"
        const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
        const val RELEASES_PAGE_URL = "https://github.com/$GITHUB_REPO/releases"

        fun normalizeVersionName(raw: String): String =
            raw.trim().removePrefix("v").removePrefix("V")

        fun compareSemVer(remote: String, local: String): Int {
            val rMain = normalizeVersionName(remote).substringBefore('-')
            val lMain = normalizeVersionName(local).substringBefore('-')
            val rParts = rMain.split('.').map { it.toIntOrNull() ?: 0 }
            val lParts = lMain.split('.').map { it.toIntOrNull() ?: 0 }
            val maxLen = maxOf(rParts.size, lParts.size)
            for (i in 0 until maxLen) {
                val rv = rParts.getOrElse(i) { 0 }
                val lv = lParts.getOrElse(i) { 0 }
                if (rv != lv) return rv.compareTo(lv)
            }
            return 0
        }
    }
}
