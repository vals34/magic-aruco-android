package com.vals34.magic.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.Inet4Address
import kotlin.coroutines.resume

/**
 * Découverte mDNS / DNS-SD avec NsdManager (plateforme Android, sans Google Play Services).
 * Service "_magicaruco._tcp", nom "magic-<tag>" (tag = [LinkCrypto.discoveryTag], pas le code en clair).
 * Les résolutions sont faites une par une (NsdManager refuse les résolutions simultanées avant l'API 34).
 */
class NsdDiscovery(context: Context) : Discovery {
    private val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
    private var registration: NsdManager.RegistrationListener? = null

    override fun advertise(code: String, port: Int) {
        stop()
        val info = NsdServiceInfo().apply {
            serviceName = serviceName(code)
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registration = listener
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    override fun discover(code: String): Flow<Pair<String, Int>> = callbackFlow {
        val wanted = serviceName(code)
        val resolveLock = Mutex()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                close(IllegalStateException("NSD : échec du démarrage ($errorCode)"))
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                // En cas de conflit de nom, Android ajoute " (2)" : on accepte le préfixe.
                if (!serviceInfo.serviceName.startsWith(wanted)) return
                launch { resolveLock.withLock { resolve(serviceInfo)?.let { trySend(it) } } }
            }
        }
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    @Suppress("DEPRECATION") // resolveService : remplacé en API 34 par registerServiceInfoCallback, toujours fonctionnel.
    private suspend fun resolve(service: NsdServiceInfo): Pair<String, Int>? = suspendCancellableCoroutine { cont ->
        nsd.resolveService(service, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                if (cont.isActive) cont.resume(null)
            }
            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val host = hostOf(serviceInfo)
                if (cont.isActive) cont.resume(host?.let { it to serviceInfo.port })
            }
        })
    }

    private fun hostOf(info: NsdServiceInfo): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val all = info.hostAddresses
            (all.firstOrNull { it is Inet4Address } ?: all.firstOrNull())?.hostAddress
        } else {
            @Suppress("DEPRECATION")
            info.host?.hostAddress
        }

    override fun stop() {
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
    }

    companion object {
        const val SERVICE_TYPE = "_magicaruco._tcp"
        fun serviceName(code: String) = "magic-" + LinkCrypto.discoveryTag(code)

        /** Découverte complète conseillée : NSD + broadcast UDP de secours. */
        fun withUdpFallback(context: Context): Discovery = CompositeDiscovery(listOf(NsdDiscovery(context), UdpDiscovery()))

        /**
         * Certains téléphones filtrent les broadcasts / multicast Wi-Fi écran éteint : garder ce verrou
         * pendant le mode show (permission normale CHANGE_WIFI_MULTICAST_STATE, déclarée par :link).
         */
        fun acquireMulticastLock(context: Context): AutoCloseable {
            val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
            val lock = wifi?.createMulticastLock("magic-link")?.apply { setReferenceCounted(false); acquire() }
            return AutoCloseable { runCatching { lock?.release() } }
        }
    }
}
