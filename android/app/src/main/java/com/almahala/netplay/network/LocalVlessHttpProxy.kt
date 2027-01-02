package com.almahala.netplay.network

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory

/**
 * Local loopback HTTP/HTTPS CONNECT proxy (127.0.0.1:<ephemeral>) backed directly by VlessWsProxyEngine.
 *
 * Allows Chromium WebView (via androidx.webkit.ProxyController) to run its own native TLS stack,
 * JA3 fingerprint, HTTP/2, Brotli decompression, POST/PUT/OPTIONS bodies, CORS, cookies, Service Workers,
 * and WebSockets (wss://) straight through the VLESS WebSocket+TLS tunnel with zero local DNS leaks.
 */
object LocalVlessHttpProxy {

    private val running = AtomicBoolean(false)
    private val workerSeq = AtomicInteger(1)
    private val activeConfigRef = AtomicReference<CloudflareClient.RemoteBrowserProxyConfig?>(null)
    private val activeFactoryRef = AtomicReference<SocketFactory?>(null)
    private val openSockets = Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var boundPort: Int = 0

    @Volatile
    private var activeNodeId: String = ""

    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "vless-loopback-${workerSeq.getAndIncrement()}").apply {
            isDaemon = true
        }
    }

    fun isRunning(): Boolean = running.get() && boundPort in 1..65535 && serverSocket?.isClosed == false

    fun getPort(): Int = if (isRunning()) boundPort else 0

    fun getActiveNodeId(): String = if (isRunning()) activeNodeId else ""

    @Synchronized
    fun start(cfg: CloudflareClient.RemoteBrowserProxyConfig): Int {
        if (!VlessWsProxyEngine.isVlessWsTlsSupported(cfg)) {
            stop()
            return 0
        }

        val sameConfig = isRunning() &&
            activeNodeId == cfg.id &&
            activeConfigRef.get()?.let { cur ->
                cur.host == cfg.host &&
                    cur.port == cfg.port &&
                    cur.uuid == cfg.uuid &&
                    cur.sni == cfg.sni &&
                    cur.wsHost == cfg.wsHost &&
                    cur.wsPath == cfg.wsPath &&
                    cur.security == cfg.security &&
                    cur.network == cfg.network
            } == true

        if (sameConfig) {
            VlessWsProxyEngine.setActiveVlessNode(cfg)
            return boundPort
        }

        stop()

        return try {
            val ss = ServerSocket(0, 64, InetAddress.getLoopbackAddress())
            ss.reuseAddress = true
            val port = ss.localPort
            serverSocket = ss
            boundPort = port
            activeNodeId = cfg.id
            activeConfigRef.set(cfg)
            activeFactoryRef.set(VlessWsProxyEngine.createVlessWsSocketFactory(cfg))
            VlessWsProxyEngine.setActiveVlessNode(cfg)
            running.set(true)

            executor.execute { acceptLoop(ss) }
            port
        } catch (_: Throwable) {
            stop()
            0
        }
    }

    @Synchronized
    fun stop(clearActiveNode: Boolean = true) {
        running.set(false)
        boundPort = 0
        activeNodeId = ""
        activeConfigRef.set(null)
        activeFactoryRef.set(null)
        if (clearActiveNode) {
            VlessWsProxyEngine.setActiveVlessNode(null)
        }

        val ss = serverSocket
        serverSocket = null
        if (ss != null) {
            runCatching { ss.close() }
        }

        val snapshot = openSockets.toList()
        openSockets.clear()
        for (sock in snapshot) {
            runCatching { sock.close() }
        }
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            val client = try {
                ss.accept()
            } catch (_: Throwable) {
                break
            }
            if (!running.get()) {
                runCatching { client.close() }
                break
            }
            executor.execute { handleClient(client) }
        }
    }

    private fun handleClient(client: Socket) {
        track(client)
        var remote: Socket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = 15_000

            val cIn = client.getInputStream()
            val cOut = client.getOutputStream()

            val headerResult = readHttpHeaderBlock(cIn) ?: return
            val headerLines = headerResult.headerText.split("\r\n")
            val requestLine = headerLines.firstOrNull()?.trim().orEmpty()
            val parts = requestLine.split(" ").filter { it.isNotBlank() }
            if (parts.size < 3) {
                sendSimpleError(cOut, 400, "Bad Request")
                return
            }

            val method = parts[0].uppercase()
            val target = parts[1]
            val version = parts[2]
            val factory = activeFactoryRef.get() ?: run {
                sendSimpleError(cOut, 502, "Bad Gateway")
                return
            }

            if (method == "CONNECT") {
                val (destHost, destPort) = parseConnectTarget(target) ?: run {
                    sendSimpleError(cOut, 400, "Bad Gateway Target")
                    return
                }
                val tunnel = openTunnel(factory, destHost, destPort)
                remote = tunnel
                track(tunnel)

                cOut.write("HTTP/1.1 200 Connection Established\r\nProxy-Agent: Almahala-Vless/1.0\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                cOut.flush()

                // Longer streaming timeouts once tunnel is established
                client.soTimeout = 90_000
                runCatching { tunnel.soTimeout = 90_000 }

                if (headerResult.extraBytes.isNotEmpty()) {
                    tunnel.getOutputStream().write(headerResult.extraBytes)
                    tunnel.getOutputStream().flush()
                }
                relayBidirectional(client, tunnel)
            } else {
                val parsed = parseAbsoluteHttpRequest(target, headerLines.drop(1)) ?: run {
                    sendSimpleError(cOut, 400, "Unsupported Request")
                    return
                }
                val tunnel = openTunnel(factory, parsed.host, parsed.port)
                remote = tunnel
                track(tunnel)

                val rebuilt = buildString {
                    append("$method ${parsed.originPath} $version\r\n")
                    var hasHost = false
                    for (rawLine in headerLines.drop(1)) {
                        if (rawLine.isEmpty()) continue
                        val colon = rawLine.indexOf(':')
                        if (colon <= 0) continue
                        val name = rawLine.substring(0, colon).trim()
                        val nl = name.lowercase()
                        if (nl == "proxy-connection" || nl == "proxy-authorization" || nl == "connection") continue
                        if (nl == "host") hasHost = true
                        append("$name: ${rawLine.substring(colon + 1).trim()}\r\n")
                    }
                    if (!hasHost) {
                        val defaultPort = parsed.port == 80
                        val hostHeader = if (defaultPort) parsed.host else "${parsed.host}:${parsed.port}"
                        append("Host: $hostHeader\r\n")
                    }
                    append("Connection: close\r\n\r\n")
                }

                val rOut = tunnel.getOutputStream()
                rOut.write(rebuilt.toByteArray(Charsets.ISO_8859_1))
                if (headerResult.extraBytes.isNotEmpty()) {
                    rOut.write(headerResult.extraBytes)
                }
                rOut.flush()

                client.soTimeout = 90_000
                runCatching { tunnel.soTimeout = 90_000 }
                relayBidirectional(client, tunnel)
            }
        } catch (_: SocketTimeoutException) {
            runCatching {
                sendSimpleError(client.getOutputStream(), 504, "Gateway Timeout")
            }
        } catch (_: Throwable) {
            runCatching {
                if (remote == null) {
                    sendSimpleError(client.getOutputStream(), 502, "Bad Gateway")
                }
            }
        } finally {
            untrackAndClose(remote)
            untrackAndClose(client)
        }
    }

    private fun openTunnel(factory: SocketFactory, host: String, port: Int): Socket {
        val sock = factory.createSocket()
        sock.soTimeout = 15_000
        sock.connect(InetSocketAddress.createUnresolved(host, port), 12_000)
        return sock
    }

    private fun relayBidirectional(client: Socket, remote: Socket) {
        val doneUp = AtomicBoolean(false)
        val cIn = client.getInputStream()
        val cOut = client.getOutputStream()
        val rIn = remote.getInputStream()
        val rOut = remote.getOutputStream()

        val upFuture = executor.submit {
            try {
                copyStream(cIn, rOut)
                runCatching { remote.shutdownOutput() }
            } catch (_: Throwable) {
                runCatching { remote.close() }
            } finally {
                doneUp.set(true)
            }
        }

        try {
            copyStream(rIn, cOut)
            runCatching { client.shutdownOutput() }
        } catch (_: Throwable) {
            runCatching { client.close() }
        }

        if (!doneUp.get()) {
            runCatching { upFuture.get(5, java.util.concurrent.TimeUnit.SECONDS) }
        }
        runCatching { upFuture.cancel(true) }
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        while (running.get()) {
            val n = input.read(buf)
            if (n == -1) break
            if (n > 0) {
                output.write(buf, 0, n)
                output.flush()
            }
        }
    }

    private data class HeaderBlock(val headerText: String, val extraBytes: ByteArray)

    private fun readHttpHeaderBlock(input: InputStream): HeaderBlock? {
        val out = ByteArrayOutputStream(1024)
        val maxBytes = 64 * 1024
        var state = 0
        var total = 0
        val single = ByteArray(1)
        while (total < maxBytes) {
            val n = input.read(single, 0, 1)
            if (n <= 0) return null
            val b = single[0].toInt() and 0xFF
            out.write(b)
            total++
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else if (b == '\n'.code) 3 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else if (b == '\n'.code) 4 else 0
                3 -> if (b == '\n'.code) 4 else if (b == '\r'.code) 1 else 0
                else -> 4
            }
            if (state == 4) {
                val raw = out.toByteArray()
                val text = String(raw, Charsets.ISO_8859_1)
                    .trimEnd('\r', '\n')
                val extra = if (input.available() > 0) {
                    val avail = input.available().coerceAtMost(32 * 1024)
                    val rem = ByteArray(avail)
                    val rn = input.read(rem, 0, avail)
                    if (rn > 0) rem.copyOf(rn) else ByteArray(0)
                } else {
                    ByteArray(0)
                }
                return HeaderBlock(text, extra)
            }
        }
        return null
    }

    private fun parseConnectTarget(target: String): Pair<String, Int>? {
        val t = target.trim()
        if (t.isEmpty() || t.length > 265) return null
        val host: String
        val port: Int
        if (t.startsWith("[")) {
            val close = t.indexOf(']')
            if (close <= 1) return null
            host = t.substring(1, close).trim()
            port = if (close + 1 < t.length && t[close + 1] == ':') {
                t.substring(close + 2).toIntOrNull() ?: return null
            } else 443
        } else {
            val colon = t.lastIndexOf(':')
            if (colon > 0 && colon < t.length - 1) {
                host = t.substring(0, colon).trim()
                port = t.substring(colon + 1).toIntOrNull() ?: return null
            } else {
                host = t
                port = 443
            }
        }
        if (!isSafeHost(host) || port !in 1..65535) return null
        return host to port
    }

    private data class ParsedHttpTarget(val host: String, val port: Int, val originPath: String)

    private fun parseAbsoluteHttpRequest(target: String, headers: List<String>): ParsedHttpTarget? {
        val t = target.trim()
        if (t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true)) {
            val uri = runCatching { URI(t) }.getOrNull() ?: return null
            val host = uri.host?.trim().orEmpty()
            if (!isSafeHost(host)) return null
            val defaultPort = if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
            val port = if (uri.port in 1..65535) uri.port else defaultPort
            val path = uri.rawPath.orEmpty().ifEmpty { "/" }
            val query = uri.rawQuery
            val originPath = if (!query.isNullOrEmpty()) "$path?$query" else path
            return ParsedHttpTarget(host, port, originPath)
        }
        // Fallback: relative URI with Host header
        val hostHeader = headers.firstOrNull { it.startsWith("Host:", ignoreCase = true) }
            ?.substringAfter(":")
            ?.trim()
            .orEmpty()
        if (hostHeader.isBlank()) return null
        val (host, port) = parseConnectTarget(
            if (hostHeader.contains(":")) hostHeader else "$hostHeader:80"
        ) ?: return null
        val originPath = if (t.startsWith("/")) t else "/$t"
        return ParsedHttpTarget(host, port, originPath)
    }

    private fun isSafeHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        for (c in host) {
            if (c <= ' ' || c == '\r' || c == '\n' || c == '/' || c == '\\' || c == '@') return false
        }
        return true
    }

    private fun sendSimpleError(out: OutputStream, code: Int, reason: String) {
        val msg = "HTTP/1.1 $code $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        runCatching {
            out.write(msg.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }
    }

    private fun track(sock: Socket?) {
        if (sock != null) openSockets.add(sock)
    }

    private fun untrackAndClose(sock: Socket?) {
        if (sock != null) {
            openSockets.remove(sock)
            runCatching { sock.close() }
        }
    }
}
