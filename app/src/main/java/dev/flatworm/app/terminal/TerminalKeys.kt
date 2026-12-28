package dev.flatworm.app.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * One-shot modifiers latched from the extra key row (Ctrl / Alt).
 * Tapping a latched modifier applies it to exactly the next key or character,
 * then both latches clear. Compose state so key caps can highlight when armed.
 */
class TerminalModifiers {
    var ctrl by mutableStateOf(false)
        private set
    var alt by mutableStateOf(false)
        private set

    val any: Boolean get() = ctrl || alt

    fun toggleCtrl() {
        ctrl = !ctrl
    }

    fun toggleAlt() {
        alt = !alt
    }

    /** Clears both latches after they were applied to one input. */
    fun consume() {
        ctrl = false
        alt = false
    }

    fun clear() = consume()
}

/** Keys the soft keyboard does not provide. */
enum class SpecialKey { ESC, TAB, LEFT, DOWN, UP, RIGHT, ENTER }

/**
 * Encodes a typed code point with latched Ctrl/Alt the way xterm expects.
 * Used by TerminalViewClientImpl.onCodePoint before TerminalView's own logic.
 */
fun modifiedCodePointBytes(codePoint: Int, ctrl: Boolean, alt: Boolean): ByteArray {
    var cp = codePoint
    if (ctrl) {
        cp = when {
            cp in 'a'.code..'z'.code -> cp - 'a'.code + 1
            cp in 'A'.code..'Z'.code -> cp - 'A'.code + 1
            cp == ' '.code || cp == '2'.code -> 0
            cp == '['.code || cp == '3'.code -> 27
            cp == '\\'.code || cp == '4'.code -> 28
            cp == ']'.code || cp == '5'.code -> 29
            cp == '^'.code || cp == '6'.code -> 30
            cp == '_'.code || cp == '7'.code || cp == '/'.code -> 31
            cp == '?'.code || cp == '8'.code -> 127
            else -> cp
        }
    }
    val builder = StringBuilder()
    if (alt) builder.append('\u001b')
    builder.appendCodePoint(cp)
    return builder.toString().toByteArray(Charsets.UTF_8)
}

/**
 * Bytes sent by the extra key row. Arrow keys honour DECCKM (application
 * cursor mode) and Ctrl/Alt use the xterm modifier encoding.
 */
fun specialKeyBytes(
    key: SpecialKey,
    ctrl: Boolean = false,
    alt: Boolean = false,
    cursorApplicationMode: Boolean = false,
): ByteArray {
    val sequence = when (key) {
        SpecialKey.ESC -> "\u001b"
        SpecialKey.TAB -> "\t"
        SpecialKey.ENTER -> "\r"
        SpecialKey.UP, SpecialKey.DOWN, SpecialKey.RIGHT, SpecialKey.LEFT -> {
            val final = when (key) {
                SpecialKey.UP -> 'A'
                SpecialKey.DOWN -> 'B'
                SpecialKey.RIGHT -> 'C'
                SpecialKey.LEFT -> 'D'
                else -> 'A'
            }
            val modifier = 1 + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
            when {
                modifier > 1 -> "\u001b[1;$modifier$final"
                cursorApplicationMode -> "\u001bO$final"
                else -> "\u001b[$final"
            }
        }
    }
    return sequence.toByteArray(Charsets.UTF_8)
}
