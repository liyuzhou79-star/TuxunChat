package com.tuxunchat.android.ui.chats

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.ChatLogic
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * The screenshot-blocked temporary conversation (§59.17).
 *
 * Rules of the room, enforced here and stated on its first card:
 * screenshot protection while the room is on screen (no
 * screenshots, no recents preview), everything expires 30 days after the room
 * opened (server cleanup + the local store hides expired rooms),
 * and the other side's images cannot be saved to the gallery
 * unless that side switches "allow save" on in this room.
 * The composer is deliberately the small set (text + images):
 * the room is for things that must not be kept, not a second
 * full chat.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TempChatScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    roomId: String,
    onOpenImage: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    // Screenshot protection for exactly the room's lifetime on
    // screen — held through SecureWindowFlag (§60 F3):
    // MainActivity is the window flag's only writer, so leaving
    // the room can never clear the user's own "hide in recents"
    // protection by accident.
    DisposableEffect(Unit) {
        com.tuxunchat.android.util.SecureWindowFlag.acquire("temp-room")
        onDispose {
            com.tuxunchat.android.util.SecureWindowFlag.release("temp-room")
        }
    }

    val rooms by app.tempConvs.rooms.collectAsState()
    var roomLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(roomId) {
        app.tempConvs.refresh()
        roomLoaded = true
    }
    val room = rooms.firstOrNull { it.id == roomId }
    val peerId = room?.peerId(myProfile.id)

    var peer by remember { mutableStateOf<Profile?>(null) }
    var peerKey by remember { mutableStateOf<ByteArray?>(null) }
    val remarks by app.remarks.remarks.collectAsState()
    val peerDisplay = remember(peer, remarks) { peer?.let { app.displayProfile(it) } }
    LaunchedEffect(peerId) {
        val pid = peerId ?: return@LaunchedEffect
        val outcome = app.friends.profileById(pid)
        if (outcome is RepoOutcome.Ok) peer = outcome.value
        peerKey = app.chat.peerPublicKey(pid)
    }

    val allMessages by app.chatStore.messages.collectAsState()
    val messages = remember(allMessages, roomId) {
        allMessages.filter { it.tempId == roomId }
            .sortedWith(compareBy<com.tuxunchat.android.data.LocalMessage> { it.createdMs }.thenBy { it.id })
    }

    // §62 F1: the room stamps its own rows read while it is on
    // screen — on entry and whenever a new room row lands. (The
    // ordinary conversation's markRead deliberately never touches
    // room rows, so without this the peer would never see a room
    // message as read, and the rows would sit "unread" forever.)
    val unreadRoomRows = messages.count {
        it.recipientId == myProfile.id && it.readAt == null &&
            !it.id.startsWith(com.tuxunchat.android.data.LocalChatStore.LOCAL_ID_PREFIX)
    }
    LaunchedEffect(roomId, peerId, unreadRoomRows) {
        val pid = peerId ?: return@LaunchedEffect
        if (unreadRoomRows > 0) {
            runCatching { app.chat.markTempRoomRead(roomId, pid) }
        }
    }

    var input by remember { mutableStateOf(TextFieldValue("")) }
    val sendFailedText = stringResource(R.string.chat_send_failed_snack)

    fun sendText() {
        val text = input.text.trim()
        if (com.tuxunchat.android.util.TextLimits.isEffectivelyBlank(text)) return
        val pid = peerId ?: return
        input = TextFieldValue("")
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.chat.sendText(pid, text, tempId = roomId)) {
                snackbar.showSnackbar(sendFailedText)
            }
        }
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val pid = peerId
        if (uri != null && pid != null) {
            scope.launch {
                val bytes = ImageShrink.readAndShrink(context, uri)
                if (bytes != null) {
                    app.chat.sendImage(pid, bytes, roomTempId = roomId)
                } else {
                    snackbar.showSnackbar(sendFailedText)
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            peerDisplay?.shownName
                                ?: stringResource(R.string.temp_title),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                stringResource(R.string.temp_title),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (room != null && peerId != null) {
                Surface(tonalElevation = 2.dp) {
                    Column(modifier = Modifier.imePadding()) {
                        // The sender-side save permission (§59.17).
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 2.dp)
                        ) {
                            Text(
                                stringResource(R.string.temp_allow_save),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = room.myAllowSave(myProfile.id),
                                onCheckedChange = { on ->
                                    app.haptics.perform(HapticLevel.L2)
                                    scope.launch {
                                        app.tempConvs.setMyAllowSave(room, on)
                                    }
                                }
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            IconButton(
                                onClick = {
                                    com.tuxunchat.android.util.SafeLaunch.launch(
                                        pickImage,
                                        PickVisualMediaRequest(
                                            ActivityResultContracts
                                                .PickVisualMedia.ImageOnly
                                        )
                                    )
                                }
                            ) {
                                Icon(
                                    Icons.Filled.PhotoLibrary,
                                    contentDescription = stringResource(
                                        R.string.chat_attach_album
                                    )
                                )
                            }
                            TextField(
                                value = input,
                                onValueChange = { input = it },
                                placeholder = {
                                    Text(stringResource(R.string.chat_input_hint))
                                },
                                shape = RoundedCornerShape(24.dp),
                                colors = TextFieldDefaults.colors(
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                    disabledIndicatorColor = Color.Transparent
                                ),
                                maxLines = 5,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(4.dp))
                            androidx.compose.material3.Button(
                                onClick = { sendText() },
                                enabled = !com.tuxunchat.android.util.TextLimits
                                    .isEffectivelyBlank(input.text),
                                contentPadding = androidx.compose.foundation.layout
                                    .PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                                modifier = Modifier.height(40.dp)
                            ) {
                                Text(stringResource(R.string.chat_send))
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                !roomLoaded -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                room == null -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.temp_expired),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> {
                    val timeLabels =
                        com.tuxunchat.android.ui.common.rememberTimeLabels()
                    val timeline = remember(messages, timeLabels) {
                        ChatLogic.buildTimeline(
                            messages, ZoneId.systemDefault(),
                            System.currentTimeMillis(),
                            timeLabels
                        )
                    }
                    LazyColumn(
                        reverseLayout = true,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(timeline.asReversed(), key = { it.key }) { item ->
                            when (item) {
                                is ChatLogic.TimelineItem.Separator -> Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme
                                            .surfaceContainerHighest
                                    ) {
                                        Text(
                                            item.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                            modifier = Modifier.padding(
                                                horizontal = 10.dp, vertical = 4.dp
                                            )
                                        )
                                    }
                                }
                                is ChatLogic.TimelineItem.Entry -> MessageBubble(
                                    app = app,
                                    message = item.message,
                                    mine = item.message.isMine(myProfile.id),
                                    peer = peerDisplay,
                                    peerKey = peerKey,
                                    fresh = false,
                                    myName = myProfile.shownName,
                                    myId = myProfile.id,
                                    self = myProfile,
                                    onRetry = {},
                                    onDelete = {
                                        scope.launch {
                                            app.chatStore.deleteLocal(item.message.id)
                                        }
                                    },
                                    onOpenImage = onOpenImage,
                                    tempRoom = true,
                                    imageSaveAllowed = if (
                                        item.message.isMine(myProfile.id)
                                    ) {
                                        true
                                    } else {
                                        room.peerAllowsSave(myProfile.id)
                                    }
                                )
                            }
                        }
                        // The rules card rides at the timeline's
                        // start (the oldest end in reverse layout =
                        // last item) — the room's first notice.
                        item(key = "temp-rules") {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Filled.Lock,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            stringResource(R.string.temp_title),
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                    }
                                    Text(
                                        stringResource(
                                            R.string.temp_rules,
                                            room.expiresAt?.take(10).orEmpty()
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
