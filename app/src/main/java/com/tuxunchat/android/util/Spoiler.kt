package com.tuxunchat.android.util

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Spoiler text (§59.18), self-written from the public idea
 * (Telegram-style): the covered segments render as a field of
 * shimmering particles; tapping one dissolves its particles over
 * ~300 ms and the text stays readable for the rest of this
 * viewing (the revealed state is deliberately not persisted).
 * The plaintext sits transparently under the particles so the
 * text keeps its exact shape and line breaks.
 */
@Composable
fun SpoilerText(
    text: String,
    ranges: List<IntRange>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified
) {
    if (ranges.isEmpty()) {
        Text(text = text, modifier = modifier, style = style, color = color)
        return
    }
    val safeRanges = remember(text, ranges) {
        ranges.filter { it.first >= 0 && it.last < text.length && it.first <= it.last }
    }
    if (safeRanges.isEmpty()) {
        Text(text = text, modifier = modifier, style = style, color = color)
        return
    }
    // Per-segment reveal progress: 0 = fully covered, 1 = revealed.
    val progress = remember(text) { mutableStateMapOf<Int, Float>() }
    val scope = rememberCoroutineScope()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    // Shimmer clock: ticks while anything is still covered.
    var tick by remember { mutableStateOf(0L) }
    val anyCovered = safeRanges.indices.any { (progress[it] ?: 0f) < 1f }
    // §64 F2: frame-driven clock. The old delay(66) loop kept
    // waking ~15x/s for as long as the page stayed composed,
    // even when the window produced no frames (screen off, app
    // in the background). withFrameMillis suspends until a frame
    // is actually drawn; the 66 ms phase bucket keeps the
    // visible shimmer cadence unchanged.
    LaunchedEffect(anyCovered) {
        if (anyCovered) {
            var lastBucket = Long.MIN_VALUE
            while (true) {
                val frameMs = androidx.compose.runtime.withFrameMillis { it }
                val bucket = frameMs / 66
                if (bucket != lastBucket) {
                    lastBucket = bucket
                    tick = frameMs
                }
            }
        }
    }
    val annotated = remember(text, safeRanges, progress.entries.associate { it.key to it.value }) {
        buildAnnotatedString {
            var cursor = 0
            safeRanges.sortedBy { it.first }.forEachIndexed { index, range ->
                if (range.first > cursor) append(text.substring(cursor, range.first))
                val revealed = (progress[index] ?: 0f) > 0.5f
                withStyle(
                    SpanStyle(color = if (revealed) Color.Unspecified else Color.Transparent)
                ) {
                    append(text.substring(range.first, range.last + 1))
                }
                cursor = range.last + 1
            }
            if (cursor < text.length) append(text.substring(cursor))
        }
    }
    val particleColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface
    Box(modifier = modifier) {
        Text(
            text = annotated,
            style = style,
            color = color,
            onTextLayout = { layout = it }
        )
        val result = layout
        if (result != null) {
            // §64 F2: the per-character rect walk is memoized on
            // the layout — the draw lambda used to redo it on
            // every shimmer redraw and every scroll pass.
            val rects = remember(result, safeRanges) {
                segmentRects(result, safeRanges)
            }
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(rects) {
                        detectTapGestures { offset ->
                            val hit = rects
                                .entries.firstOrNull { (_, boxes) ->
                                    boxes.any { it.contains(offset) }
                                }?.key ?: return@detectTapGestures
                            if ((progress[hit] ?: 0f) >= 1f) return@detectTapGestures
                            scope.launch {
                                val anim = Animatable(progress[hit] ?: 0f)
                                anim.animateTo(1f, animationSpec = androidx.compose.animation.core.tween(300)) {
                                    progress[hit] = value
                                }
                            }
                        }
                    }
            ) {
                val densityPx = 3.2.dp.toPx()
                for ((index, boxes) in rects) {
                    val p = progress[index] ?: 0f
                    if (p >= 1f) continue
                    val alpha = (1f - p) * 0.62f
                    for (box in boxes) {
                        val random = Random(
                            (box.left * 131 + box.top * 17 + index).toInt()
                        )
                        var x = box.left + 1f
                        while (x < box.right - 1f) {
                            var y = box.top + 1f
                            while (y < box.bottom - 1f) {
                                val jitter = random.nextFloat() * 1.6f - 0.8f
                                val shimmer = 0.75f + 0.25f *
                                    kotlin.math.sin((tick / 90 + (x * 7 + y * 13).toInt()) * 0.7).toFloat()
                                drawCircle(
                                    color = particleColor.copy(alpha = alpha * shimmer),
                                    radius = 1.15.dp.toPx(),
                                    center = Offset(x + jitter, y + jitter)
                                )
                                y += densityPx
                            }
                            x += densityPx
                        }
                    }
                }
            }
        }
    }
}

/** Bounding rects per spoiler segment, one per laid-out line slice. */
private fun segmentRects(
    layout: TextLayoutResult,
    ranges: List<IntRange>
): Map<Int, List<Rect>> {
    val out = mutableMapOf<Int, List<Rect>>()
    ranges.forEachIndexed { index, range ->
        val rects = mutableListOf<Rect>()
        var i = range.first
        while (i <= range.last) {
            val box = runCatching { layout.getBoundingBox(i) }.getOrNull()
            if (box != null && box.width > 0f) {
                val last = rects.lastOrNull()
                if (last != null && kotlin.math.abs(last.top - box.top) < 1f) {
                    rects[rects.lastIndex] = Rect(
                        left = minOf(last.left, box.left),
                        top = last.top,
                        right = maxOf(last.right, box.right),
                        bottom = maxOf(last.bottom, box.bottom)
                    )
                } else {
                    rects += box
                }
            }
            i++
        }
        out[index] = rects
    }
    return out
}

/**
 * The annotated form of a spoiler text for the plain-Text call
 * sites that manage their own reveal state — currently unused;
 * [SpoilerText] is the entry point.
 */
fun spoilerAnnotated(text: String, ranges: List<IntRange>): AnnotatedString =
    buildAnnotatedString { append(text) }

/** Pure range math for spoiler segments (§59.18). */
object SpoilerRanges {

    /**
     * Re-bases [ranges] — recorded against the raw input-box text —
     * onto the TRIMMED text that actually gets sent. Leading
     * whitespace shifts every index left; a segment that lived
     * entirely inside the trimmed-away margins disappears, and
     * the survivors clamp to the trimmed length. Without this,
     * typing spaces before a spoiler segment would misalign the
     * cover by exactly that many characters.
     */
    fun shiftForTrimmedText(raw: String, ranges: List<IntRange>): List<IntRange> {
        val trimmedLength = raw.trim().length
        if (trimmedLength == 0) return emptyList()
        val lead = raw.length - raw.trimStart().length
        return ranges.mapNotNull { range ->
            val start = range.first - lead
            val end = range.last - lead
            if (end < 0 || start > trimmedLength - 1) {
                null
            } else {
                start.coerceAtLeast(0)..end.coerceAtMost(trimmedLength - 1)
            }
        }
    }
}
