package com.vals34.magic.link

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

sealed interface LinkState {
    data object Stopped : LinkState
    data class Waiting(val pairing: PairingInfo) : LinkState
    data class Connected(val peerName: String) : LinkState
    data class Failed(val reason: String) : LinkState
}

/** Côté téléphone qui joue la vidéo. */
interface ReceiverEndpoint {
    val state: StateFlow<LinkState>
    val predictions: Flow<Prediction>
    suspend fun start(): PairingInfo
    suspend fun publishStatus(status: ReceiverStatus)
    fun stop()
}

/** Côté téléphone discret qui envoie le choix. */
interface EmitterEndpoint {
    val state: StateFlow<LinkState>
    val receiverStatus: Flow<ReceiverStatus>
    /** Par QR, ou par code à 6 chiffres via découverte NSD / broadcast UDP. */
    suspend fun connect(pairing: PairingInfo): Result<Unit>
    suspend fun connectByCode(code: String): Result<Unit>
    /** Renvoie quand l'accusé de réception signé est reçu. */
    suspend fun send(prediction: Prediction): Result<Unit>
    fun close()
}

/** Découverte locale : NsdManager (Android) + broadcast UDP en secours. */
interface Discovery {
    fun advertise(code: String, port: Int)
    fun discover(code: String): Flow<Pair<String, Int>>
    fun stop()
}
