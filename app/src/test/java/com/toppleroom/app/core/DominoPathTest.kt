package com.toppleroom.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun neighboursAlongALineDoNotOverlap() {
        val poses = DominoPath.layOut(listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f)))

        for (i in 1 until poses.size) {
            assertFalse("dominoes ${i - 1} and $i overlap", DominoPath.footprintsOverlap(poses[i - 1], poses[i]))
        }
    }

    @Test
    fun neighboursOnARoundedCornerDoNotOverlap() {
        val corner = PathShaper.roundCorners(listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f)))
        val poses = DominoPath.layOut(corner)

        for (i in 1 until poses.size) {
            assertFalse("dominoes ${i - 1} and $i overlap", DominoPath.footprintsOverlap(poses[i - 1], poses[i]))
        }
    }

    @Test
    fun dominoesOfTwoCrossingLinesOverlapWhereTheyCross() {
        val eastward = DominoPose(Vec3(0f, 0f, 0f), yawDegrees = 90f)
        val northward = DominoPose(Vec3(0.01f, 0f, 0.01f), yawDegrees = 0f)

        assertTrue(DominoPath.footprintsOverlap(eastward, northward))
        assertTrue(DominoPath.footprintsOverlap(northward, eastward))
    }

    @Test
    fun aDominoBesideTheWideSideOfAnotherIsClearOnceItIsPastItsEdge() {
        // The first faces +Z: it is thin along Z and wide along X.
        val first = DominoPose(Vec3(0f, 0f, 0f), yawDegrees = 0f)
        // The second faces +X: thin along X, wide along Z.
        val touching = DominoPose(Vec3(0.028f, 0f, 0f), yawDegrees = 90f)
        val clear = DominoPose(Vec3(0.036f, 0f, 0f), yawDegrees = 90f)

        // Half the first's width (0.0225) plus half the second's thickness (0.007) is 0.0295.
        assertTrue(DominoPath.footprintsOverlap(first, touching))
        assertFalse(DominoPath.footprintsOverlap(first, clear))
    }

    @Test
    fun aDominoOnTheTableDoesNotOverlapOneOnTheFloorBelow() {
        val onTheTable = DominoPose(Vec3(0f, 0.75f, 0f), yawDegrees = 0f)
        val onTheFloor = DominoPose(Vec3(0f, 0f, 0f), yawDegrees = 0f)

        assertFalse(DominoPath.footprintsOverlap(onTheTable, onTheFloor))
    }

    @Test
    fun aDominoCloseAheadIsClearFacingTheSameWayButNotTurnedSideways() {
        val first = DominoPose(Vec3(0f, 0f, 0f), yawDegrees = 0f)
        // 2 cm ahead: room for another thin domino, but not for one lying across the line.
        val sameWay = DominoPose(Vec3(0f, 0f, 0.02f), yawDegrees = 0f)
        val sideways = DominoPose(Vec3(0f, 0f, 0.02f), yawDegrees = 90f)

        assertFalse(DominoPath.footprintsOverlap(first, sameWay))
        assertTrue(DominoPath.footprintsOverlap(first, sideways))
    }

    @Test
    fun aDominoFacingARoundThingCanStandCloserThanOneBesideIt() {
        val bell = Vec3(0f, 0f, 0f)
        val radius = 0.05f
        // Facing the bell, the domino's thin side is toward it: half its thickness is 0.007.
        val facingNear = DominoPose(Vec3(0f, 0f, -0.06f), yawDegrees = 0f)
        val facingTooNear = DominoPose(Vec3(0f, 0f, -0.055f), yawDegrees = 0f)
        // Passing beside it, the wide side is toward it: half its width is 0.0225.
        val besideNear = DominoPose(Vec3(0.075f, 0f, 0f), yawDegrees = 0f)
        val besideTooNear = DominoPose(Vec3(0.07f, 0f, 0f), yawDegrees = 0f)

        assertFalse(DominoPath.footprintTouchesCircle(facingNear, bell, radius))
        assertTrue(DominoPath.footprintTouchesCircle(facingTooNear, bell, radius))
        assertFalse(DominoPath.footprintTouchesCircle(besideNear, bell, radius))
        assertTrue(DominoPath.footprintTouchesCircle(besideTooNear, bell, radius))
    }

    @Test
    fun aDominoStandingOnTheRoundThingTouchesIt() {
        val onIt = DominoPose(Vec3(0.01f, 0f, 0.01f), yawDegrees = 37f)

        assertTrue(DominoPath.footprintTouchesCircle(onIt, Vec3(0f, 0f, 0f), 0.05f))
    }

    @Test
    fun aCornerOfATurnedDominoCountsToo() {
        val bell = Vec3(0f, 0f, 0f)
        // Centre 0.062 away on the diagonal: clear when square to the bell, touching when turned
        // so that a corner points at it.
        val square = DominoPose(Vec3(0.0438f, 0f, 0.0438f), yawDegrees = 45f)
        val cornerOn = DominoPose(Vec3(0.0438f, 0f, 0.0438f), yawDegrees = 0f)

        assertFalse(DominoPath.footprintTouchesCircle(square, bell, 0.05f))
        assertTrue(DominoPath.footprintTouchesCircle(cornerOn, bell, 0.05f))
    }

    @Test
    fun aDominoStrikesABellRightInFrontOfIt() {
        val facingSouth = DominoPose(Vec3(0f, 0.4f, 0f), yawDegrees = 0f)

        assertTrue(DominoPath.strikes(facingSouth, Vec3(0f, 0.4f, 0.08f), 0.045f))
        assertTrue(DominoPath.strikes(facingSouth, Vec3(0.04f, 0.4f, 0.1f), 0.045f))
    }

    @Test
    fun aDominoFallingPastABellOrAwayFromItDoesNotStrikeIt() {
        val facingSouth = DominoPose(Vec3(0f, 0.4f, 0f), yawDegrees = 0f)

        assertFalse("too far to one side", DominoPath.strikes(facingSouth, Vec3(0.08f, 0.4f, 0.1f), 0.045f))
        assertFalse("behind it", DominoPath.strikes(facingSouth, Vec3(0f, 0.4f, -0.08f), 0.045f))
        assertFalse("out of reach", DominoPath.strikes(facingSouth, Vec3(0f, 0.4f, 0.15f), 0.045f))
        assertFalse("on other ground", DominoPath.strikes(facingSouth, Vec3(0f, 0f, 0.08f), 0.045f))
        // 13 cm away and turned 40 degrees off: it falls past, although it roughly faces the bell.
        val turned = DominoPose(Vec3(0f, 0.4f, 0f), yawDegrees = 40f)
        assertFalse(DominoPath.strikes(turned, Vec3(0f, 0.4f, 0.13f), 0.045f))
    }
}
