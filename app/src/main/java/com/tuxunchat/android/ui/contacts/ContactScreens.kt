package com.tuxunchat.android.ui.contacts

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.HapticLevel
import java.security.MessageDigest

@Composable
fun NewFriendsScreen(onBack: () -> Unit) {
    DetailScaffold(title = "新的朋友", onBack = onBack) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            EmptyState(
                icon = Icons.Filled.PersonAdd,
                title = "没有新的好友申请",
                subtitle = "别人向你发申请时，会出现在这里"
            )
        }
    }
}

@Composable
fun AddFriendScreen(
    app: TuxunChatApp,
    onOpenMyQr: () -> Unit,
    onBack: () -> Unit
) {
    DetailScaffold(title = "添加朋友", onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("怎么加好友", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "两种办法：扫对方的二维码，或者在通讯录里点对方发来的申请。" +
                            "按用户名搜索添加马上就来，先用二维码把人加上吧。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Button(
                onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenMyQr()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("看我的二维码")
            }
        }
    }
}

@Composable
fun ScanScreen(onBack: () -> Unit) {
    DetailScaffold(title = "扫一扫", onBack = onBack) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            EmptyState(
                icon = Icons.Filled.QrCodeScanner,
                title = "扫一扫马上就来",
                subtitle = "扫码加好友正在路上，先去看看你的二维码吧"
            )
        }
    }
}

/**
 * My QR page. The pattern is a deterministic placeholder derived from
 * the username (real scannable codes arrive with the friends release);
 * the page says so honestly under the card.
 */
@Composable
fun MyQrScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenScan: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    DetailScaffold(title = "我的二维码", onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card(
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AvatarBlock(
                        displayName = profile.shownName,
                        username = profile.username,
                        size = 64
                    )
                    Text(profile.shownName, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "用户名：${profile.username}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    PseudoQrPattern(seed = profile.username)
                }
            }
            Text(
                text = "这是占位图样，还扫不了。真正的二维码会和好友功能一起上线。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(
                            Intent.EXTRA_TEXT,
                            "我在 TuxunChat 的用户名是 ${profile.username}，加我好友吧"
                        )
                    }
                    context.startActivity(Intent.createChooser(intent, "分享用户名"))
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Share, contentDescription = null)
                Text("分享用户名", modifier = Modifier.padding(start = 8.dp))
            }
            OutlinedButton(
                onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenScan()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("扫一扫")
            }
        }
    }
}

/** Deterministic QR-looking grid with finder squares in three corners. */
@Composable
private fun PseudoQrPattern(seed: String) {
    val modules = 25
    val bits = remember(seed) {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("tuxunchat:$seed".toByteArray(Charsets.UTF_8))
        BooleanArray(modules * modules) { i ->
            val byte = digest[(i / 8) % digest.size].toInt()
            (byte shr (i % 8)) and 1 == 1
        }
    }
    val ink = MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .size(220.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(196.dp)) {
            val cell = size.width / modules
            fun finder(top: Int, left: Int) {
                // 7x7 finder square: filled border, white ring, filled core.
                for (dy in 0 until 7) {
                    for (dx in 0 until 7) {
                        val border = dx == 0 || dx == 6 || dy == 0 || dy == 6
                        val core = dx in 2..4 && dy in 2..4
                        if (border || core) {
                            drawRect(
                                color = ink,
                                topLeft = Offset((left + dx) * cell, (top + dy) * cell),
                                size = Size(cell + 0.5f, cell + 0.5f)
                            )
                        }
                    }
                }
            }
            for (y in 0 until modules) {
                for (x in 0 until modules) {
                    val inFinder = (x < 8 && y < 8) ||
                        (x >= modules - 8 && y < 8) ||
                        (x < 8 && y >= modules - 8)
                    if (!inFinder && bits[y * modules + x]) {
                        drawRect(
                            color = ink,
                            topLeft = Offset(x * cell, y * cell),
                            size = Size(cell + 0.5f, cell + 0.5f)
                        )
                    }
                }
            }
            finder(0, 0)
            finder(0, modules - 7)
            finder(modules - 7, 0)
        }
    }
}
