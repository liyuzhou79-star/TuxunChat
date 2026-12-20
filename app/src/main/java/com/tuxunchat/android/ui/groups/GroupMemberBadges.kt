package com.tuxunchat.android.ui.groups

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.data.GroupMemberRow

/**
 * The one rendering rule for a member's role badge (§98.3):
 * the owner and admin chips look the same in the member list,
 * the group profile page and the chat bubble name row. A plain
 * member gets no chip at all. The muted line is not a chip —
 * it stays the red wording from v2.3.35
 * ([com.tuxunchat.android.data.GroupMuteLogic.formatMutedUntil]),
 * rendered by the caller next to this badge.
 */
@Composable
fun GroupRoleBadge(role: String, modifier: Modifier = Modifier) {
    when (role) {
        GroupMemberRow.ROLE_OWNER -> Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.primary,
            modifier = modifier
        ) {
            Text(
                stringResource(com.tuxunchat.android.R.string.gmanage_owner_badge),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
        GroupMemberRow.ROLE_ADMIN -> Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = modifier
        ) {
            Text(
                stringResource(com.tuxunchat.android.R.string.gmanage_admin_badge),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
        else -> Unit
    }
}

/**
 * The bot marker (§172.3): a member who is a registered AI
 * bot carries this chip next to their name in the member
 * list and on the chat bubble name row. It cannot be turned
 * off — members must be able to tell a bot from a person at
 * a glance. Secondary-container colours keep it distinct
 * from the owner/admin role chips.
 */
@Composable
fun GroupBotBadge(modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier
    ) {
        Text(
            stringResource(com.tuxunchat.android.R.string.group_bot_badge),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}
