package com.tuxunchat.android.ui.common

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.QrStillDecode
import com.tuxunchat.android.util.SafeLaunch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The shared lightweight code scanner (design card §75.2): one
 * surface for every "scan a key/login code" entry — camera frames
 * and album stills both through QrEngine (§82.2). It hands
 * the raw decoded text back and lets the caller decide what the
 * code means; it knows nothing about friends or profiles, so the
 * friend ScanScreen stays untouched.
 */
@Composable
fun CodeScannerScreen(
    app: TuxunChatApp,
    title: String,
    onBack: () -> Unit,
    onDecoded: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var asked by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    // §127.1: torch (§27.1 has it on the friend scanner; this
    // shared key/login scanner had none — a login code is often
    // scanned in the dark).
    var torchOn by remember { mutableStateOf(false) }
    val noCodeText = stringResource(R.string.scan_album_no_code)
    val unreadableText = stringResource(R.string.scan_album_unreadable)
    val paused = remember { AtomicBoolean(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        asked = true
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) {
            SafeLaunch.launch(permissionLauncher, Manifest.permission.CAMERA)
        }
    }

    fun deliver(content: String) {
        if (paused.get()) return
        paused.set(true)
        // §127.1: a result lands — the torch goes off, same as
        // the friend scanner.
        torchOn = false
        app.haptics.perform(HapticLevel.L2)
        onDecoded(content)
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    // §82.2: album stills run through the same
                    // engine as the camera (native first, Java
                    // ladder inside as fallback); the Result
                    // type and its three meanings are unchanged.
                    com.tuxunchat.android.data.qr.QrEngine
                        .decodeUri(context, uri)
                }
                when (result) {
                    is QrStillDecode.Result.Found -> deliver(result.text)
                    QrStillDecode.Result.NoCode -> notice = noCodeText
                    QrStillDecode.Result.Unreadable -> notice = unreadableText
                }
            }
        }
    }

    // §118.1: the viewfinder — the frame's geometry is derived
    // from the screen size once, so the scrim, the brackets, the
    // scan line and the guide text all agree on one rectangle.
    // The frame top sits at 40% of the height when there is room,
    // and moves up on short screens so the guide text never
    // collides with the bottom buttons.
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        val frameSize = minOf(264.dp, maxWidth - 64.dp)
        val frameTop = minOf(maxHeight * 0.4f, maxHeight - frameSize - 240.dp)
            .coerceAtLeast(96.dp)
        val frameLeft = (maxWidth - frameSize) / 2
        when {
            hasPermission -> CodeCameraPreview(
                paused = paused,
                torchOn = torchOn,
                onDecoded = { content -> scope.launch { deliver(content) } }
            )
            // Denied: the frame and guide still show — the page
            // never reads as one bare dark slab again; the way
            // back to Settings is in the bottom buttons.
            asked -> Box(modifier = Modifier.fillMaxSize())
            else -> Box(modifier = Modifier.fillMaxSize())
        }
        // The dimmed scrim (clear window over the frame), the
        // corner brackets and the travelling scan line.
        val infiniteTransition = rememberInfiniteTransition(label = "scanLine")
        val scanProgress by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "scanLinePos"
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            val rect = Rect(
                left = frameLeft.toPx(),
                top = frameTop.toPx(),
                right = (frameLeft + frameSize).toPx(),
                bottom = (frameTop + frameSize).toPx()
            )
            val scrim = Path().apply {
                addRect(Rect(0f, 0f, size.width, size.height))
                addRoundRect(RoundRect(rect, CornerRadius(16.dp.toPx())))
            }
            scrim.fillType = PathFillType.EvenOdd
            drawPath(scrim, Color.Black.copy(alpha = 0.6f))
            val arm = 28.dp.toPx()
            val stroke = 3.dp.toPx()
            val bracket = Color.White
            val l = rect.left
            val t = rect.top
            val r = rect.right
            val b = rect.bottom
            // Top-left.
            drawLine(bracket, Offset(l, t + arm), Offset(l, t), stroke, StrokeCap.Round)
            drawLine(bracket, Offset(l, t), Offset(l + arm, t), stroke, StrokeCap.Round)
            // Top-right.
            drawLine(bracket, Offset(r - arm, t), Offset(r, t), stroke, StrokeCap.Round)
            drawLine(bracket, Offset(r, t), Offset(r, t + arm), stroke, StrokeCap.Round)
            // Bottom-left.
            drawLine(bracket, Offset(l, b - arm), Offset(l, b), stroke, StrokeCap.Round)
            drawLine(bracket, Offset(l, b), Offset(l + arm, b), stroke, StrokeCap.Round)
            // Bottom-right.
            drawLine(bracket, Offset(r, b - arm), Offset(r, b), stroke, StrokeCap.Round)
            drawLine(bracket, Offset(r, b), Offset(r - arm, b), stroke, StrokeCap.Round)
            // Scan line, travelling the frame's height.
            val lineY = rect.top + 12.dp.toPx() +
                scanProgress * (rect.height - 24.dp.toPx())
            drawLine(
                Color.White.copy(alpha = 0.85f),
                Offset(rect.left + 16.dp.toPx(), lineY),
                Offset(rect.right - 16.dp.toPx(), lineY),
                2.dp.toPx(),
                StrokeCap.Round
            )
        }
        // Guide text under the frame.
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = frameTop + frameSize + 16.dp)
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                stringResource(R.string.scan_hint),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            Text(
                stringResource(R.string.scan_hint_sub),
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                    tint = Color.White
                )
            }
            Text(
                title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium
            )
            // §127.1: torch, top-right — only once the camera is
            // actually running, so the button is never dead.
            if (hasPermission) {
                Spacer(Modifier.weight(1f))
                IconButton(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    torchOn = !torchOn
                }) {
                    Icon(
                        if (torchOn) Icons.Filled.FlashlightOn
                        else Icons.Filled.FlashlightOff,
                        contentDescription = stringResource(R.string.scan_torch),
                        tint = Color.White
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (notice != null) {
                Text(
                    notice!!,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (asked && !hasPermission) {
                Text(
                    stringResource(R.string.codescan_no_permission),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                        ).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        SafeLaunch.startActivity(context, intent)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.scan_open_settings))
                }
            }
            Button(
                onClick = {
                    SafeLaunch.launch(
                        pickImage,
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.PhotoLibrary, contentDescription = null)
                Text(
                    stringResource(R.string.codescan_from_album),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }
}

@Composable
private fun CodeCameraPreview(
    paused: AtomicBoolean,
    torchOn: Boolean,
    onDecoded: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    // §127.1: the bound camera, so the torch can be switched.
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    LaunchedEffect(torchOn, boundCamera) {
        runCatching { boundCamera?.cameraControl?.enableTorch(torchOn) }
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val analyzer = remember {
        CodeQrAnalyzer(paused) { content -> onDecoded(content) }
    }
    AndroidView(
        factory = { ctx ->
            PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                previewView = this
            }
        },
        modifier = Modifier.fillMaxSize()
    )
    DisposableEffect(previewView, lifecycleOwner) {
        val view = previewView
        var provider: ProcessCameraProvider? = null
        if (view != null) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener(
                {
                    try {
                        val cameraProvider = future.get()
                        provider = cameraProvider
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(view.surfaceProvider)
                        }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(
                                ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                            )
                            .build()
                            .also { it.setAnalyzer(analysisExecutor, analyzer) }
                        cameraProvider.unbindAll()
                        boundCamera = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                    } catch (e: Exception) {
                        // Camera busy/unavailable: page stays up.
                    }
                },
                ContextCompat.getMainExecutor(context)
            )
        }
        onDispose {
            try {
                provider?.unbindAll()
            } catch (e: Exception) {
                // Nothing beyond this to clean.
            }
            boundCamera = null
        }
    }
    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }
}

/** Frame analyzer: Y-plane compaction + QrEngine, same contract as the friend scanner's. */
private class CodeQrAnalyzer(
    private val paused: AtomicBoolean,
    private val onDecoded: (String) -> Unit
) : ImageAnalysis.Analyzer {

    // §82.2: same cross-frame confirmation as the friend
    // scanner — these surfaces read key and login codes, where
    // a one-frame misread must never be acted on.
    private val confirmer =
        com.tuxunchat.android.data.qr.ScanConfirmTracker()

    override fun analyze(image: ImageProxy) {
        try {
            if (paused.get()) return
            val lum = compactLuminance(image) ?: return
            val hit = com.tuxunchat.android.data.qr.QrEngine
                .decodeLuminanceFrame(lum, image.width, image.height)
            val confirmed = confirmer.feed(
                hit?.text?.takeIf { it.isNotBlank() }
            )
            if (confirmed != null) {
                onDecoded(confirmed)
            }
        } catch (e: Exception) {
            // A bad frame is skipped, never fatal.
        } finally {
            try {
                image.close()
            } catch (e: Exception) {
                // Already closed.
            }
        }
    }

    private fun compactLuminance(image: ImageProxy): ByteArray? {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val buffer = plane.buffer.duplicate()
        val capacity = buffer.capacity()
        val out = ByteArray(width * height)
        if (pixelStride == 1) {
            val rowBuf = ByteArray(rowStride)
            for (y in 0 until height) {
                val pos = y * rowStride
                if (pos < 0 || pos >= capacity) return null
                val avail = minOf(rowStride, capacity - pos)
                buffer.position(pos)
                buffer.get(rowBuf, 0, avail)
                val copy = minOf(width, avail)
                if (copy <= 0) return null
                System.arraycopy(rowBuf, 0, out, y * width, copy)
                if (copy < width) {
                    val fill = rowBuf[copy - 1]
                    for (x in copy until width) out[y * width + x] = fill
                }
            }
        } else {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val idx = y * rowStride + x * pixelStride
                    if (idx < 0 || idx >= capacity) return null
                    out[y * width + x] = buffer.get(idx)
                }
            }
        }
        return out
    }
}
