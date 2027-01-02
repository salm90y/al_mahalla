package com.almahala.netplay.network

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.Proxy

/**
 * Real pure-Kotlin VLESS v0 over WebSocket+TLS (wss://) client engine.
 * Works on both modern (arm64, API 26+) and legacy (armv7, API 21+) Android devices
 * with zero native binaries and proper TLS hostname verification against SNI.
 */
object VlessWsProxyEngine {

    private const val WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    private val UUID_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
    private val IPV6_LITERAL_REGEX = Regex("^[0-9a-fA-F:]+$")
    private val random = SecureRandom()
    private val activeVlessNodeRef = AtomicReference<CloudflareClient.RemoteBrowserProxyConfig?>(null)

    /**
     * Non-secret + local-only HTTP headers required to play protected streams (e.g. movie.vodu.me).
     * NOTE: cookie is strictly local to the capturing Host device and must never be broadcast over WebSocket.
     */
    data class StreamRequestHeaders(
        val referer: String = "",
        val origin: String = "",
        val userAgent: String = "",
        val cookie: String = "",
        val vlessNodeId: String = ""
    )

    private val streamHeadersByUrl = ConcurrentHashMap<String, StreamRequestHeaders>()
    private val streamHeadersByHost = ConcurrentHashMap<String, StreamRequestHeaders>()
    @Volatile
    private var mediaProbeClientCache: Pair<String, OkHttpClient>? = null

    fun setActiveVlessNode(cfg: CloudflareClient.RemoteBrowserProxyConfig?) {
        activeVlessNodeRef.set(cfg)
    }

    fun getActiveVlessNode(): CloudflareClient.RemoteBrowserProxyConfig? = activeVlessNodeRef.get()

    fun resolveOriginFromUrl(rawUrl: String): String {
        val clean = rawUrl.trim()
        if (clean.isBlank()) return ""
        return runCatching {
            val uri = URI(clean)
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.trim().orEmpty()
            if ((scheme != "http" && scheme != "https") || host.isBlank()) return@runCatching ""
            val defaultPort = (scheme == "https" && (uri.port == -1 || uri.port == 443)) ||
                (scheme == "http" && (uri.port == -1 || uri.port == 80))
            if (defaultPort) "$scheme://$host" else "$scheme://$host:${uri.port}"
        }.getOrDefault("")
    }

    fun setStreamHeaders(streamUrl: String, headers: StreamRequestHeaders) {
        val clean = streamUrl.trim()
        if (clean.isBlank()) return
        val sanitized = StreamRequestHeaders(
            referer = sanitizeHeaderValue(headers.referer, 1024),
            origin = sanitizeHeaderValue(headers.origin.ifBlank { resolveOriginFromUrl(headers.referer) }, 256),
            userAgent = sanitizeHeaderValue(headers.userAgent, 512),
            cookie = sanitizeHeaderValue(headers.cookie, 4096),
            vlessNodeId = sanitizeHeaderValue(headers.vlessNodeId, 128)
        )
        // Preserve previously captured local cookie if an incoming update omits cookie
        val existingExact = streamHeadersByUrl[clean]
        val merged = if (sanitized.cookie.isBlank() && existingExact != null && existingExact.cookie.isNotBlank()) {
            sanitized.copy(cookie = existingExact.cookie)
        } else {
            sanitized
        }
        streamHeadersByUrl[clean] = merged
        val host = runCatching { URI(clean).host?.lowercase().orEmpty() }.getOrDefault("")
        if (host.isNotBlank()) {
            streamHeadersByHost[host] = merged
        }
        if (streamHeadersByUrl.size > 64) {
            val firstKey = streamHeadersByUrl.keys().let { if (it.hasMoreElements()) it.nextElement() else null }
            if (firstKey != null) streamHeadersByUrl.remove(firstKey)
        }
    }

    fun getStreamHeaders(streamUrl: String): StreamRequestHeaders? {
        val clean = streamUrl.trim()
        if (clean.isBlank()) return null
        streamHeadersByUrl[clean]?.let { return it }
        val host = runCatching { URI(clean).host?.lowercase().orEmpty() }.getOrDefault("")
        return if (host.isNotBlank()) streamHeadersByHost[host] else null
    }

    fun buildMediaHeadersMap(streamUrl: String, fallbackUserAgent: String): Map<String, String> {
        val stored = getStreamHeaders(streamUrl)
        val out = LinkedHashMap<String, String>()
        val ua = stored?.userAgent?.takeIf { it.isNotBlank() } ?: sanitizeHeaderValue(fallbackUserAgent, 512)
        if (ua.isNotBlank()) out["User-Agent"] = ua
        val ref = stored?.referer?.takeIf { it.isNotBlank() }.orEmpty()
        if (ref.isNotBlank()) out["Referer"] = ref
        val origin = stored?.origin?.takeIf { it.isNotBlank() }
            ?: resolveOriginFromUrl(ref)
        if (origin.isNotBlank()) out["Origin"] = origin
        val ck = stored?.cookie?.takeIf { it.isNotBlank() }.orEmpty()
        if (ck.isNotBlank()) out["Cookie"] = ck
        return out
    }

    /**
     * Pass-through DNS returning a synthetic address carrying the original hostname so zero
     * local DNS lookups occur and VlessWsTunnelSocket resolves the domain remotely on the server.
     */
    fun createRemoteDns(): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            listOf(InetAddress.getByAddress(hostname, byteArrayOf(10, 0, 0, 1)))
    }

    /**
     * Returns a cached VLESS-routed OkHttpClient for short metadata probes when VLESS is active,
     * or null when no VLESS+WS+TLS node is currently enabled.
     */
    fun getActiveVlessProbeClient(): OkHttpClient? {
        val active = activeVlessNodeRef.get() ?: return null
        if (!isVlessWsTlsSupported(active)) return null
        val key = "${active.id}|${active.host}|${active.port}|${active.uuid}|${active.sni}|${active.wsHost}|${active.wsPath}"
        val cached = mediaProbeClientCache
        if (cached != null && cached.first == key) return cached.second
        val client = createVlessHttpClientForMedia(active, connectTimeoutSec = 7L, readTimeoutSec = 9L)
        mediaProbeClientCache = key to client
        return client
    }

    /**
     * Creates an OkHttpClient routed strictly through the given VLESS+WS+TLS node using
     * HTTP/1.1 + retry for maximum stability across WS/TLS tunnels (e.g., Media3 ExoPlayer).
     */
    fun createVlessHttpClientForMedia(
        cfg: CloudflareClient.RemoteBrowserProxyConfig,
        connectTimeoutSec: Long = 12L,
        readTimeoutSec: Long = 30L,
        extraHeaders: Map<String, String> = emptyMap()
    ): OkHttpClient {
        val safeHeaders = extraHeaders.entries
            .filter { it.key.isNotBlank() && it.value.isNotBlank() }
            .associate { it.key.trim() to sanitizeHeaderValue(it.value, 4096) }
        val builder = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns(createRemoteDns())
            .socketFactory(createVlessWsSocketFactory(cfg))
            .protocols(listOf(Protocol.HTTP_1_1))
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(15L, TimeUnit.SECONDS)
        if (safeHeaders.isNotEmpty()) {
            builder.addInterceptor { chain ->
                val reqBuilder = chain.request().newBuilder()
                for ((hk, hv) in safeHeaders) {
                    if (chain.request().header(hk) == null && hv.isNotBlank()) {
                        reqBuilder.header(hk, hv)
                    }
                }
                chain.proceed(reqBuilder.build())
            }
        }
        return builder.build()
    }

    fun isVlessWsTlsSupported(cfg: CloudflareClient.RemoteBrowserProxyConfig?): Boolean {
        if (cfg == null) return false
        if (!cfg.type.equals("vless", ignoreCase = true)) return false
        if (!cfg.isEnabled) return false
        if (!UUID_REGEX.matches(cfg.uuid.trim())) return false
        if (cfg.host.isBlank() || cfg.port !in 1..65535) return false
        val net = cfg.network.trim().lowercase().ifBlank { "ws" }
        val sec = cfg.security.trim().lowercase().ifBlank { "tls" }
        return (net == "ws" || net == "httpupgrade") && (sec == "tls" || sec == "none")
    }

    fun isValidUuid(uuid: String): Boolean = UUID_REGEX.matches(uuid.trim())

    fun sanitizeHeaderValue(value: String, maxLen: Int = 256): String =
        value.replace(Regex("[\\r\\n\\t\\x00-\\x1f\\x7f]"), "").trim().take(maxLen)

    fun maskUuid(uuid: String): String {
        val clean = uuid.trim()
        return if (clean.length >= 12) "${clean.take(8)}••••-••••-${clean.takeLast(6)}" else "••••"
    }

    fun buildVlessUri(cfg: CloudflareClient.RemoteBrowserProxyConfig): String {
        val existing = cfg.rawUri.trim()
        if (existing.startsWith("vless://", ignoreCase = true) && existing.contains("@")) {
            return existing
        }
        val cleanUuid = cfg.uuid.trim().lowercase()
        val cleanHost = cfg.host.trim()
        val hostPart = if (cleanHost.contains(":") && !cleanHost.startsWith("[")) "[$cleanHost]" else cleanHost
        val net = cfg.network.trim().lowercase().ifBlank { "ws" }
        val enc = cfg.encryption.trim().lowercase().ifBlank { "none" }
        val sec = cfg.security.trim().lowercase().ifBlank { "tls" }
        val params = mutableListOf(
            "type=${urlEnc(net)}",
            "encryption=${urlEnc(enc)}",
            "security=${urlEnc(sec)}"
        )
        if (cfg.sni.isNotBlank()) params.add("sni=${urlEnc(cfg.sni.trim())}")
        if (cfg.wsHost.isNotBlank()) params.add("host=${urlEnc(cfg.wsHost.trim())}")
        if (cfg.wsPath.isNotBlank()) params.add("path=${urlEnc(cfg.wsPath.trim())}")
        if (cfg.flow.isNotBlank()) params.add("flow=${urlEnc(cfg.flow.trim())}")
        if (cfg.fingerprint.isNotBlank()) params.add("fp=${urlEnc(cfg.fingerprint.trim())}")
        if (cfg.publicKey.isNotBlank()) params.add("pbk=${urlEnc(cfg.publicKey.trim())}")
        if (cfg.shortId.isNotBlank()) params.add("sid=${urlEnc(cfg.shortId.trim())}")
        if (cfg.alpn.isNotBlank()) params.add("alpn=${urlEnc(cfg.alpn.trim())}")
        val tag = if (cfg.label.isNotBlank()) "#${urlEnc(cfg.label.trim())}" else ""
        return "vless://$cleanUuid@$hostPart:${cfg.port}?${params.joinToString("&")}$tag"
    }

    fun copyVlessUri(context: Context, cfg: CloudflareClient.RemoteBrowserProxyConfig) {
        val uri = buildVlessUri(cfg)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("VLESS URI", uri))
        Toast.makeText(context, "تم نسخ رابط توراي (${cfg.label.ifBlank { cfg.host }})", Toast.LENGTH_SHORT).show()
    }

    fun openInExternalV2RayApp(context: Context, cfg: CloudflareClient.RemoteBrowserProxyConfig) {
        val uriStr = buildVlessUri(cfg)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("VLESS URI", uriStr))

        val vlessUri = runCatching { Uri.parse(uriStr) }.getOrNull()
        val pm = context.packageManager
        val knownPackages = listOf(
            "com.v2ray.ang",
            "app.hiddify.com",
            "moe.nb4a",
            "dev.hexasoftware.v2box",
            "com.github.metacubex.clash.meta"
        )

        if (vlessUri != null) {
            for (pkg in knownPackages) {
                val targeted = Intent(Intent.ACTION_VIEW, vlessUri).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (targeted.resolveActivity(pm) != null) {
                    runCatching {
                        context.startActivity(targeted)
                        Toast.makeText(context, "تم فتح العقدة في تطبيق توراي", Toast.LENGTH_SHORT).show()
                        return
                    }
                }
            }

            val generic = Intent(Intent.ACTION_VIEW, vlessUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (generic.resolveActivity(pm) != null) {
                runCatching {
                    context.startActivity(generic)
                    Toast.makeText(context, "تم إرسال العقدة إلى تطبيق توراي", Toast.LENGTH_SHORT).show()
                    return
                }
            }
        }

        // Launch known app home screen after copying link to clipboard
        for (pkg in knownPackages) {
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching {
                    context.startActivity(launch)
                    Toast.makeText(context, "تم نسخ الرابط وفتح التطبيق — الصق العقدة للتشغيل", Toast.LENGTH_LONG).show()
                    return
                }
            }
        }

        Toast.makeText(
            context,
            "تم نسخ رابط توراي للحافظة (ثبّت v2rayNG أو Hiddify لوضع VPN الكامل)",
            Toast.LENGTH_LONG
        ).show()
    }

    /**
     * OkHttp-compatible SocketFactory creating real VLESS v0 over WebSocket+TLS tunnels.
     * Pair with synthetic pass-through DNS so target hostnames resolve remotely through VLESS.
     */
    fun createVlessWsSocketFactory(cfg: CloudflareClient.RemoteBrowserProxyConfig): SocketFactory {
        val cleanUuid = cfg.uuid.trim().lowercase()
        val serverHost = cfg.host.trim()
        val serverPort = cfg.port
        val security = cfg.security.trim().lowercase().ifBlank { "tls" }
        val sniHost = sanitizeHeaderValue(cfg.sni.ifBlank { cfg.wsHost.ifBlank { serverHost } }, 253)
        val wsHost = sanitizeHeaderValue(cfg.wsHost.ifBlank { sniHost.ifBlank { serverHost } }, 253)
        val rawPath = sanitizeHeaderValue(cfg.wsPath.ifBlank { "/" }, 512)
        val wsPath = if (rawPath.startsWith("/")) rawPath else "/$rawPath"

        return object : SocketFactory() {
            override fun createSocket(): Socket = VlessWsTunnelSocket(
                uuidStr = cleanUuid,
                serverHost = serverHost,
                serverPort = serverPort,
                useTls = (security != "none"),
                sniHost = sniHost,
                wsHost = wsHost,
                wsPath = wsPath
            )

            override fun createSocket(host: String?, port: Int): Socket {
                val s = createSocket()
                if (!host.isNullOrBlank()) {
                    s.connect(InetSocketAddress.createUnresolved(host, port), 8000)
                }
                return s
            }

            override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
                createSocket(host, port)

            override fun createSocket(host: InetAddress?, port: Int): Socket {
                val s = createSocket()
                if (host != null) s.connect(InetSocketAddress(host, port), 8000)
                return s
            }

            override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
                createSocket(address, port)
        }
    }

    /**
     * Performs a real end-to-end HTTPS probe (GET www.google.com/generate_204)
     * strictly through the VLESS v0 + WebSocket + TLS tunnel.
     */
    fun probeVlessWsEndToEnd(cfg: CloudflareClient.RemoteBrowserProxyConfig): Triple<Boolean, Long, String> {
        if (!isVlessWsTlsSupported(cfg)) {
            val net = cfg.network.uppercase().ifBlank { "UNKNOWN" }
            val sec = cfg.security.uppercase().ifBlank { "UNKNOWN" }
            return Triple(false, 0L, "الوضع المدمج يدعم VLESS+WS+TLS فقط (هذه العقدة: $net/$sec — استخدم زر تطبيق توراي الخارجي)")
        }
        val startMs = System.currentTimeMillis()
        var tunnelSock: Socket? = null
        var targetTls: SSLSocket? = null
        return try {
            val factory = createVlessWsSocketFactory(cfg)
            val s = factory.createSocket()
            tunnelSock = s
            s.soTimeout = 7000
            s.connect(InetSocketAddress.createUnresolved("www.google.com", 443), 7000)

            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val wrapped = sslFactory.createSocket(s, "www.google.com", 443, true) as SSLSocket
            targetTls = wrapped
            wrapped.soTimeout = 7000
            wrapped.startHandshake()

            val req = "GET /generate_204 HTTP/1.1\r\nHost: www.google.com\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n"
            wrapped.outputStream.write(req.toByteArray(Charsets.ISO_8859_1))
            wrapped.outputStream.flush()

            val statusLine = readAsciiLine(wrapped.inputStream, 4096)
            val code = Regex("\\s(\\d{3})(?:\\s|$)").find(statusLine)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val ms = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            if (code == 204 || (code != null && code in 200..399)) {
                Triple(true, ms, "متصل عبر توراي ($ms ms)")
            } else {
                Triple(false, ms, "رفض الخادم التمرير (${statusLine.take(40).ifBlank { "بدون رد" }})")
            }
        } catch (e: javax.net.ssl.SSLHandshakeException) {
            Triple(false, System.currentTimeMillis() - startMs, "فشل التحقق من شهادة TLS/SNI")
        } catch (e: java.net.SocketTimeoutException) {
            Triple(false, System.currentTimeMillis() - startMs, "انتهت مهلة الاتصال بعقدة توراي")
        } catch (e: Throwable) {
            Triple(false, System.currentTimeMillis() - startMs, e.message?.take(65) ?: "تعذر الاتصال بعقدة توراي")
        } finally {
            runCatching { targetTls?.close() }
            runCatching { tunnelSock?.close() }
        }
    }

    /**
     * Probes an arbitrary HTTP/HTTPS URL (e.g. https://movie.vodu.me/) directly through
     * the VLESS v0 + WebSocket + TLS tunnel and reports the real HTTP status code and latency.
     */
    fun probeUrlThroughVless(
        cfg: CloudflareClient.RemoteBrowserProxyConfig,
        rawUrl: String
    ): Triple<Boolean, Long, String> {
        if (!isVlessWsTlsSupported(cfg)) {
            val net = cfg.network.uppercase().ifBlank { "UNKNOWN" }
            val sec = cfg.security.uppercase().ifBlank { "UNKNOWN" }
            return Triple(false, 0L, "الوضع المدمج يدعم VLESS+WS+TLS فقط ($net/$sec)")
        }
        val cleanUrl = rawUrl.trim().let {
            if (it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)) it
            else "https://$it"
        }
        val uri = runCatching { URI(cleanUrl) }.getOrNull()
            ?: return Triple(false, 0L, "الرابط غير صالح للفحص")
        val host = uri.host?.trim().orEmpty()
        if (host.isBlank()) return Triple(false, 0L, "تعذر تحديد اسم الموقع")
        val isHttps = uri.scheme.equals("https", ignoreCase = true)
        val port = if (uri.port in 1..65535) uri.port else if (isHttps) 443 else 80
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }.let { p ->
            if (!uri.rawQuery.isNullOrEmpty()) "$p?${uri.rawQuery}" else p
        }
        val hostHeader = if ((isHttps && port == 443) || (!isHttps && port == 80)) host else "$host:$port"

        val startMs = System.currentTimeMillis()
        var tunnelSock: Socket? = null
        var targetTls: SSLSocket? = null
        return try {
            val factory = createVlessWsSocketFactory(cfg)
            val s = factory.createSocket()
            tunnelSock = s
            s.soTimeout = 10_000
            s.connect(InetSocketAddress.createUnresolved(host, port), 10_000)

            val ioSock: Socket = if (isHttps) {
                val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val wrapped = sslFactory.createSocket(s, host, port, true) as SSLSocket
                targetTls = wrapped
                wrapped.soTimeout = 10_000
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    runCatching {
                        val params = wrapped.sslParameters
                        params.serverNames = listOf(SNIHostName(host))
                        wrapped.sslParameters = params
                    }
                }
                wrapped.startHandshake()
                wrapped
            } else {
                s
            }

            val req = buildString {
                append("GET $path HTTP/1.1\r\n")
                append("Host: $hostHeader\r\n")
                append("User-Agent: Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36\r\n")
                append("Accept: text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8\r\n")
                append("Accept-Language: ar,en-US;q=0.9,en;q=0.8\r\n")
                append("Connection: close\r\n\r\n")
            }
            ioSock.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
            ioSock.getOutputStream().flush()

            val statusLine = readAsciiLine(ioSock.getInputStream(), 4096)
            val code = Regex("\\s(\\d{3})(?:\\s|$)").find(statusLine)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val ms = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            when {
                code != null && code in 200..399 -> Triple(true, ms, "$host: HTTP $code ($ms ms)")
                code != null -> Triple(false, ms, "$host: رفض/خطأ HTTP $code ($ms ms)")
                else -> Triple(false, ms, "$host: بدون رد صالح (${statusLine.take(36).ifBlank { "EOF" }})")
            }
        } catch (_: javax.net.ssl.SSLHandshakeException) {
            Triple(false, System.currentTimeMillis() - startMs, "$host: فشل مصافحة TLS")
        } catch (_: java.net.SocketTimeoutException) {
            Triple(false, System.currentTimeMillis() - startMs, "$host: انتهت المهلة عبر توراي")
        } catch (e: Throwable) {
            Triple(false, System.currentTimeMillis() - startMs, "$host: ${e.message?.take(55) ?: "تعذر الوصول"}")
        } finally {
            runCatching { targetTls?.close() }
            runCatching { tunnelSock?.close() }
        }
    }

    private fun uuidToBytes(uuid: String): ByteArray {
        val hex = uuid.trim().replace("-", "")
        if (hex.length != 32) throw IOException("معرف UUID غير صالح")
        val out = ByteArray(16)
        for (i in 0 until 16) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun readAsciiLine(input: InputStream, maxLen: Int): String {
        val sb = StringBuilder()
        var prev = -1
        while (sb.length < maxLen) {
            val b = input.read()
            if (b == -1) break
            if (b == '\n'.code) {
                if (prev == '\r'.code && sb.isNotEmpty()) sb.setLength(sb.length - 1)
                break
            }
            sb.append(b.toChar())
            prev = b
        }
        return sb.toString()
    }

    private fun urlEnc(v: String): String =
        runCatching { URLEncoder.encode(v, "UTF-8") }.getOrDefault(v)

    private class VlessWsTunnelSocket(
        private val uuidStr: String,
        private val serverHost: String,
        private val serverPort: Int,
        private val useTls: Boolean,
        private val sniHost: String,
        private val wsHost: String,
        private val wsPath: String
    ) : Socket() {

        @Volatile
        private var underlying: Socket? = null
        @Volatile
        private var wsInput: InputStream? = null
        @Volatile
        private var wsOutput: OutputStream? = null
        @Volatile
        private var closedFlag = false
        @Volatile
        private var remoteHostName: String = ""
        @Volatile
        private var remotePortNum: Int = 0
        @Volatile
        private var inputShutdownFlag = false
        @Volatile
        private var outputShutdownFlag = false
        @Volatile
        private var tcpNoDelayFlag = true
        @Volatile
        private var keepAliveFlag = true
        private val writeLock = Any()

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val targetAddr = endpoint as? InetSocketAddress
                ?: throw IOException("عنوان الوجهة غير صالح")
            val destHost = (targetAddr.hostString ?: targetAddr.hostName ?: "").trim()
            val destPort = targetAddr.port
            if (destHost.isEmpty() || destPort !in 1..65535) {
                throw IOException("بيانات الوجهة غير صالحة لنفق توراي")
            }
            remoteHostName = destHost
            remotePortNum = destPort

            val connectMs = if (timeout > 0) timeout.coerceIn(2500, 15_000) else 10_000
            val tcp = Socket()
            tcp.tcpNoDelay = tcpNoDelayFlag
            tcp.keepAlive = keepAliveFlag
            tcp.connect(InetSocketAddress(serverHost, serverPort), connectMs)
            tcp.soTimeout = connectMs

            val transport: Socket = if (useTls) {
                val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = sslFactory.createSocket(tcp, sniHost.ifBlank { serverHost }, serverPort, true) as SSLSocket
                ssl.soTimeout = connectMs
                if (sniHost.isNotBlank()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        val params = ssl.sslParameters
                        params.serverNames = listOf(SNIHostName(sniHost))
                        ssl.sslParameters = params
                    } else {
                        runCatching {
                            val m = ssl.javaClass.getMethod("setHostname", String::class.java)
                            m.invoke(ssl, sniHost)
                        }
                    }
                }
                ssl.startHandshake()
                val verifyHost = sniHost.ifBlank { serverHost }
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(verifyHost, ssl.session)) {
                    runCatching { ssl.close() }
                    throw javax.net.ssl.SSLHandshakeException("فشل مطابقة اسم المضيف TLS لـ $verifyHost")
                }
                ssl
            } else {
                tcp
            }

            underlying = transport
            try {
                val rawIn = transport.getInputStream()
                val rawOut = transport.getOutputStream()

                // 1. RFC 6455 WebSocket HTTP/1.1 Upgrade
                val keyBytes = ByteArray(16).also { random.nextBytes(it) }
                val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
                val upgradeReq = buildString {
                    append("GET $wsPath HTTP/1.1\r\n")
                    append("Host: $wsHost\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Key: $wsKey\r\n")
                    append("Sec-WebSocket-Version: 13\r\n")
                    append("User-Agent: Mozilla/5.0\r\n\r\n")
                }
                rawOut.write(upgradeReq.toByteArray(Charsets.ISO_8859_1))
                rawOut.flush()

                val statusLine = readAsciiLine(rawIn, 4096)
                if (!statusLine.contains(" 101")) {
                    throw IOException("فشل ترقية WebSocket (${statusLine.take(40).ifBlank { "بدون استجابة" }})")
                }
                var acceptHeader = ""
                while (true) {
                    val line = readAsciiLine(rawIn, 4096)
                    if (line.isEmpty()) break
                    if (line.startsWith("Sec-WebSocket-Accept:", ignoreCase = true)) {
                        acceptHeader = line.substringAfter(":").trim()
                    }
                }
                val expectedAccept = Base64.encodeToString(
                    MessageDigest.getInstance("SHA-1")
                        .digest((wsKey + WS_MAGIC_GUID).toByteArray(Charsets.US_ASCII)),
                    Base64.NO_WRAP
                )
                if (acceptHeader != expectedAccept) {
                    throw IOException("استجابة مصافحة WebSocket غير مطابقة")
                }

                // 2. Build & send binary VLESS v0 header
                val vlessHeader = buildVlessHeader(uuidStr, destHost, destPort)
                synchronized(writeLock) {
                    sendWsFrame(rawOut, 0x02, vlessHeader)
                }

                wsOutput = WsBinaryOutputStream(rawOut, writeLock)
                wsInput = WsVlessInputStream(rawIn, rawOut, writeLock)

                // Clear short handshake timeout for streaming reads
                val desiredSoTimeout = runCatching { super.getSoTimeout() }.getOrDefault(0)
                transport.soTimeout = if (desiredSoTimeout > 0) desiredSoTimeout else 45_000
            } catch (e: Throwable) {
                runCatching { transport.close() }
                underlying = null
                throw if (e is IOException) e else IOException(e.message ?: "فشل إنشاء نفق توراي", e)
            }
        }

        private fun buildVlessHeader(uuid: String, destHost: String, destPort: Int): ByteArray {
            val out = ByteArrayOutputStream(64)
            out.write(0x00) // VLESS version 0
            out.write(uuidToBytes(uuid)) // 16-byte UUID
            out.write(0x00) // addons length = 0
            out.write(0x01) // cmd = TCP
            out.write((destPort ushr 8) and 0xFF)
            out.write(destPort and 0xFF)

            val ipv4 = parseIpv4Bytes(destHost)
            val bareHost = destHost.trim('[', ']')
            val ipv6 = if (ipv4 == null && bareHost.contains(":") && IPV6_LITERAL_REGEX.matches(bareHost)) {
                runCatching {
                    val addr = InetAddress.getByName(bareHost)
                    if (addr.address.size == 16) addr.address else null
                }.getOrNull()
            } else null

            when {
                ipv4 != null -> {
                    out.write(0x01) // IPv4
                    out.write(ipv4)
                }
                ipv6 != null -> {
                    out.write(0x03) // IPv6
                    out.write(ipv6)
                }
                else -> {
                    val hostBytes = destHost.toByteArray(Charsets.UTF_8)
                    if (hostBytes.isEmpty() || hostBytes.size > 255) {
                        throw IOException("اسم النطاق طويل جداً")
                    }
                    out.write(0x02) // Domain name
                    out.write(hostBytes.size)
                    out.write(hostBytes)
                }
            }
            return out.toByteArray()
        }

        private fun parseIpv4Bytes(host: String): ByteArray? {
            val parts = host.split(".")
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for (i in 0..3) {
                val p = parts[i]
                if (p.isEmpty() || p.length > 3 || !p.all { it.isDigit() }) return null
                val n = p.toIntOrNull() ?: return null
                if (n !in 0..255) return null
                bytes[i] = n.toByte()
            }
            return bytes
        }

        override fun getInputStream(): InputStream =
            wsInput ?: throw IOException("نفق توراي غير متصل")

        override fun getOutputStream(): OutputStream =
            wsOutput ?: throw IOException("نفق توراي غير متصل")

        override fun isConnected(): Boolean = underlying?.isConnected == true && !closedFlag
        override fun isClosed(): Boolean = closedFlag

        override fun setSoTimeout(timeout: Int) {
            runCatching { super.setSoTimeout(timeout) }
            runCatching { underlying?.soTimeout = timeout }
        }

        override fun getSoTimeout(): Int = underlying?.soTimeout ?: super.getSoTimeout()

        override fun getInetAddress(): InetAddress? {
            val rh = remoteHostName
            return if (rh.isNotBlank()) {
                runCatching { InetAddress.getByAddress(rh, byteArrayOf(10, 0, 0, 1)) }.getOrNull()
                    ?: underlying?.inetAddress
            } else {
                underlying?.inetAddress
            }
        }

        override fun getPort(): Int = if (remotePortNum > 0) remotePortNum else underlying?.port ?: 0

        override fun getRemoteSocketAddress(): SocketAddress? {
            val rh = remoteHostName
            val rp = remotePortNum
            return if (rh.isNotBlank() && rp > 0) {
                InetSocketAddress.createUnresolved(rh, rp)
            } else {
                underlying?.remoteSocketAddress
            }
        }

        override fun getLocalAddress(): InetAddress =
            underlying?.localAddress ?: InetAddress.getLoopbackAddress()

        override fun getLocalPort(): Int = underlying?.localPort ?: 0

        override fun setTcpNoDelay(on: Boolean) {
            tcpNoDelayFlag = on
            runCatching { underlying?.tcpNoDelay = on }
        }

        override fun getTcpNoDelay(): Boolean =
            runCatching { underlying?.tcpNoDelay }.getOrNull() ?: tcpNoDelayFlag

        override fun setKeepAlive(on: Boolean) {
            keepAliveFlag = on
            runCatching { underlying?.keepAlive = on }
        }

        override fun getKeepAlive(): Boolean =
            runCatching { underlying?.keepAlive }.getOrNull() ?: keepAliveFlag

        override fun isInputShutdown(): Boolean = inputShutdownFlag || closedFlag

        override fun isOutputShutdown(): Boolean = outputShutdownFlag || closedFlag

        override fun close() {
            if (closedFlag) return
            closedFlag = true
            inputShutdownFlag = true
            outputShutdownFlag = true
            val u = underlying
            if (u != null) {
                runCatching {
                    synchronized(writeLock) {
                        sendWsFrame(u.getOutputStream(), 0x08, ByteArray(0))
                    }
                }
                runCatching { u.close() }
            }
            underlying = null
            wsInput = null
            wsOutput = null
            runCatching { super.close() }
        }

        override fun shutdownInput() {
            inputShutdownFlag = true
            // Do not forcibly close underlying transport so server writes/close handshakes settle cleanly.
        }

        override fun shutdownOutput() {
            outputShutdownFlag = true
            runCatching { wsOutput?.flush() }
            // Keep WS+TLS socket open so the tunneled server can finish sending its full HTTP response.
        }
    }

    private fun sendWsFrame(out: OutputStream, opcode: Int, payload: ByteArray, offset: Int = 0, len: Int = payload.size) {
        val mask = ByteArray(4).also { random.nextBytes(it) }
        out.write(0x80 or (opcode and 0x0F)) // FIN + opcode
        when {
            len <= 125 -> out.write(0x80 or len)
            len <= 65535 -> {
                out.write(0x80 or 126)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x80 or 127)
                val l = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    out.write(((l ushr shift) and 0xFFL).toInt())
                }
            }
        }
        out.write(mask)
        val masked = ByteArray(len)
        for (i in 0 until len) {
            masked[i] = (payload[offset + i].toInt() xor mask[i and 3].toInt()).toByte()
        }
        out.write(masked)
        out.flush()
    }

    private class WsBinaryOutputStream(
        private val rawOut: OutputStream,
        private val writeLock: Any
    ) : OutputStream() {
        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            var pos = off
            var remaining = len
            while (remaining > 0) {
                val chunk = remaining.coerceAtMost(32 * 1024)
                synchronized(writeLock) {
                    sendWsFrame(rawOut, 0x02, b, pos, chunk)
                }
                pos += chunk
                remaining -= chunk
            }
        }

        override fun flush() {
            synchronized(writeLock) { rawOut.flush() }
        }
    }

    private class WsVlessInputStream(
        rawIn: InputStream,
        private val rawOut: OutputStream,
        private val writeLock: Any
    ) : FilterInputStream(rawIn) {
        private val dataIn = DataInputStream(rawIn)
        private var currentFrame = ByteArray(0)
        private var pos = 0
        private var vlessHeaderStripped = false
        private var eofReached = false

        private fun readNextPayload(): Boolean {
            while (!eofReached) {
                val b0 = try {
                    dataIn.readUnsignedByte()
                } catch (_: EOFException) {
                    eofReached = true
                    return false
                }
                val b1 = try {
                    dataIn.readUnsignedByte()
                } catch (_: EOFException) {
                    eofReached = true
                    return false
                }
                val opcode = b0 and 0x0F
                val isMasked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                when (len) {
                    126L -> len = dataIn.readUnsignedShort().toLong()
                    127L -> len = dataIn.readLong()
                }
                if (len < 0 || len > 16L * 1024L * 1024L) {
                    throw IOException("حجم إطار WebSocket غير صالح")
                }
                val maskKey = if (isMasked) ByteArray(4).also { dataIn.readFully(it) } else null
                val payload = ByteArray(len.toInt())
                if (payload.isNotEmpty()) {
                    dataIn.readFully(payload)
                    if (maskKey != null) {
                        for (i in payload.indices) {
                            payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                        }
                    }
                }

                when (opcode) {
                    0x08 -> { // Close
                        eofReached = true
                        return false
                    }
                    0x09 -> { // Ping -> Pong
                        runCatching {
                            synchronized(writeLock) {
                                sendWsFrame(rawOut, 0x0A, payload)
                            }
                        }
                        continue
                    }
                    0x0A -> continue // Pong
                    0x00, 0x01, 0x02 -> {
                        var startIdx = 0
                        if (!vlessHeaderStripped) {
                            // Strip VLESS v0 response header: [version, addonsLen, ...addons]
                            if (payload.size < 2) {
                                val combined = ByteArrayOutputStream()
                                combined.write(payload)
                                while (combined.size() < 2) {
                                    // Rare split 1-byte header
                                    val nextOk = readMoreRawDataFrameInto(combined)
                                    if (!nextOk) {
                                        eofReached = true
                                        return false
                                    }
                                }
                                val all = combined.toByteArray()
                                val addonsLen = all[1].toInt() and 0xFF
                                val skip = 2 + addonsLen
                                vlessHeaderStripped = true
                                if (all.size > skip) {
                                    currentFrame = all
                                    pos = skip
                                    return true
                                }
                                continue
                            }
                            val addonsLen = payload[1].toInt() and 0xFF
                            startIdx = 2 + addonsLen
                            vlessHeaderStripped = true
                            if (startIdx >= payload.size) {
                                continue
                            }
                        }
                        if (payload.size > startIdx) {
                            currentFrame = payload
                            pos = startIdx
                            return true
                        }
                    }
                }
            }
            return false
        }

        private fun readMoreRawDataFrameInto(out: ByteArrayOutputStream): Boolean {
            val b0 = try { dataIn.readUnsignedByte() } catch (_: EOFException) { return false }
            val b1 = try { dataIn.readUnsignedByte() } catch (_: EOFException) { return false }
            val opcode = b0 and 0x0F
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) len = dataIn.readUnsignedShort().toLong()
            else if (len == 127L) len = dataIn.readLong()
            if (len < 0 || len > 1024 * 1024) return false
            val payload = ByteArray(len.toInt())
            if (payload.isNotEmpty()) dataIn.readFully(payload)
            if (opcode == 0x08) return false
            if (opcode == 0x00 || opcode == 0x01 || opcode == 0x02) {
                out.write(payload)
                return true
            }
            return false
        }

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n == -1) -1 else (one[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len <= 0) return 0
            if (pos >= currentFrame.size) {
                if (!readNextPayload()) return -1
            }
            val avail = currentFrame.size - pos
            val toCopy = avail.coerceAtMost(len)
            System.arraycopy(currentFrame, pos, b, off, toCopy)
            pos += toCopy
            return toCopy
        }

        override fun available(): Int = (currentFrame.size - pos).coerceAtLeast(0)
    }
}
