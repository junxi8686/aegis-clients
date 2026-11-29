package com.aegis.chat.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aegis.chat.i18n.LocalStrings
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.InvertedLuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * zxing-core decoding for both sources the scanner supports:
 *  - live camera frames (`YUV_420_888` luminance plane, decoded in place),
 *  - pictures from the system photo picker (JPEG/PNG → `RGBLuminanceSource`).
 *
 * Camera frames arrive rotated on most phones, so every rotation is attempted
 * (reported orientation first) and each rotation is also tried inverted for
 * white-on-dark QR codes. The caller throttles frames; this object only decodes.
 */
object QrDecoder {

    private val CAMERA_FORMATS = listOf(BarcodeFormat.QR_CODE)
    private val GALLERY_FORMATS = listOf(
        BarcodeFormat.QR_CODE,
        BarcodeFormat.DATA_MATRIX,
        BarcodeFormat.AZTEC,
        BarcodeFormat.PDF_417,
    )

    private const val MAX_DECODE_EDGE = 1600

    /** Decodes gallery/camera-file bytes (JPEG/PNG). */
    fun decodeImageBytes(bytes: ByteArray): String? {
        val bitmap = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        } ?: return null
        return try {
            decodeBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    /** Decodes a decoded [bitmap] (caller owns it, we do not recycle it). */
    fun decodeBitmap(bitmap: Bitmap): String? {
        val scaled = scaleDown(bitmap)
        try {
            for (rotation in intArrayOf(0, 90, 180, 270)) {
                val rotated = if (rotation == 0) scaled else rotate(scaled, rotation)
                try {
                    decodeRgb(rotated, GALLERY_FORMATS, inverted = false)?.let { return it }
                    decodeRgb(rotated, GALLERY_FORMATS, inverted = true)?.let { return it }
                } finally {
                    if (rotated !== scaled) rotated.recycle()
                }
            }
            return null
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /**
     * Decodes one camera luminance plane. [rotationDegrees] is the sensor
     * rotation reported by CameraX; it is tried first, then the remaining
     * rotations (cheap because the plane is already grayscale).
     */
    fun decodeYuv(yData: ByteArray, width: Int, height: Int, rotationDegrees: Int = 0): String? {
        if (width <= 0 || height <= 0 || yData.size < width * height) return null
        val ordered = intArrayOf(rotationDegrees, 90, 180, 270, 0)
            .map { ((it % 360) + 360) % 360 }
            .distinct()
        for (rotation in ordered) {
            val (data, w, h) = when (rotation) {
                90 -> Triple(rotateY90(yData, width, height), height, width)
                180 -> Triple(rotateY180(yData, width, height), width, height)
                270 -> Triple(rotateY270(yData, width, height), height, width)
                else -> Triple(yData, width, height)
            }
            decodePlanar(data, w, h, inverted = false)?.let { return it }
            decodePlanar(data, w, h, inverted = true)?.let { return it }
        }
        return null
    }

    private fun decodePlanar(data: ByteArray, w: Int, h: Int, inverted: Boolean): String? = try {
        val base = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
        val source = if (inverted) InvertedLuminanceSource(base) else base
        val hints = mapOf<DecodeHintType, Any>(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to CAMERA_FORMATS,
            DecodeHintType.CHARACTER_SET to "UTF-8",
        )
        val result = MultiFormatReader().apply { setHints(hints) }
            .decode(BinaryBitmap(HybridBinarizer(source)))
        result.text?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        // NotFoundException is the normal "no code in this frame" answer.
        null
    }

    private fun decodeRgb(bitmap: Bitmap, formats: List<BarcodeFormat>, inverted: Boolean): String? {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return try {
            val base = RGBLuminanceSource(width, height, pixels)
            val source = if (inverted) InvertedLuminanceSource(base) else base
            val hints = mapOf<DecodeHintType, Any>(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.POSSIBLE_FORMATS to formats,
                DecodeHintType.CHARACTER_SET to "UTF-8",
            )
            val result = MultiFormatReader().apply { setHints(hints) }
                .decode(BinaryBitmap(HybridBinarizer(source)))
            result.text?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleDown(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_DECODE_EDGE) return bitmap
        val ratio = MAX_DECODE_EDGE.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun rotate(bitmap: Bitmap, degrees: Int): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun rotateY90(src: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                out[x * h + (h - 1 - y)] = src[row + x]
            }
        }
        return out
    }

    private fun rotateY180(src: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        val last = w * h - 1
        for (index in src.indices) out[last - index] = src[index]
        return out
    }

    private fun rotateY270(src: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                out[(w - 1 - x) * h + y] = src[row + x]
            }
        }
        return out
    }
}

/** What the host decided a scanned code means; rendered on the scan result card. */
data class ScanResultUi(
    val raw: String,
    val title: String,
    val message: String,
    val actionLabel: String? = null,
    val actionEnabled: Boolean = true,
    val action: (() -> Unit)? = null,
)

/**
 * WeChat-style scanner page: the camera preview starts immediately, frames are
 * decoded continuously (throttled) and the first readable QR is shown on a
 * result card — the app never navigates somewhere by itself. The system photo
 * picker stays available as a fallback, and permission denial is explained with
 * a shortcut to the system settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    onBack: () -> Unit,
    onDetected: (String) -> Unit,
    onPickGallery: () -> Unit,
    busy: Boolean = false,
    error: String? = null,
    result: ScanResultUi? = null,
    onClearResult: () -> Unit = {},
    onOpenManualInput: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var cameraDenied by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        cameraGranted = granted
        cameraDenied = !granted
    }

    LaunchedEffect(Unit) {
        if (!cameraGranted) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val showCamera = result == null && error == null && cameraGranted && cameraError == null
    val shownError = error ?: cameraError

    Scaffold(topBar = { AppTopBar(s.scrScan, s.scanSubtitle, onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // -- Live camera viewfinder -------------------------------------
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    showCamera -> {
                        QrCameraPreview(
                            modifier = Modifier.fillMaxSize(),
                            onDecoded = onDetected,
                            onError = { message -> cameraError = message },
                        )
                        Text(
                            s.scanAlignHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(12.dp),
                        )
                    }

                    busy -> {
                        CircularProgressIndicator(modifier = Modifier.size(40.dp), strokeWidth = 3.dp)
                        Text(
                            s.scanRecognizing,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 56.dp),
                        )
                    }

                    else -> {
                        Icon(
                            Icons.Filled.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // -- Permission / environment fallbacks -------------------------
            if (!cameraGranted || cameraDenied) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(s.scanNoCamera, style = MaterialTheme.typography.titleSmall)
                        Text(
                            s.scanNoCameraHint,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    try {
                                        context.startActivity(intent)
                                    } catch (_: Exception) {
                                        // Some ROMs have no app-details activity; the
                                        // gallery button below still works.
                                    }
                                },
                            ) {
                                Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text(s.scanOpenSettings)
                            }
                            OutlinedButton(
                                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            ) { Text(s.scanRequestAgain) }
                        }
                    }
                }
            }

            // -- Result / error cards ---------------------------------------
            if (result != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(result.title, style = MaterialTheme.typography.titleMedium)
                        Text(result.message, style = MaterialTheme.typography.bodySmall)
                        Text(
                            result.raw,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        if (result.action != null && result.actionLabel != null) {
                            Button(
                                onClick = { result.action.invoke() },
                                enabled = result.actionEnabled,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(result.actionLabel) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                            val ctx = LocalContext.current
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(result.raw))
                                    android.widget.Toast.makeText(ctx, s.commonCopiedLink, android.widget.Toast.LENGTH_SHORT)
                                        .show()
                                },
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text(s.commonCopy)
                            }
                            OutlinedButton(onClick = onClearResult) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text(s.scanRescan)
                            }
                        }
                    }
                }
            } else if (shownError != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(s.scanNotRecognised, style = MaterialTheme.typography.titleMedium)
                        Text(shownError, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onClearResult(); cameraError = null }) {
                                Icon(
                                    Icons.Filled.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.size(6.dp))
                                Text(s.scanRescan)
                            }
                            OutlinedButton(onClick = onPickGallery) {
                                Icon(
                                    Icons.Filled.PhotoLibrary,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.size(6.dp))
                                Text(s.scanGallery)
                            }
                        }
                    }
                }
            }

            // -- Sources / help --------------------------------------------
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onPickGallery,
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                ) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(s.scanChooseFromGallery)
                }
                if (onOpenManualInput != null) {
                    OutlinedButton(
                        onClick = onOpenManualInput,
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                    ) { Text(s.scanManualAddress) }
                }
            }
            Text(
                text = s.scanSupported + s.scanPrivacyNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Frame decode interval: 4 fps is plenty for a QR code and saves battery. */
private const val FRAME_INTERVAL_MS = 250L

/**
 * CameraX preview + `ImageAnalysis` bound to the current lifecycle. The
 * analyzer reads the Y plane (already luminance), throttles to
 * [FRAME_INTERVAL_MS] and hands the first decoded string to [onDecoded] on the
 * main thread. Everything is unbound in `onDispose`.
 */
@Composable
private fun QrCameraPreview(
    modifier: Modifier,
    onDecoded: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        val executor = Executors.newSingleThreadExecutor()
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val analyzing = AtomicBoolean(false)
        val lastDecodeAt = AtomicLong(0L)
        var provider: ProcessCameraProvider? = null
        var disposed = false

        providerFuture.addListener(
            {
                if (disposed) return@addListener
                try {
                    val cameraProvider = providerFuture.get()
                    provider = cameraProvider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(executor) { proxy ->
                        try {
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastDecodeAt.get() < FRAME_INTERVAL_MS) return@setAnalyzer
                            if (!analyzing.compareAndSet(false, true)) return@setAnalyzer
                            lastDecodeAt.set(now)
                            val text = try {
                                decodeFrame(proxy)
                            } finally {
                                analyzing.set(false)
                            }
                            if (text != null && !disposed) {
                                scope.launch { onDecoded(text) }
                            }
                        } finally {
                            proxy.close()
                        }
                    }
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                } catch (e: Exception) {
                    if (!disposed) {
                        scope.launch {
                            onError(s.scanCameraStartFailed(e.message ?: e.javaClass.simpleName))
                        }
                    }
                }
            },
            ContextCompat.getMainExecutor(context),
        )

        onDispose {
            disposed = true
            try {
                provider?.unbindAll()
            } catch (_: Exception) {
                // Provider already shut down; nothing to unbind.
            }
            executor.shutdown()
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}

/** Pulls the Y plane out of a camera frame and lets zxing decode it. */
private fun decodeFrame(proxy: ImageProxy): String? {
    val plane = proxy.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining())
    buffer.get(data)
    return QrDecoder.decodeYuv(
        yData = data,
        width = proxy.width,
        height = proxy.height,
        rotationDegrees = proxy.imageInfo.rotationDegrees,
    )
}
