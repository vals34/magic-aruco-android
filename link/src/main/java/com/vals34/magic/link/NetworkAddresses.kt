package com.vals34.magic.link

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Adresses locales. Interfaces Wi-Fi et partage de connexion (wlan*, swlan*, ap*, softap*) en
 * premier, Wi-Fi Direct (p2p*) ensuite, données mobiles (rmnet*, ccmni*) et VPN (tun*) en dernier.
 */
object NetworkAddresses {
    data class Candidate(val interfaceName: String, val address: Inet4Address, val broadcast: InetAddress?)

    fun candidates(): List<Candidate> = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { ni ->
                ni.interfaceAddresses.mapNotNull { ia ->
                    (ia.address as? Inet4Address)?.let { Candidate(ni.name, it, ia.broadcast) }
                }
            }
    }.getOrDefault(emptyList())

    fun rank(interfaceName: String): Int {
        val n = interfaceName.lowercase()
        return when {
            listOf("wlan", "swlan", "softap", "ap").any(n::startsWith) -> 0
            n.startsWith("p2p") -> 1
            n.startsWith("eth") || n.startsWith("en") -> 2
            listOf("rmnet", "ccmni", "tun", "dummy", "ppp").any(n::startsWith) -> 9
            else -> 5
        }
    }

    fun pickBest(list: List<Candidate>): Inet4Address? =
        list.sortedWith(compareBy({ if (it.address.isSiteLocalAddress) 0 else 1 }, { rank(it.interfaceName) })).firstOrNull()?.address

    fun bestLocalIpv4(): Inet4Address? = pickBest(candidates())

    fun broadcastTargets(): List<InetAddress> =
        (candidates().sortedBy { rank(it.interfaceName) }.mapNotNull { it.broadcast } + InetAddress.getByName("255.255.255.255")).distinct()
}
