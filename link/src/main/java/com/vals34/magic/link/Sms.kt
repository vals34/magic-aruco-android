package com.vals34.magic.link

import java.io.ByteArrayOutputStream

/** Résultat d'un SMS analysé (prédiction + horodatage signé, null si non signé). */
data class ParsedSms(val prediction: Prediction, val timestampMs: Long?, val signed: Boolean)

/** Format SMS compact (idée et règles de PredictionParser de la 0.5.1 : strict, borné, sans ambiguïté). */
object SmsFormat {
    const val PREFIX = "MA1"
    const val MAX_BODY_CHARS = 480
    private const val SIG_BYTES = 8

    fun format(p: Prediction, secret: ByteArray?, nowMs: Long): String {
        PredictionRules.validate(p)?.let { throw IllegalArgumentException(it) }
        val sb = StringBuilder(PREFIX)
        for (s in p.slots.sortedBy { it.slot }) sb.append(' ').append(s.slot).append(':').append(s.type.smsCode).append(':').append(encode(s.value))
        if (secret == null) return sb.toString()
        sb.append(" i=").append(p.id).append(" t=").append((nowMs / 1000).toString(36))
        val unsigned = sb.toString()
        return unsigned + " s=" + LinkCrypto.hmacB64(secret, unsigned, SIG_BYTES)
    }

    fun parse(body: String, secret: ByteArray?): ParsedSms? {
        val text = body.trim().trim('\uFEFF')
        if (text.isEmpty() || text.length > MAX_BODY_CHARS) return null
        val tokens = text.split(Regex("\\s+"))
        if (!tokens.first().equals(PREFIX, ignoreCase = true)) return null
        var id: String? = null
        var ts: Long? = null
        var sig: String? = null
        val slots = mutableListOf<SlotContent>()
        for ((index, tok) in tokens.withIndex()) {
            if (index == 0) continue
            when {
                tok.startsWith("i=") -> { if (id != null) return null; id = tok.substring(2) }
                tok.startsWith("t=") -> { if (ts != null) return null; ts = tok.substring(2).toLongOrNull(36)?.times(1000) ?: return null }
                tok.startsWith("s=") -> { if (sig != null || index != tokens.lastIndex) return null; sig = tok.substring(2) }
                else -> slots += parseSlot(tok) ?: return null
            }
        }
        if (secret != null) {
            val s = sig ?: return null
            if (id == null || ts == null) return null
            // Forme canonique (préfixe en majuscules, espaces simples, sans le jeton s=) avant de vérifier.
            val canonical = (listOf(PREFIX) + tokens.subList(1, tokens.lastIndex)).joinToString(" ")
            if (!LinkCrypto.constantTimeEquals(LinkCrypto.hmacB64(secret, canonical, SIG_BYTES), s)) return null
        }
        val pid = id ?: ("sms" + LinkCrypto.b64url(LinkCrypto.hmac("sms".toByteArray(), text.toByteArray(Charsets.UTF_8)).copyOf(6)))
        val p = Prediction(pid, slots)
        if (PredictionRules.validate(p) != null) return null
        return ParsedSms(p, ts, secret != null)
    }

    private fun parseSlot(tok: String): SlotContent? {
        val a = tok.indexOf(':')
        val b = tok.indexOf(':', a + 1)
        if (a <= 0 || b != a + 2) return null
        val slot = tok.substring(0, a).toIntOrNull() ?: return null
        val type = ContentType.entries.firstOrNull { it.smsCode == tok[a + 1].uppercaseChar() } ?: return null
        val value = decode(tok.substring(b + 1)) ?: return null
        return SlotContent(slot, type, value)
    }

    internal fun encode(value: String): String {
        val sb = StringBuilder()
        for (ch in value) {
            if (ch == '%' || ch.isWhitespace() || ch.isISOControl()) {
                for (byte in ch.toString().toByteArray(Charsets.UTF_8)) sb.append('%').append("%02X".format(byte.toInt() and 0xFF))
            } else sb.append(ch)
        }
        return sb.toString()
    }

    internal fun decode(value: String): String? {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '%') {
                if (i + 3 > value.length) return null
                val hex = value.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
                out.write(hex); i += 3
            } else {
                out.write(ch.toString().toByteArray(Charsets.UTF_8)); i++
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

/**
 * Anti-rejeu côté récepteur pour les SMS (pas de session) : horodatage dans une fenêtre
 * et identifiant jamais vu. Horloge injectable pour les tests.
 */
class SmsReplayGuard(
    private val windowMs: Long = 30 * 60_000L,
    private val maxFutureMs: Long = 5 * 60_000L,
    private val capacity: Int = 256,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val seen = LinkedHashSet<String>()

    @Synchronized
    fun check(id: String, timestampMs: Long?): String? {
        val ts = timestampMs ?: return "SMS non horodaté"
        val now = clock()
        if (now - ts > windowMs) return "SMS expiré"
        if (ts - now > maxFutureMs) return "SMS daté du futur"
        if (!seen.add(id)) return "SMS rejoué"
        while (seen.size > capacity) seen.remove(seen.first())
        return null
    }
}
