package dev.flatworm.app.core

import android.content.Context
import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.linux.Distro

/** Small synchronous preferences store (read once in ViewModel init, written on user action). */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("flatworm_prefs", Context.MODE_PRIVATE)

    fun bootAutostart(): Boolean = sp.getBoolean(KEY_BOOT_AUTOSTART, true)

    fun setBootAutostart(value: Boolean) {
        sp.edit().putBoolean(KEY_BOOT_AUTOSTART, value).apply()
    }

    /** Agent id used for new terminals, or null for a plain shell. */
    fun openWith(): String? = sp.getString(KEY_OPEN_WITH, null)

    fun setOpenWith(agentId: String?) {
        sp.edit().putString(KEY_OPEN_WITH, agentId).apply()
    }

    fun preferredDistro(): Distro = Distro.fromId(sp.getString(KEY_DISTRO, null)) ?: Distro.DEBIAN

    fun setPreferredDistro(distro: Distro) {
        sp.edit().putString(KEY_DISTRO, distro.id).apply()
    }

    fun selectedAgents(): Set<String> =
        sp.getStringSet(KEY_SELECTED_AGENTS, null)?.toSet() ?: AgentCatalog.defaultSelection

    fun setSelectedAgents(ids: Set<String>) {
        sp.edit().putStringSet(KEY_SELECTED_AGENTS, ids).apply()
    }

    private companion object {
        const val KEY_BOOT_AUTOSTART = "boot_autostart"
        const val KEY_OPEN_WITH = "open_with"
        const val KEY_DISTRO = "distro"
        const val KEY_SELECTED_AGENTS = "selected_agents"
    }
}
