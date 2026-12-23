package com.interdesk.android.viewer

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import com.interdesk.android.viewer.transport.AppPreferences
import com.interdesk.android.viewer.transport.AppUpdateManager
import com.interdesk.android.viewer.transport.CloudAccountClient
import com.interdesk.android.viewer.transport.DeviceWallpaperStore
import com.interdesk.android.viewer.transport.DiscoveredLanDevice
import com.interdesk.android.viewer.transport.HostRouteKind
import com.interdesk.android.viewer.transport.InternetRegistryClient
import com.interdesk.android.viewer.transport.InternetServiceSettings
import com.interdesk.android.viewer.transport.LanDiscoveryMonitor
import com.interdesk.android.viewer.transport.RemoteSessionClient
import com.interdesk.android.viewer.transport.SavedHostEntry
import com.interdesk.android.viewer.transport.SessionPhase
import com.interdesk.android.viewer.transport.TrustStore
import com.interdesk.protocol.CloudAccountException
import com.interdesk.protocol.CloudAccountProtocol
import com.interdesk.protocol.CloudBoundDevice
import com.interdesk.protocol.DeviceHardwareProfile
import com.interdesk.protocol.InternetDirectoryEntry
import com.interdesk.protocol.RemoteAppEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class MainTab(val title: String) {
    DEVICES("我的设备"),
    CONNECT("快速连接"),
    SETTINGS("设置")
}

enum class DeviceFilter(val title: String, val menuTitle: String) {
    ALL("全部", "全部设备"),
    LAN("局域网", "局域网设备"),
    WAN("外网", "外网设备")
}

data class UnifiedDeviceItem(
    val id: String,
    val displayName: String,
    val lanHost: String = "",
    val lanPort: Int = 50002,
    val publicId: String = "",
    val deviceId: String = "",
    val osVersionTag: String = "",
    val hardwareProfile: DeviceHardwareProfile? = null,
    val isLanOnline: Boolean = false,
    val isWanOnline: Boolean = false,
    val isFavorite: Boolean = false,
    val isCloudBound: Boolean = false,
    val savedHostId: String? = null,
    val lastConnectedEpochMs: Long = 0L,
    val wallpaper: Bitmap? = null
) {
    val isOnline: Boolean get() = isLanOnline || isWanOnline
    val hasLanRoute: Boolean get() = lanHost.isNotBlank()
    val hasWanRoute: Boolean get() = publicId.filter { it.isDigit() }.length == 10

    val formattedPublicId: String
        get() = if (hasWanRoute) InternetServiceSettings.formatPublicId(publicId) else ""

    val primarySubtitle: String
        get() = when {
            isLanOnline && hasLanRoute -> if (lanPort == 50002) lanHost else "$lanHost:$lanPort"
            isWanOnline && hasWanRoute -> formattedPublicId
            hasLanRoute -> if (lanPort == 50002) lanHost else "$lanHost:$lanPort"
            hasWanRoute -> formattedPublicId
            else -> deviceId.take(12)
        }

    val routeLabel: String
        get() = when {
            isLanOnline && isWanOnline -> "局域网 · 外网"
            isLanOnline -> "局域网"
            isWanOnline -> "外网"
            hasLanRoute && hasWanRoute -> "已保存"
            hasWanRoute -> "外网"
            else -> "局域网"
        }

    val lanPasswordKey: String get() = "$lanHost:$lanPort"
    val wanPasswordKey: String get() = "wan:${publicId.filter { it.isDigit() }}"

    val motherboard: String get() = hardwareProfile?.motherboard.orEmpty()
    val processor: String get() = hardwareProfile?.cpu.orEmpty()
    val macAddress: String get() = hardwareProfile?.nicMac.orEmpty()
    val totalMemoryMb: Long? get() = hardwareProfile?.totalMemoryMb?.takeIf { it > 0L }
    val gpu: String get() = hardwareProfile?.gpus.orEmpty()
    val effectiveOsVersion: String get() = hardwareProfile?.osVersion?.ifBlank { osVersionTag } ?: osVersionTag
}

/**
 * Process-wide singleton coordinator wiring together discovery, WAN registry,
 * Cloud Account, trust store, preferences, and the active remote desktop session.
 */
class AppCoordinator private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val preferences = AppPreferences(appContext)
    val trustStore = TrustStore(appContext)
    val wallpaperStore = DeviceWallpaperStore(appContext)
    val lanDiscovery = LanDiscoveryMonitor(appContext)
    val wanRegistry = InternetRegistryClient(preferences, trustStore, wallpaperStore)
    val cloudAccount = CloudAccountClient(preferences, trustStore)
    val session = RemoteSessionClient(appContext, preferences, trustStore, wanRegistry)
    val updater = AppUpdateManager(appContext, preferences)

    private val _selectedTab = MutableStateFlow(MainTab.DEVICES)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    private val _showCloudAccountPage = MutableStateFlow(false)
    val showCloudAccountPage: StateFlow<Boolean> = _showCloudAccountPage.asStateFlow()

    private val _inspectingDeviceId = MutableStateFlow<String?>(null)
    val inspectingDeviceId: StateFlow<String?> = _inspectingDeviceId.asStateFlow()

    private val _inRemoteSession = MutableStateFlow(false)
    val inRemoteSession: StateFlow<Boolean> = _inRemoteSession.asStateFlow()

    private val _isViewOnlySession = MutableStateFlow(false)
    val isViewOnlySession: StateFlow<Boolean> = _isViewOnlySession.asStateFlow()

    private val _pendingOpenFileTransfer = MutableStateFlow(false)
    val pendingOpenFileTransfer: StateFlow<Boolean> = _pendingOpenFileTransfer.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _quickConnectHost = MutableStateFlow("")
    val quickConnectHost: StateFlow<String> = _quickConnectHost.asStateFlow()

    private val _quickConnectPublicId = MutableStateFlow("")
    val quickConnectPublicId: StateFlow<String> = _quickConnectPublicId.asStateFlow()

    private val _isSyncingInternet = MutableStateFlow(false)
    val isSyncingInternet: StateFlow<Boolean> = _isSyncingInternet.asStateFlow()

    private val _internetSyncHint = MutableStateFlow<String?>(null)
    val internetSyncHint: StateFlow<String?> = _internetSyncHint.asStateFlow()

    private val _internetSyncIsError = MutableStateFlow(false)
    val internetSyncIsError: StateFlow<Boolean> = _internetSyncIsError.asStateFlow()

    @Volatile private var lastActiveNetworkHandle: Long? = null
    @Volatile private var lastLocalIpSignature: String? = null
    private var networkChangeDebounceJob: Job? = null

    @Suppress("UNCHECKED_CAST")
    val unifiedDevices: StateFlow<List<UnifiedDeviceItem>> = combine(
        lanDiscovery.devices,
        lanDiscovery.reachableSavedHostIds,
        trustStore.recentHosts,
        wanRegistry.onlineDevices,
        cloudAccount.boundDevices,
        wallpaperStore.imagesByPublicId
    ) { arr ->
        val lanDevs = arr[0] as List<DiscoveredLanDevice>
        val reachableSaved = arr[1] as Set<String>
        val savedHosts = arr[2] as List<SavedHostEntry>
        val wanOnline = arr[3] as List<InternetDirectoryEntry>
        val cloudBound = arr[4] as List<CloudBoundDevice>
        val wallpapers = arr[5] as Map<String, Bitmap>
        mergeDevices(lanDevs, reachableSaved, savedHosts, wanOnline, cloudBound, wallpapers)
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        session.onResolveReconnectTarget = { lastTarget, peerDeviceId, markFailed ->
            resolveLatestTargetForReconnect(lastTarget, peerDeviceId, markFailed)
        }
        lanDiscovery.start()
        lanDiscovery.probeSavedLanHosts(trustStore.recentHosts.value)
        if (cloudAccount.isSignedIn) {
            wanRegistry.reconnectUsingCurrentPreferences()
            scope.launch {
                provisionInternetFromCloud(forceReconfigure = false)
            }
        } else {
            wanRegistry.stop()
        }
        registerNetworkChangeMonitor()
        if (preferences.current.autoCheckUpdates) {
            scope.launch {
                delay(2_500L)
                updater.checkForUpdates(manual = false)
            }
        }
    }

    private fun registerNetworkChangeMonitor() {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            val active = cm.activeNetwork
            lastActiveNetworkHandle = active?.networkHandle
            lastLocalIpSignature = active?.let { cm.getLinkProperties(it)?.linkAddressesSignature() }
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val handle = network.networkHandle
                    val prev = lastActiveNetworkHandle
                    lastActiveNetworkHandle = handle
                    lastLocalIpSignature = cm.getLinkProperties(network)?.linkAddressesSignature()
                    if (prev != null && prev != handle) {
                        scheduleNetworkChangedRecovery()
                    }
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    val handle = network.networkHandle
                    val sig = linkProperties.linkAddressesSignature()
                    val prevHandle = lastActiveNetworkHandle
                    val prevSig = lastLocalIpSignature
                    lastActiveNetworkHandle = handle
                    lastLocalIpSignature = sig
                    if ((prevHandle != null && prevHandle != handle) || (prevSig != null && prevSig != sig)) {
                        scheduleNetworkChangedRecovery()
                    }
                }

                override fun onLost(network: Network) {
                    if (lastActiveNetworkHandle == network.networkHandle) {
                        lastActiveNetworkHandle = null
                        lastLocalIpSignature = null
                        scheduleNetworkChangedRecovery()
                    }
                }
            })
        }
    }

    private fun LinkProperties.linkAddressesSignature(): String =
        linkAddresses.mapNotNull { it.address?.hostAddress }.sorted().joinToString(",")

    private fun scheduleNetworkChangedRecovery() {
        networkChangeDebounceJob?.cancel()
        networkChangeDebounceJob = scope.launch {
            delay(350L)
            lanDiscovery.onNetworkChanged(trustStore.recentHosts.value)
            if (cloudAccount.isSignedIn) {
                wanRegistry.onNetworkChanged()
            }
            session.onNetworkChanged()
        }
    }

    private fun resolveLatestTargetForReconnect(
        lastTarget: com.interdesk.android.viewer.transport.RemoteSessionTarget,
        peerDeviceId: String?,
        markFailed: Boolean
    ): com.interdesk.android.viewer.transport.RemoteSessionTarget {
        if (lastTarget !is com.interdesk.android.viewer.transport.RemoteSessionTarget.Lan) return lastTarget
        if (markFailed) {
            lanDiscovery.markAddressFailed(lastTarget.host)
        }
        val effectiveDevId = peerDeviceId?.ifBlank { null } ?: lastTarget.fallbackDeviceId.ifBlank { null }
        val fallbackPub = lastTarget.fallbackPublicId.filter { it.isDigit() }
        val devices = unifiedDevices.value
        val matched = devices.firstOrNull { item ->
            (!effectiveDevId.isNullOrBlank() && item.deviceId.equals(effectiveDevId, ignoreCase = true)) ||
                (fallbackPub.length == 10 && item.publicId.filter { it.isDigit() } == fallbackPub) ||
                (item.lanHost.equals(lastTarget.host, ignoreCase = true) && item.lanPort == lastTarget.port)
        }

        if (matched != null) {
            val lanStillFresh = matched.isLanOnline && matched.hasLanRoute &&
                (!markFailed || !matched.lanHost.equals(lastTarget.host, ignoreCase = true))
            if (lanStillFresh) {
                return com.interdesk.android.viewer.transport.RemoteSessionTarget.Lan(
                    host = matched.lanHost,
                    port = matched.lanPort,
                    fallbackDeviceId = matched.deviceId,
                    fallbackPublicId = matched.publicId,
                    fallbackDisplayName = matched.displayName
                )
            }
            if (matched.hasWanRoute && cloudAccount.isSignedIn && (matched.isWanOnline || wanRegistry.state.value.isOnline)) {
                return com.interdesk.android.viewer.transport.RemoteSessionTarget.WanRelay(
                    publicId = matched.publicId,
                    displayName = matched.displayName
                )
            }
        }
        if (fallbackPub.length == 10 && cloudAccount.isSignedIn) {
            return com.interdesk.android.viewer.transport.RemoteSessionTarget.WanRelay(
                publicId = fallbackPub,
                displayName = lastTarget.fallbackDisplayName
            )
        }
        return lastTarget
    }

    suspend fun logoutCloudAccount() {
        if (_inRemoteSession.value && session.uiState.value.isWanRelaySession) {
            exitRemoteSession()
        }
        cloudAccount.logout()
        trustStore.saveInternetRegistrationKey("")
        preferences.update {
            it.copy(
                internetSettings = it.internetSettings.copy(
                    enabled = false,
                    serverHost = "",
                    serverFingerprint = "",
                    assignedPublicId = ""
                )
            )
        }
        wanRegistry.reconnectUsingCurrentPreferences()
        _internetSyncHint.value = null
        _internetSyncIsError.value = false
    }

    /**
     * Exact parity with Windows `ProvisionInternetFromCloudAccountAsync` and macOS `provisionInternetFromCloud`:
     * fetches `/api/v1/account/internet-bootstrap`, auto-applies WAN settings & registration key,
     * connects TCP 39720 to complete device registration, idempotently binds this device, and syncs bound devices.
     */
    suspend fun provisionInternetFromCloud(forceReconfigure: Boolean = false): Boolean {
        val currentSession = cloudAccount.session.value ?: return false
        if (_isSyncingInternet.value) return false

        _isSyncingInternet.value = true
        _internetSyncIsError.value = false
        _internetSyncHint.value = "正在从云端获取外网服务器配置…"
        try {
            val boot = cloudAccount.getInternetBootstrap()
            val resolvedHost = boot.serverHost.trim().ifEmpty {
                CloudAccountProtocol.extractServerHost(currentSession.apiBaseUrl)
            }
            val registryPort = if (boot.registryPort in 1..65535) boot.registryPort else 39720
            val relayPort = if (boot.relayPort in 1..65535) boot.relayPort else 39711
            val fingerprint = InternetServiceSettings.normalizeHexFingerprint(boot.serverFingerprint)

            if (resolvedHost.isEmpty() || fingerprint.length != 64) {
                _internetSyncIsError.value = true
                _internetSyncHint.value = "云端下发的外网配置缺少有效的服务器地址或 64 位证书指纹。"
                runCatching { cloudAccount.refreshProfileAndDevices() }
                return false
            }

            val cur = preferences.current.internetSettings
            val existingRegKey = trustStore.loadInternetRegistrationKey()
            val regKey = boot.registrationKey?.trim().orEmpty()
            val alreadyMatches = cur.enabled &&
                cur.trimmedHost.equals(resolvedHost, ignoreCase = true) &&
                cur.registryPort == registryPort &&
                cur.relayPort == relayPort &&
                cur.normalizedFingerprint == fingerprint &&
                (regKey.isEmpty() || existingRegKey == regKey)

            if (!alreadyMatches || forceReconfigure) {
                _internetSyncHint.value = "正在应用外网配置 ($resolvedHost:$registryPort)…"
                preferences.update {
                    it.copy(
                        internetSettings = cur.copy(
                            enabled = true,
                            serverHost = resolvedHost,
                            registryPort = registryPort,
                            relayPort = relayPort,
                            serverFingerprint = fingerprint
                        )
                    )
                }
                if (regKey.isNotEmpty()) {
                    trustStore.saveInternetRegistrationKey(regKey)
                }
                wanRegistry.reconnectUsingCurrentPreferences()
            } else if (!wanRegistry.state.value.isOnline) {
                wanRegistry.reconnectUsingCurrentPreferences()
            }

            _internetSyncHint.value = "正在自动注册本机并上线外网服务…"
            for (i in 0 until 20) {
                if (wanRegistry.state.value.isOnline) break
                delay(400L)
            }

            runCatching { cloudAccount.fetchProfile() }
            runCatching { cloudAccount.refreshBoundDevices() }

            val localDeviceId = trustStore.localControllerDeviceId()
            val localPublicId = preferences.current.internetSettings.assignedPublicId.filter { it.isDigit() }
            val alreadyBound = cloudAccount.boundDevices.value.any { dev ->
                dev.deviceId.equals(localDeviceId, ignoreCase = true) ||
                    (localPublicId.length == 10 && dev.publicId.filter { it.isDigit() } == localPublicId)
            }

            var bindError: String? = null
            if (!alreadyBound && wanRegistry.state.value.isOnline) {
                _internetSyncHint.value = "正在自动绑定本机到当前云端账号…"
                runCatching { cloudAccount.bindCurrentDevice() }
                    .onFailure { bindError = it.message }
            }

            runCatching { cloudAccount.refreshBoundDevices() }

            if (wanRegistry.state.value.isOnline) {
                if (bindError != null) {
                    _internetSyncIsError.value = true
                    _internetSyncHint.value = "外网已注册上线，自动绑定提示：$bindError"
                } else {
                    val assigned = preferences.current.internetSettings.formattedPublicId
                    _internetSyncIsError.value = false
                    _internetSyncHint.value = if (assigned.isNotEmpty()) {
                        "已完成外网自动注册与本机绑定（$assigned）"
                    } else {
                        "已完成外网自动注册与本机绑定（$resolvedHost）"
                    }
                }
            } else {
                val wanErr = (wanRegistry.state.value as? com.interdesk.android.viewer.transport.WanRegistryConnectionState.Failed)?.message
                _internetSyncIsError.value = wanErr != null
                _internetSyncHint.value = wanErr ?: "外网配置已下发（$resolvedHost），正在后台连接注册…"
            }
            return true
        } catch (e: CloudAccountException.HttpError) {
            _internetSyncIsError.value = true
            _internetSyncHint.value = if (e.code == 404) {
                "当前云端服务器未提供外网自动配置接口，请在「设置」手动填写外网参数。"
            } else {
                "获取云端外网配置失败：${e.message}"
            }
            runCatching { cloudAccount.refreshProfileAndDevices() }
            return false
        } catch (e: Exception) {
            _internetSyncIsError.value = true
            _internetSyncHint.value = "获取云端外网配置失败：${e.message ?: "网络异常"}"
            runCatching { cloudAccount.refreshProfileAndDevices() }
            return false
        } finally {
            _isSyncingInternet.value = false
        }
    }

    suspend fun bindCurrentDeviceWithAutoProvision(alias: String? = null): Result<String> {
        if (!wanRegistry.state.value.isOnline) {
            provisionInternetFromCloud(forceReconfigure = false)
            val localId = trustStore.localControllerDeviceId()
            if (cloudAccount.boundDevices.value.any { it.deviceId.equals(localId, ignoreCase = true) }) {
                return Result.success("本机已自动注册并绑定成功")
            }
        }
        return runCatching {
            cloudAccount.bindCurrentDevice(alias)
            "本机已成功绑定到当前云端账号"
        }
    }

    fun selectTab(tab: MainTab) {
        _selectedTab.value = tab
        _showCloudAccountPage.value = false
        if (tab != MainTab.DEVICES) {
            _inspectingDeviceId.value = null
        }
    }

    fun openDeviceDetail(deviceId: String) {
        _selectedTab.value = MainTab.DEVICES
        _inspectingDeviceId.value = deviceId
    }

    fun closeDeviceDetail() {
        _inspectingDeviceId.value = null
    }

    fun openCloudAccount() {
        _selectedTab.value = MainTab.SETTINGS
        _showCloudAccountPage.value = true
    }

    fun closeCloudAccount() {
        _showCloudAccountPage.value = false
    }

    fun openQuickConnectWith(host: String = "", publicId: String = "") {
        if (host.isNotBlank()) _quickConnectHost.value = host
        if (publicId.isNotBlank()) _quickConnectPublicId.value = publicId
        _selectedTab.value = MainTab.CONNECT
    }

    fun setViewOnlySession(viewOnly: Boolean) {
        _isViewOnlySession.value = viewOnly
        session.setViewOnlyCursorMode(viewOnly)
    }

    fun consumePendingOpenFileTransfer() {
        _pendingOpenFileTransfer.value = false
    }

    fun quickLaunchDeviceKey(item: UnifiedDeviceItem): String =
        item.deviceId.ifBlank { item.publicId.ifBlank { item.lanPasswordKey } }

    fun loadCachedRemoteApps(item: UnifiedDeviceItem): List<RemoteAppEntry> {
        val primary = trustStore.loadInstalledAppsCache(quickLaunchDeviceKey(item))
        if (primary.isNotEmpty()) return primary
        if (item.hasLanRoute) {
            val byLan = trustStore.loadInstalledAppsCache(item.lanPasswordKey)
            if (byLan.isNotEmpty()) return byLan
        }
        if (item.hasWanRoute) {
            val byWan = trustStore.loadInstalledAppsCache(item.wanPasswordKey)
            if (byWan.isNotEmpty()) return byWan
        }
        return emptyList()
    }

    fun loadPinnedQuickLaunchApps(item: UnifiedDeviceItem): List<RemoteAppEntry> =
        trustStore.loadQuickLaunchApps(quickLaunchDeviceKey(item))

    fun savePinnedQuickLaunchApps(item: UnifiedDeviceItem, apps: List<RemoteAppEntry>) {
        trustStore.saveQuickLaunchApps(quickLaunchDeviceKey(item), apps)
    }

    suspend fun fetchRemoteInstalledApps(item: UnifiedDeviceItem): Result<List<RemoteAppEntry>> {
        val cacheKey = quickLaunchDeviceKey(item)
        val useLan = (item.isLanOnline && item.hasLanRoute) || (!item.hasWanRoute && item.hasLanRoute)
        val (target, pwd) = if (useLan && item.hasLanRoute) {
            val p = trustStore.loadDevicePassword(
                hostKey = item.lanPasswordKey,
                deviceId = item.deviceId,
                publicId = item.publicId
            )
            com.interdesk.android.viewer.transport.RemoteSessionTarget.Lan(item.lanHost, item.lanPort) to p
        } else if (item.hasWanRoute && cloudAccount.isSignedIn) {
            val p = trustStore.loadDevicePassword(
                hostKey = item.wanPasswordKey,
                deviceId = item.deviceId,
                publicId = item.publicId
            ).ifEmpty { if (item.hasLanRoute) trustStore.loadPassword(item.lanPasswordKey) else "" }
            com.interdesk.android.viewer.transport.RemoteSessionTarget.WanRelay(item.publicId, item.displayName) to p
        } else {
            return Result.failure(IllegalStateException("设备当前不可达或尚未登录云账号"))
        }
        return session.probeRemoteInstalledApps(target, pwd, cacheKey)
    }

    fun connectDevice(
        item: UnifiedDeviceItem,
        forceRoute: HostRouteKind? = null,
        viewOnly: Boolean = false,
        openFileTransfer: Boolean = false,
        launchApp: RemoteAppEntry? = null
    ) {
        val useLan = when (forceRoute) {
            HostRouteKind.LAN -> item.hasLanRoute
            HostRouteKind.WAN_RELAY, HostRouteKind.WAN_P2P -> false
            null -> (item.isLanOnline && item.hasLanRoute) || (!item.hasWanRoute && item.hasLanRoute)
        }
        if (useLan && item.hasLanRoute) {
            val savedPwd = trustStore.loadDevicePassword(
                hostKey = item.lanPasswordKey,
                deviceId = item.deviceId,
                publicId = item.publicId
            )
            connectLan(
                host = item.lanHost,
                port = item.lanPort,
                password = savedPwd,
                rememberPassword = true,
                viewOnly = viewOnly,
                openFileTransfer = openFileTransfer,
                launchApp = launchApp,
                fallbackDeviceId = item.deviceId,
                fallbackPublicId = if (cloudAccount.isSignedIn) item.publicId else "",
                fallbackDisplayName = item.displayName
            )
        } else if (item.hasWanRoute) {
            val savedPwd = trustStore.loadDevicePassword(
                hostKey = item.wanPasswordKey,
                deviceId = item.deviceId,
                publicId = item.publicId
            ).ifEmpty { if (item.hasLanRoute) trustStore.loadPassword(item.lanPasswordKey) else "" }
            connectWan(
                item.publicId,
                item.displayName,
                savedPwd,
                rememberPassword = true,
                viewOnly = viewOnly,
                openFileTransfer = openFileTransfer,
                launchApp = launchApp
            )
        }
    }

    fun connectLan(
        host: String,
        port: Int = 50002,
        password: String,
        rememberPassword: Boolean,
        viewOnly: Boolean = false,
        openFileTransfer: Boolean = false,
        launchApp: RemoteAppEntry? = null,
        fallbackDeviceId: String = "",
        fallbackPublicId: String = "",
        fallbackDisplayName: String = ""
    ) {
        _isViewOnlySession.value = viewOnly
        session.setViewOnlyCursorMode(viewOnly)
        _pendingOpenFileTransfer.value = openFileTransfer
        _inRemoteSession.value = true
        session.connectLan(
            host = host.trim(),
            port = port,
            password = password,
            rememberPassword = rememberPassword,
            launchApp = launchApp,
            fallbackDeviceId = fallbackDeviceId,
            fallbackPublicId = fallbackPublicId,
            fallbackDisplayName = fallbackDisplayName
        )
    }

    fun connectWan(
        publicId: String,
        displayName: String = "",
        password: String,
        rememberPassword: Boolean,
        viewOnly: Boolean = false,
        openFileTransfer: Boolean = false,
        launchApp: RemoteAppEntry? = null
    ) {
        if (!cloudAccount.isSignedIn) {
            openCloudAccount()
            return
        }
        _isViewOnlySession.value = viewOnly
        session.setViewOnlyCursorMode(viewOnly)
        _pendingOpenFileTransfer.value = openFileTransfer
        _inRemoteSession.value = true
        session.connectWan(publicId.filter { it.isDigit() }, displayName, password, rememberPassword, launchApp = launchApp)
    }

    fun exitRemoteSession() {
        session.disconnect(sendGracefulClose = true, clearReconnectState = true)
        _inRemoteSession.value = false
        _isViewOnlySession.value = false
        _pendingOpenFileTransfer.value = false
        lanDiscovery.probeSavedLanHosts(trustStore.recentHosts.value)
    }

    fun refreshAllDevices() {
        if (_isRefreshing.value) return
        _isRefreshing.value = true
        if (!lanDiscovery.isListening.value) {
            lanDiscovery.restart()
        }
        lanDiscovery.probeSavedLanHosts(trustStore.recentHosts.value)
        wanRegistry.refreshDirectoryNow()
        scope.launch {
            if (cloudAccount.isSignedIn) {
                runCatching { cloudAccount.refreshProfileAndDevices() }
            }
            kotlinx.coroutines.delay(500L)
            _isRefreshing.value = false
        }
    }

    fun onAppForeground() {
        if (!lanDiscovery.isListening.value) {
            lanDiscovery.start()
        }
        lanDiscovery.probeSavedLanHosts(trustStore.recentHosts.value)
        if (cloudAccount.isSignedIn) {
            wanRegistry.onForegroundResume()
            scope.launch {
                runCatching { cloudAccount.refreshBoundDevices() }
                if (!wanRegistry.state.value.isOnline) {
                    provisionInternetFromCloud(forceReconfigure = false)
                }
            }
        } else {
            wanRegistry.stop()
        }
        session.onAppForegrounded()
        updater.onForegroundResume()
    }

    fun onAppBackground() {
        session.onAppBackgrounded()
    }

    fun saveDeviceMetadata(
        item: UnifiedDeviceItem,
        newName: String,
        newPassword: String,
        updatePassword: Boolean
    ) {
        val trimmedName = newName.trim().ifEmpty { item.displayName }
        val entry = SavedHostEntry(
            name = trimmedName,
            host = item.lanHost,
            port = item.lanPort,
            publicId = item.publicId,
            routeKind = if (item.hasLanRoute) HostRouteKind.LAN else HostRouteKind.WAN_RELAY,
            deviceId = item.deviceId,
            osVersionTag = item.osVersionTag,
            hardwareProfile = item.hardwareProfile,
            isFavorite = item.isFavorite,
            lastConnectedEpochMs = maxOf(item.lastConnectedEpochMs, System.currentTimeMillis())
        )
        trustStore.updateHost(entry)
        if (updatePassword) {
            val primaryKey = if (item.hasLanRoute) item.lanPasswordKey else item.wanPasswordKey
            trustStore.saveDevicePassword(
                password = newPassword,
                hostKey = primaryKey,
                deviceId = item.deviceId,
                publicId = item.publicId
            )
            if (item.hasLanRoute && item.hasWanRoute) {
                trustStore.savePassword(newPassword, item.wanPasswordKey)
            }
        }
    }

    fun toggleFavorite(item: UnifiedDeviceItem) {
        val entry = SavedHostEntry(
            name = item.displayName,
            host = item.lanHost,
            port = item.lanPort,
            publicId = item.publicId,
            routeKind = if (item.hasLanRoute) HostRouteKind.LAN else HostRouteKind.WAN_RELAY,
            deviceId = item.deviceId,
            osVersionTag = item.osVersionTag,
            hardwareProfile = item.hardwareProfile,
            isFavorite = !item.isFavorite,
            lastConnectedEpochMs = if (item.lastConnectedEpochMs > 0L) item.lastConnectedEpochMs else System.currentTimeMillis()
        )
        trustStore.updateHost(entry)
    }

    fun removeSavedDevice(item: UnifiedDeviceItem) {
        val id = item.savedHostId ?: return
        trustStore.removeHost(id)
    }

    fun saveInternetSettings(newSettings: InternetServiceSettings, registrationKey: String) {
        preferences.update { it.copy(internetSettings = newSettings) }
        trustStore.saveInternetRegistrationKey(registrationKey)
        wanRegistry.reconnectUsingCurrentPreferences()
    }

    private fun mergeDevices(
        lanDevices: List<DiscoveredLanDevice>,
        reachableSavedIds: Set<String>,
        savedHosts: List<SavedHostEntry>,
        wanOnline: List<InternetDirectoryEntry>,
        cloudBound: List<CloudBoundDevice>,
        wallpapers: Map<String, Bitmap>
    ): List<UnifiedDeviceItem> {
        val localDeviceId = trustStore.localControllerDeviceId()
        val localPublicId = preferences.current.internetSettings.assignedPublicId.filter { it.isDigit() }
        val result = ArrayList<UnifiedDeviceItem>()

        fun isGenericAddressName(raw: String): Boolean {
            val t = raw.trim()
            if (t.isEmpty()) return true
            val digits = t.filter { it.isDigit() }
            if (digits.length == 10 && t.all { it.isDigit() || it == ' ' || it == '-' }) return true
            if (t.contains(':')) return true
            val parts = t.split('.')
            if (parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } }) return true
            return false
        }

        fun itemsRepresentSameDevice(a: UnifiedDeviceItem, b: UnifiedDeviceItem): Boolean {
            val devA = a.deviceId.trim()
            val devB = b.deviceId.trim()
            val pubA = a.publicId.filter { it.isDigit() }
            val pubB = b.publicId.filter { it.isDigit() }
            val devConflict = devA.isNotEmpty() && devB.isNotEmpty() && !devA.equals(devB, ignoreCase = true)
            val pubConflict = pubA.length == 10 && pubB.length == 10 && pubA != pubB
            if (devConflict || pubConflict) return false

            if (devA.isNotEmpty() && devB.isNotEmpty() && devA.equals(devB, ignoreCase = true)) return true
            if (pubA.length == 10 && pubA == pubB) return true
            if (a.lanHost.isNotEmpty() && a.lanHost.equals(b.lanHost, ignoreCase = true) && a.lanPort == b.lanPort) {
                return true
            }

            // Bridge LAN-only (deviceId + hostname) and WAN-only (publicId + hostname) entries when
            // cloudBound hasn't linked them yet, preventing duplicate cards for the same PC.
            val nameA = a.displayName.trim()
            val nameB = b.displayName.trim()
            val complementaryRoutes = (a.hasLanRoute && !a.hasWanRoute && b.hasWanRoute && !b.hasLanRoute) ||
                (b.hasLanRoute && !b.hasWanRoute && a.hasWanRoute && !a.hasLanRoute)
            if (complementaryRoutes && !isGenericAddressName(nameA) && !isGenericAddressName(nameB) &&
                nameA.equals(nameB, ignoreCase = true)
            ) {
                return true
            }
            return false
        }

        fun stableItemId(deviceId: String, publicId: String, lanHost: String, lanPort: Int, fallback: String): String {
            val dev = deviceId.trim().lowercase()
            if (dev.isNotEmpty()) return "dev:$dev"
            val pub = publicId.filter { it.isDigit() }
            if (pub.length == 10) return "wan:$pub"
            if (lanHost.isNotBlank()) return "lan:${lanHost.trim().lowercase()}:$lanPort"
            return fallback
        }

        fun combineItems(existing: UnifiedDeviceItem, incoming: UnifiedDeviceItem, preferIncomingName: Boolean = false): UnifiedDeviceItem {
            val mergedDevId = existing.deviceId.ifBlank { incoming.deviceId }
            val mergedPub = existing.publicId.filter { it.isDigit() }.ifEmpty { incoming.publicId.filter { it.isDigit() } }
            val useIncomingLan = incoming.isLanOnline || (existing.lanHost.isBlank() && incoming.lanHost.isNotBlank())
            val mergedLanHost = if (useIncomingLan && incoming.lanHost.isNotBlank()) incoming.lanHost else existing.lanHost
            val mergedLanPort = if (useIncomingLan && incoming.lanHost.isNotBlank()) incoming.lanPort else existing.lanPort
            val mergedName = when {
                preferIncomingName && incoming.displayName.isNotBlank() -> incoming.displayName
                !isGenericAddressName(existing.displayName) -> existing.displayName
                incoming.displayName.isNotBlank() -> incoming.displayName
                else -> existing.displayName
            }
            val mergedHw = incoming.hardwareProfile?.merging(existing.hardwareProfile) ?: existing.hardwareProfile
            val mergedWallpaper = incoming.wallpaper ?: existing.wallpaper ?: wallpapers[mergedPub]
            return UnifiedDeviceItem(
                id = stableItemId(mergedDevId, mergedPub, mergedLanHost, mergedLanPort, existing.id),
                displayName = mergedName,
                lanHost = mergedLanHost,
                lanPort = mergedLanPort,
                publicId = mergedPub,
                deviceId = mergedDevId,
                osVersionTag = incoming.osVersionTag.ifBlank { existing.osVersionTag },
                hardwareProfile = mergedHw,
                isLanOnline = existing.isLanOnline || incoming.isLanOnline,
                isWanOnline = existing.isWanOnline || incoming.isWanOnline,
                isFavorite = existing.isFavorite || incoming.isFavorite,
                isCloudBound = existing.isCloudBound || incoming.isCloudBound,
                savedHostId = existing.savedHostId ?: incoming.savedHostId,
                lastConnectedEpochMs = maxOf(existing.lastConnectedEpochMs, incoming.lastConnectedEpochMs),
                wallpaper = mergedWallpaper
            )
        }

        fun mergeIntoResult(incoming: UnifiedDeviceItem, preferIncomingName: Boolean = false) {
            val matchedIndices = result.indices.filter { itemsRepresentSameDevice(result[it], incoming) }
            if (matchedIndices.isEmpty()) {
                result.add(
                    incoming.copy(
                        id = stableItemId(incoming.deviceId, incoming.publicId, incoming.lanHost, incoming.lanPort, incoming.id)
                    )
                )
                return
            }
            // Transitive union: coalesce ALL matching entries + incoming into ONE single UnifiedDeviceItem
            var combined = result[matchedIndices.first()]
            for (i in 1 until matchedIndices.size) {
                combined = combineItems(combined, result[matchedIndices[i]], preferIncomingName = false)
            }
            combined = combineItems(combined, incoming, preferIncomingName = preferIncomingName)
            val firstIdx = matchedIndices.first()
            for (i in matchedIndices.asReversed()) {
                result.removeAt(i)
            }
            result.add(firstIdx, combined)
        }

        // 1. Cloud Account Bound Devices FIRST (carries the authoritative deviceId <-> publicId bridge + alias)
        for (cloud in cloudBound) {
            if (cloud.deviceId.equals(localDeviceId, ignoreCase = true)) continue
            val normPub = cloud.publicId.filter { it.isDigit() }
            if (normPub.isNotEmpty() && normPub == localPublicId) continue
            mergeIntoResult(
                UnifiedDeviceItem(
                    id = "dev:${cloud.deviceId.lowercase()}",
                    displayName = cloud.effectiveDisplayName,
                    publicId = normPub,
                    deviceId = cloud.deviceId,
                    osVersionTag = cloud.osVersionTag.orEmpty(),
                    hardwareProfile = cloud.effectiveHardwareProfile,
                    isWanOnline = cloud.online,
                    isCloudBound = true,
                    wallpaper = wallpapers[normPub]
                ),
                preferIncomingName = cloud.trimmedAlias.isNotEmpty()
            )
        }

        // 2. Saved / Recent hosts (deduplicated transitively into existing entries)
        for (saved in savedHosts) {
            val normPub = saved.publicId.filter { it.isDigit() }
            if (saved.deviceId.equals(localDeviceId, ignoreCase = true)) continue
            if (normPub.isNotEmpty() && normPub == localPublicId) continue
            val lanReachable = saved.host.isNotBlank() && saved.id in reachableSavedIds
            mergeIntoResult(
                UnifiedDeviceItem(
                    id = saved.id,
                    displayName = saved.name.ifBlank { saved.host.ifBlank { normPub } },
                    lanHost = saved.host.trim(),
                    lanPort = saved.port,
                    publicId = normPub,
                    deviceId = saved.deviceId,
                    osVersionTag = saved.osVersionTag,
                    hardwareProfile = saved.hardwareProfile,
                    isLanOnline = lanReachable,
                    isWanOnline = false,
                    isFavorite = saved.isFavorite,
                    savedHostId = saved.id,
                    lastConnectedEpochMs = saved.lastConnectedEpochMs,
                    wallpaper = wallpapers[normPub]
                )
            )
        }

        // 3. Live UDP 50000 LAN broadcasts (always wins LAN IP freshness & sets isLanOnline = true)
        for (lan in lanDevices) {
            if (lan.deviceId.equals(localDeviceId, ignoreCase = true)) continue
            mergeIntoResult(
                UnifiedDeviceItem(
                    id = "lan:${lan.id}",
                    displayName = lan.deviceName.ifBlank { lan.address },
                    lanHost = lan.address,
                    lanPort = 50002,
                    deviceId = lan.deviceId,
                    osVersionTag = lan.osVersionTag,
                    isLanOnline = true
                )
            )
        }

        // 4. Online WAN Directory (TCP 39720) — merges into the exact same card as LAN/Cloud
        for (wan in wanOnline) {
            val normPub = wan.publicId.filter { it.isDigit() }
            if (normPub.isEmpty() || normPub == localPublicId) continue
            mergeIntoResult(
                UnifiedDeviceItem(
                    id = "wan:$normPub",
                    displayName = wan.deviceName.ifBlank { InternetServiceSettings.formatPublicId(normPub) },
                    publicId = normPub,
                    osVersionTag = wan.osVersionTag,
                    isWanOnline = true,
                    wallpaper = wallpapers[normPub]
                )
            )
        }

        return result.sortedWith(
            compareByDescending<UnifiedDeviceItem> { it.isFavorite }
                .thenByDescending { it.isOnline }
                .thenByDescending { it.isLanOnline }
                .thenByDescending { it.lastConnectedEpochMs }
                .thenBy { it.displayName.lowercase() }
        )
    }

    companion object {
        @Volatile
        private var instance: AppCoordinator? = null

        fun getInstance(context: Context): AppCoordinator =
            instance ?: synchronized(this) {
                instance ?: AppCoordinator(context.applicationContext).also { instance = it }
            }
    }
}
