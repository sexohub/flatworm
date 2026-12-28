package dev.flatworm.app.core

import android.annotation.SuppressLint
import android.content.Context
import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.opencode.generatePassword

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

    /** Nightly opt-in: start the OpenCode V2 LAN server when the device boots. Default off. */
    fun openCodeServerAutostart(): Boolean = sp.getBoolean(KEY_OPENCODE_SERVER_AUTOSTART, false)

    fun setOpenCodeServerAutostart(value: Boolean) {
        sp.edit().putBoolean(KEY_OPENCODE_SERVER_AUTOSTART, value).apply()
    }

    /**
     * Long random password persisted only in this app's private prefs. Never
     * logged, never shown in the UI and never written to the repo.
     */
    @SuppressLint("ApplySharedPref") // commit(): must be on disk before the service starts using it (called from IO)
    @Synchronized
    fun openCodeServerPassword(): String {
        val existing = sp.getString(KEY_OPENCODE_SERVER_PASSWORD, null)
        if (!existing.isNullOrEmpty()) return existing
        val generated = generatePassword()
        sp.edit().putString(KEY_OPENCODE_SERVER_PASSWORD, generated).commit()
        return generated
    }

    private companion object {
        const val KEY_BOOT_AUTOSTART = "boot_autostart"
        const val KEY_OPEN_WITH = "open_with"
        const val KEY_DISTRO = "distro"
        const val KEY_SELECTED_AGENTS = "selected_agents"
        const val KEY_OPENCODE_SERVER_AUTOSTART = "opencode_server_autostart"
        const val KEY_OPENCODE_SERVER_PASSWORD = "opencode_server_password"
    }
}
