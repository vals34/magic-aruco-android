package com.vals34.magic.link

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
enum class ContentType(val smsCode: Char) { TEXT('T'), CARD('C'), NUMBER('N') }

/** [value] : texte libre, code carte ("QH" = dame de cœur, "10S", "AS"…), ou nombre. */
@Serializable
data class SlotContent(val slot: Int, val type: ContentType, val value: String)

@Serializable
data class Prediction(val id: String, val slots: List<SlotContent>)

/**
 * Statut renvoyé par le récepteur à l'émetteur. L'accusé de réception (« reçu ») est une trame
 * à part (voir [Delivery.Acked]) ; ces statuts décrivent la suite : rendu x %, prêt, lecture.
 */
@Serializable
sealed interface ReceiverStatus {
    @Serializable @SerialName("idle") data object Idle : ReceiverStatus
    @Serializable @SerialName("rendering") data class Rendering(val fraction: Float) : ReceiverStatus
    @Serializable @SerialName("ready") data object Ready : ReceiverStatus
    /** Ajouté par W2 : la vidéo est en cours de lecture (l'émetteur peut vibrer / se taire). */
    @Serializable @SerialName("playing") data object Playing : ReceiverStatus
    /**
     * [report] : rapport de diagnostic facultatif (v0.8), borné à [MAX_REPORT_CHARS], absent des
     * trames des anciennes versions (décodage avec valeur par défaut "").
     */
    @Serializable @SerialName("error") data class Error(val message: String, val report: String = "") : ReceiverStatus {
        companion object { const val MAX_REPORT_CHARS = 1200 }
    }
}

/**
 * Contenu du QR / code affiché par le récepteur. [secret] signe les messages (HMAC-SHA256).
 * QR : magic://host:port?c=123456&k=<secret en base64url>
 */
class PairingInfo(val host: String, val port: Int, val code: String, val secret: ByteArray) {
    fun toQrPayload(): String {
        val h = if (host.contains(':') && !host.startsWith("[")) "[" + host + "]" else host
        return SCHEME + "://" + h + ":" + port + "?c=" + code + "&k=" + LinkCrypto.b64url(secret)
    }

    fun copy(host: String = this.host, port: Int = this.port, code: String = this.code, secret: ByteArray = this.secret) =
        PairingInfo(host, port, code, secret)

    override fun equals(other: Any?): Boolean =
        other is PairingInfo && host == other.host && port == other.port && code == other.code &&
            secret.contentEquals(other.secret)

    override fun hashCode(): Int = ((host.hashCode() * 31 + port) * 31 + code.hashCode()) * 31 + secret.contentHashCode()

    /** Le secret n'apparaît jamais dans les journaux. */
    override fun toString(): String = "PairingInfo(host=" + host + ", port=" + port + ", code=" + code + ", secret=***)"

    companion object {
        const val SCHEME = "magic"

        fun fromQrPayload(payload: String): PairingInfo? = runCatching {
            val uri = URI(payload.trim())
            if (!SCHEME.equals(uri.scheme, ignoreCase = true)) return null
            val host = uri.host?.removePrefix("[")?.removeSuffix("]")?.takeIf { it.isNotBlank() } ?: return null
            val port = uri.port.takeIf { it in 1..65535 } ?: return null
            val params = (uri.rawQuery ?: return null).split('&').mapNotNull {
                val eq = it.indexOf('=')
                if (eq <= 0) null else it.substring(0, eq) to it.substring(eq + 1)
            }.toMap()
            val code = params["c"]?.takeIf(LinkCrypto::isValidCode) ?: return null
            val secret = params["k"]?.let(LinkCrypto::fromB64url) ?: return null
            if (secret.size !in LinkCrypto.MIN_SECRET_BYTES..LinkCrypto.MAX_SECRET_BYTES) return null
            PairingInfo(host, port, code, secret)
        }.getOrNull()
    }
}

/** Règles de validation partagées par l'émetteur, le récepteur et le SMS. */
object PredictionRules {
    const val MAX_SLOT = 15
    const val MAX_SLOTS = 8
    const val MAX_VALUE_CHARS = 120
    private val CARD = Regex("^(A|K|Q|J|10|[2-9])[SHDC]$")
    private val NUMBER = Regex("^-?[0-9]{1,15}([.,][0-9]{1,6})?$")
    private val ID = Regex("^[A-Za-z0-9_-]{1,32}$")

    fun isValidId(id: String) = ID.matches(id)

    /** null si valide, sinon la raison (en français). */
    fun validate(p: Prediction): String? {
        if (!isValidId(p.id)) return "identifiant invalide"
        if (p.slots.isEmpty()) return "aucun slot"
        if (p.slots.size > MAX_SLOTS) return "trop de slots"
        if (p.slots.map { it.slot }.toSet().size != p.slots.size) return "slot en double"
        for (s in p.slots) {
            if (s.slot !in 0..MAX_SLOT) return "slot hors limites"
            if (s.value.isBlank()) return "contenu vide"
            if (s.value.length > MAX_VALUE_CHARS) return "contenu trop long"
            if (s.value.any { it.isISOControl() }) return "caractère de contrôle"
            when (s.type) {
                ContentType.CARD -> if (!CARD.matches(s.value)) return "code carte invalide"
                ContentType.NUMBER -> if (!NUMBER.matches(s.value)) return "nombre invalide"
                ContentType.TEXT -> Unit
            }
        }
        return null
    }

    fun newId(): String = LinkCrypto.nonce(6)
}

object PredictionCodec {
    /** Ligne JSON signée (HMAC-SHA256), autonome (sans session) ; voir [LinkProtocol]. */
    fun encodeLine(p: Prediction, secret: ByteArray): String =
        LinkProtocol.encode(Envelope(t = FrameType.PRED, ts = System.currentTimeMillis(), n = LinkCrypto.nonce(), id = p.id, pred = p), secret)

    fun decodeLine(line: String, secret: ByteArray): Prediction? =
        LinkProtocol.decode(line, secret)?.takeIf { it.t == FrameType.PRED }?.pred?.takeIf { PredictionRules.validate(it) == null }

    /**
     * Format SMS compact, ex. "MA1 0:C:QH 1:T:Paris".
     * Avec [secret] : "MA1 0:C:QH 1:T:Tour%20Eiffel i=<id> t=<secondes base36> s=<HMAC tronqué 64 bits>".
     * Espaces, '%' et caractères de contrôle des valeurs sont encodés en %XX (UTF-8).
     */
    fun toSms(p: Prediction, secret: ByteArray? = null, nowMs: Long = System.currentTimeMillis()): String =
        SmsFormat.format(p, secret, nowMs)

    /**
     * Sans [secret] : lecture seule, AUCUNE authentification (aperçu, tests). Le récepteur doit
     * passer le secret d'appairage : la signature est alors obligatoire et vérifiée.
     */
    fun fromSms(body: String, secret: ByteArray? = null): Prediction? = SmsFormat.parse(body, secret)?.prediction
}
