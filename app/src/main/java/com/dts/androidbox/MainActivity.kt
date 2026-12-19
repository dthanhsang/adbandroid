package com.dts.androidbox

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.dts.androidbox.adb.DirectADBClient
import com.dts.androidbox.model.*
import com.dts.androidbox.service.*
import com.dts.androidbox.ui.theme.DtsTheme
import com.dts.androidbox.ui.LiveMACScannerDialog
import com.dts.androidbox.ui.theme.LocalDtsPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DtsTab(val label: String, val icon: ImageVector) {
    CONNECT("Kết nối", Icons.Default.Wifi),
    COMMAND("Lệnh", Icons.Default.Terminal),
    UTILITIES("Tiện ích", Icons.Default.Widgets),
    INSTALL("Lắp đặt", Icons.Default.Build),
    BACKUP("Sao lưu", Icons.Default.CloudUpload),
    ABOUT("Giới thiệu", Icons.Default.Info)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val boxStore = remember { BoxStore(context) }
            val firebaseSync = remember { FirebaseTeamSync(context) }
            val adbClient = remember { DirectADBClient(context) }
            val scanner = remember { NetworkScanner() }
            val locationService = remember { LocationService(context) }

            val darkMode by boxStore.darkMode.collectAsState()

            DtsTheme(darkMode = darkMode) {
                DtsAppRoot(
                    boxStore = boxStore,
                    firebaseSync = firebaseSync,
                    adbClient = adbClient,
                    scanner = scanner,
                    locationService = locationService
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DtsAppRoot(
    boxStore: BoxStore,
    firebaseSync: FirebaseTeamSync,
    adbClient: DirectADBClient,
    scanner: NetworkScanner,
    locationService: LocationService
) {
    val context = LocalContext.current
    val palette = LocalDtsPalette.current
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableStateOf(DtsTab.CONNECT) }
    var connectedHost by remember { mutableStateOf<String?>(null) }
    var deviceBanner by remember { mutableStateOf<String?>(null) }
    var statusToast by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    val logs = remember { mutableStateListOf<ADBLogEntry>() }
    val cmdHistory = remember { mutableStateListOf<CommandEntry>() }

    val boxes by boxStore.boxes.collectAsState()
    val macros by boxStore.macros.collectAsState()
    val installations by boxStore.installations.collectAsState()
    val history by boxStore.history.collectAsState()
    val darkMode by boxStore.darkMode.collectAsState()
    val displayName by firebaseSync.displayName.collectAsState()
    val teamCode by firebaseSync.teamCode.collectAsState()

    fun addLog(level: ADBLogLevel, msg: String, cmd: String? = null) {
        logs.add(0, ADBLogEntry(level = level, message = msg, command = cmd))
        if (logs.size > 300) logs.removeAt(logs.lastIndex)
    }

    fun showToast(msg: String) {
        statusToast = msg
    }

    LaunchedEffect(statusToast) {
        if (statusToast != null) {
            kotlinx.coroutines.delay(2800)
            statusToast = null
        }
    }

    val localIpText = remember { mutableStateOf(scanner.detectNetwork().localIp) }
    LaunchedEffect(currentTab, connectedHost) {
        localIpText.value = scanner.detectNetwork().localIp
    }

    // Tự động đồng bộ Firebase nhóm mỗi 2.5 giây khi đang tham gia nhóm (có auto-flush offline queue)
    LaunchedEffect(teamCode) {
        if (teamCode.isNotBlank()) {
            firebaseSync.startAutoPolling(
                scope = scope,
                onRemoteUpdate = { remote ->
                    boxStore.mergeFromCloud(remote.installations, remote.history)
                    if (currentTab != DtsTab.INSTALL) {
                        firebaseSync.markUnseenRemote()
                    }
                },
                getLocalInstallations = { boxStore.installations.value },
                getLocalHistory = { boxStore.history.value }
            )
        } else {
            firebaseSync.stopAutoPolling()
        }
    }

    fun syncToCloudIfInTeam() {
        if (firebaseSync.hasActiveTeam) {
            scope.launch {
                val ok = firebaseSync.pushChanges(boxStore.installations.value, boxStore.history.value)
                if (!ok) {
                    val err = firebaseSync.lastError.value ?: "Lỗi đồng bộ Firebase"
                    showToast("Cloud: $err")
                }
            }
        }
    }

    suspend fun runAdbShell(command: String): Result<String> {
        val start = System.currentTimeMillis()
        addLog(ADBLogLevel.CMD, command, command)
        return runCatching {
            val out = adbClient.shell(command)
            val dur = System.currentTimeMillis() - start
            cmdHistory.add(0, CommandEntry(command = command, output = out.trim(), succeeded = true, durationMs = dur))
            addLog(ADBLogLevel.OUT, out.trim().ifEmpty { "(OK - không có output)" })
            out
        }.onFailure {
            val dur = System.currentTimeMillis() - start
            cmdHistory.add(0, CommandEntry(command = command, output = it.message ?: "Lỗi", succeeded = false, durationMs = dur))
            addLog(ADBLogLevel.ERR, it.message ?: "Lỗi thực thi ADB", command)
        }
    }

    // Tự động ẩn thanh dock khi bàn phím mở (như Facebook)
    val isKeyboardVisible = WindowInsets.isImeVisible

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(palette.bgTop, palette.bgBottom)))
            .systemBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header Liquid Glass giống bản iOS
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = palette.dockBg,
                shadowElevation = 2.dp
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Badge DTS bo góc với viền gradient xanh ngọc -> xanh dương
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF0A1C24), Color.Black)
                                    )
                                )
                                .border(
                                    width = 1.4.dp,
                                    brush = Brush.linearGradient(
                                        listOf(Color(0xFF26E699), palette.accent)
                                    ),
                                    shape = RoundedCornerShape(10.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "DTS",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black,
                                color = Color(0xFF40F2AD),
                                letterSpacing = (-0.2).sp
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "DTS",
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.accent,
                                lineHeight = 20.sp
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (connectedHost != null) palette.success
                                            else palette.textSecondary.copy(alpha = 0.45f)
                                        )
                                )
                                Text(
                                    text = if (connectedHost != null) "Đã kết nối $connectedHost" else currentTab.label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        if (connectedHost != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = palette.dangerSoft,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        scope.launch {
                                            adbClient.disconnect()
                                            connectedHost = null
                                            deviceBanner = null
                                            addLog(ADBLogLevel.INFO, "Đã ngắt kết nối ADB")
                                            showToast("Đã ngắt kết nối")
                                        }
                                    }
                            ) {
                                Text(
                                    text = "Ngắt",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.danger,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        } else if (!localIpText.value.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = palette.accentSoft
                            ) {
                                Text(
                                    text = localIpText.value.orEmpty(),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.accent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = { boxStore.setDarkMode(!darkMode) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = if (darkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = "Chế độ sáng/tối",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.8.dp)
                            .background(palette.border)
                    )
                }
            }

            // Nội dung tab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .imePadding()
            ) {
                when (currentTab) {
                    DtsTab.CONNECT -> ConnectTab(
                        scanner = scanner,
                        boxes = boxes,
                        connectedHost = connectedHost,
                        deviceBanner = deviceBanner,
                        isBusy = isBusy,
                        onConnect = { host, port ->
                            scope.launch {
                                isBusy = true
                                addLog(ADBLogLevel.INFO, "Đang kết nối tới $host:$port...")
                                runCatching {
                                    val banner = adbClient.connect(host, port)
                                    connectedHost = "$host:$port"
                                    deviceBanner = banner
                                    val mac = runCatching {
                                        adbClient.shell("cat /sys/class/net/eth0/address 2>/dev/null || cat /sys/class/net/wlan0/address").trim()
                                    }.getOrNull()?.takeIf { it.contains(":") }
                                    boxStore.upsertBox(
                                        AndroidBox(
                                            nickname = "Box $host",
                                            host = host,
                                            port = port,
                                            macAddress = mac,
                                            lastSeen = System.currentTimeMillis()
                                        )
                                    )
                                    addLog(ADBLogLevel.INFO, "Kết nối thành công: $host:$port")
                                    showToast("Đã kết nối $host:$port")
                                }.onFailure {
                                    addLog(ADBLogLevel.ERR, it.message ?: "Không thể kết nối")
                                    showToast("Lỗi: ${it.message}")
                                }
                                isBusy = false
                            }
                        },
                        onDisconnect = {
                            scope.launch {
                                adbClient.disconnect()
                                connectedHost = null
                                deviceBanner = null
                                addLog(ADBLogLevel.INFO, "Đã ngắt kết nối ADB")
                                showToast("Đã ngắt kết nối")
                            }
                        },
                        onDeleteBox = { boxStore.deleteBox(it) },
                        onRenameBox = { box, newName ->
                            boxStore.upsertBox(box.copy(nickname = newName, isCustomName = true))
                        }
                    )

                    DtsTab.COMMAND -> CommandTab(
                        connectedHost = connectedHost,
                        macros = macros,
                        cmdHistory = cmdHistory,
                        logs = logs,
                        onRunCommandResult = { cmd -> runAdbShell(cmd) },
                        onClearLogs = { logs.clear() },
                        onJumpUtilities = { currentTab = DtsTab.UTILITIES },
                        onToast = { showToast(it) }
                    )

                    DtsTab.UTILITIES -> UtilitiesTab(
                        connectedHost = connectedHost,
                        onRunCommand = { cmd ->
                            scope.launch {
                                val res = runAdbShell(cmd)
                                if (res.isSuccess) showToast("Đã gửi lệnh tới Box")
                                else showToast("Lỗi: ${res.exceptionOrNull()?.message}")
                            }
                        },
                        onToast = { showToast(it) }
                    )

                    DtsTab.INSTALL -> InstallTab(
                        boxStore = boxStore,
                        firebaseSync = firebaseSync,
                        locationService = locationService,
                        adbClient = adbClient,
                        connectedHost = connectedHost,
                        installations = installations,
                        history = history,
                        displayName = displayName,
                        onDataChanged = { syncToCloudIfInTeam() },
                        onToast = { showToast(it) }
                    )

                    DtsTab.BACKUP -> BackupTab(
                        context = context,
                        boxStore = boxStore,
                        boxes = boxes,
                        installations = installations,
                        history = history,
                        onToast = { showToast(it) }
                    )

                    DtsTab.ABOUT -> AboutTab(
                        displayName = displayName,
                        onSaveDisplayName = {
                            firebaseSync.setDisplayName(it)
                            showToast("Đã lưu tên hiển thị")
                        }
                    )
                }
            }

            // Thanh dock Liquid Glass dưới cùng giống hệt bản iOS (tự động ẩn khi mở bàn phím)
            AnimatedVisibility(visible = !isKeyboardVisible, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = palette.dockBg,
                    shadowElevation = 8.dp
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.8.dp)
                                .background(palette.border)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DtsTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                val pillMod = if (selected) {
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(
                                            Brush.linearGradient(
                                                listOf(palette.accent, palette.accentDark)
                                            )
                                        )
                                } else {
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(999.dp))
                                }
                                Column(
                                    modifier = pillMod
                                        .clickable { currentTab = tab }
                                        .padding(vertical = 8.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = tab.label,
                                        tint = if (selected) Color.White else palette.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = tab.label,
                                        fontSize = 9.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                        color = if (selected) Color.White else palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Clip
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Toast nổi kiểu iOS
        AnimatedVisibility(
            visible = statusToast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 64.dp, start = 18.dp, end = 18.dp)
        ) {
            val msg = statusToast.orEmpty()
            val isErr = msg.startsWith("Lỗi") || msg.contains("HTTP") || msg.startsWith("Cloud:")
            val tone = if (isErr) palette.danger else palette.accent
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = palette.cardElevated,
                border = BorderStroke(1.dp, tone.copy(alpha = 0.35f)),
                shadowElevation = 10.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (isErr) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = tone,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = msg,
                        color = palette.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalDtsPalette.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border)
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

@Composable
private fun StatusChip(label: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ConnectTab(
    scanner: NetworkScanner,
    boxes: List<AndroidBox>,
    connectedHost: String?,
    deviceBanner: String?,
    isBusy: Boolean,
    onConnect: (String, Int) -> Unit,
    onDisconnect: () -> Unit,
    onDeleteBox: (String) -> Unit,
    onRenameBox: (AndroidBox, String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val scope = rememberCoroutineScope()
    var hostInput by remember { mutableStateOf("") }
    var portInput by remember { mutableStateOf("5555") }
    var netInfo by remember { mutableStateOf(scanner.detectNetwork()) }
    var scanning by remember { mutableStateOf(false) }
    var scanProgress by remember { mutableFloatStateOf(0f) }
    val discovered = remember { mutableStateListOf<DiscoveredDevice>() }
    var renameTarget by remember { mutableStateOf<AndroidBox?>(null) }
    var renameText by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Kết nối ADB TCP/IP", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
                        Text(
                            text = "${netInfo.mode.label}${netInfo.localIp?.let { " • IP: $it" } ?: ""}",
                            fontSize = 12.sp,
                            color = palette.textSecondary
                        )
                    }
                    IconButton(onClick = { netInfo = scanner.detectNetwork() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Kiểm tra mạng", tint = palette.accent)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hostInput,
                        onValueChange = { hostInput = it },
                        label = { Text("IP TV Box") },
                        placeholder = { Text("192.168.1.100") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter(Char::isDigit) },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(88.dp)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val h = hostInput.trim()
                            val p = portInput.toIntOrNull() ?: 5555
                            if (h.isNotEmpty()) onConnect(h, p)
                        },
                        enabled = !isBusy && hostInput.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isBusy) "Đang kết nối..." else "Kết nối")
                    }
                    if (connectedHost != null) {
                        OutlinedButton(onClick = onDisconnect) { Text("Ngắt") }
                    }
                }
                if (!deviceBanner.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(deviceBanner, fontSize = 11.sp, color = palette.success, maxLines = 2)
                }
            }
        }

        item {
            GlassCard {
                Text("Dò tìm TV Box trong mạng LAN / Hotspot", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        scope.launch {
                            netInfo = scanner.detectNetwork()
                            if (netInfo.mode == NetworkScanMode.CELLULAR_ONLY || netInfo.subnetPrefix == null) return@launch
                            scanning = true
                            scanProgress = 0f
                            discovered.clear()
                            val found = scanner.scanSubnet(netInfo, portInput.toIntOrNull() ?: 5555) { scanProgress = it }
                            discovered.addAll(found)
                            scanning = false
                        }
                    },
                    enabled = !scanning && netInfo.mode != NetworkScanMode.CELLULAR_ONLY,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            netInfo.mode == NetworkScanMode.CELLULAR_ONLY -> "Chỉ có 4G/5G — Hãy bật Wi-Fi hoặc Hotspot"
                            scanning -> "Đang quét ${(scanProgress * 100).toInt()}%..."
                            else -> "Quét cổng 5555"
                        }
                    )
                }
                if (scanning) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { scanProgress }, modifier = Modifier.fillMaxWidth())
                }
                if (discovered.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    discovered.forEach { d ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    hostInput = d.host
                                    portInput = d.port.toString()
                                    onConnect(d.host, d.port)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${d.host}:${d.port}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                            StatusChip(label = "Kết nối", color = palette.accent)
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Danh sách Box đã lưu (${boxes.size})",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = palette.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        items(boxes, key = { it.id }) { box ->
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f).clickable { onConnect(box.host, box.port) }) {
                        Text(box.displayTitle, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                        Text(box.address, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = palette.textSecondary)
                        if (!box.macAddress.isNullOrBlank()) {
                            Text("MAC: ${box.macAddress}", fontSize = 11.sp, color = palette.accent)
                        }
                    }
                    Row {
                        IconButton(onClick = {
                            renameTarget = box
                            renameText = box.nickname
                        }) {
                            Icon(Icons.Default.Edit, contentDescription = "Đổi tên", tint = palette.textSecondary)
                        }
                        IconButton(onClick = { onDeleteBox(box.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Xoá", tint = palette.danger)
                        }
                    }
                }
            }
        }
    }

    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Đổi tên hiển thị Box") },
            text = {
                OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true, label = { Text("Tên mới") })
            },
            confirmButton = {
                TextButton(onClick = {
                    renameTarget?.let { onRenameBox(it, renameText.trim()) }
                    renameTarget = null
                }) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Huỷ") }
            }
        )
    }
}

@Composable
private fun CommandTab(
    connectedHost: String?,
    macros: List<ADBMacro>,
    cmdHistory: List<CommandEntry>,
    logs: List<ADBLogEntry>,
    onRunCommandResult: suspend (String) -> Result<String>,
    onClearLogs: () -> Unit,
    onJumpUtilities: () -> Unit,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    val palette = LocalDtsPalette.current
    val scope = rememberCoroutineScope()

    var subTab by remember { mutableIntStateOf(0) }
    var commandText by remember { mutableStateOf("") }
    var isRunningCmd by remember { mutableStateOf(false) }
    var liveCmdOutput by remember { mutableStateOf("") }
    var liveToolOutput by remember { mutableStateOf("") }
    var isRunningTool by remember { mutableStateOf(false) }

    // State riêng cho tab con Ứng dụng (hiển thị danh sách app thật giống iOS)
    var appCategory by remember { mutableIntStateOf(0) } // 0 = Cài đặt (-3), 1 = Hệ thống (-s)
    var userApps by remember { mutableStateOf<List<String>>(emptyList()) }
    var systemApps by remember { mutableStateOf<List<String>>(emptyList()) }
    var isLoadingApps by remember { mutableStateOf(false) }
    var appSearch by remember { mutableStateOf("") }
    var pendingClearPkg by remember { mutableStateOf<String?>(null) }
    var pendingUninstallPkg by remember { mutableStateOf<String?>(null) }

    val subTabs = listOf("Gửi lệnh", "Công cụ", "Ứng dụng", "LogADB")

    fun parsePackages(raw: String): List<String> =
        raw.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .toList()

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        onToast("Đã sao chép nội dung")
    }

    fun loadInstalledApps() {
        if (connectedHost == null || isLoadingApps) return
        scope.launch {
            isLoadingApps = true
            val uRes = onRunCommandResult("pm list packages -3")
            val sRes = onRunCommandResult("pm list packages -s")
            uRes.onSuccess { userApps = parsePackages(it) }
            sRes.onSuccess { systemApps = parsePackages(it) }
            if (uRes.isSuccess || sRes.isSuccess) {
                onToast("Đã tải ${userApps.size} app cài đặt, ${systemApps.size} app hệ thống")
            } else {
                val err = uRes.exceptionOrNull()?.message ?: sRes.exceptionOrNull()?.message ?: "Không tải được danh sách ứng dụng"
                onToast("Lỗi: $err")
            }
            isLoadingApps = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            subTabs.forEachIndexed { idx, label ->
                FilterChip(
                    selected = subTab == idx,
                    onClick = {
                        subTab = idx
                        if (idx == 2 && connectedHost != null && userApps.isEmpty() && systemApps.isEmpty() && !isLoadingApps) {
                            loadInstalledApps()
                        }
                    },
                    label = { Text(label) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        when (subTab) {
            // ===== Tab con 0: Gửi lệnh =====
            0 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        GlassCard {
                            Text(
                                text = if (connectedHost != null) "Shell trên $connectedHost" else "Chưa kết nối Box ADB",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (connectedHost != null) palette.success else palette.warning
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = commandText,
                                onValueChange = { commandText = it },
                                label = { Text("Nhập lệnh ADB shell") },
                                placeholder = { Text("getprop ro.product.model") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    val cmd = commandText.trim()
                                    if (cmd.isNotEmpty() && !isRunningCmd) {
                                        commandText = ""
                                        scope.launch {
                                            isRunningCmd = true
                                            val res = onRunCommandResult(cmd)
                                            liveCmdOutput = res.getOrElse { "Lỗi: ${it.message}" }
                                                .trim()
                                                .ifEmpty { "(OK - không có phản hồi text)" }
                                            isRunningCmd = false
                                        }
                                    }
                                },
                                enabled = connectedHost != null && commandText.isNotBlank() && !isRunningCmd,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (isRunningCmd) "Đang chạy lệnh..." else "Chạy lệnh")
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                macros.forEach { m ->
                                    AssistChip(
                                        onClick = {
                                            if (connectedHost != null && !isRunningCmd) {
                                                scope.launch {
                                                    isRunningCmd = true
                                                    val res = onRunCommandResult(m.command)
                                                    liveCmdOutput = res.getOrElse { "Lỗi: ${it.message}" }
                                                        .trim()
                                                        .ifEmpty { "(OK - không có phản hồi text)" }
                                                    isRunningCmd = false
                                                }
                                            }
                                        },
                                        label = { Text(m.title) }
                                    )
                                }
                            }
                        }
                    }

                    // Khung phản hồi CMD trực tiếp (giống liveOutputCard bên iOS)
                    item {
                        GlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Phản hồi (CMD)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = palette.textPrimary)
                                if (liveCmdOutput.isNotBlank()) {
                                    TextButton(onClick = { copyToClipboard("DTS CMD Output", liveCmdOutput) }) {
                                        Text("Copy", fontSize = 12.sp, color = palette.accent)
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.terminalBg)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = liveCmdOutput.ifBlank { "C:\\> Chưa có phản hồi từ Box." },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    color = palette.terminalGreen
                                )
                            }
                        }
                    }

                    if (cmdHistory.isNotEmpty()) {
                        item {
                            Text(
                                text = "Lịch sử lệnh (${cmdHistory.size})",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = palette.textPrimary
                            )
                        }
                    }

                    items(cmdHistory, key = { it.id }) { entry ->
                        GlassCard {
                            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    "$ ${entry.command}",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = palette.accent,
                                    modifier = Modifier.weight(1f)
                                )
                                Text("${entry.durationMs}ms", fontSize = 11.sp, color = palette.textSecondary)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = entry.output.ifBlank { "(Trống)" },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = if (entry.succeeded) palette.textPrimary else palette.danger
                            )
                        }
                    }
                }
            }

            // ===== Tab con 1: Công cụ =====
            1 -> {
                fun runTool(cmd: String) {
                    if (connectedHost == null) {
                        onToast("Hãy kết nối Box ADB trước")
                        return
                    }
                    scope.launch {
                        isRunningTool = true
                        val res = onRunCommandResult(cmd)
                        liveToolOutput = res.getOrElse { "Lỗi: ${it.message}" }
                            .trim()
                            .ifEmpty { "(Đã thực thi xong)" }
                        if (res.isSuccess) onToast("Đã chạy lệnh xong")
                        else onToast("Lỗi: ${res.exceptionOrNull()?.message}")
                        isRunningTool = false
                    }
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        GlassCard {
                            Text("Chẩn đoán sức khoẻ Box", fontWeight = FontWeight.Bold, color = palette.textPrimary)
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = {
                                    runTool("echo '--- MODEL ---'; getprop ro.product.model; echo '--- ANDROID ---'; getprop ro.build.version.release; echo '--- RAM ---'; free -m; echo '--- DISK ---'; df -h /data; echo '--- MAC ---'; cat /sys/class/net/eth0/address 2>/dev/null || cat /sys/class/net/wlan0/address")
                                },
                                enabled = connectedHost != null && !isRunningTool,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (isRunningTool) "Đang chẩn đoán..." else "Chạy chẩn đoán nhanh") }
                        }
                    }
                    if (liveToolOutput.isNotBlank()) {
                        item {
                            GlassCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Kết quả trực tiếp", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = palette.textPrimary)
                                    TextButton(onClick = { copyToClipboard("DTS Diagnostic", liveToolOutput) }) {
                                        Text("Copy", fontSize = 12.sp, color = palette.accent)
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.terminalBg)
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = liveToolOutput,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = palette.terminalGreen
                                    )
                                }
                            }
                        }
                    }
                    item {
                        GlassCard {
                            Text("Nguồn & Khởi động Box", fontWeight = FontWeight.Bold, color = palette.textPrimary)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { runTool("reboot") },
                                    enabled = connectedHost != null && !isRunningTool,
                                    modifier = Modifier.weight(1f)
                                ) { Text("Khởi động lại") }
                                OutlinedButton(
                                    onClick = { runTool("input keyevent 26") },
                                    enabled = connectedHost != null && !isRunningTool,
                                    modifier = Modifier.weight(1f)
                                ) { Text("Nút nguồn") }
                            }
                        }
                    }
                    item {
                        GlassCard {
                            Text("Đồng bộ thời gian (Việt Nam)", fontWeight = FontWeight.Bold, color = palette.textPrimary)
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = {
                                    runTool("setprop persist.sys.timezone Asia/Ho_Chi_Minh; settings put global auto_time 1; date")
                                },
                                enabled = connectedHost != null && !isRunningTool,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Đặt múi giờ Asia/Ho_Chi_Minh") }
                        }
                    }
                    item {
                        GlassCard {
                            Text("Launcher & Tiện ích nâng cao", fontWeight = FontWeight.Bold, color = palette.textPrimary)
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(onClick = onJumpUtilities, modifier = Modifier.fillMaxWidth()) {
                                Text("Mở tab Tiện ích")
                            }
                        }
                    }
                }
            }

            // ===== Tab con 2: Ứng dụng (hiển thị danh sách app & 4 nút thao tác giống iOS) =====
            2 -> {
                val sourceList = if (appCategory == 0) userApps else systemApps
                val q = appSearch.trim().lowercase()
                val filtered = if (q.isEmpty()) sourceList else sourceList.filter { it.lowercase().contains(q) }

                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Ứng dụng trên Box", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                            Button(
                                onClick = { loadInstalledApps() },
                                enabled = connectedHost != null && !isLoadingApps,
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(if (isLoadingApps) "Đang tải…" else "Làm mới", fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Cài đặt (${userApps.size})", "Hệ thống (${systemApps.size})").forEachIndexed { idx, label ->
                                val active = appCategory == idx
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { appCategory = idx },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (active) palette.accent else palette.inputBg
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (active) Color.White else palette.textPrimary,
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        maxLines = 1,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = appSearch,
                            onValueChange = { appSearch = it },
                            placeholder = { Text("Tìm tên package (vd: youtube, netflix…)") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (filtered.isEmpty()) {
                        GlassCard {
                            Text(
                                text = when {
                                    connectedHost == null -> "Hãy kết nối ADB trước."
                                    isLoadingApps -> "Đang tải danh sách ứng dụng từ Box…"
                                    sourceList.isEmpty() -> "Bấm Làm mới để liệt kê ứng dụng ${if (appCategory == 0) "cài đặt" else "hệ thống"} trên Box."
                                    else -> "Không tìm thấy ứng dụng khớp từ khoá \"$appSearch\"."
                                },
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filtered, key = { it }) { pkg ->
                                GlassCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = pkg,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        StatusChip(
                                            label = if (appCategory == 0) "Cài đặt" else "Hệ thống",
                                            color = if (appCategory == 0) palette.accent else palette.warning
                                        )
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        AppActionBtn("Mở", palette.accent, Modifier.weight(1f)) {
                                            scope.launch {
                                                val res = onRunCommandResult("monkey -p $pkg -c android.intent.category.LAUNCHER 1")
                                                onToast(if (res.isSuccess) "Đã mở $pkg" else "Lỗi mở $pkg: ${res.exceptionOrNull()?.message}")
                                            }
                                        }
                                        AppActionBtn("Ép dừng", palette.warning, Modifier.weight(1f)) {
                                            scope.launch {
                                                val res = onRunCommandResult("am force-stop $pkg")
                                                onToast(if (res.isSuccess) "Đã ép dừng $pkg" else "Lỗi: ${res.exceptionOrNull()?.message}")
                                            }
                                        }
                                        AppActionBtn("Xoá DL", palette.textSecondary, Modifier.weight(1f)) {
                                            pendingClearPkg = pkg
                                        }
                                        AppActionBtn("Gỡ", palette.danger, Modifier.weight(1f)) {
                                            pendingUninstallPkg = pkg
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ===== Tab con 3: LogADB =====
            3 -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Nhật ký ADB (${logs.size})", fontWeight = FontWeight.Bold, color = palette.textPrimary)
                    TextButton(onClick = onClearLogs) { Text("Xoá log") }
                }
                val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(logs, key = { it.id }) { l ->
                        Text(
                            text = "[${fmt.format(Date(l.timestamp))}] [${l.level.tag}] ${l.message}",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = when (l.level) {
                                ADBLogLevel.ERR -> palette.danger
                                ADBLogLevel.WARN -> palette.warning
                                ADBLogLevel.CMD -> palette.accent
                                else -> palette.textPrimary
                            }
                        )
                    }
                }
            }
        }
    }

    pendingClearPkg?.let { pkg ->
        AlertDialog(
            onDismissRequest = { pendingClearPkg = null },
            title = { Text("Xoá dữ liệu ứng dụng?") },
            text = { Text("Bạn có chắc muốn xoá toàn bộ dữ liệu & cache của \"$pkg\"?") },
            confirmButton = {
                Button(onClick = {
                    val target = pkg
                    pendingClearPkg = null
                    scope.launch {
                        val res = onRunCommandResult("pm clear $target")
                        onToast(if (res.isSuccess) "Đã xoá dữ liệu $target" else "Lỗi: ${res.exceptionOrNull()?.message}")
                    }
                }) { Text("Xoá dữ liệu") }
            },
            dismissButton = { TextButton(onClick = { pendingClearPkg = null }) { Text("Huỷ") } }
        )
    }

    pendingUninstallPkg?.let { pkg ->
        AlertDialog(
            onDismissRequest = { pendingUninstallPkg = null },
            title = { Text("Gỡ cài đặt ứng dụng?") },
            text = { Text("Bạn có chắc muốn gỡ \"$pkg\" khỏi TV Box?") },
            confirmButton = {
                Button(
                    onClick = {
                        val target = pkg
                        pendingUninstallPkg = null
                        scope.launch {
                            val res = onRunCommandResult("pm uninstall $target")
                            if (res.isSuccess) {
                                userApps = userApps.filterNot { it == target }
                                systemApps = systemApps.filterNot { it == target }
                                onToast("Đã gỡ $target")
                            } else {
                                onToast("Lỗi gỡ $target: ${res.exceptionOrNull()?.message}")
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger)
                ) { Text("Gỡ cài đặt") }
            },
            dismissButton = { TextButton(onClick = { pendingUninstallPkg = null }) { Text("Huỷ") } }
        )
    }
}

@Composable
private fun AppActionBtn(
    title: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(7.dp),
        color = color.copy(alpha = 0.12f)
    ) {
        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = color,
            modifier = Modifier.padding(vertical = 6.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 1
        )
    }
}

@Composable
private fun UtilitiesTab(
    connectedHost: String?,
    onRunCommand: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val context = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GlassCard {
                Text("tvOS / tvMacOS Launcher", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
                Text(
                    "techgenius1/tvOS-Launcher (Android 7.0+) — giao diện kiểu Apple TV cho Android Box.",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (connectedHost == null) {
                                onToast("Hãy kết nối Box trước khi đặt Launcher")
                            } else {
                                onRunCommand("cmd package set-home-activity com.techgenius.tvoslauncher/.MainActivity")
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Đặt làm mặc định") }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/techgenius1/tvOS-Launcher/releases/latest"))
                            context.startActivity(intent)
                        }
                    ) { Text("Tải APK") }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        if (connectedHost != null) {
                            onRunCommand("pm uninstall com.techgenius.tvoslauncher; cmd package resolve-activity --brief -c android.intent.category.HOME")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Gỡ & Khôi phục gốc") }
            }
        }
        item {
            GlassCard {
                Text("Đổi Launcher mặc định", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        if (connectedHost != null) onRunCommand("am start -a android.settings.HOME_SETTINGS")
                        else onToast("Hãy kết nối Box trước")
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Mở chọn Launcher trên TV Box") }
            }
        }
        item {
            GlassCard {
                Text("CleanYourTV (Dọn rác Android Box)", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Text("Dọn cache ứng dụng và tối ưu bộ nhớ Box qua ADB.", fontSize = 12.sp, color = palette.textSecondary)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (connectedHost != null) onRunCommand("pm trim-caches 999G; am kill-all")
                        else onToast("Hãy kết nối Box trước")
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Dọn cache & giải phóng RAM") }
            }
        }
    }
}

@Composable
private fun InstallTab(
    boxStore: BoxStore,
    firebaseSync: FirebaseTeamSync,
    locationService: LocationService,
    adbClient: DirectADBClient,
    connectedHost: String?,
    installations: List<BoxInstallation>,
    history: List<InstallationHistoryEntry>,
    displayName: String,
    onDataChanged: () -> Unit,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var subTab by remember { mutableIntStateOf(0) } // 0: Nhập mới | 1: Danh sách | 2: Nhóm
    val unseenCount by firebaseSync.unseenRemoteCount.collectAsState()

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val listLabel = if (unseenCount > 0) "Danh sách (${installations.size}) • +$unseenCount" else "Danh sách (${installations.size})"
            listOf("Nhập mới", listLabel, "Nhóm").forEachIndexed { idx, label ->
                FilterChip(
                    selected = subTab == idx,
                    onClick = {
                        subTab = idx
                        if (idx == 1) firebaseSync.clearUnseenRemote()
                    },
                    label = { Text(label, maxLines = 1, fontSize = 11.sp) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        when (subTab) {
            0 -> InstallNewForm(
                context = context,
                boxStore = boxStore,
                locationService = locationService,
                adbClient = adbClient,
                connectedHost = connectedHost,
                displayName = displayName,
                onSaved = {
                    onDataChanged()
                    onToast("Đã lưu bản lắp đặt mới")
                },
                onToast = onToast
            )

            1 -> InstallListView(
                boxStore = boxStore,
                installations = installations,
                history = history,
                displayName = displayName,
                onDataChanged = onDataChanged,
                onToast = onToast
            )

            2 -> TeamGroupView(
                context = context,
                boxStore = boxStore,
                firebaseSync = firebaseSync,
                installations = installations,
                history = history,
                onToast = onToast
            )
        }
    }
}

@Composable
private fun InstallNewForm(
    context: Context,
    boxStore: BoxStore,
    locationService: LocationService,
    adbClient: DirectADBClient,
    connectedHost: String?,
    displayName: String,
    onSaved: () -> Unit,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val scope = rememberCoroutineScope()

    var address by remember { mutableStateOf("") }
    var lat by remember { mutableStateOf<Double?>(null) }
    var lon by remember { mutableStateOf<Double?>(null) }
    var room by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var selectedService by remember { mutableStateOf(BoxServiceType.INTERNATIONAL) }
    var email by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var gpsLoading by remember { mutableStateOf(false) }
    var showLiveScanner by remember { mutableStateOf(false) }
    var photoUris by remember { mutableStateOf<List<String>>(emptyList()) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && photoUris.size < 2) {
            photoUris = photoUris + uri.toString()
            onToast("Đã đính kèm ảnh (${photoUris.size}/2)")
        }
    }

    val isDup = remember(mac) { boxStore.isDuplicateMac(mac) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.any { it }) {
            scope.launch {
                gpsLoading = true
                val res = locationService.getCurrentAddress()
                gpsLoading = false
                if (res != null) {
                    lat = res.latitude
                    lon = res.longitude
                    if (!res.addressText.isNullOrBlank()) {
                        address = res.addressText
                    } else {
                        onToast("Đã lưu toạ độ ngầm nhưng chưa giải mã được tên đường — hãy nhập địa chỉ tay.")
                    }
                } else {
                    onToast("Không lấy được vị trí GPS")
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GlassCard {
            Text("Lắp đặt mới", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
            Spacer(Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Địa chỉ lắp đặt *") },
                    modifier = Modifier.weight(1f),
                    maxLines = 2
                )
                IconButton(onClick = {
                    val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (hasFine) {
                        scope.launch {
                            gpsLoading = true
                            val res = locationService.getCurrentAddress()
                            gpsLoading = false
                            if (res != null) {
                                lat = res.latitude
                                lon = res.longitude
                                if (!res.addressText.isNullOrBlank()) address = res.addressText
                                else onToast("Chưa giải mã được tên đường — toạ độ GPS đã lưu ngầm.")
                            } else {
                                onToast("Chưa có vị trí GPS")
                            }
                        }
                    } else {
                        permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                }) {
                    if (gpsLoading) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.MyLocation, contentDescription = "Lấy GPS", tint = palette.accent)
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = room, onValueChange = { room = it }, label = { Text("Số phòng (tuỳ chọn)") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = mac,
                onValueChange = { mac = it },
                label = { Text("Địa chỉ MAC *") },
                placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                singleLine = true,
                isError = isDup,
                modifier = Modifier.fillMaxWidth()
            )
            if (isDup) {
                Text("Cảnh báo: MAC này đã tồn tại trong danh sách đang hoạt động!", fontSize = 11.sp, color = palette.danger)
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { showLiveScanner = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Quét QR/MAC", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = {
                        if (connectedHost == null) {
                            onToast("Chưa kết nối ADB với TV Box")
                        } else {
                            scope.launch {
                                runCatching {
                                    val fetchedMac = adbClient.shell("cat /sys/class/net/eth0/address 2>/dev/null || cat /sys/class/net/wlan0/address").trim()
                                    val model = adbClient.shell("getprop ro.product.model").trim()
                                    val ver = adbClient.shell("getprop ro.build.version.release").trim()
                                    if (fetchedMac.contains(":")) mac = fetchedMac.uppercase()
                                    val info = listOfNotNull(model.takeIf { it.isNotBlank() }, ver.takeIf { it.isNotBlank() }?.let { "Android $it" }).joinToString(" • ")
                                    if (info.isNotBlank() && !note.contains(info)) {
                                        note = if (note.isBlank()) info else "$note | $info"
                                    }
                                    onToast("Đã lấy thông tin từ Box: ${fetchedMac.uppercase()}")
                                }.onFailure { onToast("Không đọc được từ Box: ${it.message}") }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Lấy từ Box", fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("Chọn dịch vụ", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = palette.textPrimary)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BoxServiceType.entries.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        pair.forEach { svc ->
                            val selected = selectedService == svc
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { selectedService = svc },
                                color = if (selected) palette.accent else palette.accentSoft,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = svc.label,
                                    color = if (selected) Color.White else palette.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Email khách hàng") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Ghi chú") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("Khách hẹn lắp lại", "Dây HDMI lỗi", "Nguồn yếu", "Mạng chập chờn").forEach { tag ->
                    AssistChip(
                        onClick = {
                            note = if (note.isBlank()) tag else if (note.contains(tag)) note else "$note, $tag"
                        },
                        label = { Text(tag, fontSize = 11.sp) }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { photoPicker.launch("image/*") },
                    enabled = photoUris.size < 2
                ) {
                    Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Đính kèm ảnh (${photoUris.size}/2)", fontSize = 12.sp)
                }
                if (photoUris.isNotEmpty()) {
                    TextButton(onClick = { photoUris = emptyList() }) { Text("Xoá ảnh", fontSize = 11.sp, color = palette.danger) }
                }
            }

            Spacer(Modifier.height(12.dp))
            if (showLiveScanner) {
                LiveMACScannerDialog(
                    onDetected = { scanned ->
                        mac = scanned
                        showLiveScanner = false
                        onToast("Đã nhận diện MAC: $scanned")
                    },
                    onDismiss = { showLiveScanner = false }
                )
            }

            Button(
                onClick = {
                    val normMac = boxStore.normalizeMac(mac)
                    if (address.isBlank() || normMac.isBlank()) {
                        onToast("Vui lòng nhập đầy đủ Địa chỉ và MAC")
                        return@Button
                    }
                    boxStore.addInstallation(
                        BoxInstallation(
                            actionType = InstallationActionType.NEW_INSTALL,
                            address = address.trim(),
                            macAddress = normMac,
                            service = selectedService,
                            room = room.trim().ifBlank { null },
                            email = email.trim().ifBlank { null },
                            note = note.trim().ifBlank { null },
                            latitude = lat,
                            longitude = lon,
                            photoUris = photoUris.takeIf { it.isNotEmpty() }
                        ),
                        updatedBy = displayName
                    )
                    address = ""
                    room = ""
                    mac = ""
                    email = ""
                    note = ""
                    lat = null
                    lon = null
                    photoUris = emptyList()
                    onSaved()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Lưu bản lắp đặt")
            }
        }
    }
}

@Composable
private fun InstallListView(
    boxStore: BoxStore,
    installations: List<BoxInstallation>,
    history: List<InstallationHistoryEntry>,
    displayName: String,
    onDataChanged: () -> Unit,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val context = LocalContext.current
    var filterIdx by remember { mutableIntStateOf(0) } // 0..3 services, 4 = Đã thu hồi
    var searchQuery by remember { mutableStateOf("") }
    var dateFilterIdx by remember { mutableIntStateOf(0) } // 0: Tất cả, 1: Hôm nay, 2: 7 ngày, 3: 30 ngày
    var actionTarget by remember { mutableStateOf<BoxInstallation?>(null) }
    var editTarget by remember { mutableStateOf<BoxInstallation?>(null) }
    var showHistory by remember { mutableStateOf(false) }

    val nowMs = System.currentTimeMillis()
    val filteredByDate = installations.filter { item ->
        when (dateFilterIdx) {
            1 -> nowMs - item.installedAt <= 86_400_000L
            2 -> nowMs - item.installedAt <= 7 * 86_400_000L
            3 -> nowMs - item.installedAt <= 30 * 86_400_000L
            else -> true
        }
    }.filter { item ->
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) true
        else item.macAddress.lowercase().contains(q) ||
            item.address.lowercase().contains(q) ||
            item.room.orEmpty().lowercase().contains(q) ||
            item.email.orEmpty().lowercase().contains(q) ||
            item.note.orEmpty().lowercase().contains(q)
    }

    val qte = filteredByDate.filter { it.actionType != InstallationActionType.RETRIEVE && it.service == BoxServiceType.INTERNATIONAL }
    val nhat = filteredByDate.filter { it.actionType != InstallationActionType.RETRIEVE && it.service == BoxServiceType.JAPANESE }
    val newhome = filteredByDate.filter { it.actionType != InstallationActionType.RETRIEVE && it.service == BoxServiceType.NEWHOME }
    val sakura = filteredByDate.filter { it.actionType != InstallationActionType.RETRIEVE && it.service == BoxServiceType.SAKURA }
    val retrieved = filteredByDate.filter { it.actionType == InstallationActionType.RETRIEVE }

    val currentList = when (filterIdx) {
        0 -> qte
        1 -> nhat
        2 -> newhome
        3 -> sakura
        else -> retrieved
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Tìm MAC, địa chỉ, phòng, email, ghi chú…", fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("Tất cả", "Hôm nay", "7 ngày", "30 ngày").forEachIndexed { idx, lbl ->
                FilterChip(selected = dateFilterIdx == idx, onClick = { dateFilterIdx = idx }, label = { Text(lbl, fontSize = 11.sp) })
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                "Quốc tế (${qte.size})",
                "Nhật (${nhat.size})",
                "Newhome (${newhome.size})",
                "Sakura (${sakura.size})",
                "Đã thu hồi (${retrieved.size})"
            ).forEachIndexed { i, title ->
                FilterChip(selected = filterIdx == i, onClick = { filterIdx = i }, label = { Text(title, fontSize = 11.sp) })
            }
            AssistChip(onClick = { showHistory = true }, label = { Text("Nhật ký (${history.size})", fontSize = 11.sp) })
        }
        Spacer(Modifier.height(6.dp))

        if (currentList.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Chưa có dữ liệu trong mục này", color = palette.textSecondary, fontSize = 13.sp)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(currentList, key = { it.id }) { item ->
                    GlassCard(modifier = Modifier.clickable { actionTarget = item }) {
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text(item.macAddress, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = palette.accent, fontSize = 14.sp)
                            StatusChip(
                                label = item.actionType.label,
                                color = if (item.actionType == InstallationActionType.RETRIEVE) palette.danger else palette.success
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(item.address, fontSize = 13.sp, color = palette.textPrimary, maxLines = 2)
                        val meta = listOfNotNull(
                            item.service.shortLabel,
                            item.room?.let { "Phòng $it" },
                            item.email
                        ).joinToString(" • ")
                        Text(meta, fontSize = 11.sp, color = palette.textSecondary)
                    }
                }
            }
        }
    }

    // Action Sheet (mẫu 2)
    actionTarget?.let { target ->
        val isRetrieved = target.actionType == InstallationActionType.RETRIEVE
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text(target.macAddress, fontFamily = FontFamily.Monospace) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        editTarget = target
                        actionTarget = null
                    }, modifier = Modifier.fillMaxWidth()) { Text("Sửa thông tin") }

                    if (!isRetrieved) {
                        BoxServiceType.entries.filter { it != target.service }.forEach { newSvc ->
                            TextButton(onClick = {
                                boxStore.updateInstallation(
                                    target.copy(
                                        actionType = InstallationActionType.SWITCH_SERVICE,
                                        previousService = target.service,
                                        service = newSvc
                                    ),
                                    summary = "Chuyển dịch vụ ${target.service.shortLabel} → ${newSvc.shortLabel}",
                                    updatedBy = displayName
                                )
                                onDataChanged()
                                onToast("Đã chuyển sang ${newSvc.shortLabel}")
                                actionTarget = null
                            }, modifier = Modifier.fillMaxWidth()) { Text("Đổi sang ${newSvc.shortLabel}") }
                        }
                        TextButton(onClick = {
                            boxStore.updateInstallation(
                                target.copy(actionType = InstallationActionType.RETRIEVE),
                                summary = "Thu hồi box",
                                updatedBy = displayName
                            )
                            onDataChanged()
                            onToast("Đã chuyển sang mục Đã thu hồi")
                            actionTarget = null
                        }, modifier = Modifier.fillMaxWidth()) { Text("Thu hồi box", color = palette.warning) }
                    } else {
                        Text("Box đã thu hồi — đã khoá đổi dịch vụ & thay thế box lỗi.", fontSize = 12.sp, color = palette.warning)
                    }

                    if (target.hasLocation) {
                        TextButton(onClick = {
                            val uri = Uri.parse("https://maps.google.com/?q=${target.latitude},${target.longitude}")
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                            actionTarget = null
                        }, modifier = Modifier.fillMaxWidth()) { Text("Mở vị trí trên Google Maps") }
                    }

                    TextButton(onClick = {
                        boxStore.deleteInstallation(target.id, displayName)
                        onDataChanged()
                        onToast("Đã xoá bản lắp đặt")
                        actionTarget = null
                    }, modifier = Modifier.fillMaxWidth()) { Text("Xoá", color = palette.danger) }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionTarget = null }) { Text("Đóng") }
            }
        )
    }

    // Edit Modal (mẫu 1)
    editTarget?.let { target ->
        var mac by remember { mutableStateOf(target.macAddress) }
        var addr by remember { mutableStateOf(target.address) }
        var room by remember { mutableStateOf(target.room.orEmpty()) }
        var email by remember { mutableStateOf(target.email.orEmpty()) }
        var note by remember { mutableStateOf(target.note.orEmpty()) }
        var showEditLiveScan by remember { mutableStateOf(false) }
        val isDup = remember(mac) { boxStore.isDuplicateMac(mac, excludeId = target.id) }
        if (showEditLiveScan) {
            LiveMACScannerDialog(
                onDetected = { scanned -> mac = scanned; showEditLiveScan = false },
                onDismiss = { showEditLiveScan = false }
            )
        }

        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("Chỉnh sửa thông tin Box") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("MAC") }, singleLine = true, isError = isDup, modifier = Modifier.weight(1f))
                        IconButton(onClick = { showEditLiveScan = true }) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = "Quét MAC", tint = palette.accent)
                        }
                    }
                    if (isDup) Text("MAC trùng với box khác!", fontSize = 11.sp, color = palette.danger)
                    OutlinedTextField(value = addr, onValueChange = { addr = it }, label = { Text("Địa chỉ") })
                    OutlinedTextField(value = room, onValueChange = { room = it }, label = { Text("Phòng") }, singleLine = true)
                    OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true)
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Ghi chú") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    val newMac = boxStore.normalizeMac(mac)
                    boxStore.updateInstallation(
                        target.copy(
                            macAddress = newMac,
                            oldMacAddress = if (newMac != target.macAddress) target.macAddress else target.oldMacAddress,
                            address = addr.trim(),
                            room = room.trim().ifBlank { null },
                            email = email.trim().ifBlank { null },
                            note = note.trim().ifBlank { null }
                        ),
                        summary = "Cập nhật thông tin",
                        updatedBy = displayName
                    )
                    onDataChanged()
                    onToast("Đã cập nhật")
                    editTarget = null
                }) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = { editTarget = null }) { Text("Huỷ") }
            }
        )
    }

    // Nhật ký thay đổi
    if (showHistory) {
        val fmt = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale("vi", "VN")) }
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text("Nhật ký thay đổi (${history.size})") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(history, key = { it.id }) { h ->
                        Column {
                            Text("${fmt.format(Date(h.timestamp))} • ${h.updatedBy ?: "Ẩn danh"}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                            Text("${h.macAddress}: ${h.summary}", fontSize = 12.sp, color = palette.textPrimary)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHistory = false }) { Text("Đóng") } }
        )
    }
}

@Composable
private fun TeamGroupView(
    context: Context,
    boxStore: BoxStore,
    firebaseSync: FirebaseTeamSync,
    installations: List<BoxInstallation>,
    history: List<InstallationHistoryEntry>,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val scope = rememberCoroutineScope()

    val teamCode by firebaseSync.teamCode.collectAsState()
    val teamName by firebaseSync.teamName.collectAsState()
    val isOwner by firebaseSync.isOwner.collectAsState()
    val adminPin by firebaseSync.adminPin.collectAsState()
    val ownedTeams by firebaseSync.ownedTeams.collectAsState()
    val members by firebaseSync.members.collectAsState()
    val isSyncing by firebaseSync.isSyncing.collectAsState()
    val pendingQueue by firebaseSync.pendingQueueCount.collectAsState()
    var kickTarget by remember { mutableStateOf<TeamMember?>(null) }
    var transferTarget by remember { mutableStateOf<TeamMember?>(null) }
    val lastSyncText by firebaseSync.lastSyncText.collectAsState()
    val lastError by firebaseSync.lastError.collectAsState()

    var newTeamName by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (teamCode.isNotBlank()) {
            GlassCard {
                Text("Nhóm đang hoạt động", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(teamName, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = palette.accent)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Mã nhóm: $teamCode", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                    TextButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("DTS Team Code", teamCode))
                        onToast("Đã sao chép mã nhóm $teamCode")
                    }) { Text("Sao chép") }
                }
                if (isOwner && adminPin.isNotBlank()) {
                    Text("PIN Trưởng nhóm: $adminPin", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = palette.warning)
                }
                Text(lastSyncText, fontSize = 12.sp, color = palette.textSecondary)
                if (pendingQueue > 0) {
                    Text("Đang chờ đẩy lên Cloud: $pendingQueue thay đổi (Offline Queue)", fontSize = 11.sp, color = palette.warning, fontWeight = FontWeight.SemiBold)
                }
                if (!lastError.isNullOrBlank()) {
                    Text(lastError.orEmpty(), fontSize = 11.sp, color = palette.danger)
                }
                Spacer(Modifier.height(8.dp))
                if (isOwner) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                firebaseSync.rotateTeamCode(installations, history)
                                    .onSuccess { onToast(it) }
                                    .onFailure { onToast(it.message ?: "Lỗi đổi mã") }
                            }
                        },
                        enabled = !isSyncing,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Đổi mã mời 6 số (thu hồi mã cũ)", fontSize = 12.sp) }
                    Spacer(Modifier.height(6.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                firebaseSync.syncNow(
                                    getLocalInstallations = { boxStore.installations.value },
                                    getLocalHistory = { boxStore.history.value },
                                    onMergeRemote = { remote ->
                                        withContext(Dispatchers.Main) {
                                            boxStore.mergeFromCloud(remote.installations, remote.history)
                                        }
                                    }
                                ).onSuccess { onToast(it) }
                                    .onFailure { onToast(it.message ?: "Lỗi đồng bộ Firebase") }
                            }
                        },
                        enabled = !isSyncing,
                        modifier = Modifier.weight(1f)
                    ) { Text(if (isSyncing) "Đang đồng bộ..." else "Đồng bộ ngay") }
                    OutlinedButton(onClick = { firebaseSync.leaveTeam() }) { Text("Rời nhóm") }
                }
            }
        }

        if (teamCode.isNotBlank()) {
            GlassCard {
                Text("Thành viên nhóm (${members.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Spacer(Modifier.height(6.dp))
                if (members.isEmpty()) {
                    Text("Chưa tải được danh sách thành viên — hãy bấm Đồng bộ ngay.", fontSize = 12.sp, color = palette.textSecondary)
                } else {
                    members.forEach { m ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = m.displayName + if (m.uid == firebaseSync.currentUid) " (Bạn)" else "",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = "${if (m.isOwner) "Trưởng nhóm" else "Thành viên"} • ${firebaseSync.formatLastActive(m.lastActiveAt)}",
                                    fontSize = 11.sp,
                                    color = if (m.isOwner) palette.warning else palette.accent
                                )
                            }
                            if (isOwner && !m.isOwner && m.uid != firebaseSync.currentUid) {
                                Row {
                                    TextButton(onClick = { transferTarget = m }) {
                                        Text("Trao quyền", color = palette.accent, fontSize = 11.sp)
                                    }
                                    TextButton(onClick = { kickTarget = m }) {
                                        Text("Kích", color = palette.danger, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        transferTarget?.let { target ->
            AlertDialog(
                onDismissRequest = { transferTarget = null },
                title = { Text("Chuyển quyền Trưởng nhóm") },
                text = { Text("Chuyển quyền Trưởng nhóm cho \"${target.displayName}\"? Bạn sẽ trở thành Thành viên.") },
                confirmButton = {
                    Button(onClick = {
                        scope.launch {
                            firebaseSync.transferOwnership(target, installations, history)
                                .onSuccess { onToast(it) }
                                .onFailure { onToast(it.message ?: "Lỗi chuyển quyền") }
                            transferTarget = null
                        }
                    }) { Text("Xác nhận") }
                },
                dismissButton = { TextButton(onClick = { transferTarget = null }) { Text("Huỷ") } }
            )
        }

        kickTarget?.let { target ->
            AlertDialog(
                onDismissRequest = { kickTarget = null },
                title = { Text("Kích thành viên") },
                text = { Text("Bạn có chắc muốn mời \"${target.displayName}\" ra khỏi nhóm? Người này sẽ tự động rời nhóm trong vài giây.") },
                confirmButton = {
                    Button(
                        onClick = {
                            scope.launch {
                                firebaseSync.kickMember(target, installations, history)
                                    .onSuccess { onToast(it) }
                                    .onFailure { onToast(it.message ?: "Lỗi kích thành viên") }
                                kickTarget = null
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.danger)
                    ) { Text("Kích ra") }
                },
                dismissButton = {
                    TextButton(onClick = { kickTarget = null }) { Text("Huỷ") }
                }
            )
        }

        if (!lastError.isNullOrBlank() && teamCode.isBlank()) {
            GlassCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = palette.danger, modifier = Modifier.size(18.dp))
                    Text(
                        text = lastError.orEmpty(),
                        fontSize = 12.sp,
                        color = palette.danger,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        GlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Vào nhóm bằng mã 6 chữ số", fontWeight = FontWeight.Bold, color = palette.textPrimary)
                StatusChip(
                    label = if (firebaseSync.isOnline()) "Cloud: ${firebaseSync.effectiveProjectId}" else "Offline",
                    color = if (firebaseSync.isOnline()) palette.success else palette.warning
                )
            }
            if (teamCode.isNotBlank()) {
                Text("Bạn đang ở nhóm $teamCode — hãy rời nhóm trước khi vào nhóm khác.", fontSize = 12.sp, color = palette.warning)
            } else {
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = joinCode,
                    onValueChange = { joinCode = it.filter(Char::isDigit).take(6) },
                    label = { Text("Mã 6 số") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        scope.launch {
                            firebaseSync.joinTeam(joinCode)
                                .onSuccess { payload ->
                                    boxStore.mergeFromCloud(payload.installations, payload.history)
                                    joinCode = ""
                                    // Đẩy lại danh sách đã gộp lên Cloud để cập nhật thành viên & dữ liệu
                                    firebaseSync.pushChanges(boxStore.installations.value, boxStore.history.value)
                                    onToast("Đã vào nhóm ${payload.teamName} (${payload.installations.size} box)")
                                }
                                .onFailure { onToast(it.message ?: "Lỗi vào nhóm") }
                        }
                    },
                    enabled = joinCode.length == 6 && !isSyncing,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (isSyncing) "Đang kết nối..." else "Tham gia nhóm") }
            }
        }

        GlassCard {
            Text("Tạo nhóm mới (tạo được nhiều nhóm)", fontWeight = FontWeight.Bold, color = palette.textPrimary)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = newTeamName,
                onValueChange = { newTeamName = it },
                label = { Text("Tên nhóm") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    scope.launch {
                        firebaseSync.createTeam(newTeamName, installations, history)
                            .onSuccess { info ->
                                newTeamName = ""
                                onToast("Đã tạo nhóm ${info.name} (Mã: ${info.code})")
                            }
                            .onFailure { onToast(it.message ?: "Lỗi tạo nhóm") }
                    }
                },
                enabled = !isSyncing,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Tạo nhóm mới") }
        }

        if (ownedTeams.isNotEmpty()) {
            GlassCard {
                Text("Các nhóm bạn đã tạo (${ownedTeams.size})", fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Spacer(Modifier.height(6.dp))
                ownedTeams.forEach { t ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { firebaseSync.switchToOwnedTeam(t) }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(t.name, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                            Text("Mã: ${t.code} • PIN: ${t.adminPin}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = palette.textSecondary)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusChip(label = if (t.code == teamCode) "Đang mở" else "Mở", color = palette.accent)
                            if (t.code != teamCode) {
                                IconButton(onClick = { firebaseSync.deleteOwnedTeam(t.code); onToast("Đã ẩn nhóm ${t.name}") }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Xoá nhóm", tint = palette.danger, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupTab(
    context: Context,
    boxStore: BoxStore,
    boxes: List<AndroidBox>,
    installations: List<BoxInstallation>,
    history: List<InstallationHistoryEntry>,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val scope = rememberCoroutineScope()

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                boxStore.importJson(raw).onSuccess { onToast(it) }.onFailure { onToast(it.message ?: "Lỗi đọc JSON") }
            }
        }
    }

    fun shareFile(file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Chia sẻ file DTS"))
    }

    val activeBoxes = installations.filter { it.actionType != InstallationActionType.RETRIEVE }
    val retrievedCount = installations.count { it.actionType == InstallationActionType.RETRIEVE }
    val todayCount = installations.count { System.currentTimeMillis() - it.installedAt <= 86_400_000L }
    val weekCount = installations.count { System.currentTimeMillis() - it.installedAt <= 7 * 86_400_000L }
    val memberStats = history.groupBy { it.updatedBy?.ifBlank { "Ẩn danh" } ?: "Ẩn danh" }
        .map { (name, items) -> name to items.size }
        .sortedByDescending { it.second }

    fun buildShiftSummary(): String {
        val dateStr = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("vi", "VN")).format(Date())
        val bySvc = BoxServiceType.entries.joinToString("\n") { svc ->
            "• ${svc.label}: ${activeBoxes.count { it.service == svc }}"
        }
        val byMem = memberStats.take(5).joinToString("\n") { (n, c) -> "• $n: $c thao tác" }
        return buildString {
            appendLine("BÁO CÁO CA LÀM VIỆC DTS ($dateStr)")
            appendLine("- Hôm nay: $todayCount | 7 ngày: $weekCount | Tổng: ${installations.size}")
            appendLine("- Đang chạy: ${activeBoxes.size} | Đã thu hồi: $retrievedCount")
            appendLine("Theo dịch vụ:")
            appendLine(bySvc)
            if (byMem.isNotBlank()) {
                appendLine("Theo thành viên:")
                appendLine(byMem)
            }
        }.trim()
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard {
            Text("Thống kê nhanh", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
            Spacer(Modifier.height(6.dp))
            Text("Hôm nay: $todayCount • 7 ngày: $weekCount • Đã thu hồi: $retrievedCount", fontSize = 12.sp, color = palette.textSecondary)
            Spacer(Modifier.height(8.dp))
            BoxServiceType.entries.forEach { svc ->
                val count = activeBoxes.count { it.service == svc }
                val ratio = if (activeBoxes.isNotEmpty()) count.toFloat() / activeBoxes.size.toFloat() else 0f
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(svc.shortLabel, fontSize = 12.sp, color = palette.textPrimary)
                    Text("$count", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                }
                LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)))
            }
            if (memberStats.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Hoạt động theo thành viên", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = palette.textPrimary)
                memberStats.take(5).forEach { (name, count) ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(name, fontSize = 12.sp, color = palette.textSecondary)
                        Text("$count thao tác", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("DTS Shift Summary", buildShiftSummary()))
                        onToast("Đã sao chép tổng kết ca làm việc")
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Copy tổng kết", fontSize = 12.sp) }
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, buildShiftSummary())
                        }
                        context.startActivity(Intent.createChooser(intent, "Gửi báo cáo ca"))
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Gửi Zalo/Tele", fontSize = 12.sp) }
            }
        }

        GlassCard {
            Text("Xuất báo cáo Excel (.xlsx)", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
            Text("4 sheet: BaoCao ADB, BaoCao LapDat, NhatKy ThayDoi, ThongKe.", fontSize = 12.sp, color = palette.textSecondary)
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    scope.launch {
                        val file = withContext(Dispatchers.IO) {
                            XLSXExporter.export(context, boxes, installations, history)
                        }
                        shareFile(file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Xuất & Chia sẻ .xlsx")
            }
        }

        GlassCard {
            Text("Sao lưu & Khôi phục JSON (v4)", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
            Text("Tương thích 2 chiều giữa DTS Android và DTS iOS.", fontSize = 12.sp, color = palette.textSecondary)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                        val f = File(dir, "DTS_Backup_${System.currentTimeMillis()}.json")
                        f.writeText(boxStore.exportJson())
                        shareFile(f, "application/json")
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Xuất JSON") }
                OutlinedButton(
                    onClick = { importLauncher.launch("application/json") },
                    modifier = Modifier.weight(1f)
                ) { Text("Nhập JSON") }
            }
        }
    }
}

@Composable
private fun AboutTab(
    displayName: String,
    onSaveDisplayName: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    var nameInput by remember(displayName) { mutableStateOf(displayName) }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard {
            Text("Tên hiển thị", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
            Text("Tên này sẽ được gắn vào Nhật ký thay đổi khi làm việc nhóm.", fontSize = 12.sp, color = palette.textSecondary)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                singleLine = true,
                label = { Text("Tên của bạn") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onSaveDisplayName(nameInput) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Lưu tên hiển thị") }
        }

        GlassCard {
            Text("Tính năng ứng dụng DTS", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
            Spacer(Modifier.height(6.dp))
            listOf(
                "1. Kết nối ADB TCP/IP thuần Kotlin (xác thực RSA tự động).",
                "2. Tự nhận diện Hotspot / Wi-Fi / 4G-5G và quét nhanh cổng 5555.",
                "3. Terminal gửi lệnh, macro, chẩn đoán Box, nguồn & đồng bộ giờ VN.",
                "4. Tiện ích tvOS Launcher, đổi Launcher mặc định, CleanYourTV.",
                "5. Lắp đặt với GPS 2 tầng (Geocoder + OpenStreetMap Nominatim).",
                "6. Danh sách 5 mục riêng (4 dịch vụ + Đã thu hồi) & Nhật ký thay đổi.",
                "7. Đồng bộ nhóm qua mã 6 số, tự cập nhật gần real-time (2 giây/lần).",
                "8. Xuất báo cáo Excel .xlsx đa sheet và sao lưu/khôi phục JSON v4."
            ).forEach { line ->
                Text(line, fontSize = 13.sp, color = palette.textPrimary, modifier = Modifier.padding(vertical = 2.dp))
            }
        }

        Text(
            text = "DTS v1.0.0 • © 2026 DTS@2026",
            fontSize = 12.sp,
            color = palette.textSecondary,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)
        )
    }
}
