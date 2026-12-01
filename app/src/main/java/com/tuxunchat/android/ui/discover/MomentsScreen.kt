package com.tuxunchat.android.ui.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState

/** Moments shell: cover header with my avatar, then the (still empty) feed. */
@Composable
fun MomentsScreen(profile: Profile, onBack: () -> Unit) {
    DetailScaffold(title = "朋友圈", onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(y = 28.dp)
                        .padding(end = 16.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    AvatarBlock(
                        displayName = profile.shownName,
                        username = profile.username,
                        size = 64
                    )
                    Text(
                        text = profile.shownName,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
            EmptyState(
                icon = Icons.Filled.PhotoLibrary,
                title = "还没有动态",
                subtitle = "加上好友之后，他们的动态会出现在这里",
                modifier = Modifier.weight(1f)
            )
        }
    }
}
