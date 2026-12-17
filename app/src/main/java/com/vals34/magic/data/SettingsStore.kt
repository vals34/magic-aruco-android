package com.vals34.magic.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class AppSettings(val role: Role? = null, val dimEmitter: Boolean = true, val smsAllowlist: String = "")

interface SettingsStore {
    val settings: StateFlow<AppSettings>
    fun update(transform: (AppSettings) -> AppSettings)
}

class PrefsSettingsStore(context: Context) : SettingsStore {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    override val settings: StateFlow<AppSettings> = state

    private fun read() = AppSettings(
        role = prefs.getString(KEY_ROLE, null)?.let { runCatching { Role.valueOf(it) }.getOrNull() },
        dimEmitter = prefs.getBoolean(KEY_DIM, true),
        smsAllowlist = prefs.getString(KEY_ALLOWLIST, "").orEmpty(),
    )

    override fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(state.value)
        prefs.edit()
            .putString(KEY_ROLE, next.role?.name)
            .putBoolean(KEY_DIM, next.dimEmitter)
            .putString(KEY_ALLOWLIST, next.smsAllowlist)
            .apply()
        state.value = next
    }

    companion object {
        const val PREFS = "magic_settings"
        const val KEY_ROLE = "role"
        const val KEY_DIM = "dim_emitter"
        const val KEY_ALLOWLIST = "sms_allowlist"
    }
}

class InMemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private val state = MutableStateFlow(initial)
    override val settings: StateFlow<AppSettings> = state
    override fun update(transform: (AppSettings) -> AppSettings) { state.value = transform(state.value) }
}
