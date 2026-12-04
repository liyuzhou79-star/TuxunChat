package com.tuxunchat.android.ui.contacts

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.R
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.data.TagsLogic
import com.tuxunchat.android.ui.common.AvatarBlock
import com.tuxunchat.android.ui.common.DetailScaffold
import com.tuxunchat.android.ui.common.EmptyState
import com.tuxunchat.android.ui.common.ScrollPage
import com.tuxunchat.android.ui.common.clickableRow
import com.tuxunchat.android.ui.common.CardRowColors
import com.tuxunchat.android.ui.common.GroupDivider
import com.tuxunchat.android.util.HapticLevel

/**
 * Tag filter row (§18.10): "All" plus one chip per tag. Shared by
 * the contacts list and the broadcast picker (§18.9).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagFilterChips(
    tags: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(R.string.tags_all)) }
        )
        for (tag in tags) {
            FilterChip(
                selected = selected == tag,
                onClick = { onSelect(tag) },
                label = { Text(tag) }
            )
        }
    }
}

/** Name input dialog for creating/renaming a tag; [onConfirm] returns false on a bad name. */
@Composable
private fun TagNameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Boolean
) {
    var input by remember { mutableStateOf(initial) }
    var showError by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        // Audit U13: truncate at the logic layer's
                        // cap so the field and the rule never disagree.
                        input = it.take(
                            com.tuxunchat.android.data.TagsLogic.MAX_NAME_LENGTH
                        )
                        showError = false
                    },
                    label = { Text(stringResource(R.string.tags_name_label)) },
                    singleLine = true,
                    isError = showError,
                    modifier = Modifier.fillMaxWidth()
                )
                if (showError) {
                    Text(
                        stringResource(R.string.tags_name_error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (onConfirm(input)) {
                        onDismiss()
                    } else {
                        showError = true
                    }
                }
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

/** Multi-select dialog editing which friends carry [tag]. */
@Composable
private fun TagMembersEditDialog(
    app: TuxunChatApp,
    tag: String,
    friends: List<Profile>,
    onDismiss: () -> Unit
) {
    val tagsData by app.tags.state.collectAsState()
    var checked by remember(tag) {
        mutableStateOf(
            friends.filter { it.id in TagsLogic.friendsWithTag(tagsData, tag) }.map { it.id }.toSet()
        )
    }
    var memberQuery by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tags_edit_members)) },
        text = {
            if (friends.isEmpty()) {
                Text(stringResource(R.string.tags_no_friends))
            } else {
                // §59.9: member search (pinyin-aware); the checked
                // set is id-based and survives filtering.
                val shownFriends = friends.filter { friend ->
                    memberQuery.isBlank() ||
                        com.tuxunchat.android.util.Pinyin.matches(
                            memberQuery, app.displayProfile(friend).shownName
                        ) ||
                        friend.username.contains(memberQuery.trim(), ignoreCase = true) ||
                        friend.shownTChatId.contains(memberQuery.trim(), ignoreCase = true)
                }
                Column {
                    androidx.compose.material3.OutlinedTextField(
                        value = memberQuery,
                        onValueChange = { memberQuery = it },
                        placeholder = {
                            Text(stringResource(R.string.picker_search_hint))
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    )
                    LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                    itemsIndexed(shownFriends, key = { _, item -> item.id }) { index, friend ->
                        val display = app.displayProfile(friend)
                        Column {
                                                    ListItem(
                            headlineContent = { Text(display.shownName) },
                            leadingContent = {
                                AvatarBlock(
                                    displayName = display.shownName,
                                    username = display.username,
                                    size = 40,
                                    avatarPath = display.avatarPath
                                )
                            },
                            trailingContent = {
                                Checkbox(
                                    checked = friend.id in checked,
                                    onCheckedChange = null
                                )
                            },
                            modifier = Modifier.clickableRow {
                                checked = if (friend.id in checked) {
                                    checked - friend.id
                                } else {
                                    checked + friend.id
                                }
                            }
                        )
                            if (index < shownFriends.lastIndex) {
                                GroupDivider(72.dp)
                            }
                        }
                    }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    // Membership is edited per friend: this tag is
                    // added to / removed from each friend's own set,
                    // their other tags stay untouched.
                    for (friend in friends) {
                        val current = app.tags.tagsFor(friend.id)
                        val next = if (friend.id in checked) current + tag else current - tag
                        if (next != current) {
                            app.tags.setFriendTags(friend.id, next)
                        }
                    }
                    app.haptics.perform(HapticLevel.L2)
                    onDismiss()
                }
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

/**
 * Tag management (§18.10): the tag list with counts, create /
 * rename / delete, and a per-tag member list whose rows open the
 * friend's profile. Tags are local-only, and the page says so.
 */
@Composable
fun TagManageScreen(
    app: TuxunChatApp,
    friends: List<Profile>,
    onOpenFriend: (String) -> Unit,
    onBack: () -> Unit
) {
    val tagsData by app.tags.state.collectAsState()
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var editMembersFor by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }

    val currentTag = selectedTag?.takeIf { it in tagsData.tags }

    if (showCreate) {
        TagNameDialog(
            title = stringResource(R.string.tags_new_title),
            initial = "",
            onDismiss = { showCreate = false },
            onConfirm = { name ->
                val ok = app.tags.createTag(name)
                if (ok) app.haptics.perform(HapticLevel.L2)
                ok
            }
        )
    }
    renameTarget?.let { target ->
        TagNameDialog(
            title = stringResource(R.string.tags_rename_title),
            initial = target,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                val ok = app.tags.renameTag(target, name)
                if (ok) {
                    app.haptics.perform(HapticLevel.L2)
                    if (selectedTag == target) selectedTag = name.trim()
                }
                ok
            }
        )
    }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.tags_delete_title)) },
            text = { Text(stringResource(R.string.tags_delete_body, target)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        app.tags.deleteTag(target)
                        app.haptics.perform(HapticLevel.L2)
                        if (selectedTag == target) selectedTag = null
                        deleteTarget = null
                    }
                ) {
                    Text(
                        stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
    editMembersFor?.let { tag ->
        TagMembersEditDialog(
            app = app,
            tag = tag,
            friends = friends,
            onDismiss = { editMembersFor = null }
        )
    }

    if (currentTag != null) {
        val memberIds = TagsLogic.friendsWithTag(tagsData, currentTag)
        val members = friends.filter { it.id in memberIds }
        DetailScaffold(title = currentTag, onBack = { selectedTag = null }) { padding ->
            ScrollPage(padding) {
                Button(
                    onClick = { editMembersFor = currentTag },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text(
                        stringResource(R.string.tags_add_members),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                if (members.isEmpty()) {
                    Text(
                        stringResource(R.string.tags_no_members),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column {
                            members.forEachIndexed { index, member ->
                                val display = app.displayProfile(member)
                                ListItem(
                                    colors = CardRowColors(),
                                    headlineContent = { Text(display.shownName) },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                R.string.me_username_line, member.shownTChatId
                                            )
                                        )
                                    },
                                    leadingContent = {
                                        AvatarBlock(
                                            displayName = display.shownName,
                                            username = display.username,
                                            size = 44,
                                            avatarPath = display.avatarPath
                                        )
                                    },
                                    modifier = Modifier.clickableRow {
                                        app.haptics.perform(HapticLevel.L1)
                                        onOpenFriend(member.id)
                                    }
                                )
                                if (index < members.lastIndex) {
                                    GroupDivider(72.dp)
                                }
                            }
                        }
                    }
                }
                Text(
                    stringResource(R.string.tags_local_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    DetailScaffold(title = stringResource(R.string.tags_title), onBack = onBack) { padding ->
        if (tagsData.tags.isEmpty()) {
            Box(modifier = Modifier.padding(padding)) {
                EmptyState(
                    icon = Icons.Filled.Label,
                    title = stringResource(R.string.tags_empty_title),
                    subtitle = stringResource(R.string.tags_empty_sub),
                    buttonText = stringResource(R.string.tags_create),
                    onButton = { showCreate = true }
                )
            }
        } else {
            ScrollPage(padding) {
                Button(
                    onClick = { showCreate = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text(
                        stringResource(R.string.tags_create),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        tagsData.tags.forEachIndexed { index, tag ->
                            // §141.3 F3: count only friends who are
                            // still here — assignments left behind
                            // by a deleted friend (before the
                            // delete-path cleanup) must not inflate
                            // the number; the member list below
                            // already filters the same way.
                            val memberIds = TagsLogic.friendsWithTag(tagsData, tag)
                            val count = friends.count { it.id in memberIds }
                            ListItem(
                                colors = CardRowColors(),
                                headlineContent = { Text(tag) },
                                supportingContent = {
                                    Text(stringResource(R.string.tags_members_count, count))
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.Filled.Label,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                trailingContent = {
                                    IconButton(onClick = { menuFor = tag }) {
                                        Icon(
                                            Icons.Filled.MoreVert,
                                            contentDescription = stringResource(R.string.tags_rename)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuFor == tag,
                                        onDismissRequest = { menuFor = null }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.tags_rename)) },
                                            onClick = {
                                                menuFor = null
                                                renameTarget = tag
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.tags_delete)) },
                                            onClick = {
                                                menuFor = null
                                                deleteTarget = tag
                                            }
                                        )
                                    }
                                },
                                modifier = Modifier.clickableRow {
                                    app.haptics.perform(HapticLevel.L1)
                                    selectedTag = tag
                                }
                            )
                            if (index < tagsData.tags.lastIndex) {
                                GroupDivider(56.dp)
                            }
                        }
                    }
                }
                Text(
                    stringResource(R.string.tags_local_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
