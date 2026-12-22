package com.interdesk.protocol

/** Windows Virtual-Key (VK) constants & character/HID mapping for Android software/hardware keyboards. */
object WindowsVirtualKey {
    const val BACKSPACE: UByte = 0x08u
    const val TAB: UByte = 0x09u
    const val ENTER: UByte = 0x0Du
    const val SHIFT: UByte = 0x10u
    const val CONTROL: UByte = 0x11u
    const val ALT: UByte = 0x12u
    const val CAPS_LOCK: UByte = 0x14u
    const val ESCAPE: UByte = 0x1Bu
    const val SPACE: UByte = 0x20u
    const val PAGE_UP: UByte = 0x21u
    const val PAGE_DOWN: UByte = 0x22u
    const val END: UByte = 0x23u
    const val HOME: UByte = 0x24u
    const val LEFT: UByte = 0x25u
    const val UP: UByte = 0x26u
    const val RIGHT: UByte = 0x27u
    const val DOWN: UByte = 0x28u
    const val INSERT: UByte = 0x2Du
    const val DELETE: UByte = 0x2Eu
    const val LEFT_WIN: UByte = 0x5Bu
    const val RIGHT_WIN: UByte = 0x5Cu

    const val F1: UByte = 0x70u
    const val F2: UByte = 0x71u
    const val F3: UByte = 0x72u
    const val F4: UByte = 0x73u
    const val F5: UByte = 0x74u
    const val F6: UByte = 0x75u
    const val F7: UByte = 0x76u
    const val F8: UByte = 0x77u
    const val F9: UByte = 0x78u
    const val F10: UByte = 0x79u
    const val F11: UByte = 0x7Au
    const val F12: UByte = 0x7Bu

    /** Maps USB HID Keyboard Usage IDs (Page 0x07) to Windows VK codes. */
    fun vkCodeForHidUsage(hidUsage: Int): UByte? = when (hidUsage) {
        in 0x04..0x1D -> (0x41 + (hidUsage - 0x04)).toUByte() // A..Z
        in 0x1E..0x26 -> (0x31 + (hidUsage - 0x1E)).toUByte() // 1..9
        0x27 -> 0x30u // 0
        0x28 -> ENTER
        0x29 -> ESCAPE
        0x2A -> BACKSPACE
        0x2B -> TAB
        0x2C -> SPACE
        0x2D -> 0xBDu // -
        0x2E -> 0xBBu // =
        0x2F -> 0xDBu // [
        0x30 -> 0xDDu // ]
        0x31 -> 0xDCu // \
        0x33 -> 0xBAu // ;
        0x34 -> 0xDEu // '
        0x35 -> 0xC0u // `
        0x36 -> 0xBCu // ,
        0x37 -> 0xBEu // .
        0x38 -> 0xBFu // /
        0x39 -> CAPS_LOCK
        in 0x3A..0x45 -> (0x70 + (hidUsage - 0x3A)).toUByte() // F1..F12
        0x49 -> INSERT
        0x4A -> HOME
        0x4B -> PAGE_UP
        0x4C -> DELETE
        0x4D -> END
        0x4E -> PAGE_DOWN
        0x4F -> RIGHT
        0x50 -> LEFT
        0x51 -> DOWN
        0x52 -> UP
        0xE0, 0xE4 -> CONTROL
        0xE1, 0xE5 -> SHIFT
        0xE2, 0xE6 -> ALT
        0xE3, 0xE7 -> LEFT_WIN
        else -> null
    }

    data class KeyStroke(
        val vkCode: UByte,
        val requiresShift: Boolean
    )

    /** Maps an ASCII character to a Windows VK code + Shift state. */
    fun keyStrokeFor(character: Char): KeyStroke? = when (character) {
        in 'a'..'z' -> KeyStroke(character.uppercaseChar().code.toUByte(), false)
        in 'A'..'Z' -> KeyStroke(character.code.toUByte(), true)
        in '0'..'9' -> KeyStroke(character.code.toUByte(), false)
        ' ' -> KeyStroke(SPACE, false)
        '\n', '\r' -> KeyStroke(ENTER, false)
        '\t' -> KeyStroke(TAB, false)
        ')' -> KeyStroke(0x30u, true)
        '!' -> KeyStroke(0x31u, true)
        '@' -> KeyStroke(0x32u, true)
        '#' -> KeyStroke(0x33u, true)
        '$' -> KeyStroke(0x34u, true)
        '%' -> KeyStroke(0x35u, true)
        '^' -> KeyStroke(0x36u, true)
        '&' -> KeyStroke(0x37u, true)
        '*' -> KeyStroke(0x38u, true)
        '(' -> KeyStroke(0x39u, true)
        ';' -> KeyStroke(0xBAu, false)
        ':' -> KeyStroke(0xBAu, true)
        '=' -> KeyStroke(0xBBu, false)
        '+' -> KeyStroke(0xBBu, true)
        ',' -> KeyStroke(0xBCu, false)
        '<' -> KeyStroke(0xBCu, true)
        '-' -> KeyStroke(0xBDu, false)
        '_' -> KeyStroke(0xBDu, true)
        '.' -> KeyStroke(0xBEu, false)
        '>' -> KeyStroke(0xBEu, true)
        '/' -> KeyStroke(0xBFu, false)
        '?' -> KeyStroke(0xBFu, true)
        '`' -> KeyStroke(0xC0u, false)
        '~' -> KeyStroke(0xC0u, true)
        '[' -> KeyStroke(0xDBu, false)
        '{' -> KeyStroke(0xDBu, true)
        '\\' -> KeyStroke(0xDCu, false)
        '|' -> KeyStroke(0xDCu, true)
        ']' -> KeyStroke(0xDDu, false)
        '}' -> KeyStroke(0xDDu, true)
        '\'' -> KeyStroke(0xDEu, false)
        '"' -> KeyStroke(0xDEu, true)
        else -> null
    }
}
