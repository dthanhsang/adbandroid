package com.dts.androidbox.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.dts.androidbox.model.BoxInstallation
import com.dts.androidbox.model.InstallationActionType
import com.dts.androidbox.model.InstallationHistoryEntry
import com.dts.androidbox.model.OwnedTeamInfo
import com.dts.androidbox.model.TeamMember
import com.google.gson.Gson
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
import java.net.URLEncoder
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
 *
 * Đã sửa toàn bộ lỗi tương thích:
 * - Date fields dùng ISO-8601 (tương thích Swift Codable .iso8601 & số epoch millis cũ).
 * - Đọc/ghi đầy đủ trường `capNhatLuc`, `nguoiCapNhat`, `soBoxDangChay`, `soBoxDaThuHoi`, `tongNhatKy`.
 * - Tự động làm mới token Anonymous Auth khi HTTP 401 (hết hạn sau 1 giờ) và retry lại.
 * - Trích xuất thông báo lỗi thật từ JSON `error.message` của Firebase thay vì chỉ báo HTTP code.
 * - Dùng `updateMask.fieldPaths` khi Thành viên push để KHÔNG ghi đè mất `ownerUid`/`adminPin`.
 * - Ghi song song subcollection `boxes` và `history` dễ đọc trên Firebase Console (giống iOS).
 */
class FirebaseTeamSync(private val context: Context) {

    private companion object {
        const val PREFS = "dts_firebase_sync"
        const val DEFAULT_PROJECT_ID = "dts-1f1a8"
        const val DEFAULT_API_KEY = "AIzaSyA2DJDjJaYBNc1FOTZjjUD9Y__V-juIFnc"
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

    private val _lastSyncText = MutableStateFlow(
        if ((prefs.getString(KEY_TEAM_CODE, "") ?: "").isBlank()) "Chưa tham gia nhóm" else "Sẵn sàng đồng bộ Cloud"
    )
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
    val effectiveProjectId: String get() = projectId

    fun isOnline(): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    fun setDisplayName(name: String) {
        val clean = name.trim().ifEmpty { "Kỹ thuật viên" }
        _displayName.value = clean
        prefs.edit().putString(KEY_DISPLAY_NAME, clean).apply()
    }

    private fun generate6Digits(): String = Random.nextInt(100000, 1000000).toString()

    private fun nowIso(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    private fun nowReadable(): String {
        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        return sdf.format(Date())
    }

    private fun nowShortClock(): String {
        val sdf = SimpleDateFormat("HH:mm dd/MM", Locale.getDefault())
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

    private fun clearToken() {
        idToken = ""
        prefs.edit().remove(KEY_ID_TOKEN).apply()
    }

    private suspend fun ensureAnonymousAuth(forceRefresh: Boolean = false): String = withContext(Dispatchers.IO) {
        if (!forceRefresh && idToken.isNotBlank() && uid.isNotBlank()) return@withContext idToken
        val url = "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$webApiKey"
        val res = httpJsonRaw("POST", url, """{"returnSecureToken":true}""", bearer = null)
        val obj = JsonParser.parseString(res).asJsonObject
        val newToken = obj.get("idToken")?.asString
            ?: throw IllegalStateException("Không nhận được idToken từ Firebase Auth.")
        val newUid = obj.get("localId")?.asString
            ?: throw IllegalStateException("Không nhận được UID từ Firebase Auth.")
        idToken = newToken
        uid = newUid
        prefs.edit().putString(KEY_ID_TOKEN, idToken).putString(KEY_UID, uid).apply()
        idToken
    }

    /**
     * Thực thi HTTP request kèm Bearer token; tự động làm mới token ẩn danh & thử lại 1 lần nếu HTTP 401.
     */
    private suspend fun httpJsonAuth(method: String, urlStr: String, body: String?): String = withContext(Dispatchers.IO) {
        var token = ensureAnonymousAuth(forceRefresh = false)
        try {
            httpJsonRaw(method, urlStr, body, token)
        } catch (e: HttpStatusException) {
            if (e.code == 401) {
                clearToken()
                token = ensureAnonymousAuth(forceRefresh = true)
                httpJsonRaw(method, urlStr, body, token)
            } else {
                throw e
            }
        }
    }

    private fun firestoreBaseUrl(code: String): String =
        "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/teams/${code.trim()}"

    private fun teamDocUrl(code: String): String = firestoreBaseUrl(code)

    suspend fun createTeam(
        teamName: String,
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ): Result<OwnedTeamInfo> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isOnline()) {
                throw IllegalStateException("Không có kết nối mạng. Vui lòng bật Wi-Fi hoặc 4G/5G.")
            }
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

            pushSnapshotInternal(
                code = code,
                name = cleanName,
                pin = pin,
                installations = installations,
                history = history,
                createNew = true,
                isOwnerPush = true
            )

            val updatedOwned = listOf(info) + _ownedTeams.value.filterNot { it.code == code }
            saveOwnedTeams(updatedOwned)
            activateTeam(code, cleanName, true, pin)
            clearPendingSync()
            _lastSyncText.value = "Đã tạo nhóm $code • ${nowShortClock()}"
            info
        }.onFailure {
            _lastError.value = it.message ?: "Lỗi tạo nhóm Firebase."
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
            if (!isOnline()) {
                throw IllegalStateException("Không có kết nối mạng. Vui lòng bật Wi-Fi hoặc 4G/5G.")
            }
            _isSyncing.value = true
            _lastError.value = null
            ensureAnonymousAuth()

            val payload = pullTeamInternal(code)
                ?: throw IllegalStateException("Không tìm thấy nhóm có mã $code trên Firebase.")
            if (payload.kickedUids.contains(uid)) {
                throw IllegalStateException("Bạn đã bị trưởng nhóm mời ra khỏi nhóm $code.")
            }

            val amOwner = (payload.ownerUid.isNotBlank() && payload.ownerUid == uid) ||
                _ownedTeams.value.any { it.code == code }
            val updatedMembers = payload.members.filterNot { it.uid == uid } +
                TeamMember(uid = uid, displayName = _displayName.value, isOwner = amOwner)
            _members.value = updatedMembers.sortedByDescending { it.isOwner }
            kickedUids = payload.kickedUids
            activateTeam(code, payload.teamName, amOwner, if (amOwner) _adminPin.value else "")

            lastRemoteSignature = buildSignature(payload)
            clearPendingSync()
            _lastSyncText.value = "Đã vào nhóm & đồng bộ lúc ${nowShortClock()}"
            payload.copy(members = _members.value)
        }.onFailure {
            _lastError.value = it.message ?: "Lỗi tham gia nhóm."
        }.also {
            _isSyncing.value = false
        }
    }

    /**
     * Đồng bộ hai chiều đầy đủ: Kéo dữ liệu mới nhất từ Cloud -> gộp an toàn (qua onMerge) -> đẩy bản đã gộp lên lại Cloud.
     */
    suspend fun syncNow(
        getLocalInstallations: () -> List<BoxInstallation>,
        getLocalHistory: () -> List<InstallationHistoryEntry>,
        onMergeRemote: suspend (TeamRemotePayload) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val code = _teamCode.value
        if (code.isBlank()) return@withContext Result.failure(IllegalStateException("Chưa tham gia hoặc tạo nhóm."))
        if (!isOnline()) {
            markPendingSync()
            return@withContext Result.failure(
                IllegalStateException("Đang offline — dữ liệu đã lưu trên máy và sẽ tự đồng bộ khi có mạng.")
            )
        }
        if (_isSyncing.value) return@withContext Result.failure(IllegalStateException("Đang đồng bộ…"))

        runCatching {
            _isSyncing.value = true
            _lastError.value = null

            val remote = pullTeamInternal(code)
            if (remote != null) {
                if (uid.isNotBlank() && remote.kickedUids.contains(uid)) {
                    leaveTeam()
                    throw IllegalStateException("Bạn đã bị trưởng nhóm mời ra khỏi nhóm.")
                }
                if (remote.teamName.isNotBlank()) {
                    _teamName.value = remote.teamName
                    prefs.edit().putString(KEY_TEAM_NAME, remote.teamName).apply()
                }
                val newOwner = (remote.ownerUid.isNotBlank() && remote.ownerUid == uid) || _isOwner.value
                _isOwner.value = newOwner
                prefs.edit().putBoolean(KEY_IS_OWNER, newOwner).apply()
                if (remote.members.isNotEmpty()) {
                    _members.value = remote.members.sortedByDescending { it.isOwner }
                }
                kickedUids = remote.kickedUids
                onMergeRemote(remote)
            }

            val mergedInst = getLocalInstallations()
            val mergedHist = getLocalHistory()
            pushSnapshotInternal(
                code = code,
                name = _teamName.value,
                pin = _adminPin.value,
                installations = mergedInst,
                history = mergedHist,
                createNew = false,
                isOwnerPush = _isOwner.value
            )
            clearPendingSync()
            _lastSyncText.value = "Đã đồng bộ Cloud lúc ${nowShortClock()}"
            "Đã đồng bộ ${mergedInst.size} box & ${mergedHist.size} nhật ký lên nhóm $code."
        }.onFailure {
            markPendingSync()
            _lastError.value = it.message ?: "Lỗi đồng bộ Firebase."
        }.also {
            _isSyncing.value = false
        }
    }

    fun switchToOwnedTeam(info: OwnedTeamInfo) {
        activateTeam(info.code, info.name, true, info.adminPin)
        lastRemoteSignature = ""
        _lastError.value = null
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
        clearPendingSync()
        prefs.edit()
            .remove(KEY_TEAM_CODE)
            .remove(KEY_TEAM_NAME)
            .remove(KEY_IS_OWNER)
            .remove(KEY_ADMIN_PIN)
            .apply()
        _lastSyncText.value = "Chưa tham gia nhóm"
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

    private fun markPendingSync() {
        hasPendingSync = true
        _pendingQueueCount.value = _pendingQueueCount.value + 1
        prefs.edit()
            .putBoolean(KEY_PENDING, true)
            .putInt("pending_count", _pendingQueueCount.value)
            .apply()
    }

    private fun clearPendingSync() {
        hasPendingSync = false
        _pendingQueueCount.value = 0
        prefs.edit()
            .putBoolean(KEY_PENDING, false)
            .putInt("pending_count", 0)
            .apply()
    }

    suspend fun pushChanges(
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ): Boolean = withContext(Dispatchers.IO) {
        val code = _teamCode.value
        if (code.isBlank()) return@withContext false
        if (!isOnline()) {
            markPendingSync()
            _lastError.value = "Đang offline — thay đổi đã xếp hàng chờ đồng bộ."
            return@withContext false
        }
        runCatching {
            _isSyncing.value = true
            pushSnapshotInternal(
                code = code,
                name = _teamName.value,
                pin = _adminPin.value,
                installations = installations,
                history = history,
                createNew = false,
                isOwnerPush = _isOwner.value
            )
            clearPendingSync()
            _lastSyncText.value = "Đã đồng bộ Cloud lúc ${nowShortClock()}"
            _lastError.value = null
            true
        }.getOrElse {
            markPendingSync()
            _lastError.value = it.message ?: "Không đẩy được dữ liệu lên Firebase."
            false
        }.also {
            _isSyncing.value = false
        }
    }

    suspend fun pullIfChanged(): TeamRemotePayload? = withContext(Dispatchers.IO) {
        val code = _teamCode.value
        if (code.isBlank() || !isOnline()) return@withContext null
        runCatching {
            val payload = pullTeamInternal(code) ?: return@withContext null
            if (uid.isNotBlank() && payload.kickedUids.contains(uid)) {
                leaveTeam()
                _lastError.value = "Bạn đã bị trưởng nhóm mời ra khỏi nhóm."
                return@withContext null
            }
            val sig = buildSignature(payload)
            if (sig == lastRemoteSignature) return@withContext null
            lastRemoteSignature = sig
            if (payload.teamName.isNotBlank()) {
                _teamName.value = payload.teamName
                prefs.edit().putString(KEY_TEAM_NAME, payload.teamName).apply()
            }
            val newOwner = (payload.ownerUid.isNotBlank() && payload.ownerUid == uid) || _isOwner.value
            _isOwner.value = newOwner
            prefs.edit().putBoolean(KEY_IS_OWNER, newOwner).apply()
            if (payload.members.isNotEmpty()) {
                _members.value = payload.members.sortedByDescending { it.isOwner }
            }
            kickedUids = payload.kickedUids
            _lastSyncText.value = "Tự cập nhật lúc ${nowShortClock()}"
            _lastError.value = null
            payload
        }.onFailure {
            // Chỉ ghi nhận lỗi nhẹ khi không phải lỗi tạm thời do mất mạng
            val msg = it.message ?: return@onFailure
            if (msg.contains("Firebase") || msg.contains("PERMISSION_DENIED") || msg.contains("HTTP 403")) {
                _lastError.value = msg
            }
        }.getOrNull()
    }

    private fun buildSignature(payload: TeamRemotePayload): String =
        "${payload.updatedAt}|${payload.installations.size}|${payload.history.size}|${payload.members.size}|${payload.kickedUids.size}"

    fun startAutoPolling(
        scope: CoroutineScope,
        onRemoteUpdate: (TeamRemotePayload) -> Unit,
        getLocalInstallations: () -> List<BoxInstallation>,
        getLocalHistory: () -> List<InstallationHistoryEntry>
    ) {
        stopAutoPolling()
        pollJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (_teamCode.value.isNotBlank() && isOnline() && !_isSyncing.value) {
                    if (hasPendingSync) {
                        pushChanges(getLocalInstallations(), getLocalHistory())
                    } else {
                        val updated = pullIfChanged()
                        if (updated != null) {
                            withContext(Dispatchers.Main) { onRemoteUpdate(updated) }
                        }
                    }
                }
                delay(2500L)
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
        createNew: Boolean,
        isOwnerPush: Boolean
    ) {
        val nowMs = System.currentTimeMillis()
        val updatedIso = nowIso()
        val readableTime = nowReadable()

        if (uid.isNotBlank()) {
            val others = _members.value.filterNot { it.uid == uid }
            val existing = _members.value.firstOrNull { it.uid == uid }
            val me = TeamMember(
                uid = uid,
                displayName = _displayName.value,
                isOwner = isOwnerPush,
                joinedAt = existing?.joinedAt ?: nowMs,
                lastActiveAt = nowMs
            )
            _members.value = (others + me).sortedByDescending { it.isOwner }
        }

        val activeCount = installations.count { it.actionType != InstallationActionType.RETRIEVE }
        val retrievedCount = installations.count { it.actionType == InstallationActionType.RETRIEVE }

        val fields = JsonObject().apply {
            add("teamName", strField(name.ifBlank { "Nhóm $code" }))
            add("teamCode", strField(code))
            add("soBoxDangChay", intField(activeCount))
            add("soBoxDaThuHoi", intField(retrievedCount))
            add("tongNhatKy", intField(history.size))
            add("capNhatLuc", strField(readableTime))
            add("nguoiCapNhat", strField(_displayName.value))
            add("updatedAt", strField(updatedIso))
            add("updatedBy", strField(_displayName.value))
            add("installationsJson", strField(gson.toJson(installations)))
            add("historyJson", strField(gson.toJson(history)))
            add("membersJson", strField(gson.toJson(_members.value)))
            add("kickedUidsJson", strField(gson.toJson(kickedUids)))
            if (isOwnerPush && uid.isNotBlank()) {
                add("ownerUid", strField(uid))
                add("ownerName", strField(_displayName.value))
            }
            if (createNew && pin.isNotBlank()) {
                add("adminPin", strField(pin))
            }
        }

        val body = JsonObject().apply { add("fields", fields) }
        val maskPaths = fields.keySet().joinToString("&") {
            "updateMask.fieldPaths=${URLEncoder.encode(it, "UTF-8")}"
        }
        val url = if (createNew) teamDocUrl(code) else "${teamDocUrl(code)}?$maskPaths"

        httpJsonAuth("PATCH", url, body.toString())

        // Ghi song song subcollection `boxes` và `history` dạng document riêng dễ nhìn trên Firebase Console (giống iOS)
        mirrorReadableDocuments(code, installations, history)

        lastRemoteSignature = "$readableTime|${installations.size}|${history.size}|${_members.value.size}|${kickedUids.size}"
    }

    private suspend fun mirrorReadableDocuments(
        code: String,
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ) {
        val base = firestoreBaseUrl(code)
        val df = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

        for (item in installations.take(100)) {
            runCatching {
                val fields = JsonObject().apply {
                    add("mac", strField(item.macAddress))
                    add("macCu", strField(item.oldMacAddress.orEmpty()))
                    add("dichVu", strField(item.service.label))
                    add("dichVuCu", strField(item.previousService?.label.orEmpty()))
                    add("trangThai", strField(if (item.actionType == InstallationActionType.RETRIEVE) "Đã thu hồi" else "Đang hoạt động"))
                    add("loaiTacVu", strField(item.actionType.label))
                    add("diaChi", strField(item.address))
                    add("phong", strField(item.room.orEmpty()))
                    add("email", strField(item.email.orEmpty()))
                    add("ghiChu", strField(item.note.orEmpty()))
                    add("thoiGian", strField(df.format(Date(item.installedAt))))
                }
                val body = JsonObject().apply { add("fields", fields) }
                httpJsonAuth("PATCH", "$base/boxes/${item.id}", body.toString())
            }
        }

        for (h in history.take(40)) {
            runCatching {
                val fields = JsonObject().apply {
                    add("thoiGian", strField(df.format(Date(h.timestamp))))
                    add("loaiTacVu", strField(h.actionType.label))
                    add("chiTiet", strField(h.summary))
                    add("mac", strField(h.macAddress))
                    add("macCu", strField(h.oldMacAddress.orEmpty()))
                    add("dichVu", strField(h.service.label))
                    add("dichVuCu", strField(h.previousService?.label.orEmpty()))
                    add("diaChi", strField(h.address))
                    add("phong", strField(h.room.orEmpty()))
                    add("ghiChu", strField(h.note.orEmpty()))
                    add("nguoiThaoTac", strField(h.updatedBy ?: _displayName.value))
                }
                val body = JsonObject().apply { add("fields", fields) }
                httpJsonAuth("PATCH", "$base/history/${h.id}", body.toString())
            }
        }
    }

    private suspend fun pullTeamInternal(code: String): TeamRemotePayload? {
        val res = try {
            httpJsonAuth("GET", teamDocUrl(code), null)
        } catch (e: HttpStatusException) {
            if (e.code == 404) return null
            throw e
        }
        val obj = JsonParser.parseString(res).asJsonObject
        val fields = obj.getAsJsonObject("fields") ?: return null
        val tName = getStrField(fields, "teamName") ?: "Nhóm $code"
        val updatedAt = getStrField(fields, "capNhatLuc")?.takeIf { it.isNotBlank() }
            ?: getStrField(fields, "updatedAt").orEmpty()
        val instRaw = getStrField(fields, "installationsJson") ?: "[]"
        val histRaw = getStrField(fields, "historyJson") ?: "[]"
        val membersRaw = getStrField(fields, "membersJson") ?: "[]"
        val kickedRaw = getStrField(fields, "kickedUidsJson") ?: "[]"
        val ownerUid = getStrField(fields, "ownerUid").orEmpty()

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

    private fun intField(value: Int): JsonObject = JsonObject().apply {
        addProperty("integerValue", value.toString())
    }

    private fun getStrField(fields: JsonObject, key: String): String? =
        fields.getAsJsonObject(key)?.get("stringValue")?.takeIf { !it.isJsonNull }?.asString

    private class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

    private fun extractApiError(rawBody: String): String? = runCatching {
        val obj = JsonParser.parseString(rawBody).asJsonObject
        val err = obj.getAsJsonObject("error") ?: return null
        err.get("message")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun httpJsonRaw(method: String, urlStr: String, body: String?, bearer: String?): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            if (!bearer.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearer")
            }
            if (body != null) {
                doOutput = true
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val detail = extractApiError(text) ?: "Lỗi kết nối Firebase (HTTP $code)"
                throw HttpStatusException(code, detail)
            }
            text
        } finally {
            conn.disconnect()
        }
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
            pushSnapshotInternal(
                code = code,
                name = _teamName.value,
                pin = _adminPin.value,
                installations = installations,
                history = history,
                createNew = false,
                isOwnerPush = true
            )
            "Đã mời ${member.displayName} ra khỏi nhóm."
        }.onFailure {
            _lastError.value = it.message
        }.also {
            _isSyncing.value = false
        }
    }


    private var accountEmailKey: String = ""

    fun setAccountEmail(email: String?) {
        val clean = email?.trim()?.lowercase().orEmpty()
        accountEmailKey = if (clean.isNotBlank()) {
            clean.replace(Regex("[^a-z0-9]"), "_")
        } else ""
        if (!hasActiveTeam && accountEmailKey.isNotBlank()) {
            _lastSyncText.value = "Sẵn sàng đồng bộ tài khoản cá nhân"
        }
    }

    private fun personalDocUrl(): String =
        "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/users/$accountEmailKey"

    /**
     * Đồng bộ dữ liệu cá nhân lên Firestore (`users/<emailKey>`) khi người dùng dùng 1 mình (chưa tham gia Team).
     */
    suspend fun pushPersonalSnapshot(
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ): Boolean = withContext(Dispatchers.IO) {
        if (accountEmailKey.isBlank() || !isOnline()) return@withContext false
        runCatching {
            _isSyncing.value = true
            val fields = JsonObject().apply {
                add("emailKey", strField(accountEmailKey))
                add("updatedAt", strField(nowIso()))
                add("capNhatLuc", strField(nowReadable()))
                add("nguoiCapNhat", strField(_displayName.value))
                add("soBoxDangChay", intField(installations.count { it.actionType != InstallationActionType.RETRIEVE }))
                add("soBoxDaThuHoi", intField(installations.count { it.actionType == InstallationActionType.RETRIEVE }))
                add("tongNhatKy", intField(history.size))
                add("installationsJson", strField(gson.toJson(installations)))
                add("historyJson", strField(gson.toJson(history)))
            }
            val body = JsonObject().apply { add("fields", fields) }.toString()
            httpJsonAuth("PATCH", personalDocUrl(), body)
            _lastSyncText.value = "Đã lưu cá nhân lúc ${nowShortClock()}"
            _lastError.value = null
            true
        }.getOrElse { e ->
            _lastError.value = e.message
            false
        }.also {
            _isSyncing.value = false
        }
    }

    suspend fun pullPersonalSnapshot(): Pair<List<BoxInstallation>, List<InstallationHistoryEntry>>? =
        withContext(Dispatchers.IO) {
            if (accountEmailKey.isBlank() || !isOnline()) return@withContext null
            runCatching {
                val raw = httpJsonAuth("GET", personalDocUrl(), null)
                val obj = JsonParser.parseString(raw).asJsonObject
                val fields = obj.getAsJsonObject("fields") ?: return@withContext null
                val instJson = getStrField(fields, "installationsJson").orEmpty()
                val histJson = getStrField(fields, "historyJson").orEmpty()
                val instType = object : TypeToken<List<BoxInstallation>>() {}.type
                val histType = object : TypeToken<List<InstallationHistoryEntry>>() {}.type
                val insts: List<BoxInstallation> = if (instJson.isNotBlank()) gson.fromJson(instJson, instType) else emptyList()
                val hists: List<InstallationHistoryEntry> = if (histJson.isNotBlank()) gson.fromJson(histJson, histType) else emptyList()
                insts to hists
            }.getOrNull()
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

    fun formatLastActive(ts: Long?): String {
        if (ts == null || ts <= 0L) return "Đã tham gia"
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

            val fields = JsonObject().apply {
                add("ownerUid", strField(target.uid))
                add("ownerName", strField(target.displayName))
                add("membersJson", strField(gson.toJson(_members.value)))
                add("capNhatLuc", strField(nowReadable()))
                add("updatedAt", strField(nowIso()))
            }
            val body = JsonObject().apply { add("fields", fields) }
            val url = teamDocUrl(code) +
                "?updateMask.fieldPaths=ownerUid&updateMask.fieldPaths=ownerName" +
                "&updateMask.fieldPaths=membersJson&updateMask.fieldPaths=capNhatLuc&updateMask.fieldPaths=updatedAt"
            httpJsonAuth("PATCH", url, body.toString())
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
            pushSnapshotInternal(
                code = newCode,
                name = _teamName.value,
                pin = _adminPin.value,
                installations = installations,
                history = history,
                createNew = true,
                isOwnerPush = true
            )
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
