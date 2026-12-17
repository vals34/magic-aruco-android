package com.vals34.magic.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Découverte de secours par broadcast UDP (JVM pur, testée en boucle locale) : l'émetteur diffuse
 * "MAGICARUCO?1 <tag>" sur toutes les adresses de broadcast (Wi-Fi, partage de connexion…), le
 * récepteur répond "MAGICARUCO!1 <tag> <port TCP>" à l'expéditeur. <tag> = [LinkCrypto.discoveryTag].
 */
class UdpDiscovery(
    private val port: Int = DEFAULT_PORT,
    private val targets: () -> List<InetAddress> = { NetworkAddresses.broadcastTargets() },
    private val queryIntervalMs: Long = 700,
    scope: CoroutineScope? = null,
) : Discovery {
    private val scope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var socket: DatagramSocket? = null
    private var job: Job? = null

    override fun advertise(code: String, port: Int) {
        stop()
        val tag = LinkCrypto.discoveryTag(code)
        val s = DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(this@UdpDiscovery.port)) }
        socket = s
        job = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(256)
            val expected = QUERY + " " + tag
            val reply = (ANSWER + " " + tag + " " + port).toByteArray(Charsets.UTF_8)
            while (isActive && !s.isClosed) {
                val pkt = DatagramPacket(buf, buf.size)
                try { s.receive(pkt) } catch (_: IOException) { break }
                if (String(pkt.data, 0, pkt.length, Charsets.UTF_8) == expected) {
                    runCatching { s.send(DatagramPacket(reply, reply.size, pkt.address, pkt.port)) }
                }
            }
        }
    }

    override fun discover(code: String): Flow<Pair<String, Int>> = callbackFlow {
        val tag = LinkCrypto.discoveryTag(code)
        val s = DatagramSocket().apply { broadcast = true; soTimeout = 250 }
        val query = (QUERY + " " + tag).toByteArray(Charsets.UTF_8)
        launch(Dispatchers.IO) {
            while (isActive && !s.isClosed) {
                for (t in targets()) runCatching { s.send(DatagramPacket(query, query.size, t, port)) }
                delay(queryIntervalMs)
            }
        }
        launch(Dispatchers.IO) {
            val buf = ByteArray(256)
            while (isActive && !s.isClosed) {
                val pkt = DatagramPacket(buf, buf.size)
                try { s.receive(pkt) } catch (_: SocketTimeoutException) { continue } catch (_: IOException) { break }
                val parts = String(pkt.data, 0, pkt.length, Charsets.UTF_8).split(' ')
                val tcpPort = parts.getOrNull(2)?.toIntOrNull()
                if (parts.size == 3 && parts[0] == ANSWER && parts[1] == tag && tcpPort != null && tcpPort in 1..65535) {
                    trySend(pkt.address.hostAddress.orEmpty() to tcpPort)
                }
            }
        }
        awaitClose { s.close() }
    }.flowOn(Dispatchers.IO).distinctUntilChanged()

    override fun stop() {
        job?.cancel()
        job = null
        socket?.close()
        socket = null
    }

    companion object {
        const val DEFAULT_PORT = 8743
        const val QUERY = "MAGICARUCO?1"
        const val ANSWER = "MAGICARUCO!1"
    }
}

/** Combine plusieurs découvertes (NSD + UDP) : annonce sur toutes, prend la première réponse. */
class CompositeDiscovery(private val parts: List<Discovery>) : Discovery {
    override fun advertise(code: String, port: Int) = parts.forEach { runCatching { it.advertise(code, port) } }
    override fun discover(code: String): Flow<Pair<String, Int>> = parts.map { it.discover(code) }.merge()
    override fun stop() = parts.forEach { runCatching { it.stop() } }
}
