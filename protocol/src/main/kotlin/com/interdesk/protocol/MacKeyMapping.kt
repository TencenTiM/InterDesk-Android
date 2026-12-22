package com.interdesk.protocol

/**
 * Bidirectional keyboard mapping between macOS Carbon/AppKit `CGKeyCode` (`UShort`)
 * and Windows Virtual-Key (`UByte`).
 */
object MacKeyMapping {
    private val macToWinTable: Map<UShort, UByte> = mapOf(
        // Letters
        0x00 to 0x41, 0x0B to 0x42, 0x08 to 0x43, 0x02 to 0x44,
        0x0E to 0x45, 0x03 to 0x46, 0x05 to 0x47, 0x04 to 0x48,
        0x22 to 0x49, 0x26 to 0x4A, 0x28 to 0x4B, 0x25 to 0x4C,
        0x2E to 0x4D, 0x2D to 0x4E, 0x1F to 0x4F, 0x23 to 0x50,
        0x0C to 0x51, 0x0F to 0x52, 0x01 to 0x53, 0x11 to 0x54,
        0x20 to 0x55, 0x09 to 0x56, 0x0D to 0x57, 0x07 to 0x58,
        0x10 to 0x59, 0x06 to 0x5A,
        // Top-row digits
        0x1D to 0x30, 0x12 to 0x31, 0x13 to 0x32, 0x14 to 0x33,
        0x15 to 0x34, 0x17 to 0x35, 0x16 to 0x36, 0x1A to 0x37,
        0x1C to 0x38, 0x19 to 0x39,
        // Punctuation
        0x1B to 0xBD, 0x18 to 0xBB, 0x21 to 0xDB, 0x1E to 0xDD,
        0x2A to 0xDC, 0x29 to 0xBA, 0x27 to 0xDE, 0x32 to 0xC0,
        0x2B to 0xBC, 0x2F to 0xBE, 0x2C to 0xBF,
        // Control & editing keys
        0x24 to WindowsVirtualKey.ENTER.toInt(),
        0x4C to WindowsVirtualKey.ENTER.toInt(),
        0x30 to WindowsVirtualKey.TAB.toInt(),
        0x31 to WindowsVirtualKey.SPACE.toInt(),
        0x33 to WindowsVirtualKey.BACKSPACE.toInt(),
        0x35 to WindowsVirtualKey.ESCAPE.toInt(),
        0x75 to WindowsVirtualKey.DELETE.toInt(),
        0x72 to WindowsVirtualKey.INSERT.toInt(),
        0x73 to WindowsVirtualKey.HOME.toInt(),
        0x77 to WindowsVirtualKey.END.toInt(),
        0x74 to WindowsVirtualKey.PAGE_UP.toInt(),
        0x79 to WindowsVirtualKey.PAGE_DOWN.toInt(),
        // Arrow keys
        0x7B to WindowsVirtualKey.LEFT.toInt(),
        0x7C to WindowsVirtualKey.RIGHT.toInt(),
        0x7D to WindowsVirtualKey.DOWN.toInt(),
        0x7E to WindowsVirtualKey.UP.toInt(),
        // Function keys
        0x7A to WindowsVirtualKey.F1.toInt(),
        0x78 to WindowsVirtualKey.F2.toInt(),
        0x63 to WindowsVirtualKey.F3.toInt(),
        0x76 to WindowsVirtualKey.F4.toInt(),
        0x60 to WindowsVirtualKey.F5.toInt(),
        0x61 to WindowsVirtualKey.F6.toInt(),
        0x62 to WindowsVirtualKey.F7.toInt(),
        0x64 to WindowsVirtualKey.F8.toInt(),
        0x65 to WindowsVirtualKey.F9.toInt(),
        0x6D to WindowsVirtualKey.F10.toInt(),
        0x67 to WindowsVirtualKey.F11.toInt(),
        0x6F to WindowsVirtualKey.F12.toInt(),
        // Keypad
        0x52 to 0x60, 0x53 to 0x61, 0x54 to 0x62, 0x55 to 0x63,
        0x56 to 0x64, 0x57 to 0x65, 0x58 to 0x66, 0x59 to 0x67,
        0x5B to 0x68, 0x5C to 0x69, 0x43 to 0x6A, 0x45 to 0x6B,
        0x4E to 0x6D, 0x41 to 0x6E, 0x4B to 0x6F,
        // Modifiers
        0x39 to WindowsVirtualKey.CAPS_LOCK.toInt(),
        0x38 to WindowsVirtualKey.SHIFT.toInt(),
        0x3C to WindowsVirtualKey.SHIFT.toInt(),
        0x3B to WindowsVirtualKey.CONTROL.toInt(),
        0x3E to WindowsVirtualKey.CONTROL.toInt(),
        0x3A to WindowsVirtualKey.ALT.toInt(),
        0x3D to WindowsVirtualKey.ALT.toInt(),
        0x37 to WindowsVirtualKey.LEFT_WIN.toInt(),
        0x36 to 0x5C
    ).entries.associate { (k, v) -> k.toUShort() to v.toUByte() }

    private val winToMacTable: Map<UByte, UShort> = buildMap {
        for ((macKey, winVk) in macToWinTable) {
            val existing = this[winVk]
            if (existing == null || macKey < existing) {
                this[winVk] = macKey
            }
        }
        put(WindowsVirtualKey.ENTER, 0x24u)
        put(WindowsVirtualKey.SHIFT, 0x38u)
        put(0xA0u, 0x38u)
        put(0xA1u, 0x3Cu)
        put(WindowsVirtualKey.CONTROL, 0x3Bu)
        put(0xA2u, 0x3Bu)
        put(0xA3u, 0x3Eu)
        put(WindowsVirtualKey.ALT, 0x3Au)
        put(0xA4u, 0x3Au)
        put(0xA5u, 0x3Du)
        put(WindowsVirtualKey.LEFT_WIN, 0x37u)
        put(0x5Cu, 0x36u)
    }

    fun windowsVkForMacKeyCode(keyCode: UShort, mapCommandToControl: Boolean = true): UByte? {
        if (mapCommandToControl) {
            if (keyCode == 0x37u.toUShort() || keyCode == 0x36u.toUShort()) {
                return WindowsVirtualKey.CONTROL
            }
            if (keyCode == 0x3Bu.toUShort() || keyCode == 0x3Eu.toUShort()) {
                return WindowsVirtualKey.LEFT_WIN
            }
        }
        return macToWinTable[keyCode]
    }

    fun macKeyCodeForWindowsVk(vkCode: UByte, mapControlToCommand: Boolean = false): UShort? {
        if (mapControlToCommand) {
            if (vkCode == WindowsVirtualKey.CONTROL || vkCode == 0xA2u.toUByte() || vkCode == 0xA3u.toUByte()) {
                return 0x37u
            }
            if (vkCode == WindowsVirtualKey.LEFT_WIN || vkCode == 0x5Cu.toUByte()) {
                return 0x3Bu
            }
        }
        return winToMacTable[vkCode]
    }
}
