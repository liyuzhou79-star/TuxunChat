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
 * ~560 ms (§74: a soft dissolve, not a snap) and the text stays
 * readable for the rest of this viewing (the revealed state is
 * deliberately not persisted).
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
    // §74: a long state read ONLY inside the Canvas draw lambda,
    // so a frame tick invalidates the draw phase alone and never
    // recomposes the text around it.
    var tick by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    val anyCovered = safeRanges.indices.any { (progress[it] ?: 0f) < 1f }
    // §64 F2's frame-driven discipline stays — withFrameMillis
    // suspends until a frame is actually drawn, so nothing spins
    // with the screen off. §67 F4: the 66 ms phase bucket is
    // GONE. Bucketing the clock (and the old integer-divided
    // phase) stepped the shimmer ~15 times a second while the
    // particles sat nailed to a fixed grid — the stiffness the
    // owner reported. The raw frame time now feeds SpoilerMath's
    // continuous phase directly.
    LaunchedEffect(anyCovered) {
        if (anyCovered) {
            while (true) {
                tick = androidx.compose.runtime.withFrameMillis { it }
            }
        }
    }
    // The colour a half-revealed segment fades in with: the
    // caller's colour when one is pinned, else the style's, else
    // the theme's on-surface. §74.7: the particles take the same
    // colour — on a custom deep-colour chat bubble the caller's
    // white must drive the cover too, or the particles would be
    // near-black on deep blue and the cover would read as absent.
    val fadeBase = when {
        color != Color.Unspecified -> color
        style.color != Color.Unspecified -> style.color
        else -> androidx.compose.material3.MaterialTheme.colorScheme.onSurface
    }
    val particleColor = fadeBase
    val annotated = remember(text, safeRanges, progress.entries.associate { it.key to it.value }) {
        buildAnnotatedString {
            var cursor = 0
            safeRanges.sortedBy { it.first }.forEachIndexed { index, range ->
                if (range.first > cursor) append(text.substring(cursor, range.first))
                // §67 F4: the text fades in across the whole
                // reveal instead of popping at the halfway point.
                // §74: the fade follows a smoothstep curve — it
                // starts gently and settles gently, no linear
                // ramp and no visible "snap" at either end.
                val p = progress[index] ?: 0f
                val spanColor = when {
                    p >= 1f -> Color.Unspecified
                    p <= 0f -> Color.Transparent
                    else -> fadeBase.copy(alpha = SpoilerMath.revealTextAlpha(p))
                }
                withStyle(SpanStyle(color = spanColor)) {
                    append(text.substring(range.first, range.last + 1))
                }
                cursor = range.last + 1
            }
            if (cursor < text.length) append(text.substring(cursor))
        }
    }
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
            // §67 F4: the particle field is precomputed once per
            // layout — a jittered grid (no two particles share a
            // cell rhythm) with three seeds per particle driving
            // radius, shimmer phase and drift. The draw lambda
            // only evaluates SpoilerMath per particle per frame.
            val density = androidx.compose.ui.platform.LocalDensity.current
            val fields = remember(rects, density) {
                // §74: the grid step widened (3.2 -> 3.9 dp, the
                // constant lives in SpoilerMath) — the field reads
                // noticeably sparser, about a third fewer particles
                // per area.
                val stepPx = with(density) { SpoilerMath.FIELD_STEP_DP.dp.toPx() }
                val jitterPx = with(density) { 0.9.dp.toPx() }
                rects.mapValues { (index, boxes) ->
                    val list = mutableListOf<SpoilerParticle>()
                    for (box in boxes) {
                        val random = Random(
                            (box.left * 131 + box.top * 17 + index).toInt()
                        )
                        var gx = box.left + 1f
                        while (gx < box.right - 1f) {
                            var gy = box.top + 1f
                            while (gy < box.bottom - 1f) {
                                list += SpoilerParticle(
                                    x = gx + (random.nextFloat() * 2f - 1f) * jitterPx,
                                    y = gy + (random.nextFloat() * 2f - 1f) * jitterPx,
                                    seedA = random.nextFloat(),
                                    seedB = random.nextFloat(),
                                    seedC = random.nextFloat(),
                                    seedD = random.nextFloat()
                                )
                                gy += stepPx
                            }
                            gx += stepPx
                        }
                    }
                    list
                }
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
                                anim.animateTo(
                                    1f,
                                    animationSpec = androidx.compose.animation.core.tween(
                                        // §74: 300 -> 560 ms — the
                                        // dissolve takes its time so
                                        // the eye reads it as the
                                        // cover melting away, not a
                                        // switch being flipped.
                                        560,
                                        easing = androidx.compose.animation.core
                                            .FastOutSlowInEasing
                                    )
                                ) {
                                    progress[hit] = value
                                }
                            }
                        }
                    }
            ) {
                // §74 (was §67 F4): every particle runs on its OWN
                // period (SpoilerMath derives it from the seed), so
                // the field as a whole never repeats — there is no
                // global restart frame for the eye to catch, which
                // is what read as a "video loop" seam. Two layers —
                // a soft, large back layer breathing on seedD and
                // the crisp front layer on seedB — each particle
                // drifting on its own slow orbit. Revealing thins
                // the cover on a (1-p)^1.4 curve and shrinks the
                // radius slightly, so the field melts instead of
                // switching off.
                for ((index, particles) in fields) {
                    val p = progress[index] ?: 0f
                    if (p >= 1f) continue
                    val cover = SpoilerMath.revealCover(p)
                    val shrink = 1f - 0.2f * p
                    for (particle in particles) {
                        val dx = SpoilerMath.driftXAt(tick, particle.seedC).dp.toPx()
                        val dy = SpoilerMath.driftYAt(tick, particle.seedA).dp.toPx()
                        val center = Offset(particle.x + dx, particle.y + dy)
                        drawCircle(
                            color = particleColor.copy(
                                alpha = cover * 0.45f *
                                    SpoilerMath.alphaAt(tick, particle.seedD)
                            ),
                            radius = SpoilerMath.radiusDip(particle.seedA)
                                .dp.toPx() * 1.6f * shrink,
                            center = center
                        )
                        drawCircle(
                            color = particleColor.copy(
                                alpha = cover *
                                    SpoilerMath.alphaAt(tick, particle.seedB)
                            ),
                            radius = SpoilerMath.radiusDip(particle.seedA)
                                .dp.toPx() * shrink,
                            center = center
                        )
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

/** One precomputed spoiler particle (§67 F4, §74): a jittered-grid
 * base position in pixels plus the seeds its motion reads. Each
 * seed also derives the particle's own cycle period (§74), so
 * the four seeds give one particle four independent clocks. */
private data class SpoilerParticle(
    val x: Float,
    val y: Float,
    val seedA: Float,
    val seedB: Float,
    val seedC: Float,
    val seedD: Float
)

/**
 * Pure spoiler-particle math (§67 F4, reworked §74).
 *
 * The §67 shape ran every particle off ONE global phase with a
 * fixed per-particle offset, so the whole field re-enacted the
 * exact same 2.6 s loop forever — the owner saw it as a video
 * looping, seam and all. Now each particle's cycle length is
 * derived from its own seed (1.7–3.6 s): particles share no
 * restart moment, and the field as a whole never repeats.
 * Everything stays a continuous float function of the raw frame
 * time — no buckets, no integer division — so consecutive frames
 * differ by a hair, never by a step, and each particle's own
 * wrap is invisible because the sine is continuous across it.
 * Distances are in dp; the caller converts.
 */
object SpoilerMath {

    /** Grid step of the particle field, in dp (§74: 3.2 -> 3.9, sparser). */
    const val FIELD_STEP_DP = 3.9f

    /** Per-particle cycle bounds, in milliseconds (§74). */
    const val MIN_PERIOD_MS = 1700f
    const val MAX_PERIOD_MS = 3600f

    private const val TAU = 6.2831855f

    /** This seed's own cycle length in milliseconds. */
    fun periodMs(seed: Float): Float =
        MIN_PERIOD_MS + seed.coerceIn(0f, 1f) * (MAX_PERIOD_MS - MIN_PERIOD_MS)

    /**
     * Continuous phase for one seed's clock: fractional position
     * in its own cycle, in radians, plus the seed's fixed offset.
     * Computed in double so the fractional position stays smooth
     * at large frame timestamps.
     */
    private fun cyclePhase(timeMs: Long, seed: Float): Float {
        val period = periodMs(seed).toDouble()
        val within = ((timeMs.toDouble() % period) + period) % period
        return (within / period * TAU + seed * TAU).toFloat()
    }

    /** Breathing alpha in [0.10, 1.00] on this seed's own clock. */
    fun alphaAt(timeMs: Long, seed: Float): Float =
        0.55f + 0.45f * kotlin.math.sin(cyclePhase(timeMs, seed))

    /** Slow horizontal drift in dp, amplitude 0.8, own clock. */
    fun driftXAt(timeMs: Long, seed: Float): Float =
        0.8f * kotlin.math.sin(cyclePhase(timeMs, seed))

    /** Slow vertical drift in dp, amplitude 0.6, own clock. */
    fun driftYAt(timeMs: Long, seed: Float): Float =
        0.6f * kotlin.math.cos(cyclePhase(timeMs, seed))

    /** Particle radius in dp: 0.7–1.5 across the seed range. */
    fun radiusDip(seed: Float): Float = 0.7f + seed.coerceIn(0f, 1f) * 0.8f

    /**
     * Text fade during a reveal (§74): smoothstep of the reveal
     * progress — derivative zero at both ends, so the text eases
     * in and settles without a visible snap.
     */
    fun revealTextAlpha(progress: Float): Float {
        val x = progress.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /**
     * Particle cover during a reveal (§74): (1-p)^1.4 scaled to
     * the standing 0.9 cover — thins fast at first touch, then
     * lingers as a faint dust before it is fully gone.
     */
    fun revealCover(progress: Float): Float {
        val rest = 1f - progress.coerceIn(0f, 1f)
        return Math.pow(rest.toDouble(), 1.4).toFloat() * 0.9f
    }
}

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
