package com.dts.androidbox.service

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class WarehouseStatus(val label: String) {
    IN_STOCK("Trong kho"),
    CARRIED("Mang đi"),
    INSTALLED("Đã lắp"),
    FAULTY("Lỗi / BH")
}

data class WarehouseBox(
    val id: String = UUID.randomUUID().toString(),
    val mac: String,
    val model: String = "TX3 Mini 2/16",
    val source: String = "",
    val status: WarehouseStatus = WarehouseStatus.IN_STOCK,
    val note: String = "",
    val importedAt: Long = System.currentTimeMillis()
) {
    fun formattedTime(): String {
        val df = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
        return df.format(Date(importedAt))
    }
}

data class WarehouseCounts(
    val total: Int,
    val inStock: Int,
    val carried: Int,
    val installed: Int,
    val faulty: Int
)

fun normalizeWarehouseMac(raw: String): String {
    val clean = raw.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.uppercase()
    return if (clean.length == 12) clean.chunked(2).joinToString(":") else raw.trim().uppercase()
}

class WarehouseStore(context: Context) {
    private val prefs = context.getSharedPreferences("dts_warehouse_v1", Context.MODE_PRIVATE)
    val boxes = mutableStateListOf<WarehouseBox>()

    init {
        load()
    }

    fun counts(): WarehouseCounts = WarehouseCounts(
        total = boxes.size,
        inStock = boxes.count { it.status == WarehouseStatus.IN_STOCK },
        carried = boxes.count { it.status == WarehouseStatus.CARRIED },
        installed = boxes.count { it.status == WarehouseStatus.INSTALLED },
        faulty = boxes.count { it.status == WarehouseStatus.FAULTY }
    )

    fun findByMac(rawMac: String): WarehouseBox? {
        val norm = normalizeWarehouseMac(rawMac)
        if (norm.isBlank()) return null
        return boxes.firstOrNull { normalizeWarehouseMac(it.mac) == norm }
    }

    fun importBox(rawMac: String, model: String = "TX3 Mini 2/16", source: String = "", note: String = ""): Pair<Boolean, String> {
        val mac = normalizeWarehouseMac(rawMac)
        if (mac.length < 11) return false to "Địa chỉ MAC chưa hợp lệ"
        val existing = findByMac(mac)
        if (existing != null) {
            return false to "MAC $mac đã có trong kho (${existing.status.label})"
        }
        boxes.add(
            0,
            WarehouseBox(
                mac = mac,
                model = model.trim().ifBlank { "TX3 Mini 2/16" },
                source = source.trim().ifBlank { "Nhập mới" },
                status = WarehouseStatus.IN_STOCK,
                note = note.trim()
            )
        )
        save()
        return true to "Đã nhập kho (+1): $mac"
    }

    /**
     * Bulk stock-in without requiring MAC addresses (up to 200 boxes per batch).
     */
    fun importBulkWithoutMac(
        quantity: Int,
        model: String = "TX3 Mini 2/16",
        source: String = "",
        note: String = ""
    ): Pair<Boolean, String> {
        val qty = quantity.coerceIn(1, 200)
        if (quantity < 1) return false to "Số lượng phải lớn hơn 0"
        val cleanModel = model.trim().ifBlank { "TX3 Mini 2/16" }
        val cleanSource = source.trim().ifBlank { "Nhập lô" }
        val cleanNote = note.trim()
        val now = System.currentTimeMillis()
        val batchTag = SimpleDateFormat("ddMM-HHmm", Locale.getDefault()).format(Date(now))
        for (i in 1..qty) {
            val code = "CHUA-MAC-$batchTag-${i.toString().padStart(2, '0')}"
            boxes.add(
                0,
                WarehouseBox(
                    mac = code,
                    model = cleanModel,
                    source = cleanSource,
                    status = WarehouseStatus.IN_STOCK,
                    note = cleanNote,
                    importedAt = now
                )
            )
        }
        save()
        return true to "Đã nhập lô (+$qty box): $cleanModel"
    }

    fun isPlaceholderMac(mac: String): Boolean = mac.startsWith("CHUA-MAC-", ignoreCase = true)

    fun assignMacToBox(id: String, rawMac: String): Pair<Boolean, String> {
        val mac = normalizeWarehouseMac(rawMac)
        if (mac.length < 11) return false to "Địa chỉ MAC chưa hợp lệ"
        val dup = boxes.firstOrNull { it.id != id && !isPlaceholderMac(it.mac) && normalizeWarehouseMac(it.mac) == mac }
        if (dup != null) return false to "MAC $mac đã có trong kho (${dup.status.label})"
        val idx = boxes.indexOfFirst { it.id == id }
        if (idx < 0) return false to "Không tìm thấy box trong kho"
        boxes[idx] = boxes[idx].copy(mac = mac)
        save()
        return true to "Đã gắn MAC: $mac"
    }

    fun setStatus(id: String, status: WarehouseStatus, note: String? = null) {
        val idx = boxes.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val cur = boxes[idx]
            boxes[idx] = cur.copy(
                status = status,
                note = note ?: cur.note
            )
            save()
        }
    }

    /**
     * Automatically deducts a matching box from IN_STOCK or CARRIED -> INSTALLED when a NEW_INSTALL is saved.
     * Returns true if a box was deducted.
     */
    private fun canonicalOcrMac(raw: String): String =
        normalizeWarehouseMac(raw)
            .filter { it.isLetterOrDigit() }
            .map { ch ->
                when (ch) {
                    'O' -> '0'
                    'I', 'L' -> '1'
                    'Z' -> '2'
                    'S' -> '5'
                    'G' -> '6'
                    'B' -> '8'
                    else -> ch
                }
            }.joinToString("")

    fun markInstalledIfInWarehouse(rawMac: String, locationNote: String = ""): Boolean {
        val norm = normalizeWarehouseMac(rawMac)
        if (norm.isBlank()) return false
        // 1. Exact normalized MAC match among IN_STOCK or CARRIED boxes
        var idx = boxes.indexOfFirst {
            (it.status == WarehouseStatus.IN_STOCK || it.status == WarehouseStatus.CARRIED) &&
                !isPlaceholderMac(it.mac) &&
                normalizeWarehouseMac(it.mac) == norm
        }
        // 2. Safe OCR-lookalike fallback (e.g. 8 vs B, 0 vs O) ONLY if 1 unique candidate matches
        if (idx < 0) {
            val targetCanon = canonicalOcrMac(norm)
            if (targetCanon.length == 12) {
                val matches = boxes.indices.filter { i ->
                    val b = boxes[i]
                    (b.status == WarehouseStatus.IN_STOCK || b.status == WarehouseStatus.CARRIED) &&
                        !isPlaceholderMac(b.mac) &&
                        canonicalOcrMac(b.mac) == targetCanon
                }
                if (matches.size == 1) {
                    idx = matches.first()
                }
            }
        }
        if (idx >= 0) {
            val cur = boxes[idx]
            boxes[idx] = cur.copy(
                status = WarehouseStatus.INSTALLED,
                note = locationNote.trim().ifBlank { cur.note }
            )
            save()
            return true
        }
        return false
    }

    fun recallToStock(rawMac: String, note: String = "Thu hồi về kho"): Boolean {
        val norm = normalizeWarehouseMac(rawMac)
        if (norm.isBlank()) return false
        val idx = boxes.indexOfFirst { normalizeWarehouseMac(it.mac) == norm }
        if (idx >= 0) {
            boxes[idx] = boxes[idx].copy(status = WarehouseStatus.IN_STOCK, note = note)
            save()
            return true
        }
        return false
    }

    fun deleteBox(id: String) {
        boxes.removeAll { it.id == id }
        save()
    }

    private fun save() {
        val arr = JSONArray()
        boxes.forEach { b ->
            arr.put(
                JSONObject().apply {
                    put("id", b.id)
                    put("mac", b.mac)
                    put("model", b.model)
                    put("source", b.source)
                    put("status", b.status.name)
                    put("note", b.note)
                    put("importedAt", b.importedAt)
                }
            )
        }
        prefs.edit().putString("boxes_json", arr.toString()).apply()
    }

    private fun load() {
        boxes.clear()
        val raw = prefs.getString("boxes_json", null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val statusName = o.optString("status", WarehouseStatus.IN_STOCK.name)
                val st = WarehouseStatus.entries.firstOrNull { it.name == statusName } ?: WarehouseStatus.IN_STOCK
                boxes.add(
                    WarehouseBox(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        mac = o.optString("mac", ""),
                        model = o.optString("model", "TX3 Mini 2/16"),
                        source = o.optString("source", ""),
                        status = st,
                        note = o.optString("note", ""),
                        importedAt = o.optLong("importedAt", System.currentTimeMillis())
                    )
                )
            }
        }
    }
}

data class DtsAccount(
    val name: String,
    val email: String
)

class DtsAuthStore(context: Context) {
    private val firebaseApiKey = "AIzaSyA2DJDjJaYBNc1FOTZjjUD9Y__V-juIFnc"
    private val prefs = context.getSharedPreferences("dts_auth_v1", Context.MODE_PRIVATE)

    var isLoggedIn by mutableStateOf(prefs.getBoolean("logged_in", false))
        private set
    var currentUser by mutableStateOf(loadCurrentUser())
        private set
    var lastOtpCode by mutableStateOf("")
        private set

    private fun sha256(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun loadAccountsJson(): JSONObject {
        val raw = prefs.getString("accounts_json", null) ?: "{}"
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun saveAccountsJson(obj: JSONObject) {
        prefs.edit().putString("accounts_json", obj.toString()).apply()
    }

    private fun loadCurrentUser(): DtsAccount? {
        val email = prefs.getString("current_email", null) ?: return null
        val name = prefs.getString("current_name", null) ?: email.substringBefore("@")
        return DtsAccount(name = name, email = email)
    }

    fun register(name: String, email: String, password: String): Pair<Boolean, String> {
        val cleanEmail = email.trim().lowercase()
        val cleanName = name.trim().ifBlank { cleanEmail.substringBefore("@") }
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            return false to "Email chưa hợp lệ"
        }
        if (password.length < 6) {
            return false to "Mật khẩu cần tối thiểu 6 ký tự"
        }
        val accounts = loadAccountsJson()
        if (accounts.has(cleanEmail)) {
            return false to "Email này đã được đăng ký"
        }
        accounts.put(
            cleanEmail,
            JSONObject().apply {
                put("name", cleanName)
                put("hash", sha256(password))
            }
        )
        saveAccountsJson(accounts)
        setLoggedIn(DtsAccount(cleanName, cleanEmail))
        return true to "Đăng ký thành công"
    }

    fun login(email: String, password: String): Pair<Boolean, String> {
        val cleanEmail = email.trim().lowercase()
        if (!cleanEmail.contains("@")) return false to "Email chưa hợp lệ"
        val accounts = loadAccountsJson()
        if (!accounts.has(cleanEmail)) {
            return false to "Chưa có tài khoản cho email này. Hãy tạo tài khoản mới."
        }
        val obj = accounts.getJSONObject(cleanEmail)
        if (obj.optString("hash") != sha256(password)) {
            return false to "Mật khẩu không đúng"
        }
        val name = obj.optString("name", cleanEmail.substringBefore("@"))
        setLoggedIn(DtsAccount(name, cleanEmail))
        return true to "Đăng nhập thành công"
    }

    fun loginQuickEmail(name: String, email: String) {
        val cleanEmail = email.trim().lowercase().ifBlank { "user@dts.local" }
        val cleanName = name.trim().ifBlank { "Kỹ thuật viên" }
        setLoggedIn(DtsAccount(cleanName, cleanEmail))
    }

    fun requestResetOtp(email: String): Pair<Boolean, String> {
        val cleanEmail = email.trim().lowercase()
        if (!cleanEmail.contains("@")) return false to "Vui lòng nhập email hợp lệ"
        val code = (100000 + (System.currentTimeMillis() % 899999)).toString().take(6)
        lastOtpCode = code
        return true to code
    }

    fun verifyResetOtp(entered: String): Boolean =
        lastOtpCode.isNotBlank() && entered.trim() == lastOtpCode

    fun resetPassword(email: String, newPassword: String): Pair<Boolean, String> {
        val cleanEmail = email.trim().lowercase()
        if (newPassword.length < 6) return false to "Mật khẩu mới cần tối thiểu 6 ký tự"
        val accounts = loadAccountsJson()
        val existingName = if (accounts.has(cleanEmail)) {
            accounts.getJSONObject(cleanEmail).optString("name", cleanEmail.substringBefore("@"))
        } else cleanEmail.substringBefore("@")
        accounts.put(
            cleanEmail,
            JSONObject().apply {
                put("name", existingName)
                put("hash", sha256(newPassword))
            }
        )
        saveAccountsJson(accounts)
        lastOtpCode = ""
        return true to "Đổi mật khẩu thành công"
    }

    fun logout() {
        isLoggedIn = false
        currentUser = null
        prefs.edit()
            .putBoolean("logged_in", false)
            .remove("current_email")
            .remove("current_name")
            .apply()
    }

    private fun setLoggedIn(user: DtsAccount) {
        currentUser = user
        isLoggedIn = true
        prefs.edit()
            .putBoolean("logged_in", true)
            .putString("current_email", user.email)
            .putString("current_name", user.name)
            .apply()
    }

    private fun mapAuthError(code: String): String = when {
        code.contains("EMAIL_EXISTS") -> "Email này đã được đăng ký"
        code.contains("INVALID_EMAIL") -> "Email chưa đúng định dạng"
        code.contains("WEAK_PASSWORD") -> "Mật khẩu cần tối thiểu 6 ký tự"
        code.contains("EMAIL_NOT_FOUND") || code.contains("INVALID_PASSWORD") || code.contains("INVALID_LOGIN_CREDENTIALS") ->
            "Email hoặc mật khẩu không đúng"
        code.contains("TOO_MANY_ATTEMPTS") -> "Thử quá nhiều lần, vui lòng đợi vài phút"
        code.contains("OPERATION_NOT_ALLOWED") -> "Chưa bật đăng nhập Email/Mật khẩu trong hệ thống"
        else -> "Không thể kết nối ($code)"
    }

    private suspend fun postIdentity(endpoint: String, body: JSONObject): Pair<Boolean, JSONObject> =
        withContext(Dispatchers.IO) {
            val url = URL("https://identitytoolkit.googleapis.com/v1/$endpoint?key=$firebaseApiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 12000
                readTimeout = 12000
            }
            try {
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
                (code in 200..299) to json
            } catch (e: Exception) {
                false to JSONObject().put("error", JSONObject().put("message", e.message ?: "NETWORK_ERROR"))
            } finally {
                conn.disconnect()
            }
        }

    suspend fun registerRemote(name: String, email: String, password: String): Pair<Boolean, String> {
        val cleanEmail = email.trim().lowercase()
        val cleanName = name.trim().ifBlank { cleanEmail.substringBefore("@") }
        val payload = JSONObject()
            .put("email", cleanEmail)
            .put("password", password)
            .put("returnSecureToken", true)
        val (ok, res) = postIdentity("accounts:signUp", payload)
        if (!ok) {
            val err = res.optJSONObject("error")?.optString("message") ?: "ERROR"
            return false to mapAuthError(err)
        }
        val idToken = res.optString("idToken")
        if (idToken.isNotBlank() && cleanName.isNotBlank()) {
            runCatching {
                postIdentity("accounts:update", JSONObject().put("idToken", idToken).put("displayName", cleanName))
            }
        }
        prefs.edit().putString("id_token", idToken).putString("refresh_token", res.optString("refreshToken")).apply()
        setLoggedIn(DtsAccount(cleanName, cleanEmail))
        return true to "Đăng ký thành công"
    }

    suspend fun loginRemote(email: String, password: String): Pair<Boolean, String> {
        val cleanEmail = email.trim().lowercase()
        val payload = JSONObject()
            .put("email", cleanEmail)
            .put("password", password)
            .put("returnSecureToken", true)
        val (ok, res) = postIdentity("accounts:signInWithPassword", payload)
        if (!ok) {
            val err = res.optJSONObject("error")?.optString("message") ?: "ERROR"
            return false to mapAuthError(err)
        }
        val displayName = res.optString("displayName").ifBlank { cleanEmail.substringBefore("@") }
        prefs.edit()
            .putString("id_token", res.optString("idToken"))
            .putString("refresh_token", res.optString("refreshToken"))
            .apply()
        setLoggedIn(DtsAccount(displayName, cleanEmail))
        return true to "Đăng nhập thành công"
    }

    suspend fun sendPasswordResetEmail(email: String): Pair<Boolean, String> {
        val cleanEmail = email.trim().lowercase()
        if (!cleanEmail.contains("@")) return false to "Vui lòng nhập email hợp lệ"
        val payload = JSONObject()
            .put("requestType", "PASSWORD_RESET")
            .put("email", cleanEmail)
        val (ok, res) = postIdentity("accounts:sendOobCode", payload)
        if (!ok) {
            val err = res.optJSONObject("error")?.optString("message") ?: "ERROR"
            return false to mapAuthError(err)
        }
        return true to "Đã gửi email khôi phục mật khẩu tới $cleanEmail. Hãy kiểm tra hộp thư (kể cả thư rác)."
    }

    suspend fun signInWithGoogleIdToken(googleIdToken: String): Pair<Boolean, String> {
        if (googleIdToken.isBlank()) return false to "Không lấy được mã xác thực Google"
        val payload = JSONObject()
            .put("postBody", "id_token=$googleIdToken&providerId=google.com")
            .put("requestUri", "http://localhost")
            .put("returnIdpCredential", true)
            .put("returnSecureToken", true)
        val (ok, res) = postIdentity("accounts:signInWithIdp", payload)
        if (!ok) {
            val err = res.optJSONObject("error")?.optString("message") ?: "ERROR"
            return false to mapAuthError(err)
        }
        val email = res.optString("email").trim().lowercase()
        val displayName = res.optString("displayName")
            .ifBlank { res.optString("fullName") }
            .ifBlank { email.substringBefore("@") }
        prefs.edit()
            .putString("id_token", res.optString("idToken"))
            .putString("refresh_token", res.optString("refreshToken"))
            .apply()
        setLoggedIn(DtsAccount(displayName, email))
        return true to "Đăng nhập Google thành công"
    }

    suspend fun changePassword(currentPassword: String, newPassword: String): Pair<Boolean, String> {
        val email = currentUser?.email?.trim()?.lowercase().orEmpty()
        if (email.isBlank()) return false to "Chưa xác định được email tài khoản"
        if (currentPassword.isBlank()) return false to "Vui lòng nhập mật khẩu hiện tại"
        if (newPassword.length < 6) return false to "Mật khẩu mới cần tối thiểu 6 ký tự"
        if (newPassword == currentPassword) return false to "Mật khẩu mới phải khác mật khẩu hiện tại"

        // Re-authenticate with old password to verify & get a fresh idToken
        val verifyPayload = JSONObject()
            .put("email", email)
            .put("password", currentPassword)
            .put("returnSecureToken", true)
        val (verifyOk, verifyRes) = postIdentity("accounts:signInWithPassword", verifyPayload)
        if (!verifyOk) {
            val err = verifyRes.optJSONObject("error")?.optString("message") ?: "INVALID_PASSWORD"
            return if (err.contains("INVALID_PASSWORD") || err.contains("INVALID_LOGIN_CREDENTIALS")) {
                false to "Mật khẩu hiện tại không đúng"
            } else {
                false to mapAuthError(err)
            }
        }
        val freshToken = verifyRes.optString("idToken")
        if (freshToken.isBlank()) return false to "Không xác thực được phiên đăng nhập"

        val updatePayload = JSONObject()
            .put("idToken", freshToken)
            .put("password", newPassword)
            .put("returnSecureToken", true)
        val (updOk, updRes) = postIdentity("accounts:update", updatePayload)
        if (!updOk) {
            val err = updRes.optJSONObject("error")?.optString("message") ?: "ERROR"
            return false to mapAuthError(err)
        }
        prefs.edit()
            .putString("id_token", updRes.optString("idToken", freshToken))
            .putString("refresh_token", updRes.optString("refreshToken"))
            .apply()
        return true to "Đổi mật khẩu thành công"
    }
}
