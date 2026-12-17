package com.vals34.magic.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

data class ReceiverConfig(
    /** 8742 comme la 0.5.1 ; si occupé, port libre choisi par le système (annoncé par QR/NSD/UDP). 0 = libre. */
    val port: Int = DEFAULT_PORT,
    /** null = toutes les interfaces (Wi-Fi, partage de connexion, Wi-Fi Direct). */
    val bindHost: String? = null,
    /** Adresse mise dans le QR ; null = meilleure IPv4 locale ([NetworkAddresses]). */
    val advertisedHost: String? = null,
    /** Code imposé (sinon aléatoire). */
    val code: String? = null,
    /** Secret imposé (ex. secret déjà appairé, pour que les SMS restent valides). */
    val secret: ByteArray? = null,
    /** true : secret dérivé du code (appairage par code possible) ; false : secret aléatoire, QR obligatoire. */
    val codePairing: Boolean = true,
    val deviceName: String = "récepteur",
    /** L'émetteur envoie un ping toutes les 3 s : au-delà, la connexion est considérée morte. */
    val readTimeoutMs: Int = 15_000,
    val smsWindowMs: Long = 30 * 60_000L,
) {
    companion object { const val DEFAULT_PORT = 8742 }
}

/** Résultat de [TcpReceiverEndpoint.deliverFromSms]. */
sealed interface SmsResult {
    data class Accepted(val prediction: Prediction) : SmsResult
    data class Rejected(val reason: String) : SmsResult
}

/**
 * Récepteur TCP (téléphone qui joue la vidéo). Un seul émetteur actif à la fois : un nouvel
 * émetteur authentifié remplace l'ancien. Chaque prédiction reçoit un accusé signé ; une
 * prédiction renvoyée (même id, après reconnexion) est ré-acquittée sans être ré-émise.
 */
class TcpReceiverEndpoint(
    private val config: ReceiverConfig = ReceiverConfig(),
    private val discovery: Discovery? = null,
    scope: CoroutineScope? = null,
) : ReceiverEndpoint {
    private val scope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<LinkState>(LinkState.Stopped)
    override val state: StateFlow<LinkState> = _state.asStateFlow()
    private val channel = Channel<Prediction>(capacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Un seul collecteur (l'app) ; les prédictions sont mises en tampon jusqu'à la collecte. */
    override val predictions: Flow<Prediction> = channel.receiveAsFlow()

    @Volatile private var server: ServerSocket? = null
    @Volatile private var pairing: PairingInfo? = null
    @Volatile private var active: Connection? = null
    @Volatile private var lastStatus: ReceiverStatus = ReceiverStatus.Idle
    @Volatile private var lastPredictionId: String? = null
    private var acceptJob: Job? = null
    private val seenIds = LinkedHashSet<String>()
    private val smsGuard = SmsReplayGuard(windowMs = config.smsWindowMs)

    val boundPort: Int get() = server?.localPort ?: -1

    override suspend fun start(): PairingInfo = withContext(Dispatchers.IO) {
        val existing = pairing
        if (existing != null && server != null) return@withContext existing
        val ss = bind()
        val code = config.code ?: LinkCrypto.randomCode()
        val secret = config.secret ?: if (config.codePairing) LinkCrypto.secretFromCode(code) else LinkCrypto.randomSecret()
        val host = config.advertisedHost ?: NetworkAddresses.bestLocalIpv4()?.hostAddress ?: "127.0.0.1"
        val info = PairingInfo(host, ss.localPort, code, secret)
        server = ss
        pairing = info
        _state.value = LinkState.Waiting(info)
        runCatching { discovery?.advertise(code, ss.localPort) }
        acceptJob = this@TcpReceiverEndpoint.scope.launch(Dispatchers.IO) { acceptLoop(ss, info) }
        info
    }

    private fun bind(): ServerSocket {
        val addr = config.bindHost?.let(InetAddress::getByName)
        fun open(port: Int) = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(addr, port)) }
        return try {
            open(config.port)
        } catch (e: BindException) {
            if (config.port == 0) throw e
            open(0)
        }
    }

    private fun CoroutineScope.acceptLoop(ss: ServerSocket, info: PairingInfo) {
        while (isActive && !ss.isClosed) {
            val socket = try { ss.accept() } catch (_: IOException) { break }
            launch(Dispatchers.IO) { handle(socket, info) }
        }
    }

    private fun handle(socket: Socket, info: PairingInfo) {
        var conn: Connection? = null
        try {
            socket.soTimeout = config.readTimeoutMs
            socket.tcpNoDelay = true
            val reader = LineReader(socket.getInputStream())
            val hello = reader.readLine()?.let { LinkProtocol.decode(it, info.secret) }
            // Mauvais secret / pas un HELLO : on coupe sans répondre (rien à signer pour un inconnu).
            if (hello == null || hello.t != FrameType.HELLO || hello.sid != null || hello.n.isEmpty()) return
            val c = Connection(socket, info.secret, LinkCrypto.nonce(), hello.peer?.take(40)?.ifBlank { null } ?: "émetteur")
            conn = c
            active?.let { old ->
                runCatching { old.send(Envelope(t = FrameType.BYE, err = "remplacé")) }
                old.close()
            }
            active = c
            c.send(Envelope(t = FrameType.WELCOME, re = hello.n, peer = config.deviceName, status = lastStatus, id = lastPredictionId))
            _state.value = LinkState.Connected(c.peer)
            var lastSeq = 0L
            while (true) {
                val line = reader.readLine() ?: break
                val env = LinkProtocol.decode(line, info.secret) ?: break
                if (env.sid != c.sid || env.seq <= lastSeq) break // rejeu ou hors session
                lastSeq = env.seq
                when (env.t) {
                    FrameType.PRED -> onPrediction(c, env)
                    FrameType.PING -> c.send(Envelope(t = FrameType.PONG))
                    else -> Unit
                }
            }
        } catch (_: IOException) {
            // coupure, délai dépassé ou ligne trop longue : on ferme.
        } finally {
            runCatching { socket.close() }
            val c = conn
            if (c != null && active === c) {
                active = null
                if (server != null && pairing === info) _state.value = LinkState.Waiting(info)
            }
        }
    }

    private fun onPrediction(c: Connection, env: Envelope) {
        val p = env.pred
        val err = if (p == null) "prédiction vide" else PredictionRules.validate(p)
        if (p == null || err != null) {
            c.send(Envelope(t = FrameType.ACK, id = env.id ?: p?.id, ok = false, err = err))
            return
        }
        accept(p)
        c.send(Envelope(t = FrameType.ACK, id = p.id, ok = true))
    }

    /** true si nouvelle (émise vers l'app), false si doublon. */
    private fun accept(p: Prediction): Boolean {
        synchronized(seenIds) {
            if (!seenIds.add(p.id)) return false
            while (seenIds.size > 128) seenIds.remove(seenIds.first())
        }
        lastPredictionId = p.id
        lastStatus = ReceiverStatus.Idle
        channel.trySend(p)
        return true
    }

    override suspend fun publishStatus(status: ReceiverStatus) {
        lastStatus = status
        val c = active ?: return
        withContext(Dispatchers.IO) {
            try {
                c.send(Envelope(t = FrameType.STATUS, status = status, id = lastPredictionId))
            } catch (_: IOException) {
                c.close()
            }
        }
    }

    /**
     * SMS de secours : corps signé avec le secret d'appairage (voir [PredictionCodec.toSms]).
     * Le filtrage par expéditeur (liste blanche) reste dans l'app, qui connaît les réglages.
     */
    fun deliverFromSms(body: String): SmsResult {
        val secret = pairing?.secret ?: config.secret ?: return SmsResult.Rejected("pas appairé")
        val parsed = SmsFormat.parse(body, secret) ?: return SmsResult.Rejected("SMS invalide ou mal signé")
        smsGuard.check(parsed.prediction.id, parsed.timestampMs)?.let { return SmsResult.Rejected(it) }
        if (!accept(parsed.prediction)) return SmsResult.Rejected("déjà reçu")
        return SmsResult.Accepted(parsed.prediction)
    }

    /** Coupe l'émetteur courant (tests de reconnexion). */
    internal fun dropActiveConnection() {
        active?.close()
    }

    override fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { server?.close() }
        server = null
        active?.close()
        active = null
        pairing = null
        runCatching { discovery?.stop() }
        _state.value = LinkState.Stopped
    }

    private class Connection(val socket: Socket, private val secret: ByteArray, val sid: String, val peer: String) {
        private val out = BufferedOutputStream(socket.getOutputStream())
        private var seq = 0L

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
    }
}
