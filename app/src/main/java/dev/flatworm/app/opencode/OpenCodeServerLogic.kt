package dev.flatworm.app.opencode

import dev.flatworm.app.util.shQuote
import java.security.SecureRandom

/**
 * Pure, JVM-testable rules for the nightly OpenCode V2 LAN server.
 *
 * Security posture for this milestone:
 *  - the server is only configured for one Wi-Fi IPv4 address and never bound to 0.0.0.0;
 *  - `service set remote false` is always written; `pair --remote` is never built here;
 *  - pairing links are one-time, short-lived tokens generated on demand;
 *  - scripts embed the password only as an argument to `service set password`, and
 *    error helpers redact it before anything reaches logs or the UI.
 */
object OpenCodeV2 {
    const val PORT = 49374
    const val PAIR_TTL_MS = 5 * 60 * 1000L
    const val PASSWORD_BYTES = 32

    /**
     * `opencode --version` in V2 prints `opencode v2.x.y` (V1 printed a bare 1.x
     * version). The probe shell and Kotlin validation share this requirement so
     * an old V1 binary left in the rootfs is never reported as installed.
     */
    const val VERSION_REGEX = "^opencode v2\\.[0-9]+\\.[0-9]+"
    const val VERSION_HINT = "se requiere OpenCode V2 (2.x)"

    private val VERSION_PATTERN = Regex("""^opencode v2\.\d+\.\d+([-.+].*)?$""")

    fun isV2(versionOutput: String): Boolean {
        val first = versionOutput.trim().lineSequence().firstOrNull()?.trim() ?: return false
        return VERSION_PATTERN.matches(first)
    }
}

enum class OpenCodeServerState { DETENIDO, ESPERANDO_WIFI, INICIANDO, ACTIVO, ERROR }

data class OpenCodeServerStatus(
    val state: OpenCodeServerState = OpenCodeServerState.DETENIDO,
    val message: String = "Servidor OpenCode desactivado",
    val url: String? = null,
    val updatedAt: Long = 0L,
) {
    /** Only a live server advertises its LAN URL. */
    val activeUrl: String? get() = url.takeIf { state == OpenCodeServerState.ACTIVO }

    /** Extra line for the foreground notification; null when the feature is off. */
    fun notificationLine(): String? = when (state) {
        OpenCodeServerState.DETENIDO -> null
        OpenCodeServerState.ESPERANDO_WIFI -> "OpenCode en espera de Wi-Fi"
        OpenCodeServerState.INICIANDO -> "OpenCode iniciando…"
        OpenCodeServerState.ACTIVO ->
            url?.let { "OpenCode LAN: $it · consume batería" } ?: "OpenCode activo en la LAN local"
        OpenCodeServerState.ERROR -> "OpenCode: $message"
    }
}

data class OpenCodePairState(
    val loading: Boolean = false,
    val link: String? = null,
    val generatedAt: Long? = null,
    val expiresAt: Long? = null,
    val error: String? = null,
    val expired: Boolean = false,
)

/** Decisions taken by the daemon supervisor, kept pure so they can be unit tested. */
enum class OpenCodeServerAction {
    DISABLED,
    WAIT_FOR_WIFI,
    WAIT_FOR_ENVIRONMENT,
    CHECK_HEALTH,
    KEEP_ACTIVE,
    START_SERVER,
}

fun planServerAction(
    enabled: Boolean,
    environmentReady: Boolean,
    wifiIpv4: String?,
    activeIp: String?,
    holderRunning: Boolean,
    healthy: Boolean?,
): OpenCodeServerAction = when {
    !enabled -> OpenCodeServerAction.DISABLED
    wifiIpv4 == null || !isBindableWifiIpv4(wifiIpv4) -> OpenCodeServerAction.WAIT_FOR_WIFI
    !environmentReady -> OpenCodeServerAction.WAIT_FOR_ENVIRONMENT
    activeIp != wifiIpv4 || !holderRunning -> OpenCodeServerAction.START_SERVER
    healthy == null -> OpenCodeServerAction.CHECK_HEALTH
    healthy -> OpenCodeServerAction.KEEP_ACTIVE
    else -> OpenCodeServerAction.START_SERVER
}

// ---------------------------------------------------------------------------
// IPv4 validation
// ---------------------------------------------------------------------------

fun isValidIpv4(text: String): Boolean {
    val parts = text.trim().split('.')
    if (parts.size != 4) return false
    return parts.all { part ->
        part.isNotEmpty() &&
            part.length <= 3 &&
            part.all { it in '0'..'9' } &&
            (part.length == 1 || !part.startsWith('0')) &&
            part.toInt() in 0..255
    }
}

/**
 * An address the Wi-Fi server may bind to. Rejects loopback, "any", link-local
 * (169.254/16), multicast/reserved ranges (>= 224) and the broadcast address.
 */
fun isBindableWifiIpv4(text: String): Boolean {
    if (!isValidIpv4(text)) return false
    val octets = text.trim().split('.').map { it.toInt() }
    if (octets[0] == 0 || octets[0] == 127 || octets[0] >= 224) return false
    if (octets[0] == 169 && octets[1] == 254) return false
    return true
}

fun isPrivateIpv4(text: String): Boolean {
    if (!isValidIpv4(text)) return false
    val o = text.trim().split('.').map { it.toInt() }
    return o[0] == 10 ||
        (o[0] == 172 && o[1] in 16..31) ||
        (o[0] == 192 && o[1] == 168)
}

private fun compareIpv4(a: String, b: String): Int {
    val ao = a.trim().split('.').map { it.toInt() }
    val bo = b.trim().split('.').map { it.toInt() }
    for (i in 0 until 4) {
        val cmp = ao[i].compareTo(bo[i])
        if (cmp != 0) return cmp
    }
    return 0
}

/**
 * Picks the IPv4 address to expose from the LinkProperties of a Wi-Fi network.
 * Prefers private LAN ranges and is deterministic when several addresses exist.
 */
fun selectWifiIpv4(addresses: List<String>): String? = addresses
    .mapNotNull { raw -> raw.trim().takeIf { isBindableWifiIpv4(it) } }
    .distinct()
    .sortedWith(
        compareByDescending<String> { isPrivateIpv4(it) }
            .thenComparator { a, b -> compareIpv4(a, b) },
    )
    .firstOrNull()

// ---------------------------------------------------------------------------
// Service configuration and guest scripts
// ---------------------------------------------------------------------------

/**
 * Settings written with `opencode service set ...`. `remote` is deliberately
 * absent: it is hardcoded to false in [buildConfigureScript] for this milestone.
 */
data class OpenCodeServiceSettings(
    val hostname: String,
    val password: String,
    val port: Int = OpenCodeV2.PORT,
) {
    init {
        require(isBindableWifiIpv4(hostname)) { "La IP Wi-Fi no es válida para enlazar el servidor" }
        require(port in 1..65535) { "Puerto no válido" }
        require(password.isNotBlank()) { "La contraseña no puede estar vacía" }
    }

    val url: String get() = "http://$hostname:$port"
}

fun generatePassword(random: SecureRandom = SecureRandom()): String {
    val bytes = ByteArray(OpenCodeV2.PASSWORD_BYTES)
    random.nextBytes(bytes)
    return buildString(OpenCodeV2.PASSWORD_BYTES * 2) {
        bytes.forEach { byte ->
            val value = byte.toInt() and 0xff
            append("0123456789abcdef"[value ushr 4])
            append("0123456789abcdef"[value and 0x0f])
        }
    }
}

/**
 * Writes the four service settings and stops any running service as a side
 * effect (OpenCode restarts required after any change; the caller starts it
 * through the holder afterwards). `remote false` goes first so remote access is
 * off even if a later setting fails.
 */
fun buildConfigureScript(settings: OpenCodeServiceSettings): String = buildString {
    appendLine("set -e")
    appendLine("opencode service set remote false")
    appendLine("opencode service set hostname ${shQuote(settings.hostname)}")
    appendLine("opencode service set port ${settings.port}")
    appendLine("opencode service set password ${shQuote(settings.password)}")
}.trimEnd()

/**
 * Long-lived proot payload. `opencode service start` detaches a daemon that
 * proot still traces, so proot must stay alive (`--kill-on-exit` cleans it up
 * when this shell exits). The loop watches a stop sentinel written by the app:
 * the holder then runs `service stop` and exits cleanly, avoiding orphan
 * daemons that a SIGKILL of proot would leave behind.
 */
fun buildHolderScript(): String = """
# FLATWORM_OPENCODE_HOLDER
mkdir -p /root/.flatworm
echo ${'$'}${'$'} > /root/.flatworm/holder.pid
rm -f /root/.flatworm/stop
if timeout 45 opencode service start >/dev/null 2>&1; then
  echo FLATWORM_STARTED
else
  if grep -q 'already in use' /root/.local/share/opencode/log/opencode.log 2>/dev/null; then
    echo FLATWORM_PORT_IN_USE
  else
    echo FLATWORM_START_FAILED
  fi
  exit 1
fi
while [ ! -f /root/.flatworm/stop ]; do
  sleep 1
done
rm -f /root/.flatworm/stop
opencode service stop >/dev/null 2>&1 || true
echo FLATWORM_STOPPED
exit 0
""".trimIndent()

/**
 * Idempotent fallback cleanup: kills a stale holder shell (identified by its
 * command-line marker so an unrelated PID reuse is never touched) and asks
 * OpenCode to stop any daemon left behind, even when a previous proot died.
 */
fun buildCleanupScript(): String = """
if [ -f /root/.flatworm/holder.pid ]; then
  pid=${'$'}(cat /root/.flatworm/holder.pid 2>/dev/null || true)
  if [ -n "${'$'}pid" ] && [ -r "/proc/${'$'}pid/cmdline" ] && grep -qa 'FLATWORM_OPENCODE_HOLDER' "/proc/${'$'}pid/cmdline" 2>/dev/null; then
    kill -9 "${'$'}pid" 2>/dev/null || true
  fi
fi
opencode service stop >/dev/null 2>&1 || true
rm -f /root/.flatworm/holder.pid /root/.flatworm/stop
""".trimIndent()

fun buildVersionCheckScript(): String = "opencode --version 2>/dev/null"

/** Health check inside the guest: the CLI authenticates itself from service.json. */
fun buildHealthCheckScript(): String = "timeout 8 opencode api GET /api/info 2>/dev/null"

fun buildPairScript(ip: String, port: Int = OpenCodeV2.PORT): String {
    require(isBindableWifiIpv4(ip)) { "IP no válida para emparejar" }
    require(port in 1..65535) { "Puerto no válido" }
    return "timeout 30 opencode pair --url ${shQuote("http://$ip:$port")} 2>&1"
}

fun redactSecret(text: String, secret: String): String {
    if (secret.isEmpty()) return text
    return text.replace(secret, "***")
}

/** Restart backoff after consecutive start/health failures (3s, 6s, 12s, 24s, 60s cap). */
fun serverBackoffMs(failureCount: Int): Long = when {
    failureCount <= 1 -> 3_000L
    failureCount == 2 -> 6_000L
    failureCount == 3 -> 12_000L
    failureCount == 4 -> 24_000L
    else -> 60_000L
}

// ---------------------------------------------------------------------------
// Output parsers
// ---------------------------------------------------------------------------

data class OpenCodeApiInfo(
    val version: String,
    val pid: Int?,
    val urls: List<String>,
) {
    fun isV2(): Boolean = version.startsWith("2.")

    fun serves(ip: String, port: Int = OpenCodeV2.PORT): Boolean =
        isV2() && urls.any { normalizeBaseUrl(it) == "http://$ip:$port" }
}

private fun normalizeBaseUrl(url: String): String = url.trim().trimEnd('/')

/**
 * Parses `opencode api GET /api/info` output:
 * `{"version":"2.6.7","pid":123,"urls":["http://192.168.1.42:49374"],...}`.
 * `opencode service status` is avoided for health because under emulated arm64
 * (QEMU + proot) it reports "stopped" while the API is perfectly alive.
 */
fun parseApiInfo(output: String): OpenCodeApiInfo? {
    val version = Regex(""""version"\s*:\s*"([^"]+)"""").find(output)?.groupValues?.getOrNull(1) ?: return null
    val pid = Regex(""""pid"\s*:\s*(\d+)""").find(output)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val urlsBlock = Regex(""""urls"\s*:\s*\[([^\]]*)\]""").find(output)?.groupValues?.getOrNull(1).orEmpty()
    val urls = Regex(""""([^"]+)"""").findAll(urlsBlock).map { it.groupValues[1] }.toList()
    return OpenCodeApiInfo(version = version, pid = pid, urls = urls)
}

object PairLinkParser {
    private val URL_REGEX = Regex("""http://[^\s"'<>]+""")
    private val CONNECT_REGEX = Regex("""^http://([0-9.]+):(\d+)/auth/connect/([A-Za-z0-9_-]+)$""")
    private const val TRAILING_PUNCTUATION = ".,;:)]}'\""

    /**
     * Extracts the local one-time pairing link from `opencode pair` output
     * (which also prints a QR in block characters). Only `http://<IPv4>:<port>/
     * auth/connect/<token>` is accepted; external or remote URLs are rejected.
     */
    fun parse(
        output: String,
        expectedIp: String? = null,
        port: Int = OpenCodeV2.PORT,
    ): String? {
        if (expectedIp != null) require(isBindableWifiIpv4(expectedIp)) { "IP esperada no válida" }
        val clean = dev.flatworm.app.util.stripAnsi(output).replace('\r', '\n')
        for (match in URL_REGEX.findAll(clean)) {
            val candidate = match.value.trimEnd { it in TRAILING_PUNCTUATION }
            val parsed = CONNECT_REGEX.matchEntire(candidate) ?: continue
            val host = parsed.groupValues[1]
            val candidatePort = parsed.groupValues[2].toIntOrNull() ?: continue
            val token = parsed.groupValues[3]
            if (!isBindableWifiIpv4(host)) continue
            if (candidatePort != port) continue
            if (expectedIp != null && host != expectedIp) continue
            if (token.length < 8) continue
            return candidate
        }
        return null
    }
}
