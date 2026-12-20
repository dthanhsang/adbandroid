package com.dts.androidbox.model

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.util.UUID

enum class BoxServiceType(val label: String, val shortLabel: String) {
    @SerializedName("Truyền hình quốc tế")
    INTERNATIONAL("Truyền hình quốc tế", "Quốc tế"),

    @SerializedName("Truyền hình nhật")
    JAPANESE("Truyền hình nhật", "Nhật"),

    @SerializedName("Newhome")
    NEWHOME("Newhome", "Newhome"),

    @SerializedName("Sakura")
    SAKURA("Sakura", "Sakura");

    companion object {
        fun fromLabel(raw: String?): BoxServiceType =
            entries.firstOrNull { it.label == raw || it.name == raw } ?: INTERNATIONAL
    }
}

enum class InstallationActionType(val label: String) {
    @SerializedName("Lắp đặt mới")
    NEW_INSTALL("Lắp đặt mới"),

    @SerializedName("Thu hồi box")
    RETRIEVE("Thu hồi box"),

    @SerializedName("Thay thế box lỗi")
    REPLACE_FAULTY("Thay thế box lỗi"),

    @SerializedName("Chuyển đổi dịch vụ")
    SWITCH_SERVICE("Chuyển đổi dịch vụ");

    companion object {
        fun fromLabel(raw: String?): InstallationActionType =
            entries.firstOrNull { it.label == raw || it.name == raw } ?: NEW_INSTALL
    }
}

data class AndroidBox(
    val id: String = UUID.randomUUID().toString().uppercase(),
    val nickname: String,
    val isCustomName: Boolean = false,
    val host: String,
    val port: Int = 5555,
    @JsonAdapter(IsoDateLongAdapter::class)
    val lastSeen: Long = System.currentTimeMillis(),
    val macAddress: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val locationName: String? = null,
    val isCompleted: Boolean = false,
    @JsonAdapter(NullableIsoDateLongAdapter::class)
    val completedAt: Long? = null,
    val note: String? = null,
    val airDroidEmail: String? = null
) {
    val address: String get() = "$host:$port"

    val displayTitle: String
        get() {
            if (isCustomName && nickname.trim().isNotEmpty()) return nickname.trim()
            val mac = macAddress?.trim()
            if (!mac.isNullOrEmpty()) return mac.uppercase()
            return nickname.trim().ifEmpty { host }
        }

    val hasLocation: Boolean get() = latitude != null && longitude != null
}

data class BoxInstallation(
    val id: String = UUID.randomUUID().toString().uppercase(),
    val actionType: InstallationActionType = InstallationActionType.NEW_INSTALL,
    val address: String,
    val macAddress: String,
    val oldMacAddress: String? = null,
    val service: BoxServiceType = BoxServiceType.INTERNATIONAL,
    val previousService: BoxServiceType? = null,
    val room: String? = null,
    val email: String? = null,
    val internationalId: String? = null,
    val serviceId: String? = null,
    val expiryDays: String? = null,
    @JsonAdapter(NullableIsoDateLongAdapter::class)
    val expiryAt: Long? = null,
    val note: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    @JsonAdapter(IsoDateLongAdapter::class)
    val installedAt: Long = System.currentTimeMillis(),
    val photoUris: List<String>? = null
) {
    val hasLocation: Boolean get() = latitude != null && longitude != null

    /** Parse số ngày từ chuỗi như "còn 74 ngày stv" hoặc "74" */
    fun parsedInitialExpiryDays(): Int? {
        val raw = expiryDays?.trim() ?: return null
        val m = Regex("""(\d+)""").find(raw) ?: return null
        return m.groupValues[1].toIntOrNull()?.takeIf { it >= 0 }
    }

    /** Mốc hết hạn hiệu lực (ms). Nếu chưa có expiryAt nhưng có expiryDays thì tính từ installedAt. */
    fun effectiveExpiryAt(): Long? {
        if (expiryAt != null) return expiryAt
        val days = parsedInitialExpiryDays() ?: return null
        return installedAt + days.toLong() * 86_400_000L
    }

    /** Số ngày còn lại theo thời gian thực (sau đúng 24h mới trừ 1 ngày). */
    fun remainingExpiryDays(nowMs: Long = System.currentTimeMillis()): Int? {
        val target = effectiveExpiryAt() ?: return null
        val diff = target - nowMs
        if (diff <= 0L) return 0
        // Trừ tròn theo từng chu kỳ 24h kể từ lúc lắp: ceil(diff / 24h)
        return ((diff + 86_399_999L) / 86_400_000L).toInt()
    }

    fun isExpiringSoon(nowMs: Long = System.currentTimeMillis()): Boolean {
        val rem = remainingExpiryDays(nowMs) ?: return false
        return rem <= 3
    }

    fun expiryDisplayText(nowMs: Long = System.currentTimeMillis()): String? {
        val rem = remainingExpiryDays(nowMs) ?: return expiryDays?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            rem <= 0 -> "Đã hết hạn"
            rem <= 3 -> "Còn $rem ngày (sắp hết hạn)"
            else -> "Còn $rem ngày"
        }
    }

    val activationMessage: String
        get() {
            val parts = mutableListOf<String>()
            val svcKey = when (service) {
                BoxServiceType.INTERNATIONAL -> "stv"
                BoxServiceType.JAPANESE -> "itv"
                BoxServiceType.SAKURA -> "stv(sakura)"
                BoxServiceType.NEWHOME -> "newhome"
            }
            val actionPrefix = when (actionType) {
                InstallationActionType.NEW_INSTALL -> "lắp mới dv $svcKey"
                InstallationActionType.SWITCH_SERVICE -> {
                    val prevKey = when (previousService) {
                        BoxServiceType.INTERNATIONAL -> "stv"
                        BoxServiceType.JAPANESE -> "itv"
                        BoxServiceType.SAKURA -> "stv(sakura)"
                        BoxServiceType.NEWHOME -> "newhome"
                        null -> ""
                    }
                    if (prevKey.isNotEmpty()) "đổi dịch vụ $prevKey -> $svcKey" else "đổi dịch vụ $svcKey"
                }
                InstallationActionType.RETRIEVE -> "thu hồi box dv $svcKey"
                InstallationActionType.REPLACE_FAULTY -> "thay thế box lỗi dv $svcKey"
            }
            parts += actionPrefix
            val macClean = macAddress.replace(":", "").replace("-", "").trim().lowercase()
            if (macClean.isNotEmpty()) parts += "mac: $macClean"
            internationalId?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += "id: $it" }
            if (service != BoxServiceType.INTERNATIONAL) {
                serviceId?.trim()?.takeIf { it.isNotEmpty() }?.let { val sidKey = when (service) { BoxServiceType.SAKURA -> "sakura"; BoxServiceType.JAPANESE -> "itv"; BoxServiceType.NEWHOME -> "newhome"; else -> "dv" }; parts += "id $sidKey: $it" }
            }
            email?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += "email: $it" }
            val liveRem = remainingExpiryDays()
            when {
                liveRem != null && liveRem <= 0 -> parts += "đã hết hạn"
                liveRem != null -> parts += "còn $liveRem ngày"
                !expiryDays.isNullOrBlank() -> parts += expiryDays.trim()
            }
            note?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }
            room?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }
            address.trim().takeIf { it.isNotEmpty() }?.let { parts += it }
            return parts.joinToString(" ")
        }
}

data class InstallationHistoryEntry(
    val id: String = UUID.randomUUID().toString().uppercase(),
    val installationId: String,
    @JsonAdapter(IsoDateLongAdapter::class)
    val timestamp: Long = System.currentTimeMillis(),
    val actionType: InstallationActionType = InstallationActionType.NEW_INSTALL,
    val summary: String,
    val macAddress: String,
    val oldMacAddress: String? = null,
    val service: BoxServiceType = BoxServiceType.INTERNATIONAL,
    val previousService: BoxServiceType? = null,
    val address: String,
    val room: String? = null,
    val note: String? = null,
    val updatedBy: String? = null
)

data class ADBMacro(
    val id: String = UUID.randomUUID().toString().uppercase(),
    val title: String,
    val command: String
)

data class TeamMember(
    val uid: String,
    val displayName: String,
    val isOwner: Boolean = false,
    @JsonAdapter(IsoDateLongAdapter::class)
    val joinedAt: Long = System.currentTimeMillis(),
    @JsonAdapter(NullableIsoDateLongAdapter::class)
    val lastActiveAt: Long? = System.currentTimeMillis()
)

data class OwnedTeamInfo(
    val code: String,
    val name: String,
    val adminPin: String,
    @JsonAdapter(IsoDateLongAdapter::class)
    val createdAt: Long = System.currentTimeMillis()
)

data class CommandEntry(
    val id: String = UUID.randomUUID().toString(),
    val command: String,
    val output: String,
    val timestamp: Long = System.currentTimeMillis(),
    val succeeded: Boolean,
    val durationMs: Long
)

enum class ADBLogLevel(val tag: String) {
    INFO("INFO"),
    CMD("CMD"),
    OUT("OUT"),
    WARN("WARN"),
    ERR("ERR")
}

data class ADBLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val level: ADBLogLevel,
    val message: String,
    val command: String? = null
)

data class BoxBackupPayload(
    val app: String = "DTS",
    val version: Int = 4,
    @JsonAdapter(IsoDateLongAdapter::class)
    val exportedAt: Long = System.currentTimeMillis(),
    val boxes: List<AndroidBox> = emptyList(),
    val macros: List<ADBMacro> = emptyList(),
    val installations: List<BoxInstallation> = emptyList(),
    val installationHistory: List<InstallationHistoryEntry> = emptyList()
)

data class DiscoveredDevice(
    val host: String,
    val port: Int = 5555,
    val isHotspotClient: Boolean = false
)

enum class NetworkScanMode(val label: String) {
    HOTSPOT("Điểm phát cá nhân (Hotspot)"),
    WIFI("Mạng Wi-Fi"),
    CELLULAR_ONLY("Chỉ có 4G/5G (Không quét)"),
    UNKNOWN("Chưa xác định mạng")
}

data class ParsedActivationMessage(
    val service: BoxServiceType? = null,
    val mac: String = "",
    val internationalId: String = "",
    val serviceId: String = "",
    val email: String = "",
    val expiryDays: String = "",
    val note: String = "",
    val room: String = "",
    val address: String = ""
)

object ActivationMessageParser {
    fun parse(raw: String): ParsedActivationMessage {
        var work = raw.trim()
        val low = work.lowercase()
        var service: BoxServiceType? = null

        // 1. Ưu tiên lấy dịch vụ trong dấu ngoặc đơn: VD stv(sakura), itv(nhật)
        val parenMatch = Regex("""\(([^)]+)\)""").find(low)
        if (parenMatch != null) {
            val inner = parenMatch.groupValues[1]
            service = when {
                inner.contains("sakura") -> BoxServiceType.SAKURA
                inner.contains("newhome") || inner.contains("new home") -> BoxServiceType.NEWHOME
                inner.contains("itv") || inner.contains("nhật") || inner.contains("nhat") || inner.contains("japan") -> BoxServiceType.JAPANESE
                inner.contains("quốc tế") || inner.contains("quoc te") || inner.contains("qt") || inner.contains("international") -> BoxServiceType.INTERNATIONAL
                else -> null
            }
        }

        // 2. Xác định theo nhãn id <dịch vụ>
        if (service == null) {
            service = when {
                Regex("""\bid\s*sakura\b""").containsMatchIn(low) -> BoxServiceType.SAKURA
                Regex("""\bid\s*(?:itv|nhật|nhat|japan)\b""").containsMatchIn(low) -> BoxServiceType.JAPANESE
                Regex("""\bid\s*newhome\b""").containsMatchIn(low) -> BoxServiceType.NEWHOME
                else -> null
            }
        }

        // 3. Từ khóa dịch vụ (itv = truyền hình nhật)
        if (service == null) {
            service = when {
                low.contains("sakura") -> BoxServiceType.SAKURA
                low.contains("newhome") || low.contains("new home") -> BoxServiceType.NEWHOME
                low.contains("truyền hình nhật") || low.contains("truyen hinh nhat") ||
                    Regex("""\bitv\b""").containsMatchIn(low) ||
                    low.contains("nhật") || low.contains("nhat") || low.contains("japan") -> BoxServiceType.JAPANESE
                low.contains("quốc tế") || low.contains("quoc te") || low.contains("international") -> BoxServiceType.INTERNATIONAL
                else -> null
            }
        }

        // Xóa cụm mở đầu "kích hoạt dv ..."
        work = Regex("""(?i)kích\s+hoạt\s+(?:dv|dịch\s+vụ)\s+(?:truyền\s+hình\s+(?:quốc\s+tế|nhật)|truyen\s+hinh\s+(?:quoc\s+te|nhat)|\S+(?:\s*\([^)]*\))?)""")
            .replace(work, " ")
        work = Regex("""(?i)truyền\s+hình\s+(?:quốc\s+tế|nhật)|truyen\s+hinh\s+(?:quoc\s+te|nhat)""")
            .replace(work, " ")

        // MAC
        var mac = ""
        val macMatch = Regex("""(?i)\bmac\s*[:\-]?\s*([0-9a-f]{2}(?:[:\-][0-9a-f]{2}){5}|[0-9a-f]{12})\b""").find(work)
        if (macMatch != null) {
            val hex = macMatch.groupValues[1].replace(":", "").replace("-", "").uppercase()
            mac = hex.chunked(2).joinToString(":")
            work = work.replace(macMatch.value, " ")
        }

        // ID dịch vụ trước (tránh trùng với id:)
        var serviceId = ""
        val sidMatch = Regex("""(?i)\bid\s*(?:sakura|itv|nhật|nhat|japan|stv|newhome)\s*[:\-]?\s*([A-Za-z0-9_\-]+)""").find(work)
        if (sidMatch != null) {
            serviceId = sidMatch.groupValues[1].trim()
            work = work.replace(sidMatch.value, " ")
        }

        // ID quốc tế
        var intlId = ""
        val iidMatch = Regex("""(?i)\bid\s*(?:quốc\s*tế|quoc\s*te|qt)?\s*[:\-]?\s*([A-Za-z0-9_\-]+)""").find(work)
        if (iidMatch != null) {
            intlId = iidMatch.groupValues[1].trim()
            work = work.replace(iidMatch.value, " ")
        }

        // Email
        var email = ""
        val emMatch = Regex("""(?i)(?:email\s*[:\-]?\s*)?([A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,})""").find(work)
        if (emMatch != null) {
            email = emMatch.groupValues[1].trim()
            work = work.replace(emMatch.value, " ")
        }

        // Hạn sử dụng dạng "còn 74 ngày stv"
        var expiryDays = ""
        val note = ""
        val noteMatch = Regex("""(?i)\b(còn\s+\d+\s*ngày(?:\s+(?!tầng|tang|phòng|phong|số|so|ngõ|ngo|ngách|ngach|đường|duong|phố|pho)[A-Za-z0-9À-ỹ]+){0,2})""").find(work)
        if (noteMatch != null) {
            expiryDays = noteMatch.groupValues[1].trim()
            work = work.replace(noteMatch.value, " ")
        }

        // Phòng / Tầng
        var room = ""
        val roomMatch = Regex("""(?i)\b((?:tầng|tang|phòng|phong)\s*[A-Za-z0-9]+|p\.?\s*\d+[A-Za-z]?)""").find(work)
        if (roomMatch != null) {
            room = roomMatch.groupValues[1].trim()
            work = work.replace(roomMatch.value, " ")
        }

        val address = work.replace(Regex("""\s+"""), " ").trim(' ', ',', ';', '-')
        return ParsedActivationMessage(
            service = service,
            mac = mac,
            internationalId = intlId,
            serviceId = serviceId,
            email = email,
            expiryDays = expiryDays,
            note = note,
            room = room,
            address = address
        )
    }
}
