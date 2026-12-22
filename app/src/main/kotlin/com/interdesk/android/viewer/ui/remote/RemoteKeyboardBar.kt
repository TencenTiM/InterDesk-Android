package com.interdesk.android.viewer.ui.remote

import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.interdesk.android.viewer.transport.CustomShortcutItem
import com.interdesk.protocol.WindowsVirtualKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class RemoteKeyboardTab(val title: String) {
    IME("输入法"),
    SHORTCUTS("快捷键"),
    PC_KEYBOARD("电脑键盘")
}

private val KbHeaderBg = Color(0xFF1C1F26)
private val KbPcPanelBg = Color(0xFF0F141F)
private val KbShortcutPanelBg = Color(0xFF1A1C24)
private val KbAccentBlue = Color(0xFF408FFF)
private val KbSolidBlue = Color(0xFF3380FF)

/**
 * Unified 3-tab bottom keyboard container matching iOS v1.0.46:
 * - Never blocks the video canvas above it; reports its real top occlusion height (`keyboardOcclusionHeight`)
 *   so the viewport smoothly lifts the cursor/input box above the keyboard.
 * - Tab 0 (`输入法`): Zero visible input box! Uses an invisible zero-width-sentinel + incremental LCP
 *   diff IME bridge so Sogou/Gboard/Samsung/WeChat IMEs type directly to the remote host without eating
 *   characters, and long-pressing Backspace continuously deletes full paragraphs.
 * - Tab 1 (`快捷键`): Top sticky modifier + quick function bar, 3/5-col uniform grid, long-press menu,
 *   and dashed `+ 添加自定义` shortcut manager entry.
 * - Tab 2 (`电脑键盘`): Dedicated `[☐ 组合键模式 | Ctrl | Shift | Alt | ⊞]` true `keyDown` hold bar +
 *   2-page swipeable `HorizontalPager` large-key layout + repeatable `⌫/Del/←↑↓→` keys with out-of-bounds cancel.
 */
@Composable
fun RemoteKeyboardBar(
    shortcuts: List<CustomShortcutItem>,
    isMacHost: Boolean,
    hostSupportsUnicodeText: Boolean,
    imePreferDirectInput: Boolean,
    macMapsCtrlToCmd: Boolean,
    hapticEnabled: Boolean,
    onToggleImePreferDirect: () -> Unit,
    onToggleMacCtrlToCmd: () -> Unit,
    onSendText: (String) -> Unit,
    onSendKeyDown: (UByte) -> Unit,
    onSendKeyUp: (UByte) -> Unit,
    onSendKeyCombo: (List<UByte>, UByte) -> Unit,
    onReleaseAllManualKeys: () -> Unit,
    onDeleteShortcut: (CustomShortcutItem) -> Unit,
    onOpenShortcutManager: () -> Unit,
    onOcclusionTopYChanged: (Float) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val config = LocalConfiguration.current
    val isLandscape = config.screenWidthDp > config.screenHeightDp
    val scope = rememberCoroutineScope()
    val rootView = LocalView.current
    val softKeyboard = LocalSoftwareKeyboardController.current

    var activeTab by remember { mutableStateOf(RemoteKeyboardTab.IME) }
    var translucentPanel by remember { mutableStateOf(false) }
    val pcPagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })

    // Combo mode state for PC keyboard (true keyDown hold!)
    var comboModeEnabled by remember { mutableStateOf(false) }
    val heldComboModifiers = remember { mutableStateListOf<UByte>() }
    var oneShotShift by remember { mutableStateOf(false) }
    var capsLockActive by remember { mutableStateOf(false) }

    // Reference to invisible IME bridge for flushing composing text before close
    var imeBridgeRef by remember { mutableStateOf<ZeroWidthImeEditText?>(null) }

    fun hideSystemImeReliably() {
        imeBridgeRef?.flushComposingNow()
        imeBridgeRef?.clearFocus()
        softKeyboard?.hide()
        val imm = rootView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(rootView.windowToken, 0)
        (rootView.context as? android.app.Activity)?.window?.let { win ->
            WindowCompat.getInsetsController(win, rootView).hide(WindowInsetsCompat.Type.ime())
        }
    }

    fun releaseHeldComboModifiers() {
        if (heldComboModifiers.isEmpty()) return
        val order = listOf(
            WindowsVirtualKey.LEFT_WIN,
            WindowsVirtualKey.ALT,
            WindowsVirtualKey.SHIFT,
            WindowsVirtualKey.CONTROL
        )
        val snapshot = heldComboModifiers.toList()
        heldComboModifiers.clear()
        for (vk in order) {
            if (vk in snapshot) onSendKeyUp(vk)
        }
        snapshot.filter { it !in order }.reversed().forEach { onSendKeyUp(it) }
    }

    fun closeKeyboardCleanly() {
        hideSystemImeReliably()
        releaseHeldComboModifiers()
        onReleaseAllManualKeys()
        onOcclusionTopYChanged(0f)
        onClose()
    }

    // Release held modifiers when switching away from PC keyboard or disposing
    LaunchedEffect(activeTab) {
        if (activeTab != RemoteKeyboardTab.PC_KEYBOARD) {
            releaseHeldComboModifiers()
            oneShotShift = false
        }
        if (activeTab == RemoteKeyboardTab.IME) {
            delay(60L)
            imeBridgeRef?.focusAndShowSoftKeyboard()
        } else {
            hideSystemImeReliably()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            hideSystemImeReliably()
            releaseHeldComboModifiers()
            onReleaseAllManualKeys()
            onOcclusionTopYChanged(0f)
        }
    }

    val headerAlpha = if (translucentPanel && activeTab != RemoteKeyboardTab.IME) 0.48f else 0.92f
    val pcPanelAlpha = if (translucentPanel) 0.48f else 0.80f
    val shortcutPanelAlpha = if (translucentPanel) 0.48f else 0.82f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (activeTab == RemoteKeyboardTab.IME) Modifier.imePadding() else Modifier)
            .navigationBarsPadding()
            .onGloballyPositioned { coords ->
                onOcclusionTopYChanged(coords.positionInRoot().y)
            }
    ) {
        // Subtle top hairline
        HorizontalDivider(color = Color.White.copy(alpha = 0.14f), thickness = 0.8.dp)

        // Compact Top Tab Header Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(KbHeaderBg.copy(alpha = headerAlpha))
        ) {
            // Invisible zero-width-sentinel IME bridge hosted unobtrusively inside the top bar
            if (activeTab == RemoteKeyboardTab.IME) {
                InvisibleImeCaptureBridge(
                    onSendText = onSendText,
                    onSendBackspace = { onSendKeyCombo(emptyList(), WindowsVirtualKey.BACKSPACE) },
                    onSendEnter = { onSendKeyCombo(emptyList(), WindowsVirtualKey.ENTER) },
                    onViewReady = { view ->
                        imeBridgeRef = view
                        view.post { view.focusAndShowSoftKeyboard() }
                    },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(160.dp)
                        .height(26.dp)
                        .alpha(0.02f)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left 3 equal-width tabs
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RemoteKeyboardTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    if (activeTab == RemoteKeyboardTab.IME && tab == RemoteKeyboardTab.IME) {
                                        imeBridgeRef?.focusAndShowSoftKeyboard()
                                    } else {
                                        if (activeTab == RemoteKeyboardTab.IME && tab != RemoteKeyboardTab.IME) {
                                            hideSystemImeReliably()
                                        }
                                        activeTab = tab
                                    }
                                }
                                .padding(top = 5.dp, bottom = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = tab.title,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) KbAccentBlue else Color.White.copy(alpha = 0.72f),
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Box(
                                modifier = Modifier
                                    .width(42.dp)
                                    .height(2.2.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) KbAccentBlue else Color.Transparent)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                // Contextual right-side pills
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    when (activeTab) {
                        RemoteKeyboardTab.IME -> {
                            if (hostSupportsUnicodeText) {
                                Surface(
                                    color = Color(0xFF34C759).copy(alpha = 0.18f),
                                    shape = CircleShape
                                ) {
                                    Text(
                                        text = "Unicode 直输",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF34C759),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.5.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    color = KbAccentBlue.copy(alpha = 0.20f),
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(onClick = onToggleImePreferDirect)
                                ) {
                                    Text(
                                        text = if (imePreferDirectInput) "直输" else "同步发",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = KbAccentBlue,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.5.dp)
                                    )
                                }
                                if (isMacHost) {
                                    Surface(
                                        color = (if (macMapsCtrlToCmd) KbAccentBlue else Color.White).copy(alpha = 0.16f),
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable(onClick = onToggleMacCtrlToCmd)
                                    ) {
                                        Text(
                                            text = "⌘映射",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (macMapsCtrlToCmd) KbAccentBlue else Color.White.copy(alpha = 0.72f),
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        RemoteKeyboardTab.SHORTCUTS -> {
                            HeaderIconToggleButton(
                                active = translucentPanel,
                                icon = if (translucentPanel) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDesc = "切换半透明模式",
                                onClick = { translucentPanel = !translucentPanel }
                            )
                        }

                        RemoteKeyboardTab.PC_KEYBOARD -> {
                            Surface(
                                color = Color.White.copy(alpha = 0.14f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        val nextPage = if (pcPagerState.currentPage == 0) 1 else 0
                                        scope.launch { pcPagerState.animateScrollToPage(nextPage) }
                                    }
                            ) {
                                Text(
                                    text = "${pcPagerState.currentPage + 1}/2",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.White.copy(alpha = 0.88f),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.5.dp)
                                )
                            }
                            HeaderIconToggleButton(
                                active = translucentPanel,
                                icon = if (translucentPanel) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDesc = "切换半透明模式",
                                onClick = { translucentPanel = !translucentPanel }
                            )
                        }
                    }

                    IconButton(
                        onClick = { closeKeyboardCleanly() },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "收起键盘",
                            tint = Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Tab Body
        when (activeTab) {
            RemoteKeyboardTab.IME -> {
                // Zero visible input field! The native system IME renders directly beneath the slim header bar.
            }

            RemoteKeyboardTab.SHORTCUTS -> {
                ShortcutsTabPanel(
                    shortcuts = shortcuts,
                    isMacHost = isMacHost,
                    macMapsCtrlToCmd = macMapsCtrlToCmd,
                    isLandscape = isLandscape,
                    panelAlpha = shortcutPanelAlpha,
                    onSendKeyCombo = onSendKeyCombo,
                    onDeleteShortcut = onDeleteShortcut,
                    onOpenManager = onOpenShortcutManager
                )
            }

            RemoteKeyboardTab.PC_KEYBOARD -> {
                PcVirtualKeyboardTabPanel(
                    pagerState = pcPagerState,
                    isLandscape = isLandscape,
                    panelAlpha = pcPanelAlpha,
                    hapticEnabled = hapticEnabled,
                    comboModeEnabled = comboModeEnabled,
                    heldComboModifiers = heldComboModifiers,
                    oneShotShift = oneShotShift,
                    capsLockActive = capsLockActive,
                    onToggleComboMode = {
                        val next = !comboModeEnabled
                        comboModeEnabled = next
                        if (!next) {
                            releaseHeldComboModifiers()
                        } else {
                            oneShotShift = false
                        }
                    },
                    onToggleModifier = { mod ->
                        if (comboModeEnabled) {
                            if (mod in heldComboModifiers) {
                                heldComboModifiers.remove(mod)
                                onSendKeyUp(mod)
                            } else {
                                heldComboModifiers.add(mod)
                                onSendKeyDown(mod)
                            }
                        } else {
                            if (mod == WindowsVirtualKey.SHIFT) {
                                oneShotShift = !oneShotShift
                            } else {
                                onSendKeyCombo(emptyList(), mod)
                            }
                        }
                    },
                    onToggleCapsLock = {
                        capsLockActive = !capsLockActive
                        onSendKeyCombo(emptyList(), 0x14u) // VK_CAPITAL
                    },
                    onFireNormalKey = { vk ->
                        if (comboModeEnabled) {
                            // Modifiers are already truly held via keyDown! Send clean key tap without clearing them!
                            onSendKeyCombo(emptyList(), vk)
                        } else if (oneShotShift) {
                            oneShotShift = false
                            onSendKeyCombo(listOf(WindowsVirtualKey.SHIFT), vk)
                        } else {
                            onSendKeyCombo(emptyList(), vk)
                        }
                    },
                    onJumpToPage = { page ->
                        scope.launch { pcPagerState.animateScrollToPage(page) }
                    }
                )
            }
        }
    }
}

@Composable
private fun HeaderIconToggleButton(
    active: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDesc: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (active) KbAccentBlue.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDesc,
            tint = if (active) KbAccentBlue else Color.White.copy(alpha = 0.78f),
            modifier = Modifier.size(15.dp)
        )
    }
}

// =========================================================================
// TAB 0: Invisible Zero-Width Sentinel + Incremental LCP IME Capture Bridge
// =========================================================================

@Composable
private fun InvisibleImeCaptureBridge(
    onSendText: (String) -> Unit,
    onSendBackspace: () -> Unit,
    onSendEnter: () -> Unit,
    onViewReady: (ZeroWidthImeEditText) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestSendText by rememberUpdatedState(onSendText)
    val latestBackspace by rememberUpdatedState(onSendBackspace)
    val latestEnter by rememberUpdatedState(onSendEnter)

    AndroidView(
        factory = { ctx ->
            ZeroWidthImeEditText(ctx).apply {
                onCommitText = { text -> latestSendText(text) }
                onBackspaceTriggered = { latestBackspace() }
                onEnterTriggered = { latestEnter() }
                onViewReady(this)
            }
        },
        update = { view ->
            view.onCommitText = { text -> latestSendText(text) }
            view.onBackspaceTriggered = { latestBackspace() }
            view.onEnterTriggered = { latestEnter() }
        },
        modifier = modifier
    )
}

/**
 * Invisible native Android EditText implementing the exact iOS `KeyCaptureField.swift` anti-eat-character
 * and continuous long-press Backspace algorithm:
 * - Never clears text synchronously inside `afterTextChanged` (which kills Sogou/Baidu/WeChat/Gboard composing).
 * - Uses 8 leading `\u200B` zero-width sentinels so native IME long-press `⌫` continuously repeats forever.
 * - Uses incremental Longest Common Prefix (LCP) diff strictly on the committed prefix BEFORE `composingStart`.
 * - Delays buffer compaction by 850ms idle (or on Enter / 256 char cap / close flush).
 */
private class ZeroWidthImeEditText(context: Context) : EditText(context) {
    companion object {
        private const val SENTINEL: Char = '\u200B'
        private const val SENTINEL_COUNT = 8
        private const val SENTINEL_LOW_WATER = 3
        private const val HARD_CAP = 256
        private const val IDLE_COMPACT_MS = 850L
    }

    var onCommitText: (String) -> Unit = {}
    var onBackspaceTriggered: () -> Unit = {}
    var onEnterTriggered: () -> Unit = {}

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isInternalMutation = false
    private var syncedCommitted = ""
    private var lastSentinelCount = SENTINEL_COUNT
    private var pendingReplenish = false

    private val idleCompactRunnable = Runnable {
        val ed = editableText ?: return@Runnable
        if (BaseInputConnection.getComposingSpanStart(ed) < 0) {
            resetBufferSilently()
        }
    }

    init {
        background = null
        setTextColor(AndroidColor.TRANSPARENT)
        setHintTextColor(AndroidColor.TRANSPARENT)
        isCursorVisible = false
        isSingleLine = false
        maxLines = 2
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        setPadding(0, 0, 0, 0)
        resetBufferSilently()

        setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        flushComposingNow()
                        onEnterTriggered()
                        resetBufferSilently()
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_DEL -> {
                        val ed = editableText
                        val len = ed?.length ?: 0
                        if (len == 0) {
                            onBackspaceTriggered()
                            scheduleSentinelReplenish()
                            return@setOnKeyListener true
                        }
                    }
                }
            }
            false
        }

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(editable: Editable?) {
                if (isInternalMutation || editable == null) return
                processEditableChange(editable)
            }
        })
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        return object : InputConnectionWrapper(base, true) {
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                val ed = editableText
                if (beforeLength > 0 && (ed == null || ed.isEmpty())) {
                    repeat(beforeLength.coerceAtMost(6)) { onBackspaceTriggered() }
                    scheduleSentinelReplenish()
                    return true
                }
                return super.deleteSurroundingText(beforeLength, afterLength)
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.keyCode == KeyEvent.KEYCODE_DEL) {
                        val ed = editableText
                        if (ed == null || ed.isEmpty()) {
                            onBackspaceTriggered()
                            scheduleSentinelReplenish()
                            return true
                        }
                    } else if (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                        flushComposingNow()
                        onEnterTriggered()
                        resetBufferSilently()
                        return true
                    }
                }
                return super.sendKeyEvent(event)
            }
        }
    }

    private fun processEditableChange(editable: Editable) {
        val fullText = editable.toString()
        val composingStart = BaseInputConnection.getComposingSpanStart(editable)
        val rawCommitted = if (composingStart >= 0 && composingStart <= fullText.length) {
            fullText.substring(0, composingStart)
        } else {
            fullText
        }

        var sentinelCount = 0
        val cleanBuilder = StringBuilder(rawCommitted.length)
        for (ch in rawCommitted) {
            if (ch == SENTINEL) sentinelCount++ else cleanBuilder.append(ch)
        }
        val committedPrefix = cleanBuilder.toString()

        if (composingStart >= 0) {
            // While IME is actively composing pinyin/candidates: NEVER emit Backspace on shrinkage.
            // Only forward newly finalized prefix characters.
            if (committedPrefix.length > syncedCommitted.length && committedPrefix.startsWith(syncedCommitted)) {
                val added = committedPrefix.substring(syncedCommitted.length)
                if (added.isNotEmpty()) {
                    emitTextSplittingNewlines(added)
                    syncedCommitted = committedPrefix
                    rescheduleIdleCompact()
                }
            }
            lastSentinelCount = sentinelCount
            return
        }

        // Not composing: compute Longest Common Prefix (LCP) diff against syncedCommitted
        val lcp = longestCommonPrefixLength(syncedCommitted, committedPrefix)
        val delCommitted = syncedCommitted.length - lcp
        val delSentinels = if (sentinelCount < lastSentinelCount) (lastSentinelCount - sentinelCount) else 0
        val totalDeletes = delCommitted + delSentinels
        if (totalDeletes > 0) {
            repeat(totalDeletes.coerceAtMost(12)) { onBackspaceTriggered() }
        }

        val added = committedPrefix.substring(lcp)
        var sawNewline = false
        if (added.isNotEmpty()) {
            sawNewline = added.contains('\n') || added.contains('\r')
            emitTextSplittingNewlines(added)
        }

        syncedCommitted = committedPrefix
        lastSentinelCount = sentinelCount

        if (sawNewline || fullText.length >= HARD_CAP) {
            mainHandler.removeCallbacks(idleCompactRunnable)
            post { resetBufferSilently() }
        } else if (sentinelCount < SENTINEL_LOW_WATER) {
            scheduleSentinelReplenish()
        } else if (added.isNotEmpty() || totalDeletes > 0) {
            rescheduleIdleCompact()
        }
    }

    private fun emitTextSplittingNewlines(text: String) {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        var start = 0
        for (i in normalized.indices) {
            if (normalized[i] == '\n') {
                if (i > start) onCommitText(normalized.substring(start, i))
                onEnterTriggered()
                start = i + 1
            }
        }
        if (start < normalized.length) {
            onCommitText(normalized.substring(start))
        }
    }

    private fun rescheduleIdleCompact() {
        mainHandler.removeCallbacks(idleCompactRunnable)
        mainHandler.postDelayed(idleCompactRunnable, IDLE_COMPACT_MS)
    }

    private fun scheduleSentinelReplenish() {
        if (pendingReplenish) return
        pendingReplenish = true
        post {
            pendingReplenish = false
            val ed = editableText ?: return@post
            if (BaseInputConnection.getComposingSpanStart(ed) >= 0) return@post
            val clean = ed.toString().filter { it != SENTINEL }
            val rebuilt = SENTINEL.toString().repeat(SENTINEL_COUNT) + clean
            isInternalMutation = true
            try {
                setText(rebuilt)
                setSelection(rebuilt.length)
                syncedCommitted = clean
                lastSentinelCount = SENTINEL_COUNT
            } finally {
                isInternalMutation = false
            }
        }
    }

    private fun resetBufferSilently() {
        mainHandler.removeCallbacks(idleCompactRunnable)
        isInternalMutation = true
        try {
            val sentinels = SENTINEL.toString().repeat(SENTINEL_COUNT)
            setText(sentinels)
            setSelection(sentinels.length)
            syncedCommitted = ""
            lastSentinelCount = SENTINEL_COUNT
        } finally {
            isInternalMutation = false
        }
    }

    fun flushComposingNow() {
        mainHandler.removeCallbacks(idleCompactRunnable)
        val ed = editableText ?: return
        if (BaseInputConnection.getComposingSpanStart(ed) >= 0) {
            BaseInputConnection.removeComposingSpans(ed)
            processEditableChange(ed)
        }
    }

    fun focusAndShowSoftKeyboard() {
        isFocusable = true
        isFocusableInTouchMode = true
        requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hideSoftKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    private fun longestCommonPrefixLength(a: String, b: String): Int {
        val max = minOf(a.length, b.length)
        var i = 0
        while (i < max && a[i] == b[i]) i++
        return i
    }
}

// =========================================================================
// TAB 1: Shortcuts Panel (Sticky Modifier Bar + 3/5-Col Grid + Long-Press)
// =========================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortcutsTabPanel(
    shortcuts: List<CustomShortcutItem>,
    isMacHost: Boolean,
    macMapsCtrlToCmd: Boolean,
    isLandscape: Boolean,
    panelAlpha: Float,
    onSendKeyCombo: (List<UByte>, UByte) -> Unit,
    onDeleteShortcut: (CustomShortcutItem) -> Unit,
    onOpenManager: () -> Unit
) {
    val stickyMods = remember { mutableStateListOf<UByte>() }

    fun mapModifiers(rawMods: List<UByte>): List<UByte> = rawMods.map { ub ->
        if (isMacHost && macMapsCtrlToCmd && ub == WindowsVirtualKey.CONTROL) {
            WindowsVirtualKey.LEFT_WIN
        } else ub
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KbShortcutPanelBg.copy(alpha = panelAlpha))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Top Horizontal Scrollable Sticky Modifier + Quick Function Key Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val modifierDefs = listOf(
                "Ctrl" to WindowsVirtualKey.CONTROL,
                "Alt" to WindowsVirtualKey.ALT,
                "Win" to WindowsVirtualKey.LEFT_WIN,
                "Shift" to WindowsVirtualKey.SHIFT
            )
            modifierDefs.forEach { (label, vk) ->
                val active = vk in stickyMods
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (active) KbSolidBlue else Color.White.copy(alpha = 0.14f))
                        .clickable {
                            if (active) stickyMods.remove(vk) else stickyMods.add(vk)
                        }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(18.dp)
                    .background(Color.White.copy(alpha = 0.22f))
            )

            val quickKeys = listOf(
                "Esc" to WindowsVirtualKey.ESCAPE,
                "Tab" to WindowsVirtualKey.TAB,
                "Del" to WindowsVirtualKey.DELETE,
                "Enter" to WindowsVirtualKey.ENTER,
                "←" to WindowsVirtualKey.LEFT,
                "↑" to WindowsVirtualKey.UP,
                "↓" to WindowsVirtualKey.DOWN,
                "→" to WindowsVirtualKey.RIGHT
            )
            quickKeys.forEach { (label, vk) ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable {
                            val mods = mapModifiers(stickyMods.toList())
                            onSendKeyCombo(mods, vk)
                            stickyMods.clear()
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.90f)
                    )
                }
            }
        }

        // 2. Uniform 3-Col (Portrait) / 5-Col (Landscape) Custom Shortcut Grid + Dashed "+ 添加自定义"
        val cols = if (isLandscape) 5 else 3
        val gridMaxHeight = if (isLandscape) 104.dp else 176.dp

        LazyVerticalGrid(
            columns = GridCells.Fixed(cols),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = gridMaxHeight),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 2.dp)
        ) {
            items(shortcuts, key = { it.id }) { item ->
                var showContextMenu by remember { mutableStateOf(false) }
                Box {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .combinedClickable(
                                onClick = {
                                    val mods = mapModifiers(item.modifiers.map { it.toUByte() })
                                    onSendKeyCombo(mods, item.vkCode.toUByte())
                                },
                                onLongClick = { showContextMenu = true }
                            )
                            .padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = item.title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = item.comboDescription,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White.copy(alpha = 0.62f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    DropdownMenu(
                        expanded = showContextMenu,
                        onDismissRequest = { showContextMenu = false },
                        containerColor = Color(0xFF25272E)
                    ) {
                        DropdownMenuItem(
                            text = { Text("发送 ${item.comboDescription}", color = Color.White, fontSize = 13.sp) },
                            onClick = {
                                showContextMenu = false
                                val mods = mapModifiers(item.modifiers.map { it.toUByte() })
                                onSendKeyCombo(mods, item.vkCode.toUByte())
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("管理快捷键", color = Color.White, fontSize = 13.sp) },
                            onClick = {
                                showContextMenu = false
                                onOpenManager()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("删除", color = Color(0xFFFF453A), fontSize = 13.sp) },
                            onClick = {
                                showContextMenu = false
                                onDeleteShortcut(item)
                            }
                        )
                    }
                }
            }

            // Final Card: Dashed Blue "+ 添加自定义"
            item(key = "add_custom_shortcut") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenManager),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        drawRoundRect(
                            color = KbAccentBlue.copy(alpha = 0.65f),
                            cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                            style = Stroke(
                                width = 1.2.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                            )
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = KbAccentBlue,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "添加自定义",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = KbAccentBlue,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

// =========================================================================
// TAB 2: Dual-Page Large-Key PC Virtual Keyboard + True KeyDown Combo Mode
// =========================================================================

@Composable
private fun PcVirtualKeyboardTabPanel(
    pagerState: androidx.compose.foundation.pager.PagerState,
    isLandscape: Boolean,
    panelAlpha: Float,
    hapticEnabled: Boolean,
    comboModeEnabled: Boolean,
    heldComboModifiers: List<UByte>,
    oneShotShift: Boolean,
    capsLockActive: Boolean,
    onToggleComboMode: () -> Unit,
    onToggleModifier: (UByte) -> Unit,
    onToggleCapsLock: () -> Unit,
    onFireNormalKey: (UByte) -> Unit,
    onJumpToPage: (Int) -> Unit
) {
    val keyH = if (isLandscape) 31.dp else 40.dp
    val rowGap = if (isLandscape) 5.dp else 6.dp
    val keyGap = 4.5.dp
    val comboBarH = if (isLandscape) 30.dp else 38.dp
    val shiftVisual = (comboModeEnabled && WindowsVirtualKey.SHIFT in heldComboModifiers) || oneShotShift || capsLockActive

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KbPcPanelBg.copy(alpha = panelAlpha))
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(rowGap)
    ) {
        // Dedicated Combo-Mode Bar: [☐ 组合键模式 | Ctrl | Shift | Alt | ⊞]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(comboBarH),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1.75f)
                    .height(comboBarH)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (comboModeEnabled) KbSolidBlue.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.12f))
                    .border(
                        width = if (comboModeEnabled) 1.dp else 0.5.dp,
                        color = if (comboModeEnabled) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(7.dp)
                    )
                    .clickable(onClick = onToggleComboMode)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (comboModeEnabled) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                    contentDescription = null,
                    tint = if (comboModeEnabled) KbAccentBlue else Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "组合键模式",
                    fontSize = if (isLandscape) 11.sp else 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (comboModeEnabled) Color.White else Color.White.copy(alpha = 0.85f),
                    maxLines = 1
                )
            }

            val topMods = listOf(
                "Ctrl" to WindowsVirtualKey.CONTROL,
                "Shift" to WindowsVirtualKey.SHIFT,
                "Alt" to WindowsVirtualKey.ALT,
                "⊞" to WindowsVirtualKey.LEFT_WIN
            )
            topMods.forEach { (label, vk) ->
                val isActive = if (comboModeEnabled) {
                    vk in heldComboModifiers
                } else {
                    vk == WindowsVirtualKey.SHIFT && oneShotShift
                }
                PcKeyCapButton(
                    label = label,
                    height = comboBarH,
                    isFunctionKey = true,
                    active = isActive,
                    hapticEnabled = hapticEnabled,
                    modifier = Modifier.weight(1f),
                    onClick = { onToggleModifier(vk) }
                )
            }
        }

        // Swipeable Dual-Page Pager
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth()
        ) { page ->
            if (page == 0) {
                // PAGE 0: Alphanumeric (5 weighted rows)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(rowGap)
                ) {
                    // Row 1: 1..0 / !@#$%^&*()
                    val numDigits = "1234567890"
                    val numShift = "!@#$%^&*()"
                    val numVks = listOf<UByte>(0x31u, 0x32u, 0x33u, 0x34u, 0x35u, 0x36u, 0x37u, 0x38u, 0x39u, 0x30u)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        for (i in 0..9) {
                            PcKeyCapButton(
                                label = (if (shiftVisual && !capsLockActive) numShift[i] else numDigits[i]).toString(),
                                height = keyH,
                                hapticEnabled = hapticEnabled,
                                modifier = Modifier.weight(1f),
                                onClick = { onFireNormalKey(numVks[i]) }
                            )
                        }
                    }

                    // Row 2: q..p
                    val r2 = "qwertyuiop"
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        r2.forEach { ch ->
                            val lbl = if (shiftVisual) ch.uppercaseChar().toString() else ch.toString()
                            PcKeyCapButton(
                                label = lbl,
                                height = keyH,
                                hapticEnabled = hapticEnabled,
                                modifier = Modifier.weight(1f),
                                onClick = { onFireNormalKey(ch.uppercaseChar().code.toUByte()) }
                            )
                        }
                    }

                    // Row 3: a..l (inset 12dp portrait / 18dp landscape)
                    val r3 = "asdfghjkl"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (isLandscape) 18.dp else 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(keyGap)
                    ) {
                        r3.forEach { ch ->
                            val lbl = if (shiftVisual) ch.uppercaseChar().toString() else ch.toString()
                            PcKeyCapButton(
                                label = lbl,
                                height = keyH,
                                hapticEnabled = hapticEnabled,
                                modifier = Modifier.weight(1f),
                                onClick = { onFireNormalKey(ch.uppercaseChar().code.toUByte()) }
                            )
                        }
                    }

                    // Row 4: Shift(1.55) + z..m(1.0) + Backspace(1.55 repeatable)
                    val r4 = "zxcvbnm"
                    val shiftActive = (comboModeEnabled && WindowsVirtualKey.SHIFT in heldComboModifiers) || oneShotShift
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        PcKeyCapButton(
                            label = "⇧",
                            height = keyH,
                            isFunctionKey = true,
                            active = shiftActive,
                            hapticEnabled = hapticEnabled,
                            modifier = Modifier.weight(1.55f),
                            onClick = { onToggleModifier(WindowsVirtualKey.SHIFT) }
                        )
                        r4.forEach { ch ->
                            val lbl = if (shiftVisual) ch.uppercaseChar().toString() else ch.toString()
                            PcKeyCapButton(
                                label = lbl,
                                height = keyH,
                                hapticEnabled = hapticEnabled,
                                modifier = Modifier.weight(1f),
                                onClick = { onFireNormalKey(ch.uppercaseChar().code.toUByte()) }
                            )
                        }
                        RepeatablePCKeyButton(
                            label = "⌫",
                            height = keyH,
                            hapticEnabled = hapticEnabled,
                            modifier = Modifier.weight(1.55f),
                            onTrigger = { onFireNormalKey(WindowsVirtualKey.BACKSPACE) }
                        )
                    }

                    // Row 5: Ctrl(1.25) + Alt(1.15) + Space(4.3) + Enter(1.85) + 符号/Fn ›(1.55)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        PcKeyCapButton(
                            label = "Ctrl",
                            height = keyH,
                            isFunctionKey = true,
                            active = comboModeEnabled && WindowsVirtualKey.CONTROL in heldComboModifiers,
                            hapticEnabled = hapticEnabled,
                            modifier = Modifier.weight(1.25f),
                            onClick = { onToggleModifier(WindowsVirtualKey.CONTROL) }
                        )
                        PcKeyCapButton(
                            label = "Alt",
                            height = keyH,
                            isFunctionKey = true,
                            active = comboModeEnabled && WindowsVirtualKey.ALT in heldComboModifiers,
                            hapticEnabled = hapticEnabled,
                            modifier = Modifier.weight(1.15f),
                            onClick = { onToggleModifier(WindowsVirtualKey.ALT) }
                        )
                        PcKeyCapButton(
                            label = "Space",
                            height = keyH,
                            hapticEnabled = hapticEnabled,
                            modifier = Modifier.weight(4.3f),
                            onClick = { onFireNormalKey(WindowsVirtualKey.SPACE) }
                        )
                        PcKeyCapButton(
                            label = "Enter ↵",
                            height = keyH,
                            isFunctionKey = true,
                            active = true,
                            hapticEnabled = hapticEnabled,
                            modifier = Modifier.weight(1.85f),
                            onClick = { onFireNormalKey(WindowsVirtualKey.ENTER) }
                        )
                        PcKeyCapButton(
                            label = "符号/Fn ›",
                            height = keyH,
                            isFunctionKey = true,
                            hapticEnabled = hapticEnabled,
                            modifier = Modifier.weight(1.55f),
                            onClick = { onJumpToPage(1) }
                        )
                    }
                }
            } else {
                // PAGE 1: Function + 11 Symbols + Navigation + Arrows (5 weighted rows)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(rowGap)
                ) {
                    // Row 1: Esc(1.15) + F1..F6
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        PcKeyCapButton(
                            label = "Esc",
                            height = keyH,
                            isFunctionKey = true,
                            hapticEnabled = hapticEnabled,
                            modifier = Modifier.weight(1.15f),
                            onClick = { onFireNormalKey(WindowsVirtualKey.ESCAPE) }
                        )
                        for (f in 1..6) {
                            PcKeyCapButton(
                                label = "F$f",
                                height = keyH,
                                isFunctionKey = true,
                                hapticEnabled = hapticEnabled,
                                modifier = Modifier.weight(1f),
                                onClick = { onFireNormalKey((0x6F + f).toUByte()) }
                            )
                        }
                    }

                    // Row 2: F7..F12 + Del(1.15 repeatable)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        for (f in 7..12) {
                            PcKeyCapButton(
                                label = "F$f",
                                height = keyH,
                                isFunctionKey = true,
                                hapticEnabled = hapticEnabled,
                                modifier = Modifier.weight(1f),
                                onClick = { onFireNormalKey((0x6F + f).toUByte()) }
                            )
                        }
                        RepeatablePCKeyButton(
                            label = "Del",
                            height = keyH,
                            hapticEnabled = hapticEnabled,
                            modifier = Modifier.weight(1.15f),
                            onTrigger = { onFireNormalKey(WindowsVirtualKey.DELETE) }
                        )
                    }

                    // Row 3: 11 punctuation keys (` - = [ ] \ ; ' , . /) Shift-aware
                    val symBase = listOf("`", "-", "=", "[", "]", "\\", ";", "'", ",", ".", "/")
                    val symShift = listOf("~", "_", "+", "{", "}", "|", ":", "\"", "<", ">", "?")
                    val symVks = listOf<UByte>(0xC0u, 0xBDu, 0xBBu, 0xDBu, 0xDDu, 0xDCu, 0xBAu, 0xDEu, 0xBCu, 0xBEu, 0xBFu)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        for (i in symBase.indices) {
                            PcKeyCapButton(
                                label = if (shiftVisual && !capsLockActive) symShift[i] else symBase[i],
                                height = keyH,
                                hapticEnabled = hapticEnabled,
                                modifier = Modifier.weight(1f),
                                onClick = { onFireNormalKey(symVks[i]) }
                            )
                        }
                    }

                    // Row 4: Caps(1.15) + Tab(1.1) + Ins + PrtSc(1.1, 0x2C) + Home + End + PgUp + PgDn
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        PcKeyCapButton("Caps", keyH, isFunctionKey = true, active = capsLockActive, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.15f)) { onToggleCapsLock() }
                        PcKeyCapButton("Tab", keyH, isFunctionKey = true, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.1f)) { onFireNormalKey(WindowsVirtualKey.TAB) }
                        PcKeyCapButton("Ins", keyH, isFunctionKey = true, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1f)) { onFireNormalKey(WindowsVirtualKey.INSERT) }
                        PcKeyCapButton("PrtSc", keyH, isFunctionKey = true, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.1f)) { onFireNormalKey(0x2Cu) }
                        PcKeyCapButton("Home", keyH, isFunctionKey = true, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1f)) { onFireNormalKey(WindowsVirtualKey.HOME) }
                        PcKeyCapButton("End", keyH, isFunctionKey = true, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1f)) { onFireNormalKey(WindowsVirtualKey.END) }
                        PcKeyCapButton("PgUp", keyH, isFunctionKey = true, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1f)) { onFireNormalKey(WindowsVirtualKey.PAGE_UP) }
                        PcKeyCapButton("PgDn", keyH, isFunctionKey = true, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1f)) { onFireNormalKey(WindowsVirtualKey.PAGE_DOWN) }
                    }

                    // Row 5: ‹ 字母(1.45) + ⇧ + Ctrl(1.05) + Win(1.05) + Alt + ←↑↓→ (repeatable)
                    val shiftActive = (comboModeEnabled && WindowsVirtualKey.SHIFT in heldComboModifiers) || oneShotShift
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                        PcKeyCapButton("‹ 字母", keyH, isFunctionKey = true, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.45f)) { onJumpToPage(0) }
                        PcKeyCapButton("⇧", keyH, isFunctionKey = true, active = shiftActive, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1f)) { onToggleModifier(WindowsVirtualKey.SHIFT) }
                        PcKeyCapButton("Ctrl", keyH, isFunctionKey = true, active = comboModeEnabled && WindowsVirtualKey.CONTROL in heldComboModifiers, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.05f)) { onToggleModifier(WindowsVirtualKey.CONTROL) }
                        PcKeyCapButton("Win", keyH, isFunctionKey = true, active = comboModeEnabled && WindowsVirtualKey.LEFT_WIN in heldComboModifiers, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.05f)) { onToggleModifier(WindowsVirtualKey.LEFT_WIN) }
                        PcKeyCapButton("Alt", keyH, isFunctionKey = true, active = comboModeEnabled && WindowsVirtualKey.ALT in heldComboModifiers, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1f)) { onToggleModifier(WindowsVirtualKey.ALT) }
                        RepeatablePCKeyButton("←", keyH, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.05f)) { onFireNormalKey(WindowsVirtualKey.LEFT) }
                        RepeatablePCKeyButton("↑", keyH, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.05f)) { onFireNormalKey(WindowsVirtualKey.UP) }
                        RepeatablePCKeyButton("↓", keyH, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.05f)) { onFireNormalKey(WindowsVirtualKey.DOWN) }
                        RepeatablePCKeyButton("→", keyH, hapticEnabled = hapticEnabled, modifier = Modifier.weight(1.05f)) { onFireNormalKey(WindowsVirtualKey.RIGHT) }
                    }
                }
            }
        }

        // Bottom Page Indicator Pill: ● 字母数字 | ● 功能 · 符号 · 方向
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 1.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(0 to "字母数字", 1 to "功能 · 符号 · 方向").forEachIndexed { idx, (pageIdx, label) ->
                val selected = pagerState.currentPage == pageIdx
                if (idx > 0) Spacer(modifier = Modifier.width(12.dp))
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onJumpToPage(pageIdx) }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (selected) KbAccentBlue else Color.White.copy(alpha = 0.28f))
                    )
                    Text(
                        text = label,
                        fontSize = 10.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) Color.White.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.45f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PcKeyCapButton(
    label: String,
    height: androidx.compose.ui.unit.Dp,
    isFunctionKey: Boolean = false,
    active: Boolean = false,
    hapticEnabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val bg = when {
        active -> KbSolidBlue
        isFunctionKey -> Color.White.copy(alpha = 0.20f)
        else -> Color.White.copy(alpha = 0.13f)
    }
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .then(
                if (active) Modifier.border(0.9.dp, Color(0xFF38BDF8), RoundedCornerShape(7.dp))
                else Modifier
            )
            .clickable {
                if (hapticEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = if (label.length >= 4) 11.sp else 13.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White,
            maxLines = 1
        )
    }
}

/**
 * Long-press auto-repeating PC key (`⌫`, `Del`, `←`, `↑`, `↓`, `→`):
 * Fires immediately on press -> waits 340ms -> repeats every 65ms.
 * Cancels immediately if finger slides > 14dp outside the key bounds, gesture cancels, or view disposes!
 */
@Composable
private fun RepeatablePCKeyButton(
    label: String,
    height: androidx.compose.ui.unit.Dp,
    hapticEnabled: Boolean,
    modifier: Modifier = Modifier,
    onTrigger: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val latestTrigger by rememberUpdatedState(onTrigger)
    val latestHaptic by rememberUpdatedState(hapticEnabled)
    val marginPx = with(density) { 14.dp.toPx() }

    var isPressed by remember { mutableStateOf(false) }
    var activeRepeatJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            activeRepeatJob?.cancel()
            activeRepeatJob = null
            isPressed = false
        }
    }

    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(7.dp))
            .background(if (isPressed) KbSolidBlue else Color.White.copy(alpha = 0.20f))
            .pointerInput(marginPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    isPressed = true
                    if (latestHaptic) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    latestTrigger()
                    val job = scope.launch {
                        delay(340L)
                        while (true) {
                            latestTrigger()
                            delay(65L)
                        }
                    }
                    activeRepeatJob = job
                    try {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val p = change.position
                            val outOfBounds = p.x < -marginPx || p.x > size.width + marginPx ||
                                p.y < -marginPx || p.y > size.height + marginPx
                            if (outOfBounds) {
                                break
                            }
                            change.consume()
                        }
                    } finally {
                        job.cancel()
                        if (activeRepeatJob === job) activeRepeatJob = null
                        isPressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = if (label.length >= 3) 11.5.sp else 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1
        )
    }
}

// =========================================================================
// Custom Shortcut Manager Sheet (Add / Test / Delete / Reset Defaults)
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CustomShortcutManagerSheet(
    shortcuts: List<CustomShortcutItem>,
    isMacHost: Boolean,
    macMapsCtrlToCmd: Boolean,
    onAddShortcut: (CustomShortcutItem) -> Unit,
    onDeleteShortcut: (CustomShortcutItem) -> Unit,
    onResetDefaults: () -> Unit,
    onTestShortcut: (List<UByte>, UByte) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var titleInput by remember { mutableStateOf("") }
    val selectedMods = remember { mutableStateListOf(WindowsVirtualKey.CONTROL.toInt()) }
    var selectedKeyGroup by remember { mutableIntStateOf(0) } // 0=字母, 1=功能, 2=F1-F12, 3=数字
    var selectedVk by remember { mutableIntStateOf(0x43) } // default 'C'

    val previewItem = remember(titleInput, selectedMods.toList(), selectedVk) {
        CustomShortcutItem(
            title = titleInput.trim().ifEmpty { CustomShortcutItem.shortcutKeyLabel(selectedVk) },
            modifiers = selectedMods.toList(),
            vkCode = selectedVk
        )
    }

    fun resolveMods(raw: List<Int>): List<UByte> = raw.map { m ->
        val ub = m.toUByte()
        if (isMacHost && macMapsCtrlToCmd && ub == WindowsVirtualKey.CONTROL) WindowsVirtualKey.LEFT_WIN else ub
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF17181D),
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("管理自定义快捷键", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                TextButton(onClick = onResetDefaults) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp), tint = KbAccentBlue)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("恢复默认", color = KbAccentBlue, fontSize = 13.sp)
                }
            }

            // Add New Shortcut Builder Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF23252C))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    label = { Text("快捷名称（如 截图 / 关闭标签）", fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = KbAccentBlue,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // Modifiers
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        "Ctrl" to WindowsVirtualKey.CONTROL.toInt(),
                        "Shift" to WindowsVirtualKey.SHIFT.toInt(),
                        "Alt" to WindowsVirtualKey.ALT.toInt(),
                        "Win" to WindowsVirtualKey.LEFT_WIN.toInt()
                    ).forEach { (lbl, vkInt) ->
                        val active = vkInt in selectedMods
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) KbSolidBlue else Color.White.copy(alpha = 0.10f))
                                .clickable {
                                    if (active) selectedMods.remove(vkInt) else selectedMods.add(vkInt)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(lbl, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                    }
                }

                // Key Group Selector
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("字母", "功能", "F1-F12", "数字").forEachIndexed { idx, lbl ->
                        val sel = selectedKeyGroup == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(30.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (sel) KbAccentBlue.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f))
                                .clickable { selectedKeyGroup = idx },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(lbl, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = if (sel) KbAccentBlue else Color.White.copy(alpha = 0.72f))
                        }
                    }
                }

                val candidateKeys: List<Pair<String, Int>> = remember(selectedKeyGroup) {
                    when (selectedKeyGroup) {
                        0 -> ('A'..'Z').map { it.toString() to it.code }
                        1 -> listOf(
                            "Esc" to WindowsVirtualKey.ESCAPE.toInt(),
                            "Tab" to WindowsVirtualKey.TAB.toInt(),
                            "Enter" to WindowsVirtualKey.ENTER.toInt(),
                            "Space" to WindowsVirtualKey.SPACE.toInt(),
                            "Backspace" to WindowsVirtualKey.BACKSPACE.toInt(),
                            "Del" to WindowsVirtualKey.DELETE.toInt(),
                            "Home" to WindowsVirtualKey.HOME.toInt(),
                            "End" to WindowsVirtualKey.END.toInt(),
                            "PgUp" to WindowsVirtualKey.PAGE_UP.toInt(),
                            "PgDn" to WindowsVirtualKey.PAGE_DOWN.toInt(),
                            "←" to WindowsVirtualKey.LEFT.toInt(),
                            "↑" to WindowsVirtualKey.UP.toInt(),
                            "↓" to WindowsVirtualKey.DOWN.toInt(),
                            "→" to WindowsVirtualKey.RIGHT.toInt(),
                            "PrtSc" to 0x2C
                        )
                        2 -> (1..12).map { "F$it" to (0x6F + it) }
                        else -> ('0'..'9').map { it.toString() to it.code }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    candidateKeys.forEach { (lbl, vkInt) ->
                        val sel = selectedVk == vkInt
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (sel) KbSolidBlue else Color.White.copy(alpha = 0.10f))
                                .clickable { selectedVk = vkInt }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(lbl, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = Color.White)
                        }
                    }
                }

                // Live Preview + Test + Save
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = previewItem.comboDescription,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { onTestShortcut(resolveMods(selectedMods), selectedVk.toUByte()) },
                        border = BorderStroke(1.dp, KbAccentBlue.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = KbAccentBlue, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("测试发送", fontSize = 12.sp, color = KbAccentBlue)
                    }
                    Button(
                        onClick = {
                            val finalTitle = titleInput.trim().ifEmpty { previewItem.comboDescription }
                            onAddShortcut(
                                CustomShortcutItem(
                                    title = finalTitle,
                                    modifiers = selectedMods.toList(),
                                    vkCode = selectedVk
                                )
                            )
                            titleInput = ""
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = KbSolidBlue),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("保存添加", fontSize = 12.sp, color = Color.White)
                    }
                }
            }

            // Existing Shortcuts List
            Text("当前快捷键（${shortcuts.size}）", fontSize = 12.sp, color = Color.White.copy(alpha = 0.60f))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(shortcuts, key = { it.id }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF23252C))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = Color.White)
                            Text(item.comboDescription, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Color.White.copy(alpha = 0.58f))
                        }
                        IconButton(
                            onClick = { onTestShortcut(resolveMods(item.modifiers), item.vkCode.toUByte()) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "测试", tint = KbAccentBlue, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { onDeleteShortcut(item) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", tint = Color(0xFFFF453A), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
