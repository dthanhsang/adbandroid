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
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val labelLower: String
        get() = "$text $contentDesc".trim().lowercase()
}

/**
 * Tự động hoá AirDroid (com.sand.airdroid - giao diện tiếng Anh) theo thời gian thực qua ADB + uiautomator dump.
 * Bản v2.8 — khớp chính xác toàn bộ 8 màn hình thực tế:
 * 1. "Update available" (lần mở 2+ dù đã đăng nhập hay chưa) -> luôn bấm "Cancel" trước.
 * 2. Vào tab "Me" -> "Tap to sign in" (nếu chưa ở form Sign in).
 * 3. Điền Email & Password -> CHỈ bấm nút "Sign in" màu xanh lớn BÊN DƯỚI (loại trừ tab "Sign in" trên cùng cạnh "Sign up").
 * 4. "Verification Needed" ("Got it") -> tạm dừng chờ người dùng xác nhận email & bấm Tiếp tục trong popup app DTS.
 * 5. Khi người dùng xác nhận -> bấm "Got it" (nếu còn) -> bấm lại nút "Sign in" lớn bên dưới để đăng nhập thật.
 * 6. Màn hình giới thiệu "Security & Remote Features" -> bấm "OK" (không bấm "No, thanks").
 * 7. Danh sách "Security & Remote Features" -> chọn dòng "Remote Control".
 * 8. Màn hình "Remote Control" -> bấm "Enable remote control" -> đếm ngược 10s (đọc màn hình liên tục).
 * 9. Popup "Attention" -> bấm nút xanh "Still enable" (không bấm dấu X).
 * 10. Canh popup KingRoot "Allow" theo thời gian thực (lần đầu sẽ bấm Allow, từ lần 2 không thấy thì tự bỏ qua).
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
        }.distinct().take(14)
        val pkgs = nodes.map { it.pkg }.filter { it.isNotBlank() }.distinct().take(3)
        return "pkg=${pkgs.joinToString(",")} | nodes=${nodes.size} | visible=[${texts.joinToString(" / ")}]"
    }

    private fun hasVisibleContent(nodes: List<UiNodeInfo>): Boolean {
        if (nodes.any { it.className.contains("EditText", ignoreCase = true) }) return true
        return nodes.any { it.text.trim().isNotEmpty() || it.contentDesc.trim().isNotEmpty() }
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
                                    left = x1,
                                    top = y1,
                                    right = x2,
                                    bottom = y2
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
            logStep(pct, "TAP ($reason): \"$label\" @(${node.centerX},${node.centerY}) [${node.width}x${node.height}]", onLog)
        } else {
            logStep(pct, "LỖI TAP ($reason): ${r.exceptionOrNull()?.message}", onLog)
        }
    }

    private suspend fun clearAndType(node: UiNodeInfo, value: String, isSecret: Boolean, pct: Int, label: String, onLog: (String) -> Unit) {
        tap(node, pct, "focus $label", onLog)
        delay(220)
        runShell("input keyevent 123")
        delay(80)
        val delRepeat = (1..28).joinToString(" ") { "67" }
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
     * Khớp chỉ theo text / contentDesc (KHÔNG bao giờ đụng resourceId để tránh dính 0_resource_name_obfuscated).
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

    /** Popup "Update available" (Cancel | OK) — luôn chọn Cancel! */
    private fun findUpdateCancelButton(nodes: List<UiNodeInfo>): UiNodeInfo? {
        val blob = nodes.joinToString(" ") { it.labelLower }
        val isUpdatePopup = blob.contains("update available") ||
            blob.contains("new version") ||
            blob.contains("bug fixes and finetunes") ||
            blob.contains("update now")
        if (!isUpdatePopup) return null
        return findByTexts(nodes, "Cancel", "Later", "Not now", "Skip", "No thanks")
    }

    /** Popup "Verification Needed" / "Got it" */
    private fun isEmailVerificationScreen(nodes: List<UiNodeInfo>): Boolean {
        val blob = nodes.joinToString(" ") { it.labelLower }
        return listOf(
            "verification needed",
            "device verification",
            "validation purposes",
            "verify your email",
            "verification email",
            "check your email",
            "email verification",
            "confirm your email",
            "unusual login",
            "logging into a new device",
            "activate your account"
        ).any { blob.contains(it) }
    }

    private fun findVerificationGotIt(nodes: List<UiNodeInfo>): UiNodeInfo? {
        if (!isEmailVerificationScreen(nodes)) return null
        return findByTexts(nodes, "Got it", "OK", "Close")
    }

    /**
     * Nút submit "Sign in" MÀU XANH LỚN ở DƯỚI form (không bao giờ chọn tab "Sign in" trên cùng cạnh "Sign up").
     */
    private fun findLoginSubmitButton(nodes: List<UiNodeInfo>, editTexts: List<UiNodeInfo>): UiNodeInfo? {
        val candidates = nodes.filter {
            it.pkg == PACKAGE_NAME &&
                !it.className.contains("EditText", ignoreCase = true) &&
                (it.text.trim().equals("Sign in", ignoreCase = true) ||
                    it.text.trim().equals("Log in", ignoreCase = true) ||
                    it.contentDesc.trim().equals("Sign in", ignoreCase = true) ||
                    it.contentDesc.trim().equals("Log in", ignoreCase = true))
        }
        if (candidates.isEmpty()) return null

        val lowestInputBottom = editTexts.maxOfOrNull { it.bottom }
        val signUpTabY = nodes.firstOrNull {
            it.pkg == PACKAGE_NAME && it.text.trim().equals("Sign up", ignoreCase = true)
        }?.centerY

        // 1. Ưu tiên tuyệt đối: nút nằm DƯỚI ô Password / EditText
        val belowInputs = if (lowestInputBottom != null) {
            candidates.filter { it.top >= lowestInputBottom - 10 }
        } else {
            emptyList()
        }
        if (belowInputs.isNotEmpty()) {
            return belowInputs.maxByOrNull { it.width * 10L + it.centerY }
        }

        // 2. Dự phòng: loại trừ tab "Sign in" ngang hàng với tab "Sign up"
        val notTopTab = if (signUpTabY != null) {
            candidates.filter { kotlin.math.abs(it.centerY - signUpTabY) > 40 }
        } else {
            candidates
        }
        if (notTopTab.isNotEmpty()) {
            return notTopTab.maxByOrNull { it.width * 10L + it.centerY }
        }

        // 3. Cuối cùng: chọn nút rộng nhất / nằm thấp nhất
        return candidates.maxByOrNull { it.width * 10L + it.centerY }
    }

    /** Màn hình giới thiệu "Security & Remote Features" có nút xanh OK và "No, thanks" */
    private fun findSecurityIntroOk(nodes: List<UiNodeInfo>): UiNodeInfo? {
        val blob = nodes.joinToString(" ") { it.labelLower }
        val isIntro = blob.contains("security & remote features") &&
            (blob.contains("no, thanks") || blob.contains("choose which features"))
        if (!isIntro) return null
        return findByTexts(nodes, "OK", requiredPkg = PACKAGE_NAME)
    }

    /** Màn hình danh sách "Security & Remote Features" có dòng "Remote Control" */
    private fun findRemoteControlRow(nodes: List<UiNodeInfo>): UiNodeInfo? {
        val blob = nodes.joinToString(" ") { it.labelLower }
        if (!blob.contains("remote control")) return null
        // Tránh nhầm với màn hình chi tiết đã có nút "Enable remote control"
        if (blob.contains("enable remote control")) return null
        return nodes.firstOrNull {
            it.pkg == PACKAGE_NAME && it.text.trim().equals("Remote Control", ignoreCase = true)
        } ?: findByTexts(nodes, "Remote Control", requiredPkg = PACKAGE_NAME)
    }

    /** Nút xanh "Enable remote control" trên màn hình Remote Control */
    private fun findEnableRemoteButton(nodes: List<UiNodeInfo>): UiNodeInfo? {
        return nodes.firstOrNull {
            it.pkg == PACKAGE_NAME && it.labelLower.contains("enable remote control")
        }
    }

    /** Nút xanh "Still enable" trên popup "Attention" (không bao giờ bấm nút X đóng!) */
    private fun findStillEnableButton(nodes: List<UiNodeInfo>): UiNodeInfo? {
        return nodes.firstOrNull {
            it.pkg == PACKAGE_NAME &&
                (it.text.trim().equals("Still enable", ignoreCase = true) ||
                    it.contentDesc.trim().equals("Still enable", ignoreCase = true))
        } ?: nodes.firstOrNull {
            it.pkg == PACKAGE_NAME && it.labelLower.contains("still enable")
        } ?: nodes.firstOrNull {
            it.pkg == PACKAGE_NAME &&
                it.labelLower.contains("still") &&
                nodes.any { n -> n.labelLower.contains("attention") }
        }
    }

    private fun findKingRootAllow(nodes: List<UiNodeInfo>): UiNodeInfo? {
        val hasKingRootPkg = nodes.any {
            it.pkg.contains("kingroot", ignoreCase = true) || it.pkg.contains("kinguser", ignoreCase = true)
        }
        val blob = nodes.joinToString(" ") { it.labelLower }
        val looksLikeRootDialog = hasKingRootPkg ||
            blob.contains("kingroot") ||
            blob.contains("root permission") ||
            blob.contains("superuser") ||
            blob.contains("root access")
        if (!looksLikeRootDialog) return null
        return findByTexts(nodes, "Allow", "Permit", "Authorize", "Grant", "授权", "允许", "Cho phép")
    }

    private fun findSystemPermissionAllow(nodes: List<UiNodeInfo>): UiNodeInfo? {
        // Không bao giờ bấm OK trên popup Update available!
        if (findUpdateCancelButton(nodes) != null) return null
        // Không bấm lung tung trên popup Verification Needed!
        if (isEmailVerificationScreen(nodes)) return null
        val sysPkgs = setOf(
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.systemui",
            "android"
        )
        val dialogNodes = nodes.filter { it.pkg in sysPkgs }
        return findByTexts(dialogNodes, "While using the app", "Allow", "Start now", "OK", "Continue", "Accept")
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

    private suspend fun dismissUpdatePopupIfPresent(
        initialNodes: List<UiNodeInfo>,
        pct: Int,
        onLog: (String) -> Unit
    ): List<UiNodeInfo> {
        var nodes = initialNodes
        repeat(2) {
            val cancelBtn = findUpdateCancelButton(nodes) ?: return nodes
            tap(cancelBtn, pct, "Bỏ qua popup Update available (Cancel)", onLog)
            delay(1200)
            nodes = ensureAirDroidInForeground(pct, onLog)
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

        // Bước 1: Kiểm tra gói AirDroid
        onProgress("Bước 1/6: Kiểm tra gói $PACKAGE_NAME…", 0.05f)
        val pkgCheck = runShell("pm path $PACKAGE_NAME").getOrDefault("").trim()
        if (pkgCheck.isBlank()) {
            onProgress("Lỗi: Chưa cài $PACKAGE_NAME trên Box", 0.05f)
            logStep(5, "LỖI: Không tìm thấy gói $PACKAGE_NAME trên Box.", onLog)
            return AirDroidFlowState.ERROR
        }
        logStep(5, "OK: Đã tìm thấy $PACKAGE_NAME ($pkgCheck)", onLog)

        // Bước 2: Mở AirDroid & chờ splash tải xong (tối đa 15s)
        onProgress("Bước 2/6: Đang mở AirDroid…", 0.12f)
        val launchRes = runShell("monkey -p $PACKAGE_NAME -c android.intent.category.LAUNCHER 1 2>&1")
        if (launchRes.isFailure) {
            onProgress("Lỗi mở app AirDroid", 0.12f)
            logStep(12, "LỖI mở $PACKAGE_NAME: ${launchRes.exceptionOrNull()?.message}", onLog)
            return AirDroidFlowState.ERROR
        }
        logStep(12, "OK: Đã mở AirDroid — đang chờ giao diện tải…", onLog)

        var nodes = emptyList<UiNodeInfo>()
        for (attempt in 1..8) {
            delay(1700)
            val pctWait = 12 + attempt
            onProgress("Bước 2/6: Chờ giao diện AirDroid ($attempt/8)…", pctWait / 100f)
            nodes = dumpUiNodes(pctWait, onLog)
            if (isPlayStore(nodes)) {
                nodes = ensureAirDroidInForeground(pctWait, onLog)
                continue
            }
            if (hasVisibleContent(nodes)) {
                logStep(pctWait, "OK: Giao diện sẵn sàng sau ~${attempt * 2}s.", onLog)
                break
            }
        }

        // Bỏ qua ngay popup Update available (nếu mở từ lần 2+)
        nodes = dismissUpdatePopupIfPresent(nodes, 21, onLog)
        logStep(22, "Trạng thái màn hình: ${summarizeVisibleScreen(nodes)}", onLog)

        // Xử lý nếu đang đứng ở Verification Needed
        if (isEmailVerificationScreen(nodes)) {
            onProgress("Tạm dừng: chờ xác nhận Email (50%)", 0.50f)
            logStep(50, "TẠM DỪNG: Đang hiện bảng Verification Needed — hãy xác nhận email rồi bấm Tiếp tục.", onLog)
            return AirDroidFlowState.WAITING_EMAIL_VERIFY
        }

        // Nếu vừa mở app đã hiện thẳng Security & Remote Features -> chuyển thẳng qua luồng bật Remote
        if (findSecurityIntroOk(nodes) != null || findRemoteControlRow(nodes) != null || findEnableRemoteButton(nodes) != null || findStillEnableButton(nodes) != null) {
            logStep(25, "Đã ở màn hình Remote/Security (đã đăng nhập sẵn).", onLog)
            return enablePermissionsAndRemote(onProgress, onLog)
        }

        // Xử lý KingRoot sớm nếu có
        findKingRootAllow(nodes)?.let {
            tap(it, 24, "KingRoot Allow sớm", onLog)
            delay(1000)
            nodes = ensureAirDroidInForeground(24, onLog)
        }

        var editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }

        // Nếu chưa ở form đăng nhập -> thử vào "Me" -> "Tap to sign in" (hoặc nút "Sign in" đầu vào)
        if (editTexts.isEmpty()) {
            // Bỏ qua popup Update thêm lần nữa trước khi bấm Me
            nodes = dismissUpdatePopupIfPresent(nodes, 25, onLog)

            val meTab = findByTexts(nodes, "Me", requiredPkg = PACKAGE_NAME)
            if (meTab != null) {
                onProgress("Bước 3/6: Bấm tab Me…", 0.27f)
                tap(meTab, 27, "Mở tab Me", onLog)
                delay(1600)
                nodes = ensureAirDroidInForeground(27, onLog)
                nodes = dismissUpdatePopupIfPresent(nodes, 27, onLog)
                logStep(27, "Trong tab Me: ${summarizeVisibleScreen(nodes)}", onLog)

                val tapToSignIn = findByTexts(
                    nodes,
                    "Tap to sign in", "Click to sign in", "Sign in or sign up", "Sign in", "Log in",
                    requiredPkg = PACKAGE_NAME
                )
                if (tapToSignIn != null) {
                    onProgress("Bước 3/6: Bấm Tap to sign in…", 0.30f)
                    tap(tapToSignIn, 30, "Tap to sign in (trong Me)", onLog)
                    delay(2000)
                    nodes = ensureAirDroidInForeground(30, onLog)
                    logStep(30, "Sau Tap to sign in: ${summarizeVisibleScreen(nodes)}", onLog)
                    editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }
                } else {
                    logStep(30, "Trong tab Me không thấy 'Tap to sign in' (có thể đã đăng nhập sẵn).", onLog)
                }
            } else {
                val entrySignIn = findByTexts(
                    nodes,
                    "Tap to sign in", "Click to sign in", "Sign in with AirDroid", "Sign in", "Log in", "Get started",
                    requiredPkg = PACKAGE_NAME
                )
                if (entrySignIn != null) {
                    onProgress("Bước 3/6: Mở form Sign in…", 0.28f)
                    tap(entrySignIn, 28, "Mở form đăng nhập đầu vào", onLog)
                    delay(2000)
                    nodes = ensureAirDroidInForeground(28, onLog)
                    editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }
                }
            }
        }

        // Bước 3: Điền Email & Password -> bấm nút Sign in XANH LỚN ở DƯỚI
        if (editTexts.isNotEmpty()) {
            val emailField = editTexts.firstOrNull {
                !it.password && (it.labelLower.contains("email") || it.labelLower.contains("account") || it.labelLower.contains("user") ||
                    it.resourceId.lowercase().contains("email") || it.resourceId.lowercase().contains("account"))
            } ?: editTexts.firstOrNull { !it.password } ?: editTexts.first()

            val passField = editTexts.firstOrNull {
                it.password || it.labelLower.contains("password") || it.resourceId.lowercase().contains("password")
            } ?: editTexts.getOrNull(1)

            onProgress("Bước 3/6: Đang điền Email…", 0.36f)
            clearAndType(emailField, email.trim(), isSecret = false, pct = 36, label = "Email", onLog = onLog)

            if (passField != null) {
                onProgress("Bước 3/6: Đang điền Mật khẩu…", 0.44f)
                clearAndType(passField, password, isSecret = true, pct = 44, label = "Password", onLog = onLog)
            } else {
                logStep(44, "CẢNH BÁO: Chỉ thấy ${editTexts.size} EditText, không tìm thấy ô Password.", onLog)
            }

            // Ẩn bàn phím để nhìn rõ nút xanh Sign in bên dưới
            runShell("input keyevent 111")
            delay(600)
            nodes = ensureAirDroidInForeground(48, onLog)
            editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }

            val submitBtn = findLoginSubmitButton(nodes, editTexts)
            onProgress("Bước 3/6: Bấm nút Sign in xanh lớn bên dưới…", 0.50f)
            if (submitBtn != null) {
                tap(submitBtn, 50, "Submit Sign in (nút xanh lớn bên dưới)", onLog)
            } else {
                logStep(50, "Không thấy nút Sign in xanh lớn -> gửi phím Enter (66). ${summarizeVisibleScreen(nodes)}", onLog)
                runShell("input keyevent 66")
            }

            // Chờ & kiểm tra phản hồi sau Login (tối đa ~6s)
            for (i in 1..3) {
                delay(1800)
                nodes = ensureAirDroidInForeground(51 + i, onLog)
                if (isEmailVerificationScreen(nodes)) {
                    logStep(52, "TẠM DỪNG: Phát hiện bảng Verification Needed — chờ người dùng xác nhận email!", onLog)
                    onProgress("Tạm dừng: hãy xác nhận Email rồi bấm Tiếp tục", 0.52f)
                    return AirDroidFlowState.WAITING_EMAIL_VERIFY
                }
                if (findSecurityIntroOk(nodes) != null || findRemoteControlRow(nodes) != null) {
                    break
                }
            }
            logStep(54, "Sau Submit Sign in: ${summarizeVisibleScreen(nodes)}", onLog)
        } else {
            logStep(44, "Không thấy form EditText (có thể đã đăng nhập sẵn).", onLog)
        }

        if (isEmailVerificationScreen(nodes)) {
            onProgress("Tạm dừng: hãy xác nhận Email rồi bấm Tiếp tục", 0.52f)
            logStep(52, "TẠM DỪNG: AirDroid yêu cầu xác nhận Email. Xác nhận xong hãy bấm Tiếp tục trong app DTS.", onLog)
            return AirDroidFlowState.WAITING_EMAIL_VERIFY
        }

        return enablePermissionsAndRemote(onProgress, onLog)
    }

    /**
     * Người dùng đã xác nhận email & bấm "Tiếp tục":
     * 1. Bấm "Got it" nếu bảng Verification Needed còn hiện.
     * 2. Bấm lại nút xanh "Sign in" LỚN BÊN DƯỚI để đăng nhập lại!
     * 3. Chuyển thẳng sang luồng Remote Control thực tế.
     */
    suspend fun resumeAfterVerifyAndEnableRemote(
        email: String,
        password: String,
        onProgress: (label: String, progress: Float) -> Unit,
        onLog: (String) -> Unit
    ): AirDroidFlowState {
        onProgress("Bước 4/6: Đang đăng nhập lại sau xác nhận Email…", 0.55f)
        logStep(55, "Người dùng đã xác nhận Email — bắt đầu đăng nhập lại…", onLog)

        var nodes = ensureAirDroidInForeground(55, onLog)
        nodes = dismissUpdatePopupIfPresent(nodes, 55, onLog)

        // Nếu bảng Verification Needed vẫn mở -> bấm Got it để quay lại form Sign in
        findVerificationGotIt(nodes)?.let { gotIt ->
            tap(gotIt, 56, "Đóng bảng Verification Needed (Got it)", onLog)
            delay(1200)
            nodes = ensureAirDroidInForeground(56, onLog)
        }

        var editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }

        // Nếu form bị trống/reset thì điền lại Email & Password
        val emailEmpty = editTexts.isNotEmpty() && editTexts.first().text.isBlank()
        if (editTexts.isNotEmpty() && emailEmpty && email.isNotBlank() && password.isNotBlank()) {
            logStep(57, "Ô Email bị trống sau khi xác nhận -> điền lại Email/Password.", onLog)
            val passField = editTexts.firstOrNull { it.password } ?: editTexts.getOrNull(1)
            clearAndType(editTexts.first(), email.trim(), isSecret = false, pct = 57, label = "Email", onLog = onLog)
            if (passField != null) {
                clearAndType(passField, password, isSecret = true, pct = 58, label = "Password", onLog = onLog)
            }
            runShell("input keyevent 111")
            delay(500)
            nodes = ensureAirDroidInForeground(58, onLog)
            editTexts = nodes.filter { it.pkg == PACKAGE_NAME && it.className.contains("EditText", ignoreCase = true) }
        }

        // Bấm nút xanh "Sign in" lớn bên dưới LẦN NỮA để đăng nhập
        val submitAgain = findLoginSubmitButton(nodes, editTexts)
        if (submitAgain != null) {
            onProgress("Bước 4/6: Bấm lại nút Sign in xanh lớn…", 0.59f)
            tap(submitAgain, 59, "Sign in lại sau xác nhận Email (nút xanh lớn)", onLog)
            delay(2800)
            nodes = ensureAirDroidInForeground(60, onLog)
            logStep(60, "Sau khi Sign in lại: ${summarizeVisibleScreen(nodes)}", onLog)
        } else {
            logStep(59, "Không thấy lại nút Sign in (có thể đã vào trang trong) — ${summarizeVisibleScreen(nodes)}", onLog)
        }

        if (isEmailVerificationScreen(nodes)) {
            onProgress("Vẫn còn yêu cầu xác nhận Email — kiểm tra lại hộp thư", 0.55f)
            logStep(55, "CẢNH BÁO: AirDroid vẫn hiện Verification Needed. Hãy bấm link xác nhận trong email rồi thử Tiếp tục lại.", onLog)
            return AirDroidFlowState.WAITING_EMAIL_VERIFY
        }

        return enablePermissionsAndRemote(onProgress, onLog)
    }

    /**
     * Đọc toàn màn hình theo thời gian thực để đi xuyên suốt từ sau Login đến hết KingRoot:
     * Update(Cancel) -> Security intro(OK) -> Remote Control(row) -> Enable remote control
     * -> chờ 10s -> Attention(Still enable) -> canh KingRoot(Allow) lần đầu.
     */
    private suspend fun enablePermissionsAndRemote(
        onProgress: (label: String, progress: Float) -> Unit,
        onLog: (String) -> Unit
    ): AirDroidFlowState {
        // Cấp trước các quyền chuẩn qua pm grant
        onProgress("Bước 5/6: Cấp quyền chuẩn cho AirDroid…", 0.62f)
        var grantedCount = 0
        for (perm in STANDARD_PERMISSIONS) {
            val r = runShell("pm grant $PACKAGE_NAME $perm 2>&1")
            if (r.isSuccess && r.getOrDefault("").isBlank()) {
                grantedCount++
            }
        }
        logStep(62, "Đã chạy pm grant: OK $grantedCount/${STANDARD_PERMISSIONS.size} quyền chuẩn.", onLog)

        var tappedSecurityOk = false
        var tappedRemoteRow = false
        var tappedEnableBtn = false
        var tappedStillEnable = false
        var kingRootTapped = 0
        var openedMeOnce = false

        // Vòng lặp đọc màn hình thời gian thực tối đa 22 bước (khoảng 35s) để xử lý mọi thứ tự màn hình
        for (step in 1..22) {
            val pct = (64 + step).coerceAtMost(84)
            var nodes = ensureAirDroidInForeground(pct, onLog)

            // 1. Update available -> luôn bấm Cancel
            val cancelBtn = findUpdateCancelButton(nodes)
            if (cancelBtn != null) {
                tap(cancelBtn, pct, "Update available -> Cancel", onLog)
                delay(1100)
                continue
            }

            // 2. KingRoot popup -> luôn bấm Allow ngay
            val krBtn = findKingRootAllow(nodes)
            if (krBtn != null) {
                tap(krBtn, pct, "KingRoot Allow", onLog)
                kingRootTapped++
                delay(1300)
                continue
            }

            // 3. Popup Attention -> Still enable (nếu đã xuất hiện)
            val stillBtn = findStillEnableButton(nodes)
            if (stillBtn != null) {
                onProgress("Đang bấm Still enable…", 0.91f)
                tap(stillBtn, 91, "Attention -> Still enable", onLog)
                tappedStillEnable = true
                delay(1200)
                break
            }

            // 4. Màn hình Remote Control có nút xanh "Enable remote control"
            val enableBtn = findEnableRemoteButton(nodes)
            if (enableBtn != null && !tappedEnableBtn) {
                onProgress("Bước 6/6: Bấm Enable remote control…", 0.74f)
                tap(enableBtn, 74, "Enable remote control", onLog)
                tappedEnableBtn = true

                // Đếm ngược bắt buộc 10 giây, đọc màn hình song song mỗi 2s
                for (sec in 10 downTo 1) {
                    val pFloat = 0.75f + (10 - sec) * 0.014f
                    val pInt = (pFloat * 100).toInt()
                    onProgress("Đang chờ bật Remote (${sec}s)…", pFloat)
                    if (sec == 10 || sec == 5 || sec == 1) {
                        logStep(pInt, "Đếm ngược 10s sau Enable remote control: còn ${sec}s…", onLog)
                    }
                    if (sec % 2 == 0) {
                        val watch = dumpUiNodes(pInt, onLog)
                        findKingRootAllow(watch)?.let { kr ->
                            tap(kr, pInt, "KingRoot Allow (trong 10s)", onLog)
                            kingRootTapped++
                        }
                    }
                    delay(1000)
                }

                // Hết 10s -> đọc lại màn hình ngay để bấm nút xanh "Still enable"
                for (retry in 1..6) {
                    onProgress("Hết 10s — tìm nút Still enable ($retry/6)…", 0.91f)
                    val afterNodes = ensureAirDroidInForeground(91, onLog)
                    findKingRootAllow(afterNodes)?.let { kr ->
                        tap(kr, 91, "KingRoot Allow (sau 10s)", onLog)
                        kingRootTapped++
                    }
                    val still = findStillEnableButton(afterNodes)
                    if (still != null) {
                        tap(still, 92, "Hết 10s -> Attention -> Still enable", onLog)
                        tappedStillEnable = true
                        delay(1200)
                        break
                    }
                    if (retry == 6) {
                        logStep(92, "CẢNH BÁO: Hết 10s chưa thấy nút Still enable — ${summarizeVisibleScreen(afterNodes)}", onLog)
                    } else {
                        delay(1200)
                    }
                }
                break
            }

            // 5. Màn hình danh sách Security & Remote Features -> chọn dòng "Remote Control"
            val remoteRow = findRemoteControlRow(nodes)
            if (remoteRow != null && !tappedRemoteRow) {
                onProgress("Bước 6/6: Chọn mục Remote Control…", 0.71f)
                tap(remoteRow, 71, "Chọn dòng Remote Control", onLog)
                tappedRemoteRow = true
                delay(1500)
                continue
            }

            // 6. Màn hình giới thiệu Security & Remote Features -> bấm OK
            val secOk = findSecurityIntroOk(nodes)
            if (secOk != null && !tappedSecurityOk) {
                onProgress("Bước 6/6: Bấm OK trên Security & Remote Features…", 0.68f)
                tap(secOk, 68, "Security & Remote Features -> OK", onLog)
                tappedSecurityOk = true
                delay(1500)
                continue
            }

            // 7. Quyền hệ thống Android (nếu có)
            val sysAllow = findSystemPermissionAllow(nodes)
            if (sysAllow != null) {
                tap(sysAllow, pct, "System Allow", onLog)
                delay(1200)
                continue
            }

            // 8. Nếu vẫn ở trang chủ sau Login -> mở tab Me -> tìm "Security & Remote Features"
            val secMenu = findByTexts(nodes, "Security & Remote Features", "Security & Remote", requiredPkg = PACKAGE_NAME)
            if (secMenu != null) {
                tap(secMenu, pct, "Mở menu Security & Remote Features", onLog)
                delay(1400)
                continue
            }

            if (!openedMeOnce) {
                val meTab = findByTexts(nodes, "Me", requiredPkg = PACKAGE_NAME)
                if (meTab != null) {
                    tap(meTab, pct, "Mở tab Me tìm Security & Remote Features", onLog)
                    openedMeOnce = true
                    delay(1400)
                    continue
                }
            }

            logStep(pct, "Đang theo dõi màn hình (${step}/22): ${summarizeVisibleScreen(nodes)}", onLog)
            delay(1300)
        }

        // Canh popup KingRoot "Allow" sau khi bấm Still enable (lần đầu sẽ hiện, lần 2+ không thấy thì bỏ qua)
        for (i in 1..8) {
            val pctInt = 93 + (i * 6 / 8)
            onProgress("Đang canh popup KingRoot (${i}/8)…", pctInt / 100f)
            delay(1600)
            val watchNodes = dumpUiNodes(pctInt, onLog)
            val kr = findKingRootAllow(watchNodes)
            if (kr != null) {
                tap(kr, pctInt, "KingRoot Allow #$i", onLog)
                kingRootTapped++
            } else {
                findSystemPermissionAllow(watchNodes)?.let { sysAllow ->
                    tap(sysAllow, pctInt, "System Allow #$i", onLog)
                }
            }
        }

        onProgress("Hoàn tất thiết lập AirDroid Remote!", 1f)
        val summary = buildString {
            append("HOÀN TẤT: ")
            append("Security OK=${if (tappedSecurityOk) "OK" else "bỏ qua"}, ")
            append("Remote row=${if (tappedRemoteRow) "OK" else "bỏ qua"}, ")
            append("Enable=${if (tappedEnableBtn) "OK" else "chưa thấy"}, ")
            append("Still enable=${if (tappedStillEnable) "OK" else "chưa thấy"}, ")
            append(if (kingRootTapped > 0) "KingRoot Allow=$kingRootTapped lần." else "không thấy popup KingRoot (bỏ qua nếu từ lần 2+).")
        }
        logStep(100, summary, onLog)
        return AirDroidFlowState.DONE
    }
}
