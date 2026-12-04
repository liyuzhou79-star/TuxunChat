package com.tuxunchat.android.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.BuildConfig
import com.tuxunchat.android.R
import com.tuxunchat.android.data.SiteConfig
import com.tuxunchat.android.data.SiteConfigLogic
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.util.SafeLaunch
import com.tuxunchat.android.util.UpdateCheckOutcome
import com.tuxunchat.android.util.UpdateChecker
import kotlinx.coroutines.launch

/**
 * Shown when a route is opened directly while its site-wide
 * feature flag is off (§30.6): the entries are hidden, and a
 * deep link lands here instead of on a dead feature.
 */
@Composable
fun FeatureOffScreen(
    titleRes: Int,
    messageRes: Int,
    onBack: () -> Unit
) {
    DetailScaffold(title = stringResource(titleRes), onBack = onBack) { padding ->
        androidx.compose.foundation.layout.Box(modifier = Modifier.padding(padding)) {
            EmptyState(
                icon = Icons.Filled.Block,
                title = stringResource(messageRes)
            )
        }
    }
}

/**
 * The full-screen blocks of §30.6: deactivated account, maintenance
 * mode and the force-update floor. Rendered in front of the whole
 * navigation graph (like the loading gate), scrollable so every
 * button stays reachable on short screens (audit U5's lesson).
 * Every block offers retry (the admin may have just lifted it)
 * and sign-out (nobody is trapped on the screen).
 */
@Composable
fun BlockScreen(
    block: SiteConfigLogic.Block,
    config: SiteConfig,
    onRetry: () -> Unit,
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checkingUpdate by remember { mutableStateOf(false) }
    val openFailedText = stringResource(R.string.gate_force_open_failed)

    val icon = when (block) {
        SiteConfigLogic.Block.DEACTIVATED -> Icons.Filled.Block
        SiteConfigLogic.Block.MAINTENANCE -> Icons.Filled.Construction
        else -> Icons.Filled.SystemUpdateAlt
    }
    val title = stringResource(
        when (block) {
            SiteConfigLogic.Block.DEACTIVATED -> R.string.gate_deactivated_title
            SiteConfigLogic.Block.MAINTENANCE -> R.string.gate_maintenance_title
            else -> R.string.gate_force_title
        }
    )
    val body = when (block) {
        SiteConfigLogic.Block.DEACTIVATED ->
            stringResource(R.string.gate_deactivated_body)
        SiteConfigLogic.Block.MAINTENANCE ->
            config.maintenanceMessage.trim().ifEmpty {
                stringResource(R.string.gate_maintenance_default)
            }
        else -> stringResource(
            R.string.gate_force_body,
            BuildConfig.VERSION_NAME,
            config.minVersionText
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(28.dp))
        if (block == SiteConfigLogic.Block.FORCE_UPDATE) {
            Button(
                onClick = {
                    if (checkingUpdate) return@Button
                    checkingUpdate = true
                    scope.launch {
                        val result = UpdateChecker.fetchLatest()
                        checkingUpdate = false
                        when (result) {
                            is UpdateCheckOutcome.Failed -> {
                                Toast.makeText(
                                    context, openFailedText, Toast.LENGTH_LONG
                                ).show()
                            }
                            is UpdateCheckOutcome.Ok -> {
                                SafeLaunch.startActivity(
                                    context,
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(result.info.url)
                                    )
                                ) {
                                    Toast.makeText(
                                        context, openFailedText, Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    }
                },
                enabled = !checkingUpdate
            ) {
                Text(stringResource(R.string.gate_force_check))
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
        OutlinedButton(onClick = onRetry) {
            Text(stringResource(R.string.common_retry))
        }
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onLogout) {
            Text(stringResource(R.string.gate_sign_out))
        }
    }
}
