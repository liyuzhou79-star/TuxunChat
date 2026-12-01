package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.RepoOutcome
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState

/**
 * Conversation page placeholder for this release: the page and its
 * navigation are real, the encrypted message stream itself lights up
 * in the next release. It says so honestly instead of faking a chat.
 */
@Composable
fun ChatPlaceholderScreen(
    app: TuxunChatApp,
    userId: String,
    onBack: () -> Unit
) {
    var profile by remember { mutableStateOf<Profile?>(null) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(userId) {
        val outcome = app.friends.profileById(userId)
        if (outcome is RepoOutcome.Ok) profile = outcome.value
        loaded = true
    }

    DetailScaffold(title = profile?.shownName ?: "聊天", onBack = onBack) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (!loaded) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                EmptyState(
                    icon = Icons.Filled.ChatBubble,
                    title = "聊天马上就来",
                    subtitle = profile?.let {
                        "和 ${it.shownName} 的端到端加密聊天下一版点亮，" +
                            "你们的好友关系已经准备好了"
                    } ?: "端到端加密聊天下一版点亮"
                )
            }
        }
    }
}
