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
        val idx = current.indexOfFirst { it.id == box.id || it.host == box.host }
        if (idx >= 0) current[idx] = box else current.add(0, box)
        _boxes.value = current
        saveList("boxes", current)
    }

    fun deleteBox(id: String) {
        val updated = _boxes.value.filterNot { it.id == id }
        _boxes.value = updated
        saveList("boxes", updated)
    }

    fun addInstallation(item: BoxInstallation, updatedBy: String) {
        val updated = listOf(item) + _installations.value
        _installations.value = updated
        saveList("installations", updated)
        appendHistory(
            InstallationHistoryEntry(
                installationId = item.id,
                actionType = item.actionType,
                summary = "Tạo mới bản lắp đặt (${item.service.label})",
                macAddress = item.macAddress,
                service = item.service,
                address = item.address,
                room = item.room,
                note = item.note,
                updatedBy = updatedBy
            )
        )
    }

    fun updateInstallation(item: BoxInstallation, summary: String, updatedBy: String) {
        val current = _installations.value.toMutableList()
        val idx = current.indexOfFirst { it.id == item.id }
        if (idx >= 0) current[idx] = item else current.add(0, item)
        _installations.value = current
        saveList("installations", current)
        appendHistory(
            InstallationHistoryEntry(
                installationId = item.id,
                actionType = item.actionType,
                summary = summary,
                macAddress = item.macAddress,
                oldMacAddress = item.oldMacAddress,
                service = item.service,
                previousService = item.previousService,
                address = item.address,
                room = item.room,
                note = item.note,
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

    fun applyRemoteTeamData(
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ) {
        _installations.value = installations.sortedByDescending { it.installedAt }
        _history.value = history.sortedByDescending { it.timestamp }
        saveList("installations", _installations.value)
        saveList("history", _history.value)
    }

    fun isDuplicateMac(mac: String, excludeId: String? = null): Boolean {
        val norm = normalizeMac(mac)
        if (norm.isEmpty()) return false
        return _installations.value.any {
            it.id != excludeId &&
                it.actionType != InstallationActionType.RETRIEVE &&
                normalizeMac(it.macAddress) == norm
        }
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
        ADBMacro(title = "Thông tin thiết bị", command = "getprop ro.product.model; getprop ro.build.version.release"),
        ADBMacro(title = "Địa chỉ MAC", command = "cat /sys/class/net/eth0/address 2>/dev/null || cat /sys/class/net/wlan0/address"),
        ADBMacro(title = "Đồng bộ giờ VN", command = "setprop persist.sys.timezone Asia/Ho_Chi_Minh"),
        ADBMacro(title = "Dung lượng trống", command = "df -h /data"),
        ADBMacro(title = "Khởi động lại Box", command = "reboot")
    )
}
