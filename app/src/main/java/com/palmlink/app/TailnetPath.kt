package com.palmlink.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket

/** The CGNAT range alone is not proof that a local address belongs to a VPN. */
internal class TailnetPath private constructor(
    private val network: Network,
    val localIp: String
) {
    fun bind(socket: Socket) {
        network.bindSocket(socket)
        socket.bind(java.net.InetSocketAddress(InetAddress.getByName(localIp), 0))
    }

    fun stillPresent(context: Context): Boolean =
        paths(context).any { it.network == network && it.localIp == localIp }

    companion object {
        private fun paths(context: Context): List<TailnetPath> = runCatching {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            manager.allNetworks.flatMap { network ->
                if (manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true)
                    emptyList()
                else manager.getLinkProperties(network)?.linkAddresses.orEmpty()
                    .mapNotNull { it.address as? Inet4Address }
                    .mapNotNull { it.hostAddress }
                    .filter(::tailnetIp)
                    .distinct()
                    .map { TailnetPath(network, it) }
            }
        }.getOrDefault(emptyList())

        fun resolve(context: Context, requested: String? = null): TailnetPath? {
            val paths = paths(context)
            return paths.filter { requested == null || it.localIp == requested }.singleOrNull()
        }
    }
}

data class WireEndpoints(val localIp: String, val peerIp: String) {
    init { require(tailnetIp(localIp) && tailnetIp(peerIp) && localIp != peerIp) }
    fun localCandidate(s: String) = exactTailnetCandidate(s, localIp)
    fun peerCandidate(s: String) = exactTailnetCandidate(s, peerIp)
    fun selectedPair(local: String, peer: String) =
        exactTailnetCandidate(local, localIp, allowPeerReflexive = true) &&
            exactTailnetCandidate(peer, peerIp, allowPeerReflexive = true)
}

/** ICE must use the same exact IPv4 endpoints as the authenticated signaling socket. */
internal fun exactTailnetCandidate(s: String, endpoint: String, allowPeerReflexive: Boolean = false): Boolean {
    val p = s.trim().split(Regex("\\s+"))
    return tailnetIp(endpoint) && p.size >= 8 &&
        p[0].startsWith("candidate:") && p[0].length > 10 &&
        p[1].toIntOrNull()?.let { it in 1..2 } == true &&
        p[2].lowercase() in listOf("udp", "tcp") &&
        p[3].toLongOrNull()?.let { it in 1..4294967295L } == true &&
        p[4] == endpoint &&
        p[5].toIntOrNull()?.let { it in 1..65535 } == true &&
        p[6] == "typ" && (p[7] == "host" || (allowPeerReflexive && p[7] == "prflx"))
}

internal fun scopedSdp(s: String, allowed: (String) -> Boolean): String =
    s.trimEnd('\r', '\n').lineSequence()
        .filter { !it.startsWith("a=candidate:") || allowed(it.removePrefix("a=")) }
        .joinToString("\r\n") + "\r\n"
