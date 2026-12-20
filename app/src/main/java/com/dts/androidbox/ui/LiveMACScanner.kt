package com.dts.androidbox.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

object MacRegexHelper {
    private val delimited = Regex("""\b(?:[0-9A-F]{2}[:\-]){5}[0-9A-F]{2}\b""")
    private val compact = Regex("""\b([0-9A-F]{12})\b""")

    fun extract(raw: String): String? {
        val upper = raw.uppercase()
        delimited.findAll(upper).forEach { m ->
            val norm = m.value.replace("-", ":")
            if (isValid(norm)) return norm
        }
        compact.findAll(upper).forEach { m ->
            val hex = m.groupValues[1]
            val norm = hex.chunked(2).joinToString(":")
            if (isValid(norm)) return norm
        }
        return null
    }

    private fun isValid(mac: String): Boolean =
        mac != "00:00:00:00:00:00" && mac != "FF:FF:FF:FF:FF:FF"
}

@OptIn(ExperimentalGetImage::class)
@Composable
fun LiveMACScannerDialog(
    onDetected: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var torchOn by remember { mutableStateOf(false) }
    var detectedMac by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf("Đưa camera vào mã QR hoặc dòng chữ MAC trên nhãn…") }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) permLauncher.launch(Manifest.permission.CAMERA)
    }

    LaunchedEffect(torchOn, cameraRef) {
        cameraRef?.cameraControl?.enableTorch(torchOn)
    }

    fun vibrateSuccess() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(VibratorManager::class.java)
                vm?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(90, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Vibrator::class.java)
                v?.vibrate(VibrationEffect.createOneShot(90, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            if (!hasPermission) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Chưa có quyền Camera", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Hãy cấp quyền Camera để quét trực tiếp mã QR và chữ MAC trên nhãn Box.", color = Color.LightGray, fontSize = 13.sp)
                    Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) { Text("Cấp quyền") }
                    TextButton(onClick = onDismiss) { Text("Đóng", color = Color.White) }
                }
            } else {
                val executor = remember { Executors.newSingleThreadExecutor() }
                val barcodeScanner = remember { BarcodeScanning.getClient() }
                val textRecognizer = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

                var lastOcrMatch by remember { mutableStateOf("") }
                var ocrHits by remember { mutableIntStateOf(0) }
                var delivered by remember { mutableStateOf(false) }
                var lastTs by remember { mutableLongStateOf(0L) }

                DisposableEffect(Unit) {
                    onDispose {
                        executor.shutdown()
                        barcodeScanner.close()
                        textRecognizer.close()
                    }
                }

                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)
                        val providerFuture = ProcessCameraProvider.getInstance(ctx)
                        providerFuture.addListener({
                            val provider = providerFuture.get()
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }
                            val analysis = ImageAnalysis.Builder()
                                .setTargetResolution(Size(1280, 720))
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()

                            analysis.setAnalyzer(executor) { imageProxy ->
                                val now = System.currentTimeMillis()
                                val mediaImage = imageProxy.image
                                if (delivered || mediaImage == null || now - lastTs < 280L) {
                                    imageProxy.close()
                                    return@setAnalyzer
                                }
                                lastTs = now
                                val input = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

                                barcodeScanner.process(input)
                                    .addOnSuccessListener { barcodes ->
                                        val hit = barcodes.firstNotNullOfOrNull { bc ->
                                            bc.rawValue?.let { MacRegexHelper.extract(it) }
                                        }
                                        if (hit != null && !delivered) {
                                            delivered = true
                                            detectedMac = hit
                                            statusText = "Đã đọc QR/mã vạch: $hit"
                                            vibrateSuccess()
                                            previewView.postDelayed({ onDetected(hit) }, 300)
                                        }
                                    }
                                    .addOnCompleteListener {
                                        if (delivered) {
                                            imageProxy.close()
                                            return@addOnCompleteListener
                                        }
                                        textRecognizer.process(input)
                                            .addOnSuccessListener { visionText ->
                                                val hit = MacRegexHelper.extract(visionText.text)
                                                if (hit != null && !delivered) {
                                                    if (hit == lastOcrMatch) ocrHits++ else {
                                                        lastOcrMatch = hit
                                                        ocrHits = 1
                                                    }
                                                    if (ocrHits >= 2) {
                                                        delivered = true
                                                        detectedMac = hit
                                                        statusText = "Đã nhận diện MAC: $hit"
                                                        vibrateSuccess()
                                                        previewView.postDelayed({ onDetected(hit) }, 300)
                                                    }
                                                }
                                            }
                                            .addOnCompleteListener { imageProxy.close() }
                                    }
                            }

                            runCatching {
                                provider.unbindAll()
                                cameraRef = provider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    analysis
                                )
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    }
                )

                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 20.dp)
                        .align(Alignment.TopCenter),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Đóng", tint = Color.White)
                    }
                    IconButton(
                        onClick = { torchOn = !torchOn },
                        modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                    ) {
                        Icon(
                            imageVector = if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            contentDescription = "Đèn pin",
                            tint = if (torchOn) Color.Yellow else Color.White
                        )
                    }
                }

                // Target reticle
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = 280.dp, height = 150.dp)
                        .border(
                            width = 3.dp,
                            color = if (detectedMac != null) Color(0xFF22C55E) else Color.White.copy(alpha = 0.9f),
                            shape = RoundedCornerShape(18.dp)
                        )
                        .background(
                            if (detectedMac != null) Color(0x3322C55E) else Color.Transparent,
                            shape = RoundedCornerShape(18.dp)
                        )
                )

                // Bottom hint
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 20.dp, vertical = 32.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.65f)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = detectedMac ?: "Tự động đọc MAC / QR",
                            fontFamily = if (detectedMac != null) FontFamily.Monospace else FontFamily.Default,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = if (detectedMac != null) Color(0xFF22C55E) else Color.White
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(statusText, fontSize = 12.sp, color = Color.White.copy(alpha = 0.88f))
                    }
                }
            }
        }
    }
}
