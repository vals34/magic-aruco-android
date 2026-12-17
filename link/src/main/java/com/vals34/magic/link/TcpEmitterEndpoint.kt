package com.vals34.magic.link

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

data class EmitterConfig(
    val deviceName: String = "émetteur",
    val connectTimeoutMs: Int = 4_000,
    val readTimeoutMs: Int = 10_000,
    val pingIntervalMs: Long = 3_000,
    val ackTimeoutMs: Long = 5_000,
    val sendAttempts: Int = 3,
    val reconnectInitialMs: Long = 250,
    val reconnectMaxMs: Long = 5_000,
    val discoveryTimeoutMs: Long = 8_000,
)

/** Le récepteur a coupé sans WELCOME signé : mauvais code / secret, ou pas un récepteur Magic. */
class PairingRejectedException(message: String = "Le récepteur a refusé l'appairage (code ou QR incorrect)") : IOException(message)

/** Le récepteur a refusé la prédiction (contenu invalide). */
class PredictionRejectedException(message: String) : Exception(message)

private class SessionLostException : IOException("connexion perdue")

/**
 * Émetteur TCP (téléphone discret). Après le premier [connect] réussi, une boucle maintient la
 * connexion : ping régulier, détection de coupure, reconnexion automatique avec backoff exponentiel
 * (état [LinkState.Waiting] = reconnexion en cours). [send] attend l'accusé signé et réessaie sur la
 * connexion suivante si besoin (même id : le récepteur déduplique).
 */
class TcpEmitterEndpoint(
    private val config: EmitterConfig = EmitterConfig(),
    private val discovery: Discovery? = null,
    scope: CoroutineScope? = null,
) : EmitterEndpoint {
    private val scope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<LinkState>(LinkState.Stopped)
    override val state: StateFlow<LinkState> = _state.asStateFlow()
    private val _status = MutableStateFlow<ReceiverStatus>(ReceiverStatus.Idle)
    override val receiverStatus: Flow<ReceiverStatus> = _status.asStateFlow()
    private val tracker = DeliveryTracker()
    private val _delivery = MutableStateFlow<Delivery?>(null)

    /** Suivi de la dernière prédiction envoyée (ajout W2, en plus de [receiverStatus]). */
    val delivery: StateFlow<Delivery?> = _delivery.asStateFlow()

    private val session = MutableStateFlow<Session?>(null)
    private var loopJob: Job? = null
    @Volatile private var pairing: PairingInfo? = null

    override suspend fun connect(pairing: PairingInfo): Result<Unit> {
        shutdown()
        this.pairing = pairing
        val first = try {
            withContext(Dispatchers.IO) { openSession(pairing) }
        } catch (e: IOException) {
            _state.value = LinkState.Failed(e.message ?: "connexion impossible")
            return Result.failure(e)
        }
        session.value = first
        _state.value = LinkState.Connected(first.peer)
        loopJob = scope.launch { runLoop(pairing, first) }
        return Result.success(Unit)
    }

    override suspend fun connectByCode(code: String): Result<Unit> {
        if (!LinkCrypto.isValidCode(code)) return Result.failure(IllegalArgumentException("code à 6 chiffres attendu"))
        val d = discovery ?: return Result.failure(IllegalStateException("aucune découverte réseau configurée"))
        val found = withTimeoutOrNull(config.discoveryTimeoutMs) { d.discover(code).first() }
            ?: return Result.failure(IOException("Récepteur introuvable sur ce réseau (essaie le QR ou l'IP)").also {
                _state.value = LinkState.Failed(it.message!!)
            })
        val secret = withContext(Dispatchers.Default) { LinkCrypto.secretFromCode(code) }
        return connect(PairingInfo(found.first, found.second, code, secret))
    }

    private suspend fun runLoop(pairing: PairingInfo, initial: Session) {
        var s: Session? = initial
        var backoff = config.reconnectInitialMs
        while (scope.isActive && this.pairing === pairing) {
            val cur = s ?: try {
                withContext(Dispatchers.IO) { openSession(pairing) }
            } catch (_: IOException) {
                _state.value = LinkState.Waiting(pairing)
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(config.reconnectMaxMs)
                continue
            }
            if (this.pairing !== pairing) { cur.close(); break }
            backoff = config.reconnectInitialMs
            session.value = cur
            _state.value = LinkState.Connected(cur.peer)
            val ping = scope.launch(Dispatchers.IO) {
                while (isActive) {
                    delay(config.pingIntervalMs)
                    try { cur.send(Envelope(t = FrameType.PING)) } catch (_: IOException) { cur.close(); break }
                }
            }
            try {
                withContext(Dispatchers.IO) { readLoop(cur) }
            } finally {
                ping.cancel()
                if (session.value === cur) session.value = null
                cur.close()
                cur.failPending()
            }
            s = null
            if (cur.replaced) {
                // Un autre émetteur a pris la main : on ne se bat pas pour la connexion.
                if (this.pairing === pairing) {
                    this.pairing = null
                    _state.value = LinkState.Failed(REPLACED)
                }
                break
            }
            if (this.pairing === pairing) _state.value = LinkState.Waiting(pairing)
        }
    }

    private fun openSession(pairing: PairingInfo): Session {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(pairing.host, pairing.port), config.connectTimeoutMs)
            socket.soTimeout = config.readTimeoutMs
            socket.tcpNoDelay = true
            val nonce = LinkCrypto.nonce()
            val hello = LinkProtocol.encode(Envelope(t = FrameType.HELLO, ts = System.currentTimeMillis(), n = nonce, peer = config.deviceName), pairing.secret)
            socket.getOutputStream().apply { write((hello + "\n").toByteArray(Charsets.UTF_8)); flush() }
            val reader = LineReader(socket.getInputStream())
            val line = try { reader.readLine() } catch (_: IOException) { null } ?: throw PairingRejectedException()
            val env = LinkProtocol.decode(line, pairing.secret) ?: throw PairingRejectedException()
            val sid = env.sid
            if (env.t != FrameType.WELCOME || env.re != nonce || sid == null) throw PairingRejectedException()
            val s = Session(socket, reader, pairing.secret, sid, env.seq, env.peer?.take(40) ?: "récepteur")
            env.status?.let { onStatus(env.id, it) }
            return s
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
    }

    private fun readLoop(s: Session) {
        try {
            while (true) {
                val line = s.reader.readLine() ?: return
                val env = LinkProtocol.decode(line, s.secret) ?: return
                if (env.sid != s.sid || env.seq <= s.peerSeq) return // rejeu ou hors session
                s.peerSeq = env.seq
                when (env.t) {
                    FrameType.ACK -> env.id?.let { s.pending.remove(it)?.complete(env) }
                    FrameType.STATUS -> env.status?.let { onStatus(env.id, it) }
                    FrameType.BYE -> { s.replaced = true; return }
                    else -> Unit
                }
            }
        } catch (_: IOException) {
            // coupure : la boucle reconnecte
        }
    }

    private fun onStatus(id: String?, status: ReceiverStatus) {
        _status.value = status
        _delivery.value = tracker.onStatus(id, status)
    }

    override suspend fun send(prediction: Prediction): Result<Unit> {
        PredictionRules.validate(prediction)?.let { return Result.failure(IllegalArgumentException(it)) }
        if (pairing == null) return Result.failure(IllegalStateException("pas connecté"))
        _delivery.value = tracker.onSend(prediction.id)
        repeat(config.sendAttempts.coerceAtLeast(1)) {
            val s = withTimeoutOrNull(config.ackTimeoutMs) { session.filterNotNull().first() } ?: return@repeat
            val waiter = CompletableDeferred<Envelope>()
            s.pending[prediction.id] = waiter
            try {
                withContext(Dispatchers.IO) { s.send(Envelope(t = FrameType.PRED, id = prediction.id, pred = prediction)) }
            } catch (_: IOException) {
                s.pending.remove(prediction.id)
                s.close()
                return@repeat
            }
            val ack = withTimeoutOrNull(config.ackTimeoutMs) {
                try { waiter.await() } catch (_: SessionLostException) { null }
            }
            if (ack == null) {
                s.pending.remove(prediction.id)
                s.close() // force une reconnexion propre avant le nouvel essai
                return@repeat
            }
            _delivery.value = tracker.onAck(prediction.id, ack.ok == true, ack.err)
            return if (ack.ok == true) Result.success(Unit)
            else Result.failure(PredictionRejectedException(ack.err ?: "refusé"))
        }
        val reason = "pas d'accusé de réception du récepteur"
        _delivery.value = tracker.onGiveUp(prediction.id, reason)
        return Result.failure(IOException(reason))
    }

    private fun shutdown() {
        pairing = null
        loopJob?.cancel()
        loopJob = null
        session.value?.close()
        session.value = null
    }

    override fun close() {
        shutdown()
        _state.value = LinkState.Stopped
    }

    private companion object {
        const val REPLACED = "Un autre émetteur s'est connecté au récepteur"
    }

    private class Session(
        val socket: Socket,
        val reader: LineReader,
        val secret: ByteArray,
        val sid: String,
        @Volatile var peerSeq: Long,
        val peer: String,
    ) {
        private val out = BufferedOutputStream(socket.getOutputStream())
        private var seq = 0L
        val pending = ConcurrentHashMap<String, CompletableDeferred<Envelope>>()
        @Volatile var replaced = false

        @Synchronized
        fun send(env: Envelope) {
            seq += 1
            val line = LinkProtocol.encode(env.copy(sid = sid, seq = seq, ts = System.currentTimeMillis(), n = LinkCrypto.nonce()), secret)
            out.write((line + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
        }

        fun close() {
            runCatching { socket.close() }
        }

        fun failPending() {
            pending.values.forEach { it.completeExceptionally(SessionLostException()) }
            pending.clear()
        }
    }
}
