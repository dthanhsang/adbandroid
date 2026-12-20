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
    SWITCH_SERVICE("Chuyển đổi dịch vụ"),

    @SerializedName("Cài lại")
    REINSTALL("Cài lại");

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
        return m.groupValues[1].toIntOrNull()?.takeIf { it in 0..36500 }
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
                InstallationActionType.REINSTALL -> "cài lại dv $svcKey"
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
    val actionType: InstallationActionType = InstallationActionType.NEW_INSTALL,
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

        // 0. Nhận diện tác vụ (Lắp mới / Cài lại / Thu hồi / Đổi DV / Thay thế)
        val actionType = when {
            Regex("""(?i)\b(cài\s*lại|cai\s*lai)\b""").containsMatchIn(low) -> InstallationActionType.REINSTALL
            Regex("""(?i)\b(thu\s*hồi|thu\s*hoi)\b""").containsMatchIn(low) -> InstallationActionType.RETRIEVE
            Regex("""(?i)\b(đổi\s*dịch\s*vụ|doi\s*dich\s*vu|chuyển\s*dịch\s*vụ|chuyen\s*dich\s*vu)\b""").containsMatchIn(low) -> InstallationActionType.SWITCH_SERVICE
            Regex("""(?i)\b(thay\s*thế|thay\s*the|đổi\s*box|doi\s*box)\b""").containsMatchIn(low) -> InstallationActionType.REPLACE_FAULTY
            else -> InstallationActionType.NEW_INSTALL
        }

        // 1. Ưu tiên dịch vụ trong dấu ngoặc đơn: VD stv(itv), stv(sakura)
        var service: BoxServiceType? = null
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

        // 2. Nhãn id <dịch vụ>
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
                Regex("""\bitv\b""").containsMatchIn(low) || low.contains("truyền hình nhật") || low.contains("truyen hinh nhat") ||
                    low.contains("nhật") || low.contains("nhat") || low.contains("japan") -> BoxServiceType.JAPANESE
                low.contains("quốc tế") || low.contains("quoc te") || low.contains("international") -> BoxServiceType.INTERNATIONAL
                else -> null
            }
        }

        // 4. Tách ghi chú sau dấu chấm ". " (vd: ". Box bị treo nhận điều khiển chậm")
        var note = ""
        val dotNoteMatch = Regex("""\.\s+([A-ZÀ-Ỹa-zà-ỹ].+)$""").find(work)
        if (dotNoteMatch != null) {
            val cand = dotNoteMatch.groupValues[1].trim()
            if (!Regex("""(?i)^(mac|id|email|phòng|phong|tầng|tang)\b""").containsMatchIn(cand)) {
                note = cand
                work = work.substring(0, dotNoteMatch.range.first).trim()
            }
        }

        // 5. Xóa cụm mở đầu (vd: "kích hoạt stv(itv)", "kích hoạt dv stv(sakura)", "Cài lại Newhome")
        work = Regex(
            """(?i)^\s*(?:kích\s+hoạt|kich\s+hoat|lắp\s+mới|lap\s+moi|cài\s+lại|cai\s+lai|thu\s+hồi|thu\s+hoi|đổi\s+dịch\s+vụ|chuyển\s+dịch\s+vụ|thay\s+thế(?:\s+box\s+lỗi)?)(?:\s+(?:dv|dịch\s+vụ|dich\s+vu))?(?:\s+(?:truyền\s+hình\s+(?:quốc\s+tế|nhật)|truyen\s+hinh\s+(?:quoc\s+te|nhat)|stv\s*\([^)]*\)|itv\s*\([^)]*\)|sakura|newhome|itv|stv))?"""
        ).replace(work, " ")

        // 6. MAC
        var mac = ""
        val macMatch = Regex("""(?i)\bmac\s*[:\-]?\s*([0-9a-f]{2}(?:[:\-][0-9a-f]{2}){5}|[0-9a-f]{12})\b""").find(work)
        if (macMatch != null) {
            val hex = macMatch.groupValues[1].replace(":", "").replace("-", "").uppercase()
            mac = hex.chunked(2).joinToString(":")
            work = work.replace(macMatch.value, " ")
        }

        // 7. ID dịch vụ trước (id itv / id sakura / id newhome)
        var serviceId = ""
        val sidMatch = Regex("""(?i)\bid\s*(?:sakura|itv|nhật|nhat|japan|newhome)\s*[:\-]?\s*([A-Za-z0-9_\-]+)""").find(work)
        if (sidMatch != null) {
            serviceId = sidMatch.groupValues[1].trim()
            work = work.replace(sidMatch.value, " ")
        }

        // 8. ID chung (id: ...)
        var intlId = ""
        val iidMatch = Regex("""(?i)\bid\s*(?:quốc\s*tế|quoc\s*te|qt|stv)?\s*[:\-]?\s*([A-Za-z0-9_\-]+)""").find(work)
        if (iidMatch != null) {
            intlId = iidMatch.groupValues[1].trim()
            work = work.replace(iidMatch.value, " ")
        }

        // Quy tắc Newhome: nếu chỉ có 1 ID chung và không nhắc tới STV -> coi là ID Newhome, bỏ trống STV
        if (service == BoxServiceType.NEWHOME && serviceId.isBlank() && intlId.isNotBlank() && !low.contains("stv")) {
            serviceId = intlId
            intlId = ""
        }

        // 9. Email
        var email = ""
        val emMatch = Regex("""(?i)(?:email\s*[:\-]?\s*)?([A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,})""").find(work)
        if (emMatch != null) {
            email = emMatch.groupValues[1].trim()
            work = work.replace(emMatch.value, " ")
        }

        // 10. Hạn sử dụng (hỗ trợ "còn 9 ngày stv, 2 ngày itv" và "còn 314 ngày")
        var expiryDays = ""
        val expMatch = Regex("""(?i)\b(còn\s+\d+\s*ngày(?:\s+(?:stv|itv|sakura|newhome|quốc\s*tế|nhật))?(?:\s*[,;/]\s*(?:còn\s+)?\d+\s*ngày(?:\s+(?:stv|itv|sakura|newhome|quốc\s*tế|nhật))?)*)""").find(work)
        if (expMatch != null) {
            expiryDays = expMatch.groupValues[1].trim(' ', ',', ';', '-')
            work = work.replace(expMatch.value, " ")
        }

        // 11. Phòng / Tầng
        var room = ""
        val roomMatch = Regex("""(?i)\b((?:tầng|tang|phòng|phong)\s*[A-Za-z0-9]+|p\.?\s*\d+[A-Za-z]?)""").find(work)
        if (roomMatch != null) {
            room = roomMatch.groupValues[1].trim()
            work = work.replace(roomMatch.value, " ")
        }

        val address = work
            .replace(Regex("""\s*[-–—,;]+\s*"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', ',', ';', '-', '–', '—', '.')

        return ParsedActivationMessage(
            actionType = actionType,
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
