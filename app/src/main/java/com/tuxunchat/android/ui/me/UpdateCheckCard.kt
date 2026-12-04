package com.tuxunchat.android.ui.me

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.BuildConfig
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ReleaseInfo
import com.tuxunchat.android.util.UpdateCheckLogic
import com.tuxunchat.android.util.UpdateCheckOutcome
import com.tuxunchat.android.util.UpdateChecker
import com.tuxunchat.android.util.UpdateFailure
import kotlinx.coroutines.launch

private sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data class HasUpdate(val info: ReleaseInfo) : UpdateUi
    data object UpToDate : UpdateUi
    data class Failed(val reason: UpdateFailure) : UpdateUi
}

/** The failure line for an update-check reason (§166 F1). */
private fun updateFailureText(reason: UpdateFailure): Int = when (reason) {
    UpdateFailure.NO_NETWORK -> R.string.update_failed_network
    UpdateFailure.TIMEOUT -> R.string.update_failed_timeout
    UpdateFailure.RATE_LIMITED -> R.string.update_failed_rate_limited
    UpdateFailure.SERVER -> R.string.update_failed_server
    UpdateFailure.BAD_RESPONSE -> R.string.update_failed_bad_response
}

/**
 * Manual update check on the About page (design card §14.3): only
 * fires when tapped — no background polling. New versions are
 * downloaded from the GitHub release page in the browser.
 */
@Composable
fun UpdateCheckCard(app: TuxunChatApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<UpdateUi>(UpdateUi.Idle) }

    fun check() {
        if (ui == UpdateUi.Checking) return
        ui = UpdateUi.Checking
        scope.launch {
            ui = when (val result = UpdateChecker.fetchLatest()) {
                is UpdateCheckOutcome.Failed -> {
                    app.haptics.perform(HapticLevel.L4)
                    UpdateUi.Failed(result.reason)
                }
                is UpdateCheckOutcome.Ok -> {
                    val latest = result.info
                    if (UpdateCheckLogic.isNewer(latest.tag, BuildConfig.VERSION_NAME)) {
                        app.haptics.perform(HapticLevel.L3)
                        UpdateUi.HasUpdate(latest)
                    } else {
                        app.haptics.perform(HapticLevel.L2)
                        UpdateUi.UpToDate
                    }
                }
            }
        }
    }

    Card {
        Column {
            ListItem(
                headlineContent = { Text(stringResource(R.string.update_title)) },
                supportingContent = {
                    Text(stringResource(R.string.update_current, BuildConfig.VERSION_NAME))
                },
                leadingContent = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) },
                trailingContent = {
                    when (ui) {
                        UpdateUi.Checking -> CircularProgressIndicator(
                            modifier = Modifier.size(20.dp)
                        )
                        else -> Icon(Icons.Filled.ChevronRight, contentDescription = null)
                    }
                },
                modifier = Modifier.clickableRow {
                    app.haptics.perform(HapticLevel.L1)
                    check()
                }
            )
            when (val state = ui) {
                is UpdateUi.HasUpdate -> Column(
                    modifier = Modifier.padding(
                        start = 16.dp, end = 16.dp, bottom = 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(R.string.update_has_new, state.info.tag.removePrefix("v")),
                        style = MaterialTheme.typography.titleMedium
                    )
                    val summary = UpdateCheckLogic.summaryLines(state.info.body)
                    if (summary.isNotEmpty()) {
                        Text(
                            summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            com.tuxunchat.android.util.SafeLaunch.startActivity(
                                context,
                                Intent(Intent.ACTION_VIEW, Uri.parse(state.info.url))
                            ) {
                                android.widget.Toast.makeText(
                                    context,
                                    com.tuxunchat.android.util.Str.get(
                                        com.tuxunchat.android.R.string.ext_open_failed
                                    ),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.update_download))
                    }
                }
                UpdateUi.UpToDate -> Text(
                    stringResource(R.string.update_up_to_date),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        start = 16.dp, end = 16.dp, bottom = 16.dp
                    )
                )
                is UpdateUi.Failed -> Column(
                    modifier = Modifier.padding(
                        start = 16.dp, end = 16.dp, bottom = 8.dp
                    )
                ) {
                    Text(
                        stringResource(updateFailureText(state.reason)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    TextButton(onClick = { check() }) { Text(stringResource(R.string.common_retry)) }
                }
                else -> Unit
            }
        }
    }
}
