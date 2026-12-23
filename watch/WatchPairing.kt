// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import do_.linux.lindo.core.network.QrLoginManager
import do_.linux.lindo.core.network.QrParseResult
import java.io.Closeable
import java.io.IOException
import java.net.*
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*
import kotlinx.coroutines.*

internal class WatchLan(val network: Network, val address: Inet4Address, private val prefix: IpPrefix) {
    fun contains(peer: InetAddress) = peer is Inet4Address && peer.isSiteLocalAddress &&
        peer != address && prefix.contains(peer)
}

@Suppress("DEPRECATION")
internal fun watchLan(cm: ConnectivityManager, peer: Inet4Address? = null): WatchLan? {
    for (network in cm.allNetworks) {
        val caps = cm.getNetworkCapabilities(network) ?: continue
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) continue
        for (link in cm.getLinkProperties(network)?.linkAddresses.orEmpty()) {
            val ip = link.address as? Inet4Address ?: continue
            if (!ip.isSiteLocalAddress) continue
            val lan = WatchLan(network, ip, IpPrefix(ip, link.prefixLength))
            if (peer == null || lan.contains(peer)) return lan
        }
    }
    return null
}

internal class WatchListener(private val cm: ConnectivityManager) : Closeable {
    private val closed = AtomicBoolean()
    @Volatile private var server: SSLServerSocket? = null
    @Volatile private var current: SSLSocket? = null
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val alias = "lindo-watch-link-" + java.util.UUID.randomUUID()

    private companion object {
        private val inUse = mutableSetOf<String>()
        private val pairingAlias = Regex("lindo-watch-link-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }

    // A killed process does not get a finally block. Reap only orphaned
    // ephemeral pairing keys from this app, leaving session storage intact.
    private fun reserveAlias() = synchronized(inUse) {
        val names = store.aliases()
        while (names.hasMoreElements()) {
            val old = names.nextElement()
            if (old !in inUse && pairingAlias.matches(old)) store.deleteEntry(old)
        }
        inUse.add(alias)
    }

    // Only this session's ephemeral alias is eligible for the server handshake.
    private fun identity(): KeyStore.PrivateKeyEntry {
        val now = System.currentTimeMillis()
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setCertificateSubject(javax.security.auth.x500.X500Principal("CN=LinDo Watch"))
            .setCertificateNotBefore(Date(now - 300_000))
            .setCertificateNotAfter(Date(now + 600_000))
            // Android 11 Conscrypt signs the already hashed TLS 1.3 transcript
            // via NONEwithECDSA. SHA256withECDSA signs the leaf certificate.
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE).build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            .apply { initialize(spec) }.generateKeyPair()
        return store.getEntry(alias, null) as KeyStore.PrivateKeyEntry
    }

    private fun serverSocket(key: KeyStore.PrivateKeyEntry): SSLServerSocket {
        val manager = object : X509KeyManager {
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = null
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = null
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) =
                alias.takeIf { type == "EC" }
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?) =
                arrayOf(alias).takeIf { type == "EC" }
            override fun getCertificateChain(name: String?) =
                arrayOf(key.certificate as X509Certificate).takeIf { name == alias }
            override fun getPrivateKey(name: String?): PrivateKey? = key.privateKey.takeIf { name == alias }
        }
        val tls = SSLContext.getInstance("TLS").apply { init(arrayOf(manager), null, null) }
        return (tls.serverSocketFactory.createServerSocket() as SSLServerSocket).apply {
            enabledProtocols = arrayOf("TLSv1.3")
            soTimeout = 750
        }
    }

    suspend fun waitForGrant(onReady: (PairInvite, Long) -> Unit): String = withContext(Dispatchers.IO) {
        val lan = watchLan(cm) ?: throw WatchFailure("请先连接手表 Wi-Fi")
        try {
            reserveAlias()
            val key = identity()
            val listener = serverSocket(key)
            server = listener
            ensureActive()
            check(!closed.get())
            listener.bind(InetSocketAddress(lan.address, 0), 2)
            val invite = PairInvite.create(lan.address, listener.localPort, key.certificate as X509Certificate)
            val expires = SystemClock.elapsedRealtime() + PairInvite.LIFETIME * 1000L
            withContext(Dispatchers.Main.immediate) { onReady(invite, expires) }
            fun active() = !closed.get() && isActive && SystemClock.elapsedRealtime() < expires
            while (active()) {
                if (cm.getLinkProperties(lan.network)?.linkAddresses?.none { it.address == lan.address } != false)
                    throw WatchFailure("Wi-Fi 有变化，请重新生成")
                val client = try { listener.accept() as SSLSocket } catch (_: SocketTimeoutException) { continue }
                current = client
                try {
                    if (!active() || !lan.contains(client.inetAddress)) continue
                    return@withContext invite.receive(client, ::active) { raw ->
                        val parsed = QrLoginManager.parsePayload(raw) as? QrParseResult.Valid
                        parsed != null && parsed.payload.username.isNotBlank()
                    }
                } catch (e: java.io.IOException) {
                    // An interrupted or unauthenticated connection does not consume the QR.
                } catch (_: IllegalArgumentException) {
                    // Invalid or expired grant. No content or peer data is logged.
                } finally {
                    runCatching { client.close() }
                    current = null
                }
            }
            throw WatchFailure("二维码已过期")
        } finally {
            close()
            synchronized(inUse) {
                inUse.remove(alias)
                runCatching { store.deleteEntry(alias) }
            }
        }
    }

    override fun close() {
        closed.set(true)
        runCatching { server?.close() }
        runCatching { current?.close() }
    }
}

private fun openWatchSocket(cm: ConnectivityManager, lan: WatchLan, invite: PairInvite): Socket {
    // Prefer an ordinary local socket when Wi-Fi is already Android's chosen
    // network. Some phones disallow rebinding sockets to an explicit network.
    // With VPN or cellular as default, use only the selected Wi-Fi network.
    val defaultWifi = cm.activeNetwork == lan.network
    fun open(explicit: Boolean): Socket {
        val socket = if (explicit) lan.network.socketFactory.createSocket() else Socket(Proxy.NO_PROXY)
        try {
            socket.bind(InetSocketAddress(lan.address, 0))
            socket.connect(InetSocketAddress(invite.address, invite.port), 3500)
            if (socket.localAddress != lan.address || socket.inetAddress != invite.address)
                throw IOException("Wi-Fi route changed")
            return socket
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }
    if (!defaultWifi) return open(true)
    return try { open(false) } catch (e: IOException) {
        // A second route is safe only before TLS or any forum operation.
        if (cm.getLinkProperties(lan.network)?.linkAddresses?.none { it.address == lan.address } != false) throw e
        open(true)
    }
}

private suspend fun watchExchange(cm: ConnectivityManager, invite: PairInvite,
    grant: (suspend () -> String)?) = withContext(Dispatchers.IO) {
    val lan = pairingStep(PairStage.WIFI) { watchLan(cm, invite.address) }
        ?: throw WatchFailure("W1 · 未找到手表所在的 Wi-Fi 网段。请让两台设备连接同一家庭 Wi-Fi。")
    val socket = pairingStep(PairStage.CONNECT) { openWatchSocket(cm, lan, invite) }
    try {
        ensureActive()
        if (grant == null) invite.probe(socket)
        else invite.deliver(socket, grant)
    } finally {
        runCatching { socket.close() }
    }
}

internal suspend fun probeWatch(cm: ConnectivityManager, invite: PairInvite) =
    watchExchange(cm, invite, null)

internal suspend fun deliverToWatch(cm: ConnectivityManager, invite: PairInvite,
    grant: suspend () -> String) = watchExchange(cm, invite, grant)
