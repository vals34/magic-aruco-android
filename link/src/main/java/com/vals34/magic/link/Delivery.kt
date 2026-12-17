package com.vals34.magic.link

/** Suivi d'une prédiction côté émetteur : envoyée → reçue (ack) → rendu x % → prête → lecture. */
sealed interface Delivery {
    val predictionId: String

    data class Sending(override val predictionId: String) : Delivery
    data class Acked(override val predictionId: String) : Delivery
    data class Rendering(override val predictionId: String, val fraction: Float) : Delivery
    data class Ready(override val predictionId: String) : Delivery
    data class Playing(override val predictionId: String) : Delivery
    data class Failed(override val predictionId: String, val reason: String) : Delivery
}

/**
 * Machine à états pure (testée sur JVM). Les statuts ne font qu'avancer ; un statut qui
 * arrive avant l'ack (ack perdu) vaut accusé implicite ; un statut d'une autre prédiction est ignoré.
 */
class DeliveryTracker {
    @Volatile var state: Delivery? = null
        private set

    @Synchronized
    fun onSend(id: String): Delivery = Delivery.Sending(id).also { state = it }

    @Synchronized
    fun onAck(id: String, ok: Boolean, error: String? = null): Delivery? {
        val cur = state ?: return null
        if (cur.predictionId != id || cur is Delivery.Failed) return cur
        val next = if (!ok) Delivery.Failed(id, error ?: "refusé par le récepteur")
        else if (rank(cur) < 1) Delivery.Acked(id) else cur
        return next.also { state = it }
    }

    @Synchronized
    fun onStatus(id: String?, status: ReceiverStatus): Delivery? {
        val cur = state ?: return null
        if ((id != null && id != cur.predictionId) || cur is Delivery.Failed) return cur
        val pid = cur.predictionId
        val next: Delivery = when (status) {
            ReceiverStatus.Idle -> cur
            is ReceiverStatus.Rendering -> {
                val f = status.fraction.coerceIn(0f, 1f)
                when {
                    rank(cur) < 2 -> Delivery.Rendering(pid, f)
                    cur is Delivery.Rendering && f > cur.fraction -> Delivery.Rendering(pid, f)
                    else -> cur
                }
            }
            ReceiverStatus.Ready -> if (rank(cur) < 3) Delivery.Ready(pid) else cur
            ReceiverStatus.Playing -> Delivery.Playing(pid)
            is ReceiverStatus.Error -> Delivery.Failed(pid, status.message)
        }
        return next.also { state = it }
    }

    @Synchronized
    fun onGiveUp(id: String, reason: String): Delivery? {
        val cur = state ?: return null
        if (cur.predictionId != id || rank(cur) >= 1) return cur
        return Delivery.Failed(id, reason).also { state = it }
    }

    private fun rank(d: Delivery): Int = when (d) {
        is Delivery.Sending -> 0
        is Delivery.Acked -> 1
        is Delivery.Rendering -> 2
        is Delivery.Ready -> 3
        is Delivery.Playing -> 4
        is Delivery.Failed -> 5
    }
}
