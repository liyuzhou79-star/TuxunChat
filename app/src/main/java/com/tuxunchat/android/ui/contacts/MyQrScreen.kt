package com.tuxunchat.android.ui.contacts

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.QrBitmap
import com.tuxunchat.android.util.QrContent
import com.tuxunchat.android.util.QrSave
import kotlinx.coroutines.launch

/**
 * My QR page with a real, scannable code: the payload is
 * `tuxunchat://user/<username>` (see QrContent). The card wears the
 * scanner-style viewfinder corners; the code itself stays a standard
 * QR so any TuxunChat install can read it.
 */
@Composable
fun MyQrScreen(
    app: TuxunChatApp,
    profile: Profile,
    onOpenScan: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val qrBitmap = remember(profile.username) {
        QrBitmap.encode(QrContent.build(profile.username), 720)
    }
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
                        size = 64,
                        avatarPath = profile.avatarPath,
                        localAvatarFile = if (profile.avatarPath == null) {
                            app.localAvatarFile()
                        } else {
                            null
                        }
                    )
                    Text(profile.shownName, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "用户名：${profile.username}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    QrWithCorners(bitmap = qrBitmap)
                }
            }
            Text(
                text = "让对方打开 TuxunChat 扫一扫，就能直接加你为好友。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = {
                    app.haptics.perform(HapticLevel.L1)
                    scope.launch {
                        val ok = QrSave.saveQrCard(context, profile.username, profile.shownName)
                        if (ok) {
                            app.haptics.perform(HapticLevel.L2)
                            Toast.makeText(
                                context,
                                "已保存到 Download/TuxunChat",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            app.haptics.perform(HapticLevel.L4)
                            Toast.makeText(
                                context,
                                "保存没成功，再试一次",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Download, contentDescription = null)
                Text("保存图片", modifier = Modifier.padding(start = 8.dp))
            }
            OutlinedButton(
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

/** The QR on white, framed by four purple viewfinder corners. */
@Composable
private fun QrWithCorners(bitmap: android.graphics.Bitmap?) {
    val corner = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .size(248.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "我的加好友二维码",
                modifier = Modifier.size(220.dp)
            )
        }
        Canvas(modifier = Modifier.size(240.dp)) {
            val len = 26.dp.toPx()
            val stroke = 5.dp.toPx()
            val w = size.width
            val h = size.height
            // top-left
            drawLine(corner, Offset(0f, len), Offset(0f, 0f), stroke)
            drawLine(corner, Offset(0f, 0f), Offset(len, 0f), stroke)
            // top-right
            drawLine(corner, Offset(w - len, 0f), Offset(w, 0f), stroke)
            drawLine(corner, Offset(w, 0f), Offset(w, len), stroke)
            // bottom-left
            drawLine(corner, Offset(0f, h - len), Offset(0f, h), stroke)
            drawLine(corner, Offset(0f, h), Offset(len, h), stroke)
            // bottom-right
            drawLine(corner, Offset(w - len, h), Offset(w, h), stroke)
            drawLine(corner, Offset(w, h - len), Offset(w, h), stroke)
        }
    }
}
