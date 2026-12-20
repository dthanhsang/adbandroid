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
    val note: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    @JsonAdapter(IsoDateLongAdapter::class)
    val installedAt: Long = System.currentTimeMillis(),
    val photoUris: List<String>? = null
) {
    val hasLocation: Boolean get() = latitude != null && longitude != null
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
