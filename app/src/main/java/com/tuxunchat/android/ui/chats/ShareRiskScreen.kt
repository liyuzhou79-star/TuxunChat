package com.tuxunchat.android.ui.chats

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.SafeLaunch
import kotlinx.coroutines.launch

/**
 * The screen-share risk gate (§79.4): the sharer reads what
 * sharing actually means — in plain words, including the scam
 * warning — and only the explicit confirm button moves on, into
 * the system's own projection consent. There is no skip and no
 * countdown: cancel is the only other way out, and until the
 * session really starts the peer sees nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareRiskScreen(
    app: TuxunChatApp,
    peerId: String,
    requestId: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val consentDeniedText = stringResource(R.string.share_consent_denied)
    val failInCallText = stringResource(R.string.share_fail_in_call)
    val failGenericText = stringResource(R.string.share_fail_generic)

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != android.app.Activity.RESULT_OK) {
            android.widget.Toast.makeText(
                context, consentDeniedText, android.widget.Toast.LENGTH_SHORT
            ).show()
            onBack()
            return@rememberLauncherForActivityResult
        }
        val started = app.callController.startShareSession(
            peerId, requestId, result.resultCode, result.data
        )
        if (started) {
            app.haptics.perform(HapticLevel.L2)
        } else {
            val inCall = app.callController.state.value !is
                com.tuxunchat.android.data.CallState.Idle
            android.widget.Toast.makeText(
                context,
                if (inCall) failInCallText else failGenericText,
                android.widget.Toast.LENGTH_SHORT
            ).show()
            app.haptics.perform(HapticLevel.L4)
        }
        onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.share_risk_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Icon(
                Icons.Filled.ScreenShare,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.CenterHorizontally)
                    .size(40.dp)
            )
            Spacer(Modifier.height(16.dp))
            val lines = listOf(
                R.string.share_risk_1,
                R.string.share_risk_2,
                R.string.share_risk_3,
                R.string.share_risk_4,
                R.string.share_risk_5
            )
            lines.forEach { line ->
                Text(
                    stringResource(line),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    val manager = context.getSystemService(
                        android.content.Context.MEDIA_PROJECTION_SERVICE
                    ) as? android.media.projection.MediaProjectionManager
                    val intent = manager?.createScreenCaptureIntent()
                    if (intent != null) {
                        SafeLaunch.launch(consentLauncher, intent)
                    } else {
                        scope.launch {
                            android.widget.Toast.makeText(
                                context, failGenericText,
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.share_risk_confirm))
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.common_cancel))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
