package com.toppleroom.app.core

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PathShaperTest {
    private val tolerance = 1e-3f

    /** Largest change of heading between neighbouring dominoes along [points], in degrees. */
    private fun sharpestTurn(points: List<Vec3>): Float {
        val poses = DominoPath.layOut(points)
        var worst = 0f
        for (i in 1 until poses.size) {
            var change = abs(poses[i].yawDegrees - poses[i - 1].yawDegrees)
            if (change > 180f) change = 360f - change
            worst = maxOf(worst, change)
        }
        return worst
    }

    @Test
    fun aRightAngleBecomesAGentleBend() {
        val corner = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f))

        val rounded = PathShaper.roundCorners(corner)

        assertTrue("sharp corner turned ${sharpestTurn(corner)} degrees at once", sharpestTurn(corner) > 40f)
        assertTrue("rounded corner still turns ${sharpestTurn(rounded)} degrees at once", sharpestTurn(rounded) < 20f)
    }

    @Test
    fun endsStayWhereThePlayerPutThem() {
        val corner = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f))

        val rounded = PathShaper.roundCorners(corner)

        assertEquals(corner.first(), rounded.first())
        assertEquals(corner.last(), rounded.last())
    }

    @Test
    fun theBendCutsInsideTheCornerAndNeverOvershoots() {
        val corner = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f))

        val rounded = PathShaper.roundCorners(corner)

        rounded.forEach { p ->
            assertTrue("x=${p.x} left the corner's bounding box", p.x in -tolerance..1f + tolerance)
            assertTrue("z=${p.z} left the corner's bounding box", p.z in -tolerance..1f + tolerance)
        }
        // The arc starts and ends one radius away from a right-angle corner.
        val nearest = rounded.minOf { it.horizontalDistanceTo(Vec3(1f, 0f, 0f)) }
        assertTrue("line still passes through the corner", nearest > 0.05f)
    }

    @Test
    fun pointsOnABendAreTheArcRadiusFromItsCentre() {
        val radius = 0.2f
        val corner = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f))

        val rounded = PathShaper.roundCorners(corner, radius)

        val centre = Vec3(1f - radius, 0f, radius)
        val onArc = rounded.filter { it.x > 1f - radius + tolerance && it.z < radius - tolerance }
        assertTrue(onArc.size >= 3)
        onArc.forEach { assertEquals(radius, it.horizontalDistanceTo(centre), 2e-3f) }
    }

    @Test
    fun shortLegsGetATighterBendThatStillFits() {
        // Legs of 10 cm cannot hold a 22 cm radius.
        val tight = listOf(Vec3(0f, 0f, 0f), Vec3(0.1f, 0f, 0f), Vec3(0.1f, 0f, 0.1f))

        val rounded = PathShaper.roundCorners(tight)

        assertEquals(tight.first(), rounded.first())
        assertEquals(tight.last(), rounded.last())
        rounded.forEach { p ->
            assertTrue(p.x in -tolerance..0.1f + tolerance && p.z in -tolerance..0.1f + tolerance)
        }
    }

    @Test
    fun aZigzagKeepsRoomForEveryCorner() {
        val zigzag =
            listOf(
                Vec3(0f, 0f, 0f),
                Vec3(0.4f, 0f, 0f),
                Vec3(0.4f, 0f, 0.4f),
                Vec3(0.8f, 0f, 0.4f),
                Vec3(0.8f, 0f, 0.8f),
            )

        val rounded = PathShaper.roundCorners(zigzag)

        assertTrue("zigzag still turns ${sharpestTurn(rounded)} degrees at once", sharpestTurn(rounded) < 25f)
        // The line must keep moving forward: no point may jump back past its predecessor.
        for (i in 1 until rounded.size) {
            assertTrue(rounded[i].x >= rounded[i - 1].x - tolerance)
            assertTrue(rounded[i].z >= rounded[i - 1].z - tolerance)
        }
    }

    @Test
    fun aStraightLineAndAGentleBendAreLeftAlone() {
        val straight = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(2f, 0f, 0f))
        val gentle = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(2f, 0f, 0.1f))

        assertEquals(straight, PathShaper.roundCorners(straight))
        assertEquals(gentle, PathShaper.roundCorners(gentle))
    }

    @Test
    fun bendsToTheLeftAndToTheRightMirrorEachOther() {
        val left = PathShaper.roundCorners(listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f)))
        val right = PathShaper.roundCorners(listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, -1f)))

        assertEquals(left.size, right.size)
        left.zip(right).forEach { (l, r) ->
            assertEquals(l.x, r.x, tolerance)
            assertEquals(l.z, -r.z, tolerance)
        }
    }

    @Test
    fun heightsAreBlendedAcrossABend() {
        val corner = listOf(Vec3(0f, 1f, 0f), Vec3(1f, 1f, 0f), Vec3(1f, 0f, 1f))

        val rounded = PathShaper.roundCorners(corner)

        rounded.forEach { assertTrue(it.y in 0f..1f) }
        for (i in 1 until rounded.size) assertTrue(rounded[i].y <= rounded[i - 1].y + tolerance)
    }

    @Test
    fun simplifyDropsHandJitterButKeepsARealCorner() {
        // A line along x with 3 mm of wobble, then a real turn along z.
        val drawn = ArrayList<Vec3>()
        for (i in 0..20) drawn.add(Vec3(i * 0.025f, 0f, if (i % 2 == 0) 0.003f else -0.003f))
        for (i in 1..20) drawn.add(Vec3(0.5f, 0f, i * 0.025f))

        val simple = PathShaper.simplify(drawn)

        assertTrue("kept ${simple.size} of ${drawn.size} points", simple.size <= 5)
        assertEquals(drawn.first(), simple.first())
        assertEquals(drawn.last(), simple.last())
        assertTrue(simple.any { it.horizontalDistanceTo(Vec3(0.5f, 0f, 0f)) < 0.03f })
    }

    @Test
    fun simplifyKeepsACurveCloseToWhatWasDrawn() {
        // A quarter circle of radius 0.5 m, drawn as 40 points.
        val arc =
            (0..40).map { i ->
                val a = (Math.PI / 2 * i / 40).toFloat()
                Vec3(0.5f * kotlin.math.sin(a), 0f, 0.5f * (1f - kotlin.math.cos(a)))
            }

        val simple = PathShaper.simplify(arc, tolerance = 0.012f)

        assertTrue(simple.size < arc.size)
        // Every drawn point stays within the tolerance of the simplified line.
        arc.forEach { p ->
            val nearest =
                (1 until simple.size).minOf { i -> distanceToSegment(p, simple[i - 1], simple[i]) }
            assertTrue("drawn point is $nearest m from the simplified line", nearest <= 0.0125f)
        }
    }

    @Test
    fun lengthAddsUpTheLegs() {
        assertEquals(2f, PathShaper.length(listOf(Vec3(0f, 0f, 0f), Vec3(1f, 5f, 0f), Vec3(1f, 0f, 1f))), tolerance)
        assertEquals(0f, PathShaper.length(listOf(Vec3(3f, 0f, 3f))), tolerance)
    }

    private fun distanceToSegment(p: Vec3, a: Vec3, b: Vec3): Float {
        val abX = b.x - a.x
        val abZ = b.z - a.z
        val lengthSquared = abX * abX + abZ * abZ
        val t = (((p.x - a.x) * abX + (p.z - a.z) * abZ) / lengthSquared).coerceIn(0f, 1f)
        return p.horizontalDistanceTo(Vec3(a.x + abX * t, 0f, a.z + abZ * t))
    }
}
