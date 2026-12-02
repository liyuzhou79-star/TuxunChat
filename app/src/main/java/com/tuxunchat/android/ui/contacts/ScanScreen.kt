package com.tuxunchat.android.ui.contacts

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RelationState
import com.tuxunchat.android.data.Relations
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.QrContent
import com.tuxunchat.android.util.QrStillDecode
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface ScanOutcome {
    data object None : ScanOutcome
    data class Found(val profile: Profile, var relation: RelationState) : ScanOutcome
    data class Foreign(val content: String) : ScanOutcome
    data class Failed(val message: String) : ScanOutcome

    /** Album import failures carry their own title (§27.1). */
    data class AlbumFailed(val message: String) : ScanOutcome
}

/**
 * Scan-to-add page (design card §8): full-screen camera preview,
 * purple viewfinder corners with a travelling scan line. A hit
 * freezes the analysis, vibrates L2 and raises the person's card;
 * foreign codes get a plain-language note. Every camera/decode step
 * is guarded — a bad frame can never crash the page.
 */
@Composable
fun ScanScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    onOpenFriendProfile: (String) -> Unit,
    onOpenMyQr: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notFoundText = stringResource(R.string.scan_not_found)
    val requestSentText = stringResource(R.string.contacts_request_sent)
    val notConfiguredText = stringResource(R.string.contacts_not_configured)
    val albumNoCodeText = stringResource(R.string.scan_album_no_code)
    val albumUnreadableText = stringResource(R.string.scan_album_unreadable)
    val pickerFailedText = stringResource(R.string.scan_picker_failed)
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionAsked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        permissionAsked = true
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) {
            com.tuxunchat.android.util.SafeLaunch.launch(
                launcher, Manifest.permission.CAMERA
            )
        }
    }

    // §50 F1: coming back from the system settings page (the guide
    // below deep-links there) re-checks the real permission — grant
    // it there and the preview starts on return, no retry tap and
    // no page re-entry needed.
    val scanLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(scanLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                !hasPermission &&
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                hasPermission = true
            }
        }
        scanLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { scanLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val paused = remember { AtomicBoolean(false) }
    var outcome by remember { mutableStateOf<ScanOutcome>(ScanOutcome.None) }
    var sending by remember { mutableStateOf(false) }

    // ---- album import + torch (§27.1) ----
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    LaunchedEffect(torchOn, boundCamera) {
        runCatching { boundCamera?.cameraControl?.enableTorch(torchOn) }
    }
    LaunchedEffect(outcome) {
        if (outcome != ScanOutcome.None) torchOn = false
    }
    // The album picker itself is declared after onDecoded below:
    // its callback routes through that local function, and local
    // functions must be declared before the lambdas that use them.

    fun resumeScanning() {
        outcome = ScanOutcome.None
        paused.set(false)
    }

    fun onDecoded(content: String) {
        if (paused.get()) return
        paused.set(true)
        app.haptics.perform(HapticLevel.L2)
        val username = QrContent.parseUsername(content)
        if (username == null) {
            outcome = ScanOutcome.Foreign(content)
            return
        }
        scope.launch {
            val profile = app.friends.profileByUsername(username)
            if (profile == null) {
                outcome = ScanOutcome.Failed(notFoundText)
                return@launch
            }
            val relation = when (val rel = app.friends.loadFriendships()) {
                is RepoOutcome.Ok -> Relations.stateBetween(myProfile.id, profile.id, rel.value)
                else -> RelationState.NONE
            }
            outcome = ScanOutcome.Found(profile, relation)
        }
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && !importing) {
            importing = true
            // The camera analyzer stands down while the still
            // pipeline works; the result re-enters through the very
            // same onDecoded routing as a camera hit.
            paused.set(true)
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    QrStillDecode.decodeUri(context, uri)
                }
                importing = false
                when (result) {
                    is QrStillDecode.Result.Found -> {
                        paused.set(false)
                        onDecoded(result.text)
                    }
                    QrStillDecode.Result.NoCode ->
                        outcome = ScanOutcome.AlbumFailed(albumNoCodeText)
                    QrStillDecode.Result.Unreadable ->
                        outcome = ScanOutcome.AlbumFailed(albumUnreadableText)
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        when {
            hasPermission -> CameraPreview(
                paused = paused,
                onCameraBound = { boundCamera = it },
                onDecoded = { content ->
                    // Analyzer runs on its own thread; hop to main.
                    scope.launch { onDecoded(content) }
                }
            )
            permissionAsked -> PermissionGuide(
                onOpenSettings = {
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)
                    )
                    com.tuxunchat.android.util.SafeLaunch.startActivity(
                        context, intent
                    )
                },
                onRetry = {
                    com.tuxunchat.android.util.SafeLaunch.launch(
                        launcher, Manifest.permission.CAMERA
                    )
                },
                onBack = onBack
            )
            else -> Box(modifier = Modifier.fillMaxSize())
        }

        // Top bar overlay.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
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
                stringResource(R.string.scan_title),
                style = MaterialTheme.typography.titleLarge,
                color = Color.White
            )
        }

        if (hasPermission && outcome == ScanOutcome.None && !importing) {
            ViewfinderOverlay()
        }

        if (importing) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Card(shape = RoundedCornerShape(24.dp)) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            stringResource(R.string.scan_album_decoding),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }

        // Bottom controls, WeChat layout (§27.1): my-QR capsule on
        // the left, torch in the middle, album import on the right.
        // They yield the space whenever a result card is up.
        if (hasPermission && outcome == ScanOutcome.None && !importing) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Surface(
                    onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenMyQr()
                    },
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.16f),
                    contentColor = Color.White
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.QrCode2,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            stringResource(R.string.contacts_my_qr),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            torchOn = !torchOn
                        },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.16f),
                        contentColor = Color.White,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (torchOn) Icons.Filled.FlashlightOn
                                else Icons.Filled.FlashlightOff,
                                contentDescription = stringResource(R.string.scan_torch),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.scan_torch),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                Surface(
                    onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        com.tuxunchat.android.util.SafeLaunch.launch(
                            pickImage,
                            PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageOnly
                            )
                        ) {
                            Toast.makeText(
                                context, pickerFailedText, Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.16f),
                    contentColor = Color.White,
                    modifier = Modifier.size(52.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.PhotoLibrary,
                            contentDescription = stringResource(R.string.scan_album),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = outcome != ScanOutcome.None,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
        ) {
            when (val state = outcome) {
                is ScanOutcome.Found -> FoundCard(
                    app = app,
                    profile = state.profile,
                    relation = state.relation,
                    sending = sending,
                    onAdd = {
                        sending = true
                        scope.launch {
                            when (val result = app.friends.sendRequest(state.profile.id)) {
                                is RepoOutcome.Ok -> {
                                    app.haptics.perform(HapticLevel.L2)
                                    Toast.makeText(
                                        context, requestSentText, Toast.LENGTH_SHORT
                                    ).show()
                                    outcome = ScanOutcome.Found(
                                        state.profile, RelationState.OUTGOING_PENDING
                                    )
                                }
                                is RepoOutcome.Failed -> {
                                    app.haptics.perform(HapticLevel.L4)
                                    Toast.makeText(
                                        context, result.message, Toast.LENGTH_SHORT
                                    ).show()
                                }
                                RepoOutcome.NotConfigured -> Toast.makeText(
                                    context, notConfiguredText, Toast.LENGTH_SHORT
                                ).show()
                            }
                            sending = false
                        }
                    },
                    onOpen = { onOpenFriendProfile(state.profile.id) },
                    onResume = { resumeScanning() }
                )
                is ScanOutcome.Foreign -> ForeignContentCard(
                    content = state.content,
                    onResume = { resumeScanning() }
                )
                is ScanOutcome.Failed -> MessageCard(
                    title = stringResource(R.string.scan_failed_title),
                    body = state.message,
                    onResume = { resumeScanning() }
                )
                is ScanOutcome.AlbumFailed -> MessageCard(
                    title = stringResource(R.string.scan_album_failed_title),
                    body = state.message,
                    onResume = { resumeScanning() }
                )
                ScanOutcome.None -> Unit
            }
        }
    }
}

@Composable
private fun CameraPreview(
    paused: AtomicBoolean,
    onCameraBound: (Camera) -> Unit,
    onDecoded: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val analyzer = remember {
        QrAnalyzer(paused) { content -> onDecoded(content) }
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
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also { it.setAnalyzer(analysisExecutor, analyzer) }
                        cameraProvider.unbindAll()
                        val bound = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                        onCameraBound(bound)
                    } catch (e: Exception) {
                        // Camera busy or unavailable: the page stays up,
                        // the user can back out and try again.
                    }
                },
                ContextCompat.getMainExecutor(context)
            )
        }
        onDispose {
            try {
                provider?.unbindAll()
            } catch (e: Exception) {
                // Nothing to clean beyond this.
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }
}

/** Viewfinder: dimmed surroundings, clear square, purple corners, scan line. */
@Composable
private fun ViewfinderOverlay() {
    val transition = rememberInfiniteTransition(label = "scanLine")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scanLineProgress"
    )
    val corner = MaterialTheme.colorScheme.primary
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(280.dp)) {
            val len = 34.dp.toPx()
            val stroke = 6.dp.toPx()
            val w = size.width
            val h = size.height
            drawRect(
                color = corner,
                topLeft = Offset(0f, 0f),
                size = Size(len, stroke)
            )
            drawRect(color = corner, topLeft = Offset(0f, 0f), size = Size(stroke, len))
            drawRect(
                color = corner,
                topLeft = Offset(w - len, 0f),
                size = Size(len, stroke)
            )
            drawRect(
                color = corner,
                topLeft = Offset(w - stroke, 0f),
                size = Size(stroke, len)
            )
            drawRect(
                color = corner,
                topLeft = Offset(0f, h - stroke),
                size = Size(len, stroke)
            )
            drawRect(
                color = corner,
                topLeft = Offset(0f, h - len),
                size = Size(stroke, len)
            )
            drawRect(
                color = corner,
                topLeft = Offset(w - len, h - stroke),
                size = Size(len, stroke)
            )
            drawRect(
                color = corner,
                topLeft = Offset(w - stroke, h - len),
                size = Size(stroke, len)
            )
            val lineY = progress * h
            drawRect(
                color = corner.copy(alpha = 0.85f),
                topLeft = Offset(8f, lineY),
                size = Size(w - 16f, 3.dp.toPx())
            )
        }
        Text(
            stringResource(R.string.scan_aim),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 330.dp)
        )
    }
}

@Composable
private fun FoundCard(
    app: TuxunChatApp,
    profile: Profile,
    relation: RelationState,
    sending: Boolean,
    onAdd: () -> Unit,
    onOpen: () -> Unit,
    onResume: () -> Unit
) {
    Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickableRow {
                    app.haptics.perform(HapticLevel.L1)
                    onOpen()
                }
            ) {
                AvatarBlock(
                    displayName = profile.shownName,
                    username = profile.username,
                    size = 56
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(profile.shownName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.me_username_line, profile.username),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            when (relation) {
                RelationState.FRIEND -> OutlinedButton(
                    onClick = onOpen,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.scan_already_friend)) }
                RelationState.OUTGOING_PENDING -> OutlinedButton(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.contacts_waiting)) }
                RelationState.INCOMING_PENDING -> OutlinedButton(
                    onClick = onOpen,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.scan_incoming)) }
                RelationState.SELF -> Text(
                    stringResource(R.string.scan_self),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                RelationState.NONE -> Button(
                    onClick = onAdd,
                    enabled = !sending,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.PersonAdd, contentDescription = null)
                    Text(stringResource(R.string.profile_add_friend), modifier = Modifier.padding(start = 8.dp))
                }
            }
            OutlinedButton(onClick = onResume, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.scan_resume))
            }
        }
    }
}

@Composable
private fun MessageCard(title: String, body: String, onResume: () -> Unit) {
    Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onResume, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.scan_resume))
            }
        }
    }
}

/**
 * Content card for a foreign QR code (§18.12): shows what was
 * scanned, opens it when it is a web link, and always offers copy.
 */
@Composable
private fun ForeignContentCard(content: String, onResume: () -> Unit) {
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val copiedText = stringResource(com.tuxunchat.android.R.string.scan_copied)
    val trimmed = content.trim()
    val isUrl = trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(com.tuxunchat.android.R.string.scan_content_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                trimmed,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // Audit U7: a very long scanned text (a whole vCard,
                // a long URL with tracking parameters) used to push
                // the open/copy buttons off the card. Cap the box
                // height and scroll the text inside it — the buttons
                // stay reachable and the full content stays readable.
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 160.dp)
                    .verticalScroll(rememberScrollState())
            )
            if (isUrl) {
                Button(
                    onClick = {
                        val intent = Intent(
                            Intent.ACTION_VIEW, Uri.parse(trimmed)
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        com.tuxunchat.android.util.SafeLaunch.startActivity(
                            context, intent
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(com.tuxunchat.android.R.string.scan_open_url)) }
            }
            OutlinedButton(
                onClick = {
                    clipboard.setText(
                        androidx.compose.ui.text.AnnotatedString(trimmed)
                    )
                    Toast.makeText(
                        context,
                        copiedText,
                        Toast.LENGTH_SHORT
                    ).show()
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(com.tuxunchat.android.R.string.scan_copy)) }
            OutlinedButton(onClick = onResume, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(com.tuxunchat.android.R.string.scan_continue))
            }
        }
    }
}

@Composable
private fun PermissionGuide(
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(shape = RoundedCornerShape(24.dp)) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.Filled.CameraAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
                Text(stringResource(R.string.scan_permission_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.scan_permission_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.scan_permission_retry))
                }
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.scan_permission_settings))
                }
                OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.common_back))
                }
            }
        }
    }
}

/**
 * ZXing analyzer over CameraX frames. The Y plane is compacted row by
 * row with explicit bounds checks (a stride larger than the buffer's
 * remaining bytes must never throw), and the whole frame is wrapped
 * so a decode failure just skips the frame.
 */
private class QrAnalyzer(
    private val paused: AtomicBoolean,
    private val onDecoded: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(
                    com.google.zxing.BarcodeFormat.QR_CODE
                ),
                DecodeHintType.TRY_HARDER to true
            )
        )
    }

    override fun analyze(image: ImageProxy) {
        try {
            if (paused.get()) return
            val source = luminanceSource(image) ?: return
            var text = decodeText(source)
            if (text == null && image.imageInfo.rotationDegrees.let { it == 90 || it == 270 }) {
                // Sensor frames arrive rotated; one counter-clockwise
                // pass covers the common portrait case.
                text = decodeText(source.rotateCounterClockwise())
            }
            if (!text.isNullOrBlank()) {
                onDecoded(text)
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

    private fun decodeText(source: LuminanceSource): String? {
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))?.text
        } catch (e: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    private fun luminanceSource(image: ImageProxy): LuminanceSource? {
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
                    // Short last row: pad with the last known byte.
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
        return PlanarYUVLuminanceSource(out, width, height, 0, 0, width, height, false)
    }
}
