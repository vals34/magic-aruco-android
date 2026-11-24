package com.vals34.magic.communication

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.net.ServerSocket

/**
 * Mini serveur TCP local pour que l'assistant envoie la prédiction
 * (téléphone sur le même Wi-Fi / hotspot, sans passer par Internet).
 *
 * TODO: HTTP minimal (POST /prediction), HTTPS optionnel, découverte (NSD/mDNS),
 * bind sur le hotspot, arrêt propre, journal sans fuite du contenu en prod.
 */
class LocalNetworkServer(
    private val receiver: PredictionReceiver,
    private val port: Int = DEFAULT_PORT,
) {
    private var job: Job? = null
    private var server: ServerSocket? = null

    fun start(scope: CoroutineScope) {
        if (job != null) return
        job = scope.launch(Dispatchers.IO) {
            // TODO: ServerSocket(port), lire une ligne / un body, receiver.applyPrediction(...).
            server = ServerSocket(port)
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { server?.close() }
        server = null
    }

    companion object {
        const val DEFAULT_PORT: Int = 8742
    }
}
