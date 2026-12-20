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
import androidx.compose.ui.graphics.asImageBitmap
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

    /** §150 F1: a scanned login code / key code — a credential, never a foreign code. */
    data object LoginCode : ScanOutcome
    data object KeyCode : ScanOutcome

    /** §170.3: a TXBot lookalike with a broken shape — invalid, raw text never shown. */
    data object TxBotInvalid : ScanOutcome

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
    onBack: () -> Unit,
    // §85.4: a scanned TCPay receive code lands on the
    // transfer-to-them page.
    onOpenTransferTo: (String) -> Unit = {},
    // §121.8/§121.18: a fixed-amount receive code locks the
    // amount on the transfer page; an appreciation code lands on
    // the pay page for that person.
    onOpenTransferToFixed: (String, Long) -> Unit = { _, _ -> },
    onOpenAppreciatePay: (String) -> Unit = {},
    // §92.5: a scanned group invite code lands on the
    // application page for that group's link.
    onOpenGroupJoin: (String) -> Unit = {},
    // §167.4: a scanned order code (or a manually typed 32-char
    // code) lands on the order-confirm page.
    onOpenOrderPay: (String) -> Unit = {},
    // §170.3: a scanned TXBot pairing code lands on the pairing
    // confirmation page (the code itself rides the in-memory
    // bus, set by the branch below before this fires).
    onOpenTxBotPair: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notFoundText = stringResource(R.string.scan_not_found)
    val requestSentText = stringResource(R.string.contacts_request_sent)
    val notConfiguredText = stringResource(R.string.contacts_not_configured)
    val albumNoCodeText = stringResource(R.string.scan_album_no_code)
    val albumUnreadableText = stringResource(R.string.scan_album_unreadable)
    val pickerFailedText = stringResource(R.string.scan_picker_failed)
    // §85.4: scanning my own receive code says so out loud.
    val tcpaySelfText = stringResource(R.string.tcpay_self_code)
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
    // §59.11: scan vs make-a-code mode (the segmented switch).
    var makeMode by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    // §167.4: manual order-code entry — a 32-char code typed (or
    // pasted) instead of scanned. Opening the card stands the
    // camera down (makeMode's shape); closing it resumes scanning.
    var manualEntry by remember { mutableStateOf(false) }
    var manualCode by remember { mutableStateOf("") }
    var manualError by remember { mutableStateOf(false) }

    fun closeManualEntry() {
        manualEntry = false
        manualCode = ""
        manualError = false
        paused.set(false)
    }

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
        // §121.18: an appreciation code — its own prefix, its own
        // parser. It lands on the pay page for that person; the
        // pay page resolves the profile and fails gracefully when
        // the id is not a real account.
        val appreciateUserId =
            com.tuxunchat.android.util.AppreciateQrContent.parseUserId(content)
        if (appreciateUserId != null) {
            onOpenAppreciatePay(appreciateUserId)
            return
        }
        // §85.4: the TCPay receive code is checked first — the
        // parsers are mutually exclusive, so a tcpay code can
        // never fall through to the friend-code path. It resolves
        // through the same two doors, then lands on the transfer
        // page (friend), the profile (not a friend yet) or a toast
        // (my own code). §121.8: a fixed-amount code carries its
        // amount — the transfer page locks it.
        val tcpayFixed =
            com.tuxunchat.android.util.TcpayQrContent.parseFixed(content)
        val tcpayIdentifier =
            tcpayFixed?.first
                ?: com.tuxunchat.android.util.TcpayQrContent.parseIdentifier(content)
        if (tcpayIdentifier != null) {
            scope.launch {
                var tcpayProfile = app.friends.profileByUsername(tcpayIdentifier)
                if (tcpayProfile == null) {
                    val resolved = app.auth.resolveLoginId(
                        com.tuxunchat.android.util.LoginIdRules.normalize(tcpayIdentifier)
                    )
                    if (resolved is com.tuxunchat.android.data.LoginResolution.Found) {
                        tcpayProfile = app.friends.profileByUsername(resolved.username)
                    }
                }
                if (tcpayProfile == null) {
                    outcome = ScanOutcome.Failed(notFoundText)
                    return@launch
                }
                if (tcpayProfile.id == myProfile.id) {
                    android.widget.Toast.makeText(
                        context, tcpaySelfText,
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    resumeScanning()
                    return@launch
                }
                val relation = when (val rel = app.friends.loadFriendships()) {
                    is RepoOutcome.Ok -> Relations.stateBetween(
                        myProfile.id, tcpayProfile.id, rel.value
                    )
                    else -> RelationState.NONE
                }
                if (relation == RelationState.FRIEND) {
                    val fixedAmount = tcpayFixed?.second
                    if (fixedAmount != null) {
                        onOpenTransferToFixed(tcpayProfile.id, fixedAmount)
                    } else {
                        onOpenTransferTo(tcpayProfile.id)
                    }
                } else {
                    onOpenFriendProfile(tcpayProfile.id)
                }
            }
            return
        }
        // §167.4: an order code — its own prefix, its own parser.
        // It lands on the order-confirm page. The parsers are
        // mutually exclusive (pay?code= vs tcpay/ vs the rest), and
        // this branch sits before the friend parser so a bare
        // 32-char code never falls through to the friend-code path.
        val orderCode =
            com.tuxunchat.android.util.OrderCodeContent.parseCode(content)
        if (orderCode != null) {
            onOpenOrderPay(orderCode)
            return
        }
        // §92.5: a group invite code — same gate shape as the
        // tcpay code above (own prefix, own parser). It lands on
        // the application page; scanning never joins directly.
        val groupToken =
            com.tuxunchat.android.util.GroupInviteQrContent.parseToken(content)
        if (groupToken != null) {
            onOpenGroupJoin(groupToken)
            return
        }
        // §150 F1: a login code or a key code is a credential, not a
        // foreign code — it must never land on the Foreign card,
        // which shows the raw content with a copy button. Both
        // parsers are prefix-gated (tuxunchat://login/ and
        // tuxunchat://key/), so they are mutually exclusive with
        // every branch above and with the friend parser below.
        if (com.tuxunchat.android.util.LoginQrContent.isOurs(content)) {
            outcome = ScanOutcome.LoginCode
            return
        }
        if (com.tuxunchat.android.util.KeyQrContent.isOurs(content)) {
            outcome = ScanOutcome.KeyCode
            return
        }
        // §170.3: a TXBot pairing code — checked before the
        // friend parser so it can never fall through to the
        // friend-code path. A well-formed payload rides the
        // in-memory bus to the confirmation page (the one-time
        // code never enters a route or a log); a lookalike with
        // a broken shape gets the invalid-code card and its raw
        // text is never displayed (the §150 F1 credential rule).
        if (com.tuxunchat.android.util.TxBotQrContent.isOurs(content)) {
            val pair = com.tuxunchat.android.util.TxBotQrContent.parse(content)
            if (pair != null) {
                com.tuxunchat.android.util.OpenTxBotPairBus.pending.value = pair
                onOpenTxBotPair()
            } else {
                outcome = ScanOutcome.TxBotInvalid
            }
            return
        }
        val identifier = QrContent.parseIdentifier(content)
        if (identifier == null) {
            outcome = ScanOutcome.Foreign(content)
            return
        }
        scope.launch {
            // §59.11 addendum: dual-generation resolution. Old
            // codes carry a username, new codes a TChatID. Try the
            // username door first (the server resolver's own
            // priority), then resolve the identifier as a TChatID
            // through resolve_login_id and look the owner up.
            var profile = app.friends.profileByUsername(identifier)
            if (profile == null) {
                val resolved = app.auth.resolveLoginId(
                    com.tuxunchat.android.util.LoginIdRules.normalize(identifier)
                )
                if (resolved is com.tuxunchat.android.data.LoginResolution.Found) {
                    profile = app.friends.profileByUsername(resolved.username)
                }
            }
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

    // §59.11: an album picture with several codes freezes on a
    // marker view — the picture with a numbered dot on each code,
    // tap one to route it through the normal onDecoded path.
    var albumPick by remember {
        mutableStateOf<Pair<android.graphics.Bitmap, List<com.tuxunchat.android.data.qr.QrHit>>?>(null)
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
                val bitmap = withContext(Dispatchers.IO) {
                    val raw = runCatching {
                        context.contentResolver.openInputStream(uri)?.use {
                            it.readBytes()
                        }
                    }.getOrNull()
                    raw?.let {
                        com.tuxunchat.android.util.ImageShrink.decodeBounded(it, 2048)
                    }
                }
                importing = false
                if (bitmap == null) {
                    outcome = ScanOutcome.AlbumFailed(albumUnreadableText)
                    return@launch
                }
                val hits = withContext(Dispatchers.Default) {
                    com.tuxunchat.android.data.qr.QrEngine.decodeBitmapMulti(bitmap)
                }
                when {
                    hits.isEmpty() ->
                        outcome = ScanOutcome.AlbumFailed(albumNoCodeText)
                    hits.size == 1 -> {
                        paused.set(false)
                        onDecoded(hits.first().text)
                    }
                    else -> albumPick = bitmap to hits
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

        // §59.11: the scan/make segmented switch under the top bar.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 56.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.White.copy(alpha = 0.16f),
                contentColor = Color.White
            ) {
                Row(modifier = Modifier.padding(4.dp)) {
                    for ((make, label) in listOf(
                        false to stringResource(R.string.scan_tab_scan),
                        true to stringResource(R.string.scan_tab_make)
                    )) {
                        Surface(
                            onClick = {
                                app.haptics.perform(HapticLevel.L1)
                                makeMode = make
                                paused.set(make)
                                if (!make) resumeScanning()
                            },
                            shape = RoundedCornerShape(50),
                            color = if (makeMode == make) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.Transparent
                            },
                            contentColor = Color.White
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(
                                    horizontal = 18.dp, vertical = 8.dp
                                )
                            )
                        }
                    }
                }
            }
        }

        if (makeMode) {
            MakeQrPane(app = app)
        }

        // §59.11: the multi-code album pick — picture + markers.
        albumPick?.let { (bitmap, hits) ->
            AlbumPickOverlay(
                bitmap = bitmap,
                hits = hits,
                onPick = { hit ->
                    albumPick = null
                    paused.set(false)
                    onDecoded(hit.text)
                },
                onCancel = {
                    albumPick = null
                    resumeScanning()
                }
            )
        }

        if (hasPermission && outcome == ScanOutcome.None && !importing && !makeMode) {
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
        // §167.4: the manual order-code entry sits above them —
        // a white-text button when closed, a white card when open.
        if (hasPermission && outcome == ScanOutcome.None && !importing && !makeMode) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (manualEntry) {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                stringResource(R.string.scan_order_code_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            androidx.compose.material3.OutlinedTextField(
                                value = manualCode,
                                onValueChange = {
                                    manualCode = it.trim().take(32)
                                    manualError = false
                                },
                                placeholder = {
                                    Text(stringResource(R.string.scan_order_code_hint))
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (manualError) {
                                Text(
                                    stringResource(R.string.scan_order_code_invalid),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val code =
                                            com.tuxunchat.android.util.OrderCodeContent
                                                .parseCode(manualCode)
                                        if (code != null) {
                                            onOpenOrderPay(code)
                                        } else {
                                            manualError = true
                                        }
                                    }
                                ) {
                                    Text(stringResource(R.string.common_confirm))
                                }
                                androidx.compose.material3.TextButton(
                                    onClick = { closeManualEntry() }
                                ) {
                                    Text(stringResource(R.string.common_cancel))
                                }
                            }
                        }
                    }
                } else {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            manualEntry = true
                            paused.set(true)
                        }
                    ) {
                        Text(
                            stringResource(R.string.scan_order_code_open),
                            color = Color.White
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                is ScanOutcome.LoginCode -> MessageCard(
                    title = stringResource(R.string.scan_login_code_title),
                    body = stringResource(R.string.scan_login_code_body),
                    onResume = { resumeScanning() }
                )
                is ScanOutcome.KeyCode -> MessageCard(
                    title = stringResource(R.string.scan_key_code_title),
                    body = stringResource(R.string.scan_key_code_body),
                    onResume = { resumeScanning() }
                )
                is ScanOutcome.TxBotInvalid -> MessageCard(
                    title = stringResource(R.string.scan_txbot_invalid_title),
                    body = stringResource(R.string.scan_txbot_invalid_body),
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
                        stringResource(R.string.me_username_line, profile.shownTChatId),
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
    // §150 F2: one URL on its own — a bare www. host counts too,
    // per the app's single link definition (§149 F1).
    val isUrl = com.tuxunchat.android.data.SearchLogic.isSingleUrl(trimmed)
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
                        // A bare www. host has no scheme — Uri.parse
                        // would leave ACTION_VIEW with nothing to
                        // resolve, so it opens as https.
                        val url = if (trimmed.startsWith("http://", ignoreCase = true) ||
                            trimmed.startsWith("https://", ignoreCase = true)
                        ) {
                            trimmed
                        } else {
                            "https://$trimmed"
                        }
                        val intent = Intent(
                            Intent.ACTION_VIEW, Uri.parse(url)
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
 * Analyzer over CameraX frames, decoding through [QrEngine]
 * (§59.11: zxing-cpp primary, the Java ladder as fallback — the
 * ladder itself tries rotations and inversion, and the native
 * reader has tryRotate on, so no per-frame rotation pass is
 * needed here). The Y plane is compacted row by row with explicit
 * bounds checks (a stride larger than the buffer's remaining
 * bytes must never throw), and the whole frame is wrapped so a
 * decode failure just skips the frame.
 */
private class QrAnalyzer(
    private val paused: AtomicBoolean,
    private val onDecoded: (String) -> Unit
) : ImageAnalysis.Analyzer {

    // §82.2: a hit is only believed once the same text has
    // been decoded twice within the tracker's frame gap — a
    // one-frame fluke never reaches onDecoded.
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
        return out
    }
}

/**
 * The multi-code album view (§59.11): the picked picture with a
 * numbered marker on every code the engine found; tapping one
 * routes that code through the normal result path. Marker
 * positions are corner centroids mapped from bitmap coordinates
 * into the fitted image's box.
 */
@Composable
private fun AlbumPickOverlay(
    bitmap: android.graphics.Bitmap,
    hits: List<com.tuxunchat.android.data.qr.QrHit>,
    onPick: (com.tuxunchat.android.data.qr.QrHit) -> Unit,
    onCancel: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints(
            modifier = Modifier.fillMaxSize()
        ) {
            val image = remember(bitmap) { bitmap.asImageBitmap() }
            // Fit-inside geometry for the marker mapping.
            val scale = minOf(
                maxWidth.value / bitmap.width,
                maxHeight.value / bitmap.height
            )
            val shownW = bitmap.width * scale
            val shownH = bitmap.height * scale
            val offX = (maxWidth.value - shownW) / 2f
            val offY = (maxHeight.value - shownH) / 2f
            androidx.compose.foundation.Image(
                bitmap = image,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            hits.forEachIndexed { index, hit ->
                if (hit.corners.size == 4) {
                    val cx = hit.corners.map { it.first }.average().toFloat()
                    val cy = hit.corners.map { it.second }.average().toFloat()
                    Surface(
                        onClick = { onPick(hit) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .padding(
                                start = (offX + cx * scale - 16).dp,
                                top = (offY + cy * scale - 16).dp
                            )
                            .size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                (index + 1).toString(),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                stringResource(R.string.scan_album_pick_hint, hits.size),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedButton(onClick = onCancel) {
                Text(stringResource(R.string.scan_resume))
            }
        }
    }
}

/**
 * The make-a-code tab (§59.11): type anything, get a standard QR,
 * save it to the gallery or share it. Generation is the Java
 * writer (QrEngine.generate); the preview regenerates as you type.
 */
@Composable
private fun MakeQrPane(app: TuxunChatApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    // §60 F13: a null bitmap used to mean both "nothing typed
    // yet" and "too much for one code" — the placeholder text
    // lied in the second case. Track the failure apart.
    var generateFailed by remember { mutableStateOf(false) }
    val savedText = stringResource(R.string.qr_make_saved)
    val saveFailedText = stringResource(R.string.qr_save_failed)
    LaunchedEffect(text) {
        if (text.isBlank()) {
            bitmap = null
            generateFailed = false
        } else {
            val made = withContext(Dispatchers.Default) {
                com.tuxunchat.android.data.qr.QrEngine.generate(text, 720)
            }
            bitmap = made
            generateFailed = made == null
        }
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 76.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            androidx.compose.material3.OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.qr_make_input)) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                val current = bitmap
                if (current != null) {
                    androidx.compose.foundation.Image(
                        bitmap = remember(current) { current.asImageBitmap() },
                        contentDescription = stringResource(R.string.qr_make_input),
                        modifier = Modifier.size(240.dp)
                    )
                } else {
                    Text(
                        stringResource(
                            if (generateFailed) {
                                R.string.qr_make_too_long
                            } else {
                                R.string.qr_make_empty
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 100.dp)
                    )
                }
            }
            if (bitmap != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            val current = bitmap ?: return@Button
                            scope.launch {
                                val bytes = withContext(Dispatchers.IO) {
                                    val stream = java.io.ByteArrayOutputStream()
                                    current.compress(
                                        android.graphics.Bitmap.CompressFormat.PNG,
                                        100, stream
                                    )
                                    stream.toByteArray()
                                }
                                val ok = com.tuxunchat.android.util.ImageSaver
                                    .saveToGallery(context, bytes)
                                Toast.makeText(
                                    context,
                                    if (ok) savedText else saveFailedText,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.qr_make_save)) }
                    OutlinedButton(
                        onClick = {
                            val current = bitmap ?: return@OutlinedButton
                            scope.launch {
                                val uri = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val file = java.io.File(
                                            context.cacheDir, "made-qr.png"
                                        )
                                        java.io.FileOutputStream(file).use { out ->
                                            current.compress(
                                                android.graphics.Bitmap.CompressFormat.PNG,
                                                100, out
                                            )
                                        }
                                        androidx.core.content.FileProvider
                                            .getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                file
                                            )
                                    }.getOrNull()
                                }
                                if (uri != null) {
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    com.tuxunchat.android.util.SafeLaunch.startActivity(
                                        context,
                                        Intent.createChooser(intent, null).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.qr_make_share)) }
                }
            }
        }
    }
}
