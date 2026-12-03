package com.tuxunchat.android.ui.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.MusicLogic
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.util.MusicSong
import com.tuxunchat.android.util.MusicSource

/**
 * The built-in note cover (§87.0): no bitmap asset ships for it —
 * the M3 MusicNote vector on a container colour is the cover, the
 * same zero-asset trick as the initial-letter avatar blocks.
 */
@Composable
fun MusicDefaultCover(sizeDp: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Filled.MusicNote,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.size((sizeDp * 0.55f).dp)
        )
    }
}

/** Loads one cover bitmap (or null for the default cover) and remembers it per path. */
@Composable
fun rememberMusicCover(app: TuxunChatApp, coverPath: String?): ImageBitmap? {
    var bitmap by remember(coverPath) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(coverPath) {
        bitmap = if (coverPath == null) {
            null
        } else {
            runCatching { app.music.coverBitmap(coverPath) }.getOrNull()
        }
    }
    return bitmap
}

/** A cover image, or the default note cover when the song has none (§87.4). */
@Composable
fun MusicCoverImage(
    app: TuxunChatApp,
    coverPath: String?,
    sizeDp: Int,
    modifier: Modifier = Modifier
) {
    val bitmap = rememberMusicCover(app, coverPath)
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(12.dp))
        )
    } else {
        MusicDefaultCover(sizeDp, modifier)
    }
}

/**
 * The profile music capsule (§87.4): a full-width 64dp banner.
 * Tap the cover / play button toggles playback; tap anywhere
 * else opens the fullscreen player. When [interactive] is false
 * (the settings-page mini preview) it renders only, with no
 * playback and no navigation. A profile without a song must
 * never reach this composable — callers check [Profile.hasMusic].
 */
@Composable
fun ProfileMusicCapsule(
    app: TuxunChatApp,
    profile: Profile,
    onOpenPlayer: () -> Unit = {},
    interactive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val playback by app.musicPlayer.state.collectAsState()
    val songKey = MusicLogic.songKey(profile.id, profile.musicPath)
    val isCurrent = playback.isCurrent(songKey)
    val playing = isCurrent && playback.playing
    val loading = isCurrent && playback.loading
    val error = isCurrent && playback.error
    val positionMs = if (isCurrent) playback.positionMs else 0L
    val profileDurationMs = profile.musicDurationSeconds * 1000L
    val durationMs = if (isCurrent && playback.durationMs > 0) {
        playback.durationMs
    } else {
        profileDurationMs
    }
    val title = profile.shownMusicTitle ?: ""

    fun toggle() {
        if (!interactive) return
        val song = MusicSong(
            key = songKey,
            ownerId = profile.id,
            title = title,
            ownerName = profile.shownName,
            coverPath = profile.musicCoverPath,
            durationMs = profileDurationMs
        )
        app.musicPlayer.toggle(song, MusicSource.Remote(profile.musicPath ?: return))
    }

    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (interactive) {
                    Modifier.clickable {
                        app.haptics.perform(com.tuxunchat.android.util.HapticLevel.L1)
                        onOpenPlayer()
                    }
                } else {
                    Modifier
                }
            )
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().height(64.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 16.dp)
                        .height(64.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        MusicCoverImage(app, profile.musicCoverPath, 48)
                        if (interactive) {
                            if (loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                IconButton(
                                    onClick = {
                                        app.haptics.perform(
                                            com.tuxunchat.android.util.HapticLevel.L1
                                        )
                                        toggle()
                                    },
                                    modifier = Modifier
                                        .size(28.dp)
                                        .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                                ) {
                                    Icon(
                                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                }
                // Duration badge, bottom-right (§87.4): total while
                // idle, "played / total" while playing.
                Text(
                    if (playing || (isCurrent && positionMs > 0)) {
                        MusicLogic.formatElapsed(positionMs, durationMs)
                    } else {
                        MusicLogic.formatDuration((durationMs / 1000).toInt())
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 8.dp)
                )
                // White progress bar, inside the bottom edge (§87.4).
                // §127.9 ②: the bar is tappable — a tap seeks to
                // that spot (the 12dp hit strip ends below the
                // 28dp play button's lower edge, so it never
                // steals its taps; the inner tap consumes the
                // gesture, so it does not open the fullscreen
                // player like the rest of the capsule does).
                var barWidthPx by remember { mutableFloatStateOf(0f) }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp)
                        .height(12.dp)
                        .onGloballyPositioned { barWidthPx = it.size.width.toFloat() }
                        .pointerInput(interactive, songKey, durationMs) {
                            detectTapGestures { offset ->
                                if (!interactive || durationMs <= 0L ||
                                    barWidthPx <= 0f
                                ) return@detectTapGestures
                                val path = profile.musicPath
                                    ?: return@detectTapGestures
                                val fraction =
                                    (offset.x / barWidthPx).coerceIn(0f, 1f)
                                val target = (fraction * durationMs).toLong()
                                val song = MusicSong(
                                    key = songKey,
                                    ownerId = profile.id,
                                    title = title,
                                    ownerName = profile.shownName,
                                    coverPath = profile.musicCoverPath,
                                    durationMs = profileDurationMs
                                )
                                app.musicPlayer.seekOrPlayFrom(
                                    song, MusicSource.Remote(path), target
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(1.5.dp))
                            .background(Color.White.copy(alpha = 0.25f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(
                                    MusicLogic.progressFraction(positionMs, durationMs)
                                )
                                .height(3.dp)
                                .clip(RoundedCornerShape(1.5.dp))
                                .background(Color.White)
                        )
                    }
                }
            }
            AnimatedVisibility(visible = error && interactive) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, bottom = 8.dp)
                ) {
                    Text(
                        stringResource(R.string.music_capsule_error),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { toggle() }) {
                        Text(stringResource(R.string.music_capsule_retry))
                    }
                }
            }
        }
    }
}
