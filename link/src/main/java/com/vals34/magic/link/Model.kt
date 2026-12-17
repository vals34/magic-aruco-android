package com.vals34.magic.link

import kotlinx.serialization.Serializable

@Serializable
enum class ContentType { TEXT, CARD, NUMBER }

/** [value] : texte libre, code carte ("QH" = dame de cœur, "10S", "AS"…), ou nombre. */
@Serializable
data class SlotContent(val slot: Int, val type: ContentType, val value: String)

@Serializable
data class Prediction(val id: String, val slots: List<SlotContent>)

@Serializable
sealed interface ReceiverStatus {
    @Serializable data object Idle : ReceiverStatus
    @Serializable data class Rendering(val fraction: Float) : ReceiverStatus
    @Serializable data object Ready : ReceiverStatus
    @Serializable data class Error(val message: String) : ReceiverStatus
}

/** Contenu du QR / code affiché par le récepteur. [secret] signe les messages (HMAC-SHA256). */
data class PairingInfo(val host: String, val port: Int, val code: String, val secret: ByteArray) {
    fun toQrPayload(): String = TODO("W2 link")

    companion object {
        fun fromQrPayload(payload: String): PairingInfo? = TODO("W2 link")
    }
}

object PredictionCodec {
    fun encodeLine(p: Prediction, secret: ByteArray): String = TODO("W2 link")
    fun decodeLine(line: String, secret: ByteArray): Prediction? = TODO("W2 link")
    /** Format SMS compact, ex. "MA1 0:C:QH 1:T:Paris". */
    fun toSms(p: Prediction): String = TODO("W2 link")
    fun fromSms(body: String): Prediction? = TODO("W2 link")
}
