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
    val combinedLower: String
        get() = "$text $contentDesc $resourceId".lowercase()
}

/**
 * Tự động hoá AirDroid (com.sand.airdroid - giao diện tiếng Anh) qua ADB + uiautomator dump.
 * Phiên bản Debug Verbose: ghi đầy đủ timestamp, % từng bước, kết quả lệnh shell,
 * nút đã bấm & danh sách text nhìn thấy trên màn hình khi không tìm thấy phần tử.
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

    private fun logStep(
        pct: Int,
        msg: String,
        onLog: (String) -> Unit
    ) {
        onLog("[${timeFmt.format(Date())}] [${pct}%] $msg")
    }

    private fun summarizeVisibleScreen(nodes: List<UiNodeInfo>): String {
        val texts = nodes.mapNotNull { n ->
            n.text.trim().takeIf { it.isNotEmpty() }
                ?: n.contentDesc.trim().takeIf { it.isNotEmpty() }
        }.distinct().take(10)
        val pkgs = nodes.map { it.pkg }.filter { it.isNotBlank() }.distinct().take(3)
        return "pkg=${pkgs.joinToString(",")} | nodes=${nodes.size} | visible=[${texts.joinToString(" / ")}]"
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
        val nodes = parseUiXml(out.substring(start))
        if (nodes.isEmpty()) {
            logStep(pct, "CẢNH BÁO XML rỗng (0 node).", onLog)
        }
        return nodes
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

    private fun findByTexts(nodes: List<UiNodeInfo>, vararg keywords: String): UiNodeInfo? {
        for (kw in keywords) {
            val lower = kw.lowercase()
            nodes.firstOrNull { it.text.trim().equals(kw, ignoreCase = true) || it.contentDesc.trim().equals(kw, ignoreCase = true) }
                ?.let { return it }
            nodes.firstOrNull { it.combinedLower.contains(lower) }
                ?.let { return it }
        }
        return null
    }

    private fun isEmailVerificationScreen(nodes: List<UiNodeInfo>): Boolean {
        val blob = nodes.joinToString(" ") { it.text.lowercase() }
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
        val hasKingRootPkg = nodes.any { it.pkg.contains("kingroot", ignoreCase = true) || it.pkg.contains("kinguser", ignoreCase = true) }
        val blob = nodes.joinToString(" ") { it.text.lowercase() }
        val looksLikeRootDialog = hasKingRootPkg || blob.contains("kingroot") || blob.contains("root permission") || blob.contains("superuser")
        if (!looksLikeRootDialog) return null
        return findByTexts(nodes, "Allow", "Permit", "Authorize", "Grant", "授权", "允许", "Cho phép")
    }

    private suspend fun tryTapSystemAllow(nodes: List<UiNodeInfo>, pct: Int, onLog: (String) -> Unit): Boolean {
        val kr = findKingRootAllow(nodes)
        if (kr != null) {
            tap(kr, pct, "KingRoot Allow", onLog)
            return true
        }
        val allow = findByTexts(nodes, "While using the app", "Allow", "Start now", "OK", "Continue", "Accept", "Got it")
        if (allow != null && !allow.className.contains("EditText", ignoreCase = true)) {
            tap(allow, pct, "System Allow", onLog)
            return true
        }
        return false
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
            logStep(5, "LỖI: Không tìm thấy gói $PACKAGE_NAME trên Box (pm path trả về rỗng).", onLog)
            return AirDroidFlowState.ERROR
        }
        logStep(5, "OK: Đã tìm thấy $PACKAGE_NAME ($pkgCheck)", onLog)

        // Step 2: Launch app
        onProgress("Bước 2/6: Đang mở AirDroid…", 0.12f)
        val launchRes = runShell("monkey -p $PACKAGE_NAME -c android.intent.category.LAUNCHER 1 2>&1")
        if (launchRes.isFailure) {
            onProgress("Lỗi mở app AirDroid", 0.12f)
            logStep(12, "LỖI mở $PACKAGE_NAME: ${launchRes.exceptionOrNull()?.message}", onLog)
            return AirDroidFlowState.ERROR
        }
        logStep(12, "OK: Đã gửi lệnh mở AirDroid — chờ 2.8s tải giao diện.", onLog)
        delay(2800)

        // Step 3: Dump UI & check initial popups
        onProgress("Bước 3/6: Đang đọc giao diện đăng nhập…", 0.20f)
        var nodes = dumpUiNodes(20, onLog)
        logStep(20, "Trạng thái màn hình: ${summarizeVisibleScreen(nodes)}", onLog)

        if (findKingRootAllow(nodes) != null) {
            findKingRootAllow(nodes)?.let { tap(it, 22, "KingRoot sớm", onLog) }
            delay(1000)
            nodes = dumpUiNodes(24, onLog)
        }

        if (isEmailVerificationScreen(nodes)) {
            onProgress("Tạm dừng: chờ xác nhận Email (50%)", 0.50f)
            logStep(50, "PHÁT HIỆN màn hình xác nhận Email — hãy xác nhận rồi bấm 'Tôi đã xác nhận Email — Tiếp tục'.", onLog)
            return AirDroidFlowState.WAITING_EMAIL_VERIFY
        }

        var editTexts = nodes.filter { it.className.contains("EditText", ignoreCase = true) }
        if (editTexts.isEmpty()) {
            val signInEntry = findByTexts(nodes, "Sign in", "Log in", "Sign in with AirDroid", "Get started", "Skip", "Continue")
            if (signInEntry != null) {
                onProgress("Bước 3/6: Đang mở form Sign in…", 0.28f)
                tap(signInEntry, 28, "mở form đăng nhập", onLog)
                delay(2000)
                nodes = dumpUiNodes(28, onLog)
                logStep(28, "Sau khi bấm Sign in: ${summarizeVisibleScreen(nodes)}", onLog)
                editTexts = nodes.filter { it.className.contains("EditText", ignoreCase = true) }
            } else {
                logStep(28, "Không thấy nút Sign in đầu vào — ${summarizeVisibleScreen(nodes)}", onLog)
            }
        }

        if (editTexts.isNotEmpty()) {
            val emailField = editTexts.firstOrNull { !it.password && (it.combinedLower.contains("email") || it.combinedLower.contains("account") || it.combinedLower.contains("user")) }
                ?: editTexts.firstOrNull { !it.password }
                ?: editTexts.first()
            val passField = editTexts.firstOrNull { it.password || it.combinedLower.contains("password") }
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
            nodes = dumpUiNodes(48, onLog)
            val loginBtn = findByTexts(nodes, "Sign in", "Log in", "SIGN IN", "LOGIN")
                ?.takeIf { !it.className.contains("EditText", ignoreCase = true) }
            onProgress("Bước 3/6: Đang bấm Sign in…", 0.50f)
            if (loginBtn != null) {
                tap(loginBtn, 50, "Submit Login", onLog)
            } else {
                logStep(50, "Không thấy nút Sign in -> gửi phím Enter (66). ${summarizeVisibleScreen(nodes)}", onLog)
                runShell("input keyevent 66")
            }
            delay(3200)
            nodes = dumpUiNodes(52, onLog)
            logStep(52, "Sau khi gửi Login: ${summarizeVisibleScreen(nodes)}", onLog)
        } else {
            logStep(44, "Không thấy ô EditText (có thể đã đăng nhập sẵn).", onLog)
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
        var nodes = dumpUiNodes(56, onLog)
        logStep(56, "Màn hình hiện tại: ${summarizeVisibleScreen(nodes)}", onLog)

        val retryBtn = findByTexts(nodes, "Sign in", "Log in", "OK", "Retry", "Try again", "Continue", "I have verified")
        if (retryBtn != null && !retryBtn.className.contains("EditText", ignoreCase = true)) {
            tap(retryBtn, 58, "Retry sau xác nhận Email", onLog)
            delay(2500)
            nodes = dumpUiNodes(58, onLog)
        }

        val editTexts = nodes.filter { it.className.contains("EditText", ignoreCase = true) }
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
        // Step 5: Grant standard permissions
        onProgress("Bước 5/6: Cấp quyền cơ bản cho AirDroid…", 0.62f)
        var grantedCount = 0
        for (perm in STANDARD_PERMISSIONS) {
            val r = runShell("pm grant $PACKAGE_NAME $perm 2>&1")
            if (r.isSuccess && r.getOrDefault("").isBlank()) {
                grantedCount++
            }
        }
        logStep(62, "Đã chạy pm grant: OK $grantedCount/${STANDARD_PERMISSIONS.size} quyền chuẩn.", onLog)

        var nodes = dumpUiNodes(65, onLog)
        var popupTap = 0
        repeat(3) {
            if (tryTapSystemAllow(nodes, 65, onLog)) {
                popupTap++
                delay(1200)
                nodes = dumpUiNodes(65, onLog)
            }
        }
        logStep(65, "Đã xử lý $popupTap popup quyền hệ thống.", onLog)

        // Step 6a: Navigate to Remote Control
        onProgress("Bước 6/6: Tìm mục Remote Control…", 0.68f)
        val meTab = findByTexts(nodes, "Me")
        if (meTab != null && findByTexts(nodes, "Remote Control", "Security & Remote Features") == null) {
            tap(meTab, 68, "Mở tab Me", onLog)
            delay(1300)
            nodes = dumpUiNodes(68, onLog)
        }

        val securityItem = findByTexts(nodes, "Security & Remote Features", "Security & Remote")
        if (securityItem != null) {
            onProgress("Bước 6/6: Mở Security & Remote Features…", 0.70f)
            tap(securityItem, 70, "Mở Security & Remote Features", onLog)
            delay(1400)
            nodes = dumpUiNodes(70, onLog)
        }

        val remoteItem = findByTexts(nodes, "Remote Control", "Enable Remote Control", "Enable", "Turn on")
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
        nodes = dumpUiNodes(92, onLog)
        val afterWaitBtn = findKingRootAllow(nodes)
            ?: findByTexts(nodes, "OK", "Continue", "Enable", "Confirm", "Start now", "Allow", "Got it", "Agree", "Next")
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
                val sysAllow = findByTexts(watchNodes, "Start now", "Allow", "While using the app")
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
