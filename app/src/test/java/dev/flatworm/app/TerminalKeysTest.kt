package dev.flatworm.app

import dev.flatworm.app.terminal.SpecialKey
import dev.flatworm.app.terminal.modifiedCodePointBytes
import dev.flatworm.app.terminal.specialKeyBytes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalKeysTest {

    private fun modified(cp: Char, ctrl: Boolean = false, alt: Boolean = false): String =
        String(modifiedCodePointBytes(cp.code, ctrl, alt), Charsets.UTF_8)

    @Test
    fun ctrlFoldsLettersAndSymbols() {
        assertEquals("\u0003", modified('c', ctrl = true))
        assertEquals("\u001a", modified('Z', ctrl = true))
        assertEquals("\u0000", modified(' ', ctrl = true))
        assertEquals("\u001b", modified('[', ctrl = true))
        assertEquals("\u001c", modified('\\', ctrl = true))
        assertEquals("\u001d", modified(']', ctrl = true))
        assertEquals("\u001f", modified('/', ctrl = true))
        assertEquals("\u007f", modified('?', ctrl = true))
    }

    @Test
    fun altPrefixesEscapeAndCombinesWithCtrl() {
        assertEquals("\u001bx", modified('x', alt = true))
        assertEquals("\u001b\u0003", modified('c', ctrl = true, alt = true))
        assertEquals("p", modified('p', ctrl = false, alt = false))
    }

    @Test
    fun arrowKeysHonourCursorModeAndModifiers() {
        assertEquals("\u001b[A", String(specialKeyBytes(SpecialKey.UP)))
        assertEquals("\u001b[B", String(specialKeyBytes(SpecialKey.DOWN)))
        assertEquals("\u001b[C", String(specialKeyBytes(SpecialKey.RIGHT)))
        assertEquals("\u001b[D", String(specialKeyBytes(SpecialKey.LEFT)))
        assertEquals("\u001bOA", String(specialKeyBytes(SpecialKey.UP, cursorApplicationMode = true)))
        assertEquals("\u001b[1;5A", String(specialKeyBytes(SpecialKey.UP, ctrl = true)))
        assertEquals("\u001b[1;3C", String(specialKeyBytes(SpecialKey.RIGHT, alt = true)))
        assertEquals("\u001b[1;7D", String(specialKeyBytes(SpecialKey.LEFT, ctrl = true, alt = true)))
    }

    @Test
    fun plainControlKeys() {
        assertArrayEquals(byteArrayOf(0x1b), specialKeyBytes(SpecialKey.ESC))
        assertArrayEquals(byteArrayOf(0x09), specialKeyBytes(SpecialKey.TAB))
        assertArrayEquals(byteArrayOf(0x0d), specialKeyBytes(SpecialKey.ENTER))
        assertArrayEquals(byteArrayOf(0x1b), specialKeyBytes(SpecialKey.ESC, ctrl = true, alt = true))
    }
}
