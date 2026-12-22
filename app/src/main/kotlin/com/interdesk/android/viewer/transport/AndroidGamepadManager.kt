package com.interdesk.android.viewer.transport

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.interdesk.protocol.ControlCommandEncoder
import com.interdesk.protocol.GamepadStatePacket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Translates Android Bluetooth/USB-C gamepad `KeyEvent` + `MotionEvent` into Xbox 360 14-byte
 * `GamepadProtocol` (`cmd = 210 / 211`) packets and forwards host rumble (`cmd = 212`) to the controller/phone.
 */
class AndroidGamepadManager(context: Context) {
    private val appContext = context.applicationContext
    private val _connectedControllerCount = MutableStateFlow(0)
    val connectedControllerCount: StateFlow<Int> = _connectedControllerCount.asStateFlow()

    private val _connectedControllerNames = MutableStateFlow<List<String>>(emptyList())
    val connectedControllerNames: StateFlow<List<String>> = _connectedControllerNames.asStateFlow()

    @Volatile private var active = false
    @Volatile private var sendPacket: ((ByteArray) -> Unit)? = null
    private val slotByDeviceId = LinkedHashMap<Int, Int>()
    private val stateBySlot = Array(4) { GamepadStatePacket.neutral(it.toUByte()) }

    fun start(sender: (ByteArray) -> Unit) {
        active = true
        sendPacket = sender
        scanConnectedControllers()
    }

    fun stop() {
        val sender = sendPacket
        if (active && sender != null) {
            for (slot in slotByDeviceId.values) {
                sender(ControlCommandEncoder.gamepadState(GamepadStatePacket.neutral(slot.toUByte())))
                sender(ControlCommandEncoder.gamepadPlug(slot.toUByte(), plugged = false))
            }
        }
        active = false
        sendPacket = null
        slotByDeviceId.clear()
        _connectedControllerCount.value = 0
        _connectedControllerNames.value = emptyList()
    }

    fun scanConnectedControllers() {
        val ids = InputDevice.getDeviceIds()
        val names = ArrayList<String>()
        for (id in ids) {
            val dev = InputDevice.getDevice(id) ?: continue
            if (isGamepad(dev)) {
                names.add(dev.name.ifBlank { "蓝牙/USB 手柄 #${names.size + 1}" })
                if (active) ensureSlot(id)
            }
        }
        _connectedControllerCount.value = names.size
        _connectedControllerNames.value = names
    }

    fun onKeyEvent(event: KeyEvent): Boolean {
        if (!active) return false
        val dev = event.device ?: return false
        if (!isGamepad(dev)) return false
        val mask = xboxButtonMask(event.keyCode) ?: return false
        val slot = ensureSlot(dev.id) ?: return false

        val cur = stateBySlot[slot]
        val nextButtons = if (event.action == KeyEvent.ACTION_DOWN) {
            (cur.buttons.toInt() or mask).toUShort()
        } else {
            (cur.buttons.toInt() and mask.inv()).toUShort()
        }
        val next = cur.copy(buttons = nextButtons)
        if (next != cur) {
            stateBySlot[slot] = next
            sendPacket?.invoke(ControlCommandEncoder.gamepadState(next))
        }
        return true
    }

    fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!active) return false
        val dev = event.device ?: return false
        if (!isGamepad(dev)) return false
        val slot = ensureSlot(dev.id) ?: return false

        val cur = stateBySlot[slot]
        val lx = axisToShort(event.getAxisValue(MotionEvent.AXIS_X))
        val ly = axisToShort(-event.getAxisValue(MotionEvent.AXIS_Y)) // Xbox Y+ is up
        val rx = axisToShort(event.getAxisValue(MotionEvent.AXIS_Z))
        val ry = axisToShort(-event.getAxisValue(MotionEvent.AXIS_RZ))
        val lt = ((event.getAxisValue(MotionEvent.AXIS_LTRIGGER).coerceIn(0f, 1f)) * 255f).roundToInt().toUByte()
        val rt = ((event.getAxisValue(MotionEvent.AXIS_RTRIGGER).coerceIn(0f, 1f)) * 255f).roundToInt().toUByte()

        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        var buttons = cur.buttons.toInt() and (0x000F).inv() // clear dpad bits 0..3
        if (hatY < -0.5f) buttons = buttons or 0x0001 // DPAD_UP
        if (hatY > 0.5f) buttons = buttons or 0x0002  // DPAD_DOWN
        if (hatX < -0.5f) buttons = buttons or 0x0004 // DPAD_LEFT
        if (hatX > 0.5f) buttons = buttons or 0x0008  // DPAD_RIGHT

        val next = cur.copy(
            buttons = buttons.toUShort(),
            leftTrigger = lt,
            rightTrigger = rt,
            thumbLX = lx,
            thumbLY = ly,
            thumbRX = rx,
            thumbRY = ry
        )
        if (next != cur) {
            stateBySlot[slot] = next
            sendPacket?.invoke(ControlCommandEncoder.gamepadState(next))
        }
        return true
    }

    fun handleRumble(slot: UByte, largeMotor: UByte, smallMotor: UByte) {
        val strength = maxOf(largeMotor.toInt(), smallMotor.toInt()).coerceIn(0, 255)
        if (strength == 0) return

        // Prefer vibrating the matched controller's vibratorManager on API 31+
        val deviceId = slotByDeviceId.entries.firstOrNull { it.value == slot.toInt() }?.key
        val devVibrator: Vibrator? = if (deviceId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            InputDevice.getDevice(deviceId)?.vibratorManager?.defaultVibrator?.takeIf { it.hasVibrator() }
        } else null

        val vibrator = devVibrator ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

        if (vibrator?.hasVibrator() == true) {
            runCatching {
                vibrator.vibrate(VibrationEffect.createOneShot(60L, strength.coerceAtLeast(1)))
            }
        }
    }

    private fun ensureSlot(deviceId: Int): Int? {
        slotByDeviceId[deviceId]?.let { return it }
        if (slotByDeviceId.size >= 4) return null
        val slot = (0 until 4).firstOrNull { it !in slotByDeviceId.values } ?: return null
        slotByDeviceId[deviceId] = slot
        stateBySlot[slot] = GamepadStatePacket.neutral(slot.toUByte())
        sendPacket?.invoke(ControlCommandEncoder.gamepadPlug(slot.toUByte(), plugged = true))
        _connectedControllerCount.value = slotByDeviceId.size
        return slot
    }

    private fun isGamepad(dev: InputDevice): Boolean {
        val src = dev.sources
        return (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    }

    private fun axisToShort(value: Float): Short {
        val deadzoned = if (abs(value) < 0.08f) 0f else value.coerceIn(-1f, 1f)
        return (deadzoned * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
    }

    private fun xboxButtonMask(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> 0x0001
        KeyEvent.KEYCODE_DPAD_DOWN -> 0x0002
        KeyEvent.KEYCODE_DPAD_LEFT -> 0x0004
        KeyEvent.KEYCODE_DPAD_RIGHT -> 0x0008
        KeyEvent.KEYCODE_BUTTON_START -> 0x0010
        KeyEvent.KEYCODE_BUTTON_SELECT -> 0x0020
        KeyEvent.KEYCODE_BUTTON_THUMBL -> 0x0040
        KeyEvent.KEYCODE_BUTTON_THUMBR -> 0x0080
        KeyEvent.KEYCODE_BUTTON_L1 -> 0x0100
        KeyEvent.KEYCODE_BUTTON_R1 -> 0x0200
        KeyEvent.KEYCODE_BUTTON_MODE -> 0x0400
        KeyEvent.KEYCODE_BUTTON_A -> 0x1000
        KeyEvent.KEYCODE_BUTTON_B -> 0x2000
        KeyEvent.KEYCODE_BUTTON_X -> 0x4000
        KeyEvent.KEYCODE_BUTTON_Y -> 0x8000
        else -> null
    }
}
