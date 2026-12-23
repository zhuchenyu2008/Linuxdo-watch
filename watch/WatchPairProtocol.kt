// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

internal enum class PairStage { WIFI, CONNECT, TLS, TICKET, SEND, RECEIPT }

// Preserve the cause for local classification, but never render its text.
internal class PairLinkFailure(val stage: PairStage, cause: Exception) : Exception(stage.name, cause)

internal inline fun <T> pairingStep(stage: PairStage, block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    throw PairLinkFailure(stage, e)
}

// This is a one-use connection invitation. No username, forum URL or account
// authorization goes into the QR. The peer address must also be on the current LAN.
internal class PairInvite private constructor(
    val address: Inet4Address, val port: Int, private val fingerprint: ByteArray, private val ticket: ByteArray
) {
    private fun hex(bytes: ByteArray) = buildString {
        for (b in bytes) {
            append("0123456789ABCDEF"[(b.toInt() ushr 4) and 15])
            append("0123456789ABCDEF"[b.toInt() and 15])
        }
    }
    fun encode() = "LDW1/${address.hostAddress}/$port/${hex(fingerprint)}/${hex(ticket)}"
    val displayCode: String get() = hex(hash(encode().toByteArray(Charsets.US_ASCII))).take(6)
    override fun toString() = "PairInvite(redacted)"

    companion object {
        const val LIFETIME = 120
        private fun hash(input: ByteArray) = MessageDigest.getInstance("SHA-256").digest(input)
        fun create(address: Inet4Address, port: Int, leaf: X509Certificate): PairInvite {
            require(address.isSiteLocalAddress && port in 1024..65535)
            return PairInvite(address, port, hash(leaf.encoded), ByteArray(16).also(SecureRandom()::nextBytes))
        }
        fun decode(raw: String): PairInvite? {
            if (raw.length !in 110..135) return null
            val items = raw.split("/")
            if (items.size != 5 || items[0] != "LDW1") return null
            val parts = items[1].split(".")
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for ((idx, s) in parts.withIndex()) {
                val n = s.toIntOrNull() ?: return null
                if (n !in 0..255 || n.toString() != s) return null
                bytes[idx] = n.toByte()
            }
            val addr = InetAddress.getByAddress(bytes) as Inet4Address
            if (!addr.isSiteLocalAddress) return null
            val port = items[2].toIntOrNull() ?: return null
            if (port !in 1024..65535 || port.toString() != items[2]) return null
            fun unhex(s: String, n: Int): ByteArray? {
                if (s.length != n * 2 || s.any { it !in "0123456789ABCDEF" }) return null
                return ByteArray(n) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            }
            return PairInvite(addr, port, unhex(items[3], 32) ?: return null, unhex(items[4], 16) ?: return null)
        }
    }

    // A new isolated TLS context trusts only the exact ephemeral leaf on the
    // physical screen. None of these settings apply to the forum HTTP client.
    private fun clientContext(): SSLContext {
        val manager = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("Client certificates unsupported")
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val leaf = chain.singleOrNull() ?: throw CertificateException("Expected a single paired endpoint")
                leaf.checkValidity()
                if (!MessageDigest.isEqual(hash(leaf.encoded), fingerprint)) throw CertificateException("Wrong watch")
            }
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }
    }

    private fun streams(socket: SSLSocket): Pair<DataInputStream, DataOutputStream> {
        socket.enabledProtocols = arrayOf("TLSv1.3")
        socket.soTimeout = 5500
        socket.startHandshake()
        return DataInputStream(socket.inputStream) to DataOutputStream(socket.outputStream)
    }

    // A probe ends after the ready signal. Watch 233 already treats an EOF
    // here as an interrupted connection and keeps the same QR active.
    suspend fun probe(connection: Socket) = exchange(connection, null)

    suspend fun deliver(connection: Socket, grant: suspend () -> String) = exchange(connection, grant)

    private suspend fun exchange(connection: Socket, grant: (suspend () -> String)?) {
        val tls = pairingStep(PairStage.TLS) {
            clientContext().socketFactory.createSocket(connection, address.hostAddress, port, true) as SSLSocket
        }
        try {
            val (input, output) = pairingStep(PairStage.TLS) { streams(tls) }
            pairingStep(PairStage.TICKET) {
                output.write(ticket)
                output.flush()
                check(input.readUnsignedByte() == 1)
            }
            if (grant == null) return
            // Forum and account errors belong to the caller, not the transport.
            val value = grant().toByteArray(Charsets.UTF_8)
            try {
                pairingStep(PairStage.SEND) {
                    require(value.size in 1..4096)
                    output.writeInt(value.size)
                    output.write(value)
                    output.flush()
                }
                pairingStep(PairStage.RECEIPT) { check(input.readUnsignedByte() == 2) }
            } finally { value.fill(0) }
        } finally {
            // An error in close_notify cannot invalidate an authenticated ACK.
            runCatching { tls.close() }
        }
    }

    fun receive(socket: SSLSocket, stillValid: () -> Boolean, validGrant: (String) -> Boolean): String {
        val (input, output) = streams(socket)
        val proof = ByteArray(ticket.size)
        input.readFully(proof)
        require(MessageDigest.isEqual(proof, ticket) && stillValid())
        output.writeByte(1)
        output.flush()
        socket.soTimeout = 35000
        val length = input.readInt()
        require(length in 1..4096)
        val buffer = ByteArray(length)
        val value = try {
            input.readFully(buffer)
            String(buffer, Charsets.UTF_8)
        } finally { buffer.fill(0) }
        require(stillValid() && validGrant(value))
        output.writeByte(2)
        output.flush()
        return value
    }
}
