package com.dts.androidbox.service

import android.util.Xml
import kotlinx.coroutines.delay
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AirDroidFlowState {
    IDLE,
    RUNNING,
    WAITING_EMAIL_VERIFY,
    DONE,
    ERROR
}

data class UiNodeInfo(
    val text: String,
    val contentDesc: String,
    val resourceId: String,
    val className: String,
    val pkg: String,
    val clickable: Boolean,
    val password: Boolean,
    val centerX: Int,
    val centerY: Int
) {
    val labelLower: String
        get() = "$text $contentDesc".trim().lowercase()
}

/**
 * Tự động hoá AirDroid (com.sand.airdroid - giao diện tiếng Anh) qua ADB + uiautomator dump.
 * Bản v2.5:
 * - Chờ màn hình splash AirDroid tải xong (poll tối đa 15s đến khi có text hoặc EditText thật).
 * - Chặn tuyệt đối lỗi substring "Me" dính "0_resource_name_obfuscated" (dùng exact match cho từ ngắn).
 * - Khoá đúng package com.sand.airdroid (nếu lỡ nhảy sang com.android.vending/CH Play sẽ tự quay lại).
 * - Ghi log đầy đủ timestamp + % từng bước + màn hình đang hiển thị.
 */
class AirDroidAutomator(
    private val runShell: suspend (String) -> Result<String>
) {
    companion object {
        const val PACKAGE_NAME = "com.sand.airdroid"
        private const val DUMP_PATH = "/sdcard/dts_airdroid_ui.xml"
        private val BOUNDS_REGEX = Regex("""\[(\d+),(\d+)\]\[(\d+),(\d+)\]""")

        private val STANDARD_PERMISSIONS = listOf(
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.POST_NOTIFICATIONS"
        )
    }

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private fun logStep(pct: Int, msg: String, onLog: (String) -> Unit) {
        onLog("[${timeFmt.format(Date())}] [${pct}%] $msg")
    }

    private fun summarizeVisibleScreen(nodes: List<UiNodeInfo>): String {
        val texts = nodes.mapNotNull { n ->
            n.text.trim().takeIf { it.isNotEmpty() }
                ?: n.contentDesc.trim().takeIf { it.isNotEmpty() }
        }.distinct().take(12)
        val pkgs = nodes.map { it.pkg }.filter { it.isNotBlank() }.distinct().take(3)
        return "pkg=${pkgs.joinToString(",")} | nodes=${nodes.size} | visible=[${texts.joinToString(" / ")}]"
    }

    private fun hasVisibleContent(nodes: List<UiNodeInfo>): Boolean {
        if (nodes.any { it.className.contains("EditText", ignoreCase = true) }) return true
        val visibleCount = nodes.count { it.text.trim().isNotEmpty() || it.contentDesc.trim().isNotEmpty() }
        return visibleCount >= 1
    }

    private fun escapeInputText(raw: String): String {
        val sb = StringBuilder()
        for (ch in raw) {
            when (ch) {
                ' ' -> sb.append("%s")
                '\\', '"', '\'', '`', '$', '&', '|', ';', '<', '>', '(', ')', '{', '}', '[', ']', '*', '?', '!', '~', '#' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private suspend fun dumpUiNodes(pct: Int, onLog: (String) -> Unit): List<UiNodeInfo> {
        val res = runShell("uiautomator dump $DUMP_PATH 2>&1 && cat $DUMP_PATH")
        if (res.isFailure) {
            logStep(pct, "LỖI uiautomator dump: ${res.exceptionOrNull()?.message}", onLog)
            return emptyList()
        }
        val out = res.getOrDefault("")
        val xmlStart = out.indexOf("<?xml")
        val hierarchyStart = out.indexOf("<hierarchy")
        val start = when {
            xmlStart >= 0 -> xmlStart
            hierarchyStart >= 0 -> hierarchyStart
            else -> {
                val preview = out.trim().replace("\n", " ").take(160)
                logStep(pct, "CẢNH BÁO dump không có XML: $preview", onLog)
                return emptyList()
            }
        }
        return parseUiXml(out.substring(start))
    }

    private fun parseUiXml(xml: String): List<UiNodeInfo> {
        val list = mutableListOf<UiNodeInfo>()
        runCatching {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(xml))
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "node") {
                    val bounds = parser.getAttributeValue(null, "bounds").orEmpty()
                    val m = BOUNDS_REGEX.find(bounds)
                    if (m != null) {
                        val x1 = m.groupValues[1].toIntOrNull() ?: 0
                        val y1 = m.groupValues[2].toIntOrNull() ?: 0
                        val x2 = m.groupValues[3].toIntOrNull() ?: 0
                        val y2 = m.groupValues[4].toIntOrNull() ?: 0
                        if (x2 > x1 && y2 > y1) {
                            list.add(
                                UiNodeInfo(
                                    text = parser.getAttributeValue(null, "text").orEmpty(),
                                    contentDesc = parser.getAttributeValue(null, "content-desc").orEmpty(),
                                    resourceId = parser.getAttributeValue(null, "resource-id").orEmpty(),
                                    className = parser.getAttributeValue(null, "class").orEmpty(),
                                    pkg = parser.getAttributeValue(null, "package").orEmpty(),
                                    clickable = parser.getAttributeValue(null, "clickable") == "true",
                                    password = parser.getAttributeValue(null, "password") == "true",
                                    centerX = (x1 + x2) / 2,
                                    centerY = (y1 + y2) / 2
                                )
                            )
                        }
                    }
                }
                event = parser.next()
            }
        }
        return list
    }

    private suspend fun tap(node: UiNodeInfo, pct: Int, reason: String, onLog: (String) -> Unit) {
        val label = node.text.ifBlank { node.contentDesc.ifBlank { node.resourceId.substringAfterLast("/") } }
        val r = runShell("input tap ${node.centerX} ${node.centerY}")
        if (r.isSuccess) {
            logStep(pct, "TAP ($reason): \"$label\" @(${node.centerX},${node.centerY})", onLog)
        } else {
            logStep(pct, "LỖI TAP ($reason): ${r.exceptionOrNull()?.message}", onLog)
        }
    }

    private suspend fun clearAndType(node: UiNodeInfo, value: String, isSecret: Boolean, pct: Int, label: String, onLog: (String) -> Unit) {
        tap(node, pct, "focus $label", onLog)
        delay(220)
        runShell("input keyevent 123")
        delay(80)
        val delRepeat = (1..24).joinToString(" ") { "67" }
        runShell("input keyevent $delRepeat")
        delay(120)
        val escaped = escapeInputText(value)
        val typeRes = runShell("input text $escaped")
        val shown = if (isSecret) "*** (${value.length} ký tự)" else value
        if (typeRes.isSuccess) {
            logStep(pct, "GÕ $label: $shown", onLog)
        } else {
            logStep(pct, "LỖI GÕ $label: ${typeRes.exceptionOrNull()?.message}", onLog)
        }
        delay(220)
    }

    /**
     * Khớp thông minh:
     * - Từ ngắn (<= 3 ký tự như "Me", "OK"): BẮT BUỘC khớp chính xác trên text hoặc contentDesc (KHÔNG bao giờ đụng resourceId!).
     * - Từ dài (> 3 ký tự): ưu tiên khớp chính xác, sau đó khớp substring trên text/contentDesc (KHÔNG đụng resourceId để tránh dính obfuscated).
     */
    private fun findByTexts(
        nodes: List<UiNodeInfo>,
        vararg keywords: String,
        requiredPkg: String? = null
    ): UiNodeInfo? {
        val scoped = if (requiredPkg != null) nodes.filter { it.pkg == requiredPkg } else nodes
        for (kw in keywords) {
            val lower = kw.trim().lowercase()
            scoped.firstOrNull {
                it.text.trim().equals(kw, ignoreCase = true) ||
                    it.contentDesc.trim().equals(kw, ignoreCase = true)
            }?.let { return it }
            if (lower.length > 3) {
                scoped.firstOrNull { it.labelLower.contains(lower) }?.let { return it }
            }
        }
        return null
    }

    private fun isPlayStore(nodes: List<UiNodeInfo>): Boolean {
        val mainPkgs = nodes.map { it.pkg }.filter { it.isNotBlank() }.toSet()
        return mainPkgs.isNotEmpty() && mainPkgs.contains("com.android.vending") && !mainPkgs.contains(PACKAGE_NAME)
    }

    private fun isEmailVerificationScreen(nodes: List<UiNodeInfo>): Boolean {
        val blob = nodes.filter { it.pkg == PACKAGE_NAME }.joinToString(" ") { it.text.lowercase() }
        return listOf(
            "verify your email",
            "verification email",
            "check your email",
            "email verification",
            "confirm your email",
            "unusual login",
            "new device",
            "activate your account"
        ).any { blob.contains(it) }
    }

    private fun findKingRootAllow(nodes: List<UiNodeInfo>): UiNodeInfo? {
        val hasKingRootPkg = nodes.any {
            it.pkg.contains("kingroot", ignoreCase = true) || it.pkg.contains("kinguser", ignoreCase = true)
        }
        val blob = nodes.joinToString(" ") { it.text.lowercase() }
        val looksLikeRootDialog = hasKingRootPkg || blob.contains("kingroot") || blob.contains("root permission") || blob.contains("superuser")
        if (!looksLikeRootDialog) return null
        return findByTexts(nodes, "Allow", "Permit", "Authorize", "Grant", "授权", "允许", "Cho phép")
    }

    private fun findSystemPermissionAllow(nodes: List<UiNodeInfo>): UiNodeInfo? {
        val sysPkgs = setOf(
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.systemui",
            "android"
        )
        val dialogNodes = nodes.filter { it.pkg in sysPkgs || it.pkg == PACKAGE_NAME }
        return findByTexts(dialogNodes, "While using the app", "Allow", "Start now", "OK", "Continue", "Accept", "Got it")
            ?.takeIf { !it.className.contains("EditText", ignoreCase = true) }
    }

    private suspend fun ensureAirDroidInForeground(pct: Int, onLog: (String) -> Unit): List<UiNodeInfo> {
        var nodes = dumpUiNodes(pct, onLog)
        if (isPlayStore(nodes)) {
            logStep(pct, "Phát hiện lỡ mở Google Play (com.android.vending) -> quay lại $PACKAGE_NAME!", onLog)
            runShell("am force-stop com.android.vending >/dev/null 2>&1; monkey -p $PACKAGE_NAME -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1")
            delay(2500)
            nodes = dumpUiNodes(pct, onLog)
        }
        return nodes
    }

    suspend fun startLogin(
        email: String,
        password: String,
        onProgress: (label: String, progress: Float) -> Unit,
        onLog: (String) -> Unit
    ): AirDroidFlowState {
        if (email.isBlank() || password.isBlank()) {
            onProgress("Lỗi: thiếu Email hoặc Mật khẩu", 0f)
            logStep(0, "LỖI: Email hoặc Mật khẩu đang trống.", onLog)
            return AirDroidFlowState.ERROR
        }

        // Step 1: Check package installed
        onProgress("Bước 1/6: Kiểm tra gói $PACKAGE_NAME…", 0.05f)
        val pkgCheck = runShell("pm path $PACKAGE_NAME").getOrDefault("").trim()
        if (pkgCheck.isBlank()) {
            onProgress("Lỗi: Chưa cài $PACKAGE_NAME trên Box", 0.05f)
            logStep(5, "LỖI: Không tìm thấy gói $PACKAGE_NAME trên Box.", onLog)
            return AirDroidFlowState.ERROR
        }
        logStep(5, "OK: Đã tìm thấy $PACKAGE_NAME ($pkgCheck)", onLog)

        // Step 2: Launch app & WAIT for splash screen to finish!
        onProgress("Bước 2/6: Đang mở AirDroid…", 0.12f)
        val launchRes = runShell("monkey -p $PACKAGE_NAME -c android.intent.category.LAUNCHER 1 2>&1")
        if (launchRes.isFailure) {
            onProgress("Lỗi mở app AirDroid", 0.12f)
            logStep(12, "LỖI mở $PACKAGE_NAME: ${launchRes.exceptionOrNull()?.message}", onLog)
            return AirDroidFlowState.ERROR
        }
        logStep(12, "OK: Đã mở AirDroid — đang chờ splash tải xong (tối đa 15s)…", onLog)

        var nodes = emptyList<UiNodeInfo>()
        for (attempt in 1..8) {
            delay(1800)
            val pctWait = 12 + attempt
            onProgress("Bước 2/6: Chờ giao diện AirDroid tải ($attempt/8)…", pctWait / 100f)
            nodes = dumpUiNodes(pctWait, onLog)
            if (isPlayStore(nodes)) {
                nodes = ensureAirDroidInForeground(pctWait, onLog)
                continue
            }
            if (hasVisibleContent(nodes)) {
                logStep(pctWait, "OK: Giao diện AirDroid đã sẵn sàng sau ~${attempt * 2}s!", onLog)
                break
            }
            if (attempt == 8) {
                logStep(20, "CẢNH BÁO: Sau ~15s màn hình vẫn ít phần tử — ${summarizeVisibleScreen(nodes)}", onLog)
            }
        }

        // Step 3: Dump UI & check initial popups
        onProgress("Bước 3/6: Đang đọc giao diện đăng nhập…", 0.22f)
        logStep(22, "Trạng thái màn hình: ${summarizeVisibleScreen(nodes)}", onLog)

        findKingRootAllow(nodes)?.let {
            tap(it, 24, "KingRoot sớm", onLog)
            delay(1000)
            nodes = ensureAirDroidInForeground(24, onLog)
        }

        if (isEmailVerificationScreen(nodes)) {
            onProgress("Tạm dừng: chờ xác nhận Email (50%)", 0.50f)
            logStep(50, "TẠM DỪNG: Màn hình yêu cầu xác nhận Email — xác nhận xong hãy bấm 'Tôi đã xác nhận Email — Tiếp tục'.", onLog)
            return AirDroidFlowState.WAITING_EMAIL_VERIFY
        }

        var editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }
        if (editTexts.isEmpty()) {
            // Nhánh A: Hiện ngay Sign in / Log in khi vừa mở app
            var signInEntry = findByTexts(
                nodes,
                "Tap to sign in", "Click to sign in", "Sign in with AirDroid", "Sign in", "Log in", "Get started", "Skip", "Continue",
                requiredPkg = PACKAGE_NAME
            )
            if (signInEntry != null) {
                onProgress("Bước 3/6: Đang mở form Sign in…", 0.26f)
                tap(signInEntry, 26, "mở form đăng nhập", onLog)
                delay(2200)
                nodes = ensureAirDroidInForeground(26, onLog)
                logStep(26, "Sau khi bấm mở đăng nhập: ${summarizeVisibleScreen(nodes)}", onLog)
                editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }
            }

            // Nhánh B: Vào thẳng trang chủ -> mở tab "Me" rồi tìm "Tap to sign in"
            if (editTexts.isEmpty()) {
                val meTabLogin = findByTexts(nodes, "Me", requiredPkg = PACKAGE_NAME)
                if (meTabLogin != null) {
                    onProgress("Bước 3/6: Vào tab Me để tìm Tap to sign in…", 0.28f)
                    tap(meTabLogin, 28, "mở tab Me tìm Sign in", onLog)
                    delay(1800)
                    nodes = ensureAirDroidInForeground(28, onLog)
                    logStep(28, "Trong tab Me: ${summarizeVisibleScreen(nodes)}", onLog)

                    val tapToSignIn = findByTexts(
                        nodes,
                        "Tap to sign in", "Click to sign in", "Sign in or sign up", "Sign in", "Log in",
                        requiredPkg = PACKAGE_NAME
                    )
                    if (tapToSignIn != null) {
                        onProgress("Bước 3/6: Đang bấm Tap to sign in…", 0.30f)
                        tap(tapToSignIn, 30, "Tap to sign in (trong Me)", onLog)
                        delay(2200)
                        nodes = ensureAirDroidInForeground(30, onLog)
                        logStep(30, "Sau khi bấm Tap to sign in: ${summarizeVisibleScreen(nodes)}", onLog)
                        editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }
                    } else {
                        logStep(30, "Trong tab Me không thấy 'Tap to sign in' (có thể đã đăng nhập sẵn).", onLog)
                    }
                } else {
                    logStep(28, "Không thấy nút Sign in hay tab Me — ${summarizeVisibleScreen(nodes)}", onLog)
                }
            }
        }

        if (editTexts.isNotEmpty()) {
            val emailField = editTexts.firstOrNull { !it.password && (it.labelLower.contains("email") || it.labelLower.contains("account") || it.labelLower.contains("user") || it.resourceId.lowercase().contains("email") || it.resourceId.lowercase().contains("account")) }
                ?: editTexts.firstOrNull { !it.password }
                ?: editTexts.first()
            val passField = editTexts.firstOrNull { it.password || it.labelLower.contains("password") || it.resourceId.lowercase().contains("password") }
                ?: editTexts.getOrNull(1)

            onProgress("Bước 3/6: Đang điền Email…", 0.36f)
            clearAndType(emailField, email.trim(), isSecret = false, pct = 36, label = "Email", onLog = onLog)

            if (passField != null) {
                onProgress("Bước 3/6: Đang điền Mật khẩu…", 0.44f)
                clearAndType(passField, password, isSecret = true, pct = 44, label = "Password", onLog = onLog)
            } else {
                logStep(44, "CẢNH BÁO: Không tìm thấy ô Password (chỉ thấy ${editTexts.size} EditText).", onLog)
            }

            runShell("input keyevent 111")
            delay(450)
            nodes = ensureAirDroidInForeground(48, onLog)
            val loginBtn = findByTexts(nodes, "Sign in", "Log in", "SIGN IN", "LOGIN", requiredPkg = PACKAGE_NAME)
                ?.takeIf { !it.className.contains("EditText", ignoreCase = true) }
            onProgress("Bước 3/6: Đang bấm Sign in…", 0.50f)
            if (loginBtn != null) {
                tap(loginBtn, 50, "Submit Login", onLog)
            } else {
                logStep(50, "Không thấy nút Sign in -> gửi phím Enter (66). ${summarizeVisibleScreen(nodes)}", onLog)
                runShell("input keyevent 66")
            }
            delay(3500)
            nodes = ensureAirDroidInForeground(52, onLog)
            logStep(52, "Sau khi gửi Login: ${summarizeVisibleScreen(nodes)}", onLog)
        } else {
            logStep(44, "Không thấy ô EditText trong $PACKAGE_NAME (có thể đã đăng nhập sẵn).", onLog)
        }

        if (isEmailVerificationScreen(nodes)) {
            onProgress("Bước 4/6: Chờ bạn xác nhận Email…", 0.52f)
            logStep(52, "TẠM DỪNG: AirDroid yêu cầu xác nhận Email. Xác nhận xong hãy bấm 'Tôi đã xác nhận Email — Tiếp tục'.", onLog)
            return AirDroidFlowState.WAITING_EMAIL_VERIFY
        }

        return enablePermissionsAndRemote(onProgress, onLog)
    }

    suspend fun resumeAfterVerifyAndEnableRemote(
        email: String,
        password: String,
        onProgress: (label: String, progress: Float) -> Unit,
        onLog: (String) -> Unit
    ): AirDroidFlowState {
        onProgress("Bước 4/6: Đang đăng nhập lại sau xác nhận Email…", 0.56f)
        logStep(56, "Bắt đầu tiếp tục sau khi xác nhận Email…", onLog)
        var nodes = ensureAirDroidInForeground(56, onLog)
        logStep(56, "Màn hình hiện tại: ${summarizeVisibleScreen(nodes)}", onLog)

        val retryBtn = findByTexts(
            nodes,
            "Sign in", "Log in", "OK", "Retry", "Try again", "Continue", "I have verified",
            requiredPkg = PACKAGE_NAME
        )
        if (retryBtn != null && !retryBtn.className.contains("EditText", ignoreCase = true)) {
            tap(retryBtn, 58, "Retry sau xác nhận Email", onLog)
            delay(2500)
            nodes = ensureAirDroidInForeground(58, onLog)
        }

        val editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }
        if (editTexts.isNotEmpty() && email.isNotBlank() && password.isNotBlank()) {
            logStep(59, "Thấy lại form đăng nhập -> tự chạy lại bước điền Email/Pass.", onLog)
            return startLogin(email, password, onProgress, onLog)
        }

        return enablePermissionsAndRemote(onProgress, onLog)
    }

    private suspend fun enablePermissionsAndRemote(
        onProgress: (label: String, progress: Float) -> Unit,
        onLog: (String) -> Unit
    ): AirDroidFlowState {
        onProgress("Bước 5/6: Cấp quyền cơ bản cho AirDroid…", 0.62f)
        var grantedCount = 0
        for (perm in STANDARD_PERMISSIONS) {
            val r = runShell("pm grant $PACKAGE_NAME $perm 2>&1")
            if (r.isSuccess && r.getOrDefault("").isBlank()) {
                grantedCount++
            }
        }
        logStep(62, "Đã chạy pm grant: OK $grantedCount/${STANDARD_PERMISSIONS.size} quyền chuẩn.", onLog)

        var nodes = ensureAirDroidInForeground(65, onLog)
        var popupTap = 0
        repeat(3) {
            val kr = findKingRootAllow(nodes)
            val allow = kr ?: findSystemPermissionAllow(nodes)
            if (allow != null) {
                tap(allow, 65, if (kr != null) "KingRoot Allow" else "System Allow", onLog)
                popupTap++
                delay(1200)
                nodes = ensureAirDroidInForeground(65, onLog)
            }
        }
        logStep(65, "Đã xử lý $popupTap popup quyền.", onLog)

        // Step 6a: Navigate to Remote Control inside com.sand.airdroid ONLY
        onProgress("Bước 6/6: Tìm mục Remote Control…", 0.68f)
        logStep(68, "Màn hình trước khi tìm Remote: ${summarizeVisibleScreen(nodes)}", onLog)

        val meTab = findByTexts(nodes, "Me", requiredPkg = PACKAGE_NAME)
        if (meTab != null && findByTexts(nodes, "Remote Control", "Security & Remote Features", requiredPkg = PACKAGE_NAME) == null) {
            tap(meTab, 68, "Mở tab Me", onLog)
            delay(1400)
            nodes = ensureAirDroidInForeground(68, onLog)
        }

        val securityItem = findByTexts(nodes, "Security & Remote Features", "Security & Remote", requiredPkg = PACKAGE_NAME)
        if (securityItem != null) {
            onProgress("Bước 6/6: Mở Security & Remote Features…", 0.70f)
            tap(securityItem, 70, "Mở Security & Remote Features", onLog)
            delay(1400)
            nodes = ensureAirDroidInForeground(70, onLog)
        }

        val remoteItem = findByTexts(nodes, "Remote Control", "Enable Remote Control", "Enable", "Turn on", requiredPkg = PACKAGE_NAME)
        if (remoteItem != null) {
            onProgress("Bước 6/6: Bật Remote Control…", 0.72f)
            tap(remoteItem, 72, "Mở/Bật Remote Control", onLog)
            delay(1000)
        } else {
            logStep(72, "CẢNH BÁO: Chưa tìm thấy mục Remote Control — ${summarizeVisibleScreen(nodes)}", onLog)
        }

        // Step 6b: Mandatory 10-second countdown (75% -> 90%) + watch KingRoot in parallel
        var kingRootTapped = 0
        for (sec in 10 downTo 1) {
            val pctFloat = 0.75f + (10 - sec) * 0.015f
            val pctInt = (pctFloat * 100).toInt()
            onProgress("Đang chờ bật Remote (${sec}s)…", pctFloat)
            if (sec == 10 || sec == 5 || sec == 1) {
                logStep(pctInt, "Đếm ngược chờ bật Remote: còn ${sec}s…", onLog)
            }
            if (sec % 2 == 0) {
                val watchNodes = dumpUiNodes(pctInt, onLog)
                findKingRootAllow(watchNodes)?.let { btn ->
                    tap(btn, pctInt, "KingRoot Allow (trong lúc chờ)", onLog)
                    kingRootTapped++
                }
            }
            delay(1000)
        }

        // Step 6c: Tap next button after 10s
        onProgress("Hết 10s — đang bấm nút tiếp theo…", 0.92f)
        nodes = ensureAirDroidInForeground(92, onLog)
        val afterWaitBtn = findKingRootAllow(nodes)
            ?: findByTexts(nodes, "OK", "Continue", "Enable", "Confirm", "Start now", "Allow", "Got it", "Agree", "Next", requiredPkg = PACKAGE_NAME)
        if (afterWaitBtn != null && !afterWaitBtn.className.contains("EditText", ignoreCase = true)) {
            tap(afterWaitBtn, 92, "Sau chờ 10s", onLog)
            delay(1200)
        } else {
            logStep(92, "CẢNH BÁO: Sau 10s không thấy nút xác nhận — ${summarizeVisibleScreen(nodes)}", onLog)
        }

        // Step 6d: Watch KingRoot Allow for ~18s (94% -> 99%)
        for (i in 1..10) {
            val pctInt = 93 + (i * 6 / 10)
            onProgress("Đang canh popup KingRoot (${i}/10)…", pctInt / 100f)
            delay(1800)
            val watchNodes = dumpUiNodes(pctInt, onLog)
            val kr = findKingRootAllow(watchNodes)
            if (kr != null) {
                tap(kr, pctInt, "KingRoot Allow #$i", onLog)
                kingRootTapped++
            } else {
                val sysAllow = findSystemPermissionAllow(watchNodes)
                if (sysAllow != null && !sysAllow.className.contains("EditText", ignoreCase = true)) {
                    tap(sysAllow, pctInt, "System Allow #$i", onLog)
                }
            }
        }

        onProgress("Hoàn tất thiết lập AirDroid Remote!", 1f)
        logStep(
            100,
            if (kingRootTapped > 0) "HOÀN TẤT: Đã tự bấm Allow KingRoot $kingRootTapped lần."
            else "HOÀN TẤT: Đã chạy đủ 100% luồng bật Remote (không thấy popup KingRoot trong 18s canh cuối).",
            onLog
        )
        return AirDroidFlowState.DONE
    }
}
