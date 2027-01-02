package com.almahala.admin.network

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.widget.Toast
import com.almahala.admin.model.AdminBrowserProxyItem
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

object AdminVlessHelper {

    private const val WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    private val UUID_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
    private val random = SecureRandom()

    // User-requested primary VLESS node (imported once through authenticated admin session)
    const val PRESET_VLESS_URI =
        "vless://0ecb6cfa-6f4a-44c1-8da5-5d81bfdffb49@104.18.26.180:443?type=ws&encryption=none&security=tls&sni=vpde.shabakty.store&host=vpde.shabakty.store&path=%2Faa0f236d3fc#ahmed1986y"
    const val PRESET_IMPORT_PREF = "almahala_admin_vless_prefs"
    const val KEY_PRESET_IMPORTED_V1 = "preset_ahmed1986y_imported_v1"

    data class ParsedVless(
        val uuid: String,
        val host: String,
        val port: Int,
        val network: String,
        val encryption: String,
        val security: String,
        val sni: String,
        val wsHost: String,
        val wsPath: String,
        val flow: String,
        val fingerprint: String,
        val publicKey: String,
        val shortId: String,
        val alpn: String,
        val label: String,
        val rawUri: String
    )

    fun sanitizeToken(value: String, maxLen: Int = 256): String =
        value.replace(Regex("[\\r\\n\\t\\x00-\\x1f\\x7f]"), "").trim().take(maxLen)

    fun isValidUuid(uuid: String): Boolean = UUID_REGEX.matches(uuid.trim())

    fun maskUuid(uuid: String): String {
        val clean = uuid.trim()
        return if (clean.length >= 12) "${clean.take(8)}••••-••••-${clean.takeLast(6)}" else "••••"
    }

    fun parseVlessUri(rawInput: String): ParsedVless? {
        val raw = rawInput.trim()
        if (!raw.startsWith("vless://", ignoreCase = true)) return null
        return try {
            val withoutScheme = raw.substring("vless://".length)
            val hashIdx = withoutScheme.indexOf('#')
            val beforeHash = if (hashIdx >= 0) withoutScheme.substring(0, hashIdx) else withoutScheme
            val tagDecoded = if (hashIdx >= 0) {
                runCatching { Uri.decode(withoutScheme.substring(hashIdx + 1)) }.getOrDefault(withoutScheme.substring(hashIdx + 1))
            } else ""

            val qIdx = beforeHash.indexOf('?')
            val authority = if (qIdx >= 0) beforeHash.substring(0, qIdx) else beforeHash
            val queryStr = if (qIdx >= 0) beforeHash.substring(qIdx + 1) else ""

            val atIdx = authority.lastIndexOf('@')
            if (atIdx <= 0) return null
            val uuid = sanitizeToken(authority.substring(0, atIdx), 64).lowercase()
            if (!isValidUuid(uuid)) return null

            val hostPort = authority.substring(atIdx + 1).trim().trimEnd('/')
            val host: String
            val portStr: String
            if (hostPort.startsWith("[")) {
                val close = hostPort.indexOf(']')
                if (close < 0) return null
                host = sanitizeToken(hostPort.substring(1, close), 253)
                portStr = hostPort.substring(close + 1).removePrefix(":")
            } else {
                val colon = hostPort.lastIndexOf(':')
                if (colon <= 0) return null
                host = sanitizeToken(hostPort.substring(0, colon), 253)
                portStr = hostPort.substring(colon + 1)
            }
            val port = portStr.toIntOrNull() ?: return null
            if (host.isBlank() || port !in 1..65535) return null

            val qMap = mutableMapOf<String, String>()
            if (queryStr.isNotBlank()) {
                for (pair in queryStr.split('&')) {
                    if (pair.isBlank()) continue
                    val eq = pair.indexOf('=')
                    val k = if (eq >= 0) pair.substring(0, eq).lowercase() else pair.lowercase()
                    val v = if (eq >= 0) pair.substring(eq + 1) else ""
                    qMap[k] = runCatching { Uri.decode(v) }.getOrDefault(v)
                }
            }

            val network = sanitizeToken(qMap["type"] ?: qMap["net"] ?: "ws", 24).lowercase().ifBlank { "ws" }
            val security = sanitizeToken(qMap["security"] ?: "tls", 24).lowercase().ifBlank { "tls" }
            val encryption = sanitizeToken(qMap["encryption"] ?: "none", 32).lowercase().ifBlank { "none" }
            val sni = sanitizeToken(qMap["sni"] ?: qMap["peer"] ?: "", 253)
            val wsHost = sanitizeToken(qMap["host"] ?: sni, 253)
            val rawPath = sanitizeToken(qMap["path"] ?: "/", 512).ifBlank { "/" }
            val wsPath = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
            val flow = sanitizeToken(qMap["flow"] ?: "", 64)
            val fp = sanitizeToken(qMap["fp"] ?: "", 32)
            val pbk = sanitizeToken(qMap["pbk"] ?: "", 128)
            val sid = sanitizeToken(qMap["sid"] ?: "", 64)
            val alpn = sanitizeToken(qMap["alpn"] ?: "", 128)
            val label = sanitizeToken(tagDecoded.ifBlank { "VLESS • ${sni.ifBlank { host }}" }, 80)

            val canonical = buildVlessUri(
                uuid = uuid,
                host = host,
                port = port,
                network = network,
                encryption = encryption,
                security = security,
                sni = sni,
                wsHost = wsHost,
                wsPath = wsPath,
                flow = flow,
                fingerprint = fp,
                publicKey = pbk,
                shortId = sid,
                alpn = alpn,
                label = label
            )

            ParsedVless(
                uuid = uuid,
                host = host,
                port = port,
                network = network,
                encryption = encryption,
                security = security,
                sni = sni,
                wsHost = wsHost,
                wsPath = wsPath,
                flow = flow,
                fingerprint = fp,
                publicKey = pbk,
                shortId = sid,
                alpn = alpn,
                label = label,
                rawUri = canonical
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun buildVlessUri(
        uuid: String,
        host: String,
        port: Int,
        network: String = "ws",
        encryption: String = "none",
        security: String = "tls",
        sni: String = "",
        wsHost: String = "",
        wsPath: String = "/",
        flow: String = "",
        fingerprint: String = "",
        publicKey: String = "",
        shortId: String = "",
        alpn: String = "",
        label: String = ""
    ): String {
        val cleanHost = host.trim()
        val hostPart = if (cleanHost.contains(":") && !cleanHost.startsWith("[")) "[$cleanHost]" else cleanHost
        val params = mutableListOf(
            "type=${enc(network.ifBlank { "ws" })}",
            "encryption=${enc(encryption.ifBlank { "none" })}",
            "security=${enc(security.ifBlank { "tls" })}"
        )
        if (sni.isNotBlank()) params.add("sni=${enc(sni.trim())}")
        if (wsHost.isNotBlank()) params.add("host=${enc(wsHost.trim())}")
        if (wsPath.isNotBlank()) params.add("path=${enc(wsPath.trim())}")
        if (flow.isNotBlank()) params.add("flow=${enc(flow.trim())}")
        if (fingerprint.isNotBlank()) params.add("fp=${enc(fingerprint.trim())}")
        if (publicKey.isNotBlank()) params.add("pbk=${enc(publicKey.trim())}")
        if (shortId.isNotBlank()) params.add("sid=${enc(shortId.trim())}")
        if (alpn.isNotBlank()) params.add("alpn=${enc(alpn.trim())}")
        val hash = if (label.isNotBlank()) "#${enc(label.trim())}" else ""
        return "vless://${uuid.trim().lowercase()}@$hostPart:$port?${params.joinToString("&")}$hash"
    }

    fun buildVlessUri(item: AdminBrowserProxyItem): String {
        if (item.rawUri.startsWith("vless://", ignoreCase = true) && item.rawUri.contains("@")) {
            return item.rawUri
        }
        return buildVlessUri(
            uuid = item.uuid,
            host = item.host,
            port = item.port,
            network = item.network.ifBlank { "ws" },
            encryption = item.encryption.ifBlank { "none" },
            security = item.security.ifBlank { "tls" },
            sni = item.sni,
            wsHost = item.wsHost,
            wsPath = item.wsPath.ifBlank { "/" },
            flow = item.flow,
            fingerprint = item.fingerprint,
            publicKey = item.publicKey,
            shortId = item.shortId,
            alpn = item.alpn,
            label = item.label
        )
    }

    fun copyText(context: Context, label: String, text: String, toastMsg: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
    }

    fun openInExternalV2RayApp(context: Context, item: AdminBrowserProxyItem) {
        val uriStr = buildVlessUri(item)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("VLESS URI", uriStr))

        val vlessUri = runCatching { Uri.parse(uriStr) }.getOrNull()
        val pm = context.packageManager
        val knownPackages = listOf(
            "com.v2ray.ang",
            "app.hiddify.com",
            "moe.nb4a",
            "dev.hexasoftware.v2box"
        )
        if (vlessUri != null) {
            for (pkg in knownPackages) {
                val intent = Intent(Intent.ACTION_VIEW, vlessUri).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(pm) != null) {
                    runCatching {
                        context.startActivity(intent)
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
                    return
                }
            }
        }
        Toast.makeText(context, "تم نسخ رابط توراي للحافظة (ثبّت v2rayNG أو Hiddify للتشغيل الكامل)", Toast.LENGTH_LONG).show()
    }

    /**
     * Real end-to-end VLESS v0 + WebSocket + TLS handshake test (GET www.google.com/generate_204).
     */
    fun probeVlessNodeEndToEnd(item: AdminBrowserProxyItem): Pair<Boolean, String> {
        val net = item.network.lowercase().ifBlank { "ws" }
        val sec = item.security.lowercase().ifBlank { "tls" }
        if ((net != "ws" && net != "httpupgrade") || (sec != "tls" && sec != "none")) {
            return false to "الاختبار المدمج يدعم WS+TLS فقط (العقدة: ${net.uppercase()}/${sec.uppercase()})"
        }
        if (!isValidUuid(item.uuid) || item.host.isBlank() || item.port !in 1..65535) {
            return false to "بيانات عقدة توراي غير مكتملة أو غير صالحة"
        }

        val startMs = System.currentTimeMillis()
        var transport: Socket? = null
        var targetTls: SSLSocket? = null
        return try {
            val sniHost = sanitizeToken(item.sni.ifBlank { item.wsHost.ifBlank { item.host } }, 253)
            val wsHost = sanitizeToken(item.wsHost.ifBlank { sniHost.ifBlank { item.host } }, 253)
            val rawPath = sanitizeToken(item.wsPath.ifBlank { "/" }, 512)
            val wsPath = if (rawPath.startsWith("/")) rawPath else "/$rawPath"

            val tcp = Socket()
            tcp.tcpNoDelay = true
            tcp.connect(InetSocketAddress(item.host.trim(), item.port), 6000)
            tcp.soTimeout = 7000

            val conn: Socket = if (sec != "none") {
                val sf = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = sf.createSocket(tcp, sniHost, item.port, true) as SSLSocket
                ssl.soTimeout = 7000
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && sniHost.isNotBlank()) {
                    val params = ssl.sslParameters
                    params.serverNames = listOf(SNIHostName(sniHost))
                    ssl.sslParameters = params
                }
                ssl.startHandshake()
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(sniHost, ssl.session)) {
                    runCatching { ssl.close() }
                    return false to "فشل التحقق من شهادة TLS لـ $sniHost"
                }
                ssl
            } else tcp
            transport = conn

            val rawIn = conn.getInputStream()
            val rawOut = conn.getOutputStream()

            // RFC 6455 WebSocket upgrade
            val keyBytes = ByteArray(16).also { random.nextBytes(it) }
            val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
            val req = buildString {
                append("GET $wsPath HTTP/1.1\r\n")
                append("Host: $wsHost\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: $wsKey\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("User-Agent: Mozilla/5.0\r\n\r\n")
            }
            rawOut.write(req.toByteArray(Charsets.ISO_8859_1))
            rawOut.flush()

            val status = readAsciiLine(rawIn)
            if (!status.contains(" 101")) {
                return false to "فشل مصافحة WebSocket (${status.take(40).ifBlank { "بدون رد" }})"
            }
            var accept = ""
            while (true) {
                val h = readAsciiLine(rawIn)
                if (h.isEmpty()) break
                if (h.startsWith("Sec-WebSocket-Accept:", ignoreCase = true)) {
                    accept = h.substringAfter(":").trim()
                }
            }
            val expected = Base64.encodeToString(
                MessageDigest.getInstance("SHA-1").digest((wsKey + WS_MAGIC_GUID).toByteArray(Charsets.US_ASCII)),
                Base64.NO_WRAP
            )
            if (accept != expected) {
                return false to "استجابة WebSocket غير مطابقة"
            }

            // VLESS v0 TCP request to www.google.com:443
            val header = ByteArrayOutputStream(48).apply {
                write(0x00)
                val hex = item.uuid.trim().replace("-", "")
                for (i in 0 until 16) write(hex.substring(i * 2, i * 2 + 2).toInt(16))
                write(0x00) // addons length
                write(0x01) // TCP
                write((443 ushr 8) and 0xFF)
                write(443 and 0xFF)
                val hostBytes = "www.google.com".toByteArray(Charsets.UTF_8)
                write(0x02) // domain
                write(hostBytes.size)
                write(hostBytes)
            }.toByteArray()
            sendMaskedWsFrame(rawOut, 0x02, header)

            val wsIn = ProbeWsInputStream(rawIn)
            val wsOut = ProbeWsOutputStream(rawOut)
            val bridge = object : Socket() {
                override fun getInputStream(): InputStream = wsIn
                override fun getOutputStream(): OutputStream = wsOut
                override fun isConnected(): Boolean = true
                override fun isClosed(): Boolean = conn.isClosed
                override fun close() { runCatching { conn.close() } }
            }

            val sf2 = SSLSocketFactory.getDefault() as SSLSocketFactory
            val innerTls = sf2.createSocket(bridge, "www.google.com", 443, true) as SSLSocket
            targetTls = innerTls
            innerTls.soTimeout = 7000
            innerTls.startHandshake()

            val getReq = "GET /generate_204 HTTP/1.1\r\nHost: www.google.com\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n"
            innerTls.outputStream.write(getReq.toByteArray(Charsets.ISO_8859_1))
            innerTls.outputStream.flush()

            val respLine = readAsciiLine(innerTls.inputStream)
            val code = Regex("\\s(\\d{3})(?:\\s|$)").find(respLine)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val ms = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            if (code == 204 || (code != null && code in 200..399)) {
                true to "متاح ويعمل بدقة ($ms ms)"
            } else {
                false to "رفض التمرير (${respLine.take(40).ifBlank { "بدون رد" }})"
            }
        } catch (e: java.net.SocketTimeoutException) {
            false to "انتهت مهلة الاتصال بعقدة توراي"
        } catch (e: javax.net.ssl.SSLException) {
            false to "فشل التحقق الآمن TLS/SNI (${e.message?.take(35) ?: "خطأ"})"
        } catch (e: Throwable) {
            false to "تعذر الفحص (${e.message?.take(50) ?: "خطأ غير معروف"})"
        } finally {
            runCatching { targetTls?.close() }
            runCatching { transport?.close() }
        }
    }

    private fun enc(v: String): String =
        runCatching { URLEncoder.encode(v, "UTF-8") }.getOrDefault(v)

    private fun readAsciiLine(input: InputStream): String {
        val sb = StringBuilder()
        var prev = -1
        while (sb.length < 4096) {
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

    private fun sendMaskedWsFrame(out: OutputStream, opcode: Int, payload: ByteArray, off: Int = 0, len: Int = payload.size) {
        val mask = ByteArray(4).also { random.nextBytes(it) }
        out.write(0x80 or (opcode and 0x0F))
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
                for (shift in 56 downTo 0 step 8) out.write(((l ushr shift) and 0xFFL).toInt())
            }
        }
        out.write(mask)
        val masked = ByteArray(len)
        for (i in 0 until len) masked[i] = (payload[off + i].toInt() xor mask[i and 3].toInt()).toByte()
        out.write(masked)
        out.flush()
    }

    private class ProbeWsOutputStream(private val rawOut: OutputStream) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            var pos = off
            var rem = len
            while (rem > 0) {
                val n = rem.coerceAtMost(16 * 1024)
                sendMaskedWsFrame(rawOut, 0x02, b, pos, n)
                pos += n
                rem -= n
            }
        }
        override fun flush() { rawOut.flush() }
    }

    private class ProbeWsInputStream(rawIn: InputStream) : InputStream() {
        private val dataIn = DataInputStream(rawIn)
        private var buf = ByteArray(0)
        private var pos = 0
        private var stripped = false
        private var eof = false

        private fun nextFrame(): Boolean {
            while (!eof) {
                val b0 = try { dataIn.readUnsignedByte() } catch (_: EOFException) { eof = true; return false }
                val b1 = try { dataIn.readUnsignedByte() } catch (_: EOFException) { eof = true; return false }
                val opcode = b0 and 0x0F
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) len = dataIn.readUnsignedShort().toLong()
                else if (len == 127L) len = dataIn.readLong()
                if (len < 0 || len > 4 * 1024 * 1024) throw IOException("إطار غير صالح")
                val payload = ByteArray(len.toInt())
                if (payload.isNotEmpty()) dataIn.readFully(payload)
                if (opcode == 0x08) { eof = true; return false }
                if (opcode == 0x09 || opcode == 0x0A) continue
                if (opcode == 0x00 || opcode == 0x01 || opcode == 0x02) {
                    var start = 0
                    if (!stripped) {
                        if (payload.size < 2) continue
                        start = 2 + (payload[1].toInt() and 0xFF)
                        stripped = true
                        if (start >= payload.size) continue
                    }
                    buf = payload
                    pos = start
                    return true
                }
            }
            return false
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else (one[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len <= 0) return 0
            if (pos >= buf.size && !nextFrame()) return -1
            val n = (buf.size - pos).coerceAtMost(len)
            System.arraycopy(buf, pos, b, off, n)
            pos += n
            return n
        }
    }
}
