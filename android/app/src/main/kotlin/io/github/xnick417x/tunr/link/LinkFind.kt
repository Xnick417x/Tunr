package io.github.xnick417x.tunr.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// A computer that says on the network that it takes phones.
internal data class FoundComputer(val id: String, val name: String, val addresses: List<LinkAddress>)

// Looks for computers, until it's cancelled.
internal suspend fun findComputers(context: Context, found: (FoundComputer) -> Unit) = withContext(Dispatchers.Default) {
    val nsd = context.getSystemService(NsdManager::class.java)
    val here = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}
        override fun onStopDiscoveryFailed(type: String, code: Int) {}
        override fun onServiceLost(service: NsdServiceInfo) {}
        override fun onStartDiscoveryFailed(type: String, code: Int) {
            Log.w("Tunr", "looking for computers didn't start ($code)")
        }

        override fun onServiceFound(service: NsdServiceInfo) {
            here.trySend(service)
        }
    }
    val lock = context.getSystemService(WifiManager::class.java).createMulticastLock("tunr-link").apply { setReferenceCounted(false) }
    lock.acquire()
    nsd.discoverServices("_aeri._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
    try {
        // One at a time: older Androids turn a second one down while the first runs.
        for (s in here) withTimeoutOrNull(5_000) { resolve(nsd, s) }?.let(::computer)?.let { withContext(Dispatchers.Main) { found(it) } }
    } finally {
        runCatching { nsd.stopServiceDiscovery(listener) }
        lock.release()
    }
}

@Suppress("DEPRECATION")
private suspend fun resolve(nsd: NsdManager, service: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { c ->
    nsd.resolveService(service, object : NsdManager.ResolveListener {
        override fun onServiceResolved(info: NsdServiceInfo) {
            if (c.isActive) c.resume(info)
        }

        override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
            if (c.isActive) c.resume(null)
        }
    })
}

@Suppress("DEPRECATION")
private fun computer(s: NsdServiceInfo): FoundComputer? {
    fun text(key: String) = s.attributes[key]?.decodeToString()
    if (text("v") != "1" || s.port !in 1..65535) return null
    val id = text("id")?.takeIf(LinkCrypto::isId) ?: return null
    val hosts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) s.hostAddresses else listOfNotNull(s.host)
    val at = LinkAddress.all(hosts.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }, text("a"), s.port)
    return if (at.isEmpty()) null else FoundComputer(id, LinkWire.name(s.serviceName, "Computer"), at)
}
