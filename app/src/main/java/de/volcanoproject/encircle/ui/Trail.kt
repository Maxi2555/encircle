// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

internal data class TrailPoint(val at: Offset, val time: Long)

// Lengths are in dp, times in ms.
private const val SPACING = 4f
private const val SMOOTHING = 16f
private const val SMOOTHING_REACH = 12 // points to each side

/** [raw] is exactly where the finger went, for selecting; [line] is drawn, without the wobble of the hand. */
internal class Trail {
    val raw: List<Offset> get() = exact
    var start by mutableStateOf<Offset?>(null); private set
    val line: List<TrailPoint> get() = version.let { smooth }

    private var version by mutableIntStateOf(0)
    private val exact = ArrayList<Offset>()
    private val smooth = ArrayList<TrailPoint>()
    private val even = ArrayList<TrailPoint>()
    private var settled = 0
    private var tip = TrailPoint(Offset.Zero, 0L)
    private var beyond = 0f
    private var unit = 1f

    fun begin(p: Offset, time: Long, unit: Float) {
        clear()
        this.unit = unit
        start = p
        exact += p
        tip = TrailPoint(p, time)
        even += tip
        smooth += tip
    }

    fun add(p: Offset, time: Long) {
        exact += p
        if (p == tip.at) return
        val from = tip
        tip = TrailPoint(p, time)
        val length = (p - from.at).getDistance()
        val spacing = SPACING * unit
        var d = spacing - beyond
        while (d <= length) {
            val t = d / length
            even += TrailPoint(from.at + (p - from.at) * t, from.time + ((time - from.time) * t).toLong())
            d += spacing
        }
        beyond = length - (d - spacing)
        while (smooth.size > settled) smooth.removeAt(smooth.lastIndex)
        for (i in settled..even.size) smooth += smoothed(i)
        settled = (even.size - SMOOTHING_REACH).coerceAtLeast(settled)
        version++
    }

    fun clear() {
        exact.clear()
        even.clear()
        smooth.clear()
        settled = 0
        beyond = 0f
        start = null
        version++
    }

    private fun point(i: Int) = if (i < even.size) even[i] else tip
    private fun distance(i: Int) = if (i < even.size) i * SPACING else (even.size - 1) * SPACING + beyond / unit

    /** A local line fit: unlike a weighted average, it does not fall behind the finger at the end. */
    private fun smoothed(i: Int): TrailPoint {
        val here = distance(i)
        var w0 = 0f
        var w1 = 0f
        var w2 = 0f
        var sum = Offset.Zero
        var slope = Offset.Zero
        val origin = point(i).at
        for (k in (i - SMOOTHING_REACH).coerceAtLeast(0)..(i + SMOOTHING_REACH).coerceAtMost(even.size)) {
            val d = (distance(k) - here) / SMOOTHING
            val w = exp(-0.5f * d * d)
            val at = point(k).at - origin
            w0 += w
            w1 += w * d
            w2 += w * d * d
            sum += at * w
            slope += at * (w * d)
        }
        val det = w0 * w2 - w1 * w1
        if (det < 1e-4f) return point(i)
        return TrailPoint(origin + (sum * w2 - slope * w1) / det, point(i).time)
    }
}

internal const val TRAIL_LIFT_MS = 300

private const val COOL_MS = 420f
private const val HOT_MS = 30f
private const val RISE_MS = 120f

private const val LINE_WIDTH = 8f
private const val HEAD_GROWTH = 7f
private const val LINE_ALPHA = 0.92f

private const val PIECE = 2f
private const val GLOW_SPACING = 4f
private const val GLOW_REACH = 24f
private const val GLOW_SIGMA = 0.38f // share of the reach
private const val GLOW_STRENGTH = 0.6f
private const val GLOW_SPRITE = 96
private const val HEAD_HUE = 0.06f
private const val HUE_PER_SECOND = 1.5f

/** The newest piece is wide and glows, then cools into a plain line in [tone]. [lift] runs 0..1 once the finger is up; [u] is one dp. */
internal fun DrawScope.drawTrail(points: List<TrailPoint>, now: Long, lift: Float, tone: Color, glow: GlowPalette, light: ImageBitmap, u: Float) {
    if (points.size < 2 || lift >= 1f) return
    val calm = 1f - smoothstep(0f, 0.67f, lift)
    val visible = 1f - smoothstep(0.27f, 1f, lift)
    val rise = smoothstep(0f, RISE_MS, (now - points.first().time).toFloat())
    fun age(p: TrailPoint) = (now - p.time).coerceAtLeast(0L).toFloat()
    fun heat(p: TrailPoint) = calm * (1f - smoothstep(HOT_MS, COOL_MS, age(p)))
    fun hue(p: TrailPoint) = glow.flow(HEAD_HUE + age(p) / 1000f * HUE_PER_SECOND)

    val hot = if (calm > 0f) recentCurve(points, now - COOL_MS.toLong(), PIECE * u) else emptyList()
    val reach = GLOW_REACH * u
    val size = IntSize((2f * reach).roundToInt(), (2f * reach).roundToInt())
    // The lights overlap, so each is weighted by the length of line it stands for.
    var gap = GLOW_SPACING * u
    for (i in hot.indices.reversed()) {
        if (i < hot.lastIndex) gap += (hot[i + 1].at - hot[i].at).getDistance()
        if (gap < GLOW_SPACING * u) continue
        val share = gap / (reach * GLOW_SIGMA * SQRT_TWO_PI)
        gap = 0f
        val strength = GLOW_STRENGTH * heat(hot[i]) * rise * visible
        val alpha = 1f - exp(ln(1f - strength) * share)
        if (alpha < 0.002f) continue
        val corner = hot[i].at - Offset(reach, reach)
        drawImage(
            light,
            dstOffset = IntOffset(corner.x.roundToInt(), corner.y.roundToInt()),
            dstSize = size,
            alpha = alpha,
            colorFilter = ColorFilter.tint(hue(hot[i]), BlendMode.SrcIn),
        )
    }

    // One layer for the whole line, so it does not show where it crosses itself.
    val path = smoothPath(points.map { it.at })
    val bounds = path.getBounds().inflate((LINE_WIDTH + HEAD_GROWTH) * u)
    drawIntoCanvas { it.saveLayer(bounds, Paint().apply { alpha = LINE_ALPHA * visible }) }
    drawPath(path, tone, style = Stroke(width = LINE_WIDTH * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    for (i in 1 until hot.size) {
        val h = heat(hot[i])
        drawLine(
            lerp(tone, hue(hot[i]), smoothstep(0f, 0.55f, h)),
            hot[i - 1].at,
            hot[i].at,
            strokeWidth = (LINE_WIDTH + HEAD_GROWTH * h * rise) * u,
            cap = StrokeCap.Round,
        )
    }
    drawIntoCanvas { it.restore() }
}

private const val SQRT_TWO_PI = 2.5066f

internal fun trailLight(): ImageBitmap {
    val image = ImageBitmap(GLOW_SPRITE, GLOW_SPRITE)
    val middle = GLOW_SPRITE / 2f
    val rim = exp(-0.5f / (GLOW_SIGMA * GLOW_SIGMA))
    val stops = Array(17) { k ->
        val d = k / 16f
        d to Color.White.copy(alpha = (exp(-0.5f * d * d / (GLOW_SIGMA * GLOW_SIGMA)) - rim) / (1f - rim))
    }
    val paint = Paint()
    Brush.radialGradient(*stops, center = Offset(middle, middle), radius = middle).applyTo(Size(middle * 2f, middle * 2f), paint, 1f)
    Canvas(image).drawCircle(Offset(middle, middle), middle, paint)
    return image
}

/** The end of the curve [smoothPath] draws through [points], from [since] on. */
internal fun recentCurve(points: List<TrailPoint>, since: Long, spacing: Float): List<TrailPoint> {
    if (points.isEmpty() || points.last().time < since) return emptyList()
    var first = points.lastIndex
    while (first > 0 && points[first].time >= since) first--
    val out = ArrayList<TrailPoint>()
    var from = if (first == 0) points[0] else middle(points[first - 1], points[first])
    out += from
    for (i in first..points.lastIndex) {
        val bend = points[i]
        val to = if (i == points.lastIndex) bend else middle(bend, points[i + 1])
        val length = (bend.at - from.at).getDistance() + (to.at - bend.at).getDistance()
        val steps = ceil(length / spacing).toInt()
        for (k in 1..steps) {
            val t = k / steps.toFloat()
            val s = 1f - t
            out += TrailPoint(
                from.at * (s * s) + bend.at * (2f * s * t) + to.at * (t * t),
                from.time + ((to.time - from.time) * t).toLong(),
            )
        }
        from = to
    }
    return out
}

private fun middle(a: TrailPoint, b: TrailPoint) = TrailPoint((a.at + b.at) / 2f, (a.time + b.time) / 2)
