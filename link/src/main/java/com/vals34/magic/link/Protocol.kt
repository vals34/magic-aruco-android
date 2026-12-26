package com.vals34.magic.link

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

internal const val PROTOCOL_VERSION = 1

@Serializable
internal enum class FrameType {
    @SerialName("hello") HELLO,
    @SerialName("welcome") WELCOME,
    @SerialName("pred") PRED,
    @SerialName("ack") ACK,
    @SerialName("status") STATUS,
    @SerialName("ping") PING,
    @SerialName("pong") PONG,
    /** Récepteur → ancien émetteur : remplacé par un autre émetteur, ne pas se reconnecter. */
    @SerialName("bye") BYE,
}

/**
 * Trame JSON (une par ligne). Anti-rejeu sur TCP sans dépendre des horloges :
 * - HELLO (émetteur) porte un nonce [n] ; WELCOME (récepteur) le renvoie dans [re] et fixe [sid] ;
 * - ensuite chaque trame porte [sid] et un [seq] strictement croissant par sens.
 * Une trame captée puis rejouée (autre session ou même seq) est refusée et la connexion coupée.
 */
@Serializable
internal data class Envelope(
    val v: Int = PROTOCOL_VERSION,
    val t: FrameType,
    val ts: Long = 0,
    val n: String = "",
    val sid: String? = null,
    val seq: Long = 0,
    val re: String? = null,
    val peer: String? = null,
    val id: String? = null,
    val ok: Boolean? = null,
    val err: String? = null,
    val pred: Prediction? = null,
    val status: ReceiverStatus? = null,
)

/**
 * Ligne signée : le JSON de l'enveloppe, auquel on ajoute en dernier champ
 * "sig" = base64url(HMAC-SHA256(secret, octets UTF-8 du JSON sans ce champ)).
 * Le résultat reste du JSON valide ; la vérification porte sur les octets exacts (pas de canonicalisation).
 */
internal object LinkProtocol {
    const val MAX_LINE_CHARS = 4096
    val json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
    }
    private val SIGNED = Regex("^(\\{.*),\"sig\":\"([A-Za-z0-9_-]{43})\"\\}$")

    fun encode(env: Envelope, secret: ByteArray): String {
        val unsigned = json.encodeToString(Envelope.serializer(), env)
        check(unsigned.endsWith("}"))
        val sig = LinkCrypto.hmacB64(secret, unsigned)
        return unsigned.dropLast(1) + ",\"sig\":\"" + sig + "\"}"
    }

    fun decode(line: String, secret: ByteArray): Envelope? {
        if (line.length > MAX_LINE_CHARS) return null
        val m = SIGNED.matchEntire(line) ?: return null
        val unsigned = m.groupValues[1] + "}"
        if (!LinkCrypto.constantTimeEquals(LinkCrypto.hmacB64(secret, unsigned), m.groupValues[2])) return null
        val env = runCatching { json.decodeFromString(Envelope.serializer(), unsigned) }.getOrNull() ?: return null
        val bounded = env.status?.let { st ->
            if (st is ReceiverStatus.Error && st.report.length > ReceiverStatus.Error.MAX_REPORT_CHARS) {
                st.copy(report = st.report.take(ReceiverStatus.Error.MAX_REPORT_CHARS))
            } else st
        }
        return env.takeIf { it.v == PROTOCOL_VERSION }?.let { if (bounded === it.status) it else it.copy(status = bounded) }
    }
}

internal class LineTooLongException : IOException("ligne trop longue")

/** Lecture ligne par ligne bornée (idée reprise de LocalNetworkServer.readLimitedLine de la 0.5.1). */
internal class LineReader(input: InputStream, private val maxBytes: Int = LinkProtocol.MAX_LINE_CHARS) {
    private val inp = BufferedInputStream(input)

    /** null en fin de flux ; une ligne partielle en fin de flux est ignorée. */
    fun readLine(): String? {
        val buf = ByteArrayOutputStream(256)
        while (true) {
            val b = inp.read()
            if (b == -1) return null
            if (b == '\n'.code) break
            buf.write(b)
            if (buf.size() > maxBytes) throw LineTooLongException()
        }
        return buf.toString(Charsets.UTF_8.name()).removeSuffix("\r")
    }
}
