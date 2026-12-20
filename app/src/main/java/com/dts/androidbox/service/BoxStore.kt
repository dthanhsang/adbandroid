package com.dts.androidbox.service

import android.content.Context
import com.dts.androidbox.model.ADBMacro
import com.dts.androidbox.model.AndroidBox
import com.dts.androidbox.model.BoxBackupPayload
import com.dts.androidbox.model.BoxInstallation
import com.dts.androidbox.model.InstallationActionType
import com.dts.androidbox.model.InstallationHistoryEntry
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class BoxStore(context: Context) {

    private val prefs = context.getSharedPreferences("dts_box_store", Context.MODE_PRIVATE)
    private val gson = Gson()

    private val _boxes = MutableStateFlow(loadList<AndroidBox>("boxes"))
    val boxes: StateFlow<List<AndroidBox>> = _boxes.asStateFlow()

    private val _macros = MutableStateFlow(
        loadList<ADBMacro>("macros").ifEmpty { defaultMacros() }
    )
    val macros: StateFlow<List<ADBMacro>> = _macros.asStateFlow()

    private val _installations = MutableStateFlow(loadList<BoxInstallation>("installations"))
    val installations: StateFlow<List<BoxInstallation>> = _installations.asStateFlow()

    private val _history = MutableStateFlow(loadList<InstallationHistoryEntry>("history"))
    val history: StateFlow<List<InstallationHistoryEntry>> = _history.asStateFlow()

    private val _darkMode = MutableStateFlow(prefs.getBoolean("dark_mode", false))
    val darkMode: StateFlow<Boolean> = _darkMode.asStateFlow()

    fun setDarkMode(enabled: Boolean) {
        _darkMode.value = enabled
        prefs.edit().putBoolean("dark_mode", enabled).apply()
    }

    fun upsertBox(box: AndroidBox) {
        val current = _boxes.value.toMutableList()
        val idx = current.indexOfFirst {
            it.id == box.id ||
                (!box.macAddress.isNullOrBlank() && normalizeMac(it.macAddress.orEmpty()) == normalizeMac(box.macAddress)) ||
                (it.host == box.host && it.port == box.port &&
                    (it.macAddress.isNullOrBlank() || box.macAddress.isNullOrBlank() ||
                        normalizeMac(it.macAddress) == normalizeMac(box.macAddress)))
        }
        if (idx >= 0) {
            val prev = current[idx]
            current[idx] = box.copy(
                id = prev.id,
                nickname = if (prev.isCustomName && !box.isCustomName) prev.nickname else box.nickname,
                isCustomName = prev.isCustomName || box.isCustomName,
                macAddress = box.macAddress?.takeIf { it.isNotBlank() } ?: prev.macAddress,
                latitude = box.latitude ?: prev.latitude,
                longitude = box.longitude ?: prev.longitude,
                locationName = box.locationName ?: prev.locationName,
                isCompleted = box.isCompleted || prev.isCompleted,
                completedAt = box.completedAt ?: prev.completedAt,
                note = box.note?.takeIf { it.isNotBlank() } ?: prev.note,
                airDroidEmail = box.airDroidEmail?.takeIf { it.isNotBlank() } ?: prev.airDroidEmail
            )
        } else {
            current.add(0, box)
        }
        _boxes.value = current
        saveList("boxes", current)
    }

    fun deleteBox(id: String) {
        val updated = _boxes.value.filterNot { it.id == id }
        _boxes.value = updated
        saveList("boxes", updated)
    }

    fun addInstallation(item: BoxInstallation, updatedBy: String) {
        val clean = item.copy(
            macAddress = normalizeMac(item.macAddress),
            address = item.address.trim(),
            room = item.room?.trim()?.takeIf { it.isNotEmpty() },
            email = item.email?.trim()?.takeIf { it.isNotEmpty() },
            internationalId = item.internationalId?.trim()?.takeIf { it.isNotEmpty() },
            serviceId = item.serviceId?.trim()?.takeIf { it.isNotEmpty() },
            expiryDays = item.expiryDays?.trim()?.takeIf { it.isNotEmpty() },
            expiryAt = item.expiryAt ?: item.effectiveExpiryAt(),
            note = item.note?.trim()?.takeIf { it.isNotEmpty() },
            installedAt = System.currentTimeMillis()
        )
        val updated = listOf(clean) + _installations.value
        _installations.value = updated
        saveList("installations", updated)
        if (!clean.email.isNullOrBlank() && clean.macAddress.isNotBlank()) {
            saveMacAirDroidEmail(clean.macAddress, null, clean.email)
        }
        appendHistory(
            InstallationHistoryEntry(
                installationId = clean.id,
                actionType = clean.actionType,
                summary = "Lắp đặt mới • ${clean.service.label}",
                macAddress = clean.macAddress,
                service = clean.service,
                address = clean.address,
                room = clean.room,
                note = clean.note,
                updatedBy = updatedBy
            )
        )
    }

    fun updateInstallation(item: BoxInstallation, summary: String, updatedBy: String) {
        val clean = item.copy(
            macAddress = normalizeMac(item.macAddress),
            address = item.address.trim(),
            room = item.room?.trim()?.takeIf { it.isNotEmpty() },
            email = item.email?.trim()?.takeIf { it.isNotEmpty() },
            internationalId = item.internationalId?.trim()?.takeIf { it.isNotEmpty() },
            serviceId = item.serviceId?.trim()?.takeIf { it.isNotEmpty() },
            expiryDays = item.expiryDays?.trim()?.takeIf { it.isNotEmpty() },
            expiryAt = item.expiryAt ?: item.effectiveExpiryAt(),
            note = item.note?.trim()?.takeIf { it.isNotEmpty() },
            installedAt = System.currentTimeMillis()
        )
        val current = _installations.value.toMutableList()
        val idx = current.indexOfFirst { it.id == clean.id }
        if (idx >= 0) current[idx] = clean else current.add(0, clean)
        _installations.value = current
        saveList("installations", current)
        if (!clean.email.isNullOrBlank() && clean.macAddress.isNotBlank()) {
            saveMacAirDroidEmail(clean.macAddress, null, clean.email)
        }
        appendHistory(
            InstallationHistoryEntry(
                installationId = clean.id,
                actionType = clean.actionType,
                summary = summary,
                macAddress = clean.macAddress,
                oldMacAddress = clean.oldMacAddress,
                service = clean.service,
                previousService = clean.previousService,
                address = clean.address,
                room = clean.room,
                note = clean.note,
                updatedBy = updatedBy
            )
        )
    }

    fun deleteInstallation(id: String, updatedBy: String) {
        val target = _installations.value.firstOrNull { it.id == id }
        val updated = _installations.value.filterNot { it.id == id }
        _installations.value = updated
        saveList("installations", updated)
        if (target != null) {
            appendHistory(
                InstallationHistoryEntry(
                    installationId = target.id,
                    actionType = target.actionType,
                    summary = "Xoá bản lắp đặt",
                    macAddress = target.macAddress,
                    service = target.service,
                    address = target.address,
                    room = target.room,
                    note = target.note,
                    updatedBy = updatedBy
                )
            )
        }
    }

    /**
     * Gộp dữ liệu từ Cloud (tương thích 100% logic mergeFromCloud bên iOS):
     * giữ lại bản ghi mới hơn theo installedAt và hợp nhất toàn bộ nhật ký không bị mất.
     */
    fun mergeFromCloud(
        remoteInstallations: List<BoxInstallation>,
        remoteHistory: List<InstallationHistoryEntry>
    ) {
        val instMap = LinkedHashMap<String, BoxInstallation>()
        for (local in _installations.value) {
            instMap[local.id] = local
        }
        for (remote in remoteInstallations) {
            val existing = instMap[remote.id]
            if (existing == null || remote.installedAt >= existing.installedAt) {
                instMap[remote.id] = remote
            }
        }
        val mergedInst = instMap.values.sortedByDescending { it.installedAt }
        _installations.value = mergedInst
        saveList("installations", mergedInst)

        val histMap = LinkedHashMap<String, InstallationHistoryEntry>()
        for (h in _history.value) {
            histMap[h.id] = h
        }
        for (h in remoteHistory) {
            histMap[h.id] = h
        }
        val mergedHist = histMap.values.sortedByDescending { it.timestamp }
        _history.value = mergedHist
        saveList("history", mergedHist)
    }

    fun applyRemoteTeamData(
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ) = mergeFromCloud(installations, history)

    fun isDuplicateMac(mac: String, excludeId: String? = null): Boolean {
        val norm = normalizeMac(mac)
        if (norm.isEmpty()) return false
        return _installations.value.any {
            it.id != excludeId &&
                it.actionType != InstallationActionType.RETRIEVE &&
                normalizeMac(it.macAddress) == norm
        }
    }


    private val _macEmails = MutableStateFlow(loadMacEmailMap())
    val macEmails: StateFlow<Map<String, String>> = _macEmails.asStateFlow()

    fun getEmailForMac(mac: String?): String? {
        val norm = normalizeMac(mac.orEmpty())
        if (norm.isEmpty()) return null
        return _macEmails.value[norm]
            ?: _boxes.value.firstOrNull { normalizeMac(it.macAddress.orEmpty()) == norm }?.airDroidEmail?.takeIf { it.isNotBlank() }
            ?: _installations.value.firstOrNull { normalizeMac(it.macAddress) == norm && !it.email.isNullOrBlank() }?.email
    }

    fun saveMacAirDroidEmail(mac: String?, host: String?, email: String) {
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty()) return
        val normMac = normalizeMac(mac.orEmpty())
        if (normMac.isNotEmpty()) {
            val map = _macEmails.value.toMutableMap()
            map[normMac] = cleanEmail
            _macEmails.value = map
            prefs.edit().putString("mac_airdroid_emails", gson.toJson(map)).apply()
        }
        val updatedBoxes = _boxes.value.map { b ->
            val matchMac = normMac.isNotEmpty() && normalizeMac(b.macAddress.orEmpty()) == normMac
            val matchHost = !host.isNullOrBlank() && b.host == host
            if (matchMac || matchHost) {
                b.copy(
                    macAddress = b.macAddress?.takeIf { it.isNotBlank() } ?: normMac.takeIf { it.isNotEmpty() },
                    airDroidEmail = cleanEmail
                )
            } else b
        }
        _boxes.value = updatedBoxes
        saveList("boxes", updatedBoxes)
    }

    private fun loadMacEmailMap(): Map<String, String> {
        val raw = prefs.getString("mac_airdroid_emails", null) ?: return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(raw, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    fun normalizeMac(raw: String): String =
        raw.trim().uppercase().replace("-", ":")

    fun exportJson(): String {
        val payload = BoxBackupPayload(
            boxes = _boxes.value,
            macros = _macros.value,
            installations = _installations.value,
            installationHistory = _history.value
        )
        return gson.toJson(payload)
    }

    fun importJson(raw: String): Result<String> = runCatching {
        val payload = gson.fromJson(raw, BoxBackupPayload::class.java)
            ?: throw IllegalArgumentException("File JSON không hợp lệ.")
        _boxes.value = payload.boxes
        _macros.value = payload.macros.ifEmpty { defaultMacros() }
        _installations.value = payload.installations
        _history.value = payload.installationHistory
        saveList("boxes", _boxes.value)
        saveList("macros", _macros.value)
        saveList("installations", _installations.value)
        saveList("history", _history.value)
        "Đã khôi phục ${payload.boxes.size} box, ${payload.installations.size} bản lắp đặt."
    }

    private fun appendHistory(entry: InstallationHistoryEntry) {
        val updated = listOf(entry) + _history.value
        _history.value = updated
        saveList("history", updated)
    }

    private inline fun <reified T> loadList(key: String): List<T> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val type = TypeToken.getParameterized(List::class.java, T::class.java).type
            gson.fromJson<List<T>>(raw, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun <T> saveList(key: String, list: List<T>) {
        prefs.edit().putString(key, gson.toJson(list)).apply()
    }

    private fun defaultMacros(): List<ADBMacro> = listOf(
        ADBMacro(title = "Model", command = "getprop ro.product.model"),
        ADBMacro(title = "Android", command = "getprop ro.build.version.release"),
        ADBMacro(title = "Lấy MAC", command = "cat /sys/class/net/eth0/address 2>/dev/null || cat /sys/class/net/wlan0/address 2>/dev/null"),
        ADBMacro(title = "RAM", command = "free -m"),
        ADBMacro(title = "Mở Cài đặt", command = "am start -a android.settings.SETTINGS"),
        ADBMacro(title = "Reboot", command = "reboot")
    )
}
