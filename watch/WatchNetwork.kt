// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import do_.linux.lindo.ech.EchGatewayManager
import do_.linux.lindo.ech.NativeEchBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class Route(val wifi: Boolean, val active: Boolean, val accepted: Boolean, val blocked: Boolean)
internal suspend fun route(manager: ConnectivityManager, operation: String, count: Int = 0, body: Int = 0) =
    withContext(Dispatchers.IO) { inspectRoute(manager, operation, count, body) }

private fun inspectRoute(manager: ConnectivityManager, operation: String, count: Int, body: Int): Route {
    val status = runCatching { JSONObject(NativeEchBridge.nativeGetStatusJson()) }.getOrNull() ?: JSONObject()
    val handle = status.optLong("netHandle")
    val caps = runCatching { manager.getNetworkCapabilities(Network.fromNetworkHandle(handle)) }.getOrNull()
    val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)
    val active = status.optString("routeMode") == "ech_direct" && status.optBoolean("bypassVpnRequested") && handle != 0L
    val stats = status.optJSONObject("watch") ?: JSONObject()
    val accepted = active && status.optLong("echHandshakeCount") > 0 && status.optBoolean("lastEchAccepted")
    // No browsing identifiers, credentials, URLs, addresses or text enter this diagnostic.
    Log.i("WristRead", "op=$operation bits=" + (if (android.os.Process.is64Bit()) 64 else 32) +
        " wifi=$wifi bound=" + status.optBoolean("bypassVpnBound") + " ech=$accepted" +
        " count=$count chars=$body stats=$stats")
    return Route(wifi, active, accepted, stats.optBoolean("challenge"))
}

@Composable
internal fun WatchNetwork(manager: ConnectivityManager) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, manager) {
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        val cb = object : ConnectivityManager.NetworkCallback() {}
        var held = false
        fun release() {
            if (held) runCatching { manager.unregisterNetworkCallback(cb) }
            held = false
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && !held) {
                held = runCatching { manager.requestNetwork(request, cb) }.isSuccess
            } else if (event == Lifecycle.Event.ON_STOP) release()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); release() }
    }
}


internal suspend fun awaitRoute(manager: ConnectivityManager) {
    EchGatewayManager.awaitReconcileAndProxyReady()
    repeat(19) {
        if (route(manager, if (it == 0) "ready" else "wait").active) return
        delay(500)
    }
    throw WatchFailure("请连接手表 Wi-Fi，稍后刷新")
}
