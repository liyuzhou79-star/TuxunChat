package com.tuxunchat.android.ui.me

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.ChatBackgroundLogic
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.launch

/**
 * Global chat background picker (design card §12.6): one photo for
 * every chat page. The picked image goes through the shared shrink
 * pipeline (EXIF orientation + compression), is centre-cropped to
 * 9:16 by [ChatBackgroundLogic], and stored on this device only.
 */
@Composable
fun ChatBackgroundScreen(app: TuxunChatApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentPath by app.settings.chatBackgroundPath.collectAsState(initial = null)
    var tick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val previewBitmap = remember(currentPath, tick) {
        currentPath?.let {
            runCatching { BitmapFactory.decodeFile(it) }.getOrNull()?.asImageBitmap()
        }
    }

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        error = null
        scope.launch {
            val shrunk = ImageShrink.readAndShrink(context, uri)
            val bitmap = shrunk?.let {
                runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull()
            }
            if (bitmap == null) {
                busy = false
                error = "这张图读不出来，换一张试试"
                app.haptics.perform(HapticLevel.L4)
                return@launch
            }
            val rect = ChatBackgroundLogic.centerCropRect(bitmap.width, bitmap.height)
            val cropped = if (rect.width > 0 && rect.height > 0 &&
                (rect.width != bitmap.width || rect.height != bitmap.height)
            ) {
                runCatching {
                    Bitmap.createBitmap(bitmap, rect.x, rect.y, rect.width, rect.height)
                }.getOrNull() ?: bitmap
            } else {
                bitmap
            }
            val out = ByteArrayOutputStream()
            val encoded = runCatching {
                cropped.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }.getOrDefault(false)
            if (!encoded) {
                busy = false
                error = "这张图处理不了，换一张试试"
                app.haptics.perform(HapticLevel.L4)
                return@launch
            }
            val file = File(context.filesDir, "chat_bg.jpg")
            runCatching { file.writeBytes(out.toByteArray()) }
            app.settings.setChatBackgroundPath(file.absolutePath)
            tick++
            busy = false
            app.haptics.perform(HapticLevel.L2)
        }
    }

    DetailScaffold(title = "聊天背景", onBack = onBack) { padding ->
        ScrollPage(padding) {
            // Live preview: the same layering the chat pages use —
            // photo under a mostly-opaque surface scrim, sample
            // bubbles on top.
            Card {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(12.dp))
                ) {
                    if (previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    MaterialTheme.colorScheme.background.copy(
                                        alpha = ChatBackgroundLogic.SCRIM_ALPHA
                                    )
                                )
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(MaterialTheme.colorScheme.background)
                        )
                    }
                    Column(
                        modifier = Modifier
                            .matchParentSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Start
                        ) {
                            Surface(
                                shape = RoundedCornerShape(
                                    topStart = 20.dp, topEnd = 20.dp,
                                    bottomStart = 6.dp, bottomEnd = 20.dp
                                ),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.widthIn(max = 220.dp)
                            ) {
                                Text(
                                    "背景就是这样，气泡还看得清吧",
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(
                                        horizontal = 14.dp, vertical = 10.dp
                                    )
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Surface(
                                shape = RoundedCornerShape(
                                    topStart = 20.dp, topEnd = 20.dp,
                                    bottomStart = 20.dp, bottomEnd = 6.dp
                                ),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.widthIn(max = 220.dp)
                            ) {
                                Text(
                                    "看得清，挺好的",
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(
                                        horizontal = 14.dp, vertical = 10.dp
                                    )
                                )
                            }
                        }
                    }
                }
            }
            Button(
                onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    pick.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    )
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (busy) "正在处理…" else "从相册选一张")
            }
            if (currentPath != null) {
                TextButton(
                    onClick = {
                        scope.launch {
                            runCatching {
                                File(context.filesDir, "chat_bg.jpg").delete()
                            }
                            app.settings.setChatBackgroundPath(null)
                            tick++
                            app.haptics.perform(HapticLevel.L2)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("恢复默认", color = MaterialTheme.colorScheme.error)
                }
            }
            if (error != null) {
                Text(
                    error!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Text(
                "背景图只存在这台手机上，所有聊天共用这一张；" +
                    "图上会盖一层半透明的底色，保证消息看得清。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
