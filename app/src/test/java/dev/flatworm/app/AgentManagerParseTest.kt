package dev.flatworm.app

import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.agents.AgentManager
import dev.flatworm.app.agents.AgentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentManagerParseTest {

    @Test
    fun parsesLiveProbeLines() {
        val stdout = buildString {
            appendLine("noise from login profile")
            appendLine("FW_PROBE\topencode\tOK\t/root/.opencode/bin/opencode\t1.19.6")
            appendLine("FW_PROBE\tclaude-code\tUNUSABLE\t/usr/local/bin/claude\trc=127 glibc not found")
            appendLine("FW_PROBE\tantigravity\tMISSING\t\t")
            appendLine("FW_PROBE\tgrok\tOK\t/root/.grok/bin/grok\tgrok 1.0.116-beta\r")
            appendLine("FW_PROBE\tunknown-agent\tOK\t/x\t1.0")
        }
        val statuses = AgentManager.parseProbeOutput(stdout, AgentCatalog.all, now = 42L)

        assertEquals(AgentCatalog.all.size, statuses.size)
        val opencode = statuses.getValue("opencode")
        assertEquals(AgentStatus.State.INSTALLED, opencode.state)
        assertEquals("/root/.opencode/bin/opencode", opencode.path)
        assertEquals("1.19.6", opencode.version)
        assertEquals(42L, opencode.checkedAt)

        val claude = statuses.getValue("claude-code")
        assertEquals(AgentStatus.State.UNUSABLE, claude.state)
        assertEquals("/usr/local/bin/claude", claude.path)
        assertTrue(claude.detail!!.contains("rc=127"))
        assertFalse(claude.installed)

        assertEquals(AgentStatus.State.MISSING, statuses.getValue("antigravity").state)
        assertEquals(AgentStatus.State.INSTALLED, statuses.getValue("grok").state)
        // Catalog entries without a line stay UNKNOWN instead of being guessed.
        assertEquals(AgentStatus.State.UNKNOWN, statuses.getValue("codex").state)
    }

    @Test
    fun probeLineWithoutPrefixIsIgnored() {
        // A binary that prints "FW_PROBE..." as part of its version cannot spoof the format
        // without the mandatory prefix + tab structure.
        val stdout = "FW_PROBE opencode OK /bin/x 1.0\nopencode 1.0\n"
        val statuses = AgentManager.parseProbeOutput(stdout, AgentCatalog.all, now = 1L)
        assertEquals(AgentStatus.State.UNKNOWN, statuses.getValue("opencode").state)
    }
}
