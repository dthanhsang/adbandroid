package com.dts.androidbox.service

import android.content.Context
import com.dts.androidbox.model.BoxInstallation
import com.dts.androidbox.model.InstallationHistoryEntry
import com.dts.androidbox.model.OwnedTeamInfo
import com.dts.androidbox.model.TeamMember
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

data class TeamRemotePayload(
    val teamName: String,
    val updatedAt: String,
    val installations: List<BoxInstallation>,
    val history: List<InstallationHistoryEntry>,
    val members: List<TeamMember> = emptyList(),
    val kickedUids: List<String> = emptyList(),
    val ownerUid: String = ""
)

/**
 * Đồng bộ dữ liệu nhóm (CHỈ riêng phần Lắp đặt & Nhật ký thay đổi) lên Firebase Cloud Firestore
 * REST API + Anonymous Auth ngầm — tương thích 100% với bản DTS iOS (cùng project dts-1f1a8).
 */
class FirebaseTeamSync(private val context: Context) {

    private companion object {
        const val PREFS = "dts_firebase_sync"
        const val DEFAULT_PROJECT_ID = "dts-1f1a8"
        const val DEFAULT_API_KEY = "AIzaSyA6HAx3mMKxITcGDHeUo7eBj_IbukeE2gs"
        const val KEY_DISPLAY_NAME = "display_name"
        const val KEY_TEAM_CODE = "team_code"
        const val KEY_TEAM_NAME = "team_name"
        const val KEY_IS_OWNER = "is_owner"
        const val KEY_ADMIN_PIN = "admin_pin"
        const val KEY_OWNED_TEAMS = "owned_teams"
        const val KEY_UID = "uid"
        const val KEY_ID_TOKEN = "id_token"
        const val KEY_PENDING = "pending_sync"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val projectId = DEFAULT_PROJECT_ID
    private val webApiKey = DEFAULT_API_KEY

    private val _displayName = MutableStateFlow(prefs.getString(KEY_DISPLAY_NAME, "Kỹ thuật viên") ?: "Kỹ thuật viên")
    val displayName: StateFlow<String> = _displayName.asStateFlow()

    private val _teamCode = MutableStateFlow(prefs.getString(KEY_TEAM_CODE, "") ?: "")
    val teamCode: StateFlow<String> = _teamCode.asStateFlow()

    private val _teamName = MutableStateFlow(prefs.getString(KEY_TEAM_NAME, "") ?: "")
    val teamName: StateFlow<String> = _teamName.asStateFlow()

    private val _isOwner = MutableStateFlow(prefs.getBoolean(KEY_IS_OWNER, false))
    val isOwner: StateFlow<Boolean> = _isOwner.asStateFlow()

    private val _adminPin = MutableStateFlow(prefs.getString(KEY_ADMIN_PIN, "") ?: "")
    val adminPin: StateFlow<String> = _adminPin.asStateFlow()

    private val _ownedTeams = MutableStateFlow(loadOwnedTeams())
    val ownedTeams: StateFlow<List<OwnedTeamInfo>> = _ownedTeams.asStateFlow()

    private val _members = MutableStateFlow<List<TeamMember>>(emptyList())
    val members: StateFlow<List<TeamMember>> = _members.asStateFlow()

    private var kickedUids: List<String> = emptyList()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _lastSyncText = MutableStateFlow("Chưa đồng bộ Cloud")
    val lastSyncText: StateFlow<String> = _lastSyncText.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _pendingQueueCount = MutableStateFlow(prefs.getInt("pending_count", 0))
    val pendingQueueCount: StateFlow<Int> = _pendingQueueCount.asStateFlow()

    private val _unseenRemoteCount = MutableStateFlow(0)
    val unseenRemoteCount: StateFlow<Int> = _unseenRemoteCount.asStateFlow()

    private var uid: String = prefs.getString(KEY_UID, "") ?: ""
    private var idToken: String = prefs.getString(KEY_ID_TOKEN, "") ?: ""
    private var hasPendingSync: Boolean = prefs.getBoolean(KEY_PENDING, false)
    private var lastRemoteSignature: String = ""
    private var pollJob: Job? = null

    val hasActiveTeam: Boolean get() = _teamCode.value.isNotBlank()
    val currentUid: String get() = uid

    fun setDisplayName(name: String) {
        val clean = name.trim().ifEmpty { "Kỹ thuật viên" }
        _displayName.value = clean
        prefs.edit().putString(KEY_DISPLAY_NAME, clean).apply()
    }

    private fun generate6Digits(): String = Random.nextInt(100000, 1000000).toString()

    private fun nowIso(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    private fun loadOwnedTeams(): List<OwnedTeamInfo> {
        val raw = prefs.getString(KEY_OWNED_TEAMS, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<OwnedTeamInfo>>() {}.type
            gson.fromJson<List<OwnedTeamInfo>>(raw, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun saveOwnedTeams(list: List<OwnedTeamInfo>) {
        _ownedTeams.value = list
        prefs.edit().putString(KEY_OWNED_TEAMS, gson.toJson(list)).apply()
    }

    private suspend fun ensureAnonymousAuth(): String = withContext(Dispatchers.IO) {
        if (idToken.isNotBlank() && uid.isNotBlank()) return@withContext idToken
        val url = "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$webApiKey"
        val res = httpJson("POST", url, """{"returnSecureToken":true}""")
        val obj = JsonParser.parseString(res).asJsonObject
        idToken = obj.get("idToken").asString
        uid = obj.get("localId").asString
        prefs.edit().putString(KEY_ID_TOKEN, idToken).putString(KEY_UID, uid).apply()
        idToken
    }

    private fun teamDocUrl(code: String): String =
        "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/teams/$code"

    suspend fun createTeam(
        teamName: String,
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ): Result<OwnedTeamInfo> = withContext(Dispatchers.IO) {
        runCatching {
            _isSyncing.value = true
            _lastError.value = null
            ensureAnonymousAuth()
            val code = generate6Digits()
            val pin = generate6Digits()
            val cleanName = teamName.trim().ifEmpty { "Nhóm $code" }
            val info = OwnedTeamInfo(code, cleanName, pin)

            val ownerMember = TeamMember(uid = uid, displayName = _displayName.value, isOwner = true)
            _members.value = listOf(ownerMember)
            kickedUids = emptyList()
            val payloadOk = pushSnapshotInternal(code, cleanName, pin, installations, history, true)
            if (!payloadOk) throw IllegalStateException("Không ghi được nhóm lên Cloud")

            val updatedOwned = listOf(info) + _ownedTeams.value.filterNot { it.code == code }
            saveOwnedTeams(updatedOwned)
            activateTeam(code, cleanName, true, pin)
            _lastSyncText.value = "Đã tạo nhóm $code"
            info
        }.onFailure {
            _lastError.value = it.message ?: "Lỗi tạo nhóm"
        }.also {
            _isSyncing.value = false
        }
    }

    suspend fun joinTeam(codeInput: String): Result<TeamRemotePayload> = withContext(Dispatchers.IO) {
        runCatching {
            if (_teamCode.value.isNotBlank()) {
                throw IllegalStateException("Bạn đang ở trong nhóm ${_teamCode.value}. Hãy rời nhóm trước khi vào nhóm khác.")
            }
            val code = codeInput.trim()
            if (code.length != 6 || !code.all { it.isDigit() }) {
                throw IllegalStateException("Mã nhóm phải gồm đúng 6 chữ số.")
            }
            _isSyncing.value = true
            _lastError.value = null
            ensureAnonymousAuth()
            val payload = pullTeamInternal(code)
                ?: throw IllegalStateException("Không tìm thấy nhóm $code trên Firebase.")
            if (payload.kickedUids.contains(uid)) {
                throw IllegalStateException("Bạn đã bị trưởng nhóm mời ra khỏi nhóm $code.")
            }
            val amOwner = payload.ownerUid.isNotBlank() && payload.ownerUid == uid
            val updatedMembers = payload.members.filterNot { it.uid == uid } +
                TeamMember(uid = uid, displayName = _displayName.value, isOwner = amOwner)
            _members.value = updatedMembers.sortedByDescending { it.isOwner }
            kickedUids = payload.kickedUids
            activateTeam(code, payload.teamName, amOwner, "")
            pushSnapshotInternal(code, payload.teamName, "", payload.installations, payload.history, amOwner)
            lastRemoteSignature = "${payload.updatedAt}|${payload.installations.size}|${payload.history.size}|${_members.value.size}|${kickedUids.size}"
            _lastSyncText.value = "Đã vào nhóm $code"
            payload.copy(members = _members.value)
        }.onFailure {
            _lastError.value = it.message ?: "Lỗi vào nhóm"
        }.also {
            _isSyncing.value = false
        }
    }

    fun switchToOwnedTeam(info: OwnedTeamInfo) {
        activateTeam(info.code, info.name, true, info.adminPin)
        lastRemoteSignature = ""
    }

    fun leaveTeam() {
        stopAutoPolling()
        _teamCode.value = ""
        _teamName.value = ""
        _isOwner.value = false
        _adminPin.value = ""
        _members.value = emptyList()
        kickedUids = emptyList()
        lastRemoteSignature = ""
        prefs.edit()
            .remove(KEY_TEAM_CODE)
            .remove(KEY_TEAM_NAME)
            .remove(KEY_IS_OWNER)
            .remove(KEY_ADMIN_PIN)
            .apply()
        _lastSyncText.value = "Đã rời nhóm"
    }

    private fun activateTeam(code: String, name: String, owner: Boolean, pin: String) {
        _teamCode.value = code
        _teamName.value = name
        _isOwner.value = owner
        _adminPin.value = pin
        prefs.edit()
            .putString(KEY_TEAM_CODE, code)
            .putString(KEY_TEAM_NAME, name)
            .putBoolean(KEY_IS_OWNER, owner)
            .putString(KEY_ADMIN_PIN, pin)
            .apply()
    }

    suspend fun pushChanges(
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ): Boolean = withContext(Dispatchers.IO) {
        val code = _teamCode.value
        if (code.isBlank()) return@withContext false
        runCatching {
            _isSyncing.value = true
            val ok = pushSnapshotInternal(code, _teamName.value, _adminPin.value, installations, history, _isOwner.value)
            hasPendingSync = !ok
            _pendingQueueCount.value = if (ok) 0 else (_pendingQueueCount.value + 1)
            prefs.edit().putBoolean(KEY_PENDING, hasPendingSync).putInt("pending_count", _pendingQueueCount.value).apply()
            if (ok) {
                val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                _lastSyncText.value = "Đã đồng bộ lúc $time"
                _lastError.value = null
            }
            ok
        }.getOrElse {
            hasPendingSync = true
            _pendingQueueCount.value = _pendingQueueCount.value + 1
            prefs.edit().putBoolean(KEY_PENDING, true).putInt("pending_count", _pendingQueueCount.value).apply()
            _lastError.value = it.message
            false
        }.also {
            _isSyncing.value = false
        }
    }

    suspend fun pullIfChanged(): TeamRemotePayload? = withContext(Dispatchers.IO) {
        val code = _teamCode.value
        if (code.isBlank()) return@withContext null
        runCatching {
            val payload = pullTeamInternal(code) ?: return@withContext null
            if (uid.isNotBlank() && payload.kickedUids.contains(uid)) {
                leaveTeam()
                _lastError.value = "Bạn đã bị trưởng nhóm mời ra khỏi nhóm."
                return@withContext null
            }
            val sig = "${payload.updatedAt}|${payload.installations.size}|${payload.history.size}|${payload.members.hashCode()}|${payload.kickedUids.hashCode()}"
            if (sig == lastRemoteSignature) return@withContext null
            lastRemoteSignature = sig
            if (payload.members.isNotEmpty()) {
                _members.value = payload.members.sortedByDescending { it.isOwner }
            }
            kickedUids = payload.kickedUids
            val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            _lastSyncText.value = "Cập nhật từ nhóm $time"
            _lastError.value = null
            payload
        }.getOrNull()
    }

    fun startAutoPolling(scope: CoroutineScope, onRemoteUpdate: (TeamRemotePayload) -> Unit) {
        stopAutoPolling()
        pollJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (_teamCode.value.isNotBlank() && !_isSyncing.value) {
                    val updated = pullIfChanged()
                    if (updated != null) {
                        withContext(Dispatchers.Main) { onRemoteUpdate(updated) }
                    }
                }
                delay(2000L) // Đồng bộ gần real-time (2 giây/lần)
            }
        }
    }

    fun stopAutoPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private suspend fun pushSnapshotInternal(
        code: String,
        name: String,
        pin: String,
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>,
        includeAdminFields: Boolean
    ): Boolean {
        val token = ensureAnonymousAuth()
        val updatedAt = nowIso()
        val nowMs = System.currentTimeMillis()
        if (uid.isNotBlank()) {
            val others = _members.value.filterNot { it.uid == uid }
            val selfEntry = _members.value.firstOrNull { it.uid == uid }
                ?.copy(displayName = _displayName.value, lastActiveAt = nowMs)
                ?: TeamMember(uid = uid, displayName = _displayName.value, isOwner = includeAdminFields, lastActiveAt = nowMs)
            _members.value = (others + selfEntry).sortedByDescending { it.isOwner }
        }
        val fields = JsonObject().apply {
            add("teamCode", strField(code))
            add("teamName", strField(name.ifBlank { "Nhóm $code" }))
            if (includeAdminFields && pin.isNotBlank()) {
                add("adminPin", strField(pin))
                add("ownerUid", strField(uid))
            }
            add("updatedAt", strField(updatedAt))
            add("updatedBy", strField(_displayName.value))
            add("boxCount", strField(installations.size.toString()))
            add("historyCount", strField(history.size.toString()))
            add("installationsJson", strField(gson.toJson(installations)))
            add("historyJson", strField(gson.toJson(history)))
            add("membersJson", strField(gson.toJson(_members.value)))
            add("kickedUidsJson", strField(gson.toJson(kickedUids)))
        }
        val body = JsonObject().apply { add("fields", fields) }
        val url = teamDocUrl(code)
        httpJson("PATCH", url, body.toString(), token)
        lastRemoteSignature = "$updatedAt|${installations.size}|${history.size}"
        return true
    }

    private suspend fun pullTeamInternal(code: String): TeamRemotePayload? {
        val token = ensureAnonymousAuth()
        val res = httpJson("GET", teamDocUrl(code), null, token)
        val obj = JsonParser.parseString(res).asJsonObject
        val fields = obj.getAsJsonObject("fields") ?: return null
        val tName = getStrField(fields, "teamName") ?: "Nhóm $code"
        val updatedAt = getStrField(fields, "updatedAt") ?: ""
        val instRaw = getStrField(fields, "installationsJson") ?: "[]"
        val histRaw = getStrField(fields, "historyJson") ?: "[]"

        val membersRaw = getStrField(fields, "membersJson") ?: "[]"
        val kickedRaw = getStrField(fields, "kickedUidsJson") ?: "[]"
        val ownerUid = getStrField(fields, "ownerUid") ?: ""

        val instType = object : TypeToken<List<BoxInstallation>>() {}.type
        val histType = object : TypeToken<List<InstallationHistoryEntry>>() {}.type
        val memType = object : TypeToken<List<TeamMember>>() {}.type
        val strListType = object : TypeToken<List<String>>() {}.type
        val installations = runCatching { gson.fromJson<List<BoxInstallation>>(instRaw, instType) }.getOrNull().orEmpty()
        val history = runCatching { gson.fromJson<List<InstallationHistoryEntry>>(histRaw, histType) }.getOrNull().orEmpty()
        val members = runCatching { gson.fromJson<List<TeamMember>>(membersRaw, memType) }.getOrNull().orEmpty()
        val kicked = runCatching { gson.fromJson<List<String>>(kickedRaw, strListType) }.getOrNull().orEmpty()
        return TeamRemotePayload(tName, updatedAt, installations, history, members, kicked, ownerUid)
    }

    private fun strField(value: String): JsonObject = JsonObject().apply {
        addProperty("stringValue", value)
    }

    private fun getStrField(fields: JsonObject, key: String): String? =
        fields.getAsJsonObject(key)?.get("stringValue")?.takeIf { !it.isJsonNull }?.asString

    private fun httpJson(method: String, urlStr: String, body: String?, bearer: String? = null): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            if (!bearer.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearer")
            }
            if (body != null) {
                doOutput = true
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            if (code == 401) {
                idToken = ""
                prefs.edit().remove(KEY_ID_TOKEN).apply()
            }
            throw IllegalStateException("Firebase HTTP $code")
        }
        return text
    }

    suspend fun kickMember(
        member: TeamMember,
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val code = _teamCode.value
            if (code.isBlank()) throw IllegalStateException("Chưa tham gia nhóm.")
            if (!_isOwner.value) throw IllegalStateException("Chỉ Trưởng nhóm mới có quyền kích thành viên.")
            if (member.uid == uid || member.isOwner) throw IllegalStateException("Không thể kích Trưởng nhóm.")
            _isSyncing.value = true
            _members.value = _members.value.filterNot { it.uid == member.uid }
            kickedUids = (kickedUids + member.uid).distinct()
            val ok = pushSnapshotInternal(code, _teamName.value, _adminPin.value, installations, history, true)
            if (!ok) throw IllegalStateException("Không cập nhật được danh sách thành viên.")
            "Đã mời ${member.displayName} ra khỏi nhóm."
        }.onFailure {
            _lastError.value = it.message
        }.also {
            _isSyncing.value = false
        }
    }

    fun clearUnseenRemote() {
        _unseenRemoteCount.value = 0
    }

    fun markUnseenRemote() {
        _unseenRemoteCount.value = _unseenRemoteCount.value + 1
    }

    fun deleteOwnedTeam(code: String) {
        val updated = _ownedTeams.value.filterNot { it.code == code }
        saveOwnedTeams(updated)
    }

    fun formatLastActive(ts: Long): String {
        val diffSec = ((System.currentTimeMillis() - ts) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 120 -> "Online • Vừa xong"
            diffSec < 3600 -> "${diffSec / 60} phút trước"
            diffSec < 86400 -> "${diffSec / 3600} giờ trước"
            else -> "${diffSec / 86400} ngày trước"
        }
    }

    suspend fun transferOwnership(
        target: TeamMember,
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val code = _teamCode.value
            if (code.isBlank() || !_isOwner.value) throw IllegalStateException("Chỉ Trưởng nhóm mới chuyển quyền được.")
            _isSyncing.value = true
            _members.value = _members.value.map {
                it.copy(isOwner = (it.uid == target.uid))
            }.sortedByDescending { it.isOwner }
            _isOwner.value = false
            prefs.edit().putBoolean(KEY_IS_OWNER, false).apply()
            val token = ensureAnonymousAuth()
            val fields = JsonObject().apply {
                add("ownerUid", strField(target.uid))
                add("membersJson", strField(gson.toJson(_members.value)))
                add("updatedAt", strField(nowIso()))
            }
            val body = JsonObject().apply { add("fields", fields) }
            httpJson("PATCH", teamDocUrl(code) + "?updateMask.fieldPaths=ownerUid&updateMask.fieldPaths=membersJson&updateMask.fieldPaths=updatedAt", body.toString(), token)
            "Đã chuyển quyền Trưởng nhóm cho ${target.displayName}."
        }.onFailure {
            _lastError.value = it.message
        }.also {
            _isSyncing.value = false
        }
    }

    suspend fun rotateTeamCode(
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val oldCode = _teamCode.value
            if (oldCode.isBlank() || !_isOwner.value) throw IllegalStateException("Chỉ Trưởng nhóm mới đổi được mã mời.")
            _isSyncing.value = true
            val newCode = generate6Digits()
            val ok = pushSnapshotInternal(newCode, _teamName.value, _adminPin.value, installations, history, true)
            if (!ok) throw IllegalStateException("Không tạo được mã nhóm mới.")
            val updatedOwned = _ownedTeams.value.map {
                if (it.code == oldCode) it.copy(code = newCode) else it
            }
            saveOwnedTeams(updatedOwned)
            activateTeam(newCode, _teamName.value, true, _adminPin.value)
            _lastSyncText.value = "Đã đổi sang mã $newCode"
            "Đã đổi mã mời nhóm: $oldCode → $newCode"
        }.onFailure {
            _lastError.value = it.message
        }.also {
            _isSyncing.value = false
        }
    }
}
