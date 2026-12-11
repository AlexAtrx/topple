package com.toppleroom.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DominoPathTest {
    private val tolerance = 1e-3f

    @Test
    fun straightLineIsSampledAtEvenSpacingIncludingBothEnds() {
        val points = DominoPath.resample(listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f)), 0.1f)

        assertEquals(11, points.size)
        points.forEachIndexed { i, p -> assertEquals(i * 0.1f, p.x, tolerance) }
    }

    @Test
    fun spacingCarriesAcrossWaypoints() {
        // Waypoints at 0.25 m do not line up with the 0.1 m spacing.
        val line = listOf(Vec3(0f, 0f, 0f), Vec3(0.25f, 0f, 0f), Vec3(0.5f, 0f, 0f))

        val xs = DominoPath.resample(line, 0.1f).map { it.x }

        assertEquals(6, xs.size)
        listOf(0f, 0.1f, 0.2f, 0.3f, 0.4f, 0.5f).forEachIndexed { i, expected ->
            assertEquals(expected, xs[i], tolerance)
        }
    }

    @Test
    fun spacingIsMeasuredHorizontally() {
        // A ramp: 1 m along x while rising 1 m. Pieces are spaced by floor distance, not slope distance.
        val points = DominoPath.resample(listOf(Vec3(0f, 0f, 0f), Vec3(1f, 1f, 0f)), 0.25f)

        assertEquals(5, points.size)
        assertEquals(0.5f, points[2].x, tolerance)
        assertEquals(0.5f, points[2].y, tolerance)
    }

    @Test
    fun repeatedWaypointsAreIgnored() {
        val line = listOf(Vec3(0f, 0f, 0f), Vec3(0f, 0f, 0f), Vec3(0.2f, 0f, 0f))

        assertEquals(3, DominoPath.resample(line, 0.1f).size)
    }

    @Test
    fun headingFollowsTheDirectionOfTravel() {
        val origin = Vec3(0f, 0f, 0f)

        assertEquals(0f, DominoPath.headingDegrees(origin, Vec3(0f, 0f, 1f)), tolerance)
        assertEquals(90f, DominoPath.headingDegrees(origin, Vec3(1f, 0f, 0f)), tolerance)
        assertEquals(-90f, DominoPath.headingDegrees(origin, Vec3(-1f, 0f, 0f)), tolerance)
        assertEquals(180f, kotlin.math.abs(DominoPath.headingDegrees(origin, Vec3(0f, 0f, -1f))), tolerance)
    }

    @Test
    fun cornerTurnsGraduallyFromOneHeadingToTheOther() {
        // Travel along +Z, then turn to travel along +X.
        val corner = listOf(Vec3(0f, 0f, 0f), Vec3(0f, 0f, 0.5f), Vec3(0.5f, 0f, 0.5f))

        val poses = DominoPath.layOut(corner, 0.05f)

        assertEquals(0f, poses.first().yawDegrees, tolerance)
        assertEquals(90f, poses.last().yawDegrees, tolerance)
        val atCorner = poses.minByOrNull { it.base.horizontalDistanceTo(Vec3(0f, 0f, 0.5f)) }!!
        assertTrue(
            "the domino at the corner should face between the two legs, was ${atCorner.yawDegrees}",
            atCorner.yawDegrees > 20f && atCorner.yawDegrees < 70f,
        )
    }

    @Test
    fun aLineShorterThanOneSpacingGivesNoDominoes() {
        assertTrue(DominoPath.layOut(listOf(Vec3(0f, 0f, 0f), Vec3(0.01f, 0f, 0f)), 0.05f).isEmpty())
        assertTrue(DominoPath.layOut(emptyList(), 0.05f).isEmpty())
    }

    @Test
    fun defaultSpacingSitsInTheRangeWhereDominoesReachEachOther() {
        // A falling domino only hits the next one if the gap is well under its own height.
        val ratio = DominoSpec.SPACING / DominoSpec.HEIGHT

        assertTrue("spacing/height was $ratio", ratio > 0.3f && ratio < 0.8f)
    }
}
