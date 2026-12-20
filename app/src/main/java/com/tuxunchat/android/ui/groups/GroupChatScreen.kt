package com.tuxunchat.android.ui.groups

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.HowToVote
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Backend
import com.tuxunchat.android.data.GroupLogic
import com.tuxunchat.android.data.GroupRow
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.data.GroupsOutcome
import com.tuxunchat.android.data.LocalGroupMessage
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.chats.ChatInputBar
import com.tuxunchat.android.ui.chats.ImageViewerState
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId

/**
 * Group conversation (design card §10): the §3 skeleton with sender
 * names on other people's bubbles, group-key secretbox encryption,
 * and no per-person read receipts — sent is the final state shown.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GroupChatScreen(
    app: TuxunChatApp,
    myProfile: Profile,
    groupId: String,
    onOpenManage: () -> Unit,
    onOpenEncryptionInfo: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenForward: () -> Unit,
    onOpenCardProfile: (String) -> Unit,
    onBack: () -> Unit,
    // §112.1: tapping a merged-forward card opens its record detail.
    onOpenMergedRecord: () -> Unit = {},
    // §76.6: the map picker (send) and map viewer (tap a bubble).
    onOpenLocationPicker: () -> Unit = {},
    onOpenLocationView: () -> Unit = {},
    // §86.2/§86.4: the packet send page (attach tile), the packet
    // detail page (claim sheet link) and the wallet (tap a card).
    onOpenPacketSend: (String, Int) -> Unit = { _, _ -> },
    onOpenPacketDetail: (String) -> Unit = {},
    // §121.9: the collection create page (attach tile) and the
    // collection detail page (tap a card).
    onOpenCollectionCreate: (String, Int) -> Unit = { _, _ -> },
    onOpenCollectionDetail: (String) -> Unit = {},
    onOpenWallet: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var group by remember { mutableStateOf<GroupRow?>(null) }
    var memberCount by remember { mutableIntStateOf(0) }
    var iAmMember by remember { mutableStateOf<Boolean?>(null) }
    var senderProfiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var headerLoaded by remember { mutableStateOf(false) }
    var hasKey by remember { mutableStateOf(false) }
    var members by remember {
        mutableStateOf<List<com.tuxunchat.android.data.GroupMemberRow>>(emptyList())
    }
    // §172.3: bot member ids for the name-row marker, fed by
    // loadMembers through txbot_group_bots. Empty pre-v32.
    val botMemberIdsByGroup by app.groups.botMemberIds.collectAsState()
    val botMemberIds = botMemberIdsByGroup[groupId] ?: emptySet()

    val allMessages by app.groupStore.messages.collectAsState()
    // §74.7: own-bubble colour, collected once by the host like
    // the 1:1 side and handed to each bubble.
    val bubbleColorId by app.settings.ownBubbleColor.collectAsState(
        initial = com.tuxunchat.android.util.OwnBubbleColors.THEME_ID
    )
    val ownBubblePaint =
        com.tuxunchat.android.util.rememberOwnBubblePaint(bubbleColorId)
    // §29.2: pending jump from the group history pages, if aimed here.
    val jumpTarget by com.tuxunchat.android.data.ChatJumpBus.pending.collectAsState()
    val storeLoaded by app.groupStore.loaded.collectAsState()
    val messages = remember(allMessages, groupId) {
        allMessages.filter { it.groupId == groupId }
            .sortedWith(compareBy<LocalGroupMessage> { it.createdMs }.thenBy { it.id })
    }

    // §110: message pinning — the bar lives in this host, not in
    // the list: the announcement banner floats over the list top
    // in the outer Box and would cover a bar drawn inside it.
    // Jumps go through the existing jumpMessageId channel.
    val pinConvKey = com.tuxunchat.android.data.DraftLogic.groupKey(groupId)
    val pins by app.pinnedMessages.pins.collectAsState()
    val convPins = pins[pinConvKey] ?: emptyList()
    var pinJumpId by remember { mutableStateOf<String?>(null) }
    var showPinList by remember { mutableStateOf(false) }
    // §110: a recalled pin unpins itself (the only prune path).
    LaunchedEffect(messages) {
        val recalled = messages.filter { it.isRecalled }.map { it.id }.toSet()
        if (recalled.isNotEmpty()) {
            app.pinnedMessages.prune(pinConvKey, recalled)
        }
    }
    // §110: the sheet closes itself once its last pin is gone.
    LaunchedEffect(convPins.isEmpty()) {
        if (convPins.isEmpty()) showPinList = false
    }

    // Sender names honour my local remarks (§13.2).
    val remarks by app.remarks.remarks.collectAsState()
    val senderDisplay = remember(senderProfiles, remarks) {
        senderProfiles.mapValues { (_, profile) -> app.displayProfile(profile) }
    }
    val memberFallback = stringResource(com.tuxunchat.android.R.string.group_member_fallback)
    // §28.7: a missing GROUP name falls back to the group word, never
    // to the member word (forwardSourceOf used to label groups with
    // the member fallback).
    val groupFallback = stringResource(com.tuxunchat.android.R.string.main_group_fallback)
    val groupNicknames = remember(members) {
        members.mapNotNull { row ->
            row.nickname.trim().takeIf { it.isNotEmpty() }?.let { row.userId to it }
        }.toMap()
    }
    val myMember = members.firstOrNull { it.userId == myProfile.id }
    fun groupDisplayName(userId: String): String =
        groupNicknames[userId]
            ?: senderProfiles[userId]?.let { app.displayName(it) }
            ?: if (userId == myProfile.id) myProfile.shownName else memberFallback

    // §97.4: the member re-read, shared by the page-open load,
    // the my-membership tick and the mute-expiry timer. A failed
    // refresh keeps the list already on screen (same rule as the
    // mention-picker refresh, §55.3 F5).
    suspend fun refreshMembers() {
        val membersOutcome = app.groups.loadMembers(groupId)
        if (membersOutcome is GroupsOutcome.Ok) {
            val loadedMembers = membersOutcome.value
            members = loadedMembers
            memberCount = loadedMembers.size
            iAmMember = loadedMembers.any { it.userId == myProfile.id }
            val loaded = app.friends.loadProfiles(loadedMembers.map { it.userId })
            if (loaded is RepoOutcome.Ok) senderProfiles = loaded.value
        }
    }

    LaunchedEffect(groupId) {
        group = app.groups.groupById(groupId)
        refreshMembers()
        if (group == null) {
            val refreshed = app.groups.refreshMyGroups()
            if (refreshed is GroupsOutcome.Ok) group = app.groups.groupById(groupId)
        }
        headerLoaded = true
        app.groups.openGroup(groupId)
        hasKey = app.groups.hasAnyKey(groupId)
    }
    // §84.6: a background heal that failed while this page opened
    // the group says so once (step + server code ride along in the
    // message); consumeHealFailure keeps it from popping twice.
    val healFailure by app.groups.healFailure.collectAsState()
    LaunchedEffect(healFailure) {
        val message = healFailure ?: return@LaunchedEffect
        app.groups.consumeHealFailure()
        snackbar.showSnackbar(message)
    }
    // §97.4: my member row changed server-side (muted / unmuted /
    // role) — re-read the members so the muted input bar flips
    // without re-entering the page.
    val myMembershipChanged by app.groups.myMembershipChanged.collectAsState()
    LaunchedEffect(myMembershipChanged) {
        if (myMembershipChanged == 0L) return@LaunchedEffect
        refreshMembers()
    }
    // §168 P0: the group row itself (owner, name, all-muted)
    // follows the repository cache — an ownership transfer
    // landing while this page is open must move the owner
    // surfaces here too, not only on re-entry.
    val groupsFlow by app.groups.myGroups.collectAsState()
    LaunchedEffect(groupsFlow) {
        val fresh = groupsFlow.firstOrNull { it.id == groupId }
        if (fresh != null) group = fresh
    }
    // §97.4: my mute deadline passing re-reads once more — the
    // timer only triggers the re-read; the mute state itself
    // always comes from the server row.
    val myMutedUntilMs =
        com.tuxunchat.android.data.GroupMuteLogic.parseMutedUntilMs(myMember?.mutedUntil)
    LaunchedEffect(myMutedUntilMs) {
        val until = myMutedUntilMs ?: return@LaunchedEffect
        if (com.tuxunchat.android.data.GroupMuteLogic.isIndefinite(until)) return@LaunchedEffect
        val waitMs = until - System.currentTimeMillis()
        if (waitMs <= 0L) return@LaunchedEffect
        kotlinx.coroutines.delay(waitMs)
        refreshMembers()
    }
    DisposableEffect(groupId) {
        onDispose {
            app.groups.closeGroup()
            app.voicePlayer.stop()
        }
    }
    // Anything arriving while this page is open counts as read.
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            app.groupStore.markRead(groupId)
            hasKey = app.groups.hasAnyKey(groupId)
        }
    }

    // ---- sending ----
    var input by remember { mutableStateOf(TextFieldValue("")) }
    var attachOpen by remember { mutableStateOf(false) }
    var emojiOpen by remember { mutableStateOf(false) }

    // ---- §113 message editing: the row being edited (null = not
    // editing), the input's content from before edit mode (so
    // cancelling restores the draft exactly), and the bar label
    // (the target's display text at entry time).
    var editingTarget by remember { mutableStateOf<LocalGroupMessage?>(null) }
    var editDraftBefore by remember { mutableStateOf("") }
    var editingLabel by remember { mutableStateOf<String?>(null) }
    var quoteTarget by remember {
        mutableStateOf<com.tuxunchat.android.data.QuoteData?>(null)
    }
    var pendingMentions by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var mentionPickerOpen by remember { mutableStateOf(false) }
    var cardPickerOpen by remember { mutableStateOf(false) }

    // ---- draft (§13.4): restore once, debounce-save, clear on send ----
    val draftKey = remember(groupId) {
        com.tuxunchat.android.data.DraftLogic.groupKey(groupId)
    }
    val draftsLoaded by app.drafts.loaded.collectAsState()
    var draftRestored by remember { mutableStateOf(false) }
    LaunchedEffect(draftsLoaded) {
        if (draftsLoaded && !draftRestored) {
            draftRestored = true
            val saved = app.drafts.draftFor(draftKey)
            if (saved != null && input.text.isEmpty()) {
                input = TextFieldValue(saved, TextRange(saved.length))
            }
        }
    }
    LaunchedEffect(input.text) {
        if (!draftRestored) return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        app.drafts.setDraft(draftKey, input.text)
    }
    DisposableEffect(draftKey) {
        onDispose {
            // Leaving the page keeps whatever is still in the box (§13.4).
            app.drafts.setDraft(draftKey, input.text)
        }
    }

    // ---- §59.18 spoiler typing (mirror of the 1:1 page) ----
    var spoilerOn by remember { mutableStateOf(false) }
    var spoilerSegs by remember { mutableStateOf<List<IntRange>>(emptyList()) }
    var spoilerFrom by remember { mutableStateOf<Int?>(null) }

    fun toggleSpoiler() {
        app.haptics.perform(HapticLevel.L1)
        if (spoilerOn) {
            val from = spoilerFrom
            if (from != null && input.text.length > from) {
                spoilerSegs = spoilerSegs + listOf(from until input.text.length)
            }
            spoilerFrom = null
            spoilerOn = false
        } else {
            spoilerFrom = input.text.length
            spoilerOn = true
        }
    }

    fun currentSpoilerRanges(): List<IntRange> {
        val len = input.text.length
        val open = if (spoilerOn) {
            spoilerFrom?.let { from ->
                if (len > from) listOf(from until len) else emptyList()
            } ?: emptyList()
        } else {
            emptyList()
        }
        return (spoilerSegs + open)
            .map { it.first.coerceAtLeast(0)..it.last.coerceAtMost(len - 1) }
            .filter { it.first <= it.last && len > 0 }
    }

    @Composable
    fun styledInput(): TextFieldValue {
        val ranges = currentSpoilerRanges()
        if (ranges.isEmpty()) return input
        val styled = androidx.compose.ui.text.buildAnnotatedString {
            append(input.text)
            for (range in ranges) {
                addStyle(
                    androidx.compose.ui.text.SpanStyle(
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    ),
                    range.first, (range.last + 1).coerceAtMost(input.text.length)
                )
            }
        }
        return input.copy(annotatedString = styled)
    }

    // ---- §59.16 group burn timer ----
    var burnSheetOpen by remember { mutableStateOf(false) }
    var burnSecs by remember { mutableStateOf(0) }
    LaunchedEffect(groupId) {
        app.groups.sweepGroupBurns()
    }
    LaunchedEffect(group?.burnSeconds) {
        burnSecs = group?.burnSeconds ?: 0
    }

    // ---- §59.4 @所有人 (owner/admins; the picker row sets both) ----
    var mentionAllArmed by remember { mutableStateOf(false) }
    var mentionAllLabel by remember { mutableStateOf("") }
    val myMemberRow = members.firstOrNull { it.userId == myProfile.id }
    val canMentionAll = myMemberRow?.isOwner == true ||
        myMemberRow?.role == com.tuxunchat.android.data.GroupMemberRow.ROLE_ADMIN

    // ---- §59.10 reminders ----
    var remindTarget by remember { mutableStateOf<LocalGroupMessage?>(null) }
    // §55.3 F5: the mention picker's member list refreshes every
    // time it opens — someone who joined while this page stayed
    // open must be pickable, someone who left must not be listed.
    // A failed refresh keeps the list already on screen.
    LaunchedEffect(mentionPickerOpen) {
        if (!mentionPickerOpen) return@LaunchedEffect
        val membersOutcome = app.groups.loadMembers(groupId)
        if (membersOutcome is GroupsOutcome.Ok) {
            val loadedMembers = membersOutcome.value
            members = loadedMembers
            memberCount = loadedMembers.size
            iAmMember = loadedMembers.any { it.userId == myProfile.id }
            val loaded = app.friends.loadProfiles(loadedMembers.map { it.userId })
            if (loaded is RepoOutcome.Ok) senderProfiles = loaded.value
        }
    }

    val sendFailedText = stringResource(com.tuxunchat.android.R.string.group_send_failed)
    // §72 F8: the burn sheet reports its own failure, not the
    // message-send one.
    val burnSetFailedText =
        stringResource(com.tuxunchat.android.R.string.group_burn_set_failed)
    // §74.3: a failed group recall speaks up too.
    val recallFailedText =
        stringResource(com.tuxunchat.android.R.string.group_recall_failed)
    val tooLongText = stringResource(
        com.tuxunchat.android.R.string.input_too_long,
        com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
    )
    // §113: the edit expired while the user was typing it.
    val editExpiredText = stringResource(com.tuxunchat.android.R.string.chat_edit_expired)
    val favAddedText = stringResource(com.tuxunchat.android.R.string.chat_fav_added)
    val favDuplicateText = stringResource(com.tuxunchat.android.R.string.chat_fav_duplicate)
    val favFailedText = stringResource(com.tuxunchat.android.R.string.chat_fav_failed)
    val deletedLocalText = stringResource(com.tuxunchat.android.R.string.group_deleted_local)
    val quoteMissingText = stringResource(com.tuxunchat.android.R.string.group_quote_missing)
    val stickerAddedText = stringResource(com.tuxunchat.android.R.string.chat_sticker_added)
    val favMultiAllText = stringResource(com.tuxunchat.android.R.string.chat_fav_multi_all)
    val favMultiNoneText = stringResource(com.tuxunchat.android.R.string.chat_fav_multi_none)
    val favMultiPartialText = stringResource(com.tuxunchat.android.R.string.chat_fav_multi_partial)
    val locationFailedText = stringResource(com.tuxunchat.android.R.string.chat_location_failed)
    val cameraDeniedText = stringResource(com.tuxunchat.android.R.string.chat_camera_denied)
    val openFailedText = stringResource(com.tuxunchat.android.R.string.ext_open_failed)
    val tooShortText = stringResource(com.tuxunchat.android.R.string.group_voice_too_short)

    fun reportSendFailure() {
        app.haptics.perform(HapticLevel.L4)
        scope.launch { snackbar.showSnackbar(sendFailedText) }
    }

    // ---- §113 message editing ----
    // The folded edit map (target id -> replacement text) and the
    // edit rows' own ids. Declared HERE, before sendText /
    // forwardSourceOf / favoriteOne — Kotlin local functions must
    // be declared before anything that references them, and a
    // delegated `var ... by remember` cannot be forward-referenced
    // from an earlier local fun (CI round 1: "Unresolved reference
    // 'editMap'" at the forward/favorite sites). The LaunchedEffect
    // that fills the map stays below with the poll/chain effect.
    var editMap by remember {
        mutableStateOf<Map<String, com.tuxunchat.android.data.MessageEditLogic.EditedBody>>(emptyMap())
    }
    var editRowIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    /**
     * Enters edit mode for [message]: the input is filled with the
     * message's current display text (the folded edit, when one
     * exists), the quote is dropped (edit and quote are mutually
     * exclusive), and the panels close. The pre-edit draft is kept
     * so cancelling restores it exactly.
     */
    fun startEdit(message: LocalGroupMessage) {
        val current = editMap[message.id]?.body
            ?: app.groups.decryptEnvelope(message)?.body
            ?: return
        editDraftBefore = input.text
        editingTarget = message
        editingLabel = current
        quoteTarget = null
        attachOpen = false
        emojiOpen = false
        input = TextFieldValue(current, TextRange(current.length))
    }

    /** Leaves edit mode and restores the draft from before it. */
    fun cancelEdit() {
        input = TextFieldValue(editDraftBefore)
        editingTarget = null
        editingLabel = null
    }

    /**
     * §116: fills the input with a recalled message's snapshot so
     * it can be edited and resent. This is NOT edit mode — no
     * editingTarget, no "editing" bar, the send key sends a brand
     * new message through the normal path. If an edit is in
     * progress it is cancelled first (its pre-edit draft comes
     * back, then the snapshot replaces the input) so the two
     * states never stack. A snapshot that is gone (or was never
     * captured, for example a recall from before this version)
     * does nothing. Declared here, next to startEdit — Kotlin
     * local functions must be declared before anything that
     * references them.
     */
    fun reeditMessage(message: LocalGroupMessage) {
        val text = app.recalledTexts.texts.value[message.id]
            ?.takeIf { it.isNotBlank() } ?: return
        if (editingTarget != null) cancelEdit()
        attachOpen = false
        emojiOpen = false
        input = TextFieldValue(text, TextRange(text.length))
        app.haptics.perform(HapticLevel.L1)
    }

    /**
     * Sends the edited text for [target]. Blank edits do nothing;
     * over-limit edits refuse with the same snackbar as a new
     * message and stay in edit mode. The 5-minute window is
     * re-checked at send time — typing past it expires the edit,
     * restores the draft and says so. No failure dialog: a failed
     * edit row is excluded by the fold, so the original text
     * comes back honestly.
     */
    fun confirmEdit(target: LocalGroupMessage) {
        val text = input.text.trim()
        if (com.tuxunchat.android.util.TextLimits.isEffectivelyBlank(text)) return
        if (com.tuxunchat.android.util.TextLimits.overLimit(
                text, com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
            )
        ) {
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(tooLongText) }
            return
        }
        val stillEditable = com.tuxunchat.android.data.MessageEditLogic.canEdit(
            true,
            target.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
            app.groups.decryptEnvelope(target),
            target.createdMs,
            target.recalledAt,
            target.burnSeconds,
            false,
            target.pending,
            target.failed,
            System.currentTimeMillis()
        )
        if (!stillEditable) {
            input = TextFieldValue(editDraftBefore)
            editingTarget = null
            editingLabel = null
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(editExpiredText) }
            return
        }
        input = TextFieldValue("")
        app.drafts.setDraft(draftKey, "")
        attachOpen = false
        emojiOpen = false
        editingTarget = null
        editingLabel = null
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            app.groups.sendGroupMsgEdit(groupId, target.id, text)
        }
    }

    fun sendText() {
        // §113: in edit mode the send button confirms the edit
        // instead of sending a new message.
        if (editingTarget != null) {
            confirmEdit(editingTarget!!)
            return
        }
        val text = input.text.trim()
        // §55.3 F7: zero-width-only text is blank too.
        if (com.tuxunchat.android.util.TextLimits.isEffectivelyBlank(text)) return
        // §55.3 F6: over the cap the send is refused with plain
        // words; the text and its draft stay exactly as they are.
        if (com.tuxunchat.android.util.TextLimits.overLimit(
                text, com.tuxunchat.android.util.TextLimits.MESSAGE_MAX
            )
        ) {
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(tooLongText) }
            return
        }
        // §59.18: snapshot the spoiler ranges before the box
        // clears, re-based onto the trimmed text being sent.
        // §72 F1: this snapshot must run BEFORE the input is
        // cleared — the group page used to clear first and
        // snapshot after, so the ranges were computed against an
        // empty string and every group spoiler went out
        // uncovered. Same order as the one-to-one page.
        val spoilerRanges = com.tuxunchat.android.util.SpoilerRanges
            .shiftForTrimmedText(input.text, currentSpoilerRanges())
        spoilerSegs = emptyList()
        spoilerFrom = null
        spoilerOn = false
        input = TextFieldValue("")
        app.drafts.setDraft(draftKey, "")
        attachOpen = false
        emojiOpen = false
        // §55.3 F3: a quote whose target was recalled after being
        // picked is dropped here, not re-published.
        val quote = com.tuxunchat.android.data.TextEnvelope.liveQuote(
            quoteTarget,
            quoteTarget?.let { q ->
                messages.any { it.id == q.messageId && it.isRecalled }
            } ?: false
        )
        quoteTarget = null
        // §55.3 F4: pending mentions are keyed by userId (display
        // names can collide); an entry survives only while its
        // "@name" text is still in the message.
        val mentionIds = pendingMentions
            .filterValues { name -> text.contains("@$name") }
            .keys.toList()
        pendingMentions = emptyMap()
        // §59.4: @所有人 survives only while its label text is
        // still in the message (same delete-voids rule as @name).
        val mentionAll = mentionAllArmed && mentionAllLabel.isNotEmpty() &&
            text.contains(mentionAllLabel)
        mentionAllArmed = false
        mentionAllLabel = ""
        app.haptics.perform(HapticLevel.L2)
        scope.launch {
            if (!app.groups.sendText(
                    groupId, text, quote = quote, mentions = mentionIds,
                    mentionAll = mentionAll, spoilerRanges = spoilerRanges
                )
            ) {
                // §173.4: group twin — no key, nothing queued,
                // restore the text unless new typing replaced it.
                if (app.groups.lastSendFailureKind ==
                    com.tuxunchat.android.data.SendFailureKind.KEY &&
                    input.text.isEmpty()
                ) {
                    input = TextFieldValue(
                        text,
                        selection = androidx.compose.ui.text.TextRange(text.length)
                    )
                    app.drafts.setDraft(draftKey, text)
                    if (quoteTarget == null) quoteTarget = quote
                }
                reportSendFailure()
            }
        }
    }

    // ---- quote / forward / favorite (§12) ----

    fun senderNameOf(message: LocalGroupMessage): String =
        groupDisplayName(message.senderId)

    fun forwardSourceOf(message: LocalGroupMessage) =
        com.tuxunchat.android.data.ForwardSource.Group(
            message = message,
            groupId = groupId,
            groupName = group?.displayName ?: groupFallback,
            senderName = senderNameOf(message),
            // §113: forwarding takes the edited text.
            editedBody = editMap[message.id]?.body
        )

    fun forwardMessage(message: LocalGroupMessage) {
        val source = forwardSourceOf(message)
        com.tuxunchat.android.data.ForwardBus.source = source
        com.tuxunchat.android.data.ForwardBus.sources = listOf(source)
        app.haptics.perform(HapticLevel.L1)
        onOpenForward()
    }

    suspend fun favoriteOne(
        message: LocalGroupMessage
    ): com.tuxunchat.android.ui.chats.FavOutcome {
        if (message.isVideo()) {
            return com.tuxunchat.android.ui.chats.FavOutcome.SKIPPED
        }
        // §126.2: a burning row must never be favorited — the
        // favorites copy would outlive the burn.
        if (com.tuxunchat.android.data.BurnGates.isBurnRow(message.burnSeconds)) {
            return com.tuxunchat.android.ui.chats.FavOutcome.SKIPPED
        }
        val favId = java.util.UUID.randomUUID().toString()
        val base = com.tuxunchat.android.data.FavoriteEntry(
            id = favId,
            kind = com.tuxunchat.android.data.FavoriteEntry.KIND_TEXT,
            sourceKind = com.tuxunchat.android.data.FavoriteEntry.SOURCE_GROUP,
            sourceId = groupId,
            sourceName = group?.displayName ?: com.tuxunchat.android.util.Str.get(R.string.group_title_default),
            senderName = senderNameOf(message),
            originalMessageId = message.id,
            originalCreatedMs = message.createdMs,
            savedMs = System.currentTimeMillis()
        )
        val prepared: Pair<com.tuxunchat.android.data.FavoriteEntry, ByteArray?>? =
            when {
                message.isVoice() -> {
                    val bytes = app.groups.voicePlainBytes(message)
                    val duration = app.messageCrypto
                        .parseGroupVoicePayload(message.ciphertext)?.durationSec
                    if (bytes == null || duration == null) {
                        null
                    } else {
                        base.copy(
                            kind = com.tuxunchat.android.data.FavoriteEntry.KIND_VOICE,
                            fileName = "fav-$favId.m4a",
                            durationSec = duration
                        ) to bytes
                    }
                }
                message.isImage() -> {
                    val bytes = app.groups.imagePlainBytes(message)
                    if (bytes == null) {
                        null
                    } else {
                        base.copy(
                            kind = com.tuxunchat.android.data.FavoriteEntry.KIND_IMAGE,
                            fileName = "fav-$favId.jpg"
                        ) to bytes
                    }
                }
                else -> {
                    val decoded = app.groups.decryptEnvelope(message)
                    if (decoded == null ||
                        decoded.isTransfer || decoded.isPacket ||
                        decoded.isCollection || decoded.isMergeForward
                    ) {
                        // §86.1: a packet card is a claim
                        // credential, never a keepsake.
                        // §121.9: a collection card is the same —
                        // it is the payment credential, not a memory.
                        // §112.1: a merged record's media pointers
                        // are sealed under this group's key — the
                        // favorites page could not open them.
                        null
                    } else {
                        // §67 F3: spoiler ranges ride along, as on
                        // the one-to-one favorite path.
                        // §113: a favorite keeps the edited text.
                        base.copy(
                            body = editMap[message.id]?.body ?: decoded.body,
                            spoiler = com.tuxunchat.android.data.TextEnvelope
                                .encodeRangeList(decoded.spoilerRanges)
                        ) to null
                    }
                }
            }
        if (prepared == null) {
            return com.tuxunchat.android.ui.chats.FavOutcome.FAILED
        }
        return if (app.favorites.add(prepared.first, prepared.second)) {
            com.tuxunchat.android.ui.chats.FavOutcome.ADDED
        } else {
            com.tuxunchat.android.ui.chats.FavOutcome.DUPLICATE
        }
    }

    fun favoriteMessage(message: LocalGroupMessage) {
        scope.launch {
            when (favoriteOne(message)) {
                com.tuxunchat.android.ui.chats.FavOutcome.ADDED -> {
                    app.haptics.perform(HapticLevel.L2)
                    snackbar.showSnackbar(favAddedText)
                }
                com.tuxunchat.android.ui.chats.FavOutcome.DUPLICATE ->
                    snackbar.showSnackbar(favDuplicateText)
                else -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar(favFailedText)
                }
            }
        }
    }

    // ---- §59.19 media gates (mirror of the 1:1 page) ----
    var pendingBigSend by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingBigSize by remember { mutableStateOf(0) }
    val mediaBlockedText =
        stringResource(com.tuxunchat.android.R.string.media_blocked_notice)

    /** Quota block first, then the >10 MB warning (§59.19). True = proceed now. */
    fun mediaGate(sizeBytes: Int, proceed: () -> Unit): Boolean {
        if (!app.mediaPolicy.mediaSendAllowed()) {
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(mediaBlockedText) }
            return false
        }
        if (sizeBytes >
            com.tuxunchat.android.data.MediaPolicyRepository.BIG_FILE_BYTES
        ) {
            pendingBigSize = sizeBytes
            pendingBigSend = proceed
            return false
        }
        return true
    }

    fun sendImageBytesDirect(bytes: ByteArray) {
        scope.launch {
            if (!app.groups.sendImage(groupId, bytes)) reportSendFailure()
        }
    }

    fun sendImageBytes(bytes: ByteArray) {
        app.haptics.perform(HapticLevel.L2)
        if (!mediaGate(bytes.size) { sendImageBytesDirect(bytes) }) return
        sendImageBytesDirect(bytes)
    }

    fun sendGroupStickerBytesDirect(bytes: ByteArray) {
        scope.launch {
            if (!app.groups.sendSticker(groupId, bytes)) reportSendFailure()
        }
    }

    fun sendGroupStickerBytes(bytes: ByteArray) {
        // §127.2: stickers are server media too — the quota block
        // gates them like images (never >10 MB, so in practice
        // only the BLOCKED door is added here).
        app.haptics.perform(HapticLevel.L2)
        if (!mediaGate(bytes.size) { sendGroupStickerBytesDirect(bytes) }) return
        sendGroupStickerBytesDirect(bytes)
    }

    val pickGroupSticker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        attachOpen = false
        if (uri != null) {
            scope.launch {
                // §54 F1: same sticker intake as the 1:1 chat —
                // original PNG/GIF/WebP bytes survive (StickerIntake).
                val bytes = com.tuxunchat.android.util.StickerIntake.readAndPrepare(context, uri)
                val name = bytes?.let { app.stickers.add(it) }
                if (name != null) {
                    snackbar.showSnackbar(stickerAddedText)
                }
            }
        }
    }

    // §50 F3: same permission shape as the 1:1 chat — either
    // location permission already held is enough, and only COARSE
    // is ever requested (a location message needs no metre-level
    // fix). This used to ask for COARSE+FINE together.
    // §76.6: group locations also go through the map picker now.
    fun fetchAndSendGroupLocation() {
        com.tuxunchat.android.data.LocationPickBus.set(
            com.tuxunchat.android.data.LocationPickBus.Target.Group(groupId)
        )
        onOpenLocationPicker()
    }

    val groupLocationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            fetchAndSendGroupLocation()
        } else {
            scope.launch { snackbar.showSnackbar(locationFailedText) }
        }
    }

    fun pickGroupLocation() {
        attachOpen = false
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.ACCESS_FINE_LOCATION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            fetchAndSendGroupLocation()
        } else {
            com.tuxunchat.android.util.SafeLaunch.launch(
                groupLocationPermission,
                android.Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
    }

    fun sendVoiceBytesDirect(bytes: ByteArray, durationSec: Int) {
        scope.launch {
            if (!app.groups.sendVoice(groupId, bytes, durationSec)) reportSendFailure()
        }
    }

    fun sendVoiceBytes(bytes: ByteArray, durationSec: Int) {
        // §127.2: voice is server media too — the quota block
        // gates it like images (a 60s clip is ~480 KB, never
        // >10 MB, so in practice only the BLOCKED door is added).
        app.haptics.perform(HapticLevel.L2)
        if (!mediaGate(bytes.size) { sendVoiceBytesDirect(bytes, durationSec) }) return
        sendVoiceBytesDirect(bytes, durationSec)
    }

    // §59.3: send-original toggle (the input bar's checkbox).
    var originalImage by remember { mutableStateOf(false) }

    val pickMedia = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        attachOpen = false
        if (uri != null) {
            scope.launch {
                val bytes = if (originalImage) {
                    // Original bytes, GPS stripped at the byte
                    // level; formats the stripper does not know
                    // fall back to the standard shrink.
                    val raw = kotlinx.coroutines.withContext(
                        kotlinx.coroutines.Dispatchers.IO
                    ) {
                        runCatching {
                            context.contentResolver.openInputStream(uri)?.use {
                                it.readBytes()
                            }
                        }.getOrNull()
                    }
                    when {
                        raw == null -> null
                        com.tuxunchat.android.util.ExifStrip.supported(raw) ->
                            com.tuxunchat.android.util.ExifStrip.strip(raw)
                        else -> ImageShrink.shrinkToJpeg(raw)
                    }
                } else {
                    ImageShrink.readAndShrink(context, uri)
                }
                if (bytes != null) {
                    sendImageBytes(bytes)
                } else {
                    reportSendFailure()
                }
            }
        }
    }

    var captureFile by remember { mutableStateOf<File?>(null) }
    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        attachOpen = false
        val file = captureFile
        if (!ok) {
            // Audit P8: a cancelled capture used to leave its temp
            // file in the cache forever.
            file?.let { runCatching { it.delete() } }
        }
        if (ok && file != null && file.exists()) {
            scope.launch {
                val raw = runCatching { file.readBytes() }.getOrNull()
                val bytes = raw?.let { ImageShrink.shrinkToJpeg(it) }
                if (bytes != null) {
                    sendImageBytes(bytes)
                } else {
                    reportSendFailure()
                }
                runCatching { file.delete() }
            }
        }
    }

    // ---- camera permission gate (§22.3, same shape as 1:1 chat) ----
    var pendingCapture by remember { mutableStateOf<(() -> Unit)?>(null) }
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingCapture
        pendingCapture = null
        if (granted) {
            action?.invoke()
        } else {
            scope.launch { snackbar.showSnackbar(cameraDeniedText) }
        }
    }

    fun withCameraPermission(action: () -> Unit) {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingCapture = action
            com.tuxunchat.android.util.SafeLaunch.launch(
                cameraPermission, android.Manifest.permission.CAMERA
            ) { pendingCapture = null }
        }
    }

    fun launchCamera() {
        withCameraPermission {
            val uri = runCatching {
                val dir = File(context.cacheDir, "images").apply { mkdirs() }
                val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
                captureFile = file
                FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file
                )
            }.getOrNull()
            if (uri == null) {
                scope.launch { snackbar.showSnackbar(openFailedText) }
            } else {
                com.tuxunchat.android.util.SafeLaunch.launch(takePicture, uri) {
                    scope.launch { snackbar.showSnackbar(openFailedText) }
                }
            }
        }
    }

    // ---- video (§13.1): pick from album or record with the system camera ----

    fun sendVideoBytesDirect(bytes: ByteArray, thumbBytes: ByteArray, durationSec: Int) {
        scope.launch {
            if (!app.groups.sendVideo(groupId, bytes, thumbBytes, durationSec)) {
                reportSendFailure()
            }
        }
    }

    fun sendVideoBytes(bytes: ByteArray, thumbBytes: ByteArray, durationSec: Int) {
        app.haptics.perform(HapticLevel.L2)
        if (!mediaGate(bytes.size) {
                sendVideoBytesDirect(bytes, thumbBytes, durationSec)
            }
        ) {
            return
        }
        sendVideoBytesDirect(bytes, thumbBytes, durationSec)
    }

    fun handleVideoUri(uri: android.net.Uri, deleteAfter: File? = null) {
        scope.launch {
            when (val result = com.tuxunchat.android.util.VideoIntake.load(context, uri)) {
                is com.tuxunchat.android.util.VideoIntake.Result.Ok ->
                    sendVideoBytes(
                        result.loaded.bytes,
                        result.loaded.thumbJpeg,
                        result.loaded.durationSec
                    )
                is com.tuxunchat.android.util.VideoIntake.Result.Rejected -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar(result.reason)
                }
                com.tuxunchat.android.util.VideoIntake.Result.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    snackbar.showSnackbar(com.tuxunchat.android.util.Str.get(R.string.chat_video_unreadable))
                }
            }
            deleteAfter?.let { runCatching { it.delete() } }
        }
    }

    val pickVideo = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        attachOpen = false
        if (uri != null) handleVideoUri(uri)
    }

    var recordFile by remember { mutableStateOf<File?>(null) }
    var recordUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val recordVideo = rememberLauncherForActivityResult(
        ActivityResultContracts.CaptureVideo()
    ) { ok ->
        attachOpen = false
        val file = recordFile
        val uri = recordUri
        if (!ok) {
            // Audit P8: same cancelled-capture cleanup as photos.
            file?.let { runCatching { it.delete() } }
        }
        if (ok && uri != null && file != null && file.exists()) {
            handleVideoUri(uri, deleteAfter = file)
        }
    }

    fun launchRecordVideo() {
        withCameraPermission {
            val uri = runCatching {
                val dir = File(context.cacheDir, "videos").apply { mkdirs() }
                val file = File(dir, "record-${System.currentTimeMillis()}.mp4")
                recordFile = file
                val created = FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file
                )
                recordUri = created
                created
            }.getOrNull()
            if (uri == null) {
                scope.launch { snackbar.showSnackbar(openFailedText) }
            } else {
                com.tuxunchat.android.util.SafeLaunch.launch(recordVideo, uri) {
                    scope.launch { snackbar.showSnackbar(openFailedText) }
                }
            }
        }
    }

    // ---- multi-select (§13.5) ----

    var multiSelect by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmMultiDelete by remember { mutableStateOf(false) }

    // §58.1 (group side): text rows whose envelope is a system
    // line (pat) — or that this device cannot decrypt — are
    // classified off the main thread whenever the message set
    // changes; groups have no call-log rows. Row-level exclusions
    // (recalled, pending, failed) are applied on top.
    var systemTextIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    // §160 F1: burn-set rows this screen has already seen —
    // null until the first decrypt pass seeds it, so the rows
    // already on screen at entry (history) never trigger a
    // re-read; only a row arriving after entry does.
    var seenBurnSetIds by remember(groupId) { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(messages) {
        val computed = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            val burnSets = mutableSetOf<String>()
            val ids = messages.asSequence()
                .filter {
                    it.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT
                }
                .filter { message ->
                    val decoded = app.groups.decryptEnvelope(message)
                    // §160 F1: collect the burn-set rows so a row
                    // arriving after entry can re-sync the timer.
                    if (decoded?.isBurnSet == true) burnSets += message.id
                    // §59.16: burn-set lines are system rows too.
                    // §76.3: poll/chain data rows (ballots, closes,
                    // joins) never render and never join selection.
                    decoded == null || decoded.isPat || decoded.isCallLog ||
                        decoded.isBurnSet || decoded.isMuteNotice ||
                        decoded.isBotJoin ||
                        decoded.isGroupDataRow ||
                        decoded.isPoll || decoded.isChain
                }
                .map { it.id }
                .toSet()
            ids to burnSets.toSet()
        }
        systemTextIds = computed.first
        // §160 F1: a burn-set row this screen never saw means
        // someone changed the group timer while the chat sat open
        // — re-read the group rows from the server; burnSecs
        // follows the live group row on its own effect. First
        // run only seeds: the entry refresh already synced.
        val freshBurnSets = com.tuxunchat.android.data.BurnSyncLogic
            .newBurnSetIds(seenBurnSetIds, computed.second)
        seenBurnSetIds = (seenBurnSetIds ?: emptySet()) + computed.second
        if (freshBurnSets.isNotEmpty()) {
            app.groups.refreshMyGroups()
        }
    }
    // §113: editMap / editRowIds are declared above sendText
    // (forward-reference rule — see there); selectableIds only
    // reads them, and the effect below only fills them.
    val selectableIds = remember(messages, systemTextIds, editRowIds) {
        messages.filter { message ->
            !message.isRecalled && !message.pending && !message.failed &&
                // §126.1: a row that is still burning is never
                // selectable — not even after the timer was
                // switched off (it burns until its own expiry).
                !com.tuxunchat.android.data.BurnGates.isBurnRow(message.burnSeconds) &&
                message.id !in systemTextIds && message.id !in editRowIds
        }.map { it.id }.toSet()
    }

    // §58.3 F2: a selected row that stops being selectable (the
    // sender recalled it, it was deleted locally) leaves the
    // selection on its own; the top-bar count is the feedback.
    LaunchedEffect(selectableIds) {
        if (multiSelect) {
            val pruned = com.tuxunchat.android.data.MultiSelectLogic.prune(
                selectedIds, selectableIds
            )
            if (pruned != selectedIds) selectedIds = pruned
        }
    }

    // ---- polls & chains (§76.3/§76.4) ----
    // Tallies are computed off the main thread from the decrypted
    // rows whenever the message set changes; every device holding
    // the same rows renders the same card (GroupFunLogic).
    var pollTallies by remember {
        mutableStateOf<Map<String, com.tuxunchat.android.data.GroupFunLogic.PollTally>>(emptyMap())
    }
    var chainStates by remember {
        mutableStateOf<Map<String, com.tuxunchat.android.data.GroupFunLogic.ChainState>>(emptyMap())
    }
    var pollDialogOpen by remember { mutableStateOf(false) }
    var chainDialogOpen by remember { mutableStateOf(false) }
    val funSendFailedText = stringResource(com.tuxunchat.android.R.string.chat_send_failed)
    val packetForwardSkippedAllText = stringResource(
        com.tuxunchat.android.R.string.tcpay_packet_forward_skipped_all
    )
    // §146 F1: the all-blocked branch names the kind — a merged
    // record is not a packet, and a mixed selection names no
    // kind at all.
    val mergeRecordSingleForwardBlockedText = stringResource(
        com.tuxunchat.android.R.string.merge_record_single_forward_blocked
    )
    val forwardSkippedAllGenericText = stringResource(
        com.tuxunchat.android.R.string.forward_skipped_all_generic
    )
    val mergeForwardAllBlockedText = stringResource(
        com.tuxunchat.android.R.string.merge_forward_all_blocked
    )

    // §86.4: packet-card states live in the TCPay cache (server
    // reads). On entry and on new messages, re-read every
    // still-active packet in this group; settled ones are never
    // re-read. Tapping a card opens its claim sheet.
    val packetStates by app.tcpay.packetCache.collectAsState()
    var openPacketId by remember { mutableStateOf<String?>(null) }
    var openPacketSender by remember {
        mutableStateOf<Triple<String, String?, String?>?>(null)
    }
    LaunchedEffect(messages) {
        val ids = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            messages.mapNotNull { message ->
                val decoded = app.groups.decryptEnvelope(message)
                    ?: return@mapNotNull null
                if (decoded.isPacket) decoded.packetId else null
            }.toSet()
        }
        if (ids.isNotEmpty()) {
            app.tcpay.refreshPendingPackets(ids)
        }
    }

    // §121.9: collection-card states — the same refresh shape as
    // the packet states above, but local to this screen (no shared
    // cache): on new messages, read the detail of every collection
    // not already known. The card shows the envelope snapshots
    // (title, amount) plus this live paid count.
    var collectionDetails by remember {
        mutableStateOf<Map<String, com.tuxunchat.android.data.TcpayRepository.CollectionDetail>>(emptyMap())
    }
    LaunchedEffect(messages) {
        val ids = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            messages.mapNotNull { message ->
                val decoded = app.groups.decryptEnvelope(message)
                    ?: return@mapNotNull null
                if (decoded.isCollection) decoded.collectionId else null
            }.toSet()
        }
        val missing = ids - collectionDetails.keys
        if (missing.isNotEmpty()) {
            for (id in missing) {
                when (val detail = app.tcpay.collectionDetail(id)) {
                    is com.tuxunchat.android.data.TcpayRepository.Outcome.Ok -> {
                        detail.value?.let {
                            collectionDetails = collectionDetails + (id to it)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    // §118.1: ids that render as a centred system line in the
    // group list (recall / burn-set / mute / pat) — the
    // separator-compaction rule reads this set. Same decrypt-pass
    // shape as the packet-ids effect above.
    var groupCenteredIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(messages) {
        groupCenteredIds = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            messages.mapNotNull { message ->
                val centered = message.isRecalled ||
                    (app.groups.decryptEnvelope(message)?.let {
                        it.isBurnSet || it.isMuteNotice || it.isPat ||
                            it.isBotJoin
                    } == true)
                if (centered) message.id else null
            }.toSet()
        }
    }

    fun openPacket(packetId: String) {
        val senderId = messages.firstNotNullOfOrNull { message ->
            val decoded = app.groups.decryptEnvelope(message)
            if (decoded?.isPacket == true && decoded.packetId == packetId) {
                message.senderId
            } else {
                null
            }
        }
        openPacketSender = senderId?.let {
            Triple(
                groupDisplayName(it),
                senderProfiles[it]?.avatarPath,
                senderProfiles[it]?.username
            )
        }
        openPacketId = packetId
    }
    LaunchedEffect(messages) {
        val computed = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            val rows = messages.asSequence()
                .filter { it.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT }
                .mapNotNull { message ->
                    val decoded = app.groups.decryptEnvelope(message)
                        ?: return@mapNotNull null
                    if (!(decoded.isPoll || decoded.isPollVote ||
                            decoded.isPollClose || decoded.isChain ||
                            decoded.isChainJoin || decoded.isChainClose ||
                            decoded.isChainLeave)
                    ) {
                        return@mapNotNull null
                    }
                    com.tuxunchat.android.data.GroupFunLogic.FunRow(
                        messageId = message.id,
                        senderId = message.senderId,
                        createdMs = com.tuxunchat.android.data.ChatLogic
                            .parseIsoMs(message.createdAt) ?: 0L,
                        decoded = decoded
                    )
                }
                .toList()
            val nowMs = System.currentTimeMillis()
            // GroupFunLogic filters rows by poll/chain id itself.
            val tallies = rows.filter { it.decoded.isPoll }.associate { header ->
                header.messageId to com.tuxunchat.android.data.GroupFunLogic
                    .tallyPoll(
                        poll = header.decoded,
                        initiatorId = header.senderId,
                        rows = rows,
                        myId = myProfile.id,
                        nowMs = nowMs
                    )
            }
            val chains = rows.filter { it.decoded.isChain }.associate { header ->
                val cid = header.decoded.chainId ?: header.messageId
                header.messageId to com.tuxunchat.android.data.GroupFunLogic
                    .chainState(cid, header.senderId, rows)
            }
            tallies to chains
        }
        pollTallies = computed.first
        chainStates = computed.second
    }

    // §113: the folded edit map for this conversation (target id ->
    // replacement text) and the edit rows' own ids — one decrypt
    // pass over the messages, off the main thread, mirroring the
    // one-to-one screen's edit pass. (The state vars are declared
    // above sendText — forward-reference rule, see there.)
    LaunchedEffect(messages) {
        val computed = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default
        ) {
            val targets = messages.associate { message ->
                message.id to com.tuxunchat.android.data.MessageEditLogic.Target(
                    messageId = message.id,
                    senderId = message.senderId,
                    createdMs = message.createdMs,
                    isText = message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                    burnSeconds = message.burnSeconds,
                    recalledAt = message.recalledAt
                )
            }
            val edits = messages.mapNotNull { message ->
                if (message.msgType != com.tuxunchat.android.data.MessageRow.TYPE_TEXT) {
                    return@mapNotNull null
                }
                val decoded = app.groups.decryptEnvelope(message)
                if (decoded?.isMsgEdit == true && decoded.editTargetId != null) {
                    com.tuxunchat.android.data.MessageEditLogic.EditRow(
                        messageId = message.id,
                        senderId = message.senderId,
                        createdMs = message.createdMs,
                        failed = message.failed,
                        targetId = decoded.editTargetId,
                        newBody = decoded.body
                    )
                } else {
                    null
                }
            }
            com.tuxunchat.android.data.MessageEditLogic.editsFor(targets, edits) to
                edits.map { it.messageId }.toSet()
        }
        editMap = computed.first
        editRowIds = computed.second
    }

    fun castVote(header: LocalGroupMessage, selection: List<Int>) {
        val pid = app.groups.decryptEnvelope(header)?.pollId ?: return
        scope.launch {
            if (!app.groups.sendPollVote(groupId, pid, selection)) {
                snackbar.showSnackbar(funSendFailedText)
            }
        }
    }

    fun closePoll(header: LocalGroupMessage) {
        val pid = app.groups.decryptEnvelope(header)?.pollId ?: return
        scope.launch {
            if (!app.groups.sendPollClose(groupId, pid)) {
                snackbar.showSnackbar(funSendFailedText)
            }
        }
    }

    fun joinChain(header: LocalGroupMessage, text: String) {
        val cid = app.groups.decryptEnvelope(header)?.chainId ?: return
        scope.launch {
            if (!app.groups.sendChainJoin(groupId, cid, text)) {
                snackbar.showSnackbar(funSendFailedText)
            }
        }
    }

    fun leaveChain(header: LocalGroupMessage) {
        val cid = app.groups.decryptEnvelope(header)?.chainId ?: return
        scope.launch {
            if (!app.groups.sendChainLeave(groupId, cid)) {
                snackbar.showSnackbar(funSendFailedText)
            }
        }
    }

    fun closeChain(header: LocalGroupMessage) {
        val cid = app.groups.decryptEnvelope(header)?.chainId ?: return
        scope.launch {
            if (!app.groups.sendChainClose(groupId, cid)) {
                snackbar.showSnackbar(funSendFailedText)
            }
        }
    }

    fun exitMultiSelect() {
        multiSelect = false
        selectedIds = emptySet()
    }

    fun enterMultiSelect(message: LocalGroupMessage) {
        // §126.1: belt-and-braces — the menu hides the entry, but
        // a stale call must not open multi-select in a burning
        // session or for a row that is itself still burning.
        if (!com.tuxunchat.android.data.BurnGates.canMultiSelect(burnSecs > 0, message.burnSeconds)) return
        multiSelect = true
        selectedIds = setOf(message.id)
        // §58.3 F4: the attach/emoji panels close on entry, or they
        // would pop back open when the input bar returns on exit.
        attachOpen = false
        emojiOpen = false
        app.haptics.perform(HapticLevel.L1)
    }

    val multiLimitText = stringResource(
        com.tuxunchat.android.R.string.chat_multi_limit,
        com.tuxunchat.android.data.MultiSelectLogic.MAX_SELECT
    )

    fun toggleSelect(message: LocalGroupMessage) {
        // §58.2: at the cap, adding is refused with words; removing
        // a tick always passes.
        if (message.id !in selectedIds &&
            com.tuxunchat.android.data.MultiSelectLogic.atCap(selectedIds)
        ) {
            app.haptics.perform(HapticLevel.L4)
            scope.launch { snackbar.showSnackbar(multiLimitText) }
            return
        }
        selectedIds = com.tuxunchat.android.data.MultiSelectLogic.toggle(
            selectedIds, message.id
        )
        app.haptics.perform(HapticLevel.L1)
    }

    fun selectedMessages(): List<LocalGroupMessage> =
        messages.filter { it.id in selectedIds && it.id in selectableIds }
            .sortedWith(compareBy<LocalGroupMessage> { it.createdMs }.thenBy { it.id })

    fun multiForward() {
        val picked = selectedMessages()
        if (picked.isEmpty()) return
        // §86.1: a packet card is a claim credential — it never
        // leaves this conversation. Filter it out here and say so
        // once on the picker (ForwardBus.skippedPacketCount).
        // §112.1: a merged record is filtered the same way — a
        // single forward would arrive as its bare title.
        val (forwardable, skipped) = picked.partition { message ->
            val decoded = app.groups.decryptEnvelope(message)
            decoded?.isPacket != true && decoded?.isMergeForward != true
        }
        val skippedMerged = skipped.count { message ->
            app.groups.decryptEnvelope(message)?.isMergeForward == true
        }
        if (forwardable.isEmpty()) {
            // §146 F1: the reason names the blocked kind — the old
            // branch announced every all-blocked selection as
            // "packet cards can't be forwarded", even a selection
            // of merged records only. A group transfer card passes
            // the filter above, so transfers here are always 0.
            exitMultiSelect()
            scope.launch {
                val reason = com.tuxunchat.android.data.MultiForwardSkippedLogic.pickAllBlocked(
                    packets = skipped.size - skippedMerged,
                    merged = skippedMerged,
                    transfers = 0,
                    total = skipped.size
                )
                snackbar.showSnackbar(
                    when (reason) {
                        com.tuxunchat.android.data.MultiForwardSkippedLogic.AllBlocked.MERGED ->
                            mergeRecordSingleForwardBlockedText
                        com.tuxunchat.android.data.MultiForwardSkippedLogic.AllBlocked.PACKET ->
                            packetForwardSkippedAllText
                        com.tuxunchat.android.data.MultiForwardSkippedLogic.AllBlocked.TRANSFER ->
                            // Unreachable by construction (group
                            // transfers pass the filter above, so
                            // transfers is always 0); the generic
                            // copy is the honest fallback.
                            forwardSkippedAllGenericText
                        com.tuxunchat.android.data.MultiForwardSkippedLogic.AllBlocked.GENERIC ->
                            forwardSkippedAllGenericText
                    }
                )
            }
            return
        }
        val sources = forwardable.map { forwardSourceOf(it) }
        com.tuxunchat.android.data.ForwardBus.skippedPacketCount =
            skipped.size - skippedMerged
        com.tuxunchat.android.data.ForwardBus.skippedMergeCount = skippedMerged
        com.tuxunchat.android.data.ForwardBus.sources = sources
        com.tuxunchat.android.data.ForwardBus.source = sources.first()
        exitMultiSelect()
        app.haptics.perform(HapticLevel.L1)
        onOpenForward()
    }

    /**
     * Merged forwarding (§112.1): builds one record draft from the
     * selection and opens the picker in merged mode. Blocked rows
     * are counted, never silently dropped; when nothing is
     * mergeable the picker never opens.
     */
    fun multiMergeForward() {
        val picked = selectedMessages()
        if (picked.isEmpty()) return
        val classified = picked.map { message ->
            val decoded = app.groups.decryptEnvelope(message)
            message to com.tuxunchat.android.data.MergeForwardLogic.classify(
                isText = message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                isImage = message.isImage(),
                isVoice = message.isVoice(),
                isVideo = message.isVideo(),
                isSticker = message.isSticker(),
                decoded = decoded,
                burnSeconds = message.burnSeconds,
                // §112.1: group rows never live in a temp room
                // (LocalGroupMessage carries no tempId — temp rooms
                // are one-to-one only), so this is always null here.
                tempId = null
            )
        }
        val mergeable = classified.filter { it.second == null }.map { it.first }
        val blocked = classified.size - mergeable.size
        if (mergeable.isEmpty()) {
            exitMultiSelect()
            scope.launch { snackbar.showSnackbar(mergeForwardAllBlockedText) }
            return
        }
        val draft = com.tuxunchat.android.data.MergedDraft(
            id = java.util.UUID.randomUUID().toString(),
            items = mergeable.map { message ->
                com.tuxunchat.android.data.MergedDraftItem(
                    source = forwardSourceOf(message),
                    senderName = senderNameOf(message)
                )
            },
            sourceName = group?.displayName ?: groupFallback
        )
        com.tuxunchat.android.data.ForwardBus.mergedDraft = draft
        com.tuxunchat.android.data.ForwardBus.skippedMergeCount = blocked
        com.tuxunchat.android.data.ForwardBus.sources = emptyList()
        com.tuxunchat.android.data.ForwardBus.source = null
        exitMultiSelect()
        app.haptics.perform(HapticLevel.L1)
        onOpenForward()
    }

    /**
     * Opens a merged-forward record (§112.1): decrypts the header
     * row and hands the record plus a pointer loader to the detail
     * screen, then navigates. The loader closes over this group's
     * id (the key vault resolves versions per pointer).
     */
    fun openMergedRecord(message: LocalGroupMessage) {
        val decoded = app.groups.decryptEnvelope(message) ?: return
        if (!decoded.isMergeForward) return
        val loader = object : com.tuxunchat.android.data.MergedMediaLoader {
            override suspend fun imageBytes(pointer: String): ByteArray? =
                app.groups.groupImageBytesFromPointer(pointer, groupId)

            override suspend fun voiceBytes(pointer: String): ByteArray? =
                app.groups.groupVoiceBytesFromPointer(pointer, groupId)

            override suspend fun videoBytes(pointer: String): ByteArray? =
                app.groups.groupVideoBytesFromPointer(pointer, groupId)

            override suspend fun videoThumbBytes(pointer: String): ByteArray? =
                app.groups.groupVideoThumbBytesFromPointer(pointer, groupId)
        }
        com.tuxunchat.android.ui.chats.MergedRecordState.open(
            com.tuxunchat.android.data.MergedRecord(
                messageId = message.id,
                sourceName = decoded.mergeSourceName,
                items = decoded.mergeItems
            ),
            loader
        )
        onOpenMergedRecord()
    }

    fun multiFavorite() {
        val picked = selectedMessages()
        if (picked.isEmpty()) return
        scope.launch {
            var added = 0
            var skipped = 0
            for (message in picked) {
                when (favoriteOne(message)) {
                    com.tuxunchat.android.ui.chats.FavOutcome.ADDED -> added++
                    else -> skipped++
                }
            }
            exitMultiSelect()
            if (added > 0) app.haptics.perform(HapticLevel.L2)
            snackbar.showSnackbar(
                when {
                    skipped == 0 -> favMultiAllText.format(added)
                    added == 0 -> favMultiNoneText
                    else -> favMultiPartialText.format(added, skipped)
                }
            )
        }
    }

    fun multiDelete() {
        val picked = selectedMessages()
        scope.launch {
            for (message in picked) {
                app.groupStore.deleteLocal(message.id)
            }
            exitMultiSelect()
            app.haptics.perform(HapticLevel.L2)
            snackbar.showSnackbar(deletedLocalText)
        }
    }

    androidx.activity.compose.BackHandler(enabled = multiSelect) {
        exitMultiSelect()
    }

    val blockedReason = when {
        !Backend.isReady -> stringResource(com.tuxunchat.android.R.string.group_not_configured)
        iAmMember == false -> stringResource(com.tuxunchat.android.R.string.group_not_member)
        myMember?.isMuted(System.currentTimeMillis()) == true -> {
            // §97.3: the muted person sees until when — a plain
            // "you are muted" never says whether it lifts in ten
            // minutes or never.
            when (val label = com.tuxunchat.android.data.GroupMuteLogic
                .formatMutedUntil(myMember?.mutedUntil, System.currentTimeMillis())
            ) {
                com.tuxunchat.android.data.GroupMuteLogic.MutedUntilLabel.Indefinite ->
                    stringResource(com.tuxunchat.android.R.string.group_muted_indefinite)
                is com.tuxunchat.android.data.GroupMuteLogic.MutedUntilLabel.Until ->
                    stringResource(
                        com.tuxunchat.android.R.string.group_muted_until,
                        label.text
                    )
                com.tuxunchat.android.data.GroupMuteLogic.MutedUntilLabel.Expired ->
                    stringResource(com.tuxunchat.android.R.string.group_muted)
            }
        }
        group?.allMuted == true &&
            myMember?.role == com.tuxunchat.android.data.GroupMemberRow.ROLE_MEMBER ->
            stringResource(com.tuxunchat.android.R.string.group_all_muted)
        else -> null
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (multiSelect) {
                TopAppBar(
                    title = { Text(stringResource(com.tuxunchat.android.R.string.group_selected_count, selectedIds.size)) },
                    navigationIcon = {
                        IconButton(onClick = { exitMultiSelect() }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.chat_exit_multi)
                            )
                        }
                    }
                )
            } else {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            group?.displayName ?: stringResource(R.string.group_title_default),
                            // Audit U16: ellipsis, never push actions off.
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenEncryptionInfo()
                                }
                            )
                        ) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (memberCount > 0) {
                                    stringResource(com.tuxunchat.android.R.string.group_subtitle, memberCount)
                                } else {
                                    stringResource(com.tuxunchat.android.R.string.group_subtitle_enc)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(com.tuxunchat.android.R.string.group_back))
                    }
                },
                actions = {
                    IconButton(onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenManage()
                    }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(com.tuxunchat.android.R.string.group_manage))
                    }
                }
            )
            }
        },
        bottomBar = {
            if (multiSelect) {
                com.tuxunchat.android.ui.chats.MultiSelectBar(
                    count = selectedIds.size,
                    onForward = { multiForward() },
                    onMergeForward = { multiMergeForward() },
                    onFavorite = { multiFavorite() },
                    onDelete = { confirmMultiDelete = true }
                )
            } else {
            ChatInputBar(
                // §59.18: spoiler segments show in the accent style
                // while typing (the stored value stays plain).
                input = styledInput(),
                onInputChange = { newValue ->
                    val typedAt = newValue.text.length > input.text.length &&
                        newValue.text.endsWith("@")
                    input = newValue
                    if (typedAt && iAmMember == true) mentionPickerOpen = true
                },
                burnSeconds = burnSecs,
                onPickBurn = { burnSheetOpen = true },
                spoilerOn = spoilerOn,
                onToggleSpoiler = { toggleSpoiler() },
                originalImage = originalImage,
                onToggleOriginal = { originalImage = it },
                blockedReason = blockedReason,
                attachOpen = attachOpen,
                emojiOpen = emojiOpen,
                onToggleAttach = {
                    attachOpen = !attachOpen
                    if (attachOpen) emojiOpen = false
                },
                onToggleEmoji = {
                    emojiOpen = !emojiOpen
                    if (emojiOpen) attachOpen = false
                },
                // §113: in edit mode the bar shows the editing
                // strip and the send button confirms the edit.
                editLabel = editingLabel,
                onClearEdit = { cancelEdit() },
                onSend = { sendText() },
                onPickAlbum = {
                    com.tuxunchat.android.util.SafeLaunch.launch(
                        pickMedia,
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    ) { scope.launch { snackbar.showSnackbar(openFailedText) } }
                },
                onTakePhoto = { launchCamera() },
                onPickVideo = {
                    com.tuxunchat.android.util.SafeLaunch.launch(
                        pickVideo,
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.VideoOnly
                        )
                    ) { scope.launch { snackbar.showSnackbar(openFailedText) } }
                },
                onRecordVideo = { launchRecordVideo() },
                onPickEmoji = { emoji ->
                    val selection = input.selection
                    val newText = input.text.replaceRange(
                        selection.start, selection.end, emoji
                    )
                    input = TextFieldValue(
                        newText,
                        TextRange(selection.start + emoji.length)
                    )
                },
                onSendVoice = { bytes, durationSec -> sendVoiceBytes(bytes, durationSec) },
                onTooShortVoice = {
                    scope.launch { snackbar.showSnackbar(tooShortText) }
                },
                haptics = app.haptics,
                quoteSender = quoteTarget?.senderName,
                quoteSummary = quoteTarget?.summary,
                onClearQuote = {
                    quoteTarget = null
                    app.haptics.perform(HapticLevel.L1)
                },
                onPickContactCard = { cardPickerOpen = true },
                onPickLocation = { pickGroupLocation() },
                onStartPoll = { pollDialogOpen = true },
                onStartChain = { chainDialogOpen = true },
                // §86.2: the group packet tile — the member count
                // rides along so the send page can cap the shares.
                onStartPacket = {
                    attachOpen = false
                    onOpenPacketSend(groupId, memberCount)
                },
                // §121.9: the group collection tile — same shape,
                // the create page caps nothing, it only shows who
                // is in the group.
                onStartCollection = {
                    attachOpen = false
                    onOpenCollectionCreate(groupId, memberCount)
                },
                onSendSticker = { bytes -> sendGroupStickerBytes(bytes) },
                onAddStickerFromAlbum = {
                    com.tuxunchat.android.util.SafeLaunch.launch(
                        pickGroupSticker,
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    ) { scope.launch { snackbar.showSnackbar(openFailedText) } }
                },
                app = app
            )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            com.tuxunchat.android.ui.chats.ChatBackgroundLayer(app)
            when {
                !Backend.isReady -> EmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = stringResource(com.tuxunchat.android.R.string.group_not_configured),
                    subtitle = stringResource(com.tuxunchat.android.R.string.group_not_configured_sub)
                )
                !storeLoaded || !headerLoaded -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                messages.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Card(modifier = Modifier.padding(32.dp)) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                stringResource(com.tuxunchat.android.R.string.group_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                stringResource(com.tuxunchat.android.R.string.group_empty_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                else -> Column(modifier = Modifier.fillMaxSize()) {
                    // §110: the pinned bar sits above the list Box —
                    // the announcement banner floats over the list
                    // top and would cover a bar drawn inside it.
                    if (convPins.isNotEmpty()) {
                        com.tuxunchat.android.ui.chats.PinnedBar(
                            pins = convPins,
                            onJump = { id -> pinJumpId = id },
                            onOpenList = { showPinList = true },
                            // §113: a pin taken before an edit
                            // shows the new text.
                            editedPreviews = editMap.mapValues {
                                com.tuxunchat.android.data.TextEnvelope.summarizeText(it.value.body)
                            }
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        GroupMessageList(
                            app = app,
                            myId = myProfile.id,
                            myName = myProfile.shownName,
                            messages = messages,
                            ownBubblePaint = ownBubblePaint,
                            senderProfiles = senderDisplay,
                            hasKey = hasKey,
                            multiSelect = multiSelect,
                            selectedIds = selectedIds,
                            selectableIds = selectableIds,
                            // §126.1: the session timer state threads
                            // through to the bubble's multi-select gate.
                            burnSessionActive = burnSecs > 0,
                            botMemberIds = botMemberIds,
                            onToggleSelect = { message -> toggleSelect(message) },
                            onMultiSelect = { message -> enterMultiSelect(message) },
                            onOpenVideo = onOpenVideo,
                            onRetry = { message ->
                                scope.launch {
                                    if (!app.groups.retrySend(message)) reportSendFailure()
                                }
                            },
                            onDelete = { message ->
                                scope.launch {
                                    app.groupStore.deleteLocal(message.id)
                                    // §116: the row is gone, its re-edit
                                    // snapshot goes with it (absent ids
                                    // are a no-op).
                                    app.recalledTexts.remove(message.id)
                                    snackbar.showSnackbar(com.tuxunchat.android.util.Str.get(R.string.group_deleted_local))
                                }
                            },
                            onOpenImage = onOpenImage,
                            onQuote = { quote ->
                                quoteTarget = quote
                                app.haptics.perform(HapticLevel.L1)
                            },
                            onForward = { message -> forwardMessage(message) },
                            onFavorite = { message -> favoriteMessage(message) },
                            onOpenMergedRecord = { message -> openMergedRecord(message) },
                            onRemind = { message -> remindTarget = message },
                            myProfile = myProfile,
                            onQuoteMissing = {
                                app.haptics.perform(HapticLevel.L4)
                                scope.launch { snackbar.showSnackbar(quoteMissingText) }
                            },
                            onRecall = { message ->
                                scope.launch {
                                    // §74.3: the recall Boolean used to be
                                    // discarded — a failed recall silently
                                    // left the message standing.
                                    if (!app.groups.recall(message)) {
                                        snackbar.showSnackbar(recallFailedText)
                                    } else {
                                        // §116: recall succeeded — snapshot
                                        // the text being recalled, right now:
                                        // once the row is a system line the
                                        // timeline no longer decodes it, and
                                        // the repository never sees plaintext.
                                        // The folded edit wins over the raw
                                        // decrypt, like startEdit (§113).
                                        val decoded = app.groups.decryptEnvelope(message)
                                        val body = editMap[message.id]?.body
                                            ?: decoded?.body
                                        if (body != null && com.tuxunchat.android.data.RecalledTextsLogic.canCapture(
                                                message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                                                decoded,
                                                message.burnSeconds,
                                                false
                                            )
                                        ) {
                                            app.recalledTexts.save(message.id, body)
                                        }
                                    }
                                }
                            },
                            onPatAvatar = { message ->
                                val targetName = groupDisplayName(message.senderId)
                                scope.launch {
                                    // §29.3: snapshot the target's suffix.
                                    val suffix = if (message.senderId == myProfile.id) {
                                        myProfile.shownPatSuffix
                                    } else {
                                        senderProfiles[message.senderId]?.shownPatSuffix
                                    }
                                    // §76.5: and the target's verb (§29.3's twin).
                                    val verb = if (message.senderId == myProfile.id) {
                                        myProfile.shownPatVerb
                                    } else {
                                        senderProfiles[message.senderId]?.shownPatVerb
                                    }
                                    app.groups.sendPat(
                                        groupId,
                                        myProfile.shownName,
                                        targetName,
                                        message.senderId,
                                        suffix,
                                        verb
                                    )
                                }
                            },
                            onPatSelf = {
                                scope.launch {
                                    app.groups.sendPat(
                                        groupId,
                                        myProfile.shownName,
                                        myProfile.shownName,
                                        myProfile.id,
                                        myProfile.shownPatSuffix,
                                        myProfile.shownPatVerb
                                    )
                                }
                            },
                            onAddSticker = { message ->
                                scope.launch {
                                    val bytes = app.groups.imagePlainBytes(message)
                                    if (bytes != null && app.stickers.add(bytes) != null) {
                                        snackbar.showSnackbar(stickerAddedText)
                                    }
                                }
                            },
                            onOpenCardProfile = onOpenCardProfile,
                            groupNicknames = groupNicknames,
                            members = members,
                            pollTallies = pollTallies,
                            chainStates = chainStates,
                            packetStates = packetStates,
                            onOpenPacket = { packetId -> openPacket(packetId) },
                            // §121.9: the collection card's live
                            // paid count; tapping navigates to the
                            // detail page (a full page, not a sheet).
                            collectionStates = collectionDetails,
                            onOpenCollection = { collectionId ->
                                onOpenCollectionDetail(collectionId)
                            },
                            onVote = { message, selection -> castVote(message, selection) },
                            onClosePoll = { message -> closePoll(message) },
                            onJoinChain = { message, text -> joinChain(message, text) },
                            onLeaveChain = { message -> leaveChain(message) },
                            onCloseChain = { message -> closeChain(message) },
                            onOpenLocation = { location ->
                                com.tuxunchat.android.data.LocationViewBus.set(location)
                                onOpenLocationView()
                            },
                            mentionNames = members.associate {
                                it.userId to groupDisplayName(it.userId)
                            },
                            jumpMessageId = pinJumpId
                                ?: jumpTarget
                                    ?.takeIf { it.isGroup && it.conversationId == groupId }
                                    ?.messageId,
                            onJumpHandled = {
                                if (pinJumpId != null) {
                                    pinJumpId = null
                                } else {
                                    jumpTarget?.let {
                                        com.tuxunchat.android.data.ChatJumpBus.consume(it)
                                    }
                                }
                            },
                            // §110: pin ids for the bubble menu state.
                            pinnedIds = convPins.map { it.messageId }.toSet(),
                            onPinEntry = { entry -> app.pinnedMessages.pin(pinConvKey, entry) },
                            onUnpinEntry = { id -> app.pinnedMessages.unpin(pinConvKey, id) },
                            // §113: message editing — the folded edit
                            // map and edit-row ids from the decrypt
                            // pass, and the action that opens edit mode.
                            editMap = editMap,
                            editRowIds = editRowIds,
                            onEdit = { message -> startEdit(message) },
                            // §116: recalled-text snapshots by message id,
                            // and the action that fills the input with one.
                            reeditTexts = app.recalledTexts.texts.collectAsState().value,
                            // §118.1: centred system lines (the
                            // separator-compaction rule reads this).
                            centeredIds = groupCenteredIds,
                            onReedit = { message -> reeditMessage(message) }
                        )
                        val announcementText = group?.announcement?.trim().orEmpty()
                        if (announcementText.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .fillMaxWidth()
                                    .combinedClickable(onClick = {
                                        app.haptics.perform(HapticLevel.L1)
                                        onOpenManage()
                                    }, onLongClick = {})
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Campaign,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        stringResource(
                                            com.tuxunchat.android.R.string.group_announcement
                                        ) + stringResource(
                                            com.tuxunchat.android.R.string.label_separator
                                        ) + announcementText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        maxLines = 2,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // §110: the pinned-messages sheet (host-owned; the bar and
    // the sheet both live here because of the announcement overlay).
    if (showPinList) {
        com.tuxunchat.android.ui.chats.PinnedListSheet(
            pins = convPins,
            onJump = { id ->
                showPinList = false
                pinJumpId = id
            },
            onUnpin = { id -> app.pinnedMessages.unpin(pinConvKey, id) },
            onDismiss = { showPinList = false },
            // §113: same live edited previews as the bar.
            editedPreviews = editMap.mapValues {
                com.tuxunchat.android.data.TextEnvelope.summarizeText(it.value.body)
            }
        )
    }

    if (mentionPickerOpen) {
        var mentionQuery by remember { mutableStateOf("") }
        val allLabel = stringResource(com.tuxunchat.android.R.string.group_mention_all)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { mentionPickerOpen = false },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.group_mention_title))
            },
            text = {
                Column {
                    // §59.9: search across the member list (pinyin-aware).
                    androidx.compose.material3.OutlinedTextField(
                        value = mentionQuery,
                        onValueChange = { mentionQuery = it },
                        placeholder = {
                            Text(stringResource(com.tuxunchat.android.R.string.picker_search_hint))
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 400.dp)
                    ) {
                    // §59.4: the @所有人 row — owner/admins only. A
                    // member never sees it; if one somehow sends the
                    // flag anyway, receivers ignore it (role is
                    // re-checked on their side).
                    if (canMentionAll && mentionQuery.isBlank()) {
                        item(key = "mention-all") {
                            androidx.compose.material3.ListItem(
                                headlineContent = {
                                    Text(
                                        allLabel,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        stringResource(
                                            com.tuxunchat.android.R.string.group_mention_all_sub
                                        )
                                    )
                                },
                                modifier = Modifier.combinedClickable(
                                    onClick = {
                                        val base = input.text.removeSuffix("@")
                                        val newText = "$base@$allLabel "
                                        input = TextFieldValue(
                                            newText, TextRange(newText.length)
                                        )
                                        mentionAllArmed = true
                                        mentionAllLabel = "@$allLabel"
                                        mentionPickerOpen = false
                                        app.haptics.perform(HapticLevel.L1)
                                    },
                                    onLongClick = {}
                                )
                            )
                        }
                    }
                    // Audit U9: nobody else in the group — say so
                    // instead of showing a blank dialog.
                    if (members.none { it.userId != myProfile.id }) {
                        item {
                            Text(
                                stringResource(R.string.picker_no_members),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                    items(
                        members.filter { member ->
                            member.userId != myProfile.id &&
                                (mentionQuery.isBlank() ||
                                    com.tuxunchat.android.util.Pinyin.matches(
                                        mentionQuery, groupDisplayName(member.userId)
                                    ))
                        },
                        key = { it.userId }
                    ) { member ->
                        androidx.compose.material3.ListItem(
                            headlineContent = {
                                Row(
                                    verticalAlignment =
                                        Alignment.CenterVertically
                                ) {
                                    Text(groupDisplayName(member.userId))
                                    // §172.3: the bot marker rides
                                    // the @ picker too — picking
                                    // who to @ is exactly where a
                                    // bot must not pass as a person.
                                    if (member.userId in botMemberIds) {
                                        Spacer(Modifier.width(6.dp))
                                        GroupBotBadge()
                                    }
                                }
                            },
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    val name = groupDisplayName(member.userId)
                                    val base = input.text.removeSuffix("@")
                                    val newText = "$base@$name "
                                    input = TextFieldValue(
                                        newText, TextRange(newText.length)
                                    )
                                    pendingMentions =
                                        pendingMentions + (member.userId to name)
                                    mentionPickerOpen = false
                                    app.haptics.perform(HapticLevel.L1)
                                },
                                onLongClick = {}
                            )
                        )
                    }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { mentionPickerOpen = false }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    if (cardPickerOpen) {
        var cardFriends by remember {
            mutableStateOf<List<Profile>>(emptyList())
        }
        var cardQuery by remember { mutableStateOf("") }
        LaunchedEffect(cardPickerOpen) {
            // Audit U10: gate on open like the one-to-one picker —
            // without it the effect also fired on close.
            if (!cardPickerOpen) return@LaunchedEffect
            val friendships = app.friends.loadFriendships()
            if (friendships is RepoOutcome.Ok) {
                val profiles = app.friends.loadProfiles(
                    friendships.value.map { it.otherId(myProfile.id) }
                )
                if (profiles is RepoOutcome.Ok) {
                    // §117.1: profiles arrive remark-resolved via
                    // displayProfile; sort by the resolved name so
                    // the list order matches what the rows show.
                    cardFriends = profiles.value.values.map { app.displayProfile(it) }
                        .sortedBy { it.shownName }
                }
            }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { cardPickerOpen = false },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.chat_attach_card))
            },
            text = {
                val shownCardFriends = cardFriends.filter { friend ->
                    cardQuery.isBlank() ||
                        com.tuxunchat.android.util.Pinyin.matches(
                            cardQuery, friend.shownName
                        ) ||
                        friend.username.contains(cardQuery.trim(), ignoreCase = true) ||
                        friend.shownTChatId.contains(cardQuery.trim(), ignoreCase = true)
                }
                Column {
                    // §59.9: search box (pinyin-aware).
                    androidx.compose.material3.OutlinedTextField(
                        value = cardQuery,
                        onValueChange = { cardQuery = it },
                        placeholder = {
                            Text(stringResource(com.tuxunchat.android.R.string.picker_search_hint))
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 400.dp)
                    ) {
                    // Audit U9: empty friend list gets words, not a blank dialog.
                    if (cardFriends.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.picker_no_friends),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                    items(shownCardFriends, key = { it.id }) { friend ->
                        androidx.compose.material3.ListItem(
                            headlineContent = { Text(friend.shownName) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        com.tuxunchat.android.R.string.me_username_line,
                                        friend.shownTChatId
                                    )
                                )
                            },
                            leadingContent = {
                                AvatarBlock(
                                    displayName = friend.shownName,
                                    username = friend.username,
                                    size = 40,
                                    avatarPath = friend.avatarPath
                                )
                            },
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    cardPickerOpen = false
                                    attachOpen = false
                                    scope.launch {
                                        if (!app.groups.sendContactCard(
                                                groupId,
                                                com.tuxunchat.android.data.ContactCard(
                                                    userId = friend.id,
                                                    name = friend.shownName,
                                                    // §67 F9: TChatID
                                                    // snapshot, as on
                                                    // the 1:1 card path.
                                                    username = friend.shownTChatId,
                                                    avatarPath = friend.avatarPath
                                                )
                                            )
                                        ) {
                                            reportSendFailure()
                                        }
                                    }
                                },
                                onLongClick = {}
                            )
                        )
                    }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { cardPickerOpen = false }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    if (pendingBigSend != null) {
        // §59.19②: the >10 MB warning (mirror of the 1:1 dialog).
        val sizeLabel = com.tuxunchat.android.util.ByteSize.label(pendingBigSize.toLong())
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingBigSend = null },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.media_big_title))
            },
            text = {
                Text(
                    stringResource(
                        com.tuxunchat.android.R.string.media_big_body, sizeLabel
                    )
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val action = pendingBigSend
                        pendingBigSend = null
                        action?.invoke()
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.media_big_send)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { pendingBigSend = null }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    // §86.4: the packet claim sheet — the sender's face comes
    // from this group's own member profiles.
    // §121.10: the password flag comes from the decoded card
    // (envelope `ppw`) — the server detail does not carry it.
    val openPacketHasPassword = remember(openPacketId) {
        val id = openPacketId ?: return@remember false
        messages.firstNotNullOfOrNull { message ->
            val decoded = app.groups.decryptEnvelope(message)
            if (decoded?.isPacket == true && decoded.packetId == id) {
                decoded.packetPassword == true
            } else {
                null
            }
        } ?: false
    }
    openPacketId?.let { packetId ->
        val sender = openPacketSender
        com.tuxunchat.android.ui.tcpay.PacketSheet(
            app = app,
            packetId = packetId,
            senderName = sender?.first,
            senderAvatarPath = sender?.second,
            senderUsername = sender?.third,
            hasPassword = openPacketHasPassword,
            onDismiss = { openPacketId = null },
            onOpenDetail = onOpenPacketDetail
        )
    }

    if (pollDialogOpen) {
        // §76.3: create a poll — question, 2–6 options, single or
        // multiple choice, and a deadline preset.
        var question by remember { mutableStateOf("") }
        var options by remember { mutableStateOf(listOf("", "")) }
        var multi by remember { mutableStateOf(false) }
        var durationIdx by remember { mutableIntStateOf(1) }
        val durations = listOf(3_600_000L, 86_400_000L, 259_200_000L, 604_800_000L)
        val durationLabels = listOf(
            com.tuxunchat.android.R.string.poll_dur_1h,
            com.tuxunchat.android.R.string.poll_dur_24h,
            com.tuxunchat.android.R.string.poll_dur_3d,
            com.tuxunchat.android.R.string.poll_dur_7d
        )
        val cleaned = options.map { it.trim() }.filter { it.isNotEmpty() }
        val canCreate = question.trim().isNotEmpty() && cleaned.size >= 2 &&
            cleaned.distinct().size == cleaned.size
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pollDialogOpen = false },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.poll_create_title))
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    androidx.compose.material3.OutlinedTextField(
                        value = question,
                        onValueChange = { question = it },
                        label = {
                            Text(stringResource(com.tuxunchat.android.R.string.poll_question_label))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    options.forEachIndexed { index, option ->
                        androidx.compose.material3.OutlinedTextField(
                            value = option,
                            onValueChange = { value ->
                                options = options.toMutableList()
                                    .also { it[index] = value }
                            },
                            label = {
                                Text(
                                    stringResource(
                                        com.tuxunchat.android.R.string.poll_option_label,
                                        index + 1
                                    )
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    if (options.size < 6) {
                        androidx.compose.material3.TextButton(
                            onClick = { options = options + "" }
                        ) {
                            Text(stringResource(com.tuxunchat.android.R.string.poll_add_option))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(
                            checked = multi,
                            onCheckedChange = { multi = it }
                        )
                        Text(stringResource(com.tuxunchat.android.R.string.poll_multi_label))
                    }
                    Text(
                        stringResource(com.tuxunchat.android.R.string.poll_duration_label),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        durations.indices.forEach { index ->
                            androidx.compose.material3.FilterChip(
                                selected = durationIdx == index,
                                onClick = { durationIdx = index },
                                label = { Text(stringResource(durationLabels[index])) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = canCreate,
                    onClick = {
                        val q = question.trim()
                        val opts = cleaned
                        val m = multi
                        val expiry = System.currentTimeMillis() + durations[durationIdx]
                        pollDialogOpen = false
                        scope.launch {
                            if (app.groups.sendPoll(groupId, q, opts, m, expiry) == null) {
                                snackbar.showSnackbar(funSendFailedText)
                            }
                        }
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.poll_create_send)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { pollDialogOpen = false }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    if (chainDialogOpen) {
        // §76.4: start a chain — a topic plus one format line the
        // members fill in one after another. §111.1 adds an
        // optional description ("what this is about").
        var topic by remember { mutableStateOf("") }
        var format by remember { mutableStateOf("") }
        var description by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { chainDialogOpen = false },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.chain_create_title))
            },
            text = {
                Column {
                    androidx.compose.material3.OutlinedTextField(
                        value = topic,
                        onValueChange = { topic = it },
                        label = {
                            Text(stringResource(com.tuxunchat.android.R.string.chain_topic_label))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = description,
                        onValueChange = { description = it.take(100) },
                        label = {
                            Text(stringResource(com.tuxunchat.android.R.string.chain_desc_label))
                        },
                        placeholder = {
                            Text(stringResource(com.tuxunchat.android.R.string.chain_desc_hint))
                        },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = format,
                        onValueChange = { format = it },
                        label = {
                            Text(stringResource(com.tuxunchat.android.R.string.chain_format_label))
                        },
                        placeholder = {
                            Text(stringResource(com.tuxunchat.android.R.string.chain_format_hint))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = topic.trim().isNotEmpty(),
                    onClick = {
                        val t = topic.trim()
                        val f = format.trim()
                        val d = description.trim()
                        chainDialogOpen = false
                        scope.launch {
                            if (app.groups.sendChain(groupId, t, f, d) == null) {
                                snackbar.showSnackbar(funSendFailedText)
                            }
                        }
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.chain_create_send)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { chainDialogOpen = false }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    if (burnSheetOpen) {
        // §59.16: the group burn-timer presets (mirror of 1:1).
        val presets = listOf(0, 5, 10, 30, 60, 3600, 86400, 604800, 2592000)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { burnSheetOpen = false },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.burn_title))
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        stringResource(com.tuxunchat.android.R.string.burn_explain),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    for (seconds in presets) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        burnSheetOpen = false
                                        scope.launch {
                                            val ok = app.groups.setGroupBurn(
                                                groupId, seconds, myProfile.shownName
                                            )
                                            if (ok) {
                                                burnSecs = seconds
                                            } else {
                                                snackbar.showSnackbar(burnSetFailedText)
                                            }
                                        }
                                    }
                                )
                                .padding(vertical = 10.dp)
                        ) {
                            Text(
                                if (seconds == 0) {
                                    stringResource(com.tuxunchat.android.R.string.burn_off)
                                } else {
                                    com.tuxunchat.android.ui.chats.burnDurationLabel(seconds)
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f)
                            )
                            if (burnSecs == seconds) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { burnSheetOpen = false }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }

    if (remindTarget != null) {
        // §59.10: group reminder (mirror of the 1:1 sheet).
        val target = remindTarget!!
        var customOpen by remember { mutableStateOf(false) }
        fun scheduleReminder(dueMs: Long) {
            val reminder = com.tuxunchat.android.data.MessageReminder(
                id = java.util.UUID.randomUUID().toString(),
                peerId = groupId,
                groupId = groupId,
                messageId = target.id,
                senderName = groupDisplayName(target.senderId),
                fireAtMs = dueMs,
                createdMs = System.currentTimeMillis(),
                ownerId = myProfile.id
            )
            app.reminders.add(reminder)
            com.tuxunchat.android.data.ReminderScheduler.schedule(context, reminder)
            remindTarget = null
            app.haptics.perform(HapticLevel.L2)
            scope.launch {
                snackbar.showSnackbar(
                    context.getString(com.tuxunchat.android.R.string.reminder_set)
                )
            }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { remindTarget = null },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.reminder_title))
            },
            text = {
                Column {
                    Text(
                        stringResource(com.tuxunchat.android.R.string.reminder_about_time),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    for ((label, due) in listOf(
                        stringResource(com.tuxunchat.android.R.string.reminder_in_hour) to
                            System.currentTimeMillis() +
                            com.tuxunchat.android.data.ReminderLogic.ONE_HOUR_MS,
                        stringResource(com.tuxunchat.android.R.string.reminder_tomorrow) to
                            com.tuxunchat.android.data.ReminderLogic.tomorrowMs(
                                System.currentTimeMillis()
                            )
                    )) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(onClick = { scheduleReminder(due) })
                                .padding(vertical = 12.dp)
                        ) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(onClick = { customOpen = true })
                            .padding(vertical = 12.dp)
                    ) {
                        Text(
                            stringResource(com.tuxunchat.android.R.string.reminder_custom),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { remindTarget = null }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
        if (customOpen) {
            val dateState = androidx.compose.material3.rememberDatePickerState(
                initialSelectedDateMillis = System.currentTimeMillis() +
                    com.tuxunchat.android.data.ReminderLogic.ONE_HOUR_MS
            )
            androidx.compose.material3.DatePickerDialog(
                onDismissRequest = { customOpen = false },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            val dayMs = dateState.selectedDateMillis
                            customOpen = false
                            if (dayMs != null) {
                                val now = System.currentTimeMillis()
                                val timeOfDay = now % 86_400_000L
                                val due = dayMs + timeOfDay
                                scheduleReminder(
                                    if (due <= now) {
                                        now + com.tuxunchat.android.data.ReminderLogic.ONE_HOUR_MS
                                    } else {
                                        due
                                    }
                                )
                            }
                        }
                    ) { Text(stringResource(com.tuxunchat.android.R.string.common_confirm)) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { customOpen = false }
                    ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
                }
            ) {
                androidx.compose.material3.DatePicker(state = dateState)
            }
        }
    }

    if (confirmMultiDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmMultiDelete = false },
            title = { Text(stringResource(com.tuxunchat.android.R.string.chat_delete_selected_title)) },
            text = {
                Text(stringResource(com.tuxunchat.android.R.string.group_delete_selected_body, selectedIds.size))
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        confirmMultiDelete = false
                        multiDelete()
                    },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_delete)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { confirmMultiDelete = false }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun GroupMessageList(
    app: TuxunChatApp,
    myId: String,
    myName: String,
    messages: List<LocalGroupMessage>,
    senderProfiles: Map<String, Profile>,
    hasKey: Boolean,
    multiSelect: Boolean,
    selectedIds: Set<String>,
    selectableIds: Set<String>,
    onToggleSelect: (LocalGroupMessage) -> Unit,
    onMultiSelect: (LocalGroupMessage) -> Unit,
    onOpenVideo: () -> Unit,
    onRetry: (LocalGroupMessage) -> Unit,
    onDelete: (LocalGroupMessage) -> Unit,
    onOpenImage: () -> Unit,
    onQuote: (com.tuxunchat.android.data.QuoteData) -> Unit,
    onForward: (LocalGroupMessage) -> Unit,
    onFavorite: (LocalGroupMessage) -> Unit,
    onQuoteMissing: () -> Unit,
    onRecall: (LocalGroupMessage) -> Unit = {},
    onPatAvatar: (LocalGroupMessage) -> Unit = {},
    onPatSelf: () -> Unit = {},
    onAddSticker: (LocalGroupMessage) -> Unit = {},
    onOpenCardProfile: (String) -> Unit = {},
    onRemind: (LocalGroupMessage) -> Unit = {},
    groupNicknames: Map<String, String> = emptyMap(),
    mentionNames: Map<String, String> = emptyMap(),
    /** §76.3/§76.4: poll tallies / chain states keyed by header message id. */
    pollTallies: Map<String, com.tuxunchat.android.data.GroupFunLogic.PollTally> = emptyMap(),
    chainStates: Map<String, com.tuxunchat.android.data.GroupFunLogic.ChainState> = emptyMap(),
    /** §86.4: packet-card states by packet id (the TCPay cache — server reads). */
    packetStates: Map<String, com.tuxunchat.android.data.TcpayRepository.PacketState> = emptyMap(),
    /** §86.4: tapping a packet card opens its claim sheet. */
    onOpenPacket: (String) -> Unit = {},
    /** §121.9: collection-card details by collection id + the tap target. */
    collectionStates: Map<String, com.tuxunchat.android.data.TcpayRepository.CollectionDetail> = emptyMap(),
    onOpenCollection: (String) -> Unit = {},
    /** §112.1: tapping a merged-forward card opens its record detail. */
    onOpenMergedRecord: (LocalGroupMessage) -> Unit = {},
    onVote: (LocalGroupMessage, List<Int>) -> Unit = { _, _ -> },
    onClosePoll: (LocalGroupMessage) -> Unit = {},
    onJoinChain: (LocalGroupMessage, String) -> Unit = { _, _ -> },
    onLeaveChain: (LocalGroupMessage) -> Unit = {},
    onCloseChain: (LocalGroupMessage) -> Unit = {},
    onOpenLocation: (com.tuxunchat.android.data.LocationData) -> Unit = {},
    /** §74.7: the host's own-bubble colour paint, threaded to each bubble. */
    ownBubblePaint: com.tuxunchat.android.util.OwnBubbleColors.Paint? = null,
    myProfile: Profile? = null,
    /** §98.3: the member rows — the bubble name row reads the
     * sender's role and mute state from here. */
    members: List<com.tuxunchat.android.data.GroupMemberRow> = emptyList(),
    jumpMessageId: String? = null,
    onJumpHandled: () -> Unit = {},
    // §110: message pinning — ids for the bubble menu state and
    // the store calls (the bar and sheet live in the host).
    pinnedIds: Set<String> = emptySet(),
    onPinEntry: (com.tuxunchat.android.data.PinnedEntry) -> Unit = {},
    onUnpinEntry: (String) -> Unit = {},
    // §113: message editing — the host screen's folded edit map
    // (target id -> replacement text) and edit-row ids, plus the
    // action that opens edit mode for a row. New params before the
    // lambda params (trailing-lambda rule).
    editMap: Map<String, com.tuxunchat.android.data.MessageEditLogic.EditedBody> = emptyMap(),
    editRowIds: Set<String> = emptySet(),
    onEdit: (LocalGroupMessage) -> Unit = {},
    // §116: re-editing after a recall — the host screen's
    // recalled-text snapshots by message id, plus the action that
    // fills the input with one. New params before the lambda
    // params (trailing-lambda rule).
    reeditTexts: Map<String, String> = emptyMap(),
    // §118.1: ids that render as a centred system line (recall /
    // burn-set / mute / pat) — the separator-compaction rule
    // reads this set. Before the lambda params.
    centeredIds: Set<String> = emptySet(),
    // §126.1: whether the conversation's burn timer is on — the
    // session has no multi-select entry while it is (§112.5⑥).
    // A value param before the last lambda (trailing-lambda rule).
    burnSessionActive: Boolean = false,
    // §172.3: bot member ids for the robot marker. Value param
    // before the last lambda (trailing-lambda rule).
    botMemberIds: Set<String> = emptySet(),
    onReedit: (LocalGroupMessage) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    // §108: text selection state — at most one message selecting
    // at a time; null means no selection anywhere. Driven by the
    // bubbles' onTextSelectionChange; a collapsed range clears it.
    var textSelection by remember {
        mutableStateOf<com.tuxunchat.android.ui.chats.MessageTextSelection?>(null)
    }
    fun dismissTextSelection() {
        textSelection = null
    }
    // §108: the Back key exits selection (multi-select has its own
    // BackHandler in the host screen; the two modes are mutually
    // exclusive, so they never fight over the key).
    androidx.activity.compose.BackHandler(enabled = textSelection != null) {
        textSelection = null
    }
    val memberFallbackName = stringResource(
        com.tuxunchat.android.R.string.group_member_fallback
    )
    val timeLabels = com.tuxunchat.android.ui.common.rememberTimeLabels()
    // §113: edit rows never enter the timeline — the fold shows
    // the new text on the target row itself.
    val timeline = remember(messages, editRowIds) {
        GroupLogic.buildTimeline(
            messages.filter { it.id !in editRowIds },
            ZoneId.systemDefault(), System.currentTimeMillis(), timeLabels
        )
    }
    // §118.1: the display order (newest first) — the separator
    // rule and the jump target both index into this list.
    val reversedTimeline = timeline.asReversed()
    // §118.1: centred rows stacked next to another centred row
    // render their system lines compact (the blank-band fix).
    fun isCenteredItem(other: GroupLogic.GroupTimelineItem?): Boolean = when (other) {
        is GroupLogic.GroupTimelineItem.Separator -> true
        is GroupLogic.GroupTimelineItem.Entry -> other.message.id in centeredIds
        else -> false
    }
    val compactCenteredIds = remember(reversedTimeline, centeredIds) {
        reversedTimeline.mapIndexedNotNull { index, item ->
            val entry = item as? GroupLogic.GroupTimelineItem.Entry
                ?: return@mapIndexedNotNull null
            if (entry.message.id !in centeredIds) return@mapIndexedNotNull null
            if (isCenteredItem(reversedTimeline.getOrNull(index - 1)) ||
                isCenteredItem(reversedTimeline.getOrNull(index + 1))
            ) {
                entry.message.id
            } else {
                null
            }
        }.toSet()
    }
    val initialIds = remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(messages) {
        if (initialIds.value == null) {
            initialIds.value = messages.map { it.id }.toSet()
        }
    }
    val seen = initialIds.value
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var highlightId by remember { mutableStateOf<String?>(null) }

    // §55.3 F8: my own newest message always lands in view — even
    // when I hit send while scrolled up reading history. The first
    // composition only records the id (the list opens at the bottom
    // anyway, and a history jump must not be fought); arrivals from
    // others never yank the list.
    val newestEntry = timeline
        .filterIsInstance<GroupLogic.GroupTimelineItem.Entry>()
        .lastOrNull()
    var lastNewestId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(newestEntry?.message?.id) {
        val entry = newestEntry ?: return@LaunchedEffect
        val previous = lastNewestId
        lastNewestId = entry.message.id
        if (previous != null && previous != entry.message.id &&
            entry.message.senderId == myId
        ) {
            listState.scrollToItem(0)
        }
    }

    /** Scrolls to [messageId] and pulses it; false when absent. */
    fun locateMessage(messageId: String): Boolean {
        val reversed = timeline.asReversed()
        val index = reversed.indexOfFirst {
            it is GroupLogic.GroupTimelineItem.Entry && it.message.id == messageId
        }
        if (index < 0) return false
        scope.launch {
            listState.animateScrollToItem(index)
            highlightId = messageId
            kotlinx.coroutines.delay(1200)
            if (highlightId == messageId) highlightId = null
        }
        return true
    }

    fun locateQuote(quotedId: String) {
        if (!locateMessage(quotedId)) onQuoteMissing()
    }

    // §29.2: a jump handed over from the group history pages —
    // same settle discipline as the one-to-one list.
    var jumpSettled by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(jumpMessageId, timeline) {
        val target = jumpMessageId ?: return@LaunchedEffect
        if (jumpSettled == target) return@LaunchedEffect
        if (timeline.isNotEmpty() && locateMessage(target)) {
            jumpSettled = target
            onJumpHandled()
        }
    }
    // §110: a settled jump must not block a repeat jump to the
    // same message — the pin bar re-sends the same id on every
    // tap, so clear the marker once no target is pending.
    LaunchedEffect(jumpMessageId) {
        if (jumpMessageId == null) jumpSettled = null
    }
    LaunchedEffect(jumpMessageId) {
        val target = jumpMessageId ?: return@LaunchedEffect
        kotlinx.coroutines.delay(2000)
        if (jumpSettled != target) {
            jumpSettled = target
            onQuoteMissing()
            onJumpHandled()
        }
    }

    LazyColumn(
        state = listState,
        reverseLayout = true,
        // §108: selection locks the scroll (WeChat), and a tap on
        // the list's empty area dismisses the selection — bubbles
        // eat their own taps first, so only empty space reaches here.
        userScrollEnabled = textSelection == null,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
            .clickable(
                enabled = textSelection != null,
                indication = null,
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            ) { textSelection = null },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(reversedTimeline, key = { _, item -> item.key }) { index, item ->
            when (item) {
                is GroupLogic.GroupTimelineItem.Separator -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            // §118.1: a separator stacked on a
                            // centred row takes 2 dp, not 8 dp
                            // (the blank-band fix).
                            vertical = if (
                                isCenteredItem(reversedTimeline.getOrNull(index - 1)) ||
                                isCenteredItem(reversedTimeline.getOrNull(index + 1))
                            ) 2.dp else 8.dp
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Text(
                            item.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                is GroupLogic.GroupTimelineItem.Entry ->
                    com.tuxunchat.android.ui.chats.SelectableRow(
                        // §58.1: system lines (recall placeholder,
                        // pat), unsettled rows and undecryptable
                        // text rows never grow a checkbox.
                        active = multiSelect && item.message.id in selectableIds,
                        selected = item.message.id in selectedIds,
                        onToggle = { onToggleSelect(item.message) }
                    ) {
                        GroupMessageBubble(
                            app = app,
                            message = item.message,
                            mine = item.message.isMine(myId),
                            ownBubblePaint = ownBubblePaint,
                            pollTally = pollTallies[item.message.id],
                            chainState = chainStates[item.message.id],
                            avatarPathOf = { userId -> senderProfiles[userId]?.avatarPath },
                            nameOf = { userId ->
                                groupNicknames[userId]
                                    ?: senderProfiles[userId]?.let {
                                        app.displayName(it)
                                    }
                                    ?: if (userId == myId) {
                                        myName
                                    } else {
                                        memberFallbackName
                                    }
                            },
                            onVote = { selection ->
                                onVote(item.message, selection)
                            },
                            onClosePoll = { onClosePoll(item.message) },
                            onJoinChain = { text ->
                                onJoinChain(item.message, text)
                            },
                            onLeaveChain = { onLeaveChain(item.message) },
                            onCloseChain = { onCloseChain(item.message) },
                            onOpenLocation = onOpenLocation,
                            packetStates = packetStates,
                            onOpenPacket = onOpenPacket,
                            collectionStates = collectionStates,
                            onOpenCollection = onOpenCollection,
                            memberCount = members.size,
                            onOpenMergedRecord = onOpenMergedRecord,
                            sender = senderProfiles[item.message.senderId],
                            senderMember = members.firstOrNull {
                                it.userId == item.message.senderId
                            },
                            senderIsBot =
                                item.message.senderId in botMemberIds,
                            myName = myName,
                            hasKey = hasKey,
                            fresh = seen != null && item.message.isMine(myId) &&
                                item.message.id !in seen,
                            highlighted = item.message.id == highlightId,
                            // §118.1: compact system lines when this
                            // row is stacked on another centred row.
                            compactSystemLine = item.message.id in compactCenteredIds,
                            // §126.1: the session timer state threads
                            // through to the bubble's multi-select gate.
                            burnSessionActive = burnSessionActive,
                            // §108: text selection wiring (one active
                            // selection per list, keyed by message id).
                            textSelection = textSelection?.takeIf {
                                it.messageId == item.message.id
                            }?.selection,
                            selectionActive = textSelection != null,
                            // §118.1: the menu-open arbitration
                            // reads the live selection state.
                            isTextSelectionActive = { textSelection != null },
                            multiSelect = multiSelect,
                            onTextSelectionChange = { range ->
                                textSelection = if (range.collapsed) {
                                    null
                                } else {
                                    com.tuxunchat.android.ui.chats.MessageTextSelection(
                                        item.message.id, range
                                    )
                                }
                            },
                            onDismissTextSelection = { dismissTextSelection() },
                            onRetry = { onRetry(item.message) },
                            onDelete = { onDelete(item.message) },
                            onOpenImage = onOpenImage,
                            onQuote = onQuote,
                            onLocateQuote = { quotedId -> locateQuote(quotedId) },
                            onForward = onForward,
                            onFavorite = onFavorite,
                            onOpenVideo = onOpenVideo,
                            onMultiSelect = onMultiSelect,
                            onRecall = { onRecall(item.message) },
                            // §110: message pinning.
                            isPinned = item.message.id in pinnedIds,
                            onPin = { entry -> onPinEntry(entry) },
                            onUnpin = { onUnpinEntry(item.message.id) },
                            // §113: the folded edit for this row +
                            // the action that opens edit mode.
                            editedBody = editMap[item.message.id]?.body,
                            onEdit = onEdit,
                            // §116: this row's recalled-text snapshot
                            // + the action that fills the input with it.
                            reeditText = reeditTexts[item.message.id],
                            onReedit = { onReedit(item.message) },
                            onPatAvatar = { onPatAvatar(item.message) },
                            onPatSelf = onPatSelf,
                            onAddSticker = { onAddSticker(item.message) },
                            onOpenCardProfile = onOpenCardProfile,
                            onRemind = onRemind,
                            groupNicknames = groupNicknames,
                            mentionNames = mentionNames,
                            myProfile = myProfile
                        )
                    }
            }
        }
    }
}

/** Spring pop-in for freshly sent bubbles (same motion as §3). */
@Composable
private fun PopIn(fresh: Boolean, content: @Composable () -> Unit) {
    val scale = remember { Animatable(if (fresh) 0.8f else 1f) }
    val alpha = remember { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(fresh) {
        if (fresh) {
            launch { scale.animateTo(1f, spring(dampingRatio = 0.6f)) }
            alpha.animateTo(1f)
        }
    }
    Box(
        modifier = Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            this.alpha = alpha.value
        }
    ) { content() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupMessageBubble(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    mine: Boolean,
    // §74.7: the host's resolved own-bubble paint, if a colour
    // is chosen; null keeps the theme colour.
    ownBubblePaint: com.tuxunchat.android.util.OwnBubbleColors.Paint? = null,
    sender: Profile?,
    myName: String,
    hasKey: Boolean,
    fresh: Boolean,
    highlighted: Boolean = false,
    // §118.1: this row renders its system lines compact when it
    // sits next to another centred row (the host screen decides
    // per row). Before the lambda params (trailing-lambda rule).
    compactSystemLine: Boolean = false,
    // §126.1: while the conversation's burn timer is on, the
    // session has no multi-select entry (§112.5⑥). Before the
    // lambda params (trailing-lambda rule).
    burnSessionActive: Boolean = false,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpenImage: () -> Unit,
    onQuote: (com.tuxunchat.android.data.QuoteData) -> Unit = {},
    onLocateQuote: (String) -> Unit = {},
    onForward: (LocalGroupMessage) -> Unit = {},
    onFavorite: (LocalGroupMessage) -> Unit = {},
    onOpenVideo: () -> Unit = {},
    onMultiSelect: (LocalGroupMessage) -> Unit = {},
    onRecall: () -> Unit = {},
    onPatAvatar: () -> Unit = {},
    onPatSelf: () -> Unit = {},
    onAddSticker: () -> Unit = {},
    onOpenCardProfile: (String) -> Unit = {},
    onRemind: (LocalGroupMessage) -> Unit = {},
    groupNicknames: Map<String, String> = emptyMap(),
    mentionNames: Map<String, String> = emptyMap(),
    myProfile: Profile? = null,
    // §76.3/§76.4: the aggregated card state for a poll/chain
    // header row, computed by the host from every data row.
    pollTally: com.tuxunchat.android.data.GroupFunLogic.PollTally? = null,
    chainState: com.tuxunchat.android.data.GroupFunLogic.ChainState? = null,
    nameOf: (String) -> String = { it },
    /** §111.1: the roster avatar path for a member id (null = no photo yet). */
    avatarPathOf: (String) -> String? = { null },
    onVote: (List<Int>) -> Unit = {},
    onClosePoll: () -> Unit = {},
    onJoinChain: (String) -> Unit = {},
    onLeaveChain: () -> Unit = {},
    onCloseChain: () -> Unit = {},
    // §76.6: tap on a location bubble opens the in-app map page.
    onOpenLocation: (com.tuxunchat.android.data.LocationData) -> Unit = {},
    /** §86.4: packet-card states by packet id (the TCPay cache — server reads). */
    packetStates: Map<String, com.tuxunchat.android.data.TcpayRepository.PacketState> = emptyMap(),
    /** §86.4: tapping a packet card opens its claim sheet. */
    onOpenPacket: (String) -> Unit = {},
    /** §121.9: collection-card details by collection id + the tap target. */
    collectionStates: Map<String, com.tuxunchat.android.data.TcpayRepository.CollectionDetail> = emptyMap(),
    onOpenCollection: (String) -> Unit = {},
    /** §121.9: the group size — the collection card's denominator before its detail lands. */
    memberCount: Int = 0,
    /** §112.1: tapping a merged-forward card opens its record detail. */
    onOpenMergedRecord: (LocalGroupMessage) -> Unit = {},
    /** §98.3: the sender's member row — the name row renders the
     * same role chip and current mute line as the member list.
     * Null when the sender is no longer a member: the name then
     * renders bare, no badge invented. */
    senderMember: com.tuxunchat.android.data.GroupMemberRow? = null,
    /** §172.3: the sender is a registered AI bot — the name
     * row carries the non-removable bot marker. Before the
     * lambda params (trailing-lambda rule). */
    senderIsBot: Boolean = false,
    /**
     * §110: message pinning — [isPinned] is true when this row is
     * pinned in this conversation; [onPin] carries the entry the
     * bubble snapshots at pin time, [onUnpin] unpins this row
     * (group bubbles use no-arg closures, like onRecall).
     * New params go before the lambda params below
     * (trailing-lambda rule).
     */
    isPinned: Boolean = false,
    onPin: (com.tuxunchat.android.data.PinnedEntry) -> Unit = {},
    onUnpin: () -> Unit = {},
    /**
     * §113: message editing — [editedBody] is this row's folded
     * replacement text from the host screen's edit map (null =
     * not edited); [onEdit] opens the edit mode for this row.
     * New params go before the lambda params below
     * (trailing-lambda rule).
     */
    editedBody: String? = null,
    onEdit: (LocalGroupMessage) -> Unit = {},
    /**
     * §116: re-editing after a recall — [reeditText] is this
     * row's recalled-text snapshot from the host screen's store
     * (null = none was captured); [onReedit] fills the input
     * with it. New params go before the lambda params below
     * (trailing-lambda rule).
     */
    reeditText: String? = null,
    onReedit: () -> Unit = {},
    /**
     * §108: text selection (WeChat-style). [textSelection] is the
     * range this message holds (null = not selecting);
     * [selectionActive] is true while any message in the list is
     * selecting; [multiSelect] disables selection while the list
     * is in multi-select mode; [onTextSelectionChange] reports
     * this message's new range; [onDismissTextSelection] clears
     * the list's selection. New value params go before the lambda
     * params (trailing-lambda rule).
     */
    textSelection: androidx.compose.ui.text.TextRange? = null,
    selectionActive: Boolean = false,
    // §118.1: the menu-open arbitration (§118.8) reads the live
    // selection through this supplier — a snapshot would go stale
    // between the press and the 120 ms delay.
    isTextSelectionActive: () -> Boolean = { selectionActive },
    multiSelect: Boolean = false,
    onTextSelectionChange: (androidx.compose.ui.text.TextRange) -> Unit = {},
    onDismissTextSelection: () -> Unit = {}
) {
    val clipboard = LocalClipboardManager.current
    val bubbleContext = LocalContext.current
    val bubbleScope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    // §118.1: the menu-open arbitration (§118.8) — the menu waits
    // 120 ms after the long-press and opens only if no text
    // selection is live then. One helper for all six long-press
    // sites (the bubble frame + the five content types).
    fun openMenuArbitrated() {
        bubbleScope.launch {
            kotlinx.coroutines.delay(
                com.tuxunchat.android.util.LongPressArbitration.MENU_OPEN_ARBITRATION_DELAY_MS
            )
            if (com.tuxunchat.android.util.LongPressArbitration.shouldOpenMenu(
                    isTextSelectionActive()
                )
            ) {
                menuOpen = true
            }
        }
    }
    // §118.1: system lines render compact when this row sits next
    // to another centred row (the host screen decides per row).
    @Composable
    fun centeredLine(text: String) =
        com.tuxunchat.android.ui.chats.SystemLine(text, compact = compactSystemLine)
    // Translation (§59.6): in-memory only, same as the 1:1 bubble.
    var translation by remember(message.id) { mutableStateOf<String?>(null) }
    var translating by remember(message.id) { mutableStateOf(false) }
    var translationShown by remember(message.id) { mutableStateOf(true) }
    val decoded: com.tuxunchat.android.data.TextEnvelope.Decoded? =
        if (!message.isImage() && !message.isVoice() && !message.isVideo()) {
            remember(message.id, message.ciphertext, hasKey) {
                app.groups.decryptEnvelope(message)
            }
        } else {
            null
        }
    // §113: the displayed body is the folded edit when one
    // exists — copy / translate / quote / text selection all read
    // `plain`, so they follow the edited text for free.
    val plain: String? = editedBody ?: decoded?.body
    // Audit P11: same remember treatment as the one-to-one bubble.
    val forwarded = remember(message.id, message.ciphertext, decoded) {
        when {
            message.isVideo() ->
                app.messageCrypto.parseGroupVideoPayload(message.ciphertext)?.forwarded == true
            message.isVoice() ->
                app.messageCrypto.parseGroupVoicePayload(message.ciphertext)?.forwarded == true
            message.isImage() ->
                app.messageCrypto.parseGroupImagePayload(message.ciphertext)?.forwarded == true
            else -> decoded?.forwarded == true
        }
    }
    val actionable = !message.pending && !message.failed
    // §76.3: poll/chain headers are interactive cards — quoting
    // one shows only its label, but forwarding would re-seal the
    // structured envelope into another tally, so forward and
    // favorite stay off for them.
    // §86.1: a packet card is a claim credential — forward,
    // favorite, copy, recall and translate stay off for it too.
    // §112.1: a merged record is not re-forwarded and not a
    // keepsake, for the same reasons as on the one-to-one side.
    val isFunHeader = decoded?.isPoll == true || decoded?.isChain == true
    val canQuote = actionable &&
        (message.isImage() || message.isVoice() || message.isVideo() || decoded != null)
    val canForward = canQuote && !isFunHeader && decoded?.isPacket != true &&
        decoded?.isMergeForward != true
    // Favorites have no video kind (§13.1), so video is forward-only.
    val canFavorite = actionable && !isFunHeader && decoded?.isPacket != true &&
        decoded?.isMergeForward != true &&
        // §126.2: a burning row must never be favorited — the
        // favorites copy would outlive the burn.
        com.tuxunchat.android.data.BurnGates.canFavorite(message.burnSeconds) &&
        (message.isImage() || message.isVoice() || decoded != null)

    fun quoteData(): com.tuxunchat.android.data.QuoteData =
        com.tuxunchat.android.data.QuoteData(
            messageId = message.id,
            senderName = if (mine) myName else sender?.shownName ?: com.tuxunchat.android.data.DisplayNames.UNKNOWN,
            summary = com.tuxunchat.android.data.TextEnvelope.summarize(
                isVoice = message.isVoice(),
                isImage = message.isImage(),
                textBody = plain,
                isVideo = message.isVideo(),
                hasSpoiler = decoded?.hasSpoiler == true,
                // §86.1: quoting a packet card quotes its kind
                // label, never the blessing.
                kind = decoded?.kind
            )
        )

    // System lines first (§17.6): recalls and pats are not bubbles.
    if (message.isRecalled) {
        // §59.15: same note-aware rendering as the 1:1 bubble —
        // the recaller's decoration wraps the fact segment, which
        // renders in the viewer's language.
        val senderLabel = groupNicknames[message.senderId] ?: sender?.shownName
            ?: stringResource(com.tuxunchat.android.R.string.group_member_fallback)
        val noteParts = message.recallNote?.let {
            com.tuxunchat.android.data.RecallNoteLogic.splitStored(it)
        }
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            // §116: the recall line and its "Edit again" button
            // share one centred column — the button only shows
            // for my own recalled plain text with a snapshot on
            // file (groups have no temp rooms, so tempRoom is
            // false here by construction).
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                centeredLine(
                    text = when {
                        noteParts != null ->
                            com.tuxunchat.android.data.RecallNoteLogic.renderLine(
                                if (mine) {
                                    stringResource(com.tuxunchat.android.R.string.chat_recall_you_name)
                                } else {
                                    senderLabel
                                },
                                noteParts.first,
                                stringResource(com.tuxunchat.android.R.string.chat_recall_fact),
                                noteParts.second
                            )
                        message.recallNote != null -> message.recallNote
                        mine -> stringResource(com.tuxunchat.android.R.string.chat_recalled_self)
                        else -> stringResource(
                            com.tuxunchat.android.R.string.chat_recalled_other,
                            senderLabel
                        )
                    }
                )
                if (com.tuxunchat.android.data.RecalledTextsLogic.canShowReedit(
                        mine,
                        message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                        message.recalledAt,
                        message.burnSeconds,
                        false,
                        reeditText
                    )
                ) {
                    androidx.compose.material3.TextButton(onClick = onReedit) {
                        androidx.compose.material3.Text(
                            stringResource(com.tuxunchat.android.R.string.chat_reedit),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
        return
    }
    if (decoded?.isBurnSet == true) {
        // §59.16: the burn-timer change line, same wording as 1:1.
        val seconds = decoded.burnSeconds ?: 0
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            centeredLine(
                text = if (seconds > 0) {
                    stringResource(
                        com.tuxunchat.android.R.string.chat_burn_set_by,
                        decoded.burnFrom ?: "",
                        com.tuxunchat.android.ui.chats.burnDurationLabel(seconds)
                    )
                } else {
                    stringResource(
                        com.tuxunchat.android.R.string.chat_burn_off_by,
                        decoded.burnFrom ?: ""
                    )
                }
            )
        }
        return
    }
    if (decoded?.isMuteNotice == true) {
        // §97.2: the mute / unmute line, same shape as the
        // burn-set line — the target name is a snapshot, the
        // line never names the admin.
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            centeredLine(
                text = stringResource(
                    if (decoded.kind ==
                        com.tuxunchat.android.data.TextEnvelope.KIND_MUTESET
                    ) {
                        com.tuxunchat.android.R.string.group_mute_set_notice
                    } else {
                        com.tuxunchat.android.R.string.group_mute_lift_notice
                    },
                    decoded.muteTarget ?: ""
                )
            )
        }
        return
    }
    if (decoded?.isBotJoin == true) {
        // §172.3: the bot-join informed-consent line, same
        // shape as the mute line — the bot name is a snapshot
        // from the inviter client.
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            centeredLine(
                text = stringResource(
                    com.tuxunchat.android.R.string.group_bot_join_notice,
                    decoded.botName?.takeIf { it.isNotBlank() }
                        ?: stringResource(
                            com.tuxunchat.android.R.string.group_bot_badge
                        )
                )
            )
        }
        return
    }
    if (decoded?.isPat == true) {
        val pat = decoded
        // §29.3/§76.5: same wording as the one-to-one bubbles via
        // the shared composer; the variant keeps this page's own
        // conditions (self-pat = I patted myself).
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            centeredLine(
                text = com.tuxunchat.android.ui.chats.patLineText(
                    pat,
                    when {
                        mine && pat.patTargetId == message.senderId ->
                            com.tuxunchat.android.ui.chats.PatVariant.SELF
                        pat.patTargetId != null && pat.patTargetId != message.senderId &&
                            pat.patTargetId == myProfile?.id ->
                            com.tuxunchat.android.ui.chats.PatVariant.YOU
                        else -> com.tuxunchat.android.ui.chats.PatVariant.OTHER
                    }
                )
            )
        }
        return
    }

    // §76.3/§76.4: poll & chain data rows render nothing (the
    // header card carries the state); headers render their card.
    if (decoded?.isGroupDataRow == true) {
        Box(Modifier.size(0.dp))
        return
    }
    if (decoded?.isPoll == true) {
        GroupPollCard(
            decoded = decoded,
            tally = pollTally,
            mine = mine,
            myId = myProfile?.id,
            onVote = onVote,
            onClosePoll = onClosePoll
        )
        return
    }
    if (decoded?.isPacket == true) {
        // §86.4: the TCPay packet card. Its state comes from the
        // host screen's server reads; the kind, skin and blessing
        // are envelope snapshots. Tapping opens the claim sheet —
        // the card itself never claims.
        val packetId = decoded.packetId
        com.tuxunchat.android.ui.chats.PacketCard(
            mine = mine,
            senderName = nameOf(message.senderId),
            kind = com.tuxunchat.android.data.TcpayLogic.packetKindOf(
                decoded.packetKind
            ),
            skin = if (decoded.isGift) {
                com.tuxunchat.android.data.TcpayLogic.GiftSkin.ofKey(
                    decoded.packetSkin
                )
            } else {
                null
            },
            blessing = decoded.packetBlessing,
            state = packetId?.let { packetStates[it] },
            onOpen = { packetId?.let { onOpenPacket(it) } },
            senderAvatarPath = avatarPathOf(message.senderId),
            senderUsername = sender?.username ?: ""
        )
        return
    }
    if (decoded?.isCollection == true) {
        // §121.9: the group-collection card. The title and amount
        // are envelope snapshots; the paid count and status come
        // from the host screen's detail read (unknown until it
        // lands — the card then shows 0 paid, still tappable).
        val collectionId = decoded.collectionId
        val detail = collectionId?.let { collectionStates[it] }
        com.tuxunchat.android.ui.tcpay.CollectionCard(
            title = decoded.collectionTitle ?: "",
            amountEach = decoded.collectionAmount ?: 0L,
            paidCount = detail?.paidCount ?: 0,
            memberCount = detail?.memberCount ?: memberCount,
            status = detail?.status ?: "active",
            onOpen = { collectionId?.let { onOpenCollection(it) } }
        )
        return
    }
    if (decoded?.isChain == true) {
        GroupChainCard(
            decoded = decoded,
            state = chainState
                ?: com.tuxunchat.android.data.GroupFunLogic.ChainState(),
            myId = myProfile?.id,
            initiatorId = message.senderId,
            nameOf = nameOf,
            avatarPathOf = avatarPathOf,
            onJoinChain = onJoinChain,
            onLeaveChain = onLeaveChain,
            onCloseChain = onCloseChain
        )
        return
    }
    if (decoded?.isMergeForward == true) {
        // §112.1: the merged-forward record card (shared with the
        // one-to-one bubble) — tapping opens the record detail.
        com.tuxunchat.android.ui.chats.MergeForwardCard(
            decoded = decoded,
            senderName = nameOf(message.senderId),
            senderAvatarPath = avatarPathOf(message.senderId),
            senderUsername = sender?.username ?: "",
            onOpenRecord = { onOpenMergedRecord(message) }
        )
        return
    }

    val bubbleShape = if (mine) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
    }
    // §74.7: same own-paint treatment as the 1:1 bubble —
    // background from the preset, body colours follow it.
    val ownPaint = if (mine) ownBubblePaint else null
    val bodyVariantColor = ownPaint?.content?.copy(alpha = 0.75f)
        ?: MaterialTheme.colorScheme.onSurfaceVariant
    val baseBubbleColor = if (mine) {
        ownPaint?.background ?: MaterialTheme.colorScheme.primaryContainer
    } else {
        // §28.3: same layering fix as the one-to-one bubbles — the
        // card tone, not the page-ground tone.
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val bubbleColor by androidx.compose.animation.animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            baseBubbleColor
        },
        label = "groupBubbleHighlight"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!mine && sender != null) {
            Box(
                modifier = Modifier
                    .padding(end = 8.dp)
                    .combinedClickable(
                        onClick = {},
                        onDoubleClick = {
                            app.haptics.perform(HapticLevel.L1)
                            onPatAvatar()
                        }
                    )
            ) {
                AvatarBlock(
                    displayName = groupNicknames[message.senderId] ?: sender.shownName,
                    username = sender.username,
                    size = 32,
                    avatarPath = sender.avatarPath
                )
            }
        }
        if (mine) {
            GroupSendStateMark(
                message = message,
                onRetry = onRetry,
                modifier = Modifier.padding(end = 4.dp, bottom = 2.dp)
            )
        }
        PopIn(fresh = fresh && mine) {
            Column(
                horizontalAlignment = if (mine) Alignment.End else Alignment.Start
            ) {
                if (!mine && sender != null) {
                    // §98.3: the sender's role chip (and current
                    // mute line) — the same badges as the member
                    // list. Own bubbles have no name row, so no
                    // badges there; my own mute state lives in
                    // the input bar instead.
                    val senderMutedText: String? = run {
                        val row = senderMember ?: return@run null
                        val nowMs = System.currentTimeMillis()
                        if (!row.isMuted(nowMs)) null
                        else when (val label = com.tuxunchat.android.data.GroupMuteLogic
                            .formatMutedUntil(row.mutedUntil, nowMs)
                        ) {
                            com.tuxunchat.android.data.GroupMuteLogic.MutedUntilLabel.Indefinite ->
                                stringResource(com.tuxunchat.android.R.string.gmanage_muted_indefinite)
                            is com.tuxunchat.android.data.GroupMuteLogic.MutedUntilLabel.Until ->
                                stringResource(
                                    com.tuxunchat.android.R.string.gmanage_muted_until,
                                    label.text
                                )
                            com.tuxunchat.android.data.GroupMuteLogic.MutedUntilLabel.Expired -> null
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                    ) {
                        Text(
                            groupNicknames[message.senderId] ?: sender.shownName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (senderMember != null &&
                            (senderMember.isOwner || senderMember.role == com.tuxunchat.android.data.GroupMemberRow.ROLE_ADMIN)
                        ) {
                            Spacer(Modifier.width(4.dp))
                            GroupRoleBadge(senderMember.role)
                        }
                        if (senderIsBot) {
                            Spacer(Modifier.width(4.dp))
                            GroupBotBadge()
                        }
                        if (senderMutedText != null) {
                            Text(
                                senderMutedText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                }
                Box {
                    Surface(
                        shape = bubbleShape,
                        color = bubbleColor,
                        // §74.7: children that inherit their colour
                        // (body text, spoiler layer) follow the
                        // paint; Unspecified keeps the default
                        // content colour for the background.
                        contentColor = ownPaint?.content
                            ?: androidx.compose.ui.graphics.Color.Unspecified,
                        modifier = Modifier
                            .widthIn(max = 280.dp)
                            .combinedClickable(
                                // §108: while a selection is open, any
                                // tap or long-press on a bubble only
                                // dismisses it (WeChat: tap outside the
                                // box exits selection); otherwise
                                // long-press opens the menu as before.
                                onClick = { if (selectionActive) onDismissTextSelection() },
                                onLongClick = {
                                    if (selectionActive) onDismissTextSelection()
                                    else openMenuArbitrated()
                                }
                            )
                    ) {
                        Column {
                            if (message.isVideo()) {
                                GroupVideoBubbleContent(
                                    app = app,
                                    message = message,
                                    onOpenVideo = {
                                        // §108: in selection mode a tap
                                        // only dismisses, never opens.
                                        if (selectionActive) onDismissTextSelection()
                                        else onOpenVideo()
                                    },
                                    onLongPress = { if (selectionActive) onDismissTextSelection() else openMenuArbitrated() }
                                )
                            } else if (message.isVoice()) {
                                GroupVoiceBubbleContent(
                                    app = app,
                                    message = message,
                                    mine = mine,
                                    onLongPress = { if (selectionActive) onDismissTextSelection() else openMenuArbitrated() },
                                    paint = ownPaint,
                                    selectionActive = selectionActive,
                                    onDismissTextSelection = onDismissTextSelection
                                )
                            } else if (message.isSticker()) {
                                GroupStickerBubbleContent(
                                    app = app,
                                    message = message,
                                    onLongPress = { if (selectionActive) onDismissTextSelection() else openMenuArbitrated() }
                                )
                            } else if (message.isImage()) {
                                GroupImageBubbleContent(
                                    app = app,
                                    message = message,
                                    onOpenImage = {
                                        // §108: in selection mode a tap
                                        // only dismisses, never opens.
                                        if (selectionActive) onDismissTextSelection()
                                        else onOpenImage()
                                    },
                                    onLongPress = { if (selectionActive) onDismissTextSelection() else openMenuArbitrated() }
                                )
                            } else if (decoded?.card != null) {
                                val card = decoded.card!!
                                com.tuxunchat.android.ui.chats.ContactCardContent(
                                    card = card,
                                    onClick = {
                                        // §108: in selection mode a tap
                                        // only dismisses, never opens.
                                        if (selectionActive) onDismissTextSelection()
                                        else onOpenCardProfile(card.userId)
                                    },
                                    onLongPress = { if (selectionActive) onDismissTextSelection() else openMenuArbitrated() }
                                )
                            } else if (decoded?.location != null) {
                                val loc = decoded.location!!
                                com.tuxunchat.android.ui.chats.LocationContent(
                                    location = loc,
                                    onClick = {
                                        // §108: in selection mode a tap
                                        // only dismisses, never opens.
                                        if (selectionActive) onDismissTextSelection()
                                        else onOpenLocation(loc)
                                    }
                                )
                            } else {
                                Column(
                                    modifier = Modifier.padding(
                                        horizontal = 14.dp, vertical = 10.dp
                                    )
                                ) {
                                    val quote = decoded?.quote
                                    if (quote != null) {
                                        com.tuxunchat.android.ui.chats.QuoteBlock(
                                            quote = quote,
                                            onClick = { onLocateQuote(quote.messageId) },
                                            modifier = Modifier.padding(bottom = 6.dp)
                                        )
                                    }
                                    if (plain != null) {
                                        if (decoded?.hasSpoiler == true) {
                                            // §59.18: spoiler segments
                                            // render under the particle
                                            // layer until tapped.
                                            com.tuxunchat.android.util.SpoilerText(
                                                text = plain,
                                                ranges = decoded.spoilerRanges,
                                                style = MaterialTheme.typography.bodyLarge
                                            )
                                        } else if (!multiSelect) {
                                            // §108: selectable body, same
                                            // mention styling as
                                            // MentionText. A non-empty
                                            // selection first closes the
                                            // menu (belt & braces on the
                                            // gesture arbitration).
                                            com.tuxunchat.android.ui.chats.SelectableMessageText(
                                                text = com.tuxunchat.android.ui.chats
                                                    .mentionAnnotatedString(
                                                        plain,
                                                        (decoded?.mentions ?: emptyList())
                                                            .mapNotNull { mentionNames[it] },
                                                        MaterialTheme.colorScheme.onSurface,
                                                        MaterialTheme.colorScheme.primary
                                                    ),
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                selection = textSelection
                                                    ?: androidx.compose.ui.text.TextRange.Zero,
                                                onSelectionChange = { range ->
                                                    if (!range.collapsed) menuOpen = false
                                                    onTextSelectionChange(range)
                                                }
                                            )
                                        } else {
                                            com.tuxunchat.android.ui.chats.MentionText(
                                                body = plain,
                                                mentionNames =
                                                    (decoded?.mentions ?: emptyList())
                                                        .mapNotNull { mentionNames[it] }
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = if (!hasKey) {
                                                stringResource(
                                                    com.tuxunchat.android.R.string.group_no_key
                                                )
                                            } else {
                                                stringResource(
                                                    com.tuxunchat.android.R.string.chat_undecryptable
                                                )
                                            },
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = bodyVariantColor
                                        )
                                    }
                                }
                            }
                            if (editedBody != null) {
                                // §113: the "Edited" mark — a small
                                // muted line under the text, inside
                                // the bubble. Only text rows can be
                                // edited, so media bubbles never show it.
                                Text(
                                    text = stringResource(
                                        com.tuxunchat.android.R.string.chat_edited_label
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        start = 14.dp, end = 14.dp, bottom = 8.dp
                                    )
                                )
                            }
                            if (translating || (translation != null && translationShown)) {
                                Column(
                                    modifier = Modifier.padding(
                                        start = 14.dp, end = 14.dp, bottom = 8.dp
                                    )
                                ) {
                                    Text(
                                        stringResource(
                                            com.tuxunchat.android.R.string.chat_translation_label
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = if (translating) {
                                            stringResource(
                                                com.tuxunchat.android.R.string.chat_translating
                                            )
                                        } else {
                                            translation!!
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (forwarded) {
                                com.tuxunchat.android.ui.chats.ForwardedCaption(
                                    modifier = Modifier.padding(
                                        start = 14.dp, end = 14.dp, bottom = 8.dp
                                    )
                                )
                            }
                        }
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (!message.isImage() && !message.isVoice() && !message.isVideo() && plain != null && decoded?.isPacket != true) {
                            DropdownMenuItem(
                                text = { Text(stringResource(com.tuxunchat.android.R.string.chat_copy)) },
                                onClick = {
                                    menuOpen = false
                                    clipboard.setText(AnnotatedString(plain))
                                }
                            )
                        }
                        if (canForward) {
                            DropdownMenuItem(
                                text = { Text(stringResource(com.tuxunchat.android.R.string.chat_forward)) },
                                onClick = {
                                    menuOpen = false
                                    onForward(message)
                                }
                            )
                        }
                        if (canFavorite) {
                            DropdownMenuItem(
                                text = { Text(stringResource(com.tuxunchat.android.R.string.chat_favorite)) },
                                onClick = {
                                    menuOpen = false
                                    onFavorite(message)
                                }
                            )
                        }
                        if (canQuote) {
                            DropdownMenuItem(
                                text = { Text(stringResource(com.tuxunchat.android.R.string.chat_quote)) },
                                onClick = {
                                    menuOpen = false
                                    onQuote(quoteData())
                                }
                            )
                        }
                        if (mine && com.tuxunchat.android.data.RecallLogic.canRecall(
                                true, message.createdMs, message.recalledAt,
                                System.currentTimeMillis()
                            ) && decoded?.isPacket != true
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(com.tuxunchat.android.R.string.chat_recall)) },
                                onClick = {
                                    menuOpen = false
                                    onRecall()
                                }
                            )
                        }
                        // §113: edit — own plain text inside the
                        // 5-minute window only (MessageEditLogic
                        // owns the gate; group rows have no temp
                        // room, so tempRoom is false here).
                        if (actionable && com.tuxunchat.android.data.MessageEditLogic.canEdit(
                                mine,
                                message.msgType == com.tuxunchat.android.data.MessageRow.TYPE_TEXT,
                                decoded,
                                message.createdMs,
                                message.recalledAt,
                                message.burnSeconds,
                                false,
                                message.pending,
                                message.failed,
                                System.currentTimeMillis()
                            )
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(com.tuxunchat.android.R.string.chat_edit)) },
                                onClick = {
                                    menuOpen = false
                                    onEdit(message)
                                }
                            )
                        }
                        if (message.isImage() && !message.isSticker() && actionable) {
                            DropdownMenuItem(
                                text = { Text(stringResource(com.tuxunchat.android.R.string.chat_add_sticker)) },
                                onClick = {
                                    menuOpen = false
                                    onAddSticker()
                                }
                            )
                        }
                        // §109: translation is plain-text only
                        // (`Decoded.isPlainText` — kind == null);
                        // the old per-kind exclusion list is retired
                        // (it missed cards, locations, polls, chains
                        // and share rows — all carry a kind). The
                        // `plain != null` stays: it is redundant
                        // (isPlainText already implies a decoded
                        // body) but the compiler needs it to
                        // smart-cast plain for translate below.
                        if (actionable && plain != null && decoded?.isPlainText == true) {
                            // §59.6: translation, on-device only —
                            // same honest degradation as the 1:1 menu.
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (translation != null) {
                                                com.tuxunchat.android.R.string.chat_translate_hide
                                            } else {
                                                com.tuxunchat.android.R.string.chat_translate
                                            }
                                        )
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    if (translation != null) {
                                        translationShown = !translationShown
                                    } else if (!translating) {
                                        translating = true
                                        bubbleScope.launch {
                                            val target =
                                                java.util.Locale.getDefault().toLanguageTag()
                                            translation = if (app.translator.available()) {
                                                app.translator.translate(plain, target)
                                                    ?: bubbleContext.getString(
                                                        com.tuxunchat.android.R.string.chat_translate_failed
                                                    )
                                            } else {
                                                bubbleContext.getString(
                                                    com.tuxunchat.android.R.string.chat_translate_unavailable
                                                )
                                            }
                                            translationShown = true
                                            translating = false
                                        }
                                    }
                                }
                            )
                        }
                        if (actionable) {
                            // §59.10: remind me to come back to this one.
                            DropdownMenuItem(
                                text = { Text(stringResource(com.tuxunchat.android.R.string.chat_remind)) },
                                onClick = {
                                    menuOpen = false
                                    onRemind(message)
                                }
                            )
                        }
                        // §110: pin / unpin — actionable rows only,
                        // never burn messages (they vanish on their
                        // own) and never recalled rows (they render
                        // as system lines already; the gate is
                        // belt-and-braces).
                        if (actionable && !message.isRecalled && message.burnSeconds == null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (isPinned) {
                                                com.tuxunchat.android.R.string.chat_unpin
                                            } else {
                                                com.tuxunchat.android.R.string.chat_pin
                                            }
                                        )
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    if (isPinned) {
                                        onUnpin()
                                    } else {
                                        onPin(
                                            com.tuxunchat.android.data.PinnedMessagesLogic.entryOf(
                                                message.id, message.senderId, quoteData()
                                            )
                                        )
                                    }
                                }
                            )
                        }
                        // §126.1: no multi-select entry while the
                        // session timer is on, and never for a row
                        // that is itself still burning.
                        if (actionable && com.tuxunchat.android.data.BurnGates.canMultiSelect(
                                burnSessionActive, message.burnSeconds
                            )
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(com.tuxunchat.android.R.string.chat_multi_select)) },
                                onClick = {
                                    menuOpen = false
                                    onMultiSelect(message)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(com.tuxunchat.android.R.string.chat_delete_local)) },
                            onClick = {
                                menuOpen = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
        if (mine && myProfile != null) {
            Box(
                modifier = Modifier
                    .padding(start = 8.dp)
                    .combinedClickable(
                        onClick = {},
                        onDoubleClick = {
                            app.haptics.perform(HapticLevel.L1)
                            onPatSelf()
                        }
                    )
            ) {
                AvatarBlock(
                    displayName = myProfile.shownName,
                    username = myProfile.username,
                    size = 32,
                    avatarPath = myProfile.avatarPath,
                    localAvatarFile = if (myProfile.avatarPath == null) {
                        app.localAvatarFile()
                    } else {
                        null
                    }
                )
            }
        }
    }
}

/** Group send state: sending / failed / sent. No read state in v1 (§10). */
@Composable
private fun GroupSendStateMark(
    message: LocalGroupMessage,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when {
            message.pending -> CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 2.dp
            )
            // §47 F2: standard IconButton (see ChatBubbles §47 F1) — no
            // Modifier.size(20.dp) shrinking the retry tap target.
            message.failed -> IconButton(
                onClick = onRetry
            ) {
                Icon(
                    Icons.Filled.Error,
                    contentDescription = stringResource(R.string.chat_send_failed),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.error
                )
            }
            else -> Icon(
                Icons.Filled.Check,
                contentDescription = stringResource(com.tuxunchat.android.R.string.chat_sent),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Group voice bubble body (§11.3): same rendering as the one-to-one
 * voice bubble, fed by the group pipeline (group-key decryption and
 * the group store's played set).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupVoiceBubbleContent(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    mine: Boolean,
    onLongPress: () -> Unit = {},
    /** §74.7: the own-bubble paint when a custom colour is in force. */
    paint: com.tuxunchat.android.util.OwnBubbleColors.Paint? = null,
    /** §108: while a text selection is open, a tap only dismisses it, never plays. */
    selectionActive: Boolean = false,
    onDismissTextSelection: () -> Unit = {}
) {
    // §74.7: same treatment as the 1:1 voice content — on a
    // custom deep-colour bubble the paint's white takes the
    // place of primary / onSurfaceVariant.
    val iconTint = paint?.content ?: MaterialTheme.colorScheme.primary
    val dimColor = paint?.content?.copy(alpha = 0.75f)
        ?: MaterialTheme.colorScheme.onSurfaceVariant
    val barUnplayed = paint?.content?.copy(alpha = 0.45f)
        ?: MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val scope = rememberCoroutineScope()
    val playback by app.voicePlayer.state.collectAsState()
    val playedIds by app.groupStore.playedVoiceIds.collectAsState()
    val durationSec = remember(message.ciphertext) {
        app.messageCrypto.parseGroupVoicePayload(message.ciphertext)?.durationSec ?: 1
    }
    var bytes by remember(message.id) { mutableStateOf<ByteArray?>(null) }
    var loading by remember(message.id) { mutableStateOf(false) }
    var failed by remember(message.id) { mutableStateOf(false) }

    val isCurrent = playback.messageId == message.id
    val bars = remember(message.id, durationSec) {
        com.tuxunchat.android.util.VoiceLogic.waveform(message.id, durationSec)
    }
    val playedCount = if (isCurrent) {
        com.tuxunchat.android.util.VoiceLogic.playedBars(bars, playback.progress)
    } else {
        0
    }
    val showDot = !mine && message.id !in playedIds

    fun onTap() {
        if (isCurrent) {
            app.voicePlayer.toggle(message.id, bytesProvider = { bytes })
            return
        }
        val ready = bytes
        if (ready != null) {
            app.voicePlayer.toggle(message.id, bytesProvider = { ready })
            return
        }
        if (loading) return
        loading = true
        failed = false
        scope.launch {
            val loaded = app.groups.voicePlainBytes(message)
            loading = false
            if (loaded == null) {
                failed = true
            } else {
                bytes = loaded
                app.voicePlayer.toggle(message.id, bytesProvider = { loaded })
                // §94.3: tapping no longer marks the clip listened
                // — only playing it to the end does (the completion
                // callback wired in TuxunChatApp).
            }
        }
    }

    Box(
        modifier = Modifier
            .width(com.tuxunchat.android.util.VoiceLogic.bubbleWidthDp(durationSec).dp)
            // §108: in selection mode a tap only dismisses, never plays.
            .combinedClickable(
                onClick = { if (selectionActive) onDismissTextSelection() else onTap() },
                onLongClick = onLongPress
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            when {
                loading -> CircularProgressIndicator(
                    modifier = Modifier.size(20.dp), strokeWidth = 2.dp
                )
                failed -> Icon(
                    Icons.Filled.Error,
                    contentDescription = stringResource(R.string.chat_voice_failed),
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.error
                )
                isCurrent && playback.playing -> Icon(
                    Icons.Filled.Pause,
                    contentDescription = stringResource(R.string.chat_pause),
                    modifier = Modifier.size(22.dp),
                    tint = iconTint
                )
                else -> Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = stringResource(com.tuxunchat.android.R.string.chat_play_voice),
                    modifier = Modifier.size(22.dp),
                    tint = iconTint
                )
            }
            Spacer(Modifier.width(8.dp))
            if (failed) {
                Text(
                    stringResource(R.string.chat_voice_undecryptable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = dimColor
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp)
                ) {
                    bars.forEachIndexed { index, heightFrac ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height((5f + 15f * heightFrac).dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    if (index < playedCount) {
                                        iconTint
                                    } else {
                                        barUnplayed
                                    }
                                )
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "$durationSec″",
                    style = MaterialTheme.typography.bodyMedium,
                    color = dimColor
                )
            }
        }
        if (showDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .size(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.error)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupImageBubbleContent(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    onOpenImage: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    var retryTick by remember(message.id) { mutableIntStateOf(0) }
    var bytes by remember(message.id) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(message.id) { mutableStateOf(false) }
    val imageDescText = stringResource(R.string.chat_image_desc)

    LaunchedEffect(message.id, retryTick) {
        failed = false
        val loaded = app.groups.imagePlainBytes(message)
        if (loaded == null) {
            failed = true
        } else {
            bytes = loaded
        }
    }

    val bitmap = remember(bytes) {
        bytes?.let {
            try {
                // Audit P4: bounded decode — a full-size sticker or
                // photo in a 180dp bubble is pure memory pressure.
                ImageShrink.decodeBounded(it, 512)?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }

    Box(
        modifier = Modifier
            .size(width = 180.dp, height = 180.dp)
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(
                onClick = {
                    if (bitmap != null) {
                        // §54 F2: viewer gets the near-original 2048
                        // decode, not the bubble's 512 thumbnail.
                        val full = bytes?.let {
                            runCatching {
                                ImageShrink.decodeBounded(it, 2048)?.asImageBitmap()
                            }.getOrNull()
                        }
                        // §59.2: the viewer animates from raw bytes.
                        // §61 F7: through the single open() door.
                        ImageViewerState.open(
                            bitmap = full ?: bitmap,
                            bytes = bytes,
                            saveAllowed = true,
                            title = imageDescText,
                            secure = false
                        )
                        onOpenImage()
                    } else if (failed) {
                        retryTick++
                    }
                },
                onLongClick = onLongPress
            ),
        contentAlignment = Alignment.Center
    ) {
        when {
            // §59.2: animated images move in group bubbles too.
            bytes != null && com.tuxunchat.android.util.AnimDetect.isAnimated(bytes!!) ->
                com.tuxunchat.android.util.AnimatableImage(
                    bytes = bytes!!,
                    bound = 512,
                    contentDescription = stringResource(com.tuxunchat.android.R.string.chat_image_desc),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(180.dp)
                )
            bitmap != null -> Image(
                bitmap = bitmap,
                contentDescription = stringResource(com.tuxunchat.android.R.string.chat_image_desc),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(180.dp)
            )
            failed -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Icon(
                    Icons.Filled.BrokenImage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    stringResource(R.string.chat_image_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            else -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
    }
}

/**
 * Group video bubble body (§13.1): the one-to-one video bubble fed
 * by the group pipeline — thumbnail first, whole video only on tap,
 * decrypted in memory and handed to the shared full-screen player.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupVideoBubbleContent(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    onOpenVideo: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var retryTick by remember(message.id) { mutableIntStateOf(0) }
    var thumbBytes by remember(message.id) { mutableStateOf<ByteArray?>(null) }
    var thumbFailed by remember(message.id) { mutableStateOf(false) }
    var opening by remember(message.id) { mutableStateOf(false) }
    var openFailed by remember(message.id) { mutableStateOf(false) }
    val durationSec = remember(message.ciphertext) {
        app.messageCrypto.parseGroupVideoPayload(message.ciphertext)?.durationSec ?: 1
    }

    LaunchedEffect(message.id, retryTick) {
        thumbFailed = false
        val loaded = app.groups.videoThumbBytes(message)
        if (loaded == null) {
            thumbFailed = true
        } else {
            thumbBytes = loaded
        }
    }

    val bitmap = remember(thumbBytes) {
        thumbBytes?.let {
            try {
                // Audit P4: bounded decode for the video thumbnail.
                ImageShrink.decodeBounded(it, 512)?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }

    fun open() {
        if (opening) return
        opening = true
        openFailed = false
        scope.launch {
            val bytes = app.groups.videoPlainBytes(message)
            opening = false
            if (bytes == null) {
                openFailed = true
            } else {
                com.tuxunchat.android.ui.chats.VideoPlayerState.bytes = bytes
                onOpenVideo()
            }
        }
    }

    Box(
        modifier = Modifier
            .size(width = 220.dp, height = 165.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .combinedClickable(
                onClick = {
                    when {
                        thumbFailed -> retryTick++
                        bitmap != null -> open()
                    }
                },
                onLongClick = onLongPress
            ),
        contentAlignment = Alignment.Center
    ) {
        when {
            bitmap != null -> Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.chat_video_desc),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(165.dp)
            )
            thumbFailed -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Icon(
                    Icons.Filled.BrokenImage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    stringResource(R.string.chat_video_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            else -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
        if (bitmap != null) {
            Surface(
                shape = RoundedCornerShape(percent = 50),
                color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f),
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (opening) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = androidx.compose.ui.graphics.Color.White
                        )
                    } else {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = stringResource(R.string.chat_play_video),
                            tint = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
            ) {
                Text(
                    com.tuxunchat.android.util.VideoLimits.durationLabel(durationSec),
                    style = MaterialTheme.typography.labelSmall,
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            if (openFailed) {
                Text(
                    stringResource(R.string.chat_video_undecryptable),
                    style = MaterialTheme.typography.bodySmall,
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                )
            }
        }
    }
}

/**
 * Group sticker bubble body (§17.6): transparent, uncropped,
 * smaller than a photo — same treatment as the one-to-one side.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupStickerBubbleContent(
    app: TuxunChatApp,
    message: LocalGroupMessage,
    onLongPress: () -> Unit = {}
) {
    var retryTick by remember(message.id) { mutableIntStateOf(0) }
    var bytes by remember(message.id) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(message.id) { mutableStateOf(false) }
    // §163 F1: this bubble used to draw only the first frame of
    // an animated sticker and nothing at all on failure — no
    // spinner, no broken-image icon, no retry. Now it matches
    // the 1:1 sticker bubble and the group image bubble:
    // animated stickers move, failures show and retry on tap.
    LaunchedEffect(message.id, retryTick) {
        failed = false
        val loaded = app.groups.stickerPlainBytes(message)
        if (loaded == null) {
            failed = true
        } else {
            bytes = loaded
        }
    }
    val bitmap = remember(bytes) {
        bytes?.let {
            runCatching {
                // §54 F2: bounded 512 decode, same as the 1:1 sticker bubble.
                ImageShrink.decodeBounded(it, 512)?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(
        modifier = Modifier
            .size(120.dp)
            .combinedClickable(
                onClick = { if (failed) retryTick++ },
                onLongClick = onLongPress
            ),
        contentAlignment = Alignment.Center
    ) {
        when {
            // §163 F1: animated stickers actually move in group
            // bubbles too — same branch as the 1:1 sticker bubble
            // and the group image bubble.
            bytes != null && com.tuxunchat.android.util.AnimDetect.isAnimated(bytes!!) ->
                com.tuxunchat.android.util.AnimatableImage(
                    bytes = bytes!!,
                    bound = 512,
                    contentDescription = stringResource(R.string.main_summary_sticker),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(120.dp)
                )
            bitmap != null -> Image(
                bitmap = bitmap,
                // §39.6: match the one-to-one sticker bubble,
                // which already describes itself with this string.
                contentDescription = stringResource(R.string.main_summary_sticker),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            failed -> Icon(
                Icons.Filled.BrokenImage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
    }
}

/**
 * The poll card (§76.3): rendered in place of the header message's
 * bubble. Options show live counts from the host-computed tally;
 * single choice votes on tap, multiple choice collects a local
 * selection behind a submit button. Closed polls (deadline,
 * initiator close, or a recalled header handled earlier) render
 * results only. A ticking clock re-checks the deadline locally so
 * an open page flips to closed on time.
 */
@Composable
private fun GroupPollCard(
    decoded: com.tuxunchat.android.data.TextEnvelope.Decoded,
    tally: com.tuxunchat.android.data.GroupFunLogic.PollTally?,
    mine: Boolean,
    myId: String?,
    onVote: (List<Int>) -> Unit,
    onClosePoll: () -> Unit
) {
    val options = decoded.pollOptions
    val multi = decoded.pollMulti
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(decoded.pollExpiresMs) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(30_000)
        }
    }
    val closed = (tally?.closed ?: false) ||
        (decoded.pollExpiresMs > 0L && nowMs > decoded.pollExpiresMs)
    val counts = tally?.counts ?: options.map { 0 }
    val totalVoters = tally?.totalVoters ?: 0
    val myBallot = tally?.mySelections ?: emptyList()
    var pendingMulti by remember(decoded.pollId, myBallot) {
        mutableStateOf(myBallot.toSet())
    }
    var confirmClose by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.HowToVote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(com.tuxunchat.android.R.string.poll_card_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(
                        if (closed) {
                            com.tuxunchat.android.R.string.poll_state_closed
                        } else if (multi) {
                            com.tuxunchat.android.R.string.poll_state_multi
                        } else {
                            com.tuxunchat.android.R.string.poll_state_single
                        }
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                decoded.body,
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(10.dp))
            options.forEachIndexed { index, option ->
                val count = counts.getOrElse(index) { 0 }
                val fraction = if (totalVoters > 0) {
                    count.toFloat() / totalVoters.toFloat()
                } else {
                    0f
                }
                val picked = index in myBallot
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (picked && !closed) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .then(
                            if (closed) {
                                Modifier
                            } else {
                                Modifier.clickable {
                                    if (multi) {
                                        pendingMulti =
                                            if (index in pendingMulti) {
                                                pendingMulti - index
                                            } else {
                                                pendingMulti + index
                                            }
                                    } else if (!picked) {
                                        onVote(listOf(index))
                                    }
                                }
                            }
                        )
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (picked) {
                                Icon(
                                    Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                option,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                stringResource(
                                    com.tuxunchat.android.R.string.poll_votes,
                                    count
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(
                        com.tuxunchat.android.R.string.poll_total_voters,
                        totalVoters
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                if (!closed && multi && pendingMulti.isNotEmpty() &&
                    pendingMulti != myBallot.toSet()
                ) {
                    androidx.compose.material3.TextButton(
                        onClick = { onVote(pendingMulti.sorted()) }
                    ) {
                        Text(stringResource(com.tuxunchat.android.R.string.poll_submit))
                    }
                }
                if (!closed && mine) {
                    androidx.compose.material3.TextButton(
                        onClick = { confirmClose = true }
                    ) {
                        Text(stringResource(com.tuxunchat.android.R.string.poll_close))
                    }
                }
            }
            if (closed) {
                Text(
                    stringResource(com.tuxunchat.android.R.string.poll_closed_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    if (confirmClose) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.poll_close))
            },
            text = {
                Text(stringResource(com.tuxunchat.android.R.string.poll_close_confirm))
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        confirmClose = false
                        onClosePoll()
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.poll_close)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { confirmClose = false }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }
}

/**
 * The chain card (§76.4, reworked §111.1): the topic, the optional
 * description, the format line, then the roster — collapsed to a
 * count plus the first few avatars, expandable to the full numbered
 * list (avatar + name + line + join time). One tap joins, another
 * tap leaves; the initiator can end the chain (a frozen record
 * after that). The card is a plain Surface, never a scrolling
 * component (§106).
 */
@Composable
private fun GroupChainCard(
    decoded: com.tuxunchat.android.data.TextEnvelope.Decoded,
    state: com.tuxunchat.android.data.GroupFunLogic.ChainState,
    myId: String?,
    initiatorId: String,
    nameOf: (String) -> String,
    avatarPathOf: (String) -> String?,
    onJoinChain: (String) -> Unit,
    onLeaveChain: () -> Unit,
    onCloseChain: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var editorOpen by remember { mutableStateOf(false) }
    var closeConfirmOpen by remember { mutableStateOf(false) }
    val lines = state.lines
    val myLine = lines.firstOrNull { it.senderId == myId }
    val iAmInitiator = myId != null && myId == initiatorId
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.FormatListNumbered,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(com.tuxunchat.android.R.string.chain_card_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                if (state.closed) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(com.tuxunchat.android.R.string.chain_closed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.surfaceContainerHighest,
                                RoundedCornerShape(8.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                decoded.body,
                style = MaterialTheme.typography.titleMedium
            )
            if (!decoded.chainDesc.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    decoded.chainDesc,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (!decoded.chainFormat.isNullOrBlank()) {
                Text(
                    stringResource(
                        com.tuxunchat.android.R.string.chain_format_show,
                        decoded.chainFormat.orEmpty()
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(
                    com.tuxunchat.android.R.string.chain_joined_count,
                    lines.size
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (lines.isEmpty()) {
                Text(
                    stringResource(com.tuxunchat.android.R.string.chain_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (!expanded) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    lines.take(4).forEach { line ->
                        com.tuxunchat.android.ui.common.AvatarBlock(
                            displayName = nameOf(line.senderId),
                            username = line.senderId,
                            size = 28,
                            avatarPath = avatarPathOf(line.senderId),
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    }
                    if (lines.size > 4) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(28.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerHighest,
                                    RoundedCornerShape(8.dp)
                                )
                        ) {
                            Text(
                                "+${lines.size - 4}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    androidx.compose.material3.TextButton(
                        onClick = { expanded = true }
                    ) {
                        Text(
                            stringResource(com.tuxunchat.android.R.string.chain_view_all)
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(4.dp))
                lines.forEachIndexed { index, line ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .then(
                                if (line.senderId == myId && !state.closed) {
                                    Modifier.clickable { editorOpen = true }
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        Text(
                            "${index + 1}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(28.dp)
                        )
                        com.tuxunchat.android.ui.common.AvatarBlock(
                            displayName = nameOf(line.senderId),
                            username = line.senderId,
                            size = 28,
                            avatarPath = avatarPathOf(line.senderId),
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                nameOf(line.senderId),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (line.text.isNotBlank()) {
                                Text(
                                    line.text,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                        Text(
                            com.tuxunchat.android.data.ChatLogic.separatorLabel(
                                line.firstMs,
                                java.time.ZoneId.systemDefault(),
                                System.currentTimeMillis()
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row {
                    Spacer(Modifier.weight(1f))
                    androidx.compose.material3.TextButton(
                        onClick = { expanded = false }
                    ) {
                        Text(
                            stringResource(com.tuxunchat.android.R.string.chain_collapse)
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (iAmInitiator && !state.closed) {
                    androidx.compose.material3.TextButton(
                        onClick = { closeConfirmOpen = true },
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Text(
                            stringResource(com.tuxunchat.android.R.string.chain_close)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                androidx.compose.material3.TextButton(
                    enabled = !state.closed,
                    onClick = { editorOpen = true }
                ) {
                    Text(
                        stringResource(
                            if (state.closed) {
                                com.tuxunchat.android.R.string.chain_closed
                            } else if (myLine != null) {
                                com.tuxunchat.android.R.string.chain_edit_mine
                            } else {
                                com.tuxunchat.android.R.string.chain_join
                            }
                        )
                    )
                }
            }
        }
    }
    if (editorOpen) {
        // §111.1: the format line is only the placeholder now —
        // the old prefilled value shipped the hint itself as the
        // member's line. Submit is always enabled: an empty line
        // means "just my name".
        var text by remember {
            mutableStateOf(myLine?.text ?: "")
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editorOpen = false },
            title = {
                Text(
                    stringResource(
                        if (myLine != null) {
                            com.tuxunchat.android.R.string.chain_edit_mine
                        } else {
                            com.tuxunchat.android.R.string.chain_join
                        }
                    )
                )
            },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = {
                        Text(stringResource(com.tuxunchat.android.R.string.chain_line_label))
                    },
                    placeholder = {
                        Text(decoded.chainFormat.orEmpty())
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val value = text.trim()
                        editorOpen = false
                        onJoinChain(value)
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.chain_send)) }
            },
            dismissButton = {
                Row {
                    if (myLine != null) {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                editorOpen = false
                                onLeaveChain()
                            },
                            colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text(
                                stringResource(com.tuxunchat.android.R.string.chain_leave)
                            )
                        }
                    }
                    androidx.compose.material3.TextButton(
                        onClick = { editorOpen = false }
                    ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
                }
            }
        )
    }
    if (closeConfirmOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { closeConfirmOpen = false },
            title = {
                Text(stringResource(com.tuxunchat.android.R.string.chain_close_title))
            },
            text = {
                Text(stringResource(com.tuxunchat.android.R.string.chain_close_confirm))
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        closeConfirmOpen = false
                        onCloseChain()
                    }
                ) { Text(stringResource(com.tuxunchat.android.R.string.chain_close)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { closeConfirmOpen = false }
                ) { Text(stringResource(com.tuxunchat.android.R.string.common_cancel)) }
            }
        )
    }
}
