package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.data.PinnedEntry

/**
 * The pinned-message bar at the top of a chat (design card §110,
 * WeChat-style). Plain Surface row — not a scrolling component, so
 * the §106 no-nested-scroll rule is untouched. Shows the newest
 * pin; one pin jumps straight to it, several open the list.
 */
@Composable
fun PinnedBar(
    pins: List<PinnedEntry>,
    onJump: (String) -> Unit,
    onOpenList: () -> Unit,
    /**
     * §113: live edited previews by message id (already
     * summarized by the caller). A pin taken before an edit shows
     * the new text here; pins without an entry keep their
     * snapshot.
     */
    editedPreviews: Map<String, String> = emptyMap()
) {
    val latest = pins.firstOrNull() ?: return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                if (pins.size == 1) onJump(latest.messageId) else onOpenList()
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.PushPin,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    latest.senderName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    editedPreviews[latest.messageId] ?: latest.preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (pins.size > 1) {
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.chat_pinned_count, pins.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * The pinned-messages list sheet. [onJump] must dismiss the sheet
 * itself (the caller owns the visibility state) before jumping —
 * the list underneath is what scrolls and pulses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PinnedListSheet(
    pins: List<PinnedEntry>,
    onDismiss: () -> Unit,
    onJump: (String) -> Unit,
    onUnpin: (String) -> Unit,
    /** §113: same live edited previews as [PinnedBar]. */
    editedPreviews: Map<String, String> = emptyMap()
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.chat_pinned_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            items(pins, key = { it.messageId }) { pin ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onJump(pin.messageId) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            pin.senderName,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            editedPreviews[pin.messageId] ?: pin.preview,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(onClick = { onUnpin(pin.messageId) }) {
                        Text(stringResource(R.string.chat_unpin))
                    }
                }
            }
        }
    }
}
