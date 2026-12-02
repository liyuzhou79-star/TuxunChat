package com.tuxunchat.android.ui.chats

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import kotlinx.coroutines.launch
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R

/**
 * Hand-off slot for the full-screen viewer: the decrypted bitmap lives
 * in memory only, so it cannot travel through navigation arguments.
 */
object ImageViewerState {
    var bitmap: ImageBitmap? = null
    var title: String = ""

    /** Raw decrypted bytes (§59.2): when animated, the viewer plays them. */
    var bytes: ByteArray? = null

    /**
     * Whether the save-to-album button shows (§59.17): always
     * true in ordinary chats; in a temp room the page sets it
     * from the sender's allow-save switch.
     */
    var saveAllowed: Boolean = true
}

/** Full-screen image viewer with pinch zoom and pan (design card §3). */
@Composable
fun ImageViewerScreen(onBack: () -> Unit) {
    val bitmap = ImageViewerState.bitmap
    val rawBytes = ImageViewerState.bytes
    val saveAllowed = ImageViewerState.saveAllowed
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var saveNote by remember { mutableStateOf<String?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var shown by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(bitmap) { shown = bitmap != null }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (bitmap == null) {
            Text(
                stringResource(R.string.viewer_image_gone),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
        } else {
            AnimatedVisibility(
                visible = shown,
                enter = fadeIn() + scaleIn(initialScale = 0.92f),
                modifier = Modifier.fillMaxSize()
            ) {
                val transformModifier = Modifier
                    .fillMaxSize()
                    .pointerInput(bitmap) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            offset = if (scale > 1f) offset + pan else Offset.Zero
                        }
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
                if (rawBytes != null &&
                    com.tuxunchat.android.util.AnimDetect.isAnimated(rawBytes)
                ) {
                    // §59.2: animated images play in the viewer too.
                    com.tuxunchat.android.util.AnimatableImage(
                        bytes = rawBytes,
                        bound = 2048,
                        contentDescription = stringResource(R.string.viewer_image),
                        contentScale = ContentScale.Fit,
                        modifier = transformModifier
                    )
                } else {
                    Image(
                        bitmap = bitmap,
                        contentDescription = stringResource(R.string.viewer_image),
                        contentScale = ContentScale.Fit,
                        modifier = transformModifier
                    )
                }
            }
        }
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.common_back),
                tint = Color.White
            )
        }
        if (bitmap != null && saveAllowed && rawBytes != null) {
            IconButton(
                onClick = {
                    scope.launch {
                        val ok = kotlinx.coroutines.withContext(
                            kotlinx.coroutines.Dispatchers.IO
                        ) {
                            com.tuxunchat.android.util.ImageSaver
                                .saveToGallery(context, rawBytes)
                        }
                        saveNote = context.getString(
                            if (ok) {
                                R.string.viewer_saved
                            } else {
                                R.string.viewer_save_failed
                            }
                        )
                    }
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                Icon(
                    Icons.Filled.Download,
                    contentDescription = stringResource(R.string.viewer_save),
                    tint = Color.White
                )
            }
        }
        if (saveNote != null) {
            Text(
                saveNote!!,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(24.dp)
            )
        }
    }
}
