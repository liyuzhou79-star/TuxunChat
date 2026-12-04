package com.tuxunchat.android.ui.music

import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.MusicLogic
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.MusicSong
import com.tuxunchat.android.util.MusicSource

/**
 * The fullscreen player (§87.4): big cover, title, uploader
 * nickname as the sub-line (tentative §87.0), a draggable
 * slider, one 72dp main button and a loop switch — no fake
 * previous/next buttons, there is no queue.
 */
@Composable
fun MusicPlayerScreen(
    app: TuxunChatApp,
    ownerId: String,
    myProfile: Profile,
    onOpenManage: () -> Unit = {},
    onBack: () -> Unit
) {
    var ui by remember(ownerId) { mutableStateOf<MusicPlayerUi>(MusicPlayerUi.Loading) }
    // §152 F3: a failed profile load used to be a dead end — the
    // Failed state had no button, so the only way back was
    // leaving the page and tapping the capsule again.
    var retryTick by remember(ownerId) { mutableIntStateOf(0) }
    LaunchedEffect(ownerId, retryTick) {
        // A retry re-enters the loading face instead of sitting
        // on the failed copy while the fetch runs (§152 F3).
        ui = MusicPlayerUi.Loading
        ui = if (ownerId == myProfile.id) {
            MusicPlayerUi.Loaded(myProfile)
        } else {
            when (val outcome = app.friends.profileById(ownerId)) {
                is RepoOutcome.Ok -> outcome.value
                    ?.let { MusicPlayerUi.Loaded(it) }
                    ?: MusicPlayerUi.Failed
                else -> MusicPlayerUi.Failed
            }
        }
    }
    val isMine = ownerId == myProfile.id
    DetailScaffold(
        title = stringResource(R.string.music_player_title),
        onBack = onBack,
        actions = {
            if (isMine) {
                TextButton(onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenManage()
                }) {
                    Text(stringResource(R.string.music_player_manage))
                }
            }
        }
    ) { padding ->
        when (val state = ui) {
            MusicPlayerUi.Loading -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.padding(top = 64.dp))
            }
            MusicPlayerUi.Failed -> Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.MusicNote,
                    title = stringResource(R.string.music_player_load_failed),
                    subtitle = null,
                    buttonText = stringResource(R.string.common_retry),
                    onButton = { retryTick++ }
                )
            }
            is MusicPlayerUi.Loaded -> {
                val profile = state.profile
                if (!profile.hasMusic) {
                    Box(modifier = Modifier.padding(padding)) {
                        EmptyState(
                            icon = Icons.Filled.MusicNote,
                            title = stringResource(R.string.music_player_load_failed),
                            subtitle = null,
                            buttonText = null,
                            onButton = {}
                        )
                    }
                } else {
                    MusicPlayerBody(app, profile, isMine, padding)
                }
            }
        }
    }
}

private sealed interface MusicPlayerUi {
    data object Loading : MusicPlayerUi
    data object Failed : MusicPlayerUi
    data class Loaded(val profile: Profile) : MusicPlayerUi
}

@Composable
private fun MusicPlayerBody(
    app: TuxunChatApp,
    profile: Profile,
    isMine: Boolean,
    padding: androidx.compose.foundation.layout.PaddingValues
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

    // §87.4: the big cover breathes slowly while playing; the
    // system "reduce motion" setting turns it static.
    val reduceMotion = remember {
        Settings.Global.getFloat(
            app.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
    }
    val breathe = if (playing && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "musicBreathe")
        transition.animateFloat(
            initialValue = 0.98f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(4000),
                repeatMode = RepeatMode.Reverse
            ),
            label = "musicBreatheScale"
        ).value
    } else {
        1f
    }

    var dragFraction by remember { mutableFloatStateOf(-1f) }
    val shownFraction = if (dragFraction >= 0f) {
        dragFraction
    } else {
        MusicLogic.progressFraction(positionMs, durationMs)
    }
    val shownPositionMs = (shownFraction * durationMs).toLong()

    ScrollPage(padding) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val coverSize = maxWidth * 0.72f
                if (profile.musicCoverPath != null) {
                    val bitmap = rememberMusicCover(app, profile.musicCoverPath)
                    if (bitmap != null) {
                        androidx.compose.foundation.Image(
                            bitmap = bitmap,
                            contentDescription = null,
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier
                                .size(coverSize)
                                .scale(breathe)
                                .clip(RoundedCornerShape(24.dp))
                        )
                    } else {
                        MusicDefaultCoverBox(coverSize, breathe)
                    }
                } else {
                    MusicDefaultCoverBox(coverSize, breathe)
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                fontSize = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            // Sub-line: the uploader's nickname (§87.0, tentative).
            Text(
                profile.shownName,
                style = MaterialTheme.typography.bodyLarge,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(20.dp))
            // Progress: the slider drags live, the seek lands on release (§87.4).
            Slider(
                value = shownFraction,
                onValueChange = { dragFraction = it },
                onValueChangeFinished = {
                    // §132.2 F6: seekOrPlayFrom, not a bare seek —
                    // after the ten-minute pause auto-stop the
                    // player is gone (but the song is still
                    // current), so seekTo would silently do
                    // nothing; starting from the dragged position
                    // is the capsule's rule too (§88 F-M6).
                    val song = MusicSong(
                        key = songKey,
                        ownerId = profile.id,
                        title = title,
                        ownerName = profile.shownName,
                        coverPath = profile.musicCoverPath,
                        durationMs = profileDurationMs
                    )
                    app.musicPlayer.seekOrPlayFrom(
                        song,
                        MusicSource.Remote(profile.musicPath ?: return@Slider),
                        shownPositionMs
                    )
                    dragFraction = -1f
                },
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    MusicLogic.formatDuration((shownPositionMs / 1000).toInt()),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    MusicLogic.formatDuration((durationMs / 1000).toInt()),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth()
            ) {
                Spacer(Modifier.width(72.dp))
                Button(
                    onClick = {
                        app.haptics.perform(HapticLevel.L1)
                        toggle()
                    },
                    shape = CircleShape,
                    modifier = Modifier.size(72.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                ) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 3.dp
                        )
                    } else {
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = {
                            app.haptics.perform(HapticLevel.L1)
                            app.musicPlayer.setLoop(!playback.loop)
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Filled.Repeat,
                            contentDescription = stringResource(R.string.music_player_loop),
                            tint = if (playback.loop) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    if (playback.loop) {
                        Text(
                            stringResource(R.string.music_player_loop),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
            }
            if (error) {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.music_capsule_error),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(28.dp))
            Text(
                if (isMine) {
                    stringResource(R.string.music_player_source_mine)
                } else {
                    stringResource(R.string.music_player_source_visitor)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun MusicDefaultCoverBox(
    size: androidx.compose.ui.unit.Dp,
    scale: Float
) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .size(size)
            .scale(scale)
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Filled.MusicNote,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.size(size * 0.4f)
        )
    }
}
