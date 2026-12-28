package dev.flatworm.app.terminal

import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * Bridges the Compose extra-key row with Termux's TerminalView:
 *  - reads latched Ctrl/Alt so soft-keyboard characters and hardware key events
 *    are encoded once and the latch is cleared right after;
 *  - pinch to zoom adjusts the font size (rows/columns are recomputed by the view);
 *  - taps are forwarded so the screen can open the keyboard (or the line field).
 */
class TerminalViewClientImpl(
    private val modifiers: TerminalModifiers,
) : TerminalViewClient {

    var onTap: ((TerminalView) -> Unit)? = null
    var fontSizeSp: Int = 13
        private set

    private var viewRef: WeakReference<TerminalView>? = null

    fun bind(view: TerminalView) {
        viewRef = WeakReference(view)
    }

    override fun onScale(scale: Float): Float {
        val view = viewRef?.get() ?: return 1f
        fontSizeSp = (fontSizeSp * scale).roundToInt().coerceIn(9, 22)
        view.setTextSize(fontSizeSp)
        return 1f
    }

    override fun onSingleTapUp(e: MotionEvent) {
        viewRef?.get()?.let { onTap?.invoke(it) }
    }

    override fun shouldBackButtonBeMappedToEscape(): Boolean = false

    override fun shouldEnforceCharBasedInput(): Boolean = false

    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false

    override fun isTerminalViewSelected(): Boolean = true

    override fun copyModeChanged(copyMode: Boolean) = Unit

    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false

    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false

    override fun onLongPress(event: MotionEvent): Boolean = false

    override fun readControlKey(): Boolean = modifiers.ctrl

    override fun readAltKey(): Boolean = modifiers.alt

    override fun readShiftKey(): Boolean = false

    override fun readFnKey(): Boolean = false

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean {
        val ctrl = ctrlDown || modifiers.ctrl
        val alt = modifiers.alt
        if (!ctrl && !alt) return false
        val bytes = modifiedCodePointBytes(codePoint, ctrl, alt)
        if (bytes.isNotEmpty()) session.write(bytes, 0, bytes.size)
        modifiers.consume()
        return true
    }

    override fun onEmulatorSet() = Unit

    override fun logError(tag: String, message: String) {
        Log.e(tag, message)
    }

    override fun logWarn(tag: String, message: String) {
        Log.w(tag, message)
    }

    override fun logInfo(tag: String, message: String) {
        Log.i(tag, message)
    }

    override fun logDebug(tag: String, message: String) {
        Log.d(tag, message)
    }

    override fun logVerbose(tag: String, message: String) {
        Log.v(tag, message)
    }

    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {
        Log.e(tag, message, e)
    }

    override fun logStackTrace(tag: String, e: Exception) {
        Log.e(tag, "stacktrace", e)
    }
}

/**
 * Hosts the real Termux TerminalView for [session]. Keyed by [tabId], so each
 * tab switch attaches a fresh view to the session's persistent emulator: the
 * scrollback, cursor and running process stay in TerminalSession.
 */
@Composable
fun TerminalPane(
    tabId: String,
    session: TerminalSession,
    modifiers: TerminalModifiers,
    onTap: (TerminalView) -> Unit,
    onAttach: (TerminalView) -> Unit,
    onDetach: (TerminalView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnAttach by rememberUpdatedState(onAttach)
    val currentOnDetach by rememberUpdatedState(onDetach)

    key(tabId) {
        val client = remember(tabId) {
            TerminalViewClientImpl(modifiers).also { it.onTap = { view -> currentOnTap(view) } }
        }
        AndroidView(
            modifier = modifier,
            factory = { context ->
                TerminalView(context, null).apply {
                    setTerminalViewClient(client)
                    client.bind(this)
                    setTextSize(client.fontSizeSp)
                    setBackgroundColor(android.graphics.Color.parseColor("#070B09"))
                    isFocusable = true
                    isFocusableInTouchMode = true
                    attachSession(session)
                    currentOnAttach(this)
                }
            },
            update = { view ->
                if (view.currentSession !== session) {
                    view.attachSession(session)
                    currentOnAttach(view)
                }
            },
            onRelease = { view ->
                currentOnDetach(view)
            },
        )
    }
}
