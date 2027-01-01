// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import androidx.compose.ui.geometry.Offset
import de.volcanoproject.encircle.ui.Trail
import de.volcanoproject.encircle.ui.TrailPoint
import de.volcanoproject.encircle.ui.recentCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class TrailTest {
    private val stroke = List(101) { TrailPoint(Offset(it * 10f, 0f), 1000L + it * 10L) }

    private fun trail(points: List<Offset>) = Trail().apply {
        begin(points.first(), 0L, 1f)
        points.drop(1).forEachIndexed { i, p -> add(p, (i + 1) * 8L) }
    }

    @Test
    fun line_losesTheWobbleOfTheHand() {
        val line = trail(List(300) { Offset(it * 2f, 3f * sin(it * 0.5f)) }).line
        assertTrue(line.drop(12).dropLast(12).all { abs(it.at.y) < 0.3f })
    }

    @Test
    fun line_reachesTheFinger() {
        val trail = trail(List(100) { Offset(it * 3f, it * 1f) })
        assertTrue((trail.line.last().at - trail.raw.last()).getDistance() < 0.1f)
    }

    @Test
    fun line_isFinalBehindTheNewestPoints() {
        val points = List(200) { Offset(it * 3f, 20f * sin(it * 0.1f)) }
        val before = trail(points.take(150)).line.toList()
        assertEquals(before.dropLast(13), trail(points).line.take(before.size - 13))
    }

    @Test
    fun line_staysPutWhileTheFingerRests() {
        val points = List(60) { Offset(it * 4f, 0f) }
        val line = trail(points + List(20) { points.last() }).line
        assertEquals(trail(points).line, line)
        assertTrue(line.all { it.at.x.isFinite() && it.at.y.isFinite() })
    }

    @Test
    fun raw_keepsTheExactPath() {
        val points = List(50) { Offset(it * 3f, if (it % 2 == 0) 0f else 5f) }
        assertEquals(points, trail(points).raw)
    }

    @Test
    fun recentCurve_coversOnlyTheRecentPart() {
        val curve = recentCurve(stroke, since = 1800L, spacing = 2f)
        assertEquals(stroke.last(), curve.last())
        assertTrue(curve.first().time in 1770L..1800L)
    }

    @Test
    fun recentCurve_isEvenAndInOrder() {
        val curve = recentCurve(stroke, since = 0L, spacing = 2f)
        assertEquals(stroke.first(), curve.first())
        for ((a, b) in curve.zipWithNext()) {
            assertTrue((b.at - a.at).getDistance() <= 4f)
            assertTrue(b.time >= a.time)
        }
    }

    @Test
    fun recentCurve_isEmptyOnceEverythingHasCooled() {
        assertTrue(recentCurve(stroke, since = 5000L, spacing = 2f).isEmpty())
        assertTrue(recentCurve(emptyList(), since = 0L, spacing = 2f).isEmpty())
    }

    @Test
    fun recentCurve_handlesAFingerThatStandsStill() {
        val still = List(5) { TrailPoint(Offset(50f, 50f), 1000L + it) }
        assertEquals(listOf(Offset(50f, 50f)), recentCurve(still, since = 0L, spacing = 2f).map { it.at })
    }
}
