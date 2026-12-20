package com.tuxunchat.android.ui.me

import android.app.Activity
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.BuildConfig
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.PublicKeyFingerprint
import com.tuxunchat.android.data.ChatStorageLogic
import com.tuxunchat.android.data.DisplayNames
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.displayName
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.data.SavedAccount
import com.tuxunchat.android.data.SwitchResult
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.ui.common.RemoteImageCache
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.longPressCopy
import com.tuxunchat.android.util.ByteSize
import com.tuxunchat.android.util.DisplayNameRules
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.RingtoneLogic
import com.tuxunchat.android.util.callRingtoneTitle
import com.tuxunchat.android.util.ImageShrink
import com.tuxunchat.android.util.UiPrefs
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(
    app: TuxunChatApp,
    profile: Profile,
    onProfileUpdated: (Profile) -> Unit,
    onOpenPatSettings: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localOnly by app.settings.avatarLocalOnly.collectAsState(initial = false)

    var nameInput by remember(profile.id) { mutableStateOf(profile.displayName) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var savingName by remember { mutableStateOf(false) }
    // Profile description (§23.3): the field holds the raw text;
    // BioRules normalises on save (trim; empty stores as cleared).
    var bioInput by remember(profile.id) { mutableStateOf(profile.bio ?: "") }
    var bioError by remember { mutableStateOf<String?>(null) }
    var savingBio by remember { mutableStateOf(false) }
    // TChatID change dialog state (§21.3: once a month).
    var tchatDialogOpen by remember { mutableStateOf(false) }
    var tchatInput by remember { mutableStateOf("") }
    var tchatError by remember { mutableStateOf<String?>(null) }
    var tchatSaving by remember { mutableStateOf(false) }
    var savingAvatar by remember { mutableStateOf(false) }
    var avatarError by remember { mutableStateOf<String?>(null) }
    // Bumped after every local avatar write so the block re-reads the file.
    var avatarTick by remember { mutableIntStateOf(0) }

    fun toast(text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    val avatarUnreadable = stringResource(R.string.me_avatar_unreadable)
    val avatarSaved = stringResource(R.string.me_avatar_saved)
    val avatarLocalServer = stringResource(R.string.me_avatar_local_server)
    val avatarLocalConfig = stringResource(R.string.me_avatar_local_config)
    val avatarLocalFailed = stringResource(R.string.me_avatar_local_failed)
    val nicknameSaved = stringResource(R.string.me_nickname_saved)
    val bioSaved = stringResource(R.string.me_bio_saved)
    val bioNeedsUpgrade = stringResource(R.string.me_bio_needs_upgrade)
    val tchatSaved = stringResource(R.string.me_tchatid_saved)
    val notConfigured = stringResource(R.string.me_not_configured)

    val pickAvatar = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        savingAvatar = true
        avatarError = null
        scope.launch {
            val jpeg = ImageShrink.readAndMakeAvatar(context, uri)
            if (jpeg == null) {
                savingAvatar = false
                avatarError = avatarUnreadable
                app.haptics.perform(HapticLevel.L4)
                return@launch
            }
            // The processed photo lands on this device first, so the
            // new avatar shows instantly whatever the upload does.
            runCatching { app.localAvatarFile().writeBytes(jpeg) }
            avatarTick++
            when (val outcome = app.profileRepo.uploadAvatar(jpeg, profile.avatarPath)) {
                is MomentsOutcome.Ok -> {
                    app.settings.setAvatarLocalOnly(false)
                    RemoteImageCache.evict(profile.avatarPath ?: "")
                    onProfileUpdated(profile.copy(avatarPath = outcome.value))
                    app.haptics.perform(HapticLevel.L2)
                    toast(avatarSaved)
                }
                MomentsOutcome.NeedsUpgrade -> {
                    app.settings.setAvatarLocalOnly(true)
                    avatarError = avatarLocalServer
                    app.haptics.perform(HapticLevel.L2)
                }
                MomentsOutcome.NotConfigured -> {
                    app.settings.setAvatarLocalOnly(true)
                    avatarError = avatarLocalConfig
                    app.haptics.perform(HapticLevel.L2)
                }
                is MomentsOutcome.Failed -> {
                    app.settings.setAvatarLocalOnly(true)
                    avatarError = avatarLocalFailed.format(outcome.message)
                    app.haptics.perform(HapticLevel.L4)
                }
            }
            savingAvatar = false
        }
    }

    DetailScaffold(title = stringResource(R.string.me_profile_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        key(avatarTick) {
                            AvatarBlock(
                                displayName = profile.shownName,
                                username = profile.username,
                                size = 72,
                                avatarPath = profile.avatarPath,
                                localAvatarFile = if (profile.avatarPath == null) {
                                    app.localAvatarFile()
                                } else {
                                    null
                                },
                                modifier = Modifier.padding(end = 16.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    com.tuxunchat.android.util.SafeLaunch.launch(
                                        pickAvatar,
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly
                                        )
                                    )
                                },
                                enabled = !savingAvatar
                            ) {
                                Text(
                                    if (savingAvatar) {
                                        stringResource(R.string.me_saving)
                                    } else {
                                        stringResource(R.string.me_change_avatar)
                                    }
                                )
                            }
                            Text(
                                stringResource(R.string.me_avatar_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (localOnly) {
                        Text(
                            stringResource(R.string.me_avatar_local_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (avatarError != null) {
                        Text(
                            avatarError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(R.string.me_nickname),
                        style = MaterialTheme.typography.titleMedium
                    )
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = {
                            nameInput = it
                            nameError = null
                        },
                        label = { Text(stringResource(R.string.me_nickname)) },
                        singleLine = true,
                        isError = nameError != null,
                        supportingText = {
                            Text(
                                nameError ?: stringResource(
                                    R.string.me_nickname_hint, DisplayNameRules.MAX_LENGTH
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            when (val result = DisplayNameRules.validate(nameInput)) {
                                is DisplayNameRules.Result.Error -> {
                                    nameError = result.message
                                    app.haptics.perform(HapticLevel.L4)
                                }
                                is DisplayNameRules.Result.Ok -> {
                                    savingName = true
                                    scope.launch {
                                        when (val outcome =
                                            app.profileRepo.updateDisplayName(result.name)) {
                                            is MomentsOutcome.Ok -> {
                                                onProfileUpdated(
                                                    profile.copy(displayName = result.name)
                                                )
                                                app.haptics.perform(HapticLevel.L2)
                                                toast(nicknameSaved)
                                            }
                                            is MomentsOutcome.Failed -> {
                                                nameError = outcome.message
                                                app.haptics.perform(HapticLevel.L4)
                                            }
                                            else -> {
                                                nameError = notConfigured
                                                app.haptics.perform(HapticLevel.L4)
                                            }
                                        }
                                        savingName = false
                                    }
                                }
                            }
                        },
                        enabled = !savingName && nameInput.trim() != profile.displayName,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (savingName) {
                                stringResource(R.string.me_saving)
                            } else {
                                stringResource(R.string.me_save_nickname)
                            }
                        )
                    }
                }
            }
            // Profile description card (§23.3): multi-line editor
            // with a live character counter; empty clears the line.
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(R.string.me_bio),
                        style = MaterialTheme.typography.titleMedium
                    )
                    OutlinedTextField(
                        value = bioInput,
                        onValueChange = {
                            bioInput = it
                            bioError = null
                        },
                        label = { Text(stringResource(R.string.me_bio)) },
                        minLines = 3,
                        maxLines = 5,
                        isError = bioError != null ||
                            com.tuxunchat.android.util.BioRules.count(bioInput) >
                            com.tuxunchat.android.util.BioRules.MAX_LENGTH,
                        supportingText = {
                            Text(
                                bioError ?: stringResource(
                                    R.string.me_bio_count,
                                    com.tuxunchat.android.util.BioRules.count(bioInput),
                                    com.tuxunchat.android.util.BioRules.MAX_LENGTH
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        stringResource(R.string.me_bio_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            when (val result =
                                com.tuxunchat.android.util.BioRules.validate(bioInput)) {
                                is com.tuxunchat.android.util.BioRules.Result.Error -> {
                                    bioError = result.message
                                    app.haptics.perform(HapticLevel.L4)
                                }
                                is com.tuxunchat.android.util.BioRules.Result.Ok -> {
                                    savingBio = true
                                    scope.launch {
                                        when (val outcome =
                                            app.profileRepo.updateBio(result.value)) {
                                            is MomentsOutcome.Ok -> {
                                                onProfileUpdated(
                                                    profile.copy(bio = result.value)
                                                )
                                                app.haptics.perform(HapticLevel.L2)
                                                toast(bioSaved)
                                            }
                                            MomentsOutcome.NeedsUpgrade -> {
                                                bioError = bioNeedsUpgrade
                                                app.haptics.perform(HapticLevel.L4)
                                            }
                                            is MomentsOutcome.Failed -> {
                                                bioError = outcome.message
                                                app.haptics.perform(HapticLevel.L4)
                                            }
                                            else -> {
                                                bioError = notConfigured
                                                app.haptics.perform(HapticLevel.L4)
                                            }
                                        }
                                        savingBio = false
                                    }
                                }
                            }
                        },
                        enabled = !savingBio &&
                            bioInput.trim() != (profile.bio ?: ""),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (savingBio) {
                                stringResource(R.string.me_saving)
                            } else {
                                stringResource(R.string.me_save_bio)
                            }
                        )
                    }
                }
            }
            // Homepage music (§87.3): one song on the profile —
            // the group lives here, under the bio card.
            com.tuxunchat.android.ui.music.MusicSettingsCard(
                app = app,
                profile = profile,
                onProfileUpdated = onProfileUpdated
            )
            // Gender / region card (§59.8): both optional, both
            // shown on the friend profile page when set.
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(R.string.profile_gender_region_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    var genderInput by remember(profile.id) {
                        mutableStateOf(profile.gender)
                    }
                    var regionInput by remember(profile.id) {
                        mutableStateOf(profile.region ?: "")
                    }
                    var savingGenderRegion by remember { mutableStateOf(false) }
                    var genderRegionError by remember { mutableStateOf<String?>(null) }
                    val genderRegionSaved =
                        stringResource(R.string.profile_gender_region_saved)
                    val genderRegionFailed =
                        stringResource(R.string.profile_gender_region_failed)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((value, label) in listOf(
                            null to stringResource(R.string.profile_gender_unset),
                            Profile.GENDER_MALE to
                                stringResource(R.string.profile_gender_male),
                            Profile.GENDER_FEMALE to
                                stringResource(R.string.profile_gender_female)
                        )) {
                            androidx.compose.material3.FilterChip(
                                selected = genderInput == value,
                                onClick = {
                                    genderInput = value
                                    genderRegionError = null
                                    app.haptics.perform(HapticLevel.L1)
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = regionInput,
                        onValueChange = {
                            if (it.length <= 30) {
                                regionInput = it
                                genderRegionError = null
                            }
                        },
                        label = { Text(stringResource(R.string.profile_region)) },
                        singleLine = true,
                        supportingText = {
                            Text(
                                stringResource(
                                    R.string.profile_region_count, regionInput.length
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (genderRegionError != null) {
                        Text(
                            genderRegionError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Button(
                        onClick = {
                            savingGenderRegion = true
                            val region = regionInput.trim().ifEmpty { null }
                            scope.launch {
                                when (val outcome = app.profileRepo
                                    .updateGenderRegion(genderInput, region)) {
                                    is MomentsOutcome.Ok -> {
                                        onProfileUpdated(
                                            profile.copy(
                                                gender = genderInput,
                                                region = region
                                            )
                                        )
                                        app.haptics.perform(HapticLevel.L2)
                                        toast(genderRegionSaved)
                                    }
                                    MomentsOutcome.NeedsUpgrade -> {
                                        genderRegionError = genderRegionFailed
                                        app.haptics.perform(HapticLevel.L4)
                                    }
                                    is MomentsOutcome.Failed -> {
                                        genderRegionError = outcome.message
                                        app.haptics.perform(HapticLevel.L4)
                                    }
                                    else -> {
                                        genderRegionError = notConfigured
                                        app.haptics.perform(HapticLevel.L4)
                                    }
                                }
                                savingGenderRegion = false
                            }
                        },
                        enabled = !savingGenderRegion &&
                            (genderInput != profile.gender ||
                                regionInput.trim() != (profile.region ?: "")),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (savingGenderRegion) {
                                stringResource(R.string.me_saving)
                            } else {
                                stringResource(R.string.common_save)
                            }
                        )
                    }
                }
            }
            // Pat-a-pat row (§29.3): right value is the current
            // suffix or "not set"; the editor itself is a page.
            Card {
                androidx.compose.material3.ListItem(
                    colors = com.tuxunchat.android.ui.common.CardRowColors(),
                    headlineContent = { Text(stringResource(R.string.me_pat)) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                profile.shownPatSuffix
                                    ?: stringResource(R.string.pat_unset),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Icon(
                                androidx.compose.material.icons.Icons.Filled.ChevronRight,
                                contentDescription = null
                            )
                        }
                    },
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenPatSettings()
                    }
                )
            }
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // §59.22: the old "username" lines are gone from
                    // this card — the account's public identity is
                    // the nickname above and the TChatID card below.
                    Text(
                        if (profile.activated) {
                            stringResource(R.string.me_account_activated)
                        } else {
                            stringResource(R.string.me_account_not_activated)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!profile.createdAt.isNullOrBlank()) {
                        Text(
                            stringResource(
                                R.string.me_registered_at, profile.createdAt.take(10)
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            // TChatID card (§21.3): shows the handle; while the
            // monthly cooldown runs, the change button gives way
            // to the date the next change opens.
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(
                                R.string.me_tchatid_line, profile.shownTChatId
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            // §74.6: long-press copies my own
                            // TChatID — the string people most
                            // often need to hand to someone else.
                            modifier = Modifier
                                .weight(1f)
                                .longPressCopy(profile.shownTChatId)
                        )
                        if (!profile.tchatIdLocked) {
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    tchatInput = profile.shownTChatId
                                    tchatError = null
                                    tchatDialogOpen = true
                                    app.haptics.perform(HapticLevel.L1)
                                }
                            ) { Text(stringResource(R.string.me_tchatid_change)) }
                        }
                    }
                    Text(
                        if (profile.tchatIdLocked) {
                            stringResource(
                                R.string.me_tchatid_locked_note,
                                profile.tchatIdNextChangeDate ?: ""
                            )
                        } else {
                            stringResource(R.string.me_tchatid_rule)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // §59.22: say plainly that this ID is the login.
                    Text(
                        stringResource(R.string.me_tchatid_login_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (tchatDialogOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!tchatSaving) tchatDialogOpen = false },
            title = { Text(stringResource(R.string.me_tchatid_dialog_title)) },
            text = {
                // §39.5: scrollable dialog text — buttons stay
                // reachable at fontScale 1.3 on short screens.
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(R.string.me_tchatid_rule),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    // §59.22: the rename moves the login with it —
                    // say so BEFORE the user confirms.
                    Text(
                        stringResource(R.string.me_tchatid_rename_warning),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedTextField(
                        value = tchatInput,
                        onValueChange = {
                            tchatInput = it
                            tchatError = null
                        },
                        label = { Text("TChatID") },
                        singleLine = true,
                        isError = tchatError != null,
                        supportingText = {
                            Text(tchatError ?: stringResource(R.string.me_tchatid_hint))
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = !tchatSaving,
                    onClick = {
                        val candidate =
                            com.tuxunchat.android.util.TChatIdRules.normalize(tchatInput)
                        val invalid =
                            com.tuxunchat.android.util.TChatIdRules.error(candidate)
                        when {
                            invalid != null -> {
                                tchatError = invalid
                                app.haptics.perform(HapticLevel.L4)
                            }
                            candidate == profile.shownTChatId -> {
                                tchatDialogOpen = false
                            }
                            else -> {
                                tchatSaving = true
                                scope.launch {
                                    when (val outcome =
                                        app.profileRepo.updateTChatId(
                                            candidate,
                                            changedAtIso = profile.tchatIdChangedAt
                                        )) {
                                        is MomentsOutcome.Ok -> {
                                            onProfileUpdated(
                                                profile.copy(
                                                    tchatId = candidate,
                                                    // Mirror the server stamp
                                                    // (§21.3): only a formal
                                                    // change starts the monthly
                                                    // clock locally too.
                                                    tchatIdChangedAt =
                                                        if (profile.tchatIdIsDefault) {
                                                            null
                                                        } else {
                                                            java.time.Instant.now()
                                                                .toString()
                                                        }
                                                )
                                            )
                                            app.haptics.perform(HapticLevel.L2)
                                            toast(tchatSaved)
                                            tchatDialogOpen = false
                                        }
                                        is MomentsOutcome.Failed -> {
                                            tchatError = outcome.message
                                            app.haptics.perform(HapticLevel.L4)
                                        }
                                        else -> {
                                            tchatError = notConfigured
                                            app.haptics.perform(HapticLevel.L4)
                                        }
                                    }
                                    tchatSaving = false
                                }
                            }
                        }
                    }
                ) {
                    Text(
                        if (tchatSaving) {
                            stringResource(R.string.me_saving)
                        } else {
                            stringResource(R.string.common_confirm)
                        }
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    enabled = !tchatSaving,
                    onClick = { tchatDialogOpen = false }
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

/** One tappable settings row with icon, title, optional subtitle and a chevron. */
/**
 * §74.1 F4: a settings write that fails (DataStore IO) must
 * say so — the switch state itself is Flow-driven, so it
 * never showed a fake position; what was missing was any
 * word that the tap did not take.
 */
private fun notifySettingSaveFailed(context: android.content.Context) {
    android.widget.Toast.makeText(
        context,
        R.string.settings_save_failed,
        android.widget.Toast.LENGTH_SHORT
    ).show()
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { sub -> { Text(sub) } },
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
        colors = CardRowColors(),
        modifier = Modifier.clickableRow(onClick = onClick)
    )
}

@Composable
fun SettingsScreen(
    app: TuxunChatApp,
    onOpenAccount: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenGeneral: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenData: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenSwitchAccount: () -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit
) {
    var showLogoutDialog by remember { mutableStateOf(false) }

    DetailScaffold(title = stringResource(R.string.settings_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            // Account (§31.1 card 1).
            Card {
                Column {
                    SettingsRow(
                        icon = Icons.Filled.Person,
                        title = stringResource(R.string.settings_account),
                        subtitle = stringResource(R.string.settings_account_sub)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenAccount()
                    }
                    GroupDivider(56.dp)
                    SettingsRow(
                        icon = Icons.Filled.SwapHoriz,
                        title = stringResource(R.string.settings_switch_account)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenSwitchAccount()
                    }
                }
            }
            // Preferences (§31.1 card 2).
            Card {
                Column {
                    SettingsRow(
                        icon = Icons.Filled.Notifications,
                        title = stringResource(R.string.settings_notifications),
                        subtitle = stringResource(R.string.settings_notifications_sub)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenNotifications()
                    }
                    GroupDivider(56.dp)
                    SettingsRow(
                        icon = Icons.Filled.Palette,
                        title = stringResource(R.string.settings_general),
                        subtitle = stringResource(R.string.settings_general_sub)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenGeneral()
                    }
                }
            }
            // Data & privacy (§31.1 card 3).
            Card {
                Column {
                    SettingsRow(
                        icon = Icons.Filled.Lock,
                        title = stringResource(R.string.settings_privacy),
                        subtitle = stringResource(R.string.settings_privacy_sub)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenPrivacy()
                    }
                    GroupDivider(56.dp)
                    SettingsRow(
                        icon = Icons.Filled.Storage,
                        title = stringResource(R.string.settings_data),
                        subtitle = stringResource(R.string.settings_data_sub)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenData()
                    }
                }
            }
            Card {
                SettingsRow(
                    icon = Icons.Filled.Info,
                    title = stringResource(R.string.settings_about),
                    subtitle = stringResource(
                        R.string.about_version, BuildConfig.VERSION_NAME
                    )
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenAbout()
                }
            }
            OutlinedButton(
                onClick = { showLogoutDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(R.string.settings_logout),
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text(stringResource(R.string.settings_logout_title)) },
            text = { Text(stringResource(R.string.settings_logout_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutDialog = false
                    onLogout()
                }) {
                    Text(
                        stringResource(R.string.settings_logout_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text(stringResource(R.string.settings_logout_cancel))
                }
            }
        )
    }
}

@Composable
fun SettingsAccountScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenProfile: () -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenAccountSecurity: () -> Unit,
    onOpenEncryptionInfo: () -> Unit,
    onOpenAppLock: () -> Unit,
    onOpenAdminTools: () -> Unit,
    onOpenDeleteAccount: () -> Unit,
    onBack: () -> Unit
) {
    // §30.2 (audit U4): the admin entry is three-state — a failed
    // check shows a retry row instead of silently hiding the entry
    // from the admin himself; only a confirmed non-admin sees
    // nothing at all.
    var adminCheck by remember {
        mutableStateOf<com.tuxunchat.android.data.AdminCheck?>(null)
    }
    var adminAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(adminAttempt) {
        adminCheck = app.admin.adminCheck()
    }

    DetailScaffold(title = stringResource(R.string.settings_account), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column {
                    SettingsRow(
                        icon = Icons.Filled.Person,
                        title = stringResource(R.string.me_profile_title),
                        subtitle = profile.shownName
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenProfile()
                    }
                    GroupDivider(56.dp)
                    SettingsRow(
                        icon = Icons.Filled.QrCode,
                        title = stringResource(R.string.contacts_my_qr)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenMyQr()
                    }
                    GroupDivider(56.dp)
                    SettingsRow(
                        icon = Icons.Filled.Key,
                        title = stringResource(R.string.sec_title),
                        // §75.9: code & key code, login code,
                        // password, records and key status live
                        // behind this one door now — the scattered
                        // backup / fingerprint / change-password
                        // entries are retired.
                        subtitle = stringResource(R.string.sec_entry_sub)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenAccountSecurity()
                    }
                    GroupDivider(56.dp)
                    SettingsRow(
                        icon = Icons.Filled.Lock,
                        title = stringResource(R.string.me_encryption_title)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenEncryptionInfo()
                    }
                    GroupDivider(56.dp)
                    SettingsRow(
                        icon = Icons.Filled.Lock,
                        title = stringResource(R.string.lock_settings_title),
                        subtitle = stringResource(
                            if (app.appLock.isEnabled()) {
                                R.string.lock_settings_sub_on
                            } else {
                                R.string.lock_settings_sub_off
                            }
                        )
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenAppLock()
                    }
                }
            }
            // §75.9: this card held the change-password row until
            // the security hub took it over; what remains is the
            // admin entry alone, so the card only renders when
            // there is an admin row to show.
            if (adminCheck is com.tuxunchat.android.data.AdminCheck.Admin ||
                adminCheck is com.tuxunchat.android.data.AdminCheck.Failed
            ) {
                Card {
                    Column {
                        when (adminCheck) {
                            com.tuxunchat.android.data.AdminCheck.Admin -> {
                                SettingsRow(
                                    icon = Icons.Filled.Key,
                                    title = stringResource(R.string.admin_tools_title)
                                ) {
                                    app.haptics.perform(HapticLevel.L1)
                                    onOpenAdminTools()
                                }
                            }
                            is com.tuxunchat.android.data.AdminCheck.Failed -> {
                                SettingsRow(
                                    icon = Icons.Filled.Key,
                                    title = stringResource(R.string.admin_check_failed_row)
                                ) {
                                    // Retry only: the row turns into the
                                    // real entry once a check confirms
                                    // admin — it never navigates directly.
                                    app.haptics.perform(HapticLevel.L1)
                                    adminCheck = null
                                    adminAttempt++
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
            Card {
                ListItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.account_delete_account),
                            color = MaterialTheme.colorScheme.error
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                    },
                    trailingContent = {
                        Icon(Icons.Filled.ChevronRight, contentDescription = null)
                    },
                    colors = CardRowColors(),
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenDeleteAccount()
                    }
                )
            }
        }
    }
}

/** §127.9 ④: has the system granted this app Do Not Disturb access? */
private fun isDndAccessGranted(context: Context): Boolean {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
        as? NotificationManager
    return manager?.isNotificationPolicyAccessGranted == true
}

@Composable
fun SettingsNotificationsScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notifications by app.settings.notificationsEnabled.collectAsState(initial = true)
    var permissionGranted by remember { mutableStateOf(app.notifier.permissionGranted()) }
    // §127.9 ④: whether Do Not Disturb access is granted — the
    // strong-reminder row shows "已开启" instead of the button
    // once it is. Re-checked on return like the notification
    // permission above (§50 F1).
    var dndAccessGranted by remember {
        mutableStateOf(isDndAccessGranted(context))
    }
    // §50 F1: the status row deep-links to the system notification
    // settings — re-check on return so the row flips to "allowed"
    // right away instead of only after re-entering this page.
    val notifLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(notifLifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                permissionGranted = app.notifier.permissionGranted()
                dndAccessGranted = isDndAccessGranted(context)
            }
        }
        notifLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { notifLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Quiet hours (§31.3.1): three keys, one write — the repository
    // reads them together when a message lands.
    val quietEnabled by app.settings.quietHoursEnabled.collectAsState(initial = false)
    val quietStart by app.settings.quietHoursStart.collectAsState(initial = 23)
    val quietEnd by app.settings.quietHoursEnd.collectAsState(initial = 7)
    var showQuietStartDialog by remember { mutableStateOf(false) }
    var showQuietEndDialog by remember { mutableStateOf(false) }
    val hourLabels = (0..23).map { stringResource(R.string.notif_quiet_hour, it) }
    // Incoming-call ringtone (§38): a per-account choice. The row
    // title is decoration resolved off the main thread; a stored
    // choice that no longer resolves reads as "system default"
    // here and falls back at ring time (§38.4).
    val ringtoneRaw by app.settings.callRingtoneUri.collectAsState(initial = null)
    var ringtoneTitle by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ringtoneRaw) {
        ringtoneTitle = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            callRingtoneTitle(context, ringtoneRaw)
        }
    }
    val ringtonePickerTitle = stringResource(R.string.notif_ringtone_picker_title)
    val ringtonePickerFailedText = stringResource(R.string.notif_ringtone_picker_failed)
    val ringtonePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val picked = result.data
                ?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI) as? Uri
            if (picked != null) {
                // Best-effort: keep read access to a picked file
                // behind a grant. Library ringtones do not need it
                // and a refusal is harmless.
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        picked, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                scope.launch {
                    app.settings.setCallRingtoneUri(
                        if (RingtoneLogic.isDefaultUri(picked.toString(), defaultUri?.toString())) {
                            null
                        } else {
                            picked.toString()
                        }
                    )
                }
                app.haptics.perform(HapticLevel.L2)
            }
        }
    }

    DetailScaffold(
        title = stringResource(R.string.settings_notifications),
        onBack = onBack
    ) { padding ->
        ScrollPage(padding) {
            Card {
                Column {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.settings_notif_switch))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.settings_notif_desc))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.Notifications, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = notifications,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        runCatching {
                                            app.settings.setNotificationsEnabled(value)
                                        }.onFailure { notifySettingSaveFailed(context) }
                                    }
                                    app.haptics.perform(HapticLevel.L2)
                                }
                            )
                        },
                        colors = CardRowColors()
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.settings_notif_permission))
                        },
                        supportingContent = {
                            Text(
                                if (permissionGranted) {
                                    stringResource(R.string.settings_notif_permission_on)
                                } else {
                                    stringResource(R.string.settings_notif_permission_off)
                                }
                            )
                        },
                        trailingContent = {
                            if (!permissionGranted) {
                                TextButton(onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    val intent = Intent(
                                        Settings.ACTION_APP_NOTIFICATION_SETTINGS
                                    ).apply {
                                        putExtra(
                                            Settings.EXTRA_APP_PACKAGE,
                                            context.packageName
                                        )
                                    }
                                    com.tuxunchat.android.util.SafeLaunch
                                        .startActivity(context, intent)
                                    permissionGranted = app.notifier.permissionGranted()
                                }) {
                                    Text(stringResource(R.string.settings_notif_open))
                                }
                            }
                        },
                        colors = CardRowColors()
                    )
                    // §109: the honest limit, in plain words — the
                    // MessageNotifier only posts while the app
                    // process is alive (the Realtime socket is what
                    // hears about new messages); a process the
                    // system killed receives nothing until the app
                    // is opened again. The settings page previously
                    // said nothing about this, so a missed
                    // notification had no explanation anywhere.
                    Text(
                        stringResource(R.string.settings_notif_alive),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(
                            start = 16.dp, end = 16.dp,
                            top = 8.dp, bottom = 12.dp
                        )
                    )
                }
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.notif_quiet))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.notif_quiet_desc))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.Notifications, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = quietEnabled,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        runCatching {
                                            app.settings.setQuietHours(
                                                value, quietStart, quietEnd
                                            )
                                        }.onFailure { notifySettingSaveFailed(context) }
                                    }
                                    app.haptics.perform(HapticLevel.L2)
                                }
                            )
                        },
                        colors = CardRowColors()
                    )
                    if (quietEnabled) {
                        GroupDivider(56.dp)
                        ListItem(
                            headlineContent = {
                                Text(stringResource(R.string.notif_quiet_start))
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        stringResource(
                                            R.string.notif_quiet_hour, quietStart
                                        ),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Icon(
                                        Icons.Filled.ChevronRight,
                                        contentDescription = null
                                    )
                                }
                            },
                            colors = CardRowColors(),
                            modifier = Modifier.clickableRow {
                                app.haptics.perform(HapticLevel.L1)
                                showQuietStartDialog = true
                            }
                        )
                        GroupDivider(56.dp)
                        ListItem(
                            headlineContent = {
                                Text(stringResource(R.string.notif_quiet_end))
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        stringResource(
                                            R.string.notif_quiet_hour, quietEnd
                                        ),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Icon(
                                        Icons.Filled.ChevronRight,
                                        contentDescription = null
                                    )
                                }
                            },
                            colors = CardRowColors(),
                            modifier = Modifier.clickableRow {
                                app.haptics.perform(HapticLevel.L1)
                                showQuietEndDialog = true
                            }
                        )
                    }
                }
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.notif_strong_title))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.notif_strong_desc))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.NotificationsActive, contentDescription = null)
                        },
                        trailingContent = {
                            // §127.9 ④: once granted the row says
                            // so and the button goes away — before
                            // this the button was always there and
                            // led to a system list the app was not
                            // even on (no manifest declaration).
                            if (dndAccessGranted) {
                                Text(
                                    stringResource(R.string.notif_strong_granted),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                TextButton(onClick = {
                                    app.haptics.perform(HapticLevel.L1)
                                    com.tuxunchat.android.util.SafeLaunch.startActivity(
                                        context,
                                        Intent(
                                            Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
                                        )
                                    )
                                }) {
                                    Text(stringResource(R.string.settings_notif_open))
                                }
                            }
                        },
                        colors = CardRowColors()
                    )
                }
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.notif_ringtone))
                        },
                        supportingContent = {
                            Text(
                                ringtoneTitle
                                    ?: stringResource(R.string.notif_ringtone_default)
                            )
                        },
                        leadingContent = {
                            Icon(Icons.Filled.MusicNote, contentDescription = null)
                        },
                        trailingContent = {
                            Icon(
                                Icons.Filled.ChevronRight,
                                contentDescription = null
                            )
                        },
                        colors = CardRowColors(),
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            val pickerIntent = Intent(
                                RingtoneManager.ACTION_RINGTONE_PICKER
                            ).apply {
                                putExtra(
                                    RingtoneManager.EXTRA_RINGTONE_TYPE,
                                    RingtoneManager.TYPE_RINGTONE
                                )
                                putExtra(
                                    RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true
                                )
                                putExtra(
                                    RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false
                                )
                                putExtra(
                                    RingtoneManager.EXTRA_RINGTONE_TITLE,
                                    ringtonePickerTitle
                                )
                                val existing = RingtoneLogic.storedOrNull(ringtoneRaw)
                                    ?.let { Uri.parse(it) }
                                    ?: RingtoneManager.getDefaultUri(
                                        RingtoneManager.TYPE_RINGTONE
                                    )
                                if (existing != null) {
                                    putExtra(
                                        RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                                        existing
                                    )
                                }
                            }
                            com.tuxunchat.android.util.SafeLaunch.launch(
                                ringtonePicker, pickerIntent
                            ) {
                                android.widget.Toast.makeText(
                                    context, ringtonePickerFailedText,
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                    if (RingtoneLogic.hasCustomChoice(ringtoneRaw)) {
                        GroupDivider(56.dp)
                        ListItem(
                            headlineContent = {
                                Text(stringResource(R.string.notif_ringtone_reset))
                            },
                            supportingContent = {
                                Text(stringResource(R.string.notif_ringtone_reset_desc))
                            },
                            colors = CardRowColors(),
                            modifier = Modifier.clickableRow {
                                scope.launch {
                                    app.settings.setCallRingtoneUri(null)
                                }
                                app.haptics.perform(HapticLevel.L2)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showQuietStartDialog) {
        ChoiceDialog(
            title = stringResource(R.string.notif_quiet_start),
            options = hourLabels,
            selectedIndex = quietStart,
            onSelect = { index ->
                showQuietStartDialog = false
                scope.launch {
                    app.settings.setQuietHours(true, index, quietEnd)
                }
                app.haptics.perform(HapticLevel.L2)
            },
            onDismiss = { showQuietStartDialog = false }
        )
    }
    if (showQuietEndDialog) {
        ChoiceDialog(
            title = stringResource(R.string.notif_quiet_end),
            options = hourLabels,
            selectedIndex = quietEnd,
            onSelect = { index ->
                showQuietEndDialog = false
                scope.launch {
                    app.settings.setQuietHours(true, quietStart, index)
                }
                app.haptics.perform(HapticLevel.L2)
            },
            onDismiss = { showQuietEndDialog = false }
        )
    }
}

/** Single-choice dialog used by the language and font-size rows. */
@Composable
private fun ChoiceDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                options.forEachIndexed { index, label ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickableRow { onSelect(index) }
                            .padding(vertical = 4.dp)
                    ) {
                        RadioButton(
                            selected = index == selectedIndex,
                            onClick = { onSelect(index) }
                        )
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@Composable
fun SettingsGeneralScreen(
    app: TuxunChatApp,
    onOpenChatBackground: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vibration by app.settings.vibrationEnabled.collectAsState(initial = true)
    val dynamicColor by app.settings.dynamicColor.collectAsState(initial = false)
    var language by remember { mutableStateOf(UiPrefs.language(context)) }
    var fontScale by remember { mutableFloatStateOf(UiPrefs.fontScale(context)) }
    var darkMode by remember { mutableStateOf(UiPrefs.getDarkMode(context)) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }
    // §74.7: own-bubble colour choice (DataStore-backed, live).
    val bubbleColorId by app.settings.ownBubbleColor.collectAsState(
        initial = com.tuxunchat.android.util.OwnBubbleColors.THEME_ID
    )
    var showBubbleDialog by remember { mutableStateOf(false) }

    fun recreate() {
        (context as? android.app.Activity)?.recreate()
    }

    val fontOptions = listOf(
        stringResource(R.string.settings_font_standard),
        stringResource(R.string.settings_font_large),
        stringResource(R.string.settings_font_extra_large)
    )
    val fontScales = listOf(
        UiPrefs.FONT_SCALE_STANDARD,
        UiPrefs.FONT_SCALE_LARGE,
        UiPrefs.FONT_SCALE_EXTRA_LARGE
    )
    val fontIndex = fontScales.indexOf(fontScale).coerceAtLeast(0)

    DetailScaffold(title = stringResource(R.string.settings_general), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_language)) },
                        supportingContent = {
                            Text(
                                if (language == UiPrefs.LANG_EN) {
                                    stringResource(R.string.settings_language_en)
                                } else {
                                    stringResource(R.string.settings_language_zh)
                                }
                            )
                        },
                        leadingContent = {
                            Icon(Icons.Filled.Language, contentDescription = null)
                        },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        colors = CardRowColors(),
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            showLanguageDialog = true
                        }
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.settings_font_size))
                        },
                        supportingContent = { Text(fontOptions[fontIndex]) },
                        leadingContent = {
                            Icon(Icons.Filled.FormatSize, contentDescription = null)
                        },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        colors = CardRowColors(),
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            showFontDialog = true
                        }
                    )
                }
            }
            // Appearance (§18.1): three-way dark-mode choice, written
            // straight to UiPrefs; MainActivity listens for the
            // write (§73 F1: a SharedPreferences change listener
            // feeds its theme state, so the new appearance applies
            // the moment a row is tapped — no recreate, no
            // background round trip) — the local state only
            // refreshes this page's checkmarks.
            Card {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    Text(
                        stringResource(R.string.appearance_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    val appearanceOptions = listOf(
                        UiPrefs.DARK_SYSTEM to stringResource(R.string.appearance_system),
                        UiPrefs.DARK_LIGHT to stringResource(R.string.appearance_light),
                        UiPrefs.DARK_DARK to stringResource(R.string.appearance_dark)
                    )
                    appearanceOptions.forEach { (mode, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickableRow {
                                    if (mode != darkMode) {
                                        darkMode = mode
                                        UiPrefs.setDarkMode(context, mode)
                                        app.haptics.perform(HapticLevel.L2)
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            RadioButton(
                                selected = darkMode == mode,
                                onClick = {
                                    if (mode != darkMode) {
                                        darkMode = mode
                                        UiPrefs.setDarkMode(context, mode)
                                        app.haptics.perform(HapticLevel.L2)
                                    }
                                }
                            )
                            Text(
                                label,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                }
            }
            // §74.7: own-bubble colour — a row under Appearance.
            Card {
                Column {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.settings_bubble_color))
                        },
                        supportingContent = {
                            Text(bubbleColorLabel(bubbleColorId))
                        },
                        leadingContent = {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(
                                        com.tuxunchat.android.util.OwnBubbleColors
                                            .paint(
                                                bubbleColorId,
                                                com.tuxunchat.android.ui.theme
                                                    .LocalDarkTheme.current
                                            )?.background
                                            ?: MaterialTheme.colorScheme.primaryContainer
                                    )
                            )
                        },
                        trailingContent = {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        },
                        colors = CardRowColors(),
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            showBubbleDialog = true
                        }
                    )
                }
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.settings_vibration))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.settings_vibration_desc))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.Vibration, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = vibration,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        runCatching {
                                            app.settings.setVibrationEnabled(value)
                                        }.onFailure { notifySettingSaveFailed(context) }
                                    }
                                    if (value) app.haptics.perform(HapticLevel.L2)
                                }
                            )
                        },
                        colors = CardRowColors()
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.settings_dynamic_color))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.settings_dynamic_color_desc))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.Palette, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = dynamicColor,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        runCatching {
                                            app.settings.setDynamicColor(value)
                                        }.onFailure { notifySettingSaveFailed(context) }
                                    }
                                    app.haptics.perform(HapticLevel.L2)
                                }
                            )
                        },
                        colors = CardRowColors()
                    )
                    GroupDivider(56.dp)
                    SettingsRow(
                        icon = Icons.Filled.Image,
                        title = stringResource(R.string.background_title),
                        subtitle = stringResource(R.string.settings_chat_background_sub)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenChatBackground()
                    }
                }
            }
        }
    }

    if (showLanguageDialog) {
        ChoiceDialog(
            title = stringResource(R.string.settings_language),
            options = listOf(
                stringResource(R.string.settings_language_zh),
                stringResource(R.string.settings_language_en)
            ),
            selectedIndex = if (language == UiPrefs.LANG_EN) 1 else 0,
            onSelect = { index ->
                showLanguageDialog = false
                val picked = if (index == 1) UiPrefs.LANG_EN else UiPrefs.LANG_ZH
                if (picked != language) {
                    language = picked
                    UiPrefs.setLanguage(context, picked)
                    app.haptics.perform(HapticLevel.L2)
                    recreate()
                }
            },
            onDismiss = { showLanguageDialog = false }
        )
    }

    if (showFontDialog) {
        ChoiceDialog(
            title = stringResource(R.string.settings_font_size),
            options = fontOptions,
            selectedIndex = fontIndex,
            onSelect = { index ->
                showFontDialog = false
                val picked = fontScales[index]
                if (picked != fontScale) {
                    fontScale = picked
                    UiPrefs.setFontScale(context, picked)
                    app.haptics.perform(HapticLevel.L2)
                    recreate()
                }
            },
            onDismiss = { showFontDialog = false }
        )
    }

    if (showBubbleDialog) {
        // §74.7: swatch rows — the theme default plus the seven
        // presets, each shown in the mode currently in force.
        val darkNow = com.tuxunchat.android.ui.theme.LocalDarkTheme.current
        val options = listOf(
            com.tuxunchat.android.util.OwnBubbleColors.THEME_ID
        ) + com.tuxunchat.android.util.OwnBubbleColors.PRESETS.map { it.id }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showBubbleDialog = false },
            title = { Text(stringResource(R.string.settings_bubble_color)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(
                        androidx.compose.foundation.rememberScrollState()
                    )
                ) {
                    options.forEach { id ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickableRow {
                                    showBubbleDialog = false
                                    if (id != bubbleColorId) {
                                        scope.launch {
                                            app.settings.setOwnBubbleColor(id)
                                        }
                                        app.haptics.perform(HapticLevel.L2)
                                    }
                                }
                                .padding(vertical = 4.dp)
                        ) {
                            RadioButton(
                                selected = bubbleColorId == id,
                                onClick = {
                                    showBubbleDialog = false
                                    if (id != bubbleColorId) {
                                        scope.launch {
                                            app.settings.setOwnBubbleColor(id)
                                        }
                                        app.haptics.perform(HapticLevel.L2)
                                    }
                                }
                            )
                            Box(
                                modifier = Modifier
                                    .padding(start = 4.dp)
                                    .size(24.dp)
                                    .clip(
                                        androidx.compose.foundation.shape
                                            .CircleShape
                                    )
                                    .background(
                                        com.tuxunchat.android.util.OwnBubbleColors
                                            .paint(id, darkNow)?.background
                                            ?: MaterialTheme.colorScheme
                                                .primaryContainer
                                    )
                            )
                            Text(
                                bubbleColorLabel(id),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showBubbleDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

/** The display label of an own-bubble colour preset id (§74.7). */
@Composable
private fun bubbleColorLabel(id: String): String = stringResource(
    when (id) {
        "blue" -> R.string.bubble_color_blue
        "green" -> R.string.bubble_color_green
        "teal" -> R.string.bubble_color_teal
        "violet" -> R.string.bubble_color_violet
        "rose" -> R.string.bubble_color_rose
        "orange" -> R.string.bubble_color_orange
        "slate" -> R.string.bubble_color_slate
        else -> R.string.bubble_color_theme
    }
)

/**
 * Data management (§31.1): storage, the cache ceiling, chat-history
 * transfer, cloud backup and the door to export & destroy. The old
 * storage page and the transfer/backup cards from the retired chat
 * settings page all live here now — nothing was dropped, only moved.
 */
@Composable
fun SettingsDataScreen(
    app: TuxunChatApp,
    onOpenExportDestroy: () -> Unit,
    onOpenServerCleanup: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sizes by remember { mutableStateOf(storageSizes(context)) }
    var isAdmin by remember { mutableStateOf(false) }
    var serverUsage by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var serverLoaded by remember { mutableStateOf(false) }
    // §105: per-conversation storage — which conversations' sealed
    // media actually sits in filesDir/imgcache, largest first.
    val imgCacheDir = remember { File(context.filesDir, "imgcache") }
    var convUsage by remember { mutableStateOf<List<ChatStorageLogic.ConvUsage>?>(null) }
    var peerNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pendingClear by remember { mutableStateOf<ChatStorageLogic.ConvUsage?>(null) }
    val myGroups by app.groups.myGroups.collectAsState()
    val groupFallback = stringResource(R.string.notif_group_fallback)
    val groupNames = remember(myGroups) { myGroups.associate { it.id to it.displayName } }
    val convNames = remember(convUsage, peerNames, groupNames, groupFallback) {
        (convUsage ?: emptyList()).associate { row ->
            row.key to if (row.isGroup) groupNames[row.groupId] ?: groupFallback
            else DisplayNames.nameOrUnknown(peerNames[row.peerId])
        }
    }
    val cacheLimitMb by app.settings.cacheLimitMb.collectAsState(initial = 0)
    var showCacheDialog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (app.admin.amIAdmin()) {
            isAdmin = true
            serverUsage = app.admin.storageUsage()
            serverLoaded = true
        }
    }
    // §143 F1: the per-conversation scan is driven by scanTick —
    // clearing the cache or trimming to a new limit deletes the
    // files the rows describe, so the rows must re-scan instead
    // of showing the pre-clear totals until re-entry.
    var scanTick by remember { mutableIntStateOf(0) }
    // §105: scan imgcache once, on IO — names resolve afterwards
    // from one profile load; nothing here touches the server.
    LaunchedEffect(scanTick) {
        val usage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val files = imgCacheDir.listFiles()
                ?.filter { it.isFile }
                ?.associate { it.name to it.length() }
                ?: emptyMap()
            ChatStorageLogic.attribute(
                app.chatStore.messages.value,
                app.groupStore.messages.value,
                app.auth.currentProfile()?.id,
                files,
                app.messageCrypto
            )
        }
        convUsage = usage
        val peerIds = usage.filter { !it.isGroup }.mapNotNull { it.peerId }.distinct()
        if (peerIds.isNotEmpty()) {
            when (val loaded = app.friends.loadProfiles(peerIds)) {
                is RepoOutcome.Ok -> peerNames = loaded.value.mapValues { (_, profile) ->
                    app.displayProfile(profile).shownName
                }
                else -> Unit
            }
        }
    }
    val cacheOptions = listOf(0, 100, 300, 1024)
    val cacheLabels = listOf(
        stringResource(R.string.settings_cache_limit_off),
        "100 MB", "300 MB", "1 GB"
    )
    val cacheIndex = cacheOptions.indexOf(cacheLimitMb).coerceAtLeast(0)

    DetailScaffold(title = stringResource(R.string.settings_data), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_storage)) },
                    supportingContent = {
                        Text(
                            stringResource(
                                R.string.settings_storage_detail,
                                sizeLabel(sizes.first),
                                sizeLabel(sizes.second),
                                sizeLabel(sizes.third)
                            )
                        )
                    },
                    leadingContent = { Icon(Icons.Filled.Storage, contentDescription = null) },
                    colors = CardRowColors(),
                    trailingContent = {
                        TextButton(onClick = {
                            clearCache(context)
                            sizes = storageSizes(context)
                            // §143 F1: the per-conversation rows
                            // describe the files just deleted —
                            // re-scan them instead of leaving the
                            // old totals on screen.
                            scanTick++
                            app.haptics.perform(HapticLevel.L2)
                        }) {
                            Text(stringResource(R.string.settings_clear_cache))
                        }
                    }
                )
            }
            // §105: per-conversation storage — one row per conversation
            // with the sealed media it actually holds on this phone,
            // largest first; the clear button frees only that row's
            // cached files (messages stay, re-download on demand).
            Card {
                Column(modifier = Modifier.padding(top = 20.dp, bottom = 8.dp)) {
                    Text(
                        stringResource(R.string.storage_per_conv_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                    Text(
                        stringResource(R.string.storage_per_conv_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp)
                    )
                    val usage = convUsage
                    // §105: the four kind labels, resolved once in
                    // composition — stringResource cannot be called
                    // from inside the joinToString transform below.
                    val kindImage = stringResource(R.string.cleanup_kind_image)
                    val kindVideo = stringResource(R.string.cleanup_kind_video)
                    val kindVoice = stringResource(R.string.cleanup_kind_voice)
                    val kindSticker = stringResource(R.string.cleanup_kind_sticker)
                    if (usage == null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp))
                            Text(
                                stringResource(R.string.storage_scanning),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else if (usage.isEmpty()) {
                        Text(
                            stringResource(R.string.storage_per_conv_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                        )
                    } else {
                        usage.forEach { row ->
                            val parts = listOf(
                                row.imageBytes to kindImage,
                                row.videoBytes to kindVideo,
                                row.voiceBytes to kindVoice,
                                row.stickerBytes to kindSticker
                            ).filter { it.first > 0 }
                                .joinToString(" · ") { (bytes, label) ->
                                    "$label ${sizeLabel(bytes)}"
                                }
                            ListItem(
                                headlineContent = {
                                    Text(
                                        convNames[row.key] ?: row.key,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                },
                                supportingContent = { Text(parts) },
                                trailingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            sizeLabel(row.totalBytes),
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        TextButton(onClick = { pendingClear = row }) {
                                            Text(
                                                stringResource(R.string.storage_clear_conv),
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                },
                                colors = CardRowColors()
                            )
                        }
                    }
                }
            }
            if (isAdmin && serverLoaded && serverUsage != null) {
                ServerStorageCard(usage = serverUsage, loaded = true)
            }
            Card {
                ListItem(
                    headlineContent = {
                        Text(stringResource(R.string.settings_cache_limit))
                    },
                    supportingContent = {
                        Text(stringResource(R.string.settings_cache_limit_desc))
                    },
                    leadingContent = { Icon(Icons.Filled.Storage, contentDescription = null) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                cacheLabels[cacheIndex],
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        }
                    },
                    colors = CardRowColors(),
                    modifier = Modifier.clickableRow {
                        app.haptics.perform(HapticLevel.L1)
                        showCacheDialog = true
                    }
                )
            }
            DataTransferCard(app = app)
            CloudBackupCard(app = app)
            Card {
                SettingsRow(
                    icon = Icons.Filled.Delete,
                    title = stringResource(R.string.wipe_title),
                    subtitle = stringResource(R.string.wipe_entry_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenExportDestroy()
                }
            }
            Card {
                SettingsRow(
                    icon = Icons.Filled.DeleteSweep,
                    title = stringResource(R.string.cleanup_title),
                    subtitle = stringResource(R.string.cleanup_entry_sub)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenServerCleanup()
                }
            }
        }
    }

    if (showCacheDialog) {
        ChoiceDialog(
            title = stringResource(R.string.settings_cache_limit),
            options = cacheLabels,
            selectedIndex = cacheIndex,
            onSelect = { index ->
                showCacheDialog = false
                val picked = cacheOptions[index]
                if (picked != cacheLimitMb) {
                    scope.launch {
                        app.settings.setCacheLimitMb(picked)
                        // Apply at once, not only at the next cold
                        // start, so the choice is visibly real.
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.tuxunchat.android.util.CacheTrimLogic.trimDirs(
                                listOf(
                                    File(context.filesDir, "imgcache"),
                                    File(context.filesDir, "mediacache")
                                ),
                                picked
                            )
                        }
                        sizes = storageSizes(context)
                        // §143 F1: trimming deleted files the rows
                        // describe — re-scan them too.
                        scanTick++
                    }
                    app.haptics.perform(HapticLevel.L2)
                }
            },
            onDismiss = { showCacheDialog = false }
        )
    }
    // §105: per-conversation clear — confirm first, then delete only
    // this row's files from imgcache; the messages, the favorites,
    // the server copies and every other conversation stay untouched.
    pendingClear?.let { row ->
        AlertDialog(
            onDismissRequest = { pendingClear = null },
            title = {
                Text(
                    stringResource(
                        R.string.storage_clear_conv_title,
                        convNames[row.key] ?: row.key
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        R.string.storage_clear_conv_body,
                        sizeLabel(row.totalBytes)
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingClear = null
                    scope.launch {
                        val freed = kotlinx.coroutines.withContext(
                            kotlinx.coroutines.Dispatchers.IO
                        ) {
                            ChatStorageLogic.clearFiles(imgCacheDir, row.files)
                        }
                        convUsage = convUsage?.filter { it.key != row.key }
                        sizes = storageSizes(context)
                        app.haptics.perform(HapticLevel.L2)
                        android.widget.Toast.makeText(
                            context,
                            context.getString(
                                R.string.storage_cleared_toast,
                                sizeLabel(freed)
                            ),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }) {
                    Text(
                        stringResource(R.string.storage_clear_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@Composable
fun SettingsPrivacyScreen(
    app: TuxunChatApp,
    onOpenFavorites: () -> Unit,
    onOpenEncryptionInfo: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val receipts by app.settings.sendReadReceipts.collectAsState(initial = true)
    val hideRecents by app.settings.hideInRecents.collectAsState(initial = false)
    // §59.7: my moments range lives on my profile row.
    var myRange by remember { mutableStateOf(Profile.RANGE_ALL) }
    var rangeLoaded by remember { mutableStateOf(false) }
    val rangeFailedText = stringResource(R.string.profile_range_failed)
    LaunchedEffect(Unit) {
        val me = app.auth.currentProfile()
        if (me != null) {
            myRange = me.momentsRange
            rangeLoaded = true
        }
    }
    // §59.15: the recall-note template (my decoration segments).
    val savedPrefix by app.settings.recallPrefix.collectAsState(initial = "")
    val savedSuffix by app.settings.recallSuffix.collectAsState(initial = "")
    var prefixInput by remember { mutableStateOf<String?>(null) }
    var suffixInput by remember { mutableStateOf<String?>(null) }
    val recallFact = stringResource(R.string.chat_recall_fact)
    val recallSavedText = stringResource(R.string.recall_template_saved)
    val context = LocalContext.current

    DetailScaffold(title = stringResource(R.string.settings_privacy), onBack = onBack) { padding ->
        ScrollPage(padding) {
            // Moments visibility range (§59.7): server RLS and the
            // client both enforce the pick.
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        stringResource(R.string.profile_range_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        stringResource(R.string.profile_range_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    for ((value, label) in listOf(
                        Profile.RANGE_ALL to stringResource(R.string.profile_range_all),
                        Profile.RANGE_3D to stringResource(R.string.profile_range_3d),
                        Profile.RANGE_1M to stringResource(R.string.profile_range_1m),
                        Profile.RANGE_6M to stringResource(R.string.profile_range_6m)
                    )) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickableRow {
                                    if (rangeLoaded && myRange != value) {
                                        // §70 F8: the radio follows the
                                        // optimistic pick only while the
                                        // save is in flight — a failed
                                        // save rolls it back, so the page
                                        // never claims a range the
                                        // server did not take.
                                        val previousRange = myRange
                                        myRange = value
                                        scope.launch {
                                            val outcome =
                                                app.profileRepo.updateMomentsRange(value)
                                            if (outcome !is MomentsOutcome.Ok) {
                                                myRange = previousRange
                                                android.widget.Toast.makeText(
                                                    context, rangeFailedText,
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                        app.haptics.perform(HapticLevel.L2)
                                    }
                                }
                                .padding(vertical = 6.dp)
                        ) {
                            androidx.compose.material3.RadioButton(
                                selected = myRange == value,
                                onClick = null
                            )
                            Text(
                                label,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                }
            }
            // Recall-note template (§59.15): the middle fact
            // segment is fixed and always shows; only the two
            // decoration segments are editable, and a lone dot or
            // space can never be saved as one.
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(R.string.recall_template_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        stringResource(R.string.recall_template_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val prefix = prefixInput ?: savedPrefix
                    val suffix = suffixInput ?: savedSuffix
                    // Preset chips (bilingual via resources).
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        for ((label, p, s) in listOf(
                            Triple(
                                stringResource(R.string.recall_preset_plain),
                                stringResource(R.string.recall_preset_plain_prefix),
                                stringResource(R.string.recall_preset_plain_suffix)
                            ),
                            Triple(
                                stringResource(R.string.recall_preset_whoosh),
                                stringResource(R.string.recall_preset_whoosh_prefix),
                                stringResource(R.string.recall_preset_whoosh_suffix)
                            ),
                            Triple(
                                stringResource(R.string.recall_preset_nothing),
                                stringResource(R.string.recall_preset_nothing_prefix),
                                stringResource(R.string.recall_preset_nothing_suffix)
                            ),
                            Triple(
                                stringResource(R.string.recall_preset_magic),
                                stringResource(R.string.recall_preset_magic_prefix),
                                stringResource(R.string.recall_preset_magic_suffix)
                            )
                        )) {
                            androidx.compose.material3.FilterChip(
                                selected = prefix == p && suffix == s,
                                onClick = {
                                    prefixInput = p
                                    suffixInput = s
                                    app.haptics.perform(HapticLevel.L1)
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = prefix,
                        onValueChange = {
                            if (it.length <=
                                com.tuxunchat.android.data.RecallNoteLogic.SEGMENT_MAX
                            ) {
                                prefixInput = it
                            }
                        },
                        label = { Text(stringResource(R.string.recall_prefix_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = suffix,
                        onValueChange = {
                            if (it.length <=
                                com.tuxunchat.android.data.RecallNoteLogic.SEGMENT_MAX
                            ) {
                                suffixInput = it
                            }
                        },
                        label = { Text(stringResource(R.string.recall_suffix_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        stringResource(
                            R.string.recall_template_preview,
                            com.tuxunchat.android.data.RecallNoteLogic.render(
                                prefix, recallFact, suffix
                            )
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val decorationValid =
                        com.tuxunchat.android.data.RecallNoteLogic.templateValid(
                            prefix, suffix
                        )
                    Button(
                        onClick = {
                            scope.launch {
                                app.settings.setRecallNote(prefix, suffix)
                                prefixInput = null
                                suffixInput = null
                                android.widget.Toast.makeText(
                                    context, recallSavedText,
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                            app.haptics.perform(HapticLevel.L2)
                        },
                        enabled = decorationValid &&
                            (prefix != savedPrefix || suffix != savedSuffix),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.common_save))
                    }
                }
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.privacy_receipts))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.privacy_receipts_desc))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.DoneAll, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = receipts,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        runCatching {
                                            app.settings.setSendReadReceipts(value)
                                        }.onFailure { notifySettingSaveFailed(context) }
                                    }
                                    app.haptics.perform(HapticLevel.L2)
                                }
                            )
                        },
                        colors = CardRowColors()
                    )
                    GroupDivider(56.dp)
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.privacy_hide_recents))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.privacy_hide_recents_desc))
                        },
                        leadingContent = {
                            Icon(Icons.Filled.VisibilityOff, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = hideRecents,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        runCatching {
                                            app.settings.setHideInRecents(value)
                                        }.onFailure { notifySettingSaveFailed(context) }
                                    }
                                    app.haptics.perform(HapticLevel.L2)
                                }
                            )
                        },
                        colors = CardRowColors()
                    )
                }
            }
            Card {
                Column {
                    SettingsRow(
                        icon = Icons.Filled.Star,
                        title = stringResource(R.string.favorites_title),
                        subtitle = stringResource(R.string.settings_privacy_favorites_desc)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenFavorites()
                    }
                    GroupDivider(56.dp)
                    SettingsRow(
                        icon = Icons.Filled.Lock,
                        title = stringResource(R.string.me_encryption_title),
                        subtitle = stringResource(R.string.settings_privacy_encryption_desc)
                    ) {
                        app.haptics.perform(HapticLevel.L1)
                        onOpenEncryptionInfo()
                    }
                }
            }
        }
    }
}



@Composable
fun SwitchAccountScreen(
    app: TuxunChatApp,
    currentProfile: Profile,
    onAccountSwitched: (Profile) -> Unit,
    onAddAccount: () -> Unit,
    onRelogin: (String) -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val accounts by app.auth.savedAccounts.collectAsState()
    var switchingUid by remember { mutableStateOf<String?>(null) }
    var removeTarget by remember { mutableStateOf<SavedAccount?>(null) }
    // §109: live profiles, loaded once per page open. The saved
    // snapshot's displayName can go stale, and the second line
    // must show the TChatID — not the internal username, per the
    // v2.3.0 de-username rule. A failed load keeps the snapshot
    // (offline), so the page never blanks out.
    var liveProfiles by remember { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    LaunchedEffect(accounts) {
        val loaded = mutableMapOf<String, Profile>()
        for (account in accounts) {
            val outcome = app.friends.profileById(account.uid)
            // RepoOutcome.Ok carries its payload in `value`
            // (not `data`); the `is` check smart-casts to
            // Ok<Profile?> from profileById's return type.
            val profile = if (outcome is RepoOutcome.Ok) outcome.value else null
            if (profile != null) loaded[account.uid] = profile
        }
        if (loaded.isNotEmpty()) liveProfiles = loaded
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { _ ->
        // §84.4: the reference's switch-account page (5412) has
        // no title bar — a back arrow, a centered hint, then
        // account cards. §109: the faint 56dp ChatBubble watermark
        // above the hint read as a placeholder image, so it is
        // gone; the hint and divider stay, spacing tightened.
        // Functions are unchanged: tap to switch, expired goes to
        // re-login, the small red action removes a saved account.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            androidx.compose.foundation.layout.Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, top = 8.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.common_back)
                    )
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            ) {
                Text(
                    stringResource(R.string.account_switch_hint),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .width(40.dp)
                        .height(2.dp)
                        .background(
                            MaterialTheme.colorScheme.onSurfaceVariant
                                .copy(alpha = 0.35f),
                            androidx.compose.foundation.shape.RoundedCornerShape(1.dp)
                        )
                )
            }
            if (switchingUid != null) {
                Text(
                    stringResource(R.string.account_switching),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                )
            }
            if (accounts.isEmpty()) {
                EmptyState(
                    icon = Icons.Filled.SwapHoriz,
                    title = stringResource(R.string.account_empty_title),
                    subtitle = stringResource(R.string.account_empty_sub),
                    modifier = Modifier.padding(top = 32.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 16.dp, vertical = 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(accounts, key = { _, account -> account.uid }) { index, account ->
                        val isCurrent = account.uid == currentProfile.id
                        Card(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                            colors = androidx.compose.material3.CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            ),
                            modifier = Modifier.animateItem()
                        ) {
                            // §109: one compact row (76dp) — avatar +
                            // name/TChatID + trailing actions all in
                            // the same row. The old layout was an
                            // 88dp avatar row plus a second row
                            // holding only the Remove button, which
                            // left a big empty middle in every card.
                            val live = liveProfiles[account.uid]
                            androidx.compose.foundation.layout.Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(76.dp)
                                        .clickableRow {
                                            if (isCurrent || switchingUid != null) {
                                                return@clickableRow
                                            }
                                            if (account.expired) {
                                                // §28.5: an expired account
                                                // cannot be switched into — go
                                                // straight to the login page
                                                // with its username filled in,
                                                // instead of failing with a toast.
                                                app.haptics.perform(HapticLevel.L1)
                                                onRelogin(account.username)
                                                return@clickableRow
                                            }
                                            app.haptics.perform(HapticLevel.L1)
                                            switchingUid = account.uid
                                            scope.launch {
                                                when (val result =
                                                    app.auth.switchToAccount(account.uid)) {
                                                    is SwitchResult.Ok -> {
                                                        app.haptics.perform(HapticLevel.L3)
                                                        onAccountSwitched(result.profile)
                                                    }
                                                    is SwitchResult.Failed -> {
                                                        switchingUid = null
                                                        app.haptics.perform(HapticLevel.L4)
                                                        snackbar.showSnackbar(result.message)
                                                    }
                                                }
                                            }
                                        }
                                        .padding(horizontal = 16.dp)
                                ) {
                                    AvatarBlock(
                                        displayName = live?.shownName
                                            ?: account.displayName,
                                        username = live?.username
                                            ?: account.username,
                                        size = 48,
                                        avatarPath = live?.avatarPath
                                            ?: account.avatarPath
                                    )
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(start = 14.dp)
                                    ) {
                                        androidx.compose.foundation.layout.Row(
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                live?.shownName ?: account.displayName,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (isCurrent) {
                                                Box(
                                                    modifier = Modifier
                                                        .padding(start = 8.dp)
                                                        .size(8.dp)
                                                        .background(
                                                            androidx.compose.ui.graphics.Color(
                                                                0xFF2E9E4F
                                                            ),
                                                            androidx.compose.foundation.shape
                                                                .CircleShape
                                                        )
                                                )
                                                Text(
                                                    stringResource(
                                                        R.string.account_current_use
                                                    ),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = androidx.compose.ui.graphics.Color(
                                                        0xFF2E9E4F
                                                    ),
                                                    modifier = Modifier.padding(start = 6.dp)
                                                )
                                            }
                                        }
                                        androidx.compose.foundation.layout.Row(
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                // §109: the second line
                                                // is the TChatID, not
                                                // the internal username.
                                                live?.shownTChatId ?: account.username,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (account.expired) {
                                                Text(
                                                    stringResource(R.string.account_expired),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.padding(start = 8.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (switchingUid == account.uid) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp)
                                        )
                                    } else {
                                        // §109: Remove lives in the
                                        // same row now — the old
                                        // second row held only this
                                        // button and emptied the card.
                                        TextButton(
                                            onClick = { removeTarget = account },
                                            enabled = switchingUid == null,
                                            contentPadding = androidx.compose.foundation.layout
                                                .PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                stringResource(R.string.account_remove),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                        }
                    }
                    item(key = "add") {
                        Card(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                            colors = androidx.compose.material3.CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            androidx.compose.foundation.layout.Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    // §109: same 76dp as the account
                                    // rows above, so the add card is
                                    // not the one that falls off the
                                    // bottom of the screen.
                                    .height(76.dp)
                                    .clickableRow {
                                        app.haptics.perform(HapticLevel.L1)
                                        onAddAccount()
                                    }
                                    .padding(horizontal = 16.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .drawWithContent {
                                            drawContent()
                                            drawRoundRect(
                                                color = androidx.compose.ui.graphics.Color(
                                                    0xFF8A8A8A
                                                ),
                                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                                    width = 1.5.dp.toPx(),
                                                    pathEffect = androidx.compose.ui.graphics
                                                        .PathEffect.dashPathEffect(
                                                            floatArrayOf(8f, 6f), 0f
                                                        )
                                                ),
                                                cornerRadius = androidx.compose.ui.geometry
                                                    .CornerRadius(12.dp.toPx())
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "＋",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    stringResource(R.string.account_add_card),
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(start = 14.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (removeTarget != null) {
        val target = removeTarget!!
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text(stringResource(R.string.account_remove_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.account_remove_body,
                        target.displayName.ifBlank { target.username }
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    removeTarget = null
                    scope.launch {
                        app.auth.removeSavedAccount(target.uid)
                        // §65 F2: the web store is per-app, not
                        // per-account — an account leaving the
                        // device takes the player's residue with it.
                        com.tuxunchat.android.util.PlayerDataCleaner.clear(app)
                        // §51 F3: the scoped settings keys go too.
                        app.settings.forgetAccount(target.uid)
                        // §63 F4: and its cloud-backup bookkeeping.
                        com.tuxunchat.android.ui.me.clearCloudBackupPrefs(app, target.uid)
                        app.haptics.perform(HapticLevel.L2)
                        if (target.uid == currentProfile.id) {
                            onLogout()
                        }
                    }
                }) {
                    Text(
                        stringResource(R.string.account_remove_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@Composable
fun FingerprintScreen(app: TuxunChatApp, profile: Profile, onBack: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    val clipLabel = stringResource(R.string.me_fingerprint_clip_label)
    val publicKey = app.keyVault.publicKeyBase64() ?: profile.publicKey
    val fingerprint = remember(publicKey) {
        if (publicKey.isBlank()) null else PublicKeyFingerprint.ofBase64(publicKey)
    }
    DetailScaffold(
        title = stringResource(R.string.me_fingerprint_title),
        onBack = onBack
    ) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        Icons.Filled.Fingerprint,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    if (fingerprint != null) {
                        Text(
                            text = fingerprint,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            stringResource(R.string.me_fingerprint_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            stringResource(R.string.me_fingerprint_none),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
            if (fingerprint != null) {
                Button(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                            as ClipboardManager
                        clipboard.setPrimaryClip(
                            ClipData.newPlainText(clipLabel, fingerprint)
                        )
                        copied = true
                        app.haptics.perform(HapticLevel.L2)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null)
                    Text(
                        if (copied) {
                            stringResource(R.string.me_fingerprint_copied)
                        } else {
                            stringResource(R.string.me_fingerprint_copy)
                        },
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun EncryptionInfoScreen(onBack: () -> Unit) {
    DetailScaffold(
        title = stringResource(R.string.me_encryption_title),
        onBack = onBack
    ) { padding ->
        ScrollPage(padding) {
            EncryptionCard(
                title = stringResource(R.string.me_encryption_what_title),
                body = stringResource(R.string.me_encryption_what_body)
            )
            EncryptionCard(
                title = stringResource(R.string.me_encryption_can_title),
                body = stringResource(R.string.me_encryption_can_body)
            )
            EncryptionCard(
                title = stringResource(R.string.me_encryption_cannot_title),
                body = stringResource(R.string.me_encryption_cannot_body)
            )
            EncryptionCard(
                title = stringResource(R.string.me_encryption_favorites_title),
                body = stringResource(R.string.me_encryption_favorites_body)
            )
        }
    }
}

@Composable
private fun EncryptionCard(title: String, body: String) {
    Card {
        Column(
            // §44 F5: text-only content card — the app-wide content
            // card inset is 16.dp (favorites, moments, cleanup,
            // destroy-status and crash-record cards).
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** One collapsible changelog card on the About page. */
@Composable
private fun ChangelogEntry(
    version: String,
    current: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    lines: String
) {
    Card {
        Column {
            ListItem(
                headlineContent = { Text(version) },
                supportingContent = {
                    Text(
                        if (current) {
                            stringResource(R.string.about_current)
                        } else {
                            stringResource(R.string.about_history)
                        }
                    )
                },
                colors = CardRowColors(),
                trailingContent = {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) {
                            stringResource(R.string.about_collapse)
                        } else {
                            stringResource(R.string.about_expand)
                        }
                    )
                },
                modifier = Modifier.clickableRow { onToggle() }
            )
            AnimatedVisibility(visible = expanded) {
                Text(
                    text = lines,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                )
            }
        }
    }
}

@Composable
fun AboutScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val entries = listOf(
        Triple("v2.3.111", true, R.string.about_log_2411),
        Triple("v2.3.110", false, R.string.about_log_2410),
        Triple("v2.3.109", false, R.string.about_log_2409),
        Triple("v2.3.108", false, R.string.about_log_2408),
        Triple("v2.3.107", false, R.string.about_log_2407),
        Triple("v2.3.106", false, R.string.about_log_2406),
        Triple("v2.3.105", false, R.string.about_log_2405),
        Triple("v2.3.104", false, R.string.about_log_2404),
        Triple("v2.3.103", false, R.string.about_log_2403),
        Triple("v2.3.102", false, R.string.about_log_2402),
        Triple("v2.3.101", false, R.string.about_log_2401),
        Triple("v2.3.100", false, R.string.about_log_2400),
        Triple("v2.3.99", false, R.string.about_log_2399),
        Triple("v2.3.98", false, R.string.about_log_2398),
        Triple("v2.3.97", false, R.string.about_log_2397),
        Triple("v2.3.96", false, R.string.about_log_2396),
        Triple("v2.3.95", false, R.string.about_log_2395),
        Triple("v2.3.94", false, R.string.about_log_2394),
        Triple("v2.3.93", false, R.string.about_log_2393),
        Triple("v2.3.92", false, R.string.about_log_2392),
        Triple("v2.3.91", false, R.string.about_log_2391),
        Triple("v2.3.90", false, R.string.about_log_2390),
        Triple("v2.3.89", false, R.string.about_log_2389),
        Triple("v2.3.88", false, R.string.about_log_2388),
        Triple("v2.3.87", false, R.string.about_log_2387),
        Triple("v2.3.86", false, R.string.about_log_2386),
        Triple("v2.3.85", false, R.string.about_log_2385),
        Triple("v2.3.84", false, R.string.about_log_2384),
        Triple("v2.3.83", false, R.string.about_log_2383),
        Triple("v2.3.82", false, R.string.about_log_2382),
        Triple("v2.3.81", false, R.string.about_log_2381),
        Triple("v2.3.80", false, R.string.about_log_2380),
        Triple("v2.3.79", false, R.string.about_log_2379),
        Triple("v2.3.78", false, R.string.about_log_2378),
        Triple("v2.3.77", false, R.string.about_log_2377),
        Triple("v2.3.76", false, R.string.about_log_2376),
        Triple("v2.3.75", false, R.string.about_log_2375),
        Triple("v2.3.74", false, R.string.about_log_2374),
        Triple("v2.3.73", false, R.string.about_log_2373),
        Triple("v2.3.72", false, R.string.about_log_2372),
        Triple("v2.3.71", false, R.string.about_log_2371),
        Triple("v2.3.70", false, R.string.about_log_2370),
        Triple("v2.3.69", false, R.string.about_log_2369),
        Triple("v2.3.68", false, R.string.about_log_2368),
        Triple("v2.3.67", false, R.string.about_log_2367),
        Triple("v2.3.66", false, R.string.about_log_2366),
        Triple("v2.3.65", false, R.string.about_log_2365),
        Triple("v2.3.64", false, R.string.about_log_2364),
        Triple("v2.3.63", false, R.string.about_log_2363),
        Triple("v2.3.62", false, R.string.about_log_2362),
        Triple("v2.3.61", false, R.string.about_log_2361),
        Triple("v2.3.60", false, R.string.about_log_2360),
        Triple("v2.3.59", false, R.string.about_log_2359),
        Triple("v2.3.58", false, R.string.about_log_2358),
        Triple("v2.3.57", false, R.string.about_log_2357),
        Triple("v2.3.56", false, R.string.about_log_2356),
        Triple("v2.3.55", false, R.string.about_log_2355),
        Triple("v2.3.54", false, R.string.about_log_2354),
        Triple("v2.3.53", false, R.string.about_log_2353),
        Triple("v2.3.52", false, R.string.about_log_2352),
        Triple("v2.3.51", false, R.string.about_log_2351),
        Triple("v2.3.50", false, R.string.about_log_2350),
        Triple("v2.3.49", false, R.string.about_log_2349),
        Triple("v2.3.48", false, R.string.about_log_2348),
        Triple("v2.3.47", false, R.string.about_log_2347),
        Triple("v2.3.46", false, R.string.about_log_2346),
        Triple("v2.3.45", false, R.string.about_log_2345),
        Triple("v2.3.44", false, R.string.about_log_2344),
        Triple("v2.3.43", false, R.string.about_log_2343),
        Triple("v2.3.42", false, R.string.about_log_2342),
        Triple("v2.3.41", false, R.string.about_log_2341),
        Triple("v2.3.40", false, R.string.about_log_2340),
        Triple("v2.3.39", false, R.string.about_log_2339),
        Triple("v2.3.38", false, R.string.about_log_2338),
        Triple("v2.3.37", false, R.string.about_log_2337),
        Triple("v2.3.36", false, R.string.about_log_2336),
        Triple("v2.3.35", false, R.string.about_log_2335),
        Triple("v2.3.34", false, R.string.about_log_2334),
        Triple("v2.3.33", false, R.string.about_log_2333),
        Triple("v2.3.32", false, R.string.about_log_2332),
        Triple("v2.3.31", false, R.string.about_log_2331),
        Triple("v2.3.30", false, R.string.about_log_2330),
        Triple("v2.3.29", false, R.string.about_log_2329),
        Triple("v2.3.28", false, R.string.about_log_2328),
        Triple("v2.3.27", false, R.string.about_log_2327),
        Triple("v2.3.26", false, R.string.about_log_2326),
        Triple("v2.3.25", false, R.string.about_log_2325),
        Triple("v2.3.24", false, R.string.about_log_2324),
        Triple("v2.3.23", false, R.string.about_log_2323),
        Triple("v2.3.22", false, R.string.about_log_2322),
        Triple("v2.3.21", false, R.string.about_log_2321),
        Triple("v2.3.20", false, R.string.about_log_2320),
        Triple("v2.3.19", false, R.string.about_log_2319),
        Triple("v2.3.18", false, R.string.about_log_2318),
        Triple("v2.3.17", false, R.string.about_log_2317),
        Triple("v2.3.16", false, R.string.about_log_2316),
        Triple("v2.3.15", false, R.string.about_log_2315),
        Triple("v2.3.14", false, R.string.about_log_2314),
        Triple("v2.3.13", false, R.string.about_log_2313),
        Triple("v2.3.12", false, R.string.about_log_2312),
        Triple("v2.3.11", false, R.string.about_log_2311),
        Triple("v2.3.10", false, R.string.about_log_2310),
        Triple("v2.3.9", false, R.string.about_log_239),
        Triple("v2.3.8", false, R.string.about_log_238),
        Triple("v2.3.7", false, R.string.about_log_237),
        Triple("v2.3.6", false, R.string.about_log_236),
        Triple("v2.3.5", false, R.string.about_log_235),
        Triple("v2.3.4", false, R.string.about_log_234),
        Triple("v2.3.3", false, R.string.about_log_233),
        Triple("v2.3.2", false, R.string.about_log_232),
        Triple("v2.3.1", false, R.string.about_log_231),
        Triple("v2.3.0", false, R.string.about_log_230),
        Triple("v2.2.26", false, R.string.about_log_2226),
        Triple("v2.2.25", false, R.string.about_log_2225),
        Triple("v2.2.24", false, R.string.about_log_2224),
        Triple("v2.2.23", false, R.string.about_log_2223),
        Triple("v2.2.22", false, R.string.about_log_2222),
        Triple("v2.2.21", false, R.string.about_log_2221),
        Triple("v2.2.20", false, R.string.about_log_2220),
        Triple("v2.2.19", false, R.string.about_log_2219),
        Triple("v2.2.18", false, R.string.about_log_2218),
        Triple("v2.2.17", false, R.string.about_log_2217),
        Triple("v2.2.16", false, R.string.about_log_2216),
        Triple("v2.2.15", false, R.string.about_log_2215),
        Triple("v2.2.14", false, R.string.about_log_2214),
        Triple("v2.2.13", false, R.string.about_log_2213),
        Triple("v2.2.12", false, R.string.about_log_2212),
        Triple("v2.2.11", false, R.string.about_log_2211),
        Triple("v2.2.10", false, R.string.about_log_2210),
        Triple("v2.2.9", false, R.string.about_log_229),
        Triple("v2.2.8", false, R.string.about_log_228),
        Triple("v2.2.7", false, R.string.about_log_227),
        Triple("v2.2.6", false, R.string.about_log_226),
        Triple("v2.2.5", false, R.string.about_log_225),
        Triple("v2.2.4", false, R.string.about_log_224),
        Triple("v2.2.3", false, R.string.about_log_223),
        Triple("v2.2.2", false, R.string.about_log_222),
        Triple("v2.2.1", false, R.string.about_log_221),
        Triple("v2.2.0", false, R.string.about_log_220),
        Triple("v2.1.6", false, R.string.about_log_216),
        Triple("v2.1.5", false, R.string.about_log_215),
        Triple("v2.1.4", false, R.string.about_log_214),
        Triple("v2.1.3", false, R.string.about_log_213),
        Triple("v2.1.2", false, R.string.about_log_212),
        Triple("v2.1.1", false, R.string.about_log_211),
        Triple("v2.1.0", false, R.string.about_log_210),
        Triple("v2.0.3", false, R.string.about_log_203),
        Triple("v2.0.2", false, R.string.about_log_202),
        Triple("v2.0.1", false, R.string.about_log_201),
        Triple("v2.0.0", false, R.string.about_log_200),
        Triple("v1.9.2", false, R.string.about_log_192),
        Triple("v1.9.1", false, R.string.about_log_191),
        Triple("v1.9.0", false, R.string.about_log_190),
        Triple("v1.8.0", false, R.string.about_log_180),
        Triple("v1.7.0", false, R.string.about_log_170),
        Triple("v1.6.0", false, R.string.about_log_160),
        Triple("v1.5.0", false, R.string.about_log_150),
        Triple("v1.4.0", false, R.string.about_log_140),
        Triple("v1.3.0", false, R.string.about_log_130),
        Triple("v1.2.0", false, R.string.about_log_120),
        Triple("v1.1.0", false, R.string.about_log_110),
        Triple("v1.0.0", false, R.string.about_log_100)
    )
    // §130 F1: the newest entry is open on entry — the default
    // used to be a hardcoded "v2.1.3", so every version since
    // opened on an ancient log while the current one sat folded.
    var expanded by remember { mutableStateOf(setOf(entries.first().first)) }
    DetailScaffold(title = stringResource(R.string.about_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("TuxunChat", style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // §74.6: long-press copies the version number.
                    modifier = Modifier.longPressCopy(BuildConfig.VERSION_NAME)
                )
                Text(
                    stringResource(R.string.about_tagline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            UpdateCheckCard(app = app)
            CrashRecordCard()
            Text(
                stringResource(R.string.about_changelog_title),
                style = MaterialTheme.typography.titleMedium
            )
            entries.forEach { (version, current, linesRes) ->
                ChangelogEntry(
                    version = version,
                    current = current,
                    expanded = version in expanded,
                    onToggle = {
                        expanded = if (version in expanded) {
                            expanded - version
                        } else {
                            expanded + version
                        }
                    },
                    lines = stringResource(linesRes)
                )
            }
        }
    }
}

/**
 * Last-crash record (§19.1, plain-words mode §27.3): the page leads
 * with a plain-language summary — when it happened, where, what the
 * problem is and what likely caused it — generated by the pure
 * CrashExplain parser. The raw stack folds away underneath,
 * untouched; copying takes the plain words AND the raw record, so
 * a forwarded report carries both.
 */
@Composable
private fun CrashRecordCard() {
    val context = LocalContext.current
    var record by remember {
        mutableStateOf(com.tuxunchat.android.util.CrashGuard.peek(context))
    }
    var copied by remember { mutableStateOf(false) }
    var showRaw by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.about_crash_title),
                style = MaterialTheme.typography.titleMedium
            )
            val current = record
            if (current == null) {
                Text(
                    stringResource(R.string.about_crash_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val explanation = remember(current) {
                    com.tuxunchat.android.util.CrashExplain.explain(current)
                }
                val plainText = crashPlainText(explanation)
                Text(
                    stringResource(R.string.about_crash_plain_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    plainText,
                    style = MaterialTheme.typography.bodyMedium
                )
                TextButton(onClick = { showRaw = !showRaw }) {
                    Text(
                        stringResource(
                            if (showRaw) R.string.about_crash_hide_raw
                            else R.string.about_crash_show_raw
                        )
                    )
                }
                if (showRaw) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(current, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val clipboard = context.getSystemService(
                            Context.CLIPBOARD_SERVICE
                        ) as ClipboardManager
                        clipboard.setPrimaryClip(
                            ClipData.newPlainText(
                                "TuxunChat crash record",
                                plainText + "\n\n----------\n\n" + current
                            )
                        )
                        copied = true
                    }) {
                        Text(stringResource(R.string.about_crash_copy_both))
                    }
                    TextButton(onClick = {
                        com.tuxunchat.android.util.CrashGuard.clear(context)
                        record = null
                        copied = false
                        showRaw = false
                    }) {
                        Text(stringResource(R.string.about_crash_clear))
                    }
                }
                if (copied) {
                    Text(
                        stringResource(R.string.about_crash_copied),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

/** Builds the plain-language block (display text and copy payload share it). */
@Composable
private fun crashPlainText(
    explanation: com.tuxunchat.android.util.CrashExplain.Result
): String {
    val lines = mutableListOf<String>()
    explanation.timeText?.let {
        lines += stringResource(R.string.about_crash_time, it)
    }
    explanation.versionText?.let {
        lines += stringResource(R.string.about_crash_version_line, it)
    }
    when (explanation.screen) {
        com.tuxunchat.android.util.CrashExplain.Screen.NONE -> {
            if (explanation.threadName != null && explanation.threadName != "main") {
                lines += stringResource(R.string.about_crash_where_bg)
            }
        }
        com.tuxunchat.android.util.CrashExplain.Screen.OTHER -> lines +=
            stringResource(
                R.string.about_crash_where,
                explanation.screenRaw ?: ""
            )
        else -> lines += stringResource(
            R.string.about_crash_where,
            stringResource(crashScreenNameRes(explanation.screen))
        )
    }
    lines += stringResource(
        R.string.about_crash_what,
        stringResource(crashKindWhatRes(explanation.kind))
    )
    crashKindCauseRes(explanation.kind)?.let { causeRes ->
        lines += stringResource(
            R.string.about_crash_cause,
            stringResource(causeRes)
        )
    }
    return lines.joinToString("\n")
}

private fun crashScreenNameRes(
    screen: com.tuxunchat.android.util.CrashExplain.Screen
): Int = when (screen) {
    com.tuxunchat.android.util.CrashExplain.Screen.MOMENTS ->
        R.string.about_crash_screen_moments
    com.tuxunchat.android.util.CrashExplain.Screen.SCAN ->
        R.string.about_crash_screen_scan
    com.tuxunchat.android.util.CrashExplain.Screen.CHAT ->
        R.string.about_crash_screen_chat
    com.tuxunchat.android.util.CrashExplain.Screen.GROUP ->
        R.string.about_crash_screen_group
    com.tuxunchat.android.util.CrashExplain.Screen.CALL ->
        R.string.about_crash_screen_call
    com.tuxunchat.android.util.CrashExplain.Screen.CONTACTS ->
        R.string.about_crash_screen_contacts
    com.tuxunchat.android.util.CrashExplain.Screen.ME ->
        R.string.about_crash_screen_me
    else -> R.string.about_crash_screen_main
}

private fun crashKindWhatRes(
    kind: com.tuxunchat.android.util.CrashExplain.Kind
): Int = when (kind) {
    com.tuxunchat.android.util.CrashExplain.Kind.UNBOUNDED_HEIGHT ->
        R.string.about_crash_kind_unbounded_what
    com.tuxunchat.android.util.CrashExplain.Kind.REALTIME_RESUBSCRIBE ->
        R.string.about_crash_kind_realtime_what
    com.tuxunchat.android.util.CrashExplain.Kind.PERMISSION_DENIED ->
        R.string.about_crash_kind_permission_what
    com.tuxunchat.android.util.CrashExplain.Kind.REQUEST_CODE_LIMIT ->
        R.string.about_crash_kind_requestcode_what
    com.tuxunchat.android.util.CrashExplain.Kind.NULL_POINTER ->
        R.string.about_crash_kind_nullpointer_what
    com.tuxunchat.android.util.CrashExplain.Kind.CLASS_CAST ->
        R.string.about_crash_kind_classcast_what
    com.tuxunchat.android.util.CrashExplain.Kind.OUT_OF_MEMORY ->
        R.string.about_crash_kind_oom_what
    com.tuxunchat.android.util.CrashExplain.Kind.STACK_OVERFLOW ->
        R.string.about_crash_kind_stackoverflow_what
    com.tuxunchat.android.util.CrashExplain.Kind.ILLEGAL_STATE ->
        R.string.about_crash_kind_illegalstate_what
    com.tuxunchat.android.util.CrashExplain.Kind.ILLEGAL_ARGUMENT ->
        R.string.about_crash_kind_illegalargument_what
    com.tuxunchat.android.util.CrashExplain.Kind.UNKNOWN ->
        R.string.about_crash_kind_unknown_what
}

private fun crashKindCauseRes(
    kind: com.tuxunchat.android.util.CrashExplain.Kind
): Int? = when (kind) {
    com.tuxunchat.android.util.CrashExplain.Kind.UNBOUNDED_HEIGHT ->
        R.string.about_crash_kind_unbounded_cause
    com.tuxunchat.android.util.CrashExplain.Kind.REALTIME_RESUBSCRIBE ->
        R.string.about_crash_kind_realtime_cause
    com.tuxunchat.android.util.CrashExplain.Kind.PERMISSION_DENIED ->
        R.string.about_crash_kind_permission_cause
    com.tuxunchat.android.util.CrashExplain.Kind.REQUEST_CODE_LIMIT ->
        R.string.about_crash_kind_requestcode_cause
    com.tuxunchat.android.util.CrashExplain.Kind.NULL_POINTER ->
        R.string.about_crash_kind_nullpointer_cause
    com.tuxunchat.android.util.CrashExplain.Kind.CLASS_CAST ->
        R.string.about_crash_kind_classcast_cause
    com.tuxunchat.android.util.CrashExplain.Kind.OUT_OF_MEMORY ->
        R.string.about_crash_kind_oom_cause
    com.tuxunchat.android.util.CrashExplain.Kind.STACK_OVERFLOW ->
        R.string.about_crash_kind_stackoverflow_cause
    com.tuxunchat.android.util.CrashExplain.Kind.ILLEGAL_STATE ->
        R.string.about_crash_kind_illegalstate_cause
    com.tuxunchat.android.util.CrashExplain.Kind.ILLEGAL_ARGUMENT ->
        R.string.about_crash_kind_illegalargument_cause
    com.tuxunchat.android.util.CrashExplain.Kind.UNKNOWN -> null
}

private fun dirSize(file: File): Long =
    if (!file.exists()) {
        0L
    } else if (file.isDirectory) {
        file.listFiles()?.sumOf { dirSize(it) } ?: 0L
    } else {
        file.length()
    }

/** §48.3: sizes go through the one shared formatter (util/ByteSize). */
private fun sizeLabel(bytes: Long): String = ByteSize.label(bytes)

/**
 * Real on-device storage sizes, itemised: the local (ciphertext)
 * message store plus the favorites/sticker data (§63 F5), the
 * sealed-image cache and the plain temp cache.
 * The message store is history, not cache — clearing never touches
 * it. Returns (messages & favorites, image cache, temp cache) byte
 * counts; the caller formats them with
 * R.string.settings_storage_detail.
 */
private fun storageSizes(context: Context): Triple<Long, Long, Long> {
    // Audit U14: the chat stores are per-account files since 1.9.2;
    // this page kept measuring the legacy global name, which no
    // longer exists, and reported the chat history as zero. Measure
    // the current account's one-to-one and group stores (the legacy
    // name only as a pre-adoption fallback).
    val uid = com.tuxunchat.android.data.AccountScope.currentUid
    val storeBytes = if (uid != null) {
        dirSize(File(context.filesDir, "chat_store_$uid.json")) +
            dirSize(File(context.filesDir, "group_store_$uid.json")) +
            // §63 F5: favorite attachment copies and the sticker
            // pack are user data living in filesDir too — leaving
            // them out made this row's numbers read as the app's
            // whole footprint while missing the largest user files.
            dirSize(File(context.filesDir, "favorites_$uid")) +
            dirSize(File(context.filesDir, "stickers_$uid"))
    } else {
        dirSize(File(context.filesDir, "chat_store.json")) +
            dirSize(File(context.filesDir, "favorites")) +
            dirSize(File(context.filesDir, "stickers"))
    }
    val imageBytes = dirSize(File(context.filesDir, "imgcache")) +
        dirSize(File(context.filesDir, "mediacache"))
    val cacheBytes = dirSize(context.cacheDir)
    return Triple(storeBytes, imageBytes, cacheBytes)
}

private fun clearCache(context: Context) {
    context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    File(context.filesDir, "imgcache").listFiles()?.forEach { it.deleteRecursively() }
    File(context.filesDir, "mediacache").listFiles()?.forEach { it.deleteRecursively() }
}
