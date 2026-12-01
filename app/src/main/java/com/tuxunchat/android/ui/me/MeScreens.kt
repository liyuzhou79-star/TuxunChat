package com.tuxunchat.android.ui.me

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.BuildConfig
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.crypto.PublicKeyFingerprint
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.auth.BackupStep
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.RemoteImageCache
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.util.DisplayNameRules
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(
    app: TuxunChatApp,
    profile: Profile,
    onProfileUpdated: (Profile) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localOnly by app.settings.avatarLocalOnly.collectAsState(initial = false)

    var nameInput by remember(profile.id) { mutableStateOf(profile.displayName) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var savingName by remember { mutableStateOf(false) }
    var savingAvatar by remember { mutableStateOf(false) }
    var avatarError by remember { mutableStateOf<String?>(null) }
    // Bumped after every local avatar write so the block re-reads the file.
    var avatarTick by remember { mutableIntStateOf(0) }

    fun toast(text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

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
                avatarError = "这张图读不出来，换一张试试"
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
                    toast("头像换好了")
                }
                MomentsOutcome.NeedsUpgrade -> {
                    app.settings.setAvatarLocalOnly(true)
                    avatarError = "服务器的图片空间还没开，这张头像先只存在这台手机上，好友还看不到"
                    app.haptics.perform(HapticLevel.L2)
                }
                MomentsOutcome.NotConfigured -> {
                    app.settings.setAvatarLocalOnly(true)
                    avatarError = "服务器还没配置好，这张头像先只存在这台手机上，好友还看不到"
                    app.haptics.perform(HapticLevel.L2)
                }
                is MomentsOutcome.Failed -> {
                    app.settings.setAvatarLocalOnly(true)
                    avatarError = "头像没传上去（${outcome.message}），先只存在这台手机上，好友还看不到"
                    app.haptics.perform(HapticLevel.L4)
                }
            }
            savingAvatar = false
        }
    }

    DetailScaffold(title = "个人资料", onBack = onBack) { padding ->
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
                                    pickAvatar.launch(
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly
                                        )
                                    )
                                },
                                enabled = !savingAvatar
                            ) {
                                Text(if (savingAvatar) "正在保存…" else "更换头像")
                            }
                            Text(
                                "选一张图，会自动裁成方形",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (localOnly) {
                        Text(
                            "当前头像只存在这台手机上，好友还看不到；等服务器图片空间开了，重新保存一次就能传上去。",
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
                    Text("昵称", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = {
                            nameInput = it
                            nameError = null
                        },
                        label = { Text("昵称") },
                        singleLine = true,
                        isError = nameError != null,
                        supportingText = {
                            Text(nameError ?: "最多 ${DisplayNameRules.MAX_LENGTH} 个字，好友看到的就是它")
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
                                                toast("昵称保存好了")
                                            }
                                            is MomentsOutcome.Failed -> {
                                                nameError = outcome.message
                                                app.haptics.perform(HapticLevel.L4)
                                            }
                                            else -> {
                                                nameError = "服务器还没配置好，暂时存不了"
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
                        Text(if (savingName) "正在保存…" else "保存昵称")
                    }
                }
            }
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "用户名：${profile.username}",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        "用户名是登录用的账号，注册之后不能改。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        if (profile.activated) "账号状态：已激活" else "账号状态：还没激活",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!profile.createdAt.isNullOrBlank()) {
                        Text(
                            "注册时间：${profile.createdAt.take(10)}",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    app: TuxunChatApp,
    onOpenFingerprint: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenEncryptionInfo: () -> Unit,
    onOpenChatBackground: () -> Unit,
    onOpenAbout: () -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vibration by app.settings.vibrationEnabled.collectAsState(initial = true)
    val dynamicColor by app.settings.dynamicColor.collectAsState(initial = false)
    val notifications by app.settings.notificationsEnabled.collectAsState(initial = true)
    var cacheSize by remember { mutableStateOf(storageText(context)) }
    var showLogoutDialog by remember { mutableStateOf(false) }

    DetailScaffold(title = "设置", onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column {
                    ListItem(
                        headlineContent = { Text("消息通知") },
                        supportingContent = {
                            Text(
                                "有新消息时在通知栏提醒你，只显示是谁发来的，不显示内容。" +
                                    "App 在后台被系统杀掉后就收不到提醒了，重新打开会自动补齐。"
                            )
                        },
                        leadingContent = { Icon(Icons.Filled.Notifications, contentDescription = null) },
                        trailingContent = {
                            Switch(
                                checked = notifications,
                                onCheckedChange = { value ->
                                    scope.launch { app.settings.setNotificationsEnabled(value) }
                                    app.haptics.perform(HapticLevel.L2)
                                }
                            )
                        }
                    )
                }
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = { Text("震动反馈") },
                        supportingContent = { Text("点按、发送、成功失败都有手感") },
                        leadingContent = { Icon(Icons.Filled.Vibration, contentDescription = null) },
                        trailingContent = {
                            Switch(
                                checked = vibration,
                                onCheckedChange = { value ->
                                    scope.launch { app.settings.setVibrationEnabled(value) }
                                    if (value) app.haptics.perform(HapticLevel.L2)
                                }
                            )
                        }
                    )
                    ListItem(
                        headlineContent = { Text("外观") },
                        supportingContent = {
                            Text("默认是紫色主题；打开后跟随系统壁纸取色")
                        },
                        leadingContent = { Icon(Icons.Filled.Palette, contentDescription = null) },
                        trailingContent = {
                            Switch(
                                checked = dynamicColor,
                                onCheckedChange = { value ->
                                    scope.launch { app.settings.setDynamicColor(value) }
                                    app.haptics.perform(HapticLevel.L2)
                                }
                            )
                        }
                    )
                }
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = { Text("我的公钥指纹") },
                        supportingContent = { Text("和好友当面对一对，确认没被人冒充") },
                        leadingContent = { Icon(Icons.Filled.Fingerprint, contentDescription = null) },
                        trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenFingerprint()
                        }
                    )
                    ListItem(
                        headlineContent = { Text("密钥备份与恢复") },
                        supportingContent = { Text("重设恢复密码，把密钥备份到服务器，换手机能找回") },
                        leadingContent = { Icon(Icons.Filled.Key, contentDescription = null) },
                        trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenBackup()
                        }
                    )
                    ListItem(
                        headlineContent = { Text("加密说明") },
                        supportingContent = { Text("端到端加密能防什么、防不住什么") },
                        leadingContent = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenEncryptionInfo()
                        }
                    )
                }
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = { Text("聊天背景") },
                        supportingContent = { Text("给所有聊天页换一张背景图，只存在这台手机上") },
                        leadingContent = { Icon(Icons.Filled.Image, contentDescription = null) },
                        trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenChatBackground()
                        }
                    )
                }
            }
            Card {
                Column {
                    ListItem(
                        headlineContent = { Text("存储") },
                        supportingContent = { Text(cacheSize) },
                        leadingContent = { Icon(Icons.Filled.Storage, contentDescription = null) },
                        trailingContent = {
                            TextButton(onClick = {
                                clearCache(context)
                                cacheSize = storageText(context)
                                app.haptics.perform(HapticLevel.L2)
                            }) {
                                Text("清理缓存")
                            }
                        }
                    )
                    ListItem(
                        headlineContent = { Text("关于 TuxunChat") },
                        supportingContent = { Text("版本 ${BuildConfig.VERSION_NAME}") },
                        leadingContent = { Icon(Icons.Filled.Info, contentDescription = null) },
                        trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickableRow {
                            app.haptics.perform(HapticLevel.L1)
                            onOpenAbout()
                        }
                    )
                }
            }
            DataTransferCard(app = app)
            OutlinedButton(
                onClick = { showLogoutDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("退出登录", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("退出登录？") },
            text = {
                Text(
                    "退出后，这个账号的聊天记录、收藏、草稿和加密密钥会留在这台手机上" +
                        "（按账号单独存放），下次用这个账号登录还能接着用；" +
                        "换另一个账号登录，看不到这个账号的任何东西。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutDialog = false
                    onLogout()
                }) {
                    Text("退出", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("再想想") }
            }
        )
    }
}

@Composable
fun FingerprintScreen(app: TuxunChatApp, profile: Profile, onBack: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    val publicKey = app.keyVault.publicKeyBase64() ?: profile.publicKey
    val fingerprint = remember(publicKey) {
        if (publicKey.isBlank()) null else PublicKeyFingerprint.ofBase64(publicKey)
    }
    DetailScaffold(title = "我的公钥指纹", onBack = onBack) { padding ->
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
                            "这是你加密身份的指纹。和好友当面或者用别的渠道对一对这串字符，" +
                                "对得上，就说明你们手里的密钥是真的，没有被中间人换掉。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            "这台手机上还没有生成密钥。注册或登录一次就会有了。",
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
                            ClipData.newPlainText("TuxunChat 公钥指纹", fingerprint)
                        )
                        copied = true
                        app.haptics.perform(HapticLevel.L2)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null)
                    Text(
                        if (copied) "已复制" else "复制指纹",
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun BackupKeyScreen(app: TuxunChatApp, onBack: () -> Unit) {
    DetailScaffold(title = "密钥备份与恢复", onBack = onBack) { padding ->
        Column(modifier = Modifier.padding(padding)) {
            BackupStep(app = app, finishLabel = "保存备份") { onBack() }
        }
    }
}

@Composable
fun EncryptionInfoScreen(onBack: () -> Unit) {
    DetailScaffold(title = "加密说明", onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("端到端加密是什么意思", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "你和好友之间有一把只存在你们两台手机里的钥匙。消息在你的手机上锁好，" +
                            "服务器收到的、存的、转发的全是乱码，到对方手机上才解开。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("它能防住的", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "· 服务器被黑或者被查，拿到的只是密文\n" +
                            "· 包括开发者在内，任何第三方都看不到聊天内容\n" +
                            "· 公钥指纹对得上，就能确认对方没被冒充",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("它防不住的，也得跟你说清", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "· 谁和谁聊、几点聊的，这类信息服务器还是能看到\n" +
                            "· 对方截图、转发消息，任何加密都防不住\n" +
                            "· 密钥和恢复密码都丢了，历史消息就再也解不开了",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("收藏是明文存的", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "你收藏的文字、图片和语音，是解密之后的明文，只存在这台手机上，" +
                            "不上传、也不再加密——这样原消息删掉也能看。介意的话，" +
                            "不要收藏敏感内容；手机丢了，先在「我 → 收藏」里把它们删掉。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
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
                supportingContent = { Text(if (current) "当前版本" else "历史版本") },
                trailingContent = {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "收起" else "展开"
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
    var expanded by remember { mutableStateOf(true) }
    var expanded191 by remember { mutableStateOf(false) }
    var expanded190 by remember { mutableStateOf(false) }
    var expanded180 by remember { mutableStateOf(false) }
    var expanded170 by remember { mutableStateOf(false) }
    var expanded160 by remember { mutableStateOf(false) }
    var expanded150 by remember { mutableStateOf(false) }
    var expanded140 by remember { mutableStateOf(false) }
    var expanded130 by remember { mutableStateOf(false) }
    var expanded120 by remember { mutableStateOf(false) }
    var expanded110 by remember { mutableStateOf(false) }
    var expandedOld by remember { mutableStateOf(false) }
    DetailScaffold(title = "关于", onBack = onBack) { padding ->
        ScrollPage(padding) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("TuxunChat", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "版本 ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "给小圈子的聊天工具：消息端到端加密，服务器只存密文。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            UpdateCheckCard(app = app)
            Text("更新记录", style = MaterialTheme.typography.titleMedium)
            ChangelogEntry(
                version = "v1.9.2",
                current = true,
                expanded = expanded,
                onToggle = { expanded = !expanded },
                lines = "· 安全大修：本机数据按账号单独存放——同一台手机换账号登录，聊天、收藏、草稿和密钥各归各的账号，互相看不到；以前共用一份，换号会串\n" +
                    "· 服务器规则同步收紧：好友关系只能由被申请的一方同意，邀请码激活没法绕过，密钥备份改成只有自己能读，别人发给你的消息内容谁也改不了；需要服务器再跑一次补丁脚本 schema-v5-policies.sql\n" +
                    "· 修了消息补拉可能漏掉最新消息的问题：拉取改成从新到旧，超过上限时丢的是旧消息而不是新消息\n" +
                    "· 注册走到一半失败不再卡死：账号建好了但资料没写完时，再注册或登录会自动把剩下的步骤补完，不会再出现「名字被占用又登不进去」\n" +
                    "· 网络或服务器出错时不再误判成「没登录」：冷启动恢复登录会等会话真正恢复好，资料没加载出来会留在原地让你重试\n" +
                    "· 附件发送失败后点重试，会先确认文件真的传上去了再发消息，不会再出现对方点开是一片空白\n" +
                    "· 对方换过密钥时能自动察觉：解不开消息时自动去拿最新公钥重试一次；本机密钥和账号对不上时，会明确带你去恢复页，不再默默发不出去、收不下来\n" +
                    "· 导出的聊天记录文件现在记着是哪个账号导的，导错账号会直接拦下并说明，不会把解不开的记录塞进来\n" +
                    "· 好友申请有实时提醒了：应用开着时有人申请，通讯录角标马上亮，不用再切页刷新\n" +
                    "· 一批小修：服务器少跑授权补丁时提示会写明原因；邀请码核销失败会把原因带到备份页；内存里的解密缓存加了上限，长聊不涨内存"
            )
            ChangelogEntry(
                version = "v1.9.1",
                current = false,
                expanded = expanded191,
                onToggle = { expanded191 = !expanded191 },
                lines = "· 紧急修复注册失败：账号邮箱的域名配置有误，服务器不认，导致注册一直走不通；这一版换成了正式域名，可以正常注册、登录了\n" +
                    "· 注册、登录失败时的提示更准确了：服务器发信太频繁、账号邮箱不被服务器接受等情况，都会直接说清是哪种，不再只是一句「稍后再试」"
            )
            ChangelogEntry(
                version = "v1.9.0",
                current = false,
                expanded = expanded190,
                onToggle = { expanded190 = !expanded190 },
                lines = "· 本版已内置服务器钥匙，登录页不再显示「服务器还没配置好」；服务器侧还差最后几步设置，完成后即可注册登录\n" +
                    "· 聊天记录能自己带走了：设置里多了「导出聊天记录」，把这台手机上的记录打包成一个加密文件，用你设的口令锁着；换手机或重装后，用「导入聊天记录」输口令就能搬回来，已有的记录不会被覆盖\n" +
                    "· 先说清：导出的只是聊天记录，加密身份密钥不在里面，它在「密钥备份与恢复」那边单独备份；口令忘了，导出文件就再也打不开了\n" +
                    "· 关于页能检查更新了：点一下才查，有新版会告诉你并给出下载入口，不会在后台自己查\n" +
                    "· 全 App 做了一轮体检：每个页面在小屏幕上都能滑到底，空页面都有正经提示，几个太小的按钮加大了点按区域，朋友圈互动提醒里的评论改成全文显示"
            )
            ChangelogEntry(
                version = "v1.8.0",
                current = false,
                expanded = expanded180,
                onToggle = { expanded180 = !expanded180 },
                lines = "· 视频消息来了：一对一和群聊都能发，附件里选「视频」从相册挑，或者「拍视频」现拍；最长 60 秒、最大 25 MB，超了会当场拦下说明\n" +
                    "· 视频和图片一样是端到端加密的：画面先在手机上锁好再上传，服务器只存密文；气泡上先看到第一帧画面和时长，点开才下载播放\n" +
                    "· 能给好友加备注了：好友资料页里写个你顺手的名字，会话列表、通讯录、聊天、朋友圈、通知里全都按备注显示；备注只存在这台手机上\n" +
                    "· 删除好友补完了：确认时会把后果逐条说清；删完会话还在列表里并标着「已不是好友」，聊天记录能翻看，但发不出新消息了\n" +
                    "· 草稿来了：消息没写完退出聊天页，会自动存成草稿，会话列表上红字标着，重进聊天页接着写；发出去或者清空就没了\n" +
                    "· 能多选消息了：长按选「多选」，勾上几条一起转发、收藏或者删除；删除只删这台手机上的，对方那边还在，确认时会写明"
            )
            ChangelogEntry(
                version = "v1.7.0",
                current = false,
                expanded = expanded170,
                onToggle = { expanded170 = !expanded170 },
                lines = "· 引用回复来了：长按一条消息选「引用」，输入框上方会出现引用预览，发送后对方气泡上方带着引用小块，点一下就能跳回原消息\n" +
                    "· 转发来了：长按消息选「转发」，可以一次发给多个好友或群；内容在本机解密后按目标会话重新加密，转发来的消息会带一个小小的「转发」字样\n" +
                    "· 收藏来了：在「我」里点开，长按消息就能把文字、图片、语音存下来，原消息删了也不影响；先说清：收藏是明文只存在这台手机上的，不上传\n" +
                    "· 朋友圈有互动提醒了：谁赞了、评论了你的动态，朋友圈顶部有入口带未读数，点一条直接跳到那条动态\n" +
                    "· 能换聊天背景了：设置 → 聊天背景，从相册选一张，所有聊天共用；图只存在本机，上面盖了一层底色保证消息看得清"
            )
            ChangelogEntry(
                version = "v1.6.0",
                current = false,
                expanded = expanded160,
                onToggle = { expanded160 = !expanded160 },
                lines = "· 语音消息来了：一对一和群聊都能发，输入框左边切到语音，按住说话、松开发送，上滑可以取消，最长 60 秒\\n" +
                    "· 语音和图片一样是端到端加密的：先在手机上锁好再上传，服务器只存密文；点气泡就能听，没听过的语音右上角有个小红点\\n" +
                    "· 消息免打扰能按会话开了：长按会话列表，或者在好友资料、群管理里打开；免打扰的会话不弹通知，也不计入底部未读总数，列表里会有一个小静音图标\\n" +
                    "· 群消息也有通知了：只显示群名和谁发的，不显示内容，点一下直接进群；免打扰的群照样不弹\\n" +
                    "· 朋友圈有新动态时，发现页的小红点会立刻亮起来，不用再等下次打开才看到"
            )
            ChangelogEntry(
                version = "v1.5.0",
                current = false,
                expanded = expanded150,
                onToggle = { expanded150 = !expanded150 },
                lines = "· 群聊来了：选至少 2 位好友就能建群，群会出现在聊天列表里，头像是成员拼图\\n" +
                    "· 群聊也是端到端加密：每个群有一把只有成员才有的群密钥，服务器只存密文，看不到内容\\n" +
                    "· 群里任何成员都能邀请好友进群；新成员能看到之前的聊天记录，群管理页里写明了\\n" +
                    "· 群主能改群名、移出成员、解散群聊；成员被移出后群会自动换新密钥，他看不到之后的新消息\\n" +
                    "· 先说清两个暂缺：群消息暂时不显示逐人已读，也不弹通知，靠列表未读数字提醒\\n" +
                    "· 群聊需要服务器先跑过 schema-v3.sql，没跑之前群入口会如实显示「还差一步」"
            )
            ChangelogEntry(
                version = "v1.4.0",
                current = false,
                expanded = expanded140,
                onToggle = { expanded140 = !expanded140 },
                lines = "· 能改昵称和头像了：个人资料里换头像会自动裁成方形，好友那边看到的就是新样子；用户名是登录账号，注册后不能改\n" +
                    "· 朋友圈能换封面了：点封面就能选一张自己的图\n" +
                    "· 照片方向修好了：竖着拍、横着拍，发出去都不会再躺着显示\n" +
                    "· 新消息有通知了：App 不在前台时，通知栏会提醒你是谁发来的——只显示名字，不显示内容；点通知直接进聊天\n" +
                    "· 时间显示跟微信对齐了：今天只显示时间，昨天显示「昨天」，最近几天显示星期几"
            )
            ChangelogEntry(
                version = "v1.3.0",
                current = false,
                expanded = expanded130,
                onToggle = { expanded130 = !expanded130 },
                lines = "· 朋友圈来了：能发文字和图片动态，好友之间点赞、评论都齐了\n" +
                    "· 先说清：朋友圈是给好友看的，内容存在服务器上，没有私聊那样的端到端加密，发表页也会再提醒你一次\n" +
                    "· 换手机不怕丢密钥了：注册时的密钥备份会同步到服务器，新手机登录输恢复密码就能把原来的密钥找回来，老消息照样能解开\n" +
                    "· 发现页补齐：扫一扫和搜一搜都点亮了；搜一搜能搜联系人，也能在本机搜聊天记录，关键词会标出来\n" +
                    "· 朋友圈有新动态时，发现页和朋友圈入口会亮个小红点提醒你\n" +
                    "· 设置里的存储改成真账：消息库、图片缓存、临时缓存各占多少，一眼看清"
            )
            ChangelogEntry(
                version = "v1.2.0",
                current = false,
                expanded = expanded120,
                onToggle = { expanded120 = !expanded120 },
                lines = "· 一对一加密聊天点亮：文字消息端到端加密，服务器只存密文\n" +
                    "· 图片也能加密发：照片先在手机上锁好再上传，对方手机上才解开\n" +
                    "· 消息状态看得见：发送中、已送达、已读，失败了点一下就能重发\n" +
                    "· 聊天列表是真的了：最后一条消息、未读数字、置顶、左滑标已读或删除\n" +
                    "· 对方正在看聊天时，你的消息会自动变成已读"
            )
            ChangelogEntry(
                version = "v1.1.0",
                current = false,
                expanded = expanded110,
                onToggle = { expanded110 = !expanded110 },
                lines = "· 加好友全线开通：搜用户名发申请，在「新的朋友」里接受或拒绝\n" +
                    "· 通讯录是真名单了：好友按拼音首字母分组，右边有字母索引\n" +
                    "· 我的二维码换成真码，别人扫一扫就能加你；二维码图片能存到相册\n" +
                    "· 扫一扫上线：扫对方的码，定格弹卡，一键发申请\n" +
                    "· 好友资料页：能看对方的公钥指纹，也能删好友"
            )
            ChangelogEntry(
                version = "v1.0.0",
                current = false,
                expanded = expandedOld,
                onToggle = { expandedOld = !expandedOld },
                lines = "· 注册和登录，带邀请码激活\n" +
                    "· 加密密钥在手机本地生成，公钥指纹可以在设置里查看核对\n" +
                    "· 聊天、通讯录、发现、我四栏主界面，紫色新界面，支持深色模式\n" +
                    "· 震动反馈分级，设置里可以关"
            )
        }
    }
}

private fun dirSize(file: File): Long =
    if (!file.exists()) {
        0L
    } else if (file.isDirectory) {
        file.listFiles()?.sumOf { dirSize(it) } ?: 0L
    } else {
        file.length()
    }

private fun sizeLabel(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
}

/**
 * Real on-device storage, itemised: the local (ciphertext) message
 * store, the sealed-image cache and the plain temp cache. The
 * message store is history, not cache — clearing never touches it.
 */
private fun storageText(context: Context): String {
    val storeBytes = dirSize(File(context.filesDir, "chat_store.json"))
    val imageBytes = dirSize(File(context.filesDir, "imgcache")) +
        dirSize(File(context.filesDir, "mediacache"))
    val cacheBytes = dirSize(context.cacheDir)
    return "消息库 ${sizeLabel(storeBytes)} · 图片缓存 ${sizeLabel(imageBytes)}" +
        " · 临时缓存 ${sizeLabel(cacheBytes)}"
}

private fun clearCache(context: Context) {
    context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    File(context.filesDir, "imgcache").listFiles()?.forEach { it.deleteRecursively() }
    File(context.filesDir, "mediacache").listFiles()?.forEach { it.deleteRecursively() }
}
