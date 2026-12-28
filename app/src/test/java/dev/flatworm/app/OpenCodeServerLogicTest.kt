package dev.flatworm.app

import dev.flatworm.app.opencode.OpenCodePairState
import dev.flatworm.app.opencode.OpenCodeServerAction
import dev.flatworm.app.opencode.OpenCodeServerState
import dev.flatworm.app.opencode.OpenCodeServerStatus
import dev.flatworm.app.opencode.OpenCodeServiceSettings
import dev.flatworm.app.opencode.OpenCodeV2
import dev.flatworm.app.opencode.PairLinkParser
import dev.flatworm.app.opencode.QrCodeEncoder
import dev.flatworm.app.opencode.buildCleanupScript
import dev.flatworm.app.opencode.buildConfigureScript
import dev.flatworm.app.opencode.buildHealthCheckScript
import dev.flatworm.app.opencode.buildHolderScript
import dev.flatworm.app.opencode.buildPairScript
import dev.flatworm.app.opencode.generatePassword
import dev.flatworm.app.opencode.isBindableWifiIpv4
import dev.flatworm.app.opencode.isPrivateIpv4
import dev.flatworm.app.opencode.isValidIpv4
import dev.flatworm.app.opencode.parseApiInfo
import dev.flatworm.app.opencode.planServerAction
import dev.flatworm.app.opencode.redactSecret
import dev.flatworm.app.opencode.selectWifiIpv4
import dev.flatworm.app.opencode.serverBackoffMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeServerLogicTest {

    // --- IPv4 validation ---------------------------------------------------

    @Test
    fun validatesIpv4SyntaxStrictly() {
        assertTrue(isValidIpv4("192.168.1.42"))
        assertTrue(isValidIpv4("10.0.0.1"))
        assertTrue(isValidIpv4("0.0.0.0"))
        assertTrue(isValidIpv4("255.255.255.255"))
        assertFalse(isValidIpv4("192.168.1"))
        assertFalse(isValidIpv4("192.168.1.256"))
        assertFalse(isValidIpv4("192.168.1.-1"))
        assertFalse(isValidIpv4("192.168.1.01"))
        assertFalse(isValidIpv4("192.168.1.42/24"))
        assertFalse(isValidIpv4("fe80::1"))
        assertFalse(isValidIpv4(""))
    }

    @Test
    fun rejectsNonBindableWifiAddresses() {
        assertTrue(isBindableWifiIpv4("192.168.1.42"))
        assertTrue(isBindableWifiIpv4("10.1.2.3"))
        assertFalse(isBindableWifiIpv4("0.0.0.0"))
        assertFalse(isBindableWifiIpv4("0.1.2.3"))
        assertFalse(isBindableWifiIpv4("127.0.0.1"))
        assertFalse(isBindableWifiIpv4("169.254.10.20"))
        assertFalse(isBindableWifiIpv4("224.0.0.1"))
        assertFalse(isBindableWifiIpv4("255.255.255.255"))
        assertFalse(isBindableWifiIpv4("not-an-ip"))
    }

    @Test
    fun selectsPrivateWifiAddressDeterministically() {
        val picked = selectWifiIpv4(
            listOf("fe80::1", "169.254.1.5", "127.0.0.1", "203.0.113.9", "192.168.1.42", "192.168.1.42"),
        )
        assertEquals("192.168.1.42", picked)
        assertTrue(isPrivateIpv4("192.168.1.42"))
        assertTrue(isPrivateIpv4("172.16.0.1"))
        assertTrue(isPrivateIpv4("172.31.255.254"))
        assertFalse(isPrivateIpv4("172.32.0.1"))
        assertFalse(isPrivateIpv4("203.0.113.9"))
        assertEquals("10.0.0.5", selectWifiIpv4(listOf("10.0.0.5", "192.168.1.42")))
        assertNull(selectWifiIpv4(listOf("169.254.1.5", "127.0.0.1")))
        assertNull(selectWifiIpv4(emptyList()))
    }

    // --- Settings + scripts ------------------------------------------------

    @Test
    fun buildsLanOnlyServiceSettingsScript() {
        val settings = OpenCodeServiceSettings(
            hostname = "192.168.1.42",
            password = "s3cr'et-value",
            port = OpenCodeV2.PORT,
        )
        val script = buildConfigureScript(settings)
        assertTrue(script.contains("opencode service set remote false"))
        assertTrue(script.contains("opencode service set hostname '192.168.1.42'"))
        assertTrue(script.contains("opencode service set port 49374"))
        assertTrue(script.contains("opencode service set password 's3cr'\\''et-value'"))
        assertTrue(script.indexOf("remote false") < script.indexOf("service set hostname"))
        assertFalse(script.contains("remote true"))
        assertFalse(script.contains("--remote"))
        assertEquals("http://192.168.1.42:49374", settings.url)
    }

    @Test
    fun rejectsInvalidSettings() {
        assertThrows(IllegalArgumentException::class.java) {
            OpenCodeServiceSettings(hostname = "0.0.0.0", password = "x")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OpenCodeServiceSettings(hostname = "127.0.0.1", password = "x")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OpenCodeServiceSettings(hostname = "192.168.1.42", password = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OpenCodeServiceSettings(hostname = "192.168.1.42", password = "x", port = 0)
        }
    }

    @Test
    fun generatesLongRandomHexPassword() {
        val a = generatePassword()
        val b = generatePassword()
        assertEquals(64, a.length)
        assertTrue(a.matches(Regex("[0-9a-f]{64}")))
        assertFalse(a == b)
    }

    @Test
    fun holderScriptStartsServiceAndStopsViaSentinel() {
        val holder = buildHolderScript()
        assertTrue(holder.contains("FLATWORM_OPENCODE_HOLDER"))
        assertTrue(holder.contains("opencode service start"))
        assertTrue(holder.contains("timeout 45 opencode service start"))
        assertTrue(holder.contains("/root/.flatworm/holder.pid"))
        assertTrue(holder.contains("[ ! -f /root/.flatworm/stop ]"))
        assertTrue(holder.contains("opencode service stop"))
        assertTrue(holder.contains("FLATWORM_PORT_IN_USE"))
        assertFalse(holder.contains("--remote"))
        assertFalse(holder.contains("pair"))

        val cleanup = buildCleanupScript()
        assertTrue(cleanup.contains("FLATWORM_OPENCODE_HOLDER"))
        assertTrue(cleanup.contains("opencode service stop"))
        assertTrue(cleanup.contains("kill -9"))
        assertTrue(cleanup.contains("holder.pid"))
        assertTrue(cleanup.contains("/root/.flatworm/stop"))
    }

    @Test
    fun pairScriptUsesLocalUrlAndNeverRemote() {
        val script = buildPairScript("192.168.1.42")
        assertEquals("timeout 30 opencode pair --url 'http://192.168.1.42:49374' 2>&1", script)
        assertFalse(script.contains("--remote"))
        assertFalse(script.contains("opentunnel", ignoreCase = true))
        assertThrows(IllegalArgumentException::class.java) { buildPairScript("0.0.0.0") }
        assertThrows(IllegalArgumentException::class.java) { buildPairScript("nope") }
    }

    @Test
    fun healthCheckUsesApiInfoInsideGuest() {
        val script = buildHealthCheckScript()
        assertTrue(script.contains("opencode api GET /api/info"))
        assertTrue(script.contains("timeout 8"))
    }

    // --- Server decisions --------------------------------------------------

    @Test
    fun plansServerActionFromNetworkAndEnvironment() {
        assertEquals(
            OpenCodeServerAction.DISABLED,
            planServerAction(enabled = false, environmentReady = true, wifiIpv4 = "192.168.1.42", activeIp = "192.168.1.42", holderRunning = true, healthy = true),
        )
        assertEquals(
            OpenCodeServerAction.WAIT_FOR_WIFI,
            planServerAction(enabled = true, environmentReady = false, wifiIpv4 = null, activeIp = null, holderRunning = false, healthy = null),
        )
        assertEquals(
            OpenCodeServerAction.WAIT_FOR_ENVIRONMENT,
            planServerAction(enabled = true, environmentReady = false, wifiIpv4 = "192.168.1.42", activeIp = null, holderRunning = false, healthy = null),
        )
        assertEquals(
            OpenCodeServerAction.START_SERVER,
            planServerAction(enabled = true, environmentReady = true, wifiIpv4 = "192.168.1.42", activeIp = null, holderRunning = false, healthy = null),
        )
        assertEquals(
            OpenCodeServerAction.START_SERVER,
            planServerAction(enabled = true, environmentReady = true, wifiIpv4 = "192.168.1.50", activeIp = "192.168.1.42", holderRunning = true, healthy = null),
        )
        assertEquals(
            OpenCodeServerAction.START_SERVER,
            planServerAction(enabled = true, environmentReady = true, wifiIpv4 = "192.168.1.42", activeIp = "192.168.1.42", holderRunning = false, healthy = null),
        )
        assertEquals(
            OpenCodeServerAction.CHECK_HEALTH,
            planServerAction(enabled = true, environmentReady = true, wifiIpv4 = "192.168.1.42", activeIp = "192.168.1.42", holderRunning = true, healthy = null),
        )
        assertEquals(
            OpenCodeServerAction.KEEP_ACTIVE,
            planServerAction(enabled = true, environmentReady = true, wifiIpv4 = "192.168.1.42", activeIp = "192.168.1.42", holderRunning = true, healthy = true),
        )
        assertEquals(
            OpenCodeServerAction.START_SERVER,
            planServerAction(enabled = true, environmentReady = true, wifiIpv4 = "192.168.1.42", activeIp = "192.168.1.42", holderRunning = true, healthy = false),
        )
    }

    @Test
    fun backoffCapsAtSixtySeconds() {
        assertEquals(3_000L, serverBackoffMs(1))
        assertEquals(6_000L, serverBackoffMs(2))
        assertEquals(12_000L, serverBackoffMs(3))
        assertEquals(24_000L, serverBackoffMs(4))
        assertEquals(60_000L, serverBackoffMs(5))
        assertEquals(60_000L, serverBackoffMs(99))
    }

    // --- Pair link parsing -------------------------------------------------

    @Test
    fun parsesLocalPairLinkFromAnsiAndQrOutput() {
        val output = "\u001B[1m\n  Open a link to connect. Links work once and expire in 5 minutes.\n\n" +
            "  \u001B[36mhttp://192.168.1.42:49374/auth/connect/8I5UFaykiD5DxjYMGJFzRg\u001B[0m\n\n" +
            "  █████████████████████████████████████\n" +
            "  ██ ▄▄▄▄▄ █▀ █▀▀ ▀▀███▄▄▄▀█▀█ ▄▄▄▄▄ ██\n"
        val expected = "http://192.168.1.42:49374/auth/connect/8I5UFaykiD5DxjYMGJFzRg"
        assertEquals(expected, PairLinkParser.parse(output, expectedIp = "192.168.1.42"))
        // trailing punctuation from prose or markdown
        assertEquals(
            expected,
            PairLinkParser.parse("Abre $expected.", expectedIp = "192.168.1.42"),
        )
        // QR call keeps working without expectedIp as long as the URL is local.
        assertEquals(expected, PairLinkParser.parse(output))
    }

    @Test
    fun rejectsNonLocalOrWrongPairLinks() {
        val local = "http://192.168.1.42:49374/auth/connect/8I5UFaykiD5DxjYMGJFzRg"
        assertNull(PairLinkParser.parse(local, expectedIp = "192.168.1.99"))
        assertNull(PairLinkParser.parse("http://192.168.1.42:49375/auth/connect/8I5UFaykiD5DxjYMGJFzRg"))
        assertNull(PairLinkParser.parse("https://remote.example.com/auth/connect/8I5UFaykiD5DxjYMGJFzRg"))
        assertNull(PairLinkParser.parse("http://192.168.1.42:49374/auth/connect/short"))
        assertNull(PairLinkParser.parse("http://0.0.0.0:49374/auth/connect/8I5UFaykiD5DxjYMGJFzRg"))
        assertNull(PairLinkParser.parse("no links here"))
        assertNull(PairLinkParser.parse(""))
    }

    // --- Version + API parsers --------------------------------------------

    @Test
    fun requiresOpenCodeV2VersionString() {
        assertTrue(OpenCodeV2.isV2("opencode v2.6.7"))
        assertTrue(OpenCodeV2.isV2("opencode v2.0.0\n"))
        assertTrue(OpenCodeV2.isV2("opencode v2.6.7-beta.1"))
        assertFalse(OpenCodeV2.isV2("1.19.6"))
        assertFalse(OpenCodeV2.isV2("opencode v1.19.6"))
        assertFalse(OpenCodeV2.isV2("opencode 2.6.7"))
        assertFalse(OpenCodeV2.isV2("opencode v3.0.0"))
        assertFalse(OpenCodeV2.isV2(""))
        assertTrue(Regex(OpenCodeV2.VERSION_REGEX).containsMatchIn("opencode v2.6.7"))
        assertFalse(Regex(OpenCodeV2.VERSION_REGEX).containsMatchIn("1.19.6"))
    }

    @Test
    fun parsesApiInfoAndChecksListeningUrl() {
        val json = """{"version":"2.6.7","pid":8326,"hostname":"phone","urls":["http://192.168.1.42:49374"],"paths":{"tmp":"/tmp/opencode"},"capabilities":{"persistentPty":true}}"""
        val info = parseApiInfo("noise line\n$json\n")
        assertNotNull(info)
        info!!
        assertEquals("2.6.7", info.version)
        assertEquals(8326, info.pid)
        assertEquals(listOf("http://192.168.1.42:49374"), info.urls)
        assertTrue(info.isV2())
        assertTrue(info.serves("192.168.1.42"))
        assertFalse(info.serves("192.168.1.99"))
        assertFalse(info.serves("192.168.1.42", port = 49375))

        val v1 = parseApiInfo("""{"version":"1.19.6","pid":1,"urls":["http://192.168.1.42:49374"]}""")!!
        assertFalse(v1.isV2())
        assertFalse(v1.serves("192.168.1.42"))

        assertNull(parseApiInfo("stopped"))
        assertNull(parseApiInfo(""))
    }

    @Test
    fun redactsPasswordFromDiagnostics() {
        val password = "supersecretpassword"
        assertEquals("error: *** en service.json", redactSecret("error: $password en service.json", password))
        assertEquals("sin secreto", redactSecret("sin secreto", password))
        assertEquals("x", redactSecret("x", ""))
    }

    // --- Status + QR -------------------------------------------------------

    @Test
    fun statusExposesUrlOnlyWhenActive() {
        val active = OpenCodeServerStatus(
            state = OpenCodeServerState.ACTIVO,
            message = "Servidor OpenCode activo en la Wi-Fi local",
            url = "http://192.168.1.42:49374",
            updatedAt = 10L,
        )
        assertEquals("http://192.168.1.42:49374", active.activeUrl)
        val line = active.notificationLine()
        assertNotNull(line)
        assertTrue(line!!.contains("http://192.168.1.42:49374"))
        assertTrue(line.contains("consume batería"))

        val waiting = active.copy(state = OpenCodeServerState.ESPERANDO_WIFI)
        assertNull(waiting.activeUrl)
        assertTrue(waiting.notificationLine()!!.contains("Wi-Fi"))

        val starting = active.copy(state = OpenCodeServerState.INICIANDO)
        assertTrue(starting.notificationLine()!!.contains("iniciando"))

        val error = active.copy(state = OpenCodeServerState.ERROR, message = "Puerto ocupado")
        assertTrue(error.notificationLine()!!.contains("Puerto ocupado"))

        val off = OpenCodeServerStatus()
        assertNull(off.activeUrl)
        assertNull(off.notificationLine())
        assertEquals(OpenCodeServerState.DETENIDO, off.state)
        assertEquals(OpenCodePairState(), OpenCodePairState())
    }

    @Test
    fun qrEncoderProducesModuleMatrix() {
        val link = "http://192.168.1.42:49374/auth/connect/8I5UFaykiD5DxjYMGJFzRg"
        val matrix = QrCodeEncoder.encode(link, 420)
        assertNotNull(matrix)
        matrix!!
        assertTrue(matrix.isNotEmpty())
        assertEquals(matrix.size, matrix[0].size)
        assertTrue(matrix.any { row -> row.any { it } })
        assertTrue(matrix.any { row -> row.any { !it } })
        assertNull(QrCodeEncoder.encode(""))
        assertNull(QrCodeEncoder.encode(link, 0))
    }
}
