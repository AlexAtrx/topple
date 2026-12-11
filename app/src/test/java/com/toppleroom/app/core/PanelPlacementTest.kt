package com.toppleroom.app.core

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelPlacementTest {
    private val tolerance = 1e-3f
    private val size = PanelSize(0.448f, 0.194f)

    /** A player standing at the origin with eyes 1.6 m up, looking along -Z, [pitchDegrees] above the horizon. */
    private fun player(pitchDegrees: Float = 0f, at: Vec3 = Vec3(0f, 1.6f, 0f)): Viewpoint {
        val pitch = Math.toRadians(pitchDegrees.toDouble())
        val c = kotlin.math.cos(pitch).toFloat()
        val s = kotlin.math.sin(pitch).toFloat()
        return Viewpoint(at, forward = Vec3(0f, s, -c), right = Vec3(1f, 0f, 0f), up = Vec3(0f, c, s))
    }

    private val emptyRoom = RoomSight { _, _ -> null }

    /**
     * A room with flat, endless surfaces. Each is given by a point on it and the direction it
     * faces; a line of sight is stopped where it first passes through one of them.
     */
    private fun roomWith(vararg surfaces: Pair<Vec3, Vec3>) = RoomSight { from, to ->
        val span = to - from
        surfaces
            .mapNotNull { (point, facing) ->
                val approach = span.dot(facing)
                if (abs(approach) < 1e-6f) return@mapNotNull null
                val t = (point - from).dot(facing) / approach
                if (t in 0f..1f) t * span.length else null
            }
            .minOrNull()
    }

    /** A wall standing [metres] to the player's left, running front to back. */
    private fun wallOnTheLeft(metres: Float) = Vec3(-metres, 0f, 0f) to Vec3(1f, 0f, 0f)

    /** A wall standing [metres] in front of the player. */
    private fun wallAhead(metres: Float) = Vec3(0f, 0f, -metres) to Vec3(0f, 0f, 1f)

    private fun distanceTo(view: Viewpoint, frame: PanelFrame) = (frame.centre - view.position).length

    @Test
    fun inAnOpenRoomThePanelFloatsAMetreAwayDownAndToTheLeft() {
        val view = player()

        val frame = PanelPlacement.choose(view, size, emptyRoom)

        assertEquals(PanelPlacement.PREFERRED_DISTANCE, distanceTo(view, frame), tolerance)
        assertTrue("panel is at x=${frame.centre.x}, expected left of the player", frame.centre.x < -0.2f)
        assertTrue("panel is at y=${frame.centre.y}, expected below eye level", frame.centre.y < view.position.y - 0.1f)
        assertTrue("panel is at z=${frame.centre.z}, expected in front", frame.centre.z < -0.5f)
        assertTrue(PanelPlacement.isInView(view, frame))
    }

    @Test
    fun thePanelFacesThePlayer() {
        val view = player()

        val frame = PanelPlacement.choose(view, size, emptyRoom)

        val toPlayer = (view.position - frame.centre).let { Vec3(it.x, 0f, it.z) }.normalized()
        assertEquals(1f, frame.facing.dot(toPlayer), tolerance)
    }

    @Test
    fun thePanelLooksTheSameSizeAtAnyDistance() {
        val near = PanelPlacement.frameAt(Vec3.ZERO, Vec3(0f, 0f, -1f), 0.4f, size)
        val far = PanelPlacement.frameAt(Vec3.ZERO, Vec3(0f, 0f, -1f), 1.0f, size)

        assertEquals(near.width / 0.4f, far.width / 1.0f, tolerance)
        assertEquals(near.height / 0.4f, far.height / 1.0f, tolerance)
    }

    @Test
    fun aWallOnTheLeftSendsThePanelToTheRight() {
        val view = player()
        val room = roomWith(wallOnTheLeft(0.25f))

        val frame = PanelPlacement.choose(view, size, room)

        assertTrue("panel is at x=${frame.centre.x}, expected right of the player", frame.centre.x > 0.2f)
        assertTrue(PanelPlacement.isReachable(view, frame, 0f, room))
        assertEquals(PanelPlacement.PREFERRED_DISTANCE, distanceTo(view, frame), tolerance)
    }

    @Test
    fun aWallCloseAheadBringsThePanelNearer() {
        val view = player()
        val room = roomWith(wallAhead(0.8f))

        val frame = PanelPlacement.choose(view, size, room)

        assertTrue("panel is at z=${frame.centre.z}, expected in front of the wall", frame.centre.z > -0.8f)
        assertTrue(PanelPlacement.isReachable(view, frame, 0f, room))
        assertTrue("panel is only ${distanceTo(view, frame)} m away", distanceTo(view, frame) >= PanelPlacement.ROOMY_DISTANCE)
    }

    @Test
    fun aPanelBehindAWallCannotBeReached() {
        val view = player()
        val behindTheWall = PanelPlacement.frameAt(view.position, Vec3(0f, 0f, -1f), 1.0f, size)

        assertFalse(PanelPlacement.isReachable(view, behindTheWall, 0f, roomWith(wallAhead(0.5f))))
        assertTrue(PanelPlacement.isReachable(view, behindTheWall, 0f, roomWith(wallAhead(1.5f))))
    }

    @Test
    fun somethingCoveringOnlyACornerOfThePanelStillBlocksIt() {
        val view = player()
        val frame = PanelPlacement.frameAt(view.position, Vec3(0f, 0f, -1f), 1.0f, size)
        // A shelf whose edge reaches just past the panel's left edge, half way to the panel.
        val shelf = RoomSight { from, to ->
            val span = to - from
            val t = (-0.5f - from.z) / span.z
            val crossing = from + span * t
            if (t in 0f..1f && crossing.x < -0.07f) t * span.length else null
        }

        assertFalse(PanelPlacement.isReachable(view, frame, 0f, shelf))
    }

    @Test
    fun howMuchOfThePanelIsHidden() {
        val view = player()
        val frame = PanelPlacement.frameAt(view.position, Vec3(0f, 0f, -1f), 1.0f, size)
        // Covers everything left of the player's nose, half way to the panel.
        val halfWall = RoomSight { from, to ->
            val span = to - from
            val t = (-0.5f - from.z) / span.z
            if (t in 0f..1f && (from + span * t).x < 0f) t * span.length else null
        }

        assertEquals(0f, PanelPlacement.hiddenShare(view, frame, emptyRoom), tolerance)
        assertEquals(1f, PanelPlacement.hiddenShare(view, frame, roomWith(wallAhead(0.5f))), tolerance)
        val half = PanelPlacement.hiddenShare(view, frame, halfWall)
        assertTrue("half a wall hides $half of the panel", half > 0.3f && half < 0.7f)
    }

    @Test
    fun aWallRightBehindThePanelIsTooTightButOneFartherBackIsFine() {
        val view = player()
        val frame = PanelPlacement.frameAt(view.position, Vec3(0f, 0f, -1f), 0.7f, size)

        assertFalse(PanelPlacement.isReachable(view, frame, PanelPlacement.CLEARANCE, roomWith(wallAhead(0.72f))))
        assertTrue(PanelPlacement.isReachable(view, frame, PanelPlacement.CLEARANCE, roomWith(wallAhead(0.85f))))
    }

    @Test
    fun boxedInOnAllSidesThePanelComesCloseInFront() {
        val view = player()
        val closet =
            RoomSight { from, to -> if ((to - from).length > 0.3f) 0.3f else null }

        val frame = PanelPlacement.choose(view, size, closet)

        assertEquals(PanelPlacement.NEAREST_DISTANCE, distanceTo(view, frame), tolerance)
        assertTrue(frame.centre.z < 0f)
    }

    @Test
    fun whenEveryPlaceIsPartlyHiddenTheLeastHiddenIsTaken() {
        val view = player()
        // Leaves at arm's length everywhere except through a gap well to the player's right.
        // No place for the panel fits inside the gap, but those on the right show through it in part.
        val foliage = RoomSight { from, to ->
            val span = to - from
            val throughTheGap = span.x / span.length > 0.38f
            if (!throughTheGap && span.length > 0.3f) 0.3f else null
        }

        val frame = PanelPlacement.choose(view, size, foliage)

        assertEquals(PanelPlacement.NEAREST_DISTANCE, distanceTo(view, frame), tolerance)
        assertTrue("panel is at x=${frame.centre.x}, expected toward the gap on the right", frame.centre.x > 0f)
        val hidden = PanelPlacement.hiddenShare(view, frame, foliage)
        assertTrue("$hidden of the panel is hidden", hidden > 0f && hidden < 1f)
    }

    @Test
    fun whenNoPlaceIsRoomyTheRoomiestIsTaken() {
        val view = player()
        // Clear to 0.55 m on the left of the player, to 0.45 m everywhere else.
        val nook = RoomSight { from, to ->
            val reach = if (to.x < from.x - 0.1f) 0.55f else 0.45f
            if ((to - from).length > reach) reach else null
        }

        val frame = PanelPlacement.choose(view, size, nook)

        assertTrue("panel is at x=${frame.centre.x}, expected on the roomier left", frame.centre.x < 0f)
        assertTrue(PanelPlacement.isReachable(view, frame, 0f, nook))
    }

    @Test
    fun lookingDownAtTheFloorKeepsThePanelInView() {
        val view = player(pitchDegrees = -55f)

        val frame = PanelPlacement.choose(view, size, emptyRoom)

        assertTrue(PanelPlacement.isInView(view, frame))
        val seen = view.sees(frame.centre)
        assertNotNull(seen)
        assertTrue("panel is ${seen!!.up} above the centre of view", seen.up > 0f && seen.up < 0.5f)
    }

    @Test
    fun lookingSteeplyDownThePanelIsNotSentUpOutOfView() {
        val view = player(pitchDegrees = -73f)
        // Something low and wide in front, like a table: the usual places are taken. The higher
        // ones are free, but they are above what the player can see while looking down.
        val table = RoomSight { from, to ->
            val span = to - from
            val pitch = Math.toDegrees(kotlin.math.asin((span.y / span.length).toDouble()))
            if (pitch < -35.0 && span.length > 0.3f) 0.3f else null
        }

        val frame = PanelPlacement.choose(view, size, table)

        assertTrue("the panel went where the player cannot see it", PanelPlacement.isInView(view, frame))
    }

    @Test
    fun lookingStraightDownStillPutsThePanelInFrontOfTheBody() {
        // Looking at one's feet: forward is down, the top of the head points along -Z.
        val view = Viewpoint(Vec3(0f, 1.6f, 0f), forward = Vec3(0f, -1f, 0f), right = Vec3(1f, 0f, 0f), up = Vec3(0f, 0f, -1f))

        val frame = PanelPlacement.choose(view, size, emptyRoom)

        assertTrue("panel is at z=${frame.centre.z}, expected in front of the body", frame.centre.z < -0.3f)
        assertTrue(frame.centre.y < view.position.y)
    }

    @Test
    fun thePanelIsLostOnceThePlayerTurnsAwayOrWalksOff() {
        val start = player()
        val frame = PanelPlacement.choose(start, size, emptyRoom)

        val turnedAway = Viewpoint(start.position, forward = Vec3(1f, 0f, 0f), right = Vec3(0f, 0f, 1f), up = Vec3.UP)
        val walkedOff = player(at = Vec3(0f, 1.6f, 2.5f))
        val glanceAside = Viewpoint(start.position, forward = Vec3(0.26f, 0f, -0.966f), right = Vec3(0.966f, 0f, 0.26f), up = Vec3.UP)

        assertTrue(PanelPlacement.isInView(start, frame))
        assertFalse(PanelPlacement.isInView(turnedAway, frame))
        assertFalse(PanelPlacement.isInView(walkedOff, frame))
        assertTrue("a 15 degree glance aside should not lose the panel", PanelPlacement.isInView(glanceAside, frame))
    }

    @Test
    fun everyDirectionOnOfferIsInFrontAndAUnitLong() {
        for (pitch in listOf(-80f, -45f, -20f, 0f, 30f)) {
            val view = player(pitch)
            for (direction in PanelPlacement.directions(view)) {
                assertEquals(1f, direction.length, tolerance)
                assertTrue("direction $direction points behind the player", direction.z < 0f)
            }
        }
    }
}

class PanelFrameTest {
    private val tolerance = 1e-4f
    private val frame = PanelFrame(Vec3(1f, 1.5f, -2f), yawDegrees = 0f, width = 0.4f, height = 0.2f)

    private fun assertClose(expected: Vec3, actual: Vec3) {
        assertEquals("x of $actual", expected.x, actual.x, tolerance)
        assertEquals("y of $actual", expected.y, actual.y, tolerance)
        assertEquals("z of $actual", expected.z, actual.z, tolerance)
    }

    @Test
    fun cornersOfAPanelFacingThePlayer() {
        assertClose(Vec3(0.8f, 1.4f, -2f), frame.pointAt(-1f, -1f))
        assertClose(Vec3(1.2f, 1.6f, -2f), frame.pointAt(1f, 1f))
        assertClose(frame.centre, frame.pointAt(0f, 0f))
    }

    @Test
    fun aPanelTurnedAQuarterRunsFrontToBack() {
        val turned = frame.copy(yawDegrees = 90f)

        assertClose(Vec3(1f, 0f, 0f), turned.facing)
        // Read from its front (from +X), its left edge is nearer to +Z.
        assertClose(Vec3(1f, 1.5f, -1.8f), turned.pointAt(-1f, 0f))
        assertClose(Vec3(1f, 1.5f, -2.2f), turned.pointAt(1f, 0f))
    }

    @Test
    fun aLineOfSightThroughThePanelCrossesItAtTheRightDistance() {
        val eye = Vec3(1f, 1.5f, 0f)

        assertEquals(2f, frame.crossingDistance(eye, frame.centre)!!, tolerance)
        assertNotNull(frame.crossingDistance(eye, frame.pointAt(0.9f, -0.9f)))
        // Passing through a point half way there gives the same answer: where the line would
        // have met the panel had nothing stopped it.
        assertEquals(2f, frame.crossingDistance(eye, Vec3.lerp(eye, frame.centre, 0.5f))!!, tolerance)
    }

    @Test
    fun aLineOfSightBesideOrAwayFromThePanelMissesIt() {
        val eye = Vec3(1f, 1.5f, 0f)

        assertNull(frame.crossingDistance(eye, frame.pointAt(1.6f, 0f)))
        assertNull(frame.crossingDistance(eye, frame.pointAt(0f, 2f)))
        assertNull("the panel is behind this line of sight", frame.crossingDistance(eye, Vec3(1f, 1.5f, 1f)))
    }

    @Test
    fun aLineJustPastTheEdgeCountsOnlyWithinTheMargin() {
        val eye = Vec3(1f, 1.5f, 0f)

        assertNotNull(frame.crossingDistance(eye, frame.pointAt(1.05f, 0f), margin = 0.1f))
        assertNull(frame.crossingDistance(eye, frame.pointAt(1.05f, 0f), margin = 0f))
    }
}

class ViewpointTest {
    private val tolerance = 1e-4f
    private val view = Viewpoint(Vec3(0f, 1.6f, 0f), forward = Vec3(0f, 0f, -1f), right = Vec3(1f, 0f, 0f), up = Vec3.UP)

    @Test
    fun aPointDeadAheadIsAtTheCentreOfView() {
        val seen = view.sees(Vec3(0f, 1.6f, -3f))

        assertEquals(0f, seen!!.right, tolerance)
        assertEquals(0f, seen.up, tolerance)
    }

    @Test
    fun offsetsAreTangentsOfTheAngles() {
        val seen = view.sees(Vec3(1f, 0.6f, -2f))

        assertEquals(0.5f, seen!!.right, tolerance)
        assertEquals(-0.5f, seen.up, tolerance)
    }

    @Test
    fun aPointBehindThePlayerIsNotSeen() {
        assertNull(view.sees(Vec3(0f, 1.6f, 1f)))
    }

    @Test
    fun theEyesSitEitherSideOfTheHead() {
        val (left, right) = view.eyes

        assertEquals(-Viewpoint.HALF_EYE_SPACING, left.x, tolerance)
        assertEquals(Viewpoint.HALF_EYE_SPACING, right.x, tolerance)
        assertEquals(view.position.y, left.y, tolerance)
    }
}
