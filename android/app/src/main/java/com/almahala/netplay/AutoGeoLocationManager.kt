package com.almahala.netplay

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.ui.compose.countryCodeToFlagEmoji
import com.almahala.netplay.ui.compose.findCountryByIso
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class GeoLocationInfo(
    val countryCode: String,
    val countryName: String,
    val city: String,
    val flagEmoji: String,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val updatedAt: Long = System.currentTimeMillis(),
    val source: String = "auto"
) {
    val formattedDisplay: String
        get() = when {
            countryName.isBlank() -> ""
            city.isNotBlank() && !countryName.equals(city, ignoreCase = true) -> "$flagEmoji $countryName • $city"
            else -> "$flagEmoji $countryName"
        }

    val countryOnlyDisplay: String
        get() = if (countryName.isBlank()) "" else "$flagEmoji $countryName"
}

/**
 * Automatic, read-only geographic location resolver for user accounts.
 * Resolves the real device country/city via GPS/Network Geocoder when permitted,
 * or via HTTPS IP geolocation fallback, and auto-updates whenever the user moves.
 */
object AutoGeoLocationManager {
    private const val PREFS_NAME = "almahalla_auto_geo_prefs"
    private const val KEY_GEO_JSON = "auto_geo_info_json"
    private const val MIN_REFRESH_INTERVAL_MS = 10 * 60 * 1000L // 10 min soft throttle

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    val currentGeoState = mutableStateOf<GeoLocationInfo?>(null)
    val isDetectingState = mutableStateOf(false)

    private var activeLocationListener: LocationListener? = null
    private var lastSyncedKey: String = ""

    fun loadCached(context: Context): GeoLocationInfo? {
        currentGeoState.value?.let { return it }
        return try {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_GEO_JSON, null) ?: return null
            val obj = JSONObject(raw)
            val code = obj.optString("countryCode").trim().uppercase()
            val name = obj.optString("countryName").trim()
            if (code.isBlank() && name.isBlank()) return null
            val info = GeoLocationInfo(
                countryCode = code,
                countryName = name,
                city = obj.optString("city").trim(),
                flagEmoji = obj.optString("flagEmoji").ifBlank { countryCodeToFlagEmoji(code) },
                latitude = obj.optDouble("latitude", 0.0),
                longitude = obj.optDouble("longitude", 0.0),
                updatedAt = obj.optLong("updatedAt", 0L),
                source = obj.optString("source", "cache")
            )
            currentGeoState.value = info
            info
        } catch (_: Exception) {
            null
        }
    }

    private fun saveAndBroadcast(context: Context, info: GeoLocationInfo) {
        val prev = currentGeoState.value
        val changed = prev == null ||
            !prev.countryCode.equals(info.countryCode, ignoreCase = true) ||
            !prev.city.equals(info.city, ignoreCase = true)

        try {
            val obj = JSONObject().apply {
                put("countryCode", info.countryCode)
                put("countryName", info.countryName)
                put("city", info.city)
                put("flagEmoji", info.flagEmoji)
                put("latitude", info.latitude)
                put("longitude", info.longitude)
                put("updatedAt", info.updatedAt)
                put("source", info.source)
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_GEO_JSON, obj.toString())
                .apply()
        } catch (_: Exception) {}

        mainHandler.post {
            currentGeoState.value = info
            if (info.formattedDisplay.isNotBlank()) {
                AppSettingsManager.setUserLocation(context, info.formattedDisplay)
            }
        }

        val syncKey = "${info.countryCode}|${info.countryName}|${info.city}"
        if ((changed || syncKey != lastSyncedKey) && info.countryCode.isNotBlank()) {
            lastSyncedKey = syncKey
            val currentUser = UserManager.getCurrentUser(context)
            if (currentUser != null) {
                CloudflareClient.updateMyProfile(
                    context = context,
                    displayName = currentUser.fullName.ifBlank { currentUser.username },
                    location = info.formattedDisplay,
                    countryCode = info.countryCode,
                    countryName = info.countryName,
                    countryFlag = info.flagEmoji,
                    geoCity = info.city
                ) { _, _ -> }
            }
        }
    }

    private fun arabicCountryNameFor(iso2: String, fallbackName: String): String {
        val known = findCountryByIso(iso2)
        if (known != null) return known.nameAr
        return try {
            val localized = Locale("", iso2.uppercase()).getDisplayCountry(Locale("ar"))
            if (localized.isNotBlank() && !localized.equals(iso2, ignoreCase = true)) localized else fallbackName
        } catch (_: Exception) {
            fallbackName
        }
    }

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun detectAndSyncAutoLocation(
        context: Context,
        force: Boolean = false,
        onComplete: ((GeoLocationInfo?) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val cached = loadCached(appCtx)
        val now = System.currentTimeMillis()
        if (!force && cached != null && now - cached.updatedAt < MIN_REFRESH_INTERVAL_MS && cached.countryCode.isNotBlank()) {
            onComplete?.let { cb -> mainHandler.post { cb(cached) } }
            return
        }
        if (isDetectingState.value && !force) return
        mainHandler.post { isDetectingState.value = true }

        executor.execute {
            var resolved: GeoLocationInfo? = null
            if (hasLocationPermission(appCtx)) {
                val gpsLoc = getBestLastKnownLocation(appCtx)
                if (gpsLoc != null) {
                    resolved = reverseGeocodeLocation(appCtx, gpsLoc)
                }
            }
            if (resolved == null) {
                resolved = fetchIpGeoLocation()
            }
            if (resolved != null) {
                saveAndBroadcast(appCtx, resolved)
            }
            mainHandler.post {
                isDetectingState.value = false
                onComplete?.invoke(resolved ?: currentGeoState.value)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun getBestLastKnownLocation(context: Context): Location? {
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            var best: Location? = null
            for (provider in providers) {
                val loc = try {
                    if (lm.isProviderEnabled(provider)) lm.getLastKnownLocation(provider) else null
                } catch (_: Exception) { null }
                if (loc != null && (best == null || loc.time > best.time)) {
                    best = loc
                }
            }
            best
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun reverseGeocodeLocation(context: Context, location: Location): GeoLocationInfo? {
        if (!Geocoder.isPresent()) return null
        return try {
            val geocoder = Geocoder(context, Locale("ar"))
            val addresses = geocoder.getFromLocation(location.latitude, location.longitude, 1)
            val addr = addresses?.firstOrNull() ?: return null
            val iso = addr.countryCode?.trim()?.uppercase().orEmpty()
            if (iso.length != 2) return null
            val rawCountry = addr.countryName?.trim().orEmpty()
            val arCountry = arabicCountryNameFor(iso, rawCountry)
            val city = (addr.locality ?: addr.adminArea ?: addr.subAdminArea ?: "").trim()
            GeoLocationInfo(
                countryCode = iso,
                countryName = arCountry,
                city = city,
                flagEmoji = countryCodeToFlagEmoji(iso),
                latitude = location.latitude,
                longitude = location.longitude,
                updatedAt = System.currentTimeMillis(),
                source = "gps"
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchIpGeoLocation(): GeoLocationInfo? {
        // Primary: ipwho.is (HTTPS, clean JSON)
        try {
            val req = Request.Builder()
                .url("https://ipwho.is/")
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string() ?: "{}")
                    if (json.optBoolean("success", true)) {
                        val iso = json.optString("country_code").trim().uppercase()
                        val rawCountry = json.optString("country").trim()
                        if (iso.length == 2) {
                            return GeoLocationInfo(
                                countryCode = iso,
                                countryName = arabicCountryNameFor(iso, rawCountry),
                                city = json.optString("city").trim(),
                                flagEmoji = countryCodeToFlagEmoji(iso),
                                latitude = json.optDouble("latitude", 0.0),
                                longitude = json.optDouble("longitude", 0.0),
                                updatedAt = System.currentTimeMillis(),
                                source = "ip"
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        // Backup: get.geojs.io (HTTPS)
        try {
            val req = Request.Builder()
                .url("https://get.geojs.io/v1/ip/geo.json")
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string() ?: "{}")
                    val iso = json.optString("country_code").trim().uppercase()
                    val rawCountry = json.optString("country").trim()
                    if (iso.length == 2) {
                        return GeoLocationInfo(
                            countryCode = iso,
                            countryName = arabicCountryNameFor(iso, rawCountry),
                            city = json.optString("city").trim(),
                            flagEmoji = countryCodeToFlagEmoji(iso),
                            latitude = json.optString("latitude").toDoubleOrNull() ?: 0.0,
                            longitude = json.optString("longitude").toDoubleOrNull() ?: 0.0,
                            updatedAt = System.currentTimeMillis(),
                            source = "ip"
                        )
                    }
                }
            }
        } catch (_: Exception) {}

        return null
    }

    /**
     * Listens for real physical location changes so the account's country & flag
     * update automatically when the user travels or moves.
     */
    @SuppressLint("MissingPermission")
    fun startLiveLocationTracking(context: Context) {
        val appCtx = context.applicationContext
        if (!hasLocationPermission(appCtx)) {
            detectAndSyncAutoLocation(appCtx, force = false)
            return
        }
        try {
            val lm = appCtx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            stopLiveLocationTracking(appCtx)
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    executor.execute {
                        val resolved = reverseGeocodeLocation(appCtx, location)
                        if (resolved != null) {
                            saveAndBroadcast(appCtx, resolved)
                        }
                    }
                }
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            activeLocationListener = listener
            val minTimeMs = 2 * 60 * 1000L
            val minDistMeters = 500f
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, minTimeMs, minDistMeters, listener, Looper.getMainLooper())
            }
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, minTimeMs, minDistMeters, listener, Looper.getMainLooper())
            }
        } catch (_: Exception) {}
        detectAndSyncAutoLocation(appCtx, force = false)
    }

    fun stopLiveLocationTracking(context: Context) {
        val listener = activeLocationListener ?: return
        try {
            val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            lm?.removeUpdates(listener)
        } catch (_: Exception) {}
        activeLocationListener = null
    }
}
