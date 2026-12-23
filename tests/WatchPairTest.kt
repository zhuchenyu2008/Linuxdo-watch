// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.coroutines.*

private fun runSynchronous(action: suspend () -> Unit) {
    var result: Result<Unit>? = null
    action.startCoroutine(object : Continuation<Unit> {
        override val context = EmptyCoroutineContext
        override fun resumeWith(value: Result<Unit>) { result = value }
    })
    requireNotNull(result).getOrThrow()
}

fun main(args: Array<String>) {
    val password = "mock-only".toCharArray()
    val keys = KeyStore.getInstance("PKCS12").apply { File(args.single()).inputStream().use { load(it, password) } }
    val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
    managers.init(keys, password)
    val context = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
    val cert = keys.getCertificate("fixture") as X509Certificate
    val lan = InetAddress.getByName("192.168.50.10") as Inet4Address
    val local = InetAddress.getLoopbackAddress()
    val invite = PairInvite.create(lan, 23456, cert)
    val raw = invite.encode()
    check(PairInvite.decode(raw)?.displayCode == invite.displayCode)
    check(invite.displayCode.length == 6 && !invite.toString().contains(raw))
    for (bad in listOf("example.com", "127.0.0.1", "8.8.8.8", "224.1.1.1", "0.0.0.0",
            "192.168.05.3", "10.500.1.1", "10.0.0", "10.0.0.2?foo=1")) {
        check(PairInvite.decode(raw.replace("192.168.50.10", bad)) == null)
    }
    for (bad in listOf("0", "-7", "80", "65536", "001234", "host")) {
        check(PairInvite.decode(raw.replace("/23456/", "/$bad/")) == null)
    }
    check(PairInvite.decode(raw + "/extra") == null)
    check(PairInvite.decode(raw.dropLast(2)) == null)
    check(PairInvite.decode(raw.replace("LDW1", "LDW0")) == null)
    fun scenario(name: String) {
        val listener = context.serverSocketFactory.createServerSocket(0, 1, local) as SSLServerSocket
        listener.use {
            val actual = PairInvite.create(lan, listener.localPort, cert)
            val fields = actual.encode().split('/').toMutableList()
            val index = if (name == "pin") 3 else 4
            if (name == "pin" || name == "ticket")
                fields[index] = fields[index].map { if (it == '0') '1' else '0' }.joinToString("")
            val scanned = requireNotNull(PairInvite.decode(fields.joinToString("/")))
            val server = FutureTask {
                runCatching {
                    (listener.accept() as SSLSocket).use { client ->
                        actual.receive(client, { name != "expired" }, { it == "mock" })
                    }
                }.getOrNull()
            }
            thread(isDaemon = true) { server.run() }
            var requested = false
            val ok = runCatching {
                Socket(local, listener.localPort).use { socket ->
                    runSynchronous {
                        scanned.deliver(socket) {
                            requested = true
                            when (name) {
                                "oversize" -> "X".repeat(4097)
                                "invalid" -> "unexpected"
                                else -> "mock"
                            }
                        }
                    }
                }
            }.isSuccess
            val received = server.get(10, TimeUnit.SECONDS)
            check((received == "mock") == (name == "ok") && ok == (name == "ok")) { name }
            check(requested == (name in listOf("ok", "oversize", "invalid"))) { "early issuance $name" }
            println("pairing $name passed")
        }
    }
    listOf("ok","pin","ticket","expired","oversize","invalid").forEach(::scenario)
}
