package com.tuxunchat.android.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import com.tuxunchat.android.ui.theme.LocalDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.ui.theme.AvatarPalette
import com.tuxunchat.android.util.AvatarStyle

/** Clickable list row with the platform ripple. */
fun Modifier.clickableRow(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)

/**
 * Long-press copies [text] to the clipboard and confirms with
 * the shared "copied" toast (§74.6). For display-only strings —
 * ids, codes, version numbers — that have no copy affordance of
 * their own. Long body text takes a selection container instead
 * (partial copy), not this all-or-nothing helper. Never used
 * for passwords, keys, or temp-room content.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.longPressCopy(text: String): Modifier = composed {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val copiedText = stringResource(
        com.tuxunchat.android.R.string.me_fingerprint_copied
    )
    Modifier.combinedClickable(
        onClick = {},
        onLongClick = {
            clipboard.setText(
                androidx.compose.ui.text.AnnotatedString(text)
            )
            android.widget.Toast.makeText(
                context, copiedText, android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    )
}

/**
 * Hairline between two rows of one group (design card §26): the
 * official divider in its default outlineVariant colour, inset on
 * the left so it starts at the text edge, WeChat-style. Inset
 * conventions: 56.dp for icon rows inside a card (16 padding +
 * 24 icon + 16 gap), 72.dp for avatar rows, 16.dp for text-only
 * rows. Safe inside lazy items (it is not a scrollable).
 */
@Composable
fun GroupDivider(startInset: Dp = 16.dp, modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(start = startInset)
    )
}

/**
 * Colours for a [androidx.compose.material3.ListItem] that sits
 * inside a Card (§26): the row itself stays transparent so the
 * card's own container colour shows through — with the theme's
 * background == surface, a default ListItem would paint the card
 * the same colour as the page and the grouping would vanish.
 */
@Composable
fun CardRowColors(): ListItemColors =
    ListItemDefaults.colors(containerColor = Color.Transparent)

/**
 * Squircle avatar: the user's photo when [avatarPath] resolves
 * (downloaded and cached via [RemoteImageCache]), a local-only photo
 * via [localAvatarFile] when there is no remote path yet, and the
 * first-letter colour block as the fallback for every failure.
 *
 * §121.17: [frameKey] draws a cosmetic frame ring around the
 * avatar (gold / purple / rainbow / star, bought with coins).
 * Frames are decoration only — an unknown key draws nothing.
 */
@Composable
fun AvatarBlock(
    displayName: String,
    username: String,
    size: Int = 48,
    modifier: Modifier = Modifier,
    avatarPath: String? = null,
    localAvatarFile: java.io.File? = null,
    frameKey: String? = null
) {
    val inner: @Composable () -> Unit = {
        var bitmap by remember(avatarPath, localAvatarFile) {
            mutableStateOf(
                when {
                    avatarPath != null -> RemoteImageCache.cached(avatarPath)
                    localAvatarFile != null -> RemoteImageCache.decodeLocal(localAvatarFile)
                    else -> null
                }
            )
        }
        LaunchedEffect(avatarPath, localAvatarFile) {
            if (bitmap == null) {
                // §19.1: avatars are decoration — a failed load falls
                // back to the letter block, never to a crash.
                bitmap = runCatching {
                    when {
                        avatarPath != null -> RemoteImageCache.load(avatarPath)
                        localAvatarFile != null -> RemoteImageCache.decodeLocal(localAvatarFile)
                        else -> null
                    }
                }.getOrNull()
            }
        }
        val shown = bitmap
        if (shown != null) {
            Image(
                bitmap = shown,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size.dp)
                    .clip(RoundedCornerShape(12.dp))
            )
        } else {
            // §141.1 F2: the letter fallback used to read the
            // SYSTEM dark mode — the same lie Theme.kt §74 warns
            // about. With the app forced dark on a light phone (or
            // the other way round) the avatar blocks wore the
            // wrong palette. Read the theme in force instead.
            val dark = LocalDarkTheme.current
            val containers = if (dark) AvatarPalette.darkContainers else AvatarPalette.lightContainers
            val contents = if (dark) AvatarPalette.darkContent else AvatarPalette.lightContent
            val index = AvatarStyle.colorIndex(username, containers.size)
            Box(
                modifier = Modifier
                    .size(size.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(containers[index]),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = AvatarStyle.initial(displayName, username),
                    style = MaterialTheme.typography.titleMedium,
                    color = contents[index]
                )
            }
        }
    }
    if (frameKey == null) {
        Box(modifier = modifier) { inner() }
        return
    }
    // The ring sits 3dp outside the squircle, drawn as a
    // rounded-rect stroke so it follows the avatar's own corners.
    Box(
        modifier = modifier.size((size + 8).dp),
        contentAlignment = Alignment.Center
    ) {
        inner()
        androidx.compose.foundation.Canvas(
            modifier = Modifier.fillMaxSize()
        ) {
            val stroke = 3.dp.toPx()
            val corner = 16.dp.toPx()
            val inset = stroke / 2f
            // `size` here is the avatar's Int size in dp (the outer
            // parameter), not the DrawScope size — the ring canvas
            // is (size + 8)dp square, so compute its side in px.
            val side = (size + 8).dp.toPx()
            val rect = androidx.compose.ui.geometry.Rect(
                inset, inset, side - inset, side - inset
            )
            when (frameKey) {
                "gold" -> drawRoundRect(
                    color = androidx.compose.ui.graphics.Color(0xFFC9A227),
                    topLeft = rect.topLeft,
                    size = rect.size,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke)
                )
                "purple" -> drawRoundRect(
                    color = androidx.compose.ui.graphics.Color(0xFF8E24AA),
                    topLeft = rect.topLeft,
                    size = rect.size,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke)
                )
                "rainbow" -> drawRoundRect(
                    brush = androidx.compose.ui.graphics.Brush.linearGradient(
                        colors = listOf(
                            androidx.compose.ui.graphics.Color(0xFFE53935),
                            androidx.compose.ui.graphics.Color(0xFFFFB300),
                            androidx.compose.ui.graphics.Color(0xFF43A047),
                            androidx.compose.ui.graphics.Color(0xFF1E88E5),
                            androidx.compose.ui.graphics.Color(0xFF8E24AA)
                        )
                    ),
                    topLeft = rect.topLeft,
                    size = rect.size,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke)
                )
                "star" -> {
                    drawRoundRect(
                        color = androidx.compose.ui.graphics.Color(0xFFFFB300),
                        topLeft = rect.topLeft,
                        size = rect.size,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke)
                    )
                    // Four small stars at the corners.
                    val dot = 2.5.dp.toPx()
                    val corners = listOf(
                        androidx.compose.ui.geometry.Offset(rect.left, rect.top),
                        androidx.compose.ui.geometry.Offset(rect.right, rect.top),
                        androidx.compose.ui.geometry.Offset(rect.left, rect.bottom),
                        androidx.compose.ui.geometry.Offset(rect.right, rect.bottom)
                    )
                    for (point in corners) {
                        drawCircle(
                            color = androidx.compose.ui.graphics.Color(0xFFFFB300),
                            radius = dot,
                            center = point
                        )
                    }
                }
            }
        }
    }
}

/**
 * Proper empty state: icon in a container blob + one line + one action.
 *
 * This full-page variant fills the screen and scrolls itself, so it may
 * only be used where the parent hands it a bounded height (a Scaffold
 * body, a fillMaxSize Box/Column, ...). NEVER place it inside a
 * LazyColumn/LazyVerticalGrid item or inside another scroll container:
 * lazy items are measured with an infinite max height and a vertical
 * scrollable measured that way throws IllegalStateException on the
 * first frame (the v2.0.0/v2.0.1 Moments crash, fixed in v2.0.2).
 * Inside lazy items use [EmptyStateContent] instead.
 */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    buttonText: String? = null,
    onButton: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        EmptyStateContent(
            icon = icon,
            title = title,
            subtitle = subtitle,
            buttonText = buttonText,
            onButton = onButton
        )
    }
}

/**
 * The non-scrollable core of [EmptyState]: same visuals, no fillMaxSize
 * and no verticalScroll, so it is safe inside a LazyColumn item or any
 * other unbounded-height parent. The caller owns sizing/padding.
 */
@Composable
fun EmptyStateContent(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    buttonText: String? = null,
    onButton: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(44.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 24.dp)
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        if (buttonText != null && onButton != null) {
            Button(
                onClick = onButton,
                modifier = Modifier.padding(top = 24.dp)
            ) {
                Text(buttonText)
            }
        }
    }
}

/** Detail page scaffold with a back arrow and a scrollable content column. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScaffold(
    title: String,
    onBack: () -> Unit,
    // §84.2: optional top-bar actions (e.g. the friend profile's
    // "···" entry to friend settings). Default empty — every
    // existing page renders exactly as before.
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        // §34.3 F2: was a hardcoded label; every detail
                        // page shares this scaffold, so the back button
                        // now follows the UI language.
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(com.tuxunchat.android.R.string.common_back)
                        )
                    }
                },
                actions = actions
            )
        },
        content = content
    )
}

/** Simple full-width scrollable page body used by several detail pages. */
@Composable
fun ScrollPage(
    padding: PaddingValues,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        content()
    }
}
