package com.dts.androidbox.model

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import java.lang.reflect.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Helper chuyển đổi timestamp (epoch millis) <-> ISO-8601 UTC string để tương thích 100%
 * giữa bản DTS Android (Gson) và bản DTS iOS (Swift Codable .iso8601).
 */
object IsoDateUtil {
    private val utc = TimeZone.getTimeZone("UTC")

    fun formatIso(epochMillis: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = utc
        return sdf.format(Date(epochMillis))
    }

    fun parseToMillis(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null

        // Trường hợp chuỗi số thuần (epoch millis hoặc epoch seconds)
        text.toLongOrNull()?.let { n ->
            return if (n < 10_000_000_000L) n * 1000L else n
        }
        text.toDoubleOrNull()?.let { d ->
            val n = d.toLong()
            return if (n < 10_000_000_000L) n * 1000L else n
        }

        // Chuẩn hoá hậu tố múi giờ (+07:00 -> +0700) cho SimpleDateFormat trên Android API < 24/26
        val normalized = text.replace(Regex("([+-]\\d{2}):(\\d{2})$"), "$1$2")
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.S'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pattern in patterns) {
            runCatching {
                val sdf = SimpleDateFormat(pattern, Locale.US)
                sdf.timeZone = utc
                // Giới hạn phần mili-giây tối đa 3 chữ số nếu iOS gửi 6 chữ số (microseconds)
                val candidate = if (pattern.contains(".SSS")) {
                    normalized.replace(Regex("""\.(\d{3})\d+"""), ".$1")
                } else {
                    normalized
                }
                sdf.parse(candidate)?.time
            }.getOrNull()?.let { return it }
        }
        return null
    }
}

class IsoDateLongAdapter : JsonSerializer<Long>, JsonDeserializer<Long> {
    override fun serialize(src: Long?, typeOfSrc: Type?, context: JsonSerializationContext?): JsonElement {
        if (src == null) return JsonNull.INSTANCE
        return JsonPrimitive(IsoDateUtil.formatIso(src))
    }

    override fun deserialize(json: JsonElement?, typeOfT: Type?, context: JsonDeserializationContext?): Long {
        if (json == null || json.isJsonNull) return System.currentTimeMillis()
        if (json.isJsonPrimitive) {
            val p = json.asJsonPrimitive
            if (p.isNumber) {
                val n = p.asLong
                return if (n < 10_000_000_000L && n > 0L) n * 1000L else n
            }
            if (p.isString) {
                return IsoDateUtil.parseToMillis(p.asString) ?: System.currentTimeMillis()
            }
        }
        return System.currentTimeMillis()
    }
}

class NullableIsoDateLongAdapter : JsonSerializer<Long?>, JsonDeserializer<Long?> {
    override fun serialize(src: Long?, typeOfSrc: Type?, context: JsonSerializationContext?): JsonElement {
        if (src == null) return JsonNull.INSTANCE
        return JsonPrimitive(IsoDateUtil.formatIso(src))
    }

    override fun deserialize(json: JsonElement?, typeOfT: Type?, context: JsonDeserializationContext?): Long? {
        if (json == null || json.isJsonNull) return null
        if (json.isJsonPrimitive) {
            val p = json.asJsonPrimitive
            if (p.isNumber) {
                val n = p.asLong
                return if (n < 10_000_000_000L && n > 0L) n * 1000L else n
            }
            if (p.isString) {
                return IsoDateUtil.parseToMillis(p.asString)
            }
        }
        return null
    }
}

object DtsJson {
    val gson: Gson = GsonBuilder()
        .serializeNulls()
        .create()
}
