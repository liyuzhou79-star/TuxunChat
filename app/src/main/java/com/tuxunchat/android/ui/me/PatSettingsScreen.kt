package com.tuxunchat.android.ui.me

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.PatRules
import kotlinx.coroutines.launch

/**
 * The pat-a-pat suffix editor (design card §29.3, WeChat layout):
 * one line — "朋友拍了拍我" plus the editable suffix — a plain
 * hint of where it shows, and a Done button that stays disabled
 * until something actually changed and is valid.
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
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val savedText = stringResource(R.string.pat_saved)
    val needsUpgradeText = stringResource(R.string.pat_needs_upgrade)
    val notConfiguredText = stringResource(R.string.me_not_configured)

    val overLimit = PatRules.count(input) > PatRules.MAX_LENGTH
    val changed = input.trim() != (profile.patSuffix ?: "")

    DetailScaffold(title = stringResource(R.string.pat_settings_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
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
                            stringResource(R.string.pat_row_label),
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
                                when (val outcome =
                                    app.profileRepo.updatePatSuffix(result.value)) {
                                    is MomentsOutcome.Ok -> {
                                        onProfileUpdated(
                                            profile.copy(patSuffix = result.value)
                                        )
                                        app.haptics.perform(HapticLevel.L2)
                                        Toast.makeText(
                                            context, savedText, Toast.LENGTH_SHORT
                                        ).show()
                                        onBack()
                                    }
                                    MomentsOutcome.NeedsUpgrade -> {
                                        error = needsUpgradeText
                                        app.haptics.perform(HapticLevel.L4)
                                    }
                                    is MomentsOutcome.Failed -> {
                                        error = outcome.message
                                        app.haptics.perform(HapticLevel.L4)
                                    }
                                    else -> {
                                        error = notConfiguredText
                                        app.haptics.perform(HapticLevel.L4)
                                    }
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
