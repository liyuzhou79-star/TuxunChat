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
import com.tuxunchat.android.BuildConfig
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ReleaseInfo
import com.tuxunchat.android.util.UpdateCheckLogic
import com.tuxunchat.android.util.UpdateChecker
import kotlinx.coroutines.launch

private sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data class HasUpdate(val info: ReleaseInfo) : UpdateUi
    data object UpToDate : UpdateUi
    data object Failed : UpdateUi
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
            val latest = UpdateChecker.fetchLatest()
            ui = when {
                latest == null -> {
                    app.haptics.perform(HapticLevel.L4)
                    UpdateUi.Failed
                }
                UpdateCheckLogic.isNewer(latest.tag, BuildConfig.VERSION_NAME) -> {
                    app.haptics.perform(HapticLevel.L3)
                    UpdateUi.HasUpdate(latest)
                }
                else -> {
                    app.haptics.perform(HapticLevel.L2)
                    UpdateUi.UpToDate
                }
            }
        }
    }

    Card {
        Column {
            ListItem(
                headlineContent = { Text("检查更新") },
                supportingContent = {
                    Text("当前版本 ${BuildConfig.VERSION_NAME}；想知道有没有新版，点一下才查，不会自己在后台查")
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
                        "有新版本 ${state.info.tag.removePrefix("v")} 可以用了",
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
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(state.info.url))
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("去下载新版")
                    }
                }
                UpdateUi.UpToDate -> Text(
                    "已经是最新版了",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        start = 16.dp, end = 16.dp, bottom = 16.dp
                    )
                )
                UpdateUi.Failed -> Column(
                    modifier = Modifier.padding(
                        start = 16.dp, end = 16.dp, bottom = 8.dp
                    )
                ) {
                    Text(
                        "没查到，可能是网络问题",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    TextButton(onClick = { check() }) { Text("再试一次") }
                }
                else -> Unit
            }
        }
    }
}
