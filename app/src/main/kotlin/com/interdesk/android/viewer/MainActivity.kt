package com.interdesk.android.viewer

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.interdesk.android.viewer.transport.AppAppearanceMode
import com.interdesk.android.viewer.transport.ScreenOrientationPreference
import com.interdesk.android.viewer.transport.SessionPhase
import com.interdesk.android.viewer.ui.components.AppUpdateDialogHost
import com.interdesk.android.viewer.ui.components.LiquidGlassMenuController
import com.interdesk.android.viewer.ui.components.LiquidGlassMenuHost
import com.interdesk.android.viewer.ui.components.LiquidGlassTabBar
import com.interdesk.android.viewer.ui.components.LiquidGlassTabItem
import com.interdesk.android.viewer.ui.components.LocalLiquidGlassMenuController
import com.interdesk.android.viewer.ui.remote.RemoteDesktopScreen
import com.interdesk.android.viewer.ui.screens.HomeScreen
import com.interdesk.android.viewer.ui.screens.QuickConnectScreen
import com.interdesk.android.viewer.ui.screens.SettingsScreen
import com.interdesk.android.viewer.ui.theme.InterDeskBg
import com.interdesk.android.viewer.ui.theme.InterDeskTheme
import com.interdesk.android.viewer.ui.theme.LocalInterDeskColors
import com.interdesk.android.viewer.ui.theme.remoteSessionTransition
import com.interdesk.android.viewer.ui.theme.tabSwitchTransition
import com.interdesk.protocol.WindowsVirtualKey

class MainActivity : ComponentActivity() {
    private lateinit var coordinator: AppCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        coordinator = AppCoordinator.getInstance(applicationContext)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            val prefs by coordinator.preferences.state.collectAsState()
            InterDeskTheme(appearanceMode = prefs.appearanceMode) {
                val isDark = LocalInterDeskColors.current.isDark
                InterDeskAppRoot(
                    coordinator = coordinator,
                    isDarkTheme = isDark,
                    onUpdateImmersiveAndOrientation = { inSession, orientationPref, darkTheme, targetFps ->
                        applySystemUiAndOrientation(inSession, orientationPref, darkTheme, targetFps)
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        coordinator.onAppForeground()
    }

    override fun onPause() {
        super.onPause()
        coordinator.onAppBackground()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (coordinator.inRemoteSession.value && coordinator.session.uiState.value.phase is SessionPhase.Connected) {
            if (coordinator.preferences.current.gamepadPassthroughEnabled &&
                coordinator.session.gamepadManager.onKeyEvent(event)
            ) {
                return true
            }
            // Forward external Bluetooth/USB physical keyboard strokes cleanly
            val vk = mapAndroidKeyCodeToWindowsVk(event.keyCode)
            if (vk != null && event.device != null && !event.device.isVirtual) {
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> coordinator.session.sendKeyDown(vk)
                    KeyEvent.ACTION_UP -> coordinator.session.sendKeyUp(vk)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (coordinator.inRemoteSession.value &&
            coordinator.preferences.current.gamepadPassthroughEnabled &&
            coordinator.session.gamepadManager.onGenericMotionEvent(ev)
        ) {
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    private fun applySystemUiAndOrientation(
        inSession: Boolean,
        pref: ScreenOrientationPreference,
        isDarkTheme: Boolean,
        targetFps: Int
    ) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val useLightSystemBars = !inSession && !isDarkTheme
        controller.isAppearanceLightStatusBars = useLightSystemBars
        controller.isAppearanceLightNavigationBars = useLightSystemBars
        if (inSession) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = when (pref) {
                ScreenOrientationPreference.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                ScreenOrientationPreference.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                ScreenOrientationPreference.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
            // Request 120Hz/high-refresh display mode when targetFps > 60
            runCatching {
                val lp = window.attributes
                val desiredRate = if (targetFps > 60) targetFps.toFloat() else 0f
                if (lp.preferredRefreshRate != desiredRate) {
                    lp.preferredRefreshRate = desiredRate
                    window.attributes = lp
                }
            }
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            runCatching {
                val lp = window.attributes
                if (lp.preferredRefreshRate != 0f) {
                    lp.preferredRefreshRate = 0f
                    window.attributes = lp
                }
            }
        }
    }

    private fun mapAndroidKeyCodeToWindowsVk(keyCode: Int): UByte? = when (keyCode) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> (0x41 + (keyCode - KeyEvent.KEYCODE_A)).toUByte()
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> (0x30 + (keyCode - KeyEvent.KEYCODE_0)).toUByte()
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> (0x70 + (keyCode - KeyEvent.KEYCODE_F1)).toUByte()
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> WindowsVirtualKey.ENTER
        KeyEvent.KEYCODE_DEL -> WindowsVirtualKey.BACKSPACE
        KeyEvent.KEYCODE_FORWARD_DEL -> WindowsVirtualKey.DELETE
        KeyEvent.KEYCODE_TAB -> WindowsVirtualKey.TAB
        KeyEvent.KEYCODE_SPACE -> WindowsVirtualKey.SPACE
        KeyEvent.KEYCODE_ESCAPE -> WindowsVirtualKey.ESCAPE
        KeyEvent.KEYCODE_DPAD_UP -> WindowsVirtualKey.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> WindowsVirtualKey.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> WindowsVirtualKey.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> WindowsVirtualKey.RIGHT
        KeyEvent.KEYCODE_MOVE_HOME -> WindowsVirtualKey.HOME
        KeyEvent.KEYCODE_MOVE_END -> WindowsVirtualKey.END
        KeyEvent.KEYCODE_PAGE_UP -> WindowsVirtualKey.PAGE_UP
        KeyEvent.KEYCODE_PAGE_DOWN -> WindowsVirtualKey.PAGE_DOWN
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> WindowsVirtualKey.SHIFT
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> WindowsVirtualKey.CONTROL
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> WindowsVirtualKey.ALT
        KeyEvent.KEYCODE_META_LEFT -> WindowsVirtualKey.LEFT_WIN
        KeyEvent.KEYCODE_META_RIGHT -> WindowsVirtualKey.RIGHT_WIN
        KeyEvent.KEYCODE_MINUS -> 0xBDu
        KeyEvent.KEYCODE_EQUALS -> 0xBBu
        KeyEvent.KEYCODE_LEFT_BRACKET -> 0xDBu
        KeyEvent.KEYCODE_RIGHT_BRACKET -> 0xDDu
        KeyEvent.KEYCODE_BACKSLASH -> 0xDCu
        KeyEvent.KEYCODE_SEMICOLON -> 0xBAu
        KeyEvent.KEYCODE_APOSTROPHE -> 0xDEu
        KeyEvent.KEYCODE_COMMA -> 0xBCu
        KeyEvent.KEYCODE_PERIOD -> 0xBEu
        KeyEvent.KEYCODE_SLASH -> 0xBFu
        KeyEvent.KEYCODE_GRAVE -> 0xC0u
        else -> null
    }
}

@Composable
private fun InterDeskAppRoot(
    coordinator: AppCoordinator,
    isDarkTheme: Boolean,
    onUpdateImmersiveAndOrientation: (Boolean, ScreenOrientationPreference, Boolean, Int) -> Unit
) {
    val selectedTab by coordinator.selectedTab.collectAsState()
    val inRemoteSession by coordinator.inRemoteSession.collectAsState()
    val inspectingDeviceId by coordinator.inspectingDeviceId.collectAsState()
    val showCloudAccountPage by coordinator.showCloudAccountPage.collectAsState()
    val prefs by coordinator.preferences.state.collectAsState()
    val sessionState by coordinator.session.uiState.collectAsState()

    val hideBottomDock = (selectedTab == MainTab.DEVICES && inspectingDeviceId != null) ||
        (selectedTab == MainTab.SETTINGS && showCloudAccountPage)

    LaunchedEffect(inRemoteSession, prefs.screenOrientation, isDarkTheme, sessionState.activeTargetFps) {
        onUpdateImmersiveAndOrientation(inRemoteSession, prefs.screenOrientation, isDarkTheme, sessionState.activeTargetFps)
    }

    AnimatedContent(
        targetState = inRemoteSession,
        transitionSpec = { remoteSessionTransition(entering = targetState) },
        label = "sessionTransition"
    ) { activeSession ->
        if (activeSession) {
            InterDeskTheme(appearanceMode = AppAppearanceMode.DARK) {
                RemoteDesktopScreen(coordinator = coordinator)
            }
        } else {
            val backdropLayer = rememberGraphicsLayer()
            val menuController = remember { LiquidGlassMenuController() }
            val tabItems = remember {
                listOf(
                    LiquidGlassTabItem(MainTab.DEVICES, Icons.Rounded.Devices, MainTab.DEVICES.title),
                    LiquidGlassTabItem(MainTab.CONNECT, Icons.Rounded.Bolt, MainTab.CONNECT.title),
                    LiquidGlassTabItem(MainTab.SETTINGS, Icons.Rounded.Settings, MainTab.SETTINGS.title)
                )
            }

            CompositionLocalProvider(LocalLiquidGlassMenuController provides menuController) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(InterDeskBg)
                ) {
                    // Main screen content recorded into GPU backdropLayer for real-time Liquid Glass refraction
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                backdropLayer.record {
                                    this@drawWithContent.drawContent()
                                }
                                drawLayer(backdropLayer)
                            }
                            .background(InterDeskBg)
                            .statusBarsPadding()
                            .then(if (hideBottomDock) Modifier.navigationBarsPadding() else Modifier)
                    ) {
                        AnimatedContent(
                            targetState = selectedTab,
                            transitionSpec = {
                                val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                                tabSwitchTransition(dir)
                            },
                            label = "mainTabTransition"
                        ) { tab ->
                            when (tab) {
                                MainTab.DEVICES -> HomeScreen(coordinator)
                                MainTab.CONNECT -> QuickConnectScreen(coordinator)
                                MainTab.SETTINGS -> SettingsScreen(coordinator)
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = !hideBottomDock,
                        enter = slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
                        exit = slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(140)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 3.dp)
                    ) {
                        LiquidGlassTabBar(
                            items = tabItems,
                            selectedTab = selectedTab,
                            isDarkTheme = isDarkTheme,
                            backdropLayer = backdropLayer,
                            onSelectTab = {
                                menuController.dismiss()
                                coordinator.selectTab(it)
                            }
                        )
                    }

                    // Root Liquid Glass Popover Menu Host (renders above dock, shares exact backdropLayer)
                    LiquidGlassMenuHost(
                        controller = menuController,
                        backdropLayer = backdropLayer,
                        isDarkTheme = isDarkTheme
                    )

                    // GitHub Releases Update Dialog (shown only outside active remote sessions)
                    AppUpdateDialogHost(coordinator = coordinator)
                }
            }
        }
    }
}
