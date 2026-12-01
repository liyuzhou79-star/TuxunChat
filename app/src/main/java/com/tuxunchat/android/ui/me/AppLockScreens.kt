package com.tuxunchat.android.ui.me

import android.app.Activity
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.biometric.BiometricManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.AppLock
import com.tuxunchat.android.util.AppLockLogic
import com.tuxunchat.android.util.HapticLevel
import kotlinx.coroutines.delay

/** Digits-only PIN entry field shared by the three lock dialogs. */
@Composable
private fun PinField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?
) {
    OutlinedTextField(
        value = value,
        onValueChange = { input ->
            onValueChange(
                input.filter { it in '0'..'9' }.take(AppLockLogic.MAX_PIN_LENGTH)
            )
        },
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { message -> { Text(message) } },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * App lock settings (design card §18.2): on/off switch guarded by PIN
 * setup / verification dialogs, the relock delay choice and a
 * change-PIN flow (verify old, then set new).
 */
@Composable
fun AppLockSettingsScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(app.appLock.isEnabled()) }
    var relockMinutes by remember { mutableIntStateOf(app.appLock.relockMinutes()) }
    var showSetPin by remember { mutableStateOf(false) }
    var showDisable by remember { mutableStateOf(false) }
    var showChangePin by remember { mutableStateOf(false) }

    val enabledToast = stringResource(R.string.lock_enabled_toast)
    val disabledToast = stringResource(R.string.lock_disabled_toast)
    val pinChangedToast = stringResource(R.string.lock_pin_changed_toast)

    fun toast(text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    DetailScaffold(title = stringResource(R.string.lock_settings_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column {
                    ListItem(
                        colors = CardRowColors(),
                        headlineContent = { Text(stringResource(R.string.lock_enable_title)) },
                        supportingContent = { Text(stringResource(R.string.lock_enable_desc)) },
                        leadingContent = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        trailingContent = {
                            Switch(
                                checked = enabled,
                                onCheckedChange = { wantOn ->
                                    app.haptics.perform(HapticLevel.L1)
                                    if (wantOn) showSetPin = true else showDisable = true
                                }
                            )
                        }
                    )
                    if (enabled) {
                        GroupDivider(56.dp)
                        ListItem(
                            colors = CardRowColors(),
                            headlineContent = { Text(stringResource(R.string.lock_change_pin)) },
                            leadingContent = { Icon(Icons.Filled.Lock, contentDescription = null) },
                            modifier = Modifier.clickableRow {
                                app.haptics.perform(HapticLevel.L1)
                                showChangePin = true
                            }
                        )
                    }
                }
            }
            if (enabled) {
                Card {
                    Column(modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(
                            stringResource(R.string.lock_relock_title),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        Text(
                            stringResource(R.string.lock_relock_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        val options = listOf(
                            0 to stringResource(R.string.lock_relock_now),
                            1 to stringResource(R.string.lock_relock_1min),
                            5 to stringResource(R.string.lock_relock_5min)
                        )
                        options.forEach { (minutes, label) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickableRow {
                                        relockMinutes = minutes
                                        app.appLock.setRelockMinutes(minutes)
                                        app.haptics.perform(HapticLevel.L2)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                RadioButton(
                                    selected = relockMinutes == minutes,
                                    onClick = {
                                        relockMinutes = minutes
                                        app.appLock.setRelockMinutes(minutes)
                                        app.haptics.perform(HapticLevel.L2)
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
            }
        }
    }

    if (showSetPin) {
        var pin1 by remember { mutableStateOf("") }
        var pin2 by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        val badShape = stringResource(R.string.lock_pin_bad_shape)
        val mismatch = stringResource(R.string.lock_pin_mismatch)
        AlertDialog(
            onDismissRequest = { showSetPin = false },
            title = { Text(stringResource(R.string.lock_set_pin_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PinField(
                        value = pin1,
                        onValueChange = { pin1 = it; error = null },
                        label = stringResource(R.string.lock_set_pin_hint),
                        error = null
                    )
                    PinField(
                        value = pin2,
                        onValueChange = { pin2 = it; error = null },
                        label = stringResource(R.string.lock_confirm_pin_hint),
                        error = error
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when {
                        !AppLockLogic.isPinShape(pin1) -> {
                            error = badShape
                            app.haptics.perform(HapticLevel.L4)
                        }
                        pin1 != pin2 -> {
                            error = mismatch
                            app.haptics.perform(HapticLevel.L4)
                        }
                        else -> {
                            app.appLock.setPin(pin1)
                            enabled = true
                            showSetPin = false
                            app.haptics.perform(HapticLevel.L2)
                            toast(enabledToast)
                        }
                    }
                }) { Text(stringResource(R.string.common_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showSetPin = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showDisable) {
        var pin by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        val wrong = stringResource(R.string.lock_pin_wrong)
        val cooldownTemplate = stringResource(R.string.lock_unlock_cooldown)
        AlertDialog(
            onDismissRequest = { showDisable = false },
            title = { Text(stringResource(R.string.lock_disable_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(R.string.lock_disable_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    PinField(
                        value = pin,
                        onValueChange = { pin = it; error = null },
                        label = stringResource(R.string.lock_pin_hint),
                        error = error
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val remaining = app.appLock.cooldownRemainingMs()
                    when {
                        remaining > 0L -> {
                            error = cooldownTemplate.format(
                                ((remaining + 999L) / 1000L).toInt()
                            )
                            app.haptics.perform(HapticLevel.L4)
                        }
                        app.appLock.disable(pin) -> {
                            enabled = false
                            showDisable = false
                            app.haptics.perform(HapticLevel.L2)
                            toast(disabledToast)
                        }
                        else -> {
                            error = wrong
                            app.haptics.perform(HapticLevel.L4)
                        }
                    }
                }) { Text(stringResource(R.string.common_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showDisable = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showChangePin) {
        var oldPin by remember { mutableStateOf("") }
        var newPin by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        val wrong = stringResource(R.string.lock_pin_wrong)
        val badShape = stringResource(R.string.lock_pin_bad_shape)
        val cooldownTemplate = stringResource(R.string.lock_unlock_cooldown)
        AlertDialog(
            onDismissRequest = { showChangePin = false },
            title = { Text(stringResource(R.string.lock_change_pin)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PinField(
                        value = oldPin,
                        onValueChange = { oldPin = it; error = null },
                        label = stringResource(R.string.lock_old_pin_hint),
                        error = null
                    )
                    PinField(
                        value = newPin,
                        onValueChange = { newPin = it; error = null },
                        label = stringResource(R.string.lock_new_pin_hint),
                        error = error
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when (app.appLock.verifyPin(oldPin)) {
                        AppLock.Verify.COOLDOWN -> {
                            val remaining = app.appLock.cooldownRemainingMs()
                            error = cooldownTemplate.format(
                                ((remaining + 999L) / 1000L).toInt()
                            )
                            app.haptics.perform(HapticLevel.L4)
                        }
                        AppLock.Verify.WRONG -> {
                            error = wrong
                            app.haptics.perform(HapticLevel.L4)
                        }
                        AppLock.Verify.OK -> {
                            if (!AppLockLogic.isPinShape(newPin)) {
                                error = badShape
                                app.haptics.perform(HapticLevel.L4)
                            } else {
                                app.appLock.setPin(newPin)
                                showChangePin = false
                                app.haptics.perform(HapticLevel.L2)
                                toast(pinChangedToast)
                            }
                        }
                    }
                }) { Text(stringResource(R.string.common_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showChangePin = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

/**
 * Full-screen lock page (design card §18.2): app name, PIN dots and a
 * numeric pad, plus a fingerprint shortcut when strong biometrics are
 * available. Nothing of the app's content shows behind it; a wrong
 * PIN only shakes the error line, and the 30-second cooldown disables
 * the pad with a live countdown.
 */
@Composable
fun AppLockUnlockScreen(app: TuxunChatApp, onUnlocked: () -> Unit) {
    val context = LocalContext.current
    var entered by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var cooldownMs by remember { mutableLongStateOf(app.appLock.cooldownRemainingMs()) }

    val wrongText = stringResource(R.string.lock_pin_wrong)
    val promptTitle = stringResource(R.string.lock_unlock_prompt_title)
    val promptSubtitle = stringResource(R.string.lock_unlock_prompt_subtitle)
    val cancelText = stringResource(R.string.common_cancel)

    val biometricAvailable = remember {
        runCatching {
            BiometricManager.from(context).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG
            ) == BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
    }

    fun showBiometric() {
        val activity = context as? Activity ?: return
        runCatching {
            // Framework BiometricPrompt (API 28+; minSdk is 29) instead
            // of the androidx one: the androidx prompt needs a
            // FragmentActivity host, and hosting MainActivity as a
            // FragmentActivity made every activity-result launch crash
            // with "Can only use lower 16 bits for requestCode"
            // (v2.0.2 fix). The capability check above still uses the
            // androidx BiometricManager, which needs no activity.
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(promptTitle)
                .setSubtitle(promptSubtitle)
                .setNegativeButton(cancelText, executor) { _, _ ->
                    // Cancelled: stay on PIN entry.
                }
                .build()
            prompt.authenticate(
                CancellationSignal(),
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult?
                    ) {
                        app.haptics.perform(HapticLevel.L2)
                        onUnlocked()
                    }

                    override fun onAuthenticationError(
                        errorCode: Int,
                        errString: CharSequence?
                    ) {
                        // Cancelled or unavailable: stay on PIN entry.
                    }

                    override fun onAuthenticationFailed() {
                        app.haptics.perform(HapticLevel.L4)
                    }
                }
            )
        }
    }

    // Offer biometrics first (§18.2); PIN is the fallback.
    LaunchedEffect(Unit) {
        if (biometricAvailable) showBiometric()
    }

    val coolingDown = cooldownMs > 0L
    LaunchedEffect(coolingDown) {
        while (cooldownMs > 0L) {
            delay(500L)
            cooldownMs = app.appLock.cooldownRemainingMs()
        }
    }

    fun submit(pin: String) {
        when (app.appLock.verifyPin(pin)) {
            AppLock.Verify.OK -> {
                app.haptics.perform(HapticLevel.L2)
                onUnlocked()
            }
            AppLock.Verify.WRONG -> {
                app.haptics.perform(HapticLevel.L4)
                error = wrongText
                entered = ""
            }
            AppLock.Verify.COOLDOWN -> {
                app.haptics.perform(HapticLevel.L4)
                error = null
                entered = ""
                cooldownMs = app.appLock.cooldownRemainingMs()
            }
        }
    }

    fun onDigit(digit: String) {
        if (coolingDown) return
        if (entered.length >= AppLockLogic.MAX_PIN_LENGTH) return
        val next = entered + digit
        entered = next
        error = null
        app.haptics.perform(HapticLevel.L1)
        if (next.length >= AppLockLogic.MAX_PIN_LENGTH) submit(next)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Audit U1 (§32.5): the page is ~800dp tall; without a
            // scroll the keypad's last row and the unlock button
            // fall off small/landscape/large-font screens and a
            // 4–5 digit PIN owner is locked out by their own lock.
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Icon(
            Icons.Filled.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(56.dp)
        )
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium
        )
        Text(
            stringResource(R.string.lock_unlock_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Box(
            modifier = Modifier.height(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(entered.length) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .background(
                                MaterialTheme.colorScheme.primary,
                                CircleShape
                            )
                    )
                }
            }
        }
        when {
            coolingDown -> Text(
                stringResource(
                    R.string.lock_unlock_cooldown,
                    ((cooldownMs + 999L) / 1000L).toInt()
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
            error != null -> Text(
                error!!,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
            else -> Text(
                stringResource(R.string.lock_unlock_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9")
            )
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { digit ->
                        FilledTonalButton(
                            onClick = { onDigit(digit) },
                            enabled = !coolingDown,
                            shape = CircleShape,
                            modifier = Modifier.size(72.dp)
                        ) {
                            Text(
                                digit,
                                style = MaterialTheme.typography.headlineSmall
                            )
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (biometricAvailable) {
                    FilledTonalButton(
                        onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            showBiometric()
                        },
                        enabled = !coolingDown,
                        shape = CircleShape,
                        modifier = Modifier.size(72.dp)
                    ) {
                        Icon(
                            Icons.Filled.Fingerprint,
                            contentDescription = stringResource(
                                R.string.lock_unlock_biometric
                            )
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(72.dp))
                }
                FilledTonalButton(
                    onClick = { onDigit("0") },
                    enabled = !coolingDown,
                    shape = CircleShape,
                    modifier = Modifier.size(72.dp)
                ) {
                    Text("0", style = MaterialTheme.typography.headlineSmall)
                }
                FilledTonalButton(
                    onClick = {
                        if (!coolingDown && entered.isNotEmpty()) {
                            entered = entered.dropLast(1)
                            error = null
                            app.haptics.perform(HapticLevel.L1)
                        }
                    },
                    enabled = !coolingDown && entered.isNotEmpty(),
                    shape = CircleShape,
                    modifier = Modifier.size(72.dp)
                ) {
                    Icon(
                        Icons.Filled.Backspace,
                        contentDescription = stringResource(R.string.lock_delete)
                    )
                }
            }
        }
        Button(
            onClick = { submit(entered) },
            enabled = !coolingDown &&
                entered.length in AppLockLogic.MIN_PIN_LENGTH..AppLockLogic.MAX_PIN_LENGTH,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.lock_unlock_action))
        }
    }
}
