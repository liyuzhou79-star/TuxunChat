package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.util.ChatBackgroundLogic
import com.tuxunchat.android.util.ImageShrink
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The global chat background (design card §12.6): the user's photo,
 * centre-cropped when it was saved, under a mostly-opaque scrim of
 * the theme's background colour so bubbles stay readable. Renders
 * nothing at all when no custom background is set — chat pages then
 * look exactly as they always did.
 */
@Composable
fun ChatBackgroundLayer(app: TuxunChatApp) {
    val context = LocalContext.current
    val path by app.settings.chatBackgroundPath.collectAsState(initial = null)
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    // Audit D7: the stored path may still point at the legacy global
    // file while the bytes already live under the per-account name
    // (or the other way round right after adoption) — resolve to
    // whichever file actually exists, preferring the stored path.
    // Audit P10: decode off the main thread, sampled — a full-size
    // synchronous decodeFile in remember used to jank every chat
    // page open.
    LaunchedEffect(path) {
        bitmap = withContext(Dispatchers.Default) {
            runCatching {
                val stored = path?.let { File(it) }?.takeIf { it.exists() }
                val uid = com.tuxunchat.android.data.AccountScope.currentUid
                val scoped = uid?.let { File(context.filesDir, "chat_bg_$it.jpg") }
                    ?.takeIf { it.exists() }
                val legacy = File(context.filesDir, "chat_bg.jpg").takeIf { it.exists() }
                val file = stored ?: scoped ?: legacy
                file?.let {
                    ImageShrink.decodeBounded(it.readBytes(), 1440)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    MaterialTheme.colorScheme.background.copy(
                        alpha = ChatBackgroundLogic.SCRIM_ALPHA
                    )
                )
        )
    }
}
