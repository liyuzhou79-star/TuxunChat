package com.tuxunchat.android.ui.me

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.chats.patVerbDisplay
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.PatRules
import com.tuxunchat.android.util.PatVerbLogic
import kotlinx.coroutines.launch

/**
 * The double-tap-avatar settings (design card §29.3 + §76.5;
 * renamed from the pat-a-pat editor): the verb template is the
 * top card — one radio row per verb, each previewing the whole
 * line — and the suffix editor keeps its historic shape below.
 * Both are the *target's* settings: friends double-tapping my
 * avatar produce "X <verb> me<suffix>" with my choices, snapshotted
 * into the envelope at send time.
 */
@Composable
fun PatSettingsScreen(
    app: TuxunChatApp,
    profile: Profile,
    onProfileUpdated: (Profile) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember(profile.id) { mutableStateOf(profile.patSuffix ?: "") }
    var verb by remember(profile.id) {
        mutableStateOf(PatVerbLogic.normalize(profile.patVerb))
    }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val savedText = stringResource(R.string.pat_saved)
    val needsUpgradeText = stringResource(R.string.pat_needs_upgrade)
    val notConfiguredText = stringResource(R.string.me_not_configured)

    val overLimit = PatRules.count(input) > PatRules.MAX_LENGTH
    val suffixChanged = input.trim() != (profile.patSuffix ?: "")
    val verbChanged = verb != PatVerbLogic.normalize(profile.patVerb)
    val changed = suffixChanged || verbChanged

    DetailScaffold(title = stringResource(R.string.pat_settings_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    Text(
                        stringResource(R.string.pat_verb_label),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                    for (key in PatVerbLogic.KEYS) {
                        val verbText = patVerbDisplay(key)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = verb == key,
                                    onClick = {
                                        verb = key
                                        error = null
                                        app.haptics.perform(HapticLevel.L1)
                                    }
                                )
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            RadioButton(
                                selected = verb == key,
                                onClick = {
                                    verb = key
                                    error = null
                                }
                            )
                            Column(modifier = Modifier.padding(start = 4.dp)) {
                                Text(
                                    verbText,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    stringResource(
                                        R.string.pat_preview,
                                        verbText
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.pat_suffix_label),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        OutlinedTextField(
                            value = input,
                            onValueChange = {
                                input = it
                                error = null
                            },
                            singleLine = true,
                            isError = error != null || overLimit,
                            trailingIcon = {
                                if (input.isNotEmpty()) {
                                    IconButton(onClick = { input = "" }) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = stringResource(
                                                R.string.common_clear
                                            )
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        error ?: stringResource(
                            R.string.pat_count,
                            PatRules.count(input),
                            PatRules.MAX_LENGTH
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error != null || overLimit) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Text(
                        stringResource(R.string.pat_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Button(
                onClick = {
                    when (val result = PatRules.validate(input)) {
                        is PatRules.Result.Error -> {
                            error = result.message
                            app.haptics.perform(HapticLevel.L4)
                        }
                        is PatRules.Result.Ok -> {
                            saving = true
                            scope.launch {
                                var working = profile
                                var failure: String? = null
                                // §77 F4: the suffix and the verb save
                                // independently — a verb that cannot
                                // save yet (schema-v17 not run) must
                                // not take an unrelated suffix edit
                                // down with it. Whatever did save is
                                // applied below; the failure line
                                // names the part that is still
                                // waiting, and the success toast only
                                // speaks when everything saved.
                                if (suffixChanged) {
                                    when (val suffixOutcome =
                                        app.profileRepo.updatePatSuffix(result.value)) {
                                        is MomentsOutcome.Ok ->
                                            working = working.copy(patSuffix = result.value)
                                        MomentsOutcome.NeedsUpgrade ->
                                            failure = needsUpgradeText
                                        is MomentsOutcome.Failed ->
                                            failure = suffixOutcome.message
                                        else -> failure = notConfiguredText
                                    }
                                }
                                if (verbChanged) {
                                    when (val verbOutcome =
                                        app.profileRepo.updatePatVerb(verb)) {
                                        is MomentsOutcome.Ok ->
                                            working = working.copy(patVerb = verb)
                                        MomentsOutcome.NeedsUpgrade ->
                                            failure = needsUpgradeText
                                        is MomentsOutcome.Failed ->
                                            failure = verbOutcome.message
                                        else -> failure = notConfiguredText
                                    }
                                }
                                if (failure == null) {
                                    onProfileUpdated(working)
                                    app.haptics.perform(HapticLevel.L2)
                                    Toast.makeText(
                                        context, savedText, Toast.LENGTH_SHORT
                                    ).show()
                                    onBack()
                                } else {
                                    if (working != profile) onProfileUpdated(working)
                                    error = failure
                                    app.haptics.perform(HapticLevel.L4)
                                }
                                saving = false
                            }
                        }
                    }
                },
                enabled = !saving && changed && !overLimit,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (saving) {
                        stringResource(R.string.me_saving)
                    } else {
                        stringResource(R.string.common_done)
                    }
                )
            }
        }
    }
}
