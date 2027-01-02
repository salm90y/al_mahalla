package com.almahala.netplay.network

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

/**
 * App-wide Global V2Ray (توراي) orchestrator.
 *
 * Privacy guarantee:
 *  - Never exposes server host, port, SNI, UUID, label, or raw URI in UI or logs.
 *  - When enabled by Admin (globalAppMode) OR locally by the user in Settings,
 *    all app HTTP clients and WebViews route cleanly through the local IPv4 loopback
 *    backed by VlessWsProxyEngine.
 *  - Bootstrap calls (fetching active node/nodes) bypass the proxy safely to avoid
 *    circular deadlock and automatically fall back to direct if the local tunnel is down.
 */
object GlobalV2RayManager {

    private const val PREFS_NAME = "global_v2ray_state_v1"
    private const val KEY_LOCAL_GLOBAL_ENABLED = "local_global_enabled"
    private const val KEY_ADMIN_GLOBAL_FORCED = "admin_global_forced"
    private const val KEY_CACHED_NODE_JSON = "cached_node_json"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "global-v2ray-mgr").apply { isDaemon = true }
    }

    private val initialized = AtomicBoolean(false)
    private val localGlobalEnabledRef = AtomicBoolean(false)
    private val adminGlobalForcedRef = AtomicBoolean(false)
    private val webViewOverrideActiveRef = AtomicBoolean(false)
    private val cachedNodeRef = AtomicReference<CloudflareClient.RemoteBrowserProxyConfig?>(null)
    private val bypassThreadLocal = ThreadLocal<Boolean>()
    private val lastFailureMs = AtomicLong(0L)
    private val consecutiveOkHttpFails = AtomicInteger(0)

    @Volatile
    private var appContextRef: Context? = null

    @Volatile
    private var workerBaseHost: String = ""

    // Observable Compose state (strictly privacy-safe generic flags only)
    var isLocalGlobalEnabled by mutableStateOf(false)
        private set
    var isAdminGlobalForced by mutableStateOf(false)
        private set
    var isRunning by mutableStateOf(false)
        private set
    var isStarting by mutableStateOf(false)
        private set
    var statusLabel by mutableStateOf("متوقف")
        private set

    fun isGlobalActive(): Boolean = localGlobalEnabledRef.get() || adminGlobalForcedRef.get()

    fun isWebViewProxyOverrideActive(): Boolean = webViewOverrideActiveRef.get()

    fun getCachedActiveNode(): CloudflareClient.RemoteBrowserProxyConfig? =
        cachedNodeRef.get() ?: VlessWsProxyEngine.getActiveVlessNode()

    fun <T> runBypassingGlobalProxy(block: () -> T): T {
        val prev = bypassThreadLocal.get() == true
        bypassThreadLocal.set(true)
        return try {
            block()
        } finally {
            bypassThreadLocal.set(prev)
        }
    }

    fun isThreadBypassingProxy(): Boolean = bypassThreadLocal.get() == true

    /**
     * Dynamic ProxySelector for OkHttp clients across the whole app.
     * Returns HTTP 127.0.0.1:<loopbackPort> when Global Mode is active and running,
     * with strict bypass for loopback addresses and temporary cooldown on failures.
     */
    fun createGlobalProxySelector(): ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            if (uri == null) return listOf(Proxy.NO_PROXY)
            if (bypassThreadLocal.get() == true) return listOf(Proxy.NO_PROXY)
            if (!isGlobalActive()) return listOf(Proxy.NO_PROXY)
            val port = LocalVlessHttpProxy.getPort()
            if (port !in 1..65535 || !LocalVlessHttpProxy.isRunning()) {
                return listOf(Proxy.NO_PROXY)
            }
            val now = System.currentTimeMillis()
            if (now < lastFailureMs.get()) {
                return listOf(Proxy.NO_PROXY)
            }
            val host = uri.host?.trim()?.lowercase().orEmpty()
            if (host.isBlank() ||
                host == "127.0.0.1" ||
                host == "localhost" ||
                host == "::1" ||
                host.endsWith(".local")
            ) {
                return listOf(Proxy.NO_PROXY)
            }
            return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            val fails = consecutiveOkHttpFails.incrementAndGet()
            if (fails >= 3) {
                // Brief 12s cooldown to prevent locking the user out of the app if server drops
                lastFailureMs.set(System.currentTimeMillis() + 12_000L)
                consecutiveOkHttpFails.set(0)
            }
        }
    }

    fun notifyProxyTrafficSucceeded() {
        if (consecutiveOkHttpFails.get() != 0) consecutiveOkHttpFails.set(0)
        if (lastFailureMs.get() != 0L) lastFailureMs.set(0L)
    }

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        VlessWsProxyEngine.init(appCtx)
        runCatching {
            workerBaseHost = Uri.parse(CloudflareClient.getBaseUrl(appCtx)).host?.trim()?.lowercase().orEmpty()
        }
        if (initialized.compareAndSet(false, true)) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val localOn = prefs.getBoolean(KEY_LOCAL_GLOBAL_ENABLED, false)
            val adminOn = prefs.getBoolean(KEY_ADMIN_GLOBAL_FORCED, false)
            localGlobalEnabledRef.set(localOn)
            adminGlobalForcedRef.set(adminOn)
            val cachedNode = loadCachedNode(prefs)
            if (cachedNode != null && VlessWsProxyEngine.isVlessWsTlsSupported(cachedNode)) {
                cachedNodeRef.set(cachedNode)
                VlessWsProxyEngine.setActiveVlessNode(cachedNode)
            }
            mainHandler.post {
                isLocalGlobalEnabled = localOn
                isAdminGlobalForced = adminOn
                statusLabel = when {
                    localOn || adminOn -> "جاري التفعيل..."
                    else -> "متوقف"
                }
            }
            if (localOn || adminOn) {
                val node = cachedNodeRef.get()
                if (node != null && VlessWsProxyEngine.isVlessWsTlsSupported(node)) {
                    startFast(appCtx, node, keepActiveForGlobal = true, onResult = null)
                }
            }
            syncFromServer(appCtx)
        }
    }

    private fun saveCachedNode(prefs: android.content.SharedPreferences, cfg: CloudflareClient.RemoteBrowserProxyConfig?) {
        runCatching {
            if (cfg == null || !VlessWsProxyEngine.isVlessWsTlsSupported(cfg)) {
                prefs.edit().remove(KEY_CACHED_NODE_JSON).apply()
                return
            }
            val obj = JSONObject().apply {
                put("id", cfg.id)
                put("type", cfg.type)
                put("host", cfg.host)
                put("port", cfg.port)
                put("uuid", cfg.uuid)
                put("network", cfg.network)
                put("security", cfg.security)
                put("sni", cfg.sni)
                put("wsHost", cfg.wsHost)
                put("wsPath", cfg.wsPath)
                put("encryption", cfg.encryption)
                put("flow", cfg.flow)
                put("fingerprint", cfg.fingerprint)
                put("publicKey", cfg.publicKey)
                put("shortId", cfg.shortId)
                put("alpn", cfg.alpn)
                put("rawUri", cfg.rawUri)
                put("isActive", cfg.isActive)
            }
            prefs.edit().putString(KEY_CACHED_NODE_JSON, obj.toString()).apply()
        }
    }

    private fun loadCachedNode(prefs: android.content.SharedPreferences): CloudflareClient.RemoteBrowserProxyConfig? {
        val raw = prefs.getString(KEY_CACHED_NODE_JSON, "").orEmpty().trim()
        if (raw.isEmpty()) return null
        return runCatching {
            val o = JSONObject(raw)
            CloudflareClient.RemoteBrowserProxyConfig(
                id = o.optString("id", ""),
                label = "خادم توراي",
                type = o.optString("type", "vless"),
                host = o.optString("host", ""),
                port = o.optInt("port", 443),
                uuid = o.optString("uuid", ""),
                network = o.optString("network", "ws"),
                security = o.optString("security", "tls"),
                sni = o.optString("sni", ""),
                wsHost = o.optString("wsHost", ""),
                wsPath = o.optString("wsPath", "/"),
                encryption = o.optString("encryption", "none"),
                flow = o.optString("flow", ""),
                fingerprint = o.optString("fingerprint", ""),
                publicKey = o.optString("publicKey", ""),
                shortId = o.optString("shortId", ""),
                alpn = o.optString("alpn", ""),
                rawUri = o.optString("rawUri", ""),
                isActive = o.optBoolean("isActive", true)
            )
        }.getOrNull()
    }

    fun cacheNode(context: Context, cfg: CloudflareClient.RemoteBrowserProxyConfig?) {
        val appCtx = context.applicationContext ?: context
        if (cfg != null && VlessWsProxyEngine.isVlessWsTlsSupported(cfg)) {
            cachedNodeRef.set(cfg)
            saveCachedNode(appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), cfg)
        }
    }

    fun updateAdminGlobalFlagFromServer(context: Context, globalMode: Boolean, activeNode: CloudflareClient.RemoteBrowserProxyConfig? = null) {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prevAdmin = adminGlobalForcedRef.getAndSet(globalMode)
        prefs.edit().putBoolean(KEY_ADMIN_GLOBAL_FORCED, globalMode).apply()
        if (activeNode != null && VlessWsProxyEngine.isVlessWsTlsSupported(activeNode)) {
            cachedNodeRef.set(activeNode)
            saveCachedNode(prefs, activeNode)
        }
        mainHandler.post {
            isAdminGlobalForced = globalMode
            val wantGlobal = isGlobalActive()
            if (wantGlobal) {
                val node = activeNode?.takeIf { VlessWsProxyEngine.isVlessWsTlsSupported(it) } ?: getCachedActiveNode()
                if (node != null && (!LocalVlessHttpProxy.isRunning() || !webViewOverrideActiveRef.get() || !prevAdmin)) {
                    startFast(appCtx, node, keepActiveForGlobal = true, onResult = null)
                }
            } else if (prevAdmin && !localGlobalEnabledRef.get()) {
                stopCompletely(appCtx, clearActiveNode = false)
            }
        }
    }

    fun syncFromServer(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val appCtx = context.applicationContext ?: context
        runBypassingGlobalProxy {
            CloudflareClient.fetchVlessNodes(appCtx) { ok, list, activeId, _ ->
                if (!ok) {
                    onDone?.invoke(false)
                    return@fetchVlessNodes
                }
                val picked = list.firstOrNull { activeId.isNotBlank() && it.id == activeId && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                    ?: list.firstOrNull { it.isActive && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                    ?: list.firstOrNull { VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                if (picked != null) {
                    cacheNode(appCtx, picked)
                }
                if (isGlobalActive() && picked != null && !LocalVlessHttpProxy.isRunning()) {
                    startFast(appCtx, picked, keepActiveForGlobal = true) { started ->
                        onDone?.invoke(started)
                    }
                } else {
                    onDone?.invoke(true)
                }
            }
        }
    }

    fun setLocalGlobalEnabled(context: Context, enabled: Boolean, onDone: ((Boolean, String) -> Unit)? = null) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        localGlobalEnabledRef.set(enabled)
        prefs.edit().putBoolean(KEY_LOCAL_GLOBAL_ENABLED, enabled).apply()
        mainHandler.post {
            isLocalGlobalEnabled = enabled
        }

        if (!enabled) {
            if (!adminGlobalForcedRef.get()) {
                stopCompletely(appCtx, clearActiveNode = false) {
                    onDone?.invoke(true, "تم إيقاف الوضع العام والعودة للاتصال المباشر")
                }
            } else {
                onDone?.invoke(true, "الوضع العام مُدار حالياً من الإدارة")
            }
            return
        }

        // Enable instantly using cached node if available, otherwise fetch from server
        val cached = getCachedActiveNode()
        if (cached != null && VlessWsProxyEngine.isVlessWsTlsSupported(cached)) {
            startFast(appCtx, cached, keepActiveForGlobal = true) { started ->
                if (started) {
                    onDone?.invoke(true, "تم تشغيل توراي لكامل التطبيق")
                } else {
                    // Refresh node list silently and try once more
                    fetchAndStartFast(appCtx, onDone)
                }
            }
        } else {
            fetchAndStartFast(appCtx, onDone)
        }
    }

    private fun fetchAndStartFast(appCtx: Context, onDone: ((Boolean, String) -> Unit)?) {
        mainHandler.post {
            isStarting = true
            statusLabel = "جاري تجهيز الاتصال..."
        }
        runBypassingGlobalProxy {
            CloudflareClient.fetchVlessNodes(appCtx) { ok, list, activeId, err ->
                if (!ok || list.isEmpty()) {
                    mainHandler.post {
                        isStarting = false
                        isRunning = false
                        statusLabel = "لا يوجد خادم متاح"
                    }
                    onDone?.invoke(false, err?.takeIf { it.isNotBlank() } ?: "لا يوجد خادم توراي متاح حالياً")
                    return@fetchVlessNodes
                }
                val picked = list.firstOrNull { activeId.isNotBlank() && it.id == activeId && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                    ?: list.firstOrNull { it.isActive && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                    ?: list.firstOrNull { VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                if (picked == null) {
                    mainHandler.post {
                        isStarting = false
                        isRunning = false
                        statusLabel = "غير متاح"
                    }
                    onDone?.invoke(false, "لا يوجد خادم مدعوم حالياً")
                    return@fetchVlessNodes
                }
                cacheNode(appCtx, picked)
                startFast(appCtx, picked, keepActiveForGlobal = true) { started ->
                    if (started) {
                        onDone?.invoke(true, "تم تشغيل توراي لكامل التطبيق")
                    } else {
                        onDone?.invoke(false, "تعذر تفعيل الوسيط المحلي")
                    }
                }
            }
        }
    }

    /**
     * Ultra-fast warm start (< 100ms):
     * Binds IPv4 loopback 127.0.0.1 and applies WebView ProxyController immediately
     * without waiting for redundant blocking round-trip probes.
     * Learned per-host strategies (split header / DoH IPv4) are loaded instantly from SharedPreferences.
     */
    fun startFast(
        context: Context,
        cfg: CloudflareClient.RemoteBrowserProxyConfig,
        keepActiveForGlobal: Boolean = false,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        if (!VlessWsProxyEngine.isVlessWsTlsSupported(cfg)) {
            onResult?.invoke(false)
            return
        }
        cacheNode(appCtx, cfg)
        VlessWsProxyEngine.init(appCtx)
        VlessWsProxyEngine.setActiveVlessNode(cfg)
        consecutiveOkHttpFails.set(0)
        lastFailureMs.set(0L)

        mainHandler.post {
            isStarting = true
            statusLabel = "جاري التشغيل..."
        }

        bgExecutor.execute {
            val port = LocalVlessHttpProxy.start(cfg)
            if (port !in 1..65535) {
                mainHandler.post {
                    isStarting = false
                    isRunning = false
                    statusLabel = "تعذر التشغيل"
                    onResult?.invoke(false)
                }
                return@execute
            }

            mainHandler.post {
                if (!keepActiveForGlobal && !isGlobalActive() && !LocalVlessHttpProxy.isRunning()) {
                    isStarting = false
                    onResult?.invoke(false)
                    return@post
                }
                val supported = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) }.getOrDefault(false)
                if (!supported) {
                    isStarting = false
                    isRunning = true
                    statusLabel = "متصل"
                    onResult?.invoke(true)
                    return@post
                }
                try {
                    val proxyBuilder = ProxyConfig.Builder()
                        .addProxyRule("http://127.0.0.1:$port")
                        .addBypassRule("127.0.0.1")
                        .addBypassRule("localhost")
                        .addBypassRule("<local>")
                    val wHost = workerBaseHost.ifBlank {
                        runCatching { Uri.parse(CloudflareClient.getBaseUrl(appCtx)).host?.trim()?.lowercase().orEmpty() }.getOrDefault("")
                    }
                    // When NOT in forced global mode, keep Worker direct for ultra-low latency room sync
                    if (!keepActiveForGlobal && wHost.isNotBlank() && !wHost.contains("/") && !wHost.contains(":")) {
                        proxyBuilder.addBypassRule(wHost)
                    }
                    val proxyConfig = proxyBuilder.build()
                    webViewOverrideActiveRef.set(true)
                    ProxyController.getInstance().setProxyOverride(
                        proxyConfig,
                        ContextCompat.getMainExecutor(appCtx)
                    ) {
                        isStarting = false
                        isRunning = true
                        statusLabel = if (isGlobalActive()) "يعمل لكامل التطبيق" else "يعمل"
                        onResult?.invoke(true)
                    }
                } catch (_: Throwable) {
                    webViewOverrideActiveRef.set(false)
                    isStarting = false
                    isRunning = LocalVlessHttpProxy.isRunning()
                    statusLabel = if (isRunning) "متصل جزئياً" else "تعذر التشغيل"
                    onResult?.invoke(isRunning)
                }
            }
        }
    }

    /**
     * Called when exiting M3U room:
     *  - If Global V2Ray Mode is ON (local OR admin): keep loopback + ProxyOverride running seamlessly!
     *  - If Global V2Ray Mode is OFF: clear ProxyOverride and stop loopback IMMEDIATELY (0 ms).
     */
    fun releaseAfterM3uExit(context: Context, onDone: (() -> Unit)? = null) {
        if (isGlobalActive()) {
            onDone?.invoke()
            return
        }
        stopCompletely(context, clearActiveNode = false, onDone = onDone)
    }

    fun stopCompletely(context: Context, clearActiveNode: Boolean = false, onDone: (() -> Unit)? = null) {
        val appCtx = context.applicationContext ?: context
        val wasOverrideActive = webViewOverrideActiveRef.getAndSet(false)
        LocalVlessHttpProxy.stop(clearActiveNode = clearActiveNode)
        consecutiveOkHttpFails.set(0)
        lastFailureMs.set(0L)
        mainHandler.post {
            isStarting = false
            isRunning = false
            statusLabel = "متوقف"
        }
        val supported = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) }.getOrDefault(false)
        if (wasOverrideActive && supported) {
            try {
                ProxyController.getInstance().clearProxyOverride(
                    ContextCompat.getMainExecutor(appCtx)
                ) {
                    onDone?.invoke()
                }
                return
            } catch (_: Throwable) {}
        }
        onDone?.invoke()
    }
}
