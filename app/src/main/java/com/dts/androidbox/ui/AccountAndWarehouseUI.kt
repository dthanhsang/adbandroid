package com.dts.androidbox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.sp
import com.dts.androidbox.ui.theme.LocalDtsPalette
import androidx.core.content.FileProvider
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import com.dts.androidbox.service.DtsAuthStore
import com.dts.androidbox.service.WarehouseBox
import com.dts.androidbox.service.WarehouseStatus
import com.dts.androidbox.service.WarehouseStore

private val AuthBg = Color(0xFF0B1120)
private val AuthCard = Color(0xFF131C2E)
private val AuthBorder = Color(0xFF22304A)
private val AuthBlue = Color(0xFF2563EB)
private val AuthGreen = Color(0xFF10B981)
private val AuthAmber = Color(0xFFF59E0B)
private val AuthRed = Color(0xFFEF4444)


private const val GOOGLE_WEB_CLIENT_ID = "1080487133665-fudcccc9342s8euops1uhfibht5gih0g.apps.googleusercontent.com"

private fun createTempMacPhotoUri(context: Context): Uri {
    val dir = File(context.cacheDir, "mac_scan").apply { mkdirs() }
    val file = File(dir, "mac_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

private fun extractMacFromImageUri(
    context: Context,
    uri: Uri,
    onResult: (String?) -> Unit
) {
    runCatching {
        val image = InputImage.fromFilePath(context, uri)
        val barcodeClient = BarcodeScanning.getClient()
        val textClient = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        barcodeClient.process(image)
            .addOnSuccessListener { barcodes ->
                val hit = barcodes.firstNotNullOfOrNull { bc ->
                    bc.rawValue?.let { MacRegexHelper.extract(it) }
                }
                if (hit != null) {
                    onResult(hit)
                } else {
                    textClient.process(image)
                        .addOnSuccessListener { visionText ->
                            onResult(MacRegexHelper.extract(visionText.text))
                        }
                        .addOnFailureListener { onResult(null) }
                }
            }
            .addOnFailureListener {
                textClient.process(image)
                    .addOnSuccessListener { visionText ->
                        onResult(MacRegexHelper.extract(visionText.text))
                    }
                    .addOnFailureListener { onResult(null) }
            }
    }.onFailure { onResult(null) }
}

@Composable
fun DtsAuthGateScreen(
    authStore: DtsAuthStore,
    onAuthenticated: (String) -> Unit
) {
    val context = LocalContext.current
    var isSignup by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPass by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    var showForgotDialog by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var isGoogleLoading by remember { mutableStateOf(false) }
    val googleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            val idToken = account?.idToken
            if (idToken.isNullOrBlank()) {
                errorMsg = "Không lấy được mã xác thực Google. Vui lòng thử lại."
                isGoogleLoading = false
            } else {
                scope.launch {
                    val (ok, msg) = authStore.signInWithGoogleIdToken(idToken)
                    isGoogleLoading = false
                    if (ok) onAuthenticated(msg) else errorMsg = msg
                }
            }
        } catch (e: ApiException) {
            isGoogleLoading = false
            errorMsg = when (e.statusCode) {
                12501 -> "" // User cancelled chooser
                10 -> "Google Sign-In chưa gắn SHA-1 cho bản Android trên Console (mã 10). Vui lòng thêm SHA-1 hoặc đăng nhập bằng email/mật khẩu."
                else -> "Đăng nhập Google thất bại (mã ${e.statusCode})."
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AuthBg)
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(AuthBlue),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Tv, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
                }
                Column {
                    Text("Commal Tools", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Quản lý kho & lắp đặt thiết bị", color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
            }

            Surface(
                color = AuthCard,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, AuthBorder, RoundedCornerShape(24.dp))
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        if (isSignup) "Tạo tài khoản" else "Đăng nhập",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )

                    if (isSignup) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Họ và tên") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it; errorMsg = "" },
                        label = { Text("Email") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; errorMsg = "" },
                        label = { Text("Mật khẩu") },
                        singleLine = true,
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPass = !showPass }) {
                                Icon(
                                    if (showPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (isSignup) {
                        OutlinedTextField(
                            value = confirmPass,
                            onValueChange = { confirmPass = it; errorMsg = "" },
                            label = { Text("Nhập lại mật khẩu") },
                            singleLine = true,
                            visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (!isSignup) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = { showForgotDialog = true }) {
                                Text("Quên mật khẩu?", color = Color(0xFF60A5FA), fontSize = 12.sp)
                            }
                        }
                    }

                    if (errorMsg.isNotBlank()) {
                        Text(errorMsg, color = AuthRed, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }

                    Button(
                        enabled = !isBusy,
                        onClick = {
                            if (isSignup && password != confirmPass) {
                                errorMsg = "Mật khẩu nhập lại không khớp"
                                return@Button
                            }
                            isBusy = true
                            errorMsg = ""
                            scope.launch {
                                val (ok, msg) = if (isSignup) {
                                    authStore.registerRemote(name, email, password)
                                } else {
                                    authStore.loginRemote(email, password)
                                }
                                isBusy = false
                                if (ok) onAuthenticated(msg) else errorMsg = msg
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AuthBlue),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text(
                            if (isSignup) "Đăng ký tài khoản" else "Đăng nhập",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            errorMsg = ""
                            isGoogleLoading = true
                            val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                                .requestIdToken(GOOGLE_WEB_CLIENT_ID)
                                .requestEmail()
                                .build()
                            val client = GoogleSignIn.getClient(context, gso)
                            client.signOut().addOnCompleteListener {
                                googleLauncher.launch(client.signInIntent)
                            }
                        },
                        enabled = !isGoogleLoading,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isGoogleLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Đang mở Google…", fontWeight = FontWeight.SemiBold, color = Color.White)
                        } else {
                            Text("Tiếp tục với Google", fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (isSignup) "Đã có tài khoản?" else "Chưa có tài khoản?",
                    color = Color(0xFF94A3B8),
                    fontSize = 13.sp
                )
                TextButton(onClick = { isSignup = !isSignup; errorMsg = "" }) {
                    Text(
                        if (isSignup) "Đăng nhập" else "Tạo tài khoản",
                        color = Color(0xFF60A5FA),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    if (showForgotDialog) {
        ForgotPasswordOtpDialog(
            authStore = authStore,
            initialEmail = email,
            onDismiss = { showForgotDialog = false },
            onResetSuccess = { msg ->
                showForgotDialog = false
                onAuthenticated(msg)
            }
        )
    }
}

@Composable
fun ForgotPasswordOtpDialog(
    authStore: DtsAuthStore,
    initialEmail: String,
    onDismiss: () -> Unit,
    onResetSuccess: (String) -> Unit
) {
    var step by remember { mutableIntStateOf(1) }
    var targetEmail by remember { mutableStateOf(initialEmail) }
    var otpInput by remember { mutableStateOf("") }
    var generatedOtp by remember { mutableStateOf("") }
    var newPass by remember { mutableStateOf("") }
    var confirmPass by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    val fgScope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (step) {
                    1 -> "Khôi phục mật khẩu"
                    2 -> "Nhập mã xác nhận (6 số)"
                    else -> "Đặt mật khẩu mới"
                },
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (step) {
                    1 -> {
                        Text("Nhập email tài khoản để nhận mã xác nhận 6 số.", fontSize = 12.sp)
                        OutlinedTextField(
                            value = targetEmail,
                            onValueChange = { targetEmail = it; msg = "" },
                            label = { Text("Email") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    2 -> {
                        Text("Mã xác nhận đã tạo cho $targetEmail:", fontSize = 12.sp)
                        Text(
                            "Mã thử nghiệm: $generatedOtp",
                            color = AuthGreen,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        OutlinedTextField(
                            value = otpInput,
                            onValueChange = { otpInput = it.filter { c -> c.isDigit() }.take(6); msg = "" },
                            label = { Text("Mã 6 chữ số") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    else -> {
                        OutlinedTextField(
                            value = newPass,
                            onValueChange = { newPass = it; msg = "" },
                            label = { Text("Mật khẩu mới (≥ 6 ký tự)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = confirmPass,
                            onValueChange = { confirmPass = it; msg = "" },
                            label = { Text("Nhập lại mật khẩu mới") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                if (msg.isNotBlank()) {
                    Text(msg, color = AuthRed, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                when (step) {
                    1 -> {
                        fgScope.launch {
                            val (ok, res) = authStore.sendPasswordResetEmail(targetEmail)
                            if (ok) {
                                onResetSuccess(res)
                            } else {
                                msg = res
                            }
                        }
                    }
                    2 -> {
                        if (authStore.verifyResetOtp(otpInput)) {
                            step = 3
                            msg = ""
                        } else msg = "Mã xác nhận không đúng"
                    }
                    else -> {
                        if (newPass != confirmPass) {
                            msg = "Mật khẩu nhập lại không khớp"
                            return@Button
                        }
                        val (ok, res) = authStore.resetPassword(targetEmail, newPass)
                        if (ok) onResetSuccess(res) else msg = res
                    }
                }
            }) {
                Text(
                    when (step) {
                        1 -> "Gửi mã"
                        2 -> "Xác nhận mã"
                        else -> "Lưu mật khẩu"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Huỷ") }
        }
    )
}

@Composable
fun WarehouseSectionCard(
    warehouseStore: WarehouseStore,
    onInstallBox: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val c = warehouseStore.counts()
    var filterStatus by remember { mutableStateOf<WarehouseStatus?>(null) }
    var search by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var assignMacTarget by remember { mutableStateOf<WarehouseBox?>(null) }

    val filtered = warehouseStore.boxes.filter { b ->
        (filterStatus == null || b.status == filterStatus) &&
            (search.isBlank() ||
                b.mac.contains(search.trim(), ignoreCase = true) ||
                b.model.contains(search.trim(), ignoreCase = true) ||
                b.note.contains(search.trim(), ignoreCase = true))
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // KPI Summary
        Surface(
            color = palette.card,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, palette.border, RoundedCornerShape(16.dp))
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Kho Box", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("Tự trừ kho khi lưu ca Lắp đặt mới", color = palette.textSecondary, fontSize = 11.sp)
                    }
                    Button(
                        onClick = { showImportDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.success, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Nhập kho", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KpiMini("Tổng", c.total, Color.White, Modifier.weight(1f))
                    KpiMini("Trong kho", c.inStock, palette.success, Modifier.weight(1f))
                    KpiMini("Mang đi", c.carried, palette.warning, Modifier.weight(1f))
                    KpiMini("Đã lắp", c.installed, Color(0xFF38BDF8), Modifier.weight(1f))
                }

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Tìm MAC, dòng box, ghi chú…", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(selected = filterStatus == null, onClick = { filterStatus = null }, label = { Text("Tất cả", fontSize = 11.sp) })
                    FilterChip(selected = filterStatus == WarehouseStatus.IN_STOCK, onClick = { filterStatus = WarehouseStatus.IN_STOCK }, label = { Text("Kho", fontSize = 11.sp) })
                    FilterChip(selected = filterStatus == WarehouseStatus.CARRIED, onClick = { filterStatus = WarehouseStatus.CARRIED }, label = { Text("Đi", fontSize = 11.sp) })
                    FilterChip(selected = filterStatus == WarehouseStatus.INSTALLED, onClick = { filterStatus = WarehouseStatus.INSTALLED }, label = { Text("Lắp", fontSize = 11.sp) })
                }
            }
        }

        if (filtered.isEmpty()) {
            Text(
                "Chưa có box nào trong kho khớp bộ lọc. Bấm \"Nhập kho\" để thêm MAC mới.",
                color = palette.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(12.dp)
            )
        } else {
            filtered.forEach { box ->
                WarehouseBoxCard(
                    box = box,
                    onCarry = {
                        warehouseStore.setStatus(box.id, WarehouseStatus.CARRIED)
                        onToast("Đã chuyển sang Mang đi: ${box.mac}")
                    },
                    onReturn = {
                        warehouseStore.setStatus(box.id, WarehouseStatus.IN_STOCK)
                        onToast("Đã đưa về Trong kho: ${box.mac}")
                    },
                    isPlaceholder = warehouseStore.isPlaceholderMac(box.mac),
                    onAssignMac = { assignMacTarget = box },
                    onInstall = { onInstallBox(if (warehouseStore.isPlaceholderMac(box.mac)) "" else box.mac) },
                    onDelete = {
                        warehouseStore.deleteBox(box.id)
                        onToast("Đã xoá box ${box.mac} khỏi kho")
                    }
                )
            }
        }
    }


    if (showImportDialog) {
        val context = LocalContext.current
        var importMode by remember { mutableIntStateOf(0) } // 0: Theo MAC, 1: Số lượng lớn
        var macInput by remember { mutableStateOf("") }
        var qtyInput by remember { mutableStateOf("10") }
        var modelInput by remember { mutableStateOf("TX3 Mini 2/16") }
        var sourceInput by remember { mutableStateOf("Lô mới") }
        var noteInput by remember { mutableStateOf("") }
        var showScanner by remember { mutableStateOf(false) }
        var ocrLoading by remember { mutableStateOf(false) }
        var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

        val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val uri = pendingCameraUri
            if (ok && uri != null) {
                ocrLoading = true
                extractMacFromImageUri(context, uri) { detected ->
                    ocrLoading = false
                    if (detected != null) {
                        macInput = detected
                        onToast("Đã nhận diện MAC: $detected")
                    } else {
                        onToast("Không tìm thấy MAC trong ảnh chụp")
                    }
                }
            }
        }
        val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                ocrLoading = true
                extractMacFromImageUri(context, uri) { detected ->
                    ocrLoading = false
                    if (detected != null) {
                        macInput = detected
                        onToast("Đã nhận diện MAC: $detected")
                    } else {
                        onToast("Không tìm thấy MAC trong ảnh đã chọn")
                    }
                }
            }
        }

        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = palette.card,
            titleContentColor = palette.textPrimary,
            title = {
                Text(
                    if (importMode == 0) "Nhập box vào kho" else "Nhập số lượng lớn",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilterChip(
                            selected = importMode == 0,
                            onClick = { importMode = 0 },
                            label = { Text("Theo MAC", fontSize = 11.5.sp) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = importMode == 1,
                            onClick = { importMode = 1 },
                            label = { Text("Số lượng lớn", fontSize = 11.5.sp) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (importMode == 0) {
                        OutlinedTextField(
                            value = macInput,
                            onValueChange = { macInput = it },
                            label = { Text("MAC Address") },
                            placeholder = { Text("F2:24:F1:XX:XX:XX") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { showScanner = true },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("Quét", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = {
                                    val uri = createTempMacPhotoUri(context)
                                    pendingCameraUri = uri
                                    cameraLauncher.launch(uri)
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("Chụp", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = { galleryLauncher.launch("image/*") },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("Ảnh", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                            }
                        }
                        if (ocrLoading) {
                            Text("Đang đọc mã MAC từ ảnh…", color = Color(0xFF60A5FA), fontSize = 11.sp)
                        }
                    } else {
                        Text(
                            "Không cần nhập MAC ngay. Có thể gắn MAC sau khi xuất/lắp.",
                            color = palette.textSecondary,
                            fontSize = 11.5.sp
                        )
                        OutlinedTextField(
                            value = qtyInput,
                            onValueChange = { qtyInput = it.filter { ch -> ch.isDigit() }.take(3) },
                            label = { Text("Số lượng (tối đa 200)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(5, 10, 20, 50).forEach { q ->
                                FilterChip(
                                    selected = qtyInput == q.toString(),
                                    onClick = { qtyInput = q.toString() },
                                    label = { Text("+$q", fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = { modelInput = it },
                        label = { Text("Dòng box") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = sourceInput,
                        onValueChange = { sourceInput = it },
                        label = { Text("Nguồn / Lô nhập") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        label = { Text("Ghi chú") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (importMode == 0) {
                        val (ok, msg) = warehouseStore.importBox(macInput, modelInput, sourceInput, noteInput)
                        onToast(msg)
                        if (ok) showImportDialog = false
                    } else {
                        val qty = qtyInput.toIntOrNull() ?: 0
                        val (ok, msg) = warehouseStore.importBulkWithoutMac(qty, modelInput, sourceInput, noteInput)
                        onToast(msg)
                        if (ok) showImportDialog = false
                    }
                }) {
                    Text(if (importMode == 0) "Thêm (+1)" else "Nhập lô (+${qtyInput.ifBlank { "0" }})")
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("Huỷ") }
            }
        )

        if (showScanner) {
            LiveMACScannerDialog(
                onDetected = { scanned ->
                    macInput = scanned
                    showScanner = false
                    onToast("Đã quét MAC: $scanned")
                },
                onDismiss = { showScanner = false }
            )
        }
    }

    assignMacTarget?.let { target ->
        val context = LocalContext.current
        var macInput by remember { mutableStateOf("") }
        var showScanner by remember { mutableStateOf(false) }
        var pendingUri by remember { mutableStateOf<Uri?>(null) }
        val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val uri = pendingUri
            if (ok && uri != null) {
                extractMacFromImageUri(context, uri) { d ->
                    if (d != null) macInput = d else onToast("Không đọc được MAC từ ảnh")
                }
            }
        }
        val galLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                extractMacFromImageUri(context, uri) { d ->
                    if (d != null) macInput = d else onToast("Không đọc được MAC từ ảnh")
                }
            }
        }
        AlertDialog(
            onDismissRequest = { assignMacTarget = null },
            containerColor = palette.card,
            titleContentColor = palette.textPrimary,
            title = { Text("Gắn MAC cho box", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = macInput,
                        onValueChange = { macInput = it },
                        label = { Text("MAC Address") },
                        placeholder = { Text("F2:24:F1:XX:XX:XX") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { showScanner = true }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp), modifier = Modifier.weight(1f)) {
                            Text("Quét", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = {
                            val u = createTempMacPhotoUri(context)
                            pendingUri = u
                            camLauncher.launch(u)
                        }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp), modifier = Modifier.weight(1f)) {
                            Text("Chụp", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = { galLauncher.launch("image/*") }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp), modifier = Modifier.weight(1f)) {
                            Text("Ảnh", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val (ok, msg) = warehouseStore.assignMacToBox(target.id, macInput)
                    onToast(msg)
                    if (ok) assignMacTarget = null
                }) { Text("Lưu MAC") }
            },
            dismissButton = {
                TextButton(onClick = { assignMacTarget = null }) { Text("Huỷ") }
            }
        )
        if (showScanner) {
            LiveMACScannerDialog(
                onDetected = { scanned -> macInput = scanned; showScanner = false },
                onDismiss = { showScanner = false }
            )
        }
    }
}

@Composable
private fun KpiMini(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    val palette = LocalDtsPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(palette.cardElevated)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("$value", color = color, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = palette.textSecondary, fontSize = 10.sp)
    }
}

@Composable
private fun WarehouseBoxCard(
    box: WarehouseBox,
    isPlaceholder: Boolean = false,
    onAssignMac: () -> Unit = {},
    onCarry: () -> Unit,
    onReturn: () -> Unit,
    onInstall: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = LocalDtsPalette.current
    val statusColor = when (box.status) {
        WarehouseStatus.IN_STOCK -> palette.success
        WarehouseStatus.CARRIED -> palette.warning
        WarehouseStatus.INSTALLED -> Color(0xFF38BDF8)
        WarehouseStatus.FAULTY -> palette.danger
    }
    Surface(
        color = palette.card,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.border, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (isPlaceholder) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Chưa gắn MAC", color = palette.warning, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                            Text(
                                "Gắn MAC",
                                color = Color(0xFF60A5FA),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF60A5FA).copy(alpha = 0.16f))
                                    .clickable { onAssignMac() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    } else {
                        Text(box.mac, color = palette.textPrimary, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Text("${box.model} • ${box.source} • ${box.formattedTime()}", color = palette.textSecondary, fontSize = 10.5.sp)
                }
                Text(
                    box.status.label,
                    color = statusColor,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            if (box.note.isNotBlank()) {
                Text(box.note, color = palette.textSecondary, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                if (box.status == WarehouseStatus.IN_STOCK) {
                    OutlinedButton(onClick = onCarry, modifier = Modifier.weight(1f)) {
                        Text("Mang đi", fontSize = 11.sp)
                    }
                    Button(onClick = onInstall, modifier = Modifier.weight(1f)) {
                        Text("Lắp box này", fontSize = 11.sp)
                    }
                } else {
                    OutlinedButton(onClick = onReturn, modifier = Modifier.weight(1f)) {
                        Text(if (box.status == WarehouseStatus.INSTALLED) "Thu hồi về kho" else "Trả về kho", fontSize = 11.sp)
                    }
                    if (box.status == WarehouseStatus.CARRIED) {
                        Button(onClick = onInstall, modifier = Modifier.weight(1f)) {
                            Text("Lắp đặt", fontSize = 11.sp)
                        }
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
fun AccountProfileCard(
    authStore: DtsAuthStore,
    onToast: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val user = authStore.currentUser
    var showForgot by remember { mutableStateOf(false) }

    Surface(
        color = palette.card,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.border, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Person, contentDescription = null, tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(user?.name ?: "Tài khoản", color = palette.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(user?.email ?: "", color = palette.textSecondary, fontSize = 11.5.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { showForgot = true }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Đổi mật khẩu", fontSize = 11.5.sp)
                }
                Button(
                    onClick = {
                        authStore.logout()
                        onToast("Đã đăng xuất")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger, contentColor = Color.White),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Logout, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Đăng xuất", fontSize = 11.5.sp)
                }
            }
        }
    }

    if (showForgot) {
        ChangePasswordDialog(
            authStore = authStore,
            onDismiss = { showForgot = false },
            onSuccess = { msg ->
                showForgot = false
                onToast(msg)
            }
        )
    }
}

@Composable
fun ChangePasswordDialog(
    authStore: DtsAuthStore,
    onDismiss: () -> Unit,
    onSuccess: (String) -> Unit
) {
    val palette = LocalDtsPalette.current
    val scope = rememberCoroutineScope()
    var oldPass by remember { mutableStateOf("") }
    var newPass by remember { mutableStateOf("") }
    var confirmPass by remember { mutableStateOf("") }
    var showOld by remember { mutableStateOf(false) }
    var showNew by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        containerColor = palette.card,
        titleContentColor = palette.textPrimary,
        title = { Text("Đổi mật khẩu", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Nhập mật khẩu hiện tại để xác minh, sau đó đặt mật khẩu mới (tối thiểu 6 ký tự).",
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = oldPass,
                    onValueChange = { oldPass = it; errorMsg = "" },
                    label = { Text("Mật khẩu hiện tại") },
                    singleLine = true,
                    visualTransformation = if (showOld) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showOld = !showOld }) {
                            Icon(if (showOld) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newPass,
                    onValueChange = { newPass = it; errorMsg = "" },
                    label = { Text("Mật khẩu mới") },
                    singleLine = true,
                    visualTransformation = if (showNew) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showNew = !showNew }) {
                            Icon(if (showNew) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirmPass,
                    onValueChange = { confirmPass = it; errorMsg = "" },
                    label = { Text("Xác nhận mật khẩu mới") },
                    singleLine = true,
                    visualTransformation = if (showNew) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, color = palette.danger, fontSize = 11.5.sp)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isLoading,
                onClick = {
                    when {
                        oldPass.isBlank() -> errorMsg = "Vui lòng nhập mật khẩu hiện tại"
                        newPass.length < 6 -> errorMsg = "Mật khẩu mới cần tối thiểu 6 ký tự"
                        newPass != confirmPass -> errorMsg = "Xác nhận mật khẩu mới chưa khớp"
                        else -> {
                            isLoading = true
                            errorMsg = ""
                            scope.launch {
                                val (ok, msg) = authStore.changePassword(oldPass, newPass)
                                isLoading = false
                                if (ok) onSuccess(msg) else errorMsg = msg
                            }
                        }
                    }
                }
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.textPrimary)
                } else {
                    Text("Cập nhật")
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !isLoading, onClick = onDismiss) { Text("Huỷ") }
        }
    )
}
