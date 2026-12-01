package com.tuxunchat.android.ui.chats

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.util.ChatBackgroundLogic

/**
 * The global chat background (design card §12.6): the user's photo,
 * centre-cropped when it was saved, under a mostly-opaque scrim of
 * the theme's background colour so bubbles stay readable. Renders
 * nothing at all when no custom background is set — chat pages then
 * look exactly as they always did.
 */
@Composable
fun ChatBackgroundLayer(app: TuxunChatApp) {
    val path by app.settings.chatBackgroundPath.collectAsState(initial = null)
    val bitmap = remember(path) {
        path?.let {
            runCatching { BitmapFactory.decodeFile(it) }.getOrNull()?.asImageBitmap()
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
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
