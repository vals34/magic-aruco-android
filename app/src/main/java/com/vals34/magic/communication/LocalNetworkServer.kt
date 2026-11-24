package com.vals34.magic.communication

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

/**
 * Serveur TCP local (une ligne par prédiction) pour l'assistant sur le même
 * Wi-Fi / hotspot. Timeouts, taille max, validation stricte, relance automatique
 * en cas d'erreur de bind, journal sans le contenu de la prédiction.
 *
 * Les clients sont traités séquentiellement : le trafic attendu est rare
 * (quelques messages courts).
 */
class LocalNetworkServer(
    private val receiver: PredictionReceiver,
    private val port: Int = DEFAULT_PORT,
) {
    private var job: Job? = null
    @Volatile private var server: ServerSocket? = null

    val isRunning: Boolean get() = job?.isActive == true

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            var backoffMs = INITIAL_BACKOFF_MS
            while (isActive) {
                var bound: ServerSocket? = null
                try {
                    bound = ServerSocket().apply {
                        reuseAddress = true
                        soTimeout = ACCEPT_POLL_MS
                        bind(InetSocketAddress(port))
                    }
                    server = bound
                    backoffMs = INITIAL_BACKOFF_MS
                    Log.i(TAG, "écoute sur le port $port")
                    while (isActive && !bound.isClosed) {
                        val client: Socket = try {
                            bound.accept()
                        } catch (_: SocketTimeoutException) {
                            continue
                        }
                        try {
                            handleClient(client)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            Log.w(TAG, "client rejeté ou interrompu")
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Log.w(TAG, "serveur interrompu, relance dans ${backoffMs}ms")
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
                } finally {
                    runCatching { bound?.close() }
                    if (server === bound) server = null
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { server?.close() }
        server = null
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = CLIENT_TIMEOUT_MS
            socket.tcpNoDelay = true
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))
            val line = readLimitedLine(reader) ?: run {
                writeLine(writer, "ERR too-long-or-empty")
                return
            }
            when (val result = receiver.applyPrediction(line)) {
                is PredictionReceiver.ApplyResult.Accepted -> writeLine(writer, "OK slot=${result.slot.index}")
                is PredictionReceiver.ApplyResult.Rejected -> writeLine(writer, "ERR ${result.reason}")
            }
        }
    }

    private fun readLimitedLine(reader: BufferedReader): String? {
        val buf = StringBuilder(128)
        while (true) {
            val ch = reader.read()
            if (ch == -1) break
            if (ch == '\n'.code) break
            if (ch == '\r'.code) continue
            buf.append(ch.toChar())
            if (buf.length > PredictionParser.MAX_RAW_LENGTH) return null
        }
        val line = buf.toString()
        return line.ifBlank { null }
    }

    private fun writeLine(writer: BufferedWriter, text: String) {
        writer.write(text)
        writer.write('\n'.code)
        writer.flush()
    }

    companion object {
        const val DEFAULT_PORT: Int = 8742
        private const val TAG = "LocalNetworkServer"
        private const val ACCEPT_POLL_MS = 2_000
        private const val CLIENT_TIMEOUT_MS = 5_000
        private const val INITIAL_BACKOFF_MS = 250L
        private const val MAX_BACKOFF_MS = 5_000L
    }
}
