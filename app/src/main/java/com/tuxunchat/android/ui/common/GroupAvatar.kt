package com.tuxunchat.android.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.data.Profile

/**
 * Group avatar as a member tile collage (design card §10): up to four
 * member avatars in one rounded square — 1 fills it, 2 sit side by
 * side, 3 put two on top and one below, 4 make a 2×2 grid. Members
 * without a photo fall back to the usual initial block, so a group
 * tile reads the same as the rest of the app.
 */
@Composable
fun GroupAvatar(
    members: List<Profile>,
    size: Int = 52,
    modifier: Modifier = Modifier
) {
    val tiles = members.take(4)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier.size(size.dp)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            // Inner area is size-4; a 2×2 cell is (size-6)/2 with a 2dp gap.
            val cell = ((size - 6) / 2).coerceAtLeast(10)
            when (tiles.size) {
                0 -> AvatarBlock(
                    displayName = stringResource(R.string.main_group_fallback),
                    username = "group",
                    size = size - 4
                )
                1 -> Tile(tiles[0], size - 4)
                2 -> Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Tile(tiles[0], cell)
                    Tile(tiles[1], cell)
                }
                3 -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Tile(tiles[0], cell)
                        Tile(tiles[1], cell)
                    }
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.size(width = (cell * 2 + 2).dp, height = cell.dp)
                    ) {
                        Tile(tiles[2], cell)
                    }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Tile(tiles[0], cell)
                        Tile(tiles[1], cell)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Tile(tiles[2], cell)
                        Tile(tiles[3], cell)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(profile: Profile, size: Int) {
    AvatarBlock(
        displayName = profile.shownName,
        username = profile.username,
        size = size,
        avatarPath = profile.avatarPath
    )
}
