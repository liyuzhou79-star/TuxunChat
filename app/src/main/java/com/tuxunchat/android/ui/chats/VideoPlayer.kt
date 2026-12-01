package com.tuxunchat.android.ui.chats

import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/**
 * In-memory hand-off of decrypted video bytes to the player page —
 * same pattern as ImageViewerState; nothing is persisted.
 */
object VideoPlayerState {
    var bytes: ByteArray? = null
}

/**
 * Full-screen video playback (design card §13.1). The decrypted
 * bytes are written to a throwaway file in the app-private cache
 * because VideoView needs a file/uri; the file is deleted the
 * moment this page leaves the screen. Playback uses the platform
 * VideoView with its standard media controller — no extra player
 * dependency in the APK.
 */
@Composable
fun VideoPlayerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val bytes = remember { VideoPlayerState.bytes }
    var tempFile by remember { mutableStateOf<File?>(null) }
    var failed by remember { mutableStateOf(false) }
    // Audit P7: set when the page leaves; a write that finishes
    // after that must delete its own file (nothing else will).
    var disposed by remember { mutableStateOf(false) }

    LaunchedEffect(bytes) {
        if (bytes == null) {
            failed = true
            return@LaunchedEffect
        }
        val dir = File(context.cacheDir, "videoplay").apply { mkdirs() }
        val file = File(dir, "play-${System.currentTimeMillis()}.mp4")
        val written = runCatching { file.writeBytes(bytes); true }.getOrDefault(false)
        when {
            // Partial writes delete themselves too — a failed or
            // orphaned temp video must never sit in the cache.
            !written -> {
                runCatching { file.delete() }
                if (!disposed) failed = true
            }
            disposed -> runCatching { file.delete() }
            else -> tempFile = file
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            disposed = true
            tempFile?.let { runCatching { it.delete() } }
            VideoPlayerState.bytes = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        when {
            failed -> Text(
                text = stringResource(R.string.viewer_video_failed),
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
            )
            tempFile == null -> CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
            else -> AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val controller = MediaController(ctx)
                        controller.setAnchorView(this)
                        setMediaController(controller)
                        setVideoPath(tempFile!!.absolutePath)
                        setOnPreparedListener { it.start() }
                        setOnErrorListener { _, _, _ ->
                            failed = true
                            true
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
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
    }
}
