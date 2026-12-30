package io.github.garbaz.thinginoremote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.Inet4Address
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** A camera that announces itself on the network. */
data class FoundCamera(val name: String, val address: String)

/** Finds cameras on the local network: Thingino announces itself over mDNS as "_thingino._tcp". */
object CameraFinder {
    private const val TYPE = "_thingino._tcp"

    /** The cameras there now, each time that changes, for as long as this is collected. */
    fun cameras(context: Context): Flow<List<FoundCamera>> = callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        val found = sortedMapOf<String, FoundCamera>()
        val seen = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        // One after the other: older Android versions refuse a second question while one is open.
        launch {
            for (service in seen) {
                val address = nsd.address(service) ?: continue
                found[service.serviceName] = FoundCamera(service.serviceName, address)
                send(found.values.toList())
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                seen.trySend(service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                launch { if (found.remove(service.serviceName) != null) send(found.values.toList()) }
            }

            override fun onStartDiscoveryFailed(type: String, error: Int) {
                AppLog.warn("Looking for cameras failed: error $error")
                close()
            }

            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
        }
        nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    /** The service's IPv4 address, with its port unless that is HTTP's own; null if it does not answer. */
    @Suppress("DEPRECATION") // The replacements need Android 14.
    private suspend fun NsdManager.address(service: NsdServiceInfo): String? = suspendCancellableCoroutine { waiting ->
        resolveService(service, object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) = waiting.give(
                (info.host as? Inet4Address)?.hostAddress?.let { if (info.port == 80) it else "$it:${info.port}" },
            )

            override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                AppLog.warn("No address for ${info.serviceName}: error $error")
                waiting.give(null)
            }
        })
    }

    private fun CancellableContinuation<String?>.give(address: String?) {
        if (isActive) resume(address)
    }
}
