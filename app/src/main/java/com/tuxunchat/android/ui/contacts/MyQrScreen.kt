package com.tuxunchat.android.ui.contacts

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.longPressCopy
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.QrBitmap
import com.tuxunchat.android.util.QrContent
import com.tuxunchat.android.util.QrSave
import kotlinx.coroutines.launch

/**
 * My QR page, WeChat-style since v2.0.0 (design card §17.7): one
 * centred card — avatar + nickname + TChatID on a row (§17.8), the
 * big code in the middle (scanner-style viewfinder corners kept) —
 * a small hint line under the card, and a bottom row of icon
 * actions (save image / share / scan) instead of stacked
 * full-width buttons. The payload is
 * `tuxunchat://user/<identifier>` (see QrContent); since v2.3.0
 * the identifier is the TChatID (§59.11 addendum — codes printed
 * by older versions carry the username and still scan fine).
 * Save/share reuse the existing QrSave pipeline.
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
    val savedText = stringResource(R.string.qr_saved)
    val saveFailedText = stringResource(R.string.qr_save_failed)
    // §59.22 + §59.11 addendum: the shared handle AND the code
    // payload are the TChatID now (friendCodeId falls back to the
    // username for accounts that never set one).
    val shareText = stringResource(R.string.qr_share_text, profile.shownTChatId)
    val shareTitle = stringResource(R.string.qr_share)
    val payloadId = QrContent.friendCodeId(profile.tchatId, profile.username)
    val qrBitmap = remember(payloadId) {
        QrBitmap.encode(QrContent.build(payloadId), 720)
    }
    DetailScaffold(title = stringResource(R.string.qr_title), onBack = onBack) { padding ->
        ScrollPage(padding) {
            Card(
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AvatarBlock(
                            displayName = profile.shownName,
                            username = profile.username,
                            size = 56,
                            avatarPath = profile.avatarPath,
                            localAvatarFile = if (profile.avatarPath == null) {
                                app.localAvatarFile()
                            } else {
                                null
                            }
                        )
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text(
                                profile.shownName,
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                stringResource(
                                    R.string.me_tchatid_line, profile.shownTChatId
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                // §74.6: long-press copies my TChatID.
                                modifier = Modifier.longPressCopy(
                                    profile.shownTChatId
                                )
                            )
                            // Profile description (§23.3): only when
                            // set — an unset bio shows no line at all.
                            profile.shownBio?.let { bio ->
                                Text(
                                    bio,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    QrWithCorners(bitmap = qrBitmap)
                }
            }
            Text(
                text = stringResource(R.string.qr_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                QrAction(
                    icon = Icons.Filled.Download,
                    label = stringResource(R.string.qr_save)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    scope.launch {
                        val ok = QrSave.saveQrCard(
                            context, payloadId, profile.shownName,
                            handle = profile.shownTChatId
                        )
                        if (ok) {
                            app.haptics.perform(HapticLevel.L2)
                            Toast.makeText(
                                context, savedText, Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            app.haptics.perform(HapticLevel.L4)
                            Toast.makeText(
                                context, saveFailedText, Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                QrAction(
                    icon = Icons.Filled.Share,
                    label = stringResource(R.string.qr_share)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }
                    com.tuxunchat.android.util.SafeLaunch.startActivity(
                        context, Intent.createChooser(intent, shareTitle)
                    ) {
                        android.widget.Toast.makeText(
                            context,
                            com.tuxunchat.android.util.Str.get(
                                com.tuxunchat.android.R.string.ext_open_failed
                            ),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                QrAction(
                    icon = Icons.Filled.QrCodeScanner,
                    label = stringResource(R.string.qr_scan)
                ) {
                    app.haptics.perform(HapticLevel.L1)
                    onOpenScan()
                }
            }
        }
    }
}

/** One icon-over-label action in the bottom row of the QR page. */
@Composable
private fun QrAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(26.dp)
        )
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

/** The QR on white, framed by four purple viewfinder corners. */
@Composable
private fun QrWithCorners(bitmap: android.graphics.Bitmap?) {
    val corner = MaterialTheme.colorScheme.primary
    val imageDesc = stringResource(R.string.qr_image_desc)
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
                contentDescription = imageDesc,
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
