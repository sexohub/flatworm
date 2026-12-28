package dev.flatworm.app.util

/** POSIX single-quote escaping. Safe for passing arbitrary text as one shell word. */
fun shQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

private val ANSI_CSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
private val ANSI_OSC = Regex("\u001B\\][^\u0007]*(?:\u0007|\u001B\\\\)")
private val CONTROL = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")

fun stripAnsi(text: String): String =
    text.replace(ANSI_OSC, "").replace(ANSI_CSI, "").replace("\r\n", "\n").replace("\r", "")

fun sanitizeLogText(text: String): String = CONTROL.replace(stripAnsi(text), "")

/** Last [maxLines] non-empty lines, each trimmed to [maxLineLength] characters. */
fun tailLines(text: String, maxLines: Int = 12, maxLineLength: Int = 240): List<String> {
    val lines = sanitizeLogText(text)
        .lineSequence()
        .map { it.trimEnd() }
        .filter { it.isNotBlank() }
        .toList()
    return lines.takeLast(maxLines).map { if (it.length > maxLineLength) it.take(maxLineLength) + "…" else it }
}
