package com.dts.androidbox

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.graphics.drawable.BitmapDrawable
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.Canvas
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.viewinterop.AndroidView
import android.graphics.Color as AndroidColor
import android.graphics.drawable.GradientDrawable
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.Job
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView as OsmMapView
import org.osmdroid.views.overlay.Marker as OsmMarker
import kotlinx.coroutines.delay
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.UUID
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
import com.dts.androidbox.ui.AccountProfileCard
import com.dts.androidbox.ui.DtsAuthGateScreen
import com.dts.androidbox.ui.LiveMACScannerDialog
import com.dts.androidbox.ui.WarehouseSectionCard
import com.dts.androidbox.ui.theme.LocalDtsPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val MUTE_YOUTUBE_CMD =
    "pm disable --user 0 com.kingroot.kinguser/com.kingroot.common.utils.system.monitor.top.TopAppMonitorAccessibilityService && settings delete secure enabled_accessibility_services && settings put secure accessibility_enabled 0"

private val DEFAULT_LAUNCHER_PACKAGES = listOf(
    "com.android.launcher",
    "com.oranth.tvlauncher",
    "com.oranth.launcher"
)

private fun copyPhotoToInternalStorage(context: Context, uri: Uri): String? = runCatching {
    val dir = File(context.filesDir, "install_photos").apply { mkdirs() }
    val dest = File(dir, "${UUID.randomUUID()}.jpg")
    context.contentResolver.openInputStream(uri)?.use { input ->
        dest.outputStream().use { output ->
            input.copyTo(output)
        }
    } ?: return null
    if (dest.exists() && dest.length() > 0L) dest.absolutePath else null
}.getOrNull()

private fun loadBitmapFromRef(context: Context, ref: String, maxDim: Int = 800): Bitmap? = runCatching {
    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val isFilePath = ref.startsWith("/")
    if (isFilePath) {
        val f = File(ref)
        if (!f.exists()) return null
        BitmapFactory.decodeFile(f.absolutePath, boundsOpts)
    } else {
        val uri = Uri.parse(ref)
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        } ?: return null
    }
    var sample = 1
    while (boundsOpts.outWidth / sample > maxDim || boundsOpts.outHeight / sample > maxDim) {
        sample *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
    if (isFilePath) {
        BitmapFactory.decodeFile(ref, decodeOpts)
    } else {
        val uri = Uri.parse(ref)
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        }
    }
}.getOrNull()

@Composable
private fun PhotoViewerDialog(
    photoRef: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val bmp = remember(photoRef) { loadBitmapFromRef(context, photoRef, maxDim = 1600) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Ảnh đính kèm",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(16.dp)
                )
            } else {
                Text("Không mở được ảnh (file đã bị xoá hoặc hết quyền truy cập).", color = Color.White, fontSize = 14.sp)
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 36.dp, end = 16.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.2f))
            ) {
                Icon(Icons.Default.Close, contentDescription = "Đóng", tint = Color.White)
            }
        }
    }
}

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
            val authStore = remember { DtsAuthStore(context) }
            val warehouseStore = remember { WarehouseStore(context) }

            val darkMode by boxStore.darkMode.collectAsState()

            DtsTheme(darkMode = darkMode) {
                if (!authStore.isLoggedIn) {
                    DtsAuthGateScreen(
                        authStore = authStore,
                        onAuthenticated = { msg ->
                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    )
                } else {
                    DtsAppRoot(
                        boxStore = boxStore,
                        firebaseSync = firebaseSync,
                        adbClient = adbClient,
                        scanner = scanner,
                        locationService = locationService,
                        authStore = authStore,
                        warehouseStore = warehouseStore
                    )
                }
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
    locationService: LocationService,
    authStore: DtsAuthStore,
    warehouseStore: WarehouseStore
) {
    val context = LocalContext.current
    val palette = LocalDtsPalette.current
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableStateOf(DtsTab.CONNECT) }
    var prefillInstallMac by remember { mutableStateOf("") }
    var prefillInstallEmail by remember { mutableStateOf("") }
    var prefillInstallTrigger by remember { mutableIntStateOf(0) }
    var connectedHost by remember { mutableStateOf<String?>(null) }
    var deviceBanner by remember { mutableStateOf<String?>(null) }
    var statusToast by remember { mutableStateOf<String?>(null) }
    var globalTaskLabel by remember { mutableStateOf<String?>(null) }
    var globalTaskProgress by remember { mutableFloatStateOf(0f) }
    var globalTaskDone by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<GitHubReleaseInfo?>(null) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var updateDownloadProgress by remember { mutableFloatStateOf(0f) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    val currentVersionName = remember { GitHubUpdateChecker.getCurrentVersionName(context) }
    var cachedGps by remember { mutableStateOf<ResolvedAddress?>(null) }

    // Lấy định vị GPS một lần khi mở app lần đầu để chuyển tab Lắp đặt không phải chờ lại
    LaunchedEffect(Unit) {
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (hasPerm && locationService.isLocationEnabled()) {
            val res = locationService.getCurrentAddress(forceFresh = false)
            if (res != null) cachedGps = res
        }
    }

    fun checkGitHubUpdate(silent: Boolean = true) {
        scope.launch {
            isCheckingUpdate = true
            val res = GitHubUpdateChecker.fetchLatestRelease(GitHubUpdateChecker.DEFAULT_REPO)
            isCheckingUpdate = false
            res.onSuccess { rel ->
                if (GitHubUpdateChecker.isNewerVersion(rel.tagName, currentVersionName)) {
                    availableUpdate = rel
                } else if (!silent) {
                    statusToast = "Bạn đang dùng bản mới nhất (v$currentVersionName)"
                }
            }.onFailure {
                if (!silent) statusToast = "Không kiểm tra được bản cập nhật lúc này"
            }
        }
    }

    LaunchedEffect(Unit) {
        checkGitHubUpdate(silent = true)
    }
    var isBusy by remember { mutableStateOf(false) }
    val adbPrefs = remember { context.getSharedPreferences("dts_adb_session", Context.MODE_PRIVATE) }
    val lifecycleOwner = LocalLifecycleOwner.current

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

    fun tryAutoReconnectAdb() {
        val lastHost = adbPrefs.getString("last_host", null)?.takeIf { it.isNotBlank() } ?: return
        val lastPort = adbPrefs.getInt("last_port", 5555)
        if (connectedHost != null || isBusy) return
        scope.launch {
            isBusy = true
            runCatching {
                val banner = adbClient.connect(lastHost, lastPort)
                connectedHost = "$lastHost:$lastPort"
                deviceBanner = banner
                addLog(ADBLogLevel.INFO, "Tự kết nối lại ADB: $lastHost:$lastPort")
            }
            isBusy = false
        }
    }

    LaunchedEffect(Unit) {
        tryAutoReconnectAdb()
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                tryAutoReconnectAdb()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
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

    LaunchedEffect(authStore.currentUser?.email) {
        firebaseSync.setAccountEmail(authStore.currentUser?.email)
        if (!firebaseSync.hasActiveTeam && authStore.currentUser?.email != null) {
            firebaseSync.pullPersonalSnapshot()?.let { (remoteInst, remoteHist) ->
                if (remoteInst.isNotEmpty() && boxStore.installations.value.isEmpty()) {
                    boxStore.applyRemoteTeamData(remoteInst, remoteHist)
                }
            }
        }
    }

    fun syncToCloudIfInTeam() {
        if (firebaseSync.hasActiveTeam) {
            scope.launch {
                val ok = firebaseSync.pushChanges(boxStore.installations.value, boxStore.history.value)
                if (!ok) {
                    val err = firebaseSync.lastError.value ?: "Lỗi đồng bộ dữ liệu"
                    showToast(err)
                }
            }
        } else if (authStore.currentUser?.email != null) {
            scope.launch {
                firebaseSync.pushPersonalSnapshot(boxStore.installations.value, boxStore.history.value)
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
                                text = "CT",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black,
                                color = Color(0xFF40F2AD),
                                letterSpacing = (-0.2).sp
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Commal Tools",
                                fontSize = 18.sp,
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

            globalTaskLabel?.let { lbl ->
                TaskProgressCard(
                    label = lbl,
                    progress = globalTaskProgress,
                    isDone = globalTaskDone,
                    accentColor = palette.accent,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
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
                                    adbPrefs.edit().putString("last_host", host).putInt("last_port", port).apply()
                                    val mac = runCatching {
                                        adbClient.shell("cat /sys/class/net/eth0/address 2>/dev/null || cat /sys/class/net/wlan0/address").trim()
                                    }.getOrNull()?.takeIf { it.contains(":") }
                                    val hasLocPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                    val resolvedLoc = if (hasLocPerm && locationService.isLocationEnabled()) {
                                        runCatching { locationService.getCurrentAddress(forceFresh = true) }.getOrNull()
                                    } else null
                                    boxStore.upsertBox(
                                        AndroidBox(
                                            nickname = "Box $host",
                                            host = host,
                                            port = port,
                                            macAddress = mac,
                                            latitude = resolvedLoc?.latitude,
                                            longitude = resolvedLoc?.longitude,
                                            locationName = resolvedLoc?.addressText,
                                            lastSeen = System.currentTimeMillis()
                                        )
                                    )
                                    if (resolvedLoc != null) {
                                        val desc = resolvedLoc.addressText ?: String.format(Locale.US, "%.5f, %.5f", resolvedLoc.latitude, resolvedLoc.longitude)
                                        addLog(ADBLogLevel.INFO, "Đã gắn GPS cho Box $host: $desc")
                                    } else if (!hasLocPerm) {
                                        addLog(ADBLogLevel.INFO, "Chưa cấp quyền Vị trí để tự gắn GPS cho Box đầu tiên.")
                                    }
                                    addLog(ADBLogLevel.INFO, "Kết nối thành công: $host:$port")
                                    showToast(if (resolvedLoc != null) "Đã kết nối $host:$port • đã lưu GPS" else "Đã kết nối $host:$port")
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
                                adbPrefs.edit().remove("last_host").remove("last_port").apply()
                                connectedHost = null
                                deviceBanner = null
                                addLog(ADBLogLevel.INFO, "Đã ngắt kết nối ADB")
                                showToast("Đã ngắt kết nối")
                            }
                        },
                        onDeleteBox = { boxStore.deleteBox(it) },
                        onRenameBox = { box, newName ->
                            boxStore.upsertBox(box.copy(nickname = newName, isCustomName = true))
                        },
                        onMuteYouTube = {
                            if (connectedHost == null) {
                                showToast("Hãy kết nối Box ADB trước")
                            } else {
                                scope.launch {
                                    globalTaskDone = false
                                    globalTaskLabel = "Đang tắt tiếng đọc chữ YouTube…"
                                    globalTaskProgress = 0.2f
                                    delay(180)
                                    globalTaskProgress = 0.55f
                                    val res = runAdbShell(MUTE_YOUTUBE_CMD)
                                    globalTaskProgress = 0.9f
                                    delay(160)
                                    if (res.isSuccess) {
                                        globalTaskProgress = 1f
                                        globalTaskDone = true
                                        globalTaskLabel = "Đã tắt tiếng đọc chữ YouTube thành công"
                                        showToast("Đã tắt tiếng đọc chữ YouTube")
                                    } else {
                                        globalTaskLabel = null
                                        showToast("Lỗi: ${res.exceptionOrNull()?.message}")
                                    }
                                    delay(1400)
                                    globalTaskLabel = null
                                }
                            }
                        },
                        onAssignToInstall = { targetBox ->
                            scope.launch {
                                var finalMac = targetBox.macAddress.orEmpty().trim().uppercase(Locale.US)
                                if (finalMac.isBlank() && connectedHost == targetBox.address) {
                                    finalMac = runCatching {
                                        adbClient.shell("cat /sys/class/net/eth0/address 2>/dev/null || cat /sys/class/net/wlan0/address").trim().uppercase(Locale.US)
                                    }.getOrNull()?.takeIf { it.contains(":") }.orEmpty()
                                }
                                val mappedEmail = boxStore.getEmailForMac(finalMac)
                                    ?: targetBox.airDroidEmail?.takeIf { it.isNotBlank() }
                                    ?: ""
                                prefillInstallMac = finalMac
                                prefillInstallEmail = mappedEmail
                                prefillInstallTrigger++
                                currentTab = DtsTab.INSTALL
                                when {
                                    finalMac.isNotBlank() && mappedEmail.isNotBlank() ->
                                        showToast("Đã gán MAC $finalMac & email AirDroid: $mappedEmail")
                                    finalMac.isNotBlank() ->
                                        showToast("Đã gán MAC $finalMac (chưa có email AirDroid đã lưu)")
                                    else ->
                                        showToast("Chưa đọc được MAC — đã mở màn Lắp mới")
                                }
                            }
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
                        boxStore = boxStore,
                        adbClient = adbClient,
                        connectedHost = connectedHost,
                        onRunCommandResult = { cmd -> runAdbShell(cmd) },
                        onToast = { showToast(it) }
                    )

                    DtsTab.INSTALL -> InstallTab(
                        boxStore = boxStore,
                        warehouseStore = warehouseStore,
                        firebaseSync = firebaseSync,
                        locationService = locationService,
                        adbClient = adbClient,
                        connectedHost = connectedHost,
                        installations = installations,
                        history = history,
                        displayName = displayName,
                        prefillMac = prefillInstallMac,
                        prefillEmail = prefillInstallEmail,
                        prefillTrigger = prefillInstallTrigger,
                        cachedGps = cachedGps,
                        onUpdateCachedGps = { cachedGps = it },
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
                        authStore = authStore,
                        onToast = { showToast(it) },
                        currentVersionName = currentVersionName,
                        isCheckingUpdate = isCheckingUpdate,
                        onCheckUpdateNow = { checkGitHubUpdate(silent = false) },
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
        availableUpdate?.let { rel ->
            AlertDialog(
                onDismissRequest = { if (!isDownloadingUpdate) availableUpdate = null },
                icon = { Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = palette.accent) },
                title = { Text("Có bản cập nhật mới: ${rel.tagName}", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Phiên bản hiện tại: $currentVersionName  →  Mới: ${rel.tagName}",
                            fontSize = 12.sp,
                            color = palette.accent,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(rel.changelog, fontSize = 12.5.sp, color = palette.textPrimary)
                        if (isDownloadingUpdate) {
                            Spacer(Modifier.height(4.dp))
                            TaskProgressCard(
                                label = "Đang tải APK cập nhật…",
                                progress = updateDownloadProgress,
                                isDone = updateDownloadProgress >= 1f,
                                accentColor = palette.accent
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !isDownloadingUpdate,
                        onClick = {
                            val apkUrl = rel.apkDownloadUrl
                            if (apkUrl.isNullOrBlank()) {
                                if (rel.htmlUrl.isNotBlank()) {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.htmlUrl)))
                                }
                                availableUpdate = null
                            } else {
                                scope.launch {
                                    isDownloadingUpdate = true
                                    updateDownloadProgress = 0.02f
                                    val dl = GitHubUpdateChecker.downloadApk(context, apkUrl) { pct ->
                                        updateDownloadProgress = pct
                                    }
                                    isDownloadingUpdate = false
                                    dl.onSuccess { file ->
                                        val started = GitHubUpdateChecker.installApk(context, file)
                                        if (!started) {
                                            showToast("Hãy bật cho phép cài đặt từ nguồn này rồi bấm lại Cập nhật")
                                        } else {
                                            availableUpdate = null
                                        }
                                    }.onFailure { err ->
                                        showToast(err.message ?: "Lỗi tải APK")
                                    }
                                }
                            }
                        }
                    ) {
                        Text(if (rel.apkDownloadUrl.isNullOrBlank()) "Mở GitHub" else "Cập nhật ngay")
                    }
                },
                dismissButton = {
                    if (!isDownloadingUpdate) {
                        TextButton(onClick = { availableUpdate = null }) { Text("Để sau") }
                    }
                }
            )
        }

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

private data class DtsMapMarker(
    val id: String,
    val lat: Double,
    val lon: Double,
    val title: String,
    val subtitle: String,
    val badge: String,
    val colorHex: String
)

private fun escapeJsString(raw: String): String =
    raw.replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
        .replace("\r", " ")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

@Composable
private fun EmbeddedInteractiveMap(
    markers: List<DtsMapMarker>,
    defaultLat: Double = 21.0285,
    defaultLon: Double = 105.8542,
    defaultZoom: Int = 13,
    onOpenDirections: (Double, Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalDtsPalette.current
    val context = LocalContext.current
    var selectedMarker by remember { mutableStateOf<DtsMapMarker?>(markers.firstOrNull()) }
    val markerKey = remember(markers, defaultLat, defaultLon, defaultZoom) {
        markers.joinToString("|") { "${it.id}:${it.lat}:${it.lon}:${it.title}:${it.badge}:${it.colorHex}" } + "@$defaultLat,$defaultLon,$defaultZoom"
    }

    LaunchedEffect(Unit) {
        Configuration.getInstance().apply {
            userAgentValue = context.packageName.ifBlank { "com.dts.androidbox" }
            osmdroidTileCache = File(context.cacheDir, "osmdroid_tiles").apply { mkdirs() }
        }
    }

    LaunchedEffect(markerKey) {
        if (markers.isNotEmpty() && (selectedMarker == null || markers.none { it.id == selectedMarker?.id })) {
            selectedMarker = markers.first()
        }
    }

    fun makePinDrawable(colorHex: String, labelText: String): BitmapDrawable {
        val density = context.resources.displayMetrics.density
        val parsed = runCatching { AndroidColor.parseColor(colorHex) }.getOrDefault(AndroidColor.parseColor("#1877F2"))
        val shortLabel = labelText.trim().take(18)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.WHITE
            textSize = 10.5f * density
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = parsed }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * density
        }

        val padX = 7f * density
        val pillH = 20f * density
        val textW = if (shortLabel.isNotEmpty()) textPaint.measureText(shortLabel) else 0f
        val pillW = maxOf(textW + padX * 2, 22f * density)
        val dotR = 7f * density
        val gap = 3f * density
        val totalW = maxOf(pillW, dotR * 2 + 6f * density).toInt() + 6
        val totalH = (if (shortLabel.isNotEmpty()) pillH + gap + dotR * 2 else dotR * 2).toInt() + 8

        val bmp = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = totalW / 2f

        if (shortLabel.isNotEmpty()) {
            val rect = RectF(cx - pillW / 2f, 2f, cx + pillW / 2f, 2f + pillH)
            canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, bgPaint)
            canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, borderPaint)
            val fm = textPaint.fontMetrics
            val ty = rect.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText(shortLabel, cx, ty, textPaint)
        }
        val dotY = totalH - dotR - 4f
        canvas.drawCircle(cx, dotY, dotR, bgPaint)
        canvas.drawCircle(cx, dotY, dotR, borderPaint)
        return BitmapDrawable(context.resources, bmp)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, palette.border, RoundedCornerShape(16.dp))
            .background(palette.inputBg)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                OsmMapView(ctx).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    isTilesScaledToDpi = true
                    controller.setZoom(defaultZoom.toDouble())
                    controller.setCenter(GeoPoint(defaultLat, defaultLon))
                    setOnTouchListener { v, _ ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        false
                    }
                }
            },
            update = { mapView ->
                if (mapView.tag != markerKey) {
                    mapView.tag = markerKey
                    mapView.overlays.clear()

                    markers.forEach { item ->
                        val m = OsmMarker(mapView).apply {
                            position = GeoPoint(item.lat, item.lon)
                            title = item.title
                            snippet = item.subtitle
                            icon = makePinDrawable(item.colorHex, item.title)
                            setAnchor(OsmMarker.ANCHOR_CENTER, OsmMarker.ANCHOR_BOTTOM)
                            setOnMarkerClickListener { _, _ ->
                                selectedMarker = item
                                mapView.controller.animateTo(GeoPoint(item.lat, item.lon))
                                true
                            }
                        }
                        mapView.overlays.add(m)
                    }

                    mapView.post {
                        when {
                            markers.size == 1 -> {
                                val first = markers.first()
                                mapView.controller.setZoom(17.5)
                                mapView.controller.setCenter(GeoPoint(first.lat, first.lon))
                            }
                            markers.size > 1 -> {
                                val lats = markers.map { it.lat }
                                val lons = markers.map { it.lon }
                                val box = BoundingBox(
                                    lats.maxOrNull()!! + 0.002,
                                    lons.maxOrNull()!! + 0.002,
                                    lats.minOrNull()!! - 0.002,
                                    lons.minOrNull()!! - 0.002
                                )
                                runCatching { mapView.zoomToBoundingBox(box, true, 64) }
                            }
                            else -> {
                                mapView.controller.setZoom(defaultZoom.toDouble())
                                mapView.controller.setCenter(GeoPoint(defaultLat, defaultLon))
                            }
                        }
                        mapView.invalidate()
                    }
                }
            }
        )

        selectedMarker?.let { sel ->
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(8.dp),
                shape = RoundedCornerShape(12.dp),
                color = palette.cardElevated,
                border = BorderStroke(1.dp, palette.border),
                shadowElevation = 3.dp
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sel.title, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(sel.subtitle, fontSize = 11.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onOpenDirections(sel.lat, sel.lon) },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.Directions, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Chỉ đường", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskProgressCard(
    label: String,
    progress: Float,
    isDone: Boolean = false,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalDtsPalette.current
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "dtsTaskProgress"
    )
    val pct = (animated * 100f).toInt().coerceIn(0, 100)
    val barColor = if (isDone) palette.success else accentColor

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = barColor.copy(alpha = 0.11f),
        border = BorderStroke(1.dp, barColor.copy(alpha = 0.28f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (isDone) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = palette.success, modifier = Modifier.size(16.dp))
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = barColor)
                    }
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$pct%",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                    color = barColor
                )
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { animated },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                color = barColor,
                trackColor = palette.border
            )
        }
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
    onRenameBox: (AndroidBox, String) -> Unit,
    onMuteYouTube: () -> Unit,
    onAssignToInstall: (AndroidBox) -> Unit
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
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onMuteYouTube,
                    enabled = connectedHost != null && !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.VolumeOff, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.warning)
                    Spacer(Modifier.width(6.dp))
                    Text("Tắt tiếng đọc chữ YouTube nhanh", fontSize = 12.sp, color = palette.textPrimary)
                }
                if (connectedHost != null) {
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = {
                            val currentBox = boxes.firstOrNull { it.address == connectedHost }
                                ?: AndroidBox(
                                    nickname = "Box ${connectedHost.substringBefore(':')}",
                                    host = connectedHost.substringBefore(':'),
                                    port = connectedHost.substringAfter(':', "5555").toIntOrNull() ?: 5555
                                )
                            onAssignToInstall(currentBox)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.success)
                    ) {
                        Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Gán sang lắp box mới (MAC + Email AirDroid)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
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
                        val savedAirEmail = box.airDroidEmail?.takeIf { it.isNotBlank() }
                        if (savedAirEmail != null) {
                            Text("AirDroid: $savedAirEmail", fontSize = 11.sp, color = palette.success)
                        }
                        if (connectedHost == box.address || !box.macAddress.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = { onAssignToInstall(box) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.success)
                                Spacer(Modifier.width(4.dp))
                                Text("Gán lắp mới", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.success)
                            }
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
                                AssistChip(
                                    onClick = {
                                        if (connectedHost == null) {
                                            onToast("Hãy kết nối Box ADB trước")
                                        } else if (!isRunningCmd) {
                                            scope.launch {
                                                isRunningCmd = true
                                                val res = onRunCommandResult(MUTE_YOUTUBE_CMD)
                                                liveCmdOutput = res.getOrElse { "Lỗi: ${it.message}" }
                                                    .trim()
                                                    .ifEmpty { "(Đã tắt tiếng đọc chữ YouTube)" }
                                                onToast(if (res.isSuccess) "Đã tắt tiếng đọc chữ YouTube" else "Lỗi tắt tiếng YouTube")
                                                isRunningCmd = false
                                            }
                                        }
                                    },
                                    leadingIcon = { Icon(Icons.Default.VolumeOff, contentDescription = null, modifier = Modifier.size(15.dp), tint = palette.warning) },
                                    label = { Text("Tắt đọc chữ YouTube") }
                                )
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
                            Text("Tắt tiếng đọc chữ YouTube nhanh", fontWeight = FontWeight.Bold, color = palette.textPrimary)
                            Text("Tắt dịch vụ Accessibility KingRoot gây lỗi đọc chữ trên YouTube TV.", fontSize = 12.sp, color = palette.textSecondary)
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = { runTool(MUTE_YOUTUBE_CMD) },
                                enabled = connectedHost != null && !isRunningTool,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.warning),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.VolumeOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Tắt đọc chữ YouTube")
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

private data class ScannedLauncherEntry(
    val component: String,
    val pkg: String,
    val category: String // "HOME", "TV", "APP"
)

@Composable
private fun UtilitiesTab(
    boxStore: BoxStore,
    adbClient: DirectADBClient,
    connectedHost: String?,
    onRunCommandResult: suspend (String) -> Result<String>,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentLauncher by remember { mutableStateOf("") }
    var launcherEntries by remember { mutableStateOf<List<ScannedLauncherEntry>>(emptyList()) }
    var launcherFilter by remember { mutableIntStateOf(0) } // 0: HOME, 1: TV, 2: Tất cả
    var launcherSearch by remember { mutableStateOf("") }
    var isScanningLaunchers by remember { mutableStateOf(false) }
    var disableDefaultsOnSwitch by remember { mutableStateOf(true) }
    var launcherStatusText by remember { mutableStateOf("") }
    var isInstallingApk by remember { mutableStateOf(false) }
    var apkStatusText by remember { mutableStateOf("") }
    var apkProgress by remember { mutableFloatStateOf(0f) }

    val apkPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (connectedHost == null) {
            onToast("Hãy kết nối ADB trước khi cài APK")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            isInstallingApk = true
            apkProgress = 0f
            var okCount = 0
            val results = mutableListOf<String>()
            uris.forEachIndexed { idx, uri ->
                val name = runCatching {
                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull() ?: "app_${idx + 1}.apk"

                val bytes = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()

                if (bytes == null || bytes.size < 4 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) {
                    results.add("✗ $name: Tệp APK không hợp lệ")
                } else {
                    val (ok, msg) = adbClient.installApk(name, bytes) { label, pct ->
                        apkStatusText = "(${idx + 1}/${uris.size}) $label"
                        apkProgress = pct
                    }
                    if (ok) okCount++
                    results.add((if (ok) "✓ " else "✗ ") + msg)
                }
            }
            apkStatusText = "Hoàn tất $okCount/${uris.size} APK\n" + results.joinToString("\n")
            apkProgress = 1f
            isInstallingApk = false
            onToast("Cài xong $okCount/${uris.size} file APK")
        }
    }

    var airEmail by remember { mutableStateOf("") }
    var airPassword by remember { mutableStateOf("") }
    var airState by remember { mutableStateOf(AirDroidFlowState.IDLE) }
    var airLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var airSteps by remember { mutableStateOf(AirDroidAutomator.defaultSteps()) }
    var showAirProgressDialog by remember { mutableStateOf(false) }
    var airJob by remember { mutableStateOf<Job?>(null) }
    val airAutomator = remember(onRunCommandResult) { AirDroidAutomator(onRunCommandResult) }

    var taskLabel by remember { mutableStateOf<String?>(null) }
    var taskProgress by remember { mutableFloatStateOf(0f) }
    var taskDone by remember { mutableStateOf(false) }

    suspend fun finishTask(label: String, delayMs: Long = 1400L) {
        taskProgress = 1f
        taskDone = true
        taskLabel = label
        delay(delayMs)
        taskLabel = null
        taskDone = false
    }

    fun scanLaunchers() {
        if (connectedHost == null || isScanningLaunchers) return
        scope.launch {
            isScanningLaunchers = true
            taskDone = false
            taskLabel = "Đang lấy Launcher mặc định hiện tại…"
            taskProgress = 0.15f

            val curOut = onRunCommandResult(
                "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null || dumpsys activity activities 2>/dev/null | grep -m1 mResumedActivity"
            ).getOrDefault("")
            val curComp = curOut.lineSequence()
                .map { it.trim() }
                .lastOrNull { it.contains("/") && !it.contains(" ") && !it.contains("=") }
                .orEmpty()
            currentLauncher = curComp

            val map = linkedMapOf<String, ScannedLauncherEntry>()
            fun parseInto(rawOut: String, category: String) {
                rawOut.lineSequence().forEach { line ->
                    val clean = line.trim().trim(':', ',', ';', '(', ')', '[', ']')
                    if (!clean.contains("/") || clean.contains(" ") || clean.contains("=")) return@forEach
                    if (clean.startsWith("/") || clean.startsWith("android/")) return@forEach
                    val pkg = clean.substringBefore("/")
                    if (!pkg.contains(".")) return@forEach
                    val existing = map[clean]
                    if (existing == null || (existing.category == "APP" && category != "APP") || (existing.category == "TV" && category == "HOME")) {
                        map[clean] = ScannedLauncherEntry(clean, pkg, category)
                    }
                }
            }

            if (curComp.isNotBlank()) parseInto(curComp, "HOME")

            taskLabel = "Đang quét tất cả Home Launcher…"
            taskProgress = 0.35f
            val homeOut = onRunCommandResult(
                "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null || pm query-activities -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null"
            ).getOrDefault("")
            parseInto(homeOut, "HOME")

            taskLabel = "Đang quét Launcher Android TV (Leanback)…"
            taskProgress = 0.62f
            val tvOut = onRunCommandResult(
                "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER 2>/dev/null || pm query-activities -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER 2>/dev/null"
            ).getOrDefault("")
            parseInto(tvOut, "TV")

            taskLabel = "Đang quét toàn bộ ứng dụng có Launcher…"
            taskProgress = 0.86f
            val appOut = onRunCommandResult(
                "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>/dev/null || pm query-activities -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>/dev/null"
            ).getOrDefault("")
            parseInto(appOut, "APP")

            val sorted = map.values.sortedWith(
                compareBy<ScannedLauncherEntry>(
                    { it.component != currentLauncher },
                    { when (it.category) { "HOME" -> 0; "TV" -> 1; else -> 2 } },
                    { it.pkg.lowercase() }
                )
            )
            launcherEntries = sorted
            val homeCount = sorted.count { it.category == "HOME" }
            val tvCount = sorted.count { it.category == "TV" }
            launcherStatusText = if (sorted.isEmpty()) {
                "Không quét được ứng dụng nào — kiểm tra kết nối ADB hoặc bấm Quét lại."
            } else {
                "Đã quét: $homeCount HOME • $tvCount TV • ${sorted.size} tổng cộng"
            }
            if (homeCount == 0 && sorted.isNotEmpty()) launcherFilter = 2
            isScanningLaunchers = false
            finishTask("Hoàn tất quét ${sorted.size} ứng dụng Launcher", 900L)
        }
    }

    LaunchedEffect(connectedHost) {
        if (connectedHost != null) {
            scanLaunchers()
        } else {
            currentLauncher = ""
            launcherEntries = emptyList()
            launcherStatusText = ""
        }
    }

    val homeCount = remember(launcherEntries) { launcherEntries.count { it.category == "HOME" } }
    val tvCount = remember(launcherEntries) { launcherEntries.count { it.category == "TV" } }
    val filteredEntries = remember(launcherEntries, launcherFilter, launcherSearch) {
        val q = launcherSearch.trim().lowercase()
        launcherEntries.filter { entry ->
            val matchTab = when (launcherFilter) {
                0 -> entry.category == "HOME"
                1 -> entry.category == "TV"
                else -> true
            }
            val matchQ = q.isEmpty() || entry.component.lowercase().contains(q) || entry.pkg.lowercase().contains(q)
            matchTab && matchQ
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                color = palette.card,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Cài file APK lên Box (1 hoặc nhiều file)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = palette.textPrimary
                    )
                    Text(
                        "Chọn 1 hoặc nhiều tệp .apk từ điện thoại (Tải xuống, Zalo…). App sẽ đẩy thẳng lên Box qua ADB và chạy pm install -r -d.",
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                    if (isInstallingApk) {
                        LinearProgressIndicator(
                            progress = { apkProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (apkStatusText.isNotBlank()) {
                        Text(
                            apkStatusText,
                            fontSize = 11.5.sp,
                            color = if (apkStatusText.contains("✗")) palette.danger else palette.success
                        )
                    }
                    Button(
                        onClick = {
                            apkPickerLauncher.launch(
                                arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*")
                            )
                        },
                        enabled = connectedHost != null && !isInstallingApk,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isInstallingApk) "Đang cài APK…" else "Chọn file .apk & cài lên Box")
                    }
                }
            }
        }
        taskLabel?.let { lbl ->
            item {
                TaskProgressCard(
                    label = lbl,
                    progress = taskProgress,
                    isDone = taskDone,
                    accentColor = palette.accent
                )
            }
        }

        // Card Launcher mặc định (quét toàn bộ app có Launcher)
        item {
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Đổi Launcher mặc định", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
                    Button(
                        onClick = { scanLaunchers() },
                        enabled = connectedHost != null && !isScanningLaunchers,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(if (isScanningLaunchers) "Đang quét…" else "Quét lại", fontSize = 11.5.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (currentLauncher.isNotBlank()) {
                    StatusChip(label = "Hiện tại: $currentLauncher", color = palette.success)
                    Spacer(Modifier.height(6.dp))
                }
                if (launcherStatusText.isNotBlank()) {
                    Text(launcherStatusText, fontSize = 11.5.sp, color = palette.textSecondary)
                    Spacer(Modifier.height(4.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Tắt launcher gốc khi đổi",
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = disableDefaultsOnSwitch,
                        onCheckedChange = { disableDefaultsOnSwitch = it }
                    )
                }

                if (launcherEntries.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "HOME ($homeCount)",
                            "TV ($tvCount)",
                            "Tất cả (${launcherEntries.size})"
                        ).forEachIndexed { idx, lbl ->
                            FilterChip(
                                selected = launcherFilter == idx,
                                onClick = { launcherFilter = idx },
                                label = { Text(lbl, fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = launcherSearch,
                        onValueChange = { launcherSearch = it },
                        placeholder = { Text("Tìm package / launcher…", fontSize = 12.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(Modifier.height(8.dp))
                if (connectedHost == null) {
                    Text("Hãy kết nối ADB trước để tự động quét Launcher trên Box.", fontSize = 12.sp, color = palette.warning)
                } else if (isScanningLaunchers && launcherEntries.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Đang tự động quét toàn bộ ứng dụng có Launcher…", fontSize = 12.sp, color = palette.textSecondary)
                    }
                } else if (filteredEntries.isEmpty()) {
                    Text("Không có mục nào khớp bộ lọc hiện tại.", fontSize = 12.sp, color = palette.textSecondary)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        filteredEntries.forEach { entry ->
                            val isCurrent = entry.component == currentLauncher
                            val badgeColor = when (entry.category) {
                                "HOME" -> palette.accent
                                "TV" -> palette.warning
                                else -> palette.textSecondary
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = if (isCurrent) palette.successSoft else palette.inputBg
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            StatusChip(label = entry.category, color = badgeColor)
                                            if (isCurrent) StatusChip(label = "Hiện tại", color = palette.success)
                                        }
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = entry.component,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = palette.textPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    if (!isCurrent) {
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    taskDone = false
                                                    val targetPkg = entry.pkg
                                                    val curPkg = currentLauncher.substringBefore("/")
                                                    val toDisable = linkedSetOf<String>()
                                                    if (disableDefaultsOnSwitch) {
                                                        if (curPkg.isNotBlank() && curPkg != targetPkg && curPkg != "android" && curPkg != "com.android.settings") {
                                                            toDisable.add(curPkg)
                                                        }
                                                        DEFAULT_LAUNCHER_PACKAGES.filter { it != targetPkg }.forEach { toDisable.add(it) }
                                                    }
                                                    val totalSteps = toDisable.size + 2
                                                    var doneSteps = 0
                                                    toDisable.forEach { pkg ->
                                                        doneSteps++
                                                        taskLabel = "Đang tắt launcher gốc: $pkg"
                                                        taskProgress = doneSteps.toFloat() / totalSteps
                                                        onRunCommandResult("pm disable-user --user 0 $pkg")
                                                    }
                                                    doneSteps++
                                                    taskLabel = "Đang đặt mặc định: $targetPkg"
                                                    taskProgress = doneSteps.toFloat() / totalSteps
                                                    val res = onRunCommandResult("cmd package set-home-activity ${entry.component}; input keyevent 3")
                                                    if (res.isSuccess) {
                                                        onToast("Đã đặt Launcher mặc định: $targetPkg")
                                                        finishTask("Đã chuyển sang $targetPkg", 1200L)
                                                        scanLaunchers()
                                                    } else {
                                                        taskLabel = null
                                                        onToast("Lỗi: ${res.exceptionOrNull()?.message}")
                                                    }
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Text("Đặt mặc định", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (connectedHost == null) {
                                onToast("Hãy kết nối Box trước")
                            } else {
                                scope.launch {
                                    taskDone = false
                                    DEFAULT_LAUNCHER_PACKAGES.forEachIndexed { idx, pkg ->
                                        taskLabel = "Đang khôi phục: $pkg"
                                        taskProgress = (idx + 1).toFloat() / (DEFAULT_LAUNCHER_PACKAGES.size + 1)
                                        onRunCommandResult("pm enable --user 0 $pkg")
                                    }
                                    onToast("Đã bật lại Launcher gốc")
                                    finishTask("Đã khôi phục Launcher gốc", 1200L)
                                    scanLaunchers()
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Khôi phục gốc", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = {
                            if (connectedHost == null) onToast("Hãy kết nối Box trước")
                            else scope.launch { onRunCommandResult("am start -a android.settings.HOME_SETTINGS") }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Mở cài đặt Home", fontSize = 12.sp) }
                }
            }
        }

        // AirDroid Auto-Login & Remote (com.sand.airdroid, English UI)
        item {
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("AirDroid Tự động (Remote)", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.textPrimary)
                    StatusChip(
                        label = when (airState) {
                            AirDroidFlowState.IDLE -> "Sẵn sàng"
                            AirDroidFlowState.RUNNING -> "Đang chạy…"
                            AirDroidFlowState.WAITING_EMAIL_VERIFY -> "Chờ xác nhận Email"
                            AirDroidFlowState.DONE -> "Hoàn tất"
                            AirDroidFlowState.ERROR -> "Lỗi"
                        },
                        color = when (airState) {
                            AirDroidFlowState.WAITING_EMAIL_VERIFY -> palette.warning
                            AirDroidFlowState.DONE -> palette.success
                            AirDroidFlowState.ERROR -> palette.danger
                            AirDroidFlowState.RUNNING -> palette.accent
                            AirDroidFlowState.IDLE -> palette.textSecondary
                        }
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Mở com.sand.airdroid → tự điền Email/Pass → tạm dừng chờ xác nhận Email → cấp quyền → chờ 10s bật Remote → tự bấm Allow KingRoot.",
                    fontSize = 11.5.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = airEmail,
                    onValueChange = { airEmail = it },
                    label = { Text("Email AirDroid (chỉ lưu tạm trên máy)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = airPassword,
                    onValueChange = { airPassword = it },
                    label = { Text("Mật khẩu AirDroid") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))

                val saveMacEmailPairOnDone: suspend () -> Unit = {
                    val host = connectedHost
                    var resolvedMac = boxStore.boxes.value.firstOrNull { !host.isNullOrBlank() && it.host == host }?.macAddress
                    if (resolvedMac.isNullOrBlank()) {
                        val out = onRunCommandResult("cat /sys/class/net/eth0/address /sys/class/net/wlan0/address 2>/dev/null").getOrDefault("")
                        resolvedMac = out.lineSequence()
                            .map { it.trim().uppercase() }
                            .firstOrNull { it.matches(Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")) && it != "00:00:00:00:00:00" }
                    }
                    if (airEmail.isNotBlank()) {
                        boxStore.saveMacAirDroidEmail(resolvedMac, host, airEmail)
                        val macLabel = resolvedMac?.takeIf { it.isNotBlank() } ?: host.orEmpty()
                        airLogs = airLogs + "[SAVED] Đã lưu MAC ($macLabel) ↔ ${airEmail.trim()} (tự gán sang mục Lắp đặt & xuất Excel)."
                        onToast("Đã lưu $macLabel ↔ ${airEmail.trim()} & về Home!")
                    }
                }

                val triggerAirResume: () -> Unit = {
                    if (connectedHost == null) {
                        onToast("Hãy kết nối Box trước")
                    } else {
                        showAirProgressDialog = true
                        airJob?.cancel()
                        airJob = scope.launch {
                            airState = AirDroidFlowState.RUNNING
                            taskDone = false
                            val res = airAutomator.resumeAfterVerifyAndEnableRemote(
                                email = airEmail,
                                password = airPassword,
                                onProgress = { lbl, pct ->
                                    taskLabel = lbl
                                    taskProgress = pct
                                },
                                onLog = { line ->
                                    airLogs = airLogs + line
                                },
                                onStepUpdate = { updated ->
                                    airSteps = updated
                                }
                            )
                            airState = res
                            if (res == AirDroidFlowState.DONE) {
                                saveMacEmailPairOnDone()
                                finishTask("AirDroid Remote đã sẵn sàng & đã về Home!", 1800L)
                            }
                        }
                    }
                }

                if (showAirProgressDialog) {
                    val isBusy = airState == AirDroidFlowState.RUNNING
                    val isWaiting = airState == AirDroidFlowState.WAITING_EMAIL_VERIFY
                    val stepScroll = rememberScrollState()
                    val pctDisplay = (taskProgress.coerceIn(0f, 1f) * 100).toInt()
                    AlertDialog(
                        onDismissRequest = {
                            if (!isBusy && !isWaiting) showAirProgressDialog = false
                        },
                        title = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Tiến trình AirDroid", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                StatusChip(
                                    label = when (airState) {
                                        AirDroidFlowState.RUNNING -> "$pctDisplay%"
                                        AirDroidFlowState.WAITING_EMAIL_VERIFY -> "Chờ xác nhận"
                                        AirDroidFlowState.DONE -> "Hoàn tất"
                                        AirDroidFlowState.ERROR -> "Lỗi"
                                        AirDroidFlowState.IDLE -> "Sẵn sàng"
                                    },
                                    color = when (airState) {
                                        AirDroidFlowState.WAITING_EMAIL_VERIFY -> palette.warning
                                        AirDroidFlowState.DONE -> palette.success
                                        AirDroidFlowState.ERROR -> palette.danger
                                        else -> palette.accent
                                    }
                                )
                            }
                        },
                        text = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                LinearProgressIndicator(
                                    progress = { taskProgress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(6.dp)
                                )
                                if (!taskLabel.isNullOrBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(taskLabel.orEmpty(), fontSize = 12.sp, color = palette.textSecondary)
                                }
                                Spacer(Modifier.height(8.dp))
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 310.dp)
                                        .verticalScroll(stepScroll),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    airSteps.forEach { st ->
                                        val icon = when (st.status) {
                                            StepStatus.PENDING -> "○"
                                            StepStatus.RUNNING -> "⏳"
                                            StepStatus.SUCCESS -> "✅"
                                            StepStatus.SKIPPED -> "⏭"
                                            StepStatus.WARNING -> "⚠️"
                                            StepStatus.ERROR -> "❌"
                                        }
                                        val tint = when (st.status) {
                                            StepStatus.SUCCESS -> palette.success
                                            StepStatus.RUNNING -> palette.accent
                                            StepStatus.WARNING -> palette.warning
                                            StepStatus.ERROR -> palette.danger
                                            else -> palette.textSecondary
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (st.status == StepStatus.RUNNING) palette.accent.copy(alpha = 0.10f) else palette.inputBg,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.Top
                                            ) {
                                                Text(icon, fontSize = 13.sp, modifier = Modifier.width(24.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        st.title,
                                                        fontSize = 12.sp,
                                                        fontWeight = if (st.status == StepStatus.RUNNING) FontWeight.Bold else FontWeight.Medium,
                                                        color = palette.textPrimary
                                                    )
                                                    if (st.detail.isNotBlank()) {
                                                        Text(
                                                            st.detail,
                                                            fontSize = 11.sp,
                                                            color = tint
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                if (isBusy) {
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedButton(
                                        onClick = {
                                            airAutomator.requestSkipWait()
                                            onToast("Đang bỏ qua chờ → sang bước tiếp theo!")
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Xác nhận xong — Bỏ qua chờ → Tiếp", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                if (isWaiting) {
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "AirDroid đang hiện Verification Needed. Hãy xác nhận thiết bị mới trong email ($airEmail) rồi bấm Tiếp tục bên dưới.",
                                        fontSize = 11.5.sp,
                                        color = palette.warning,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Button(
                                        onClick = triggerAirResume,
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.warning),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Default.MarkEmailRead, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Tôi đã xác nhận Email — Tiếp tục", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            if (isBusy || isWaiting) {
                                TextButton(
                                    onClick = {
                                        airJob?.cancel()
                                        airJob = null
                                        airState = AirDroidFlowState.IDLE
                                        taskLabel = null
                                        showAirProgressDialog = false
                                        airLogs = airLogs + "[STOP] Đã dừng luồng tự động."
                                    }
                                ) {
                                    Text("Dừng", color = palette.danger, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Button(onClick = { showAirProgressDialog = false }) {
                                    Text("Đóng")
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("AirDroid Log", airLogs.joinToString("\n")))
                                    onToast("Đã copy ${airLogs.size} dòng log!")
                                },
                                enabled = airLogs.isNotEmpty()
                            ) {
                                Text("Copy log")
                            }
                        }
                    )
                }

                if (airState == AirDroidFlowState.WAITING_EMAIL_VERIFY) {
                    Button(
                        onClick = triggerAirResume,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.warning),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.MarkEmailRead, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Tôi đã xác nhận Email — Tiếp tục", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            if (connectedHost == null) {
                                onToast("Hãy kết nối Box ADB trước")
                                return@Button
                            }
                            if (airEmail.isBlank() || airPassword.isBlank()) {
                                onToast("Vui lòng nhập Email & Mật khẩu AirDroid")
                                return@Button
                            }
                            airJob?.cancel()
                            airLogs = emptyList()
                            airSteps = AirDroidAutomator.defaultSteps()
                            showAirProgressDialog = true
                            airJob = scope.launch {
                                airState = AirDroidFlowState.RUNNING
                                taskDone = false
                                val res = airAutomator.startLogin(
                                    email = airEmail,
                                    password = airPassword,
                                    onProgress = { lbl, pct ->
                                        taskLabel = lbl
                                        taskProgress = pct
                                    },
                                    onLog = { line ->
                                        airLogs = airLogs + line
                                    },
                                    onStepUpdate = { updated ->
                                        airSteps = updated
                                    }
                                )
                                airState = res
                                if (res == AirDroidFlowState.DONE) {
                                    saveMacEmailPairOnDone()
                                    finishTask("AirDroid Remote đã sẵn sàng & đã về Home!", 1800L)
                                }
                            }
                        },
                        enabled = airState != AirDroidFlowState.RUNNING,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Chạy tự động", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { showAirProgressDialog = true },
                        enabled = airLogs.isNotEmpty() || airState != AirDroidFlowState.IDLE
                    ) {
                        Text("Tiến trình", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            airJob?.cancel()
                            airJob = null
                            airState = AirDroidFlowState.IDLE
                            taskLabel = null
                            airLogs = airLogs + "[STOP] Đã dừng luồng tự động."
                        },
                        enabled = airState == AirDroidFlowState.RUNNING || airState == AirDroidFlowState.WAITING_EMAIL_VERIFY
                    ) {
                        Text("Dừng", fontSize = 12.sp)
                    }
                }

                if (airLogs.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Log chi tiết (${airLogs.size} dòng)",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("AirDroid Log", airLogs.joinToString("\n")))
                                    onToast("Đã copy ${airLogs.size} dòng log AirDroid")
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) { Text("Copy log", fontSize = 11.sp) }
                            TextButton(
                                onClick = { airLogs = emptyList() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) { Text("Xoá", fontSize = 11.sp, color = palette.danger) }
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 260.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = palette.terminalBg
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(10.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            airLogs.forEach { ln ->
                                val lineColor = when {
                                    ln.contains("LỖI") -> palette.terminalRed
                                    ln.contains("CẢNH BÁO") || ln.contains("TẠM DỪNG") || ln.contains("PHÁT HIỆN") -> palette.warning
                                    ln.contains("HOÀN TẤT") || ln.contains("OK:") -> palette.terminalGreen
                                    else -> palette.terminalText
                                }
                                Text(
                                    text = ln,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    color = lineColor
                                )
                            }
                        }
                    }
                }
            }
        }

        // tvOS / tvMacOS Launcher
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
                                scope.launch {
                                    taskDone = false
                                    taskLabel = "Đang kích hoạt tvOS Launcher…"
                                    taskProgress = 0.4f
                                    delay(160)
                                    val res = onRunCommandResult("cmd package set-home-activity com.techgenius.tvoslauncher/.MainActivity; input keyevent 3")
                                    if (res.isSuccess) {
                                        onToast("Đã đặt tvOS Launcher mặc định")
                                        finishTask("Đã đặt tvOS Launcher mặc định", 1200L)
                                        scanLaunchers()
                                    } else {
                                        taskLabel = null
                                        onToast("Lỗi: ${res.exceptionOrNull()?.message}")
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Đặt tvOS mặc định") }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/techgenius1/tvOS-Launcher/releases/latest"))
                            context.startActivity(intent)
                        }
                    ) { Text("Tải APK") }
                }
            }
        }

        item {
            GlassCard {
                Text("CleanYourTV (Dọn rác Android Box)", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Text("Dọn cache ứng dụng và tối ưu bộ nhớ Box qua ADB.", fontSize = 12.sp, color = palette.textSecondary)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (connectedHost != null) {
                            scope.launch {
                                taskDone = false
                                taskLabel = "Đang dọn bộ nhớ đệm (cache)…"
                                taskProgress = 0.35f
                                onRunCommandResult("pm trim-caches 999G")
                                taskLabel = "Đang giải phóng RAM chạy ngầm…"
                                taskProgress = 0.78f
                                val res = onRunCommandResult("am kill-all")
                                if (res.isSuccess) {
                                    onToast("Đã dọn cache & giải phóng RAM")
                                    finishTask("CleanYourTV hoàn tất!", 1300L)
                                } else {
                                    taskLabel = null
                                    onToast("Lỗi: ${res.exceptionOrNull()?.message}")
                                }
                            }
                        } else onToast("Hãy kết nối Box trước")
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
    warehouseStore: WarehouseStore,
    firebaseSync: FirebaseTeamSync,
    locationService: LocationService,
    adbClient: DirectADBClient,
    connectedHost: String?,
    installations: List<BoxInstallation>,
    history: List<InstallationHistoryEntry>,
    displayName: String,
    prefillMac: String = "",
    prefillEmail: String = "",
    prefillTrigger: Int = 0,
    cachedGps: ResolvedAddress? = null,
    onUpdateCachedGps: (ResolvedAddress) -> Unit = {},
    onDataChanged: () -> Unit,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val context = LocalContext.current
    var subTab by remember { mutableIntStateOf(0) } // 0: Lắp đặt mới | 1: Danh sách | 2: Nhóm
    LaunchedEffect(prefillTrigger) {
        if (prefillTrigger > 0) subTab = 0
    }
    val unseenCount by firebaseSync.unseenRemoteCount.collectAsState()

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
        // Segmented Capsule Switcher (iOS Liquid Glass)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = palette.inputBg,
            border = BorderStroke(1.dp, palette.border)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val listLabel = if (unseenCount > 0) "Danh sách (${installations.size}) • +$unseenCount" else "Danh sách (${installations.size})"
                listOf("Lắp mới", listLabel, "Kho (${warehouseStore.counts().inStock})", "Nhóm").forEachIndexed { idx, label ->
                    val selected = subTab == idx
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                subTab = idx
                                if (idx == 1) firebaseSync.clearUnseenRemote()
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) palette.accent else Color.Transparent
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) Color.White else palette.textSecondary
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        when (subTab) {
            0 -> InstallNewForm(
                context = context,
                boxStore = boxStore,
                warehouseStore = warehouseStore,
                locationService = locationService,
                adbClient = adbClient,
                connectedHost = connectedHost,
                displayName = displayName,
                prefillMac = prefillMac,
                prefillEmail = prefillEmail,
                prefillTrigger = prefillTrigger,
                cachedGps = cachedGps,
                onUpdateCachedGps = onUpdateCachedGps,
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

            2 -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    WarehouseSectionCard(
                        warehouseStore = warehouseStore,
                        onInstallBox = { pickedMac ->
                            subTab = 0
                            onToast("Đã chọn MAC $pickedMac từ kho — dán vào ô MAC khi lắp")
                        },
                        onToast = onToast
                    )
                }
            }
            3 -> TeamGroupView(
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
    warehouseStore: WarehouseStore,
    locationService: LocationService,
    adbClient: DirectADBClient,
    connectedHost: String?,
    displayName: String,
    prefillMac: String = "",
    prefillEmail: String = "",
    prefillTrigger: Int = 0,
    cachedGps: ResolvedAddress? = null,
    onUpdateCachedGps: (ResolvedAddress) -> Unit = {},
    onSaved: () -> Unit,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val scope = rememberCoroutineScope()

    var address by remember { mutableStateOf(cachedGps?.addressText.orEmpty()) }
    var lat by remember { mutableStateOf(cachedGps?.latitude) }
    var lon by remember { mutableStateOf(cachedGps?.longitude) }
    var gpsAccuracy by remember { mutableStateOf(cachedGps?.accuracyMeters) }
    var gpsLoading by remember { mutableStateOf(false) }
    var gpsStatusMsg by remember {
        mutableStateOf(
            if (cachedGps != null) {
                if (!cachedGps.addressText.isNullOrBlank()) "Đã gán sẵn vị trí GPS từ lúc mở app"
                else "Đã có toạ độ GPS từ lúc mở app"
            } else "Đang chuẩn bị lấy vị trí GPS…"
        )
    }
    var hasLocPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }

    var room by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var selectedActionType by remember { mutableStateOf(InstallationActionType.NEW_INSTALL) }
    var selectedService by remember { mutableStateOf(BoxServiceType.INTERNATIONAL) }
    var email by remember { mutableStateOf("") }
    var internationalId by remember { mutableStateOf("") }
    var serviceId by remember { mutableStateOf("") }
    var expiryDays by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var pasteRawText by remember { mutableStateOf("") }
    LaunchedEffect(mac) {
        val savedEmail = boxStore.getEmailForMac(mac)
        if (!savedEmail.isNullOrBlank() && email.isBlank()) {
            email = savedEmail
        }
    }
    LaunchedEffect(prefillTrigger) {
        if (prefillTrigger > 0) {
            if (prefillMac.isNotBlank()) mac = prefillMac
            val mapped = prefillEmail.ifBlank { boxStore.getEmailForMac(prefillMac).orEmpty() }
            if (mapped.isNotBlank()) email = mapped
        }
    }
    var showLiveScanner by remember { mutableStateOf(false) }
    var photoUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var previewPhotoRef by remember { mutableStateOf<String?>(null) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && photoUris.size < 2) {
            scope.launch {
                val savedPath = withContext(Dispatchers.IO) {
                    copyPhotoToInternalStorage(context, uri)
                }
                if (savedPath != null) {
                    photoUris = photoUris + savedPath
                    onToast("Đã đính kèm ảnh (${photoUris.size}/2)")
                } else {
                    onToast("Không lưu được ảnh đính kèm")
                }
            }
        }
    }

    val isDup = remember(mac) { boxStore.isDuplicateMac(mac) }

    fun fetchGpsAddress(forceFresh: Boolean = true, silent: Boolean = false) {
        if (!locationService.isLocationEnabled()) {
            gpsStatusMsg = "GPS đang tắt — hãy bật Vị trí trong Cài đặt máy"
            if (!silent) onToast("Vui lòng bật Vị trí (GPS) trong Cài đặt điện thoại")
            return
        }
        scope.launch {
            gpsLoading = true
            gpsStatusMsg = "Đang dò GPS vệ tinh lấy số nhà / ngõ ngách…"
            val res = locationService.getCurrentAddress(forceFresh = forceFresh)
            gpsLoading = false
            if (res != null) {
                onUpdateCachedGps(res)
                lat = res.latitude
                lon = res.longitude
                gpsAccuracy = res.accuracyMeters
                if (!res.addressText.isNullOrBlank()) {
                    address = res.addressText
                    gpsStatusMsg = "Đã chốt vị trí chi tiết"
                    if (!silent) onToast("Đã cập nhật địa chỉ GPS chi tiết")
                } else {
                    gpsStatusMsg = "Đã lưu toạ độ — chưa giải mã được tên đường"
                    if (!silent) onToast("Đã lưu toạ độ (${String.format(Locale.US, "%.5f, %.5f", res.latitude, res.longitude)})")
                }
            } else {
                gpsStatusMsg = "Chưa bắt được tín hiệu GPS — bấm Làm mới khi ở gần cửa sổ/ngoài trời"
                if (!silent) onToast("Không lấy được GPS — hãy thử lại")
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        val ok = granted.values.any { it }
        hasLocPerm = ok
        if (ok) {
            fetchGpsAddress(forceFresh = true, silent = false)
        } else {
            gpsStatusMsg = "Chưa cấp quyền Vị trí — bấm Cấp quyền để tự động lấy GPS"
            onToast("Bạn chưa cấp quyền Vị trí cho ứng dụng")
        }
    }

    // Chỉ tự lấy GPS nếu chưa có cache từ lúc mở app (chuyển tab không bị chờ lại)
    LaunchedEffect(Unit) {
        if (cachedGps != null) {
            if (lat == null) {
                lat = cachedGps.latitude
                lon = cachedGps.longitude
                gpsAccuracy = cachedGps.accuracyMeters
                if (address.isBlank() && !cachedGps.addressText.isNullOrBlank()) {
                    address = cachedGps.addressText
                }
            }
            return@LaunchedEffect
        }
        if (hasLocPerm && locationService.isLocationEnabled()) {
            fetchGpsAddress(forceFresh = false, silent = true)
        } else if (!hasLocPerm) {
            gpsStatusMsg = "Chưa cấp quyền Vị trí — chạm Cấp quyền GPS để tự động điền"
        } else {
            gpsStatusMsg = "GPS đang tắt — hãy bật Vị trí để tự động điền"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Live GPS Card (auto-fetch + mini map preview)
        GlassCard {
            Text("Dán nhanh tin kích hoạt (tự lọc & điền)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = palette.textPrimary)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = pasteRawText,
                onValueChange = { pasteRawText = it },
                placeholder = { Text("VD: kích hoạt dv stv(sakura) mac: ... id: ... id sakura: ... email: ...") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        val raw = pasteRawText.trim().ifBlank { clipText.trim() }
                        if (raw.isBlank()) {
                            onToast("Chưa có tin nhắn để lọc")
                            return@Button
                        }
                        if (pasteRawText.isBlank()) pasteRawText = raw
                        val p = ActivationMessageParser.parse(raw)
                        val filled = mutableListOf<String>()
                        selectedActionType = p.actionType
                        if (p.actionType == InstallationActionType.REINSTALL) filled += "Cài lại"
                        p.service?.let { selectedService = it; filled += it.shortLabel }
                        if (p.mac.isNotBlank()) { mac = p.mac; filled += "MAC" }
                        if (p.internationalId.isNotBlank()) { internationalId = p.internationalId; filled += "ID STV" }
                        if (p.serviceId.isNotBlank()) { serviceId = p.serviceId; filled += "ID DV" }
                        if (p.email.isNotBlank()) { email = p.email; filled += "Email" }
                        if (p.expiryDays.isNotBlank()) { expiryDays = p.expiryDays; filled += "Hạn SD" }
                        if (p.note.isNotBlank()) { note = p.note; filled += "Ghi chú" }
                        if (p.room.isNotBlank()) { room = p.room; filled += "Phòng" }
                        if (p.address.isNotBlank()) { address = p.address; filled += "Địa chỉ" }
                        onToast(if (filled.isNotEmpty()) "Đã tự điền: ${filled.joinToString(", ")}" else "Không nhận diện được thông tin")
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Dán & Tự điền", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                if (pasteRawText.isNotBlank()) {
                    OutlinedButton(onClick = { pasteRawText = "" }) {
                        Text("Xoá", fontSize = 12.sp)
                    }
                }
            }
        }
        GlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    gpsLoading -> palette.accent
                                    lat != null -> palette.success
                                    else -> palette.warning
                                }
                            )
                    )
                    Text("Vị trí GPS tự động", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                }
                if (hasLocPerm) {
                    TextButton(
                        onClick = { fetchGpsAddress(forceFresh = true, silent = false) },
                        enabled = !gpsLoading,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        if (gpsLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(15.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(if (gpsLoading) "Đang dò…" else "Làm mới", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(
                        onClick = { permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Cấp quyền GPS", fontSize = 11.sp)
                    }
                }
            }

            val accLabel = gpsAccuracy?.let { acc ->
                when {
                    acc <= 15f -> "±${acc.toInt()}m • Rất chính xác"
                    acc <= 35f -> "±${acc.toInt()}m • Chính xác tốt"
                    else -> "±${acc.toInt()}m • Tương đối"
                }
            }
            Text(
                text = listOfNotNull(gpsStatusMsg, accLabel).joinToString("  •  "),
                fontSize = 11.sp,
                color = if (lat != null) palette.success else palette.textSecondary
            )

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text("Địa chỉ lắp đặt (số nhà, ngõ, đường) *") },
                leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    IconButton(onClick = {
                        val q = address.trim()
                        if (q.length >= 4) {
                            scope.launch {
                                gpsLoading = true
                                val pos = locationService.geocodeAddress(q)
                                gpsLoading = false
                                if (pos != null) {
                                    lat = pos.first
                                    lon = pos.second
                                    gpsStatusMsg = "Đã định vị theo địa chỉ đang gõ"
                                    onToast("Đã chuyển bản đồ tới địa chỉ vừa nhập")
                                } else {
                                    onToast("Chưa tìm thấy toạ độ cho địa chỉ này")
                                }
                            }
                        }
                    }) {
                        Icon(Icons.Default.Search, contentDescription = "Định vị địa chỉ", tint = palette.accent)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3
            )
            LaunchedEffect(address) {
                val q = address.trim()
                if (q.length >= 8 && !locationService.looksLikeCoordinates(q)) {
                    delay(1000)
                    val pos = locationService.geocodeAddress(q)
                    if (pos != null) {
                        lat = pos.first
                        lon = pos.second
                        gpsStatusMsg = "Đã định vị theo địa chỉ đang gõ"
                    }
                }
            }

            if (lat != null && lon != null) {
                Spacer(Modifier.height(8.dp))
                val previewMarker = remember(lat, lon, address) {
                    listOf(
                        DtsMapMarker(
                            id = "current_install",
                            lat = lat!!,
                            lon = lon!!,
                            title = "Vị trí lắp đặt hiện tại",
                            subtitle = address.ifBlank { String.format(Locale.US, "%.5f, %.5f", lat, lon) },
                            badge = accLabel ?: "GPS",
                            colorHex = "#1877F2"
                        )
                    )
                }
                EmbeddedInteractiveMap(
                    markers = previewMarker,
                    defaultLat = lat!!,
                    defaultLon = lon!!,
                    defaultZoom = 17,
                    onOpenDirections = { dLat, dLon ->
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$dLat,$dLon")))
                    },
                    modifier = Modifier.fillMaxWidth().height(155.dp)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Toạ độ: ${String.format(Locale.US, "%.6f, %.6f", lat, lon)}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    color = palette.textSecondary
                )
            }
        }

        // 2. Box & MAC Card
        GlassCard {
            Text("Thiết bị Box & MAC", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = mac,
                onValueChange = { mac = it },
                label = { Text("Địa chỉ MAC *") },
                placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                leadingIcon = { Icon(Icons.Default.Router, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                isError = isDup,
                modifier = Modifier.fillMaxWidth()
            )
            if (isDup) {
                Spacer(Modifier.height(4.dp))
                StatusChip(label = "Cảnh báo: MAC này đã có trong danh sách đang chạy!", color = palette.danger)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { showLiveScanner = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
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
                                    onToast("Đã lấy MAC từ Box: ${fetchedMac.uppercase()}")
                                }.onFailure { onToast("Không đọc được từ Box: ${it.message}") }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Lấy từ Box", fontSize = 12.sp)
                }
            }
        }

        // 3. Service Picker Card
        GlassCard {
            Text("Gói dịch vụ", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BoxServiceType.entries.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        pair.forEach { svc ->
                            val selected = selectedService == svc
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { if (selectedService != svc) { selectedService = svc; serviceId = "" } },
                                color = if (selected) palette.accent else palette.inputBg,
                                border = BorderStroke(1.dp, if (selected) palette.accent else palette.border),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.Tv,
                                        contentDescription = null,
                                        tint = if (selected) Color.White else palette.accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = svc.label,
                                        color = if (selected) Color.White else palette.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = internationalId,
                    onValueChange = { internationalId = it.trim() },
                    label = { Text("ID STV") },
                    placeholder = { Text("VD: cc1d74ac5062") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (selectedService != BoxServiceType.INTERNATIONAL) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = serviceId,
                        onValueChange = { serviceId = it.trim() },
                        label = { Text("ID ${selectedService.label}") },
                        placeholder = { Text("VD: deee379335894") },
                        singleLine = true,
                        supportingText = { Text("Dịch vụ lưu vẫn là ${selectedService.label} (nhập kèm ID STV ở trên)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = expiryDays,
                    onValueChange = { expiryDays = it },
                    label = { Text("Hạn sử dụng") },
                    placeholder = { Text("VD: còn 74 ngày stv") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 4. Customer Details & Photos Card
        GlassCard {
            Text("Chi tiết & Ảnh nghiệm thu", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = room,
                    onValueChange = { room = it },
                    label = { Text("Số phòng") },
                    singleLine = true,
                    modifier = Modifier.weight(0.42f)
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email khách") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.weight(0.58f)
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Ghi chú kỹ thuật") },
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

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Hình ảnh nghiệm thu (${photoUris.size}/2)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = palette.textPrimary)
                if (photoUris.isNotEmpty()) {
                    TextButton(onClick = { photoUris = emptyList() }) {
                        Text("Xoá hết", fontSize = 11.5.sp, color = palette.danger)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                photoUris.forEach { ref ->
                    val thumb = remember(ref) { loadBitmapFromRef(context, ref, maxDim = 320) }
                    Box(
                        modifier = Modifier
                            .size(86.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.inputBg)
                            .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                            .clickable { previewPhotoRef = ref }
                    ) {
                        if (thumb != null) {
                            Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = "Xem ảnh",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(Icons.Default.BrokenImage, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.align(Alignment.Center))
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.7f))
                                .clickable { photoUris = photoUris.filterNot { it == ref } },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Xoá ảnh", tint = Color.White, modifier = Modifier.size(13.dp))
                        }
                    }
                }
                if (photoUris.size < 2) {
                    Surface(
                        modifier = Modifier
                            .size(86.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { photoPicker.launch("image/*") },
                        shape = RoundedCornerShape(12.dp),
                        color = palette.accentSoft,
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Default.AddAPhoto, contentDescription = null, tint = palette.accent, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.height(4.dp))
                            Text("Thêm ảnh", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
                        }
                    }
                }
            }
        }

        // Save CTA
        Button(
            onClick = {
                val normMac = boxStore.normalizeMac(mac)
                if (address.isBlank() || normMac.isBlank()) {
                    onToast("Vui lòng nhập đầy đủ Địa chỉ và MAC")
                    return@Button
                }
                boxStore.addInstallation(
                    BoxInstallation(
                        actionType = selectedActionType,
                        address = address.trim(),
                        macAddress = normMac,
                        service = selectedService,
                        room = room.trim().ifBlank { null },
                        email = email.trim().ifBlank { null },
                        internationalId = internationalId.trim().ifBlank { null },
                        serviceId = if (selectedService == BoxServiceType.INTERNATIONAL) null else serviceId.trim().ifBlank { null },
                        expiryDays = expiryDays.trim().ifBlank { null },
                        note = note.trim().ifBlank { null },
                        latitude = lat,
                        longitude = lon,
                        photoUris = photoUris.takeIf { it.isNotEmpty() }
                    ),
                    updatedBy = displayName
                )
                if (selectedActionType == InstallationActionType.NEW_INSTALL) {
                    val deducted = warehouseStore.markInstalledIfInWarehouse(
                        normMac,
                        listOfNotNull(room.trim().ifBlank { null }, address.trim().ifBlank { null }).joinToString(" - ")
                    )
                    if (deducted) {
                        onToast("Đã lưu ca & tự trừ 1 box khỏi kho!")
                    }
                } else if (selectedActionType == InstallationActionType.RETRIEVE) {
                    if (warehouseStore.recallToStock(normMac)) {
                        onToast("Đã thu hồi $normMac về lại kho!")
                    }
                }
                selectedActionType = InstallationActionType.NEW_INSTALL
                room = ""
                mac = ""
                email = ""
                internationalId = ""
                serviceId = ""
                expiryDays = ""
                note = "" 
                photoUris = emptyList()
                onSaved()
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Lưu bản lắp đặt", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
    }

    previewPhotoRef?.let { ref ->
        PhotoViewerDialog(photoRef = ref, onDismiss = { previewPhotoRef = null })
    }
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
    var detailTarget by remember { mutableStateOf<BoxInstallation?>(null) }
    var renewTarget by remember { mutableStateOf<BoxInstallation?>(null) }
    var renewDaysInput by remember { mutableStateOf("30") }
    var dateFilter by remember { mutableIntStateOf(0) } // 0: Tất cả, 1: Hôm nay, 2: 7 ngày, 3: 30 ngày
    var switchTarget by remember { mutableStateOf<Pair<BoxInstallation, BoxServiceType>?>(null) }
    var switchStvId by remember { mutableStateOf("") }
    var switchServiceId by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var previewPhotoRef by remember { mutableStateOf<String?>(null) }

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
            item.internationalId.orEmpty().lowercase().contains(q) ||
            item.expiryDays.orEmpty().lowercase().contains(q) ||
            item.serviceId.orEmpty().lowercase().contains(q) ||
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
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("Tất cả", "Hôm nay", "7 ngày", "30 ngày").forEachIndexed { idx, label ->
                FilterChip(
                    selected = dateFilter == idx,
                    onClick = { dateFilter = idx },
                    label = { Text(label, fontSize = 11.5.sp) }
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Tìm MAC, địa chỉ, phòng, email, ghi chú…", fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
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
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val nowMs = System.currentTimeMillis()
                val dateFiltered = currentList.filter { item ->
                    when (dateFilter) {
                        1 -> {
                            val calNow = Calendar.getInstance()
                            val calItem = Calendar.getInstance().apply { timeInMillis = item.installedAt }
                            calNow.get(Calendar.YEAR) == calItem.get(Calendar.YEAR) &&
                                calNow.get(Calendar.DAY_OF_YEAR) == calItem.get(Calendar.DAY_OF_YEAR)
                        }
                        2 -> nowMs - item.installedAt <= 7L * 24 * 60 * 60 * 1000
                        3 -> nowMs - item.installedAt <= 30L * 24 * 60 * 60 * 1000
                        else -> true
                    }
                }
                items(dateFiltered, key = { it.id }) { item ->
                    val firstPhoto = item.photoUris?.firstOrNull()
                    val firstThumb = remember(firstPhoto) { firstPhoto?.let { loadBitmapFromRef(context, it, maxDim = 220) } }
                    GlassCard(modifier = Modifier.clickable { actionTarget = item }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            if (firstThumb != null) {
                                Image(
                                    bitmap = firstThumb.asImageBitmap(),
                                    contentDescription = "Ảnh lắp đặt",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(62.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { previewPhotoRef = firstPhoto }
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(item.macAddress, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = palette.accent, fontSize = 14.sp)
                                    StatusChip(
                                        label = item.actionType.label,
                                        color = if (item.actionType == InstallationActionType.RETRIEVE) palette.danger else palette.success
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = palette.warning, modifier = Modifier.size(14.dp).padding(top = 1.dp))
                                    Text(item.address, fontSize = 12.5.sp, color = palette.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.height(4.dp))
                                val meta = listOfNotNull(
                                    item.service.shortLabel,
                                    item.internationalId?.takeIf { it.isNotBlank() }?.let { "ID STV: $it" },
                                    item.serviceId?.takeIf { it.isNotBlank() }?.let { "ID ${item.service.shortLabel}: $it" },

                                    item.room?.let { "Phòng $it" },
                                    item.email
                                ).joinToString(" • ")
                                Text(meta, fontSize = 11.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val liveExpText = item.expiryDisplayText()
                                val expSoon = item.isExpiringSoon()
                                if (!liveExpText.isNullOrBlank()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = liveExpText,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (expSoon) FontWeight.Bold else FontWeight.SemiBold,
                                        color = if (expSoon) palette.danger else palette.success
                                    )
                                }
                            }
                        }
                        val count = item.photoUris?.size ?: 0
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            AssistChip(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Kích hoạt", item.activationMessage))
                                    onToast("Đã copy tin kích hoạt")
                                },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                label = { Text("Copy tin", fontSize = 11.sp) }
                            )
                            AssistChip(
                                onClick = { detailTarget = item },
                                leadingIcon = { Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                label = { Text("Chi tiết", fontSize = 11.sp) }
                            )
                            if (item.actionType != InstallationActionType.RETRIEVE && item.isExpiringSoon()) {
                                AssistChip(
                                    onClick = { renewTarget = item; renewDaysInput = "30" },
                                    leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null, tint = palette.danger, modifier = Modifier.size(14.dp)) },
                                    label = { Text("Gia hạn", fontSize = 11.sp, color = palette.danger, fontWeight = FontWeight.Bold) }
                                )
                            }
                            if (count > 0) StatusChip(label = "$count ảnh", color = palette.accent)
                            if (item.hasLocation) {
                                AssistChip(
                                    onClick = {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=${item.latitude},${item.longitude}")))
                                    },
                                    leadingIcon = { Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                    label = { Text("Chỉ đường", fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    actionTarget?.let { target ->
        val isRetrieved = target.actionType == InstallationActionType.RETRIEVE
        Dialog(onDismissRequest = { actionTarget = null }) {
            Surface(
                color = palette.card,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Header synced with app theme
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.accentSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Tv, contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                target.macAddress,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp,
                                color = palette.textPrimary
                            )
                            Text(
                                listOfNotNull(
                                    target.service.label,
                                    target.room?.takeIf { it.isNotBlank() },
                                    if (isRetrieved) "Đã thu hồi" else null
                                ).joinToString(" • "),
                                fontSize = 11.5.sp,
                                color = if (isRetrieved) palette.warning else palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { actionTarget = null }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Đóng", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                        }
                    }

                    // Attached photos
                    val targetPhotos = target.photoUris.orEmpty()
                    if (targetPhotos.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Ảnh đính kèm (${targetPhotos.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textSecondary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                targetPhotos.forEach { ref ->
                                    val thumb = remember(ref) { loadBitmapFromRef(context, ref, maxDim = 320) }
                                    Box(
                                        modifier = Modifier
                                            .size(68.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(palette.inputBg)
                                            .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                                            .clickable { previewPhotoRef = ref }
                                    ) {
                                        if (thumb != null) {
                                            Image(
                                                bitmap = thumb.asImageBitmap(),
                                                contentDescription = "Xem ảnh",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(
                                                Icons.Default.BrokenImage,
                                                contentDescription = null,
                                                tint = palette.textSecondary,
                                                modifier = Modifier.align(Alignment.Center)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Action helper lambda
                    @Composable
                    fun ActionRow(
                        label: String,
                        subtitle: String? = null,
                        icon: androidx.compose.ui.graphics.vector.ImageVector,
                        tint: Color = palette.accent,
                        onClick: () -> Unit
                    ) {
                        Surface(
                            color = palette.cardElevated,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onClick)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(tint.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = if (tint == palette.danger) palette.danger else palette.textPrimary)
                                    if (!subtitle.isNullOrBlank()) {
                                        Text(subtitle, fontSize = 11.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionRow(
                            label = "Sửa thông tin",
                            subtitle = "Cập nhật MAC, ID dịch vụ, ghi chú, ngày hạn",
                            icon = Icons.Default.Edit,
                            tint = palette.accent,
                            onClick = { editTarget = target; actionTarget = null }
                        )

                        if (!isRetrieved) {
                            Text(
                                "Chuyển đổi dịch vụ",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textSecondary,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            BoxServiceType.entries.filter { it != target.service }.forEach { newSvc ->
                                ActionRow(
                                    label = "Đổi sang ${newSvc.label}",
                                    icon = Icons.Default.SwapHoriz,
                                    tint = palette.accent,
                                    onClick = {
                                        switchTarget = target to newSvc
                                        switchStvId = target.internationalId.orEmpty()
                                        switchServiceId = ""
                                        actionTarget = null
                                    }
                                )
                            }
                            ActionRow(
                                label = "Thu hồi box",
                                subtitle = "Đưa vào mục Đã thu hồi & khoá đổi dịch vụ",
                                icon = Icons.Default.Inventory2,
                                tint = palette.warning,
                                onClick = {
                                    boxStore.updateInstallation(target.copy(actionType = InstallationActionType.RETRIEVE), summary = "Thu hồi box", updatedBy = displayName)
                                    onDataChanged()
                                    onToast("Đã chuyển sang mục Đã thu hồi")
                                    actionTarget = null
                                }
                            )
                        } else {
                            Surface(
                                color = palette.warning.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "Box đã thu hồi — đã khoá đổi dịch vụ & thay thế box lỗi.",
                                    fontSize = 11.5.sp,
                                    color = palette.warning,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        if (target.hasLocation) {
                            ActionRow(
                                label = "Mở vị trí trên Google Maps",
                                subtitle = String.format(Locale.US, "%.5f, %.5f", target.latitude, target.longitude),
                                icon = Icons.Default.Map,
                                tint = palette.success,
                                onClick = {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=${target.latitude},${target.longitude}")))
                                    actionTarget = null
                                }
                            )
                        }

                        ActionRow(
                            label = "Xoá bản lắp đặt",
                            subtitle = "Không thể hoàn tác sau khi xoá",
                            icon = Icons.Default.Delete,
                            tint = palette.danger,
                            onClick = {
                                boxStore.deleteInstallation(target.id, displayName)
                                onDataChanged()
                                onToast("Đã xoá bản lắp đặt")
                                actionTarget = null
                            }
                        )
                    }

                    OutlinedButton(
                        onClick = { actionTarget = null },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Đóng", fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    }
                }
            }
        }
    }
    previewPhotoRef?.let { ref ->
        PhotoViewerDialog(photoRef = ref, onDismiss = { previewPhotoRef = null })
    }




    renewTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renewTarget = null },
            title = { Text("Gia hạn Box • ${target.macAddress}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        target.expiryDisplayText() ?: "Chưa có hạn sử dụng",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.danger
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(30, 90, 180, 365).forEach { d ->
                            FilterChip(
                                selected = renewDaysInput == d.toString(),
                                onClick = { renewDaysInput = d.toString() },
                                label = { Text("+$d", fontSize = 11.sp) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = renewDaysInput,
                        onValueChange = { renewDaysInput = it.filter(Char::isDigit) },
                        label = { Text("Số ngày gia hạn thêm") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val addDays = renewDaysInput.toIntOrNull()?.takeIf { it > 0 }
                    if (addDays == null) {
                        onToast("Nhập số ngày gia hạn hợp lệ (> 0)")
                        return@Button
                    }
                    val now = System.currentTimeMillis()
                    val base = maxOf(target.effectiveExpiryAt() ?: now, now)
                    val newExpiryAt = base + addDays.toLong() * 86_400_000L
                    val newRem = (((newExpiryAt - now) + 86_399_999L) / 86_400_000L).toInt()
                    boxStore.updateInstallation(
                        target.copy(expiryAt = newExpiryAt, expiryDays = "còn $newRem ngày"),
                        summary = "Gia hạn thêm $addDays ngày (còn $newRem ngày)",
                        updatedBy = displayName
                    )
                    onDataChanged()
                    onToast("Đã gia hạn +$addDays ngày (tổng còn $newRem ngày)")
                    renewTarget = null
                }) { Text("Xác nhận gia hạn") }
            },
            dismissButton = {
                TextButton(onClick = { renewTarget = null }) { Text("Huỷ") }
            }
        )
    }

    detailTarget?.let { item ->
        val dtFmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()) }
        AlertDialog(
            onDismissRequest = { detailTarget = null },
            title = { Text("Chi tiết Box • ${item.macAddress}", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text("Tác vụ: ${item.actionType.label}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
                    Text("Ngày giờ: ${dtFmt.format(Date(item.installedAt))}", fontSize = 12.5.sp, color = palette.textPrimary)
                    Text("Dịch vụ: ${item.service.label}" + (item.previousService?.let { " (cũ: ${it.label})" } ?: ""), fontSize = 12.5.sp, color = palette.textPrimary)
                    item.oldMacAddress?.takeIf { it.isNotBlank() }?.let { Text("MAC cũ: $it", fontSize = 12.5.sp, color = palette.textSecondary) }
                    item.internationalId?.takeIf { it.isNotBlank() }?.let { Text("ID STV: $it", fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, color = palette.textPrimary) }
                    item.serviceId?.takeIf { it.isNotBlank() }?.let { Text("ID ${item.service.label}: $it", fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, color = palette.accent) }
                    item.expiryDisplayText()?.let { expText ->
                        val expColor = if (item.isExpiringSoon()) palette.danger else palette.success
                        Text("Hạn sử dụng: $expText", fontSize = 12.5.sp, color = expColor, fontWeight = FontWeight.Bold)
                    }
                    item.effectiveExpiryAt()?.let { expMs ->
                        Text("Mốc hết hạn: ${dtFmt.format(Date(expMs))}", fontSize = 11.5.sp, color = palette.textSecondary)
                    }
                    item.email?.takeIf { it.isNotBlank() }?.let { Text("Email AirDroid: $it", fontSize = 12.5.sp, color = palette.success) }
                    item.room?.takeIf { it.isNotBlank() }?.let { Text("Phòng / Tầng: $it", fontSize = 12.5.sp, color = palette.textPrimary) }
                    Text("Địa chỉ: ${item.address}", fontSize = 12.5.sp, color = palette.textPrimary)
                    if (item.hasLocation) {
                        Text("GPS: ${String.format(Locale.US, "%.6f, %.6f", item.latitude, item.longitude)}", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = palette.textSecondary)
                    }
                    item.note?.takeIf { it.isNotBlank() }?.let { Text("Ghi chú: $it", fontSize = 12.5.sp, color = palette.textSecondary) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Tin Box", item.activationMessage))
                    onToast("Đã copy tin ${item.actionType.label.lowercase()}")
                }) { Text("Copy tin") }
            },
            dismissButton = {
                TextButton(onClick = { detailTarget = null }) { Text("Đóng") }
            }
        )
    }

    switchTarget?.let { (target, newSvc) ->
        AlertDialog(
            onDismissRequest = { switchTarget = null },
            title = { Text("Đổi dịch vụ: ${target.service.shortLabel} → ${newSvc.shortLabel}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (newSvc == BoxServiceType.INTERNATIONAL)
                            "Dịch vụ Quốc tế dùng 1 ID duy nhất (ID STV)."
                        else
                            "Nhập ID mới cho ${newSvc.label} thay cho ID cũ của ${target.service.label}.",
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                    OutlinedTextField(
                        value = switchStvId,
                        onValueChange = { switchStvId = it.trim() },
                        label = { Text("ID STV") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (newSvc != BoxServiceType.INTERNATIONAL) {
                        OutlinedTextField(
                            value = switchServiceId,
                            onValueChange = { switchServiceId = it.trim() },
                            label = { Text("ID ${newSvc.label} mới *") },
                            placeholder = { Text("Nhập ID ${newSvc.shortLabel} mới") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cleanSid = switchServiceId.trim()
                    if (newSvc != BoxServiceType.INTERNATIONAL && cleanSid.isBlank()) {
                        onToast("Vui lòng nhập ID ${newSvc.shortLabel} mới")
                        return@TextButton
                    }
                    boxStore.updateInstallation(
                        target.copy(
                            actionType = InstallationActionType.SWITCH_SERVICE,
                            previousService = target.service,
                            service = newSvc,
                            internationalId = switchStvId.trim().ifBlank { null },
                            serviceId = if (newSvc == BoxServiceType.INTERNATIONAL) null else cleanSid
                        ),
                        summary = "Chuyển dịch vụ ${target.service.shortLabel} → ${newSvc.shortLabel}",
                        updatedBy = displayName
                    )
                    onDataChanged()
                    onToast("Đã chuyển sang ${newSvc.label}")
                    switchTarget = null
                }) { Text("Xác nhận đổi") }
            },
            dismissButton = {
                TextButton(onClick = { switchTarget = null }) { Text("Huỷ") }
            }
        )
    }

    editTarget?.let { target ->
        var mac by remember { mutableStateOf(target.macAddress) }
        var addr by remember { mutableStateOf(target.address) }
        var room by remember { mutableStateOf(target.room.orEmpty()) }
        var email by remember { mutableStateOf(target.email.orEmpty()) }
        var note by remember { mutableStateOf(target.note.orEmpty()) }
        var addRenewDays by remember { mutableStateOf("") }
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
                    OutlinedTextField(
                        value = addRenewDays,
                        onValueChange = { addRenewDays = it.filter(Char::isDigit) },
                        label = { Text("Gia hạn thêm (ngày) — hiện ${target.expiryDisplayText() ?: "chưa đặt"}") },
                        placeholder = { Text("VD: 30 (để trống nếu không đổi)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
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
                            note = note.trim().ifBlank { null },
                            expiryAt = run {
                                val addD = addRenewDays.toIntOrNull()?.takeIf { it > 0 }
                                if (addD != null) {
                                    val now = System.currentTimeMillis()
                                    val base = maxOf(target.effectiveExpiryAt() ?: now, now)
                                    base + addD.toLong() * 86_400_000L
                                } else target.effectiveExpiryAt()
                            },
                            expiryDays = run {
                                val addD = addRenewDays.toIntOrNull()?.takeIf { it > 0 }
                                if (addD != null) {
                                    val now = System.currentTimeMillis()
                                    val base = maxOf(target.effectiveExpiryAt() ?: now, now)
                                    val newRem = (((base + addD.toLong() * 86_400_000L - now) + 86_399_999L) / 86_400_000L).toInt()
                                    "còn $newRem ngày"
                                } else target.expiryDays
                            }
                        ),
                        summary = addRenewDays.toIntOrNull()?.takeIf { it > 0 }?.let { "Cập nhật & gia hạn +$it ngày" } ?: "Cập nhật thông tin",
                        updatedBy = displayName
                    )
                    onDataChanged()
                    onToast("Đã cập nhật")
                    editTarget = null
                }) { Text("Lưu") }
            },
            dismissButton = { TextButton(onClick = { editTarget = null }) { Text("Huỷ") } }
        )
    }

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

    var subTab by remember { mutableIntStateOf(0) } // 0: Báo cáo & Sao lưu | 1: Bản đồ
    var exportRangeIdx by remember { mutableIntStateOf(0) } // 0..5
    var showAdbPins by remember { mutableStateOf(true) }
    var showInstallPins by remember { mutableStateOf(true) }

    val rangeLabels = listOf("Tất cả", "Hôm nay", "7 ngày", "30 ngày", "90 ngày", "1 năm")

    fun inRange(ts: Long): Boolean {
        val diff = System.currentTimeMillis() - ts
        return when (exportRangeIdx) {
            1 -> diff <= 86_400_000L
            2 -> diff <= 7L * 86_400_000L
            3 -> diff <= 30L * 86_400_000L
            4 -> diff <= 90L * 86_400_000L
            5 -> diff <= 365L * 86_400_000L
            else -> true
        }
    }

    val filteredBoxes = boxes.filter { inRange(it.completedAt ?: it.lastSeen) }
    val filteredInstallations = installations.filter { inRange(it.installedAt) }
    val filteredHistory = history.filter { inRange(it.timestamp) }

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
    val weekCount = installations.count { System.currentTimeMillis() - it.installedAt <= 7L * 86_400_000L }
    val memberStats = history.groupBy { it.updatedBy?.ifBlank { "Ẩn danh" } ?: "Ẩn danh" }
        .map { (name, items) -> name to items.size }
        .sortedByDescending { it.second }

    val adbCompletedCount = boxes.count { it.isCompleted }
    val adbMacCount = boxes.count { !it.macAddress.isNullOrBlank() }
    val adbLocatedCount = boxes.count { it.hasLocation }
    val installLocatedCount = installations.count { it.hasLocation }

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

    fun exportBoxesCsv() {
        val df = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("vi", "VN"))
        fun esc(v: String) = "\"" + v.replace("\"", "\"\"") + "\""
        val sb = StringBuilder("\uFEFF")
        sb.appendLine("STT,Tên hiển thị,IP,Cổng,Địa chỉ MAC,Email AirDroid,Trạng thái,Ghi chú,Thời gian hoàn tất,Địa chỉ vị trí,Vĩ độ,Kinh độ,Link Google Maps")
        filteredBoxes.forEachIndexed { idx, b ->
            val mapUrl = if (b.hasLocation) "https://maps.google.com/?q=${b.latitude},${b.longitude}" else ""
            val row = listOf(
                (idx + 1).toString(),
                b.displayTitle,
                b.host,
                b.port.toString(),
                b.macAddress.orEmpty(),
                b.airDroidEmail.orEmpty(),
                if (b.isCompleted) "Đã làm xong" else "Chưa làm",
                b.note.orEmpty(),
                b.completedAt?.let { df.format(Date(it)) }.orEmpty(),
                b.locationName.orEmpty(),
                b.latitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                b.longitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                mapUrl
            ).joinToString(",") { esc(it) }
            sb.appendLine(row)
        }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, "DTS_BaoCao_ADB_${System.currentTimeMillis()}.csv")
        f.writeText(sb.toString(), Charsets.UTF_8)
        shareFile(f, "text/csv")
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Dashboard thống kê nhanh & tổng kết ca (copy Zalo/Telegram) — giống iOS
        GlassCard {
            Text("Thống kê nhanh & Tổng kết ca", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
            Spacer(Modifier.height(4.dp))
            Text("Hôm nay: $todayCount • 7 ngày: $weekCount • Đã thu hồi: $retrievedCount", fontSize = 12.sp, color = palette.textSecondary)
            Spacer(Modifier.height(8.dp))
            BoxServiceType.entries.forEach { svc ->
                val count = activeBoxes.count { it.service == svc }
                val ratio = if (activeBoxes.isNotEmpty()) count.toFloat() / activeBoxes.size.toFloat() else 0f
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(svc.label, fontSize = 11.5.sp, color = palette.textPrimary)
                    Text("$count", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                }
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp))
                )
            }
            if (memberStats.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Hoạt động theo thành viên", fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = palette.textPrimary)
                memberStats.take(5).forEach { (name, count) ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(name, fontSize = 11.5.sp, color = palette.textSecondary)
                        Text("$count thao tác", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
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
                ) { Text("Copy tổng kết ca", fontSize = 12.sp) }
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, buildShiftSummary())
                        }
                        context.startActivity(Intent.createChooser(intent, "Gửi báo cáo ca"))
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Gửi Zalo / Tele", fontSize = 12.sp) }
            }
        }

        // 2 tab con giống iOS: Báo cáo & Sao lưu | Bản đồ
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Báo cáo & Sao lưu", "Bản đồ (${adbLocatedCount + installLocatedCount})").forEachIndexed { idx, label ->
                val active = subTab == idx
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { subTab = idx },
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) palette.accent else palette.card,
                    border = BorderStroke(1.dp, if (active) palette.accent else palette.border)
                ) {
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (active) Color.White else palette.textSecondary,
                        modifier = Modifier.padding(vertical = 9.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = 1
                    )
                }
            }
        }

        if (subTab == 0) {
            // ===== Tổng quan danh sách Box (4 ô KPI giống iOS) =====
            GlassCard {
                Text("Tổng quan danh sách Box", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BackupSummaryTile("Tổng", boxes.size.toString(), palette.accent, Modifier.weight(1f))
                    BackupSummaryTile("Đã làm", adbCompletedCount.toString(), palette.success, Modifier.weight(1f))
                    BackupSummaryTile("Có MAC", adbMacCount.toString(), palette.accent, Modifier.weight(1f))
                    BackupSummaryTile("Có GPS", adbLocatedCount.toString(), palette.warning, Modifier.weight(1f))
                }
            }

            // ===== Xuất báo cáo Excel (có bộ lọc ngày giống iOS) =====
            GlassCard {
                Text("Xuất báo cáo Excel (.xlsx / .csv)", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rangeLabels.forEachIndexed { idx, lbl ->
                        val active = exportRangeIdx == idx
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { exportRangeIdx = idx },
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) palette.success else palette.inputBg
                        ) {
                            Text(
                                text = lbl,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) Color.White else palette.textSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Khoảng lọc hiện tại: ${filteredBoxes.size} Box ADB • ${filteredInstallations.size} Lắp đặt • ${filteredHistory.size} Nhật ký.",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { exportBoxesCsv() },
                    enabled = filteredBoxes.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.success),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Xuất báo cáo Excel (${filteredBoxes.size} Box ADB)")
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        scope.launch {
                            val file = withContext(Dispatchers.IO) {
                                XLSXExporter.export(context, filteredBoxes, filteredInstallations, filteredHistory)
                            }
                            shareFile(file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                        }
                    },
                    enabled = filteredBoxes.isNotEmpty() || filteredInstallations.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Xuất gộp .xlsx (4 Sheet: ADB + Lắp đặt + Nhật ký + TK)", fontSize = 12.sp)
                }
            }

            // ===== Sao lưu & Khôi phục JSON v4 =====
            GlassCard {
                Text("Sao lưu & khôi phục khi xoá app (JSON v4)", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Text("Lưu file .json (gồm danh sách Box, MAC, GPS, trạng thái, ghi chú, macro, lắp đặt & nhật ký) — tương thích 2 chiều iOS ↔ Android.", fontSize = 12.sp, color = palette.textSecondary)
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
                    ) { Text("Sao lưu JSON") }
                    OutlinedButton(
                        onClick = { importLauncher.launch("application/json") },
                        modifier = Modifier.weight(1f)
                    ) { Text("Khôi phục") }
                }
            }
        } else {
            // ===== Tab con Bản đồ (giống iOS: tích lọc ADB / Lắp đặt + mở Google Maps) =====
            val adbPins = if (showAdbPins) boxes.filter { it.hasLocation } else emptyList()
            val instPins = if (showInstallPins) installations.filter { it.hasLocation } else emptyList()
            val totalPins = adbPins.size + instPins.size

            GlassCard {
                Text("Bản đồ vị trí ($totalPins điểm)", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = showAdbPins,
                        onClick = { showAdbPins = !showAdbPins },
                        label = { Text("ADB ($adbLocatedCount)", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = showInstallPins,
                        onClick = { showInstallPins = !showInstallPins },
                        label = { Text("Lắp đặt ($installLocatedCount)", fontSize = 12.sp) }
                    )
                }
                if (totalPins == 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Chưa có điểm nào có toạ độ GPS. Khi lưu Lắp đặt có bấm nút lấy GPS, các điểm sẽ hiển thị tại đây.",
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                }
            }

            val mapMarkers = remember(instPins, adbPins) {
                buildList {
                    instPins.forEach { inst ->
                        val ilat = inst.latitude ?: return@forEach
                        val ilon = inst.longitude ?: return@forEach
                        add(
                            DtsMapMarker(
                                id = "inst_${inst.id}",
                                lat = ilat,
                                lon = ilon,
                                title = inst.macAddress,
                                subtitle = listOfNotNull(inst.address, inst.room?.let { "Phòng $it" }, inst.note?.takeIf { it.isNotBlank() }).joinToString(" • "),
                                badge = inst.service.shortLabel,
                                colorHex = "#FF9500"
                            )
                        )
                    }
                    adbPins.forEach { box ->
                        val blat = box.latitude ?: return@forEach
                        val blon = box.longitude ?: return@forEach
                        add(
                            DtsMapMarker(
                                id = "adb_${box.id}",
                                lat = blat,
                                lon = blon,
                                title = box.displayTitle,
                                subtitle = listOfNotNull(box.locationName, box.address, box.note?.takeIf { it.isNotBlank() }).joinToString(" • "),
                                badge = if (box.isCompleted) "ADB Đã làm" else "ADB",
                                colorHex = "#31A24C"
                            )
                        )
                    }
                }
            }
            EmbeddedInteractiveMap(
                markers = mapMarkers,
                onOpenDirections = { dLat, dLon ->
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$dLat,$dLon")))
                },
                modifier = Modifier.fillMaxWidth().height(340.dp)
            )

            instPins.forEach { inst ->
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(inst.macAddress, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = palette.textPrimary)
                        StatusChip(label = inst.service.shortLabel, color = palette.warning)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(inst.address, fontSize = 12.sp, color = palette.accent)
                    if (!inst.room.isNullOrBlank()) Text("Phòng: ${inst.room}", fontSize = 11.5.sp, color = palette.textPrimary)
                    Text(
                        "GPS: ${String.format(Locale.US, "%.5f, %.5f", inst.latitude, inst.longitude)}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            val uri = Uri.parse("https://maps.google.com/?q=${inst.latitude},${inst.longitude}")
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.warning),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Chỉ đường Google Maps", fontSize = 12.sp)
                    }
                }
            }

            adbPins.forEach { box ->
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(box.displayTitle, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = palette.textPrimary)
                        StatusChip(label = if (box.isCompleted) "Đã làm" else "Chưa làm", color = if (box.isCompleted) palette.success else palette.textSecondary)
                    }
                    Text(box.address, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = palette.textSecondary)
                    if (!box.locationName.isNullOrBlank()) Text(box.locationName, fontSize = 12.sp, color = palette.accent)
                    Text(
                        "GPS: ${String.format(Locale.US, "%.5f, %.5f", box.latitude, box.longitude)}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            val uri = Uri.parse("https://maps.google.com/?q=${box.latitude},${box.longitude}")
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.success),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Chỉ đường Google Maps", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupSummaryTile(
    title: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalDtsPalette.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.12f)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = color)
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textSecondary, maxLines = 1)
        }
    }
}

@Composable
private fun AboutTab(
    authStore: DtsAuthStore,
    onToast: (String) -> Unit,
    currentVersionName: String,
    isCheckingUpdate: Boolean,
    onCheckUpdateNow: () -> Unit,
    displayName: String,
    onSaveDisplayName: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    var nameInput by remember(displayName) { mutableStateOf(displayName) }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AccountProfileCard(authStore = authStore, onToast = onToast)
        // Chỉ giữ icon + phiên bản + 1 nút cập nhật thủ công, ẩn toàn bộ cấu hình repo
        GlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.accentSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.SystemUpdate,
                            contentDescription = "Cập nhật",
                            tint = palette.accent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column {
                        Text("Commal Tools", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
                        Text("v$currentVersionName", fontSize = 12.sp, color = palette.textSecondary)
                    }
                }
                Button(
                    onClick = onCheckUpdateNow,
                    enabled = !isCheckingUpdate,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    if (isCheckingUpdate) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Text("Cập nhật", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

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
            Text("Tính năng chính", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.textPrimary)
            Spacer(Modifier.height(8.dp))
            val features = listOf(
                "Quét LAN & Tự kết nối lại ADB" to "Tự nhận diện Wi-Fi / Hotspot, lưu Box vừa nối để tự kết nối lại khi thoát app ra vào lại.",
                "Nhận diện MAC & gán Email AirDroid" to "Tự lấy MAC làm tên hiển thị, lưu kèm Email AirDroid và nút Gán sang lắp mới.",
                "Tự động hoá AirDroid 10 bước" to "Tự dọn Update, Quảng cáo, Storage, Complete action using, bật Remote Control & về Home.",
                "Lắp đặt & ID theo từng dịch vụ" to "Dán nhanh tin kích hoạt tự lọc (stv(sakura), itv = Nhật), phân biệt 1 ID STV (Quốc tế) và 2 ID (Nhật/Sakura/Newhome).",
                "Hạn sử dụng, Chi tiết & Lọc ngày" to "Lưu Hạn sử dụng, xem Chi tiết đầy đủ kèm ngày giờ, copy đúng loại tác vụ & lọc danh sách theo ngày.",
                "GPS & Định vị địa chỉ gõ tay" to "Tự lấy GPS tiếng Việt, gõ địa chỉ bất kỳ tự định vị ghim bản đồ & hiện nhãn MAC trên bản đồ.",
                "Đồng bộ Nhóm Firebase (không cần login)" to "Lưu kép Local + Cloud riêng phần Lắp đặt & Nhật ký, gắn tên kỹ thuật viên theo mã nhóm.",
                "Xuất Excel .xlsx đa sheet & JSON v4" to "Xuất đầy đủ MAC, ID STV, ID dịch vụ, Hạn sử dụng, Email AirDroid và sao lưu 2 chiều iOS ↔ Android."
            )
            features.forEachIndexed { idx, (title, desc) ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = palette.accent)
                    Text(desc, fontSize = 11.5.sp, color = palette.textSecondary)
                }
                if (idx < features.lastIndex) {
                    HorizontalDivider(color = palette.border, thickness = 0.5.dp)
                }
            }
        }

        Text(
            text = "DTS v$currentVersionName • © 2026 DTS@2026",
            fontSize = 12.sp,
            color = palette.textSecondary,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)
        )
    }
}
