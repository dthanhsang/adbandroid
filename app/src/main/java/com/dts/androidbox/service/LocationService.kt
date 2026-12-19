package com.dts.androidbox.service

import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume

data class ResolvedAddress(
    val latitude: Double,
    val longitude: Double,
    val addressText: String? // null nếu chỉ lấy được tọa độ, không bao giờ đổ số thô vào ô địa chỉ
)

class LocationService(private val context: Context) {

    fun isLocationEnabled(): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { lm.isLocationEnabled }.getOrDefault(false)
        } else {
            runCatching {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(false)
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun getCurrentAddress(): ResolvedAddress? = withContext(Dispatchers.IO) {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@withContext null

        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var best: Location? = null
        for (p in providers) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (best == null || loc.accuracy < best.accuracy) {
                best = loc
            }
        }

        // Nếu chưa có vị trí hoặc cache đã cũ > 2 phút -> yêu cầu lấy vị trí mới trực tiếp
        val isStale = best == null || (System.currentTimeMillis() - best.time) > 120_000L
        if (isStale) {
            val fresh = requestFreshLocation(lm)
            if (fresh != null) best = fresh
        }

        val loc = best ?: return@withContext null
        val text = reverseGeocode(loc.latitude, loc.longitude)
        ResolvedAddress(loc.latitude, loc.longitude, text)
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestFreshLocation(lm: LocationManager): Location? {
        val provider = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false) ->
                LocationManager.FUSED_PROVIDER
            runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
                LocationManager.NETWORK_PROVIDER
            runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) ->
                LocationManager.GPS_PROVIDER
            else -> return null
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return withTimeoutOrNull(8000L) {
                suspendCancellableCoroutine<Location?> { cont ->
                    runCatching {
                        lm.getCurrentLocation(
                            provider,
                            null,
                            context.mainExecutor
                        ) { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }

        // Fallback cho Android 8–10 (API 26–29)
        return withTimeoutOrNull(8000L) {
            suspendCancellableCoroutine<Location?> { cont ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        runCatching { lm.removeUpdates(this) }
                        if (cont.isActive) cont.resume(location)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                cont.invokeOnCancellation { runCatching { lm.removeUpdates(listener) } }
                runCatching {
                    lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    /**
     * Giải mã địa chỉ 2 tầng:
     * 1) Android Geocoder (vi-VN)
     * 2) OpenStreetMap Nominatim fallback (chi tiết số nhà, ngõ, đường, phường/xã, quận/huyện)
     */
    suspend fun reverseGeocode(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        val fromSystem = reverseGeocodeSystem(lat, lon)
        if (!fromSystem.isNullOrBlank() && !looksLikeCoordinates(fromSystem)) {
            return@withContext fromSystem
        }
        val fromOsm = reverseGeocodeNominatim(lat, lon)
        if (!fromOsm.isNullOrBlank() && !looksLikeCoordinates(fromOsm)) {
            return@withContext fromOsm
        }
        null
    }

    @Suppress("DEPRECATION")
    private suspend fun reverseGeocodeSystem(lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale("vi", "VN"))
        val list: List<Address>? = if (Build.VERSION.SDK_INT >= 33) {
            withTimeoutOrNull(4500L) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        geocoder.getFromLocation(lat, lon, 1) { res ->
                            if (cont.isActive) cont.resume(res)
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        } else {
            runCatching { geocoder.getFromLocation(lat, lon, 1) }.getOrNull()
        }
        val addr = list?.firstOrNull() ?: return null
        val line = addr.getAddressLine(0)?.trim()
        if (!line.isNullOrEmpty() && !looksLikeCoordinates(line)) return line

        val parts = listOfNotNull(
            addr.subThoroughfare,
            addr.thoroughfare,
            addr.subLocality,
            addr.locality,
            addr.subAdminArea,
            addr.adminArea
        ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return parts.joinToString(", ").ifBlank { null }
    }

    private fun reverseGeocodeNominatim(lat: Double, lon: Double): String? = runCatching {
        val urlStr = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=$lat&lon=$lon&accept-language=vi&addressdetails=1"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7000
            readTimeout = 7000
            setRequestProperty("User-Agent", "DTS-Android/1.6")
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val root = JsonParser.parseString(body).asJsonObject
            val addr = root.getAsJsonObject("address")
            if (addr != null) {
                fun getStr(vararg keys: String): String? =
                    keys.firstNotNullOfOrNull { k ->
                        addr.get(k)?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotEmpty() }
                    }

                val house = getStr("house_number")
                val road = getStr("road", "pedestrian", "footway", "street")
                val streetLine = listOfNotNull(house, road).joinToString(" ").trim().takeIf { it.isNotEmpty() }
                val alley = getStr("neighbourhood", "quarter", "hamlet")
                val ward = getStr("suburb", "village", "town", "city_district")
                val district = getStr("county", "district", "municipality")
                val city = getStr("city", "state", "province")

                val joined = listOfNotNull(streetLine, alley, ward, district, city)
                    .distinct()
                    .joinToString(", ")
                if (joined.isNotBlank()) return joined
            }
            root.get("display_name")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotEmpty() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    fun looksLikeCoordinates(text: String): Boolean {
        val cleaned = text.trim()
        val regex = Regex("""^-?\d{1,3}(\.\d+)?\s*[,;\s]\s*-?\d{1,3}(\.\d+)?$""")
        if (regex.matches(cleaned)) return true
        val digits = cleaned.count { it.isDigit() }
        val letters = cleaned.count { it.isLetter() }
        return digits > 0 && letters == 0
    }
}
