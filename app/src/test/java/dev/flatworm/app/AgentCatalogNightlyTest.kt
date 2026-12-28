package dev.flatworm.app

import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.agents.AgentManager
import dev.flatworm.app.agents.AgentStatus
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.opencode.OpenCodeV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCatalogNightlyTest {

    @Test
    fun stableCatalogKeepsOpenCodeV1() {
        val opencode = AgentCatalog.catalog(nightly = false).first { it.id == "opencode" }
        assertEquals("OpenCode", opencode.title)
        assertNull(opencode.requiredVersionRegex)
        assertTrue(opencode.debianInstallers.any { it.contains("opencode-ai") || it.contains("opencode.ai/install") })
        assertTrue(opencode.alpineInstallers.any { it.contains("opencode-ai") })
        assertTrue(opencode.alpineInstallers.none { it.contains("@opencode/cli") })
    }

    @Test
    fun nightlyCatalogInstallsOpenCodeV2OnBothDistros() {
        val opencode = AgentCatalog.catalog(nightly = true).first { it.id == "opencode" }
        assertEquals("OpenCode V2", opencode.title)
        assertTrue(opencode.supports(Distro.ALPINE))
        assertTrue(opencode.supports(Distro.DEBIAN))
        for (distro in listOf(Distro.ALPINE, Distro.DEBIAN)) {
            val installers = opencode.installers(distro)
            assertTrue(installers.first().contains("npm install -g @opencode/cli@2"))
            assertTrue(installers.first().contains("rm -f /root/.opencode/bin/opencode"))
            assertTrue(installers.any { it.contains("https://opencode.ai/v2/install") })
            assertTrue(installers.none { it.contains("opencode-ai") })
        }
        assertEquals(OpenCodeV2.VERSION_REGEX, opencode.requiredVersionRegex)
        assertNotNull(opencode.requiredVersionHint)
        val regex = Regex(opencode.requiredVersionRegex!!)
        assertTrue(regex.containsMatchIn("opencode v2.6.7"))
        assertTrue(regex.containsMatchIn("opencode v2.0.0"))
        assertFalse(regex.containsMatchIn("1.19.6"))
        assertFalse(regex.containsMatchIn("opencode v1.19.6"))
        assertFalse(regex.containsMatchIn("opencode v3.0.0"))
    }

    @Test
    fun catalogKeepsOtherAgentsAndOrder() {
        val stable = AgentCatalog.catalog(nightly = false)
        val nightly = AgentCatalog.catalog(nightly = true)
        assertEquals(stable.map { it.id }, nightly.map { it.id })
        assertEquals(listOf("opencode", "claude-code", "antigravity", "grok", "codex"), nightly.map { it.id })
        assertEquals(stable.drop(1), nightly.drop(1))
        assertEquals("opencode", AgentCatalog.defaultSelection.single())
    }

    @Test
    fun nodeGuardDetectsNpmInstallAfterCleanupPrefix() {
        assertTrue(AgentManager.requiresNode("npm install -g opencode-ai"))
        assertTrue(AgentManager.requiresNode("rm -f /root/.opencode/bin/opencode /root/.local/bin/opencode; npm install -g @opencode/cli@2"))
        assertTrue(AgentManager.requiresNode("set -e && npm install -g @openai/codex"))
        assertFalse(AgentManager.requiresNode("curl -fsSL https://opencode.ai/v2/install | bash"))
        assertFalse(AgentManager.requiresNode("echo npm is installed"))
    }

    @Test
    fun v1BinaryIsRejectedAsUnusableByNightlyProbeOutput() {
        val opencode = AgentCatalog.catalog(nightly = true).first { it.id == "opencode" }
        val stdout = "FW_PROBE\topencode\tUNUSABLE\t/usr/local/bin/opencode\tse requiere OpenCode V2 (2.x): 1.19.6\n"
        val parsed = AgentManager.parseProbeOutput(stdout, listOf(opencode), now = 7L)["opencode"]!!
        assertEquals(AgentStatus.State.UNUSABLE, parsed.state)
        assertFalse(parsed.installed)
        assertTrue(parsed.detail!!.contains("OpenCode V2"))
        assertTrue(parsed.detail!!.contains("1.19.6"))
    }
}
