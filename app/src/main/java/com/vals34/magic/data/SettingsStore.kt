package com.vals34.magic.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

/**
 * [askCode] / [codeHash] : code demandé avant d'ouvrir la vidéo du tour (défaut 1234,
 * stocké haché + salé, jamais en clair). [debugCorners] : dessine les coins suivis dans le rendu.
 */
data class AppSettings(
    val role: Role? = null,
    val dimEmitter: Boolean = true,
    val smsAllowlist: String = "",
    val askCode: Boolean = true,
    val codeHash: String = CodeHash.of(CodeHash.DEFAULT_CODE),
    val debugCorners: Boolean = false,
    /** Émetteur : envoi automatique de la carte après un décompte de 2 s (désactivé par défaut). */
    val autoSendCard: Boolean = false,
    /** Émetteur : durée du dernier rendu réussi (ms), pour l'estimation avant 10 %. */
    val lastRenderMs: Long? = null,
) {
    fun codeMatches(code: String): Boolean = CodeHash.of(code) == codeHash
}

object CodeHash {
    const val DEFAULT_CODE = "1234"
    private const val SALT = "magic-aruco/galerie/v0.7"

    fun of(code: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest((SALT + ":" + code.trim()).toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    fun isValid(code: String): Boolean = code.trim().length in 4..8 && code.trim().all { it.isDigit() }
}

interface SettingsStore {
    val settings: StateFlow<AppSettings>
    fun update(transform: (AppSettings) -> AppSettings)
}

class PrefsSettingsStore(context: Context) : SettingsStore {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    private val lock = Any()
    override val settings: StateFlow<AppSettings> = state

    private fun read() = AppSettings(
        role = prefs.getString(KEY_ROLE, null)?.let { runCatching { Role.valueOf(it) }.getOrNull() },
        dimEmitter = prefs.getBoolean(KEY_DIM, true),
        smsAllowlist = prefs.getString(KEY_ALLOWLIST, "").orEmpty(),
        askCode = prefs.getBoolean(KEY_ASK_CODE, true),
        codeHash = prefs.getString(KEY_CODE_HASH, null) ?: CodeHash.of(CodeHash.DEFAULT_CODE),
        debugCorners = prefs.getBoolean(KEY_DEBUG, false),
        autoSendCard = prefs.getBoolean(KEY_AUTO_SEND_CARD, false),
        lastRenderMs = if (prefs.contains(KEY_LAST_RENDER_MS)) prefs.getLong(KEY_LAST_RENDER_MS, 0L) else null,
    )

    override fun update(transform: (AppSettings) -> AppSettings) {
        // Lecture, transformation, écriture et publication de l'état sous le même verrou :
        // un réglage modifié sur le fil principal ne peut plus être écrasé par une écriture
        // de durée venant de Dispatchers.IO (et inversement).
        synchronized(lock) {
            val next = transform(state.value)
            prefs.edit()
                .putString(KEY_ROLE, next.role?.name)
                .putBoolean(KEY_DIM, next.dimEmitter)
                .putString(KEY_ALLOWLIST, next.smsAllowlist)
                .putBoolean(KEY_ASK_CODE, next.askCode)
                .putString(KEY_CODE_HASH, next.codeHash)
                .putBoolean(KEY_DEBUG, next.debugCorners)
                .putBoolean(KEY_AUTO_SEND_CARD, next.autoSendCard)
                .also { e -> next.lastRenderMs?.let { e.putLong(KEY_LAST_RENDER_MS, it) } ?: e.remove(KEY_LAST_RENDER_MS) }
                .apply()
            state.value = next
        }
    }

    companion object {
        const val PREFS = "magic_settings"
        const val KEY_ROLE = "role"
        const val KEY_DIM = "dim_emitter"
        const val KEY_ALLOWLIST = "sms_allowlist"
        const val KEY_ASK_CODE = "ask_code"
        const val KEY_CODE_HASH = "code_hash"
        const val KEY_DEBUG = "debug_corners"
        const val KEY_AUTO_SEND_CARD = "auto_send_card"
        const val KEY_LAST_RENDER_MS = "last_render_ms"
    }
}

class InMemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private val state = MutableStateFlow(initial)
    private val lock = Any()
    override val settings: StateFlow<AppSettings> = state
    override fun update(transform: (AppSettings) -> AppSettings) {
        synchronized(lock) { state.value = transform(state.value) }
    }
}
