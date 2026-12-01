package com.tuxunchat.android.ui.discover

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tuxunchat.android.TuxunChatApp
import com.tuxunchat.android.data.MomentsOutcome
import com.tuxunchat.android.data.Profile
import com.tuxunchat.android.util.HapticLevel
import com.tuxunchat.android.util.ImageShrink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Compose-a-moment page (design card §6): text plus up to 9 photos.
 * Photos are compressed and uploaded as-is (moments are friends-only
 * via server rules, NOT end-to-end encrypted) — the page says so in
 * plain words right under the editor, so nobody confuses the two.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MomentsComposeScreen(
    app: TuxunChatApp,
    profile: Profile,
    onPublished: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var images by remember { mutableStateOf<List<ByteArray>>(emptyList()) }
    var publishing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES)
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val shrunk = withContext(Dispatchers.IO) {
                uris.mapNotNull { ImageShrink.readAndShrink(context, it) }
            }
            if (shrunk.isEmpty() && uris.isNotEmpty()) {
                error = "选的图片没读出来，换一张试试"
                app.haptics.perform(HapticLevel.L4)
            } else {
                images = (images + shrunk).take(MAX_IMAGES)
            }
        }
    }

    val canPublish = !publishing && (text.isNotBlank() || images.isNotEmpty())

    fun publish() {
        if (!canPublish) return
        publishing = true
        error = null
        scope.launch {
            val paths = mutableListOf<String>()
            var failure: String? = null
            for (bytes in images) {
                when (val up = app.moments.uploadImage(bytes)) {
                    is MomentsOutcome.Ok -> paths.add(up.value)
                    is MomentsOutcome.Failed -> {
                        failure = up.message
                        break
                    }
                    MomentsOutcome.NotConfigured -> {
                        failure = "服务器还没配置好，暂时发不了"
                        break
                    }
                    MomentsOutcome.NeedsUpgrade -> {
                        failure = "服务器还没升级好，暂时发不了，过阵子再试"
                        break
                    }
                }
            }
            if (failure == null) {
                when (val published = app.moments.publish(text, paths)) {
                    is MomentsOutcome.Ok -> {
                        app.haptics.perform(HapticLevel.L2)
                        onPublished()
                        return@launch
                    }
                    is MomentsOutcome.Failed -> failure = published.message
                    MomentsOutcome.NotConfigured ->
                        failure = "服务器还没配置好，暂时发不了"
                    MomentsOutcome.NeedsUpgrade ->
                        failure = "服务器还没升级好，暂时发不了，过阵子再试"
                }
            }
            publishing = false
            error = failure
            app.haptics.perform(HapticLevel.L4)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("发动态") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (publishing) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 16.dp)
                                .size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        TextButton(onClick = { publish() }, enabled = canPublish) {
                            Text("发表")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    error = null
                },
                placeholder = { Text("这一刻想说点什么…") },
                minLines = 4,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            )
            SelectedImagesGrid(
                images = images,
                onRemove = { index ->
                    images = images.filterIndexed { i, _ -> i != index }
                },
                onAdd = {
                    app.haptics.perform(HapticLevel.L1)
                    picker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            )
            Text(
                text = "发给谁看：只有你和你的好友能看见这条动态。动态存在服务器上，" +
                    "没有像私聊那样的端到端加密，这一点和聊天不一样，先跟你说清楚。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (error != null) {
                Text(
                    text = error!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun SelectedImagesGrid(
    images: List<ByteArray>,
    onRemove: (Int) -> Unit,
    onAdd: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val cells = images.size + if (images.size < MAX_IMAGES) 1 else 0
        (0 until cells).chunked(3).forEach { rowIndices ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                rowIndices.forEach { index ->
                    if (index < images.size) {
                        SelectedImageCell(
                            bytes = images[index],
                            onRemove = { onRemove(index) },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .clickable { onAdd() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = "添加图片",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }
                repeat(3 - rowIndices.size) {
                    Box(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SelectedImageCell(
    bytes: ByteArray,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bitmap = remember(bytes) {
        runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "已选图片",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        // 48dp hit area around the small visual × (design card §14.1):
        // the circle stays 22dp, the tap target does not.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .clickable { onRemove() },
            contentAlignment = Alignment.TopEnd
        ) {
            Box(
                modifier = Modifier
                    .padding(4.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "移除这张",
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

private const val MAX_IMAGES = 9
