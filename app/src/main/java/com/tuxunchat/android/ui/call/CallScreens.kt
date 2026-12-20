package com.tuxunchat.android.ui.call

import android.content.Context
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.CallState
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.util.CallButtonLayout
import com.tuxunchat.android.util.CallPageMetrics
import kotlinx.coroutines.delay
import org.webrtc.SurfaceViewRenderer

/** WeChat-style call colours: green answers, red ends. */
private val CallGreen = Color(0xFF07C160)
private val CallRed = Color(0xFFE64340)

/**
 * Full-screen call overlay (§18.16). Renders nothing while the call
 * controller is idle; the incoming / outgoing / in-call pages take
 * over the whole screen otherwise. Mount once above the app root.
 *
 * [peerProfile] resolves a uid to a profile for the avatar/name; a
 * null result falls back to a generic “好友” block. [myProfile] and
 * [onOpenChat] are part of the fixed wiring signature (the host
 * screen owns them); the overlay itself does not need them yet.
 */
@Composable
fun CallHost(
    app: TuxunChatApp,
    myProfile: Profile,
    peerProfile: (String) -> Profile?,
    onOpenChat: (String) -> Unit
) {
    val state by app.callController.state.collectAsState()
    val minimized by app.callController.minimized.collectAsState()
    // §76.2: the mini window only exists mid-call; any other state
    // restores the full page for the next call.
    LaunchedEffect(state) {
        if (state !is CallState.InCall) app.callController.setMinimized(false)
    }
    // §76.2: the mini window's drag position (dp), kept here so it
    // survives the page/mini switches inside this host.
    var miniX by androidx.compose.runtime.saveable.rememberSaveable {
        androidx.compose.runtime.mutableFloatStateOf(228f)
    }
    var miniY by androidx.compose.runtime.saveable.rememberSaveable {
        androidx.compose.runtime.mutableFloatStateOf(120f)
    }
    // §71 F1: call outcomes the page cannot show (the page is
    // already gone when they land) arrive on the controller's
    // notice channel and are spoken here as one honest sentence.
    val context = LocalContext.current
    val noticeRejected = stringResource(R.string.call_notice_rejected)
    val noticeBusy = stringResource(R.string.call_notice_busy)
    val noticeMissed = stringResource(R.string.call_notice_missed)
    val noticeFailed = stringResource(R.string.call_notice_failed)
    val noticeDropped = stringResource(R.string.call_notice_dropped)
    LaunchedEffect(app) {
        app.callController.notices.collect { reason ->
            val text = when (reason) {
                com.tuxunchat.android.data.EndReason.REJECTED -> noticeRejected
                com.tuxunchat.android.data.EndReason.BUSY -> noticeBusy
                com.tuxunchat.android.data.EndReason.MISSED -> noticeMissed
                com.tuxunchat.android.data.EndReason.FAILED -> noticeFailed
                com.tuxunchat.android.data.EndReason.DROPPED -> noticeDropped
                else -> null
            }
            if (text != null) {
                android.widget.Toast.makeText(
                    context, text, android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
    when (val current = state) {
        is CallState.Idle, is CallState.Ended -> Unit
        is CallState.Incoming -> IncomingCallPage(app, current, peerProfile(current.peerId))
        is CallState.Outgoing ->
            if (current.shareOnly) {
                // §79: the sharer waits for the viewer's automatic
                // answer — a plain waiting page, no call chrome.
                ShareConnectingPage(app, peerProfile(current.peerId))
            } else {
                OutgoingCallPage(app, current, peerProfile(current.peerId))
            }
        is CallState.InCall ->
            if (current.shareOnly) {
                // §79: share sessions have their own two pages and
                // no mini window.
                val amHost by app.callController.shareHost.collectAsState()
                if (amHost) {
                    ShareHostPage(app, current, peerProfile(current.peerId))
                } else {
                    ShareViewPage(app, current, peerProfile(current.peerId))
                }
            } else if (minimized) {
                CallMiniWindow(
                    app = app,
                    state = current,
                    peer = peerProfile(current.peerId),
                    offsetXD = miniX,
                    offsetYD = miniY,
                    onMove = { x, y -> miniX = x; miniY = y },
                    onExpand = { app.callController.setMinimized(false) }
                )
            } else {
                InCallPage(
                    app,
                    current,
                    peerProfile(current.peerId),
                    onMinimize = { app.callController.setMinimized(true) }
                )
            }
    }
}

/**
 * The in-call mini window (§76.2): an in-app floating card shown
 * while the call page is collapsed, so the rest of the app stays
 * usable mid-call. Draggable anywhere on screen; tapping it
 * reopens the full call page; the red button hangs up. Video calls
 * (and a peer's screen share) show the remote picture — the
 * renderers rebind through the same attach/detach pair the full
 * page uses, so expanding hands the surfaces back cleanly. No
 * system overlay permission is involved: this lives and dies
 * inside the app's own window.
 */
@Composable
private fun CallMiniWindow(
    app: TuxunChatApp,
    state: CallState.InCall,
    peer: Profile?,
    offsetXD: Float,
    offsetYD: Float,
    onMove: (Float, Float) -> Unit,
    onExpand: () -> Unit
) {
    val controller = app.callController
    val context = LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val remoteSharing by controller.remoteSharing.collectAsState()
    val showRemote = state.video || remoteSharing
    val localRenderer = remember { SurfaceViewRenderer(context) }
    val remoteRenderer = remember { SurfaceViewRenderer(context) }
    DisposableEffect(showRemote) {
        if (showRemote) controller.attachSurfaces(localRenderer, remoteRenderer)
        onDispose {
            if (showRemote) controller.detachSurfaces(localRenderer, remoteRenderer)
        }
    }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.startedMs) {
        while (true) {
            elapsedSec = (System.currentTimeMillis() - state.startedMs) / 1000
            delay(500)
        }
    }
    val name = peer?.let { app.displayName(it) }
        ?: stringResource(R.string.call_friend_fallback)
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val winW = 116.dp
        val winH = if (showRemote) 168.dp else 148.dp
        val maxX = (maxWidth - winW).coerceAtLeast(0.dp).value
        val maxY = (maxHeight - winH).coerceAtLeast(0.dp).value
        Box(
            modifier = Modifier
                .offset(x = offsetXD.dp, y = offsetYD.dp)
                .size(winW, winH)
        ) {
            androidx.compose.material3.Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            with(density) {
                                onMove(
                                    (offsetXD + dragAmount.x.toDp().value)
                                        .coerceIn(0f, maxX),
                                    (offsetYD + dragAmount.y.toDp().value)
                                        .coerceIn(0f, maxY)
                                )
                            }
                        }
                    }
                    .clickable { onExpand() }
            ) {
                if (showRemote) {
                    AndroidView(
                        factory = { remoteRenderer },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        AvatarBlock(
                            displayName = name,
                            username = peer?.username ?: state.peerId,
                            size = 44,
                            avatarPath = peer?.avatarPath
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(CallGreen)
                            )
                            Spacer(Modifier.size(5.dp))
                            Text(
                                text = formatCallDuration(elapsedSec),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (showRemote) {
                androidx.compose.material3.Surface(
                    color = Color.Black.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = formatCallDuration(elapsedSec),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            FilledIconButton(
                onClick = { controller.hangup() },
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = CallRed,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(36.dp)
            ) {
                Icon(
                    Icons.Filled.CallEnd,
                    contentDescription = stringResource(R.string.call_hangup),
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun PeerHeader(peer: Profile?, peerId: String, app: TuxunChatApp, avatarSize: Int) {
    val name = peer?.let { app.displayName(it) }
        ?: stringResource(R.string.call_friend_fallback)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AvatarBlock(
            displayName = name,
            username = peer?.username ?: peerId,
            size = avatarSize,
            avatarPath = peer?.avatarPath
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** Big round call-action button with a label under it. */
@Composable
private fun CallActionButton(
    containerColor: Color,
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = Color.White
            ),
            modifier = Modifier.size(72.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
        ) { icon() }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun IncomingCallPage(app: TuxunChatApp, state: CallState.Incoming, peer: Profile?) {
    // §38.4: the ringtone choice is per account; the effect is
    // keyed on the raw stored value, so changing it in settings
    // mid-ring never restarts this call's tone — the next call
    // picks the new choice up.
    val ringtoneRaw by app.settings.callRingtoneUri.collectAsState(initial = null)
    RingAndVibrateEffect(ringtoneRaw)
    // §124.1: the callee tapped accept before the offer landed —
    // the page says so and the accept button waits with it.
    val acceptPending by app.callController.acceptPending.collectAsState()
    // Audit U3: accepting used to start the call with no permission
    // check at all — on a fresh install (or after a revoke) the
    // call "connected" with a dead microphone and camera. Gate the
    // accept button: microphone is a hard requirement (denied =
    // toast + hang up), camera on a video call is soft (denied =
    // accept anyway, the other side just cannot see me).
    val context = androidx.compose.ui.platform.LocalContext.current
    val micNeededText = stringResource(R.string.call_mic_permission_needed)
    val cameraOffText = stringResource(R.string.call_camera_permission_notice)
    val permissionLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts
                .RequestMultiplePermissions()
        ) { result ->
            val micGranted =
                result[android.Manifest.permission.RECORD_AUDIO] == true
            val cameraGranted =
                result[android.Manifest.permission.CAMERA] == true
            // §175.5: this callback belongs to the ring that
            // opened the dialog — if it ended and another call
            // is ringing, do not accept/reject the new one.
            when {
                !micGranted -> {
                    android.widget.Toast.makeText(
                        context, micNeededText, android.widget.Toast.LENGTH_SHORT
                    ).show()
                    app.callController.rejectFor(state.peerId)
                }
                state.video && !cameraGranted -> {
                    android.widget.Toast.makeText(
                        context, cameraOffText, android.widget.Toast.LENGTH_SHORT
                    ).show()
                    app.callController.acceptFor(state.peerId)
                }
                else -> app.callController.acceptFor(state.peerId)
            }
        }
    fun acceptWithPermissionGate() {
        val wanted = mutableListOf(android.Manifest.permission.RECORD_AUDIO)
        if (state.video) wanted += android.Manifest.permission.CAMERA
        val missing = wanted.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, it
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            app.callController.accept()
        } else {
            com.tuxunchat.android.util.SafeLaunch.launch(
                permissionLauncher, missing.toTypedArray()
            )
        }
    }
    // §40.4: on short heights (landscape / split-screen) the fixed
    // pieces shrink via CallPageMetrics so the answer row can
    // never be pushed off the bottom of the screen.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        val metrics = CallPageMetrics.forHeight(maxHeight.value.toInt())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(metrics.topSpacerDp.dp))
            PeerHeader(peer, state.peerId, app, avatarSize = metrics.avatarDp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(
                    if (state.video) R.string.call_video_incoming
                    else R.string.call_voice_incoming
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // §124.1: waiting for the offer — the tap already
            // landed, the call connects the moment it arrives.
            if (acceptPending) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.call_accept_waiting),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                CallActionButton(
                    containerColor = CallRed,
                    icon = {
                        Icon(
                            Icons.Filled.CallEnd,
                            contentDescription = stringResource(R.string.call_reject),
                            modifier = Modifier.size(32.dp)
                        )
                    },
                    label = stringResource(R.string.call_reject),
                    onClick = { app.callController.reject() }
                )
                CallActionButton(
                    containerColor = CallGreen,
                    icon = {
                        Icon(
                            Icons.Filled.Call,
                            contentDescription = stringResource(R.string.call_accept),
                            modifier = Modifier.size(32.dp)
                        )
                    },
                    label = stringResource(R.string.call_accept),
                    onClick = { acceptWithPermissionGate() },
                    // §124.1: the accept already landed — the
                    // button waits with it, reject stays live.
                    enabled = !acceptPending
                )
            }
            Spacer(Modifier.height(metrics.bottomSpacerDp.dp))
        }
    }
}

@Composable
private fun OutgoingCallPage(app: TuxunChatApp, state: CallState.Outgoing, peer: Profile?) {
    // §40.4: same short-height metrics as the incoming page.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        val metrics = CallPageMetrics.forHeight(maxHeight.value.toInt())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(metrics.topSpacerDp.dp))
            PeerHeader(peer, state.peerId, app, avatarSize = metrics.avatarDp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(
                    if (state.video) R.string.call_video_outgoing
                    else R.string.call_voice_outgoing
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.call_waiting),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            CallActionButton(
                containerColor = CallRed,
                icon = {
                    Icon(
                        Icons.Filled.CallEnd,
                        contentDescription = stringResource(R.string.common_cancel),
                        modifier = Modifier.size(32.dp)
                    )
                },
                label = stringResource(R.string.common_cancel),
                onClick = { app.callController.hangup() }
            )
            Spacer(Modifier.height(metrics.bottomSpacerDp.dp))
        }
    }
}

@Composable
private fun InCallPage(
    app: TuxunChatApp,
    state: CallState.InCall,
    peer: Profile?,
    onMinimize: () -> Unit = {}
) {
    val controller = app.callController
    val context = LocalContext.current
    // §76.2: back while in a call collapses to the mini window
    // instead of leaving the call behind an app page.
    androidx.activity.compose.BackHandler { onMinimize() }
    // §57: the three toggles' truth lives in the controller, not in
    // page memory — this page is recreated on rotation (the activity
    // declares no configChanges), and re-remembered defaults would
    // drift from the tracks' real enabled state, inverting buttons.
    val muted by controller.muted.collectAsState()
    val speaker by controller.speakerOn.collectAsState()
    val cameraOn by controller.cameraOn.collectAsState()
    // Screen share (§59.12): truth lives in the controller like
    // the other toggles; consent is asked EVERY time through the
    // system MediaProjection flow.
    val sharing by controller.screenSharing.collectAsState()
    val sharePaused by controller.screenSharePaused.collectAsState()
    // §71 F2: in an audio call, the peer's screen share is a live
    // remote video the page must actually show (before this the
    // track arrived but the renderers were never composed).
    val remoteSharing by controller.remoteSharing.collectAsState()
    val showRemote = state.video || remoteSharing
    val shareConsentLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts
                .StartActivityForResult()
        ) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                // §175.5: consent spends only on this call.
                controller.startScreenShareFor(
                    result.resultCode, result.data,
                    state.peerId, state.startedMs
                )
            }
        }

    // §57: keep the screen awake while the call page is up. With no
    // wake lock and no foreground service, a screen timeout is the
    // shortest path to a frozen call.
    DisposableEffect(Unit) {
        val window = (context as? android.app.Activity)?.window
        window?.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        onDispose {
            window?.clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }

    // The renderers are created here but initialized/bound by the
    // controller, which owns the EglBase (see CallController).
    val localRenderer = remember { SurfaceViewRenderer(context) }
    val remoteRenderer = remember { SurfaceViewRenderer(context) }
    DisposableEffect(showRemote, localRenderer, remoteRenderer) {
        if (showRemote) controller.attachSurfaces(localRenderer, remoteRenderer)
        onDispose {
            if (showRemote) controller.detachSurfaces(localRenderer, remoteRenderer)
        }
    }

    var elapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.startedMs) {
        while (true) {
            elapsedSec = (System.currentTimeMillis() - state.startedMs) / 1000
            delay(500)
        }
    }

    // §40: the page measures itself once — CallPageMetrics picks
    // the vertical tier (short landscape / split-screen heights
    // shrink the header), CallButtonLayout picks the button-row
    // tier (narrow windows shrink the buttons, never the layout).
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (showRemote) Color.Black else MaterialTheme.colorScheme.surface
            )
    ) {
        val metrics = CallPageMetrics.forHeight(maxHeight.value.toInt())
        val buttonSizes = CallButtonLayout.forWidth(maxWidth.value.toInt(), state.video)
        if (showRemote) {
            AndroidView(
                factory = { remoteRenderer },
                modifier = Modifier.fillMaxSize()
            )
            if (state.video) {
                AndroidView(
                    factory = { localRenderer },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .size(width = 96.dp, height = 128.dp)
                        .clip(RoundedCornerShape(16.dp))
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(metrics.topSpacerDp.dp))
                PeerHeader(peer, state.peerId, app, avatarSize = metrics.avatarDp)
            }
        }

        Text(
            text = formatCallDuration(elapsedSec),
            style = MaterialTheme.typography.titleLarge,
            color = if (showRemote) Color.White else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 32.dp)
        )

        // §76.2: collapse to the floating mini window.
        androidx.compose.material3.IconButton(
            onClick = onMinimize,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 8.dp, top = 24.dp)
        ) {
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(R.string.call_minimize),
                tint = if (showRemote) {
                    Color.White
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(30.dp)
            )
        }

        // §140.1 F1: the two share chips share one anchor. They
        // used to be two separately positioned blocks at the same
        // spot (TopStart, start 16dp, top 76dp), so a two-way
        // share in an audio call painted one over the other and
        // the peer's chip vanished. One Column now, one chip per
        // live condition — with only one side sharing, the single
        // chip sits exactly where it sat before.
        if ((remoteSharing && !state.video) || sharing) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 76.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.Start
            ) {
                // Remote share label (§71 F2): an audio call page that just
                // turned into a screen says why.
                if (remoteSharing && !state.video) {
                    androidx.compose.material3.Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            stringResource(R.string.call_remote_sharing),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                // Sharing indicator (§59.12): while I share, a chip at the
                // top says so — and says when a payment app auto-paused
                // it — with a stop action right there (the notification
                // and the floating bar are the other two stop doors).
                if (sharing) {
                    androidx.compose.material3.Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp)
                        ) {
                            Text(
                                stringResource(
                                    if (sharePaused) {
                                        R.string.share_paused_chip
                                    } else {
                                        R.string.share_active_chip
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            androidx.compose.material3.TextButton(
                                onClick = { controller.stopScreenShare() }
                            ) {
                                Text(stringResource(R.string.share_stop))
                            }
                        }
                    }
                }
            }
        }

        // §78.2: the bottom bar is now a paged function strip.
        // Every function button carries a TEXT LABEL under its
        // icon — the old single unlabeled row is why the share
        // button "disappeared" (§78.1: last slot, grey on grey, no
        // words). Page one always holds mute, speaker and SHARE
        // (video adds the camera toggle); page two (video only)
        // holds switch camera. The hang-up button stays OUT of
        // the pager, fixed below it — ending the call must never
        // be a swipe away. Expanding from the mini window
        // recomposes this page, so the pager always restarts on
        // page one, where the share button lives.
        val stripLabelColor = if (showRemote) {
            Color.White
        } else {
            MaterialTheme.colorScheme.onSurface
        }
        val pagerState = androidx.compose.foundation.pager.rememberPagerState(
            pageCount = { if (state.video) 2 else 1 }
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            androidx.compose.foundation.pager.HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth()
            ) { page ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = buttonSizes.rowPaddingDp.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.Top
                ) {
                    if (page == 0) {
                        CallFunctionButton(
                            icon = if (muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                            label = stringResource(R.string.call_mute),
                            contentDescription = stringResource(
                                if (muted) R.string.call_unmute else R.string.call_mute
                            ),
                            sizeDp = buttonSizes.smallButtonDp,
                            iconDp = buttonSizes.smallIconDp,
                            labelColor = stripLabelColor,
                            slotWidthDp = buttonSizes.smallButtonDp + 28,
                            onClick = { controller.setMuted(!muted) }
                        )
                        CallFunctionButton(
                            icon = if (speaker) {
                                Icons.Filled.VolumeUp
                            } else {
                                Icons.Filled.VolumeOff
                            },
                            label = stringResource(R.string.call_speaker),
                            sizeDp = buttonSizes.smallButtonDp,
                            iconDp = buttonSizes.smallIconDp,
                            labelColor = stripLabelColor,
                            slotWidthDp = buttonSizes.smallButtonDp + 28,
                            onClick = { controller.setSpeaker(!speaker) }
                        )
                        // Share screen (§59.12): in audio calls too
                        // (the controller adds a track and
                        // renegotiates there). §78.2 hard rule: this
                        // button lives on page one, labelled, in
                        // both call modes.
                        CallFunctionButton(
                            icon = if (sharing) {
                                Icons.Filled.StopScreenShare
                            } else {
                                Icons.Filled.ScreenShare
                            },
                            label = stringResource(
                                if (sharing) R.string.share_stop else R.string.share_start
                            ),
                            sizeDp = buttonSizes.smallButtonDp,
                            iconDp = buttonSizes.smallIconDp,
                            labelColor = stripLabelColor,
                            slotWidthDp = buttonSizes.smallButtonDp + 28,
                            active = sharing,
                            onClick = {
                                if (sharing) {
                                    controller.stopScreenShare()
                                } else {
                                    val manager = context.getSystemService(
                                        Context.MEDIA_PROJECTION_SERVICE
                                    ) as? android.media.projection.MediaProjectionManager
                                    val intent = manager?.createScreenCaptureIntent()
                                    if (intent != null) {
                                        com.tuxunchat.android.util.SafeLaunch.launch(
                                            shareConsentLauncher, intent
                                        )
                                    }
                                }
                            }
                        )
                        if (state.video) {
                            CallFunctionButton(
                                icon = if (cameraOn) {
                                    Icons.Filled.Videocam
                                } else {
                                    Icons.Filled.VideocamOff
                                },
                                label = stringResource(R.string.call_camera),
                                sizeDp = buttonSizes.smallButtonDp,
                                iconDp = buttonSizes.smallIconDp,
                                labelColor = stripLabelColor,
                                slotWidthDp = buttonSizes.smallButtonDp + 28,
                                onClick = { controller.setCameraEnabled(!cameraOn) }
                            )
                        }
                    } else {
                        CallFunctionButton(
                            icon = Icons.Filled.Cameraswitch,
                            label = stringResource(R.string.call_switch_camera),
                            sizeDp = buttonSizes.smallButtonDp,
                            iconDp = buttonSizes.smallIconDp,
                            labelColor = stripLabelColor,
                            slotWidthDp = buttonSizes.smallButtonDp + 28,
                            onClick = { controller.switchCamera() }
                        )
                    }
                }
            }
            if (pagerState.pageCount > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(top = 10.dp)
                ) {
                    repeat(pagerState.pageCount) { index ->
                        val selected = pagerState.currentPage == index
                        val dotWidth by androidx.compose.animation.core
                            .animateDpAsState(
                                targetValue = if (selected) 18.dp else 6.dp,
                                label = "callPageDot"
                            )
                        Box(
                            modifier = Modifier
                                .size(width = dotWidth, height = 6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                            .copy(alpha = 0.45f)
                                    }
                                )
                        )
                    }
                }
            }
            Button(
                onClick = { controller.hangup() },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CallRed,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .padding(top = 14.dp)
                    .size(buttonSizes.hangupButtonDp.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
            ) {
                Icon(
                    Icons.Filled.CallEnd,
                    contentDescription = stringResource(R.string.call_hangup),
                    modifier = Modifier.size(buttonSizes.hangupIconDp.dp)
                )
            }
        }
    }
}

/**
 * One function button of the in-call paged strip (§78.2): the
 * round button, its icon, and a text label underneath — the label
 * is the point of the redesign (an unlabeled icon row is how the
 * share button got lost, §78.1). [active] paints the button in
 * the primary colour (screen share while sharing).
 */
@Composable
private fun CallFunctionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    sizeDp: Int,
    iconDp: Int,
    labelColor: Color,
    slotWidthDp: Int,
    active: Boolean = false,
    contentDescription: String = label,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(slotWidthDp.dp)
    ) {
        FilledIconButton(
            onClick = onClick,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                contentColor = if (active) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            ),
            modifier = Modifier.size(sizeDp.dp)
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(iconDp.dp)
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

/**
 * §79: the sharer waits here while the viewer's side answers the
 * share invite automatically. A plain waiting page with a cancel
 * — no call chrome, because this is not a call.
 */
@Composable
private fun ShareConnectingPage(
    app: TuxunChatApp,
    peer: com.tuxunchat.android.data.Profile?
) {
    val controller = app.callController
    // §109: this page is drawn by CallHost OVER the chat route
    // (MainActivity §18.16) — without an opaque background its
    // avatar / name / waiting text / red hangup button float
    // directly on top of the chat timeline (the hangup button
    // landed exactly on the share card's Refuse button, 5457).
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(88.dp))
            PeerHeader(peer, peer?.id ?: "", app, avatarSize = 96)
            Spacer(Modifier.height(24.dp))
            Text(
                // §109: the sharer is not waiting for frames — it
                // waits for the viewer's auto-answer, so it gets
                // its own wording (share_view_waiting stays on the
                // viewer's page, where frames really are awaited).
                stringResource(R.string.share_connecting_waiting),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Button(
            onClick = { controller.hangup() },
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = CallRed,
                contentColor = Color.White
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 48.dp)
                .size(72.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
        ) {
            Icon(
                Icons.Filled.CallEnd,
                contentDescription = stringResource(R.string.common_cancel),
                modifier = Modifier.size(32.dp)
            )
        }
    }
}

/**
 * §79: the sharer's page during a share session — who the screen
 * is going to, how long it has run, the paused note while a
 * payment app is in front, and the stop button. Leaving the app
 * keeps sharing (the foreground service carries it); this page is
 * a door back, not the share itself.
 */
@Composable
private fun ShareHostPage(
    app: TuxunChatApp,
    state: CallState.InCall,
    peer: com.tuxunchat.android.data.Profile?
) {
    val controller = app.callController
    val sharePaused by controller.screenSharePaused.collectAsState()
    var elapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.startedMs) {
        while (true) {
            elapsedSec = (System.currentTimeMillis() - state.startedMs) / 1000
            kotlinx.coroutines.delay(500)
        }
    }
    // The renderers still attach: the screen track's preview sink
    // hangs off the local renderer, and detaching on exit must
    // pair with the §77 identity-checked detach.
    val localRenderer = remember {
        SurfaceViewRenderer(app.applicationContext)
    }
    val remoteRenderer = remember {
        SurfaceViewRenderer(app.applicationContext)
    }
    DisposableEffect(localRenderer, remoteRenderer) {
        controller.attachSurfaces(localRenderer, remoteRenderer)
        onDispose {
            controller.detachSurfaces(localRenderer, remoteRenderer)
        }
    }
    // §109: opaque background, same reason as
    // ShareConnectingPage — the page is a CallHost overlay over
    // the chat route, and a transparent root lets its avatar /
    // name / timer bleed onto the timeline underneath.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(88.dp))
            PeerHeader(peer, state.peerId, app, avatarSize = 96)
            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(
                    R.string.share_host_title,
                    // §117.1: the host title shows my remark for the
                    // peer, like the call screens' PeerHeader.
                    peer?.let { app.displayName(it) }
                        ?: stringResource(R.string.chat_peer_fallback)
                ),
                style = MaterialTheme.typography.titleMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                formatCallDuration(elapsedSec),
                style = MaterialTheme.typography.titleLarge
            )
            if (sharePaused) {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.share_paused_chip),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        Button(
            onClick = { controller.hangup() },
            colors = ButtonDefaults.buttonColors(
                containerColor = CallRed,
                contentColor = Color.White
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 48.dp)
        ) {
            Text(stringResource(R.string.share_host_stop))
        }
    }
}

/**
 * §79: the viewer's page during a share session — the peer's
 * screen full-bleed, a small title, and the end-watching button.
 * No call controls: there is no call.
 */
@Composable
private fun ShareViewPage(
    app: TuxunChatApp,
    state: CallState.InCall,
    peer: com.tuxunchat.android.data.Profile?
) {
    val controller = app.callController
    val remoteSharing by controller.remoteSharing.collectAsState()
    val localRenderer = remember {
        SurfaceViewRenderer(app.applicationContext)
    }
    val remoteRenderer = remember {
        SurfaceViewRenderer(app.applicationContext)
    }
    DisposableEffect(localRenderer, remoteRenderer) {
        controller.attachSurfaces(localRenderer, remoteRenderer)
        onDispose {
            controller.detachSurfaces(localRenderer, remoteRenderer)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { remoteRenderer },
            modifier = Modifier.fillMaxSize()
        )
        if (!remoteSharing) {
            Text(
                stringResource(R.string.share_view_waiting),
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
        }
        Text(
            stringResource(
                R.string.share_view_title,
                // §117.1: same remark-resolved title as the host side.
                peer?.let { app.displayName(it) }
                    ?: stringResource(R.string.chat_peer_fallback)
            ),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 32.dp)
        )
        Button(
            onClick = { controller.hangup() },
            colors = ButtonDefaults.buttonColors(
                containerColor = CallRed,
                contentColor = Color.White
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 40.dp)
        ) {
            Text(stringResource(R.string.share_view_end))
        }
    }
}

/**
 * Ringing + vibration for as long as the incoming page is composed.
 * Everything is best-effort (runCatching): no ringtone or vibrator
 * must never crash the call flow.
 */
@Composable
private fun RingAndVibrateEffect(ringtoneRaw: String?) {
    val context = LocalContext.current
    DisposableEffect(ringtoneRaw) {
        var ringtone: Ringtone? = null
        runCatching {
            val vibrator =
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            vibrator?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400), 0)
            )
        }
        runCatching {
            // §38.4: the stored custom choice wins only while it
            // still resolves; resolveCallRingtoneUri already falls
            // back to the system default URI, and a null Ringtone
            // retries once against that default — a deleted file
            // must never turn an incoming call silent.
            val uri = com.tuxunchat.android.util.resolveCallRingtoneUri(context, ringtoneRaw)
            ringtone = RingtoneManager.getRingtone(context, uri)
                ?: RingtoneManager.getRingtone(
                    context,
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                )
            ringtone?.isLooping = true
            ringtone?.play()
        }
        onDispose {
            runCatching {
                (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
                    ?.cancel()
            }
            runCatching { ringtone?.stop() }
        }
    }
}

private fun formatCallDuration(totalSec: Long): String {
    val minutes = totalSec / 60
    val seconds = totalSec % 60
    return "%02d:%02d".format(minutes, seconds)
}
